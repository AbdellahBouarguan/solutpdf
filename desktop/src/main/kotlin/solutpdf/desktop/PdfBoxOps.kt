package solutpdf.desktop

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.util.Matrix
import solutpdf.core.RgbImage
import solutpdf.core.ocr.OcrLine
import solutpdf.core.ocr.OcrPageResult
import java.io.ByteArrayInputStream
import java.io.File
import java.text.Normalizer
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt

/** Geometry of a rendered page: how image pixels map to the displayed PDF page in points. */
data class PageGeom(
    val imageWidth: Int,
    val imageHeight: Int,
    val cropX: Float,
    val cropY: Float,
    val cropW: Float,
    val cropH: Float,
    val rotation: Int,
) {
    val displayWpt: Float get() = if (rotation == 90 || rotation == 270) cropH else cropW
    val displayHpt: Float get() = if (rotation == 90 || rotation == 270) cropW else cropH
}

class RenderedPage(
    val image: RgbImage,
    val geom: PageGeom,
    val dpiUsed: Float,
)

object PdfBoxOps {

    fun open(file: File): PDDocument = Loader.loadPDF(file)

    fun pageGeom(doc: PDDocument, pageIndex: Int): PageGeom {
        val page = doc.getPage(pageIndex)
        val box = page.cropBox
        val rot = ((page.rotation % 360) + 360) % 360
        return PageGeom(0, 0, box.lowerLeftX, box.lowerLeftY, box.width, box.height, rot)
    }

    /** Extracts the embedded text layer of every page (empty strings for image-only pages). */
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

    /** Renders one page at [dpi] but never larger than [maxSidePx] on the long side. */
    fun renderPage(doc: PDDocument, pageIndex: Int, dpi: Int, maxSidePx: Int): RenderedPage {
        val geom = pageGeom(doc, pageIndex)
        val targetScale = dpi / 72f
        val longSidePt = max(geom.displayWpt, geom.displayHpt)
        val scale = minOf(targetScale, maxSidePx / longSidePt)
        val renderer = PDFRenderer(doc)
        val img = renderer.renderImage(pageIndex, scale, ImageType.RGB)
        val w = img.width
        val h = img.height
        val pixels = IntArray(w * h)
        img.getRGB(0, 0, w, h, pixels, 0, w)
        return RenderedPage(
            RgbImage(w, h, pixels),
            geom.copy(imageWidth = w, imageHeight = h),
            scale * 72f,
        )
    }

    fun renderImageFile(file: File): RgbImage {
        val img = javax.imageio.ImageIO.read(file) ?: error("Unsupported image: ${file.name}")
        val w = img.width
        val h = img.height
        val pixels = IntArray(w * h)
        img.getRGB(0, 0, w, h, pixels, 0, w)
        return RgbImage(w, h, pixels)
    }

    /**
     * Adds an invisible (RenderingMode.NEITHER) text layer to the original pages, aligned with the
     * OCR boxes. The page's original image/vector content is not touched (OCRmyPDF-style lossless).
     */
    fun writeSearchablePdf(
        src: File,
        out: File,
        ocrPages: Map<Int, OcrPageResult>,
        fontBytes: ByteArray,
        title: String? = null,
    ) {
        open(src).use { doc ->
            val font = PDType0Font.load(doc, ByteArrayInputStream(fontBytes), true)
            for ((pageIndex, result) in ocrPages.toSortedMap()) {
                if (result.lines.isEmpty()) continue
                val page = doc.getPage(pageIndex)
                val box = page.cropBox
                val rot = ((page.rotation % 360) + 360) % 360
                val geom = PageGeom(result.width, result.height, box.lowerLeftX, box.lowerLeftY, box.width, box.height, rot)
                appendLines(doc, page, geom, result.lines, font)
            }
            if (title != null) {
                doc.documentInformation.title = title
            }
            out.parentFile?.mkdirs()
            doc.save(out)
        }
    }

    private fun appendLines(doc: PDDocument, page: PDPage, geom: PageGeom, lines: List<OcrLine>, font: PDType0Font) {
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            for (line in lines) {
                val text = sanitizeForFont(line.text, font)
                if (text.isBlank()) continue
                val widthPerPt = font.getStringWidth(text) / 1000f
                val placed = solutpdf.core.TextLayerMath.place(
                    box = line.box,
                    imgW = geom.imageWidth, imgH = geom.imageHeight,
                    cropX = geom.cropX, cropY = geom.cropY, cropW = geom.cropW, cropH = geom.cropH,
                    rotation = geom.rotation, widthPerPt = widthPerPt,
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

    /** Keep only characters the embedded font can render (DejaVu covers Latin, Arabic, Cyrillic, Greek). */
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

    fun loadFontBytes(): ByteArray =
        PdfBoxOps::class.java.getResourceAsStream("/solutpdf/DejaVuSans.ttf")?.readBytes()
            ?: error("Embedded font DejaVuSans.ttf is missing")

    @Suppress("unused")
    private fun round(v: Float): Int = v.roundToInt()
}
