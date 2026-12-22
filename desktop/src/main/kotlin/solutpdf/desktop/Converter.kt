package solutpdf.desktop

import kotlinx.coroutines.CancellationException
import solutpdf.core.PageAudit
import solutpdf.core.PageKind
import solutpdf.core.RgbImage
import solutpdf.core.TextFormat
import solutpdf.core.ocr.OcrLanguage
import solutpdf.core.ocr.OcrModels
import solutpdf.core.ocr.OcrPageResult
import solutpdf.core.ocr.PaddleOcrEngine
import java.io.File

enum class OutputKind { TXT, SEARCHABLE_PDF }

data class ConvertOptions(
    val kind: OutputKind,
    val language: OcrLanguage = OcrLanguage.LATIN,
    val dpi: Int = 300,
    val maxSidePx: Int = 3600,
    val forceOcr: Boolean = false,
    val retryWeak: Boolean = true,
)

data class PageReport(
    val pageNumber: Int,
    val kind: PageKind,
    val usedOcr: Boolean,
    val lines: Int,
    val chars: Int,
    val meanConfidence: Float,
    val notes: List<String>,
    val elapsedMs: Long,
)

data class ConvertReport(
    val source: File,
    val output: File,
    val kind: OutputKind,
    val pages: List<PageReport>,
    val totalMs: Long,
) {
    val reviewPages: List<PageReport> get() = pages.filter { it.notes.isNotEmpty() }
    val ocrPages: List<PageReport> get() = pages.filter { it.usedOcr }
    val avgConfidence: Float
        get() = ocrPages.takeIf { it.isNotEmpty() }?.let { ps -> ps.sumOf { it.meanConfidence.toDouble() }.toFloat() / ps.size } ?: 1f
}

/**
 * The whole-PDF pipeline (pdfmux + OCRmyPDF inspired):
 *  probe native text -> audit each page -> skip digital pages -> render -> PaddleOCR ->
 *  retry weak pages at higher resolution -> TXT or lossless searchable PDF + review flags.
 */
object Converter {

    fun convert(
        source: File,
        output: File,
        opts: ConvertOptions,
        models: OcrModels,
        threads: Int = defaultThreads(),
        onProgress: (done: Int, total: Int, message: String) -> Unit = { _, _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): ConvertReport {
        require(source.isFile) { "Input not found: ${source.absolutePath}" }
        val t0 = System.currentTimeMillis()
        val reports = ArrayList<PageReport>()
        var engine: PaddleOcrEngine? = null
        try {
            PdfBoxOps.open(source).use { doc ->
                val total = doc.numberOfPages
                val native = PdfBoxOps.extractNativeTexts(doc)
                val texts = ArrayList<Pair<Int, String>>(total)
                val ocrForPdf = HashMap<Int, OcrPageResult>()

                for (i in 0 until total) {
                    if (isCancelled()) throw CancellationException("cancelled")
                    onProgress(i, total, "Page ${i + 1}/$total")
                    val pt0 = System.currentTimeMillis()
                    val audit = PageAudit.inspect(native[i])
                    val needOcr = opts.forceOcr || audit.kind != PageKind.DIGITAL
                    if (!needOcr) {
                        val text = normalizeNative(native[i])
                        texts.add((i + 1) to text)
                        reports.add(PageReport(i + 1, audit.kind, false, 0, text.length, 1f, emptyList(), System.currentTimeMillis() - pt0))
                        continue
                    }
                    if (engine == null) {
                        onProgress(i, total, "Loading OCR models…")
                        engine = PaddleOcrEngine(models, opts.language, threads)
                    }
                    val rendered = PdfBoxOps.renderPage(doc, i, opts.dpi, opts.maxSidePx)
                    var result = engine.recognize(rendered.image)
                    var notes = PageAudit.reviewNotes(result)
                    // pdfmux-style self-healing: retry weak pages once with a larger render.
                    if (opts.retryWeak && (result.lines.isEmpty() || result.meanConfidence < 0.62f)) {
                        val bigger = PdfBoxOps.renderPage(doc, i, opts.dpi, (opts.maxSidePx * 1.6f).toInt())
                        if (bigger.image.width != rendered.image.width || bigger.image.height != rendered.image.height) {
                            val retry = engine.recognize(bigger.image)
                            val better = score(retry) > score(result)
                            if (better) {
                                result = retry
                                notes = PageAudit.reviewNotes(result)
                            }
                        }
                    }
                    val txt = TextFormat.formatPage(result.lines, opts.language.id)
                    texts.add((i + 1) to txt)
                    if (opts.kind == OutputKind.SEARCHABLE_PDF) ocrForPdf[i] = result
                    val chars = result.lines.sumOf { it.text.length }
                    reports.add(
                        PageReport(
                            i + 1, audit.kind, true, result.lines.size, chars, result.meanConfidence,
                            notes, System.currentTimeMillis() - pt0,
                        ),
                    )
                }

                output.parentFile?.mkdirs()
                when (opts.kind) {
                    OutputKind.TXT -> {
                        onProgress(total, total, "Writing TXT…")
                        output.writeText(TextFormat.formatDocument(texts), Charsets.UTF_8)
                    }
                    OutputKind.SEARCHABLE_PDF -> {
                        if (ocrForPdf.isEmpty()) {
                            onProgress(total, total, "No scanned pages — copying PDF unchanged")
                            source.copyTo(output, overwrite = true)
                        } else {
                            onProgress(total, total, "Writing searchable PDF…")
                            PdfBoxOps.writeSearchablePdf(source, output, ocrForPdf, PdfBoxOps.loadFontBytes(), source.nameWithoutExtension)
                        }
                    }
                }
                onProgress(total, total, "Done")
            }
        } finally {
            engine?.close()
        }
        return ConvertReport(source, output, opts.kind, reports, System.currentTimeMillis() - t0)
    }

    private fun score(r: OcrPageResult): Float {
        val chars = r.lines.sumOf { it.text.length }
        return r.meanConfidence * 0.6f + (chars / 500f).coerceAtMost(0.4f)
    }

    /** OCR an arbitrary image (e.g. a cropped area or a photo). */
    fun ocrImage(
        image: RgbImage,
        models: OcrModels,
        language: OcrLanguage,
        threads: Int = defaultThreads(),
    ): OcrPageResult = PaddleOcrEngine(models, language, threads).use { it.recognize(image) }

    fun normalizeNative(text: String): String {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').map { it.trimEnd() }
        val out = ArrayList<String>(lines.size)
        var blank = 0
        for (l in lines) {
            if (l.isBlank()) {
                blank++
                if (blank <= 1 && out.isNotEmpty()) out.add("")
            } else {
                blank = 0
                out.add(l.trimStart())
            }
        }
        while (out.isNotEmpty() && out.last().isBlank()) out.removeAt(out.size - 1)
        return out.joinToString("\n").trim()
    }

    fun defaultThreads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
}
