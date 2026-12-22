package solutpdf.desktop

import solutpdf.core.ImageOps
import solutpdf.core.PageAudit
import solutpdf.core.TextFormat
import solutpdf.core.ocr.OcrLanguage
import solutpdf.core.ocr.SolutModels
import java.io.File
import kotlin.system.exitProcess

/** Headless CLI: `solutpdf convert in.pdf --txt out.txt | --pdf out.pdf`, `info`, `ocr-image`. */
object Cli {

    private const val USAGE = """SolutPDF CLI 0.1.0 — local PDF OCR (no network)

Usage:
  solutpdf convert <input.pdf> --txt <out.txt>      whole PDF -> plain text
  solutpdf convert <input.pdf> --pdf <out.pdf>      whole PDF -> searchable PDF (invisible text layer)
  solutpdf info <input.pdf>                         audit embedded text per page
  solutpdf ocr-image <image> --out <out.txt>        OCR an image (png/jpg)
  solutpdf ocr-area <image> --crop x,y,w,h [--out f] OCR a region of an image

Options:
  --lang <latin|arabic|multi>   recognition model (default: latin = English/French)
  --dpi <n>                     render DPI for OCR (default 300)
  --max-side <px>               cap rendered page long side (default 3600)
  --force-ocr                   OCR every page, even pages that already have text
  --no-retry                    disable the automatic retry of weak pages
  --strict                      exit with code 4 if any page needs review
  -q, --quiet                   less output
"""

    fun run(args: Array<String>): Int {
        if (args.isEmpty()) {
            println(USAGE)
            return 2
        }
        if (args[0] == "--help" || args[0] == "-h" || args[0] == "help") {
            println(USAGE)
            return 0
        }
        return try {
            when (args[0]) {
                "convert" -> convert(args.drop(1))
                "info" -> info(args.drop(1))
                "ocr-image", "ocr-area" -> ocrImage(args[0], args.drop(1))
                else -> {
                    System.err.println("Unknown command: ${args[0]}\n")
                    println(USAGE)
                    2
                }
            }
        } catch (e: Exception) {
            System.err.println("error: ${e.message ?: e.javaClass.simpleName}")
            3
        }
    }

    private fun convert(a: List<String>): Int {
        val positional = ArrayList<String>()
        var txtOut: String? = null
        var pdfOut: String? = null
        var outOpt: String? = null
        var lang = OcrLanguage.LATIN
        var dpi = 300
        var maxSide = 3600
        var force = false
        var retry = true
        var strict = false
        var quiet = false
        var i = 0
        while (i < a.size) {
            when (a[i]) {
                "--txt" -> txtOut = a.getOrNull(++i)
                "--pdf" -> pdfOut = a.getOrNull(++i)
                "-o", "--out", "--output" -> outOpt = a.getOrNull(++i)
                "--lang" -> lang = OcrLanguage.fromId(a.getOrNull(++i))
                "--dpi" -> dpi = a.getOrNull(++i)?.toIntOrNull() ?: error("--dpi needs a number")
                "--max-side" -> maxSide = a.getOrNull(++i)?.toIntOrNull() ?: error("--max-side needs a number")
                "--force-ocr" -> force = true
                "--no-retry" -> retry = false
                "--strict" -> strict = true
                "-q", "--quiet" -> quiet = true
                else -> positional.add(a[i])
            }
            i++
        }
        val input = positional.firstOrNull()?.let(::File) ?: error("missing input PDF")
        if (!input.isFile) error("input not found: ${input.path}")
        val (kind, output) = when {
            txtOut != null -> OutputKind.TXT to File(txtOut)
            pdfOut != null -> OutputKind.SEARCHABLE_PDF to File(pdfOut)
            outOpt != null && outOpt.endsWith(".txt", true) -> OutputKind.TXT to File(outOpt)
            outOpt != null && outOpt.endsWith(".pdf", true) -> OutputKind.SEARCHABLE_PDF to File(outOpt)
            else -> error("specify --txt <out.txt> or --pdf <out.pdf>")
        }
        val models = SolutModels.fromDir(ModelLocator.resolve())
        if (!models.supports(lang)) {
            System.err.println("warning: $lang model not bundled, using ${models.recFor(lang).model.name}")
        }
        val opts = ConvertOptions(kind, lang, dpi, maxSide, force, retry)
        var lastMessage = ""
        val report = Converter.convert(input, output, opts, models, onProgress = { done, total, msg ->
            if (!quiet && msg != lastMessage) {
                lastMessage = msg
                if (!msg.startsWith("Page") || done == 0 || done == total - 1 || (done + 1) % 5 == 0) {
                    System.err.println("[$done/$total] $msg")
                }
            }
        })
        if (!quiet) printReport(report)
        if (strict && report.reviewPages.isNotEmpty()) return 4
        return 0
    }

