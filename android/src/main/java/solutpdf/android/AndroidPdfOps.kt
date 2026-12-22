package solutpdf.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import solutpdf.core.RgbImage
import solutpdf.core.TextLayerMath
import solutpdf.core.ocr.OcrLine
import solutpdf.core.ocr.OcrPageResult
import solutpdf.core.ocr.OcrLanguage
import solutpdf.core.ocr.SolutModels
import solutpdf.core.ocr.OcrModels
import java.io.ByteArrayInputStream
import java.io.File
import java.text.Normalizer
import kotlin.math.max
import kotlin.math.roundToInt

class RenderedPage(val image: RgbImage, val pageWidthPt: Int, val pageHeightPt: Int)

/** Renders PDF pages with Android's native PdfRenderer (which already applies /Rotate). */
class AndroidPdfRenderer(file: File) : AutoCloseable {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)
    val pageCount: Int get() = renderer.pageCount

    fun renderPage(index: Int, dpi: Int = 250, maxSidePx: Int = 2800): RenderedPage {
        val page = renderer.openPage(index)
        try {
            val wPt = page.width
            val hPt = page.height
            val scale = minOf(dpi / 72f, maxSidePx.toFloat() / max(wPt, hPt).toFloat())
            val w = (wPt * scale).roundToInt().coerceAtLeast(1)
            val h = (hPt * scale).roundToInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            bmp.recycle()
            return RenderedPage(RgbImage(w, h, px), wPt, hPt)
        } finally {
            page.close()
        }
    }

    override fun close() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

/** Extract OCR models bundled in the APK assets to filesDir (ONNX Runtime needs real files). */
object AndroidModels {
    val BUNDLED = listOf(
        "det_small.onnx", "cls_line.onnx",
        "rec_latin.onnx", "rec_latin.dict.txt",
        "rec_arabic.onnx", "rec_arabic.dict.txt",
        "rec_v6_small.onnx", "rec_v6_small.dict.txt", "doc_ori.onnx",
    )

    fun ensure(context: Context): File {
        val dir = File(context.filesDir, "models")
        dir.mkdirs()
        for (name in BUNDLED) {
            val out = File(dir, name)
            if (out.isFile && out.length() > 1024) continue
            context.assets.open("models/$name").use { input -> out.outputStream().use { input.copyTo(it) } }
        }
        return dir
    }

    fun load(context: Context): OcrModels = SolutModels.fromDir(ensure(context))
}

object AndroidPdfOps {

    fun open(file: File): PDDocument = PDDocument.load(file)

    fun extractNativeTexts(doc: PDDocument): List<String> {
        val n = doc.numberOfPages
        val out = ArrayList<String>(n)
        for (i in 0 until n) {
            val stripper = PDFTextStripper().apply {
                sortByPosition = true
                startPage = i + 1
                endPage = i + 1
            }
            out.add(runCatching { stripper.getText(doc) }.getOrDefault(""))
        }
        return out
    }

    fun loadFontBytes(): ByteArray =
        AndroidPdfOps::class.java.getResourceAsStream("/solutpdf/DejaVuSans.ttf")?.readBytes()
            ?: error("Embedded font DejaVuSans.ttf is missing")

    fun sanitizeForFont(text: String, font: PDType0Font): String {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val sb = StringBuilder(norm.length)
        var i = 0
        while (i < norm.length) {
            val cp = norm.codePointAt(i)
            val keep = runCatching { font.hasGlyph(cp) }.getOrDefault(false)
            if (keep) sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return sb.toString().trim()
    }

    /**
     * Lossless searchable PDF: the original pages are kept, an invisible text layer
     * (RenderingMode.NEITHER) is appended at the OCR box positions.
     */
    fun writeSearchablePdf(src: File, out: File, ocrPages: Map<Int, OcrPageResult>, fontBytes: ByteArray) {
        val doc = PDDocument.load(src)
        try {
            val font = PDType0Font.load(doc, ByteArrayInputStream(fontBytes), true)
            for ((pageIndex, result) in ocrPages.toSortedMap()) {
                if (result.lines.isEmpty()) continue
                val page = doc.getPage(pageIndex)
                val box = page.cropBox
                val rot = ((page.rotation % 360) + 360) % 360
                appendLines(doc, page, box.lowerLeftX, box.lowerLeftY, box.width, box.height, rot, result, font)
            }
            runCatching { doc.documentInformation.title = src.nameWithoutExtension }
            out.parentFile?.mkdirs()
            doc.save(out)
        } finally {
            runCatching { doc.close() }
        }
    }

    private fun appendLines(
        doc: PDDocument, page: PDPage,
        cropX: Float, cropY: Float, cropW: Float, cropH: Float, rot: Int,
        result: OcrPageResult, font: PDType0Font,
    ) {
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            for (line in result.lines) {
                val text = sanitizeForFont(line.text, font)
                if (text.isBlank()) continue
                val widthPerPt = font.getStringWidth(text) / 1000f
                val placed = TextLayerMath.place(
                    box = line.box,
                    imgW = result.width, imgH = result.height,
                    cropX = cropX, cropY = cropY, cropW = cropW, cropH = cropH,
                    rotation = rot, widthPerPt = widthPerPt,
                ) ?: continue
                cs.beginText()
                cs.setRenderingMode(RenderingMode.NEITHER)
                cs.setFont(font, placed.fontSize)
                cs.setHorizontalScaling(placed.hScalePct)
                cs.setTextMatrix(Matrix.getRotateInstance(placed.angle.toDouble(), placed.ux, placed.uy))
                runCatching { cs.showText(text) }
                cs.endText()
            }
        }
    }
}

@Suppress("unused")
private fun unusedLineHint(l: OcrLine, lang: OcrLanguage) = l