    private fun info(a: List<String>): Int {
        val file = File(a.firstOrNull() ?: error("missing input PDF"))
        PdfBoxOps.open(file).use { doc ->
            val native = PdfBoxOps.extractNativeTexts(doc)
            println("${file.name}: ${doc.numberOfPages} page(s)")
            println("page | kind    | chars | words | meaningful | suspicious | action")
            native.forEachIndexed { idx, text ->
                val au = PageAudit.inspect(text)
                val action = if (au.kind == solutpdf.core.PageKind.DIGITAL) "keep text" else "OCR"
                println(
                    "%4d | %-7s | %5d | %5d | %9.2f | %10.2f | %s".format(
                        idx + 1, au.kind, au.chars, au.words, au.meaningfulRatio, au.suspiciousRatio, action,
                    ),
                )
            }
        }
        return 0
    }

    private fun ocrImage(cmd: String, a: List<String>): Int {
        var input: String? = null
        var out: String? = null
        var lang = OcrLanguage.LATIN
        var crop: String? = null
        var i = 0
        while (i < a.size) {
            when (a[i]) {
                "--out", "-o" -> out = a.getOrNull(++i)
                "--lang" -> lang = OcrLanguage.fromId(a.getOrNull(++i))
                "--crop" -> crop = a.getOrNull(++i)
                else -> input = a[i]
            }
            i++
        }
        val file = File(input ?: error("missing input image"))
        if (!file.isFile) error("input not found: ${file.path}")
        var img = PdfBoxOps.renderImageFile(file)
        if (cmd == "ocr-area") {
            val c = (crop ?: error("ocr-area needs --crop x,y,w,h")).split(",").map { it.trim().toInt() }
            require(c.size == 4) { "--crop expects x,y,w,h" }
            img = ImageOps.crop(img, c[0], c[1], c[2], c[3])
        }
        val models = SolutModels.fromDir(ModelLocator.resolve())
        val res = Converter.ocrImage(img, models, lang)
        val text = TextFormat.formatPage(res.lines, lang.id)
        if (out != null) File(out).writeText(text + "\n", Charsets.UTF_8) else println(text)
        System.err.println("-- ${res.lines.size} lines, mean confidence ${"%.2f".format(res.meanConfidence)}, ${res.elapsedMs} ms")
        return 0
    }

    fun printReport(report: ConvertReport) {
        println("${report.source.name} -> ${report.output.name} (${report.kind}) in ${"%.1f".format(report.totalMs / 1000.0)} s")
        println("page | source  | ocr | lines | chars | conf | ms   | notes")
        for (p in report.pages) {
            println(
                "%4d | %-7s | %-3s | %5d | %5d | %4.2f | %4d | %s".format(
                    p.pageNumber, p.kind, if (p.usedOcr) "yes" else "no", p.lines, p.chars, p.meanConfidence, p.elapsedMs,
                    p.notes.joinToString("; "),
                ),
            )
        }
        val ocr = report.ocrPages
        println(
            "summary: ${report.pages.size} page(s), ${ocr.size} OCR page(s), " +
                "${report.pages.size - ocr.size} native text page(s), " +
                "mean OCR confidence ${"%.2f".format(report.avgConfidence)}, " +
                "${report.reviewPages.size} page(s) flagged for review",
        )
    }
}
