package solutpdf.desktop

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import solutpdf.core.ocr.OcrLanguage
import solutpdf.core.ocr.SolutModels
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * End-to-end tests on the synthetic "hard scan" fixtures (see tools/make_fixtures.py).
 * They need the model packs (python3 tools/fetch_models.py) — skipped with a message otherwise.
 */
class ConvertIntegrationTest {

    private val fixtures: File = File(System.getProperty("solutpdf.fixtures") ?: "../fixtures")
    private val modelsDir: File = File(System.getProperty("solutpdf.models") ?: "../models")

    private fun models(): OcrModelsHolder? {
        if (!File(modelsDir, "det_small.onnx").isFile) {
            println("SKIP: models not found in ${modelsDir.absolutePath}")
            return null
        }
        return OcrModelsHolder()
    }

    private class OcrModelsHolder {
        val models = SolutModels.fromDir(File(System.getProperty("solutpdf.models") ?: "../models"))
    }

    private fun out(name: String): File {
        val dir = File("build/test-out").apply { mkdirs() }
        return File(dir, name)
    }

    @Test
    fun `scanned english pdf converts to accurate txt`() {
        val h = models() ?: return
        val src = File(fixtures, "scan_en.pdf")
        assertTrue(src.isFile, "missing fixture $src")
        val o = out("scan_en.txt")
        val report = Converter.convert(src, o, ConvertOptions(OutputKind.TXT, OcrLanguage.LATIN), h.models, threads = 2)
        assertEquals(2, report.pages.size)
        assertTrue(report.pages.all { it.usedOcr })
        assertTrue(report.avgConfidence > 0.85f, "confidence ${report.avgConfidence}")
        val text = o.readText()
        assertTrue(text.contains("quick brown fox", ignoreCase = true), text.take(300))
        assertTrue(text.contains("2026-0142"), "invoice number missing:\n$text")
        assertTrue(text.contains("Checklist"), "second page missing:\n$text")
        assertTrue(report.reviewPages.isEmpty(), "unexpected review pages: ${report.reviewPages}")
    }

    @Test
    fun `scanned pdf becomes searchable pdf with original pages kept`() {
        val h = models() ?: return
        val src = File(fixtures, "scan_en.pdf")
        val o = out("scan_en-searchable.pdf")
        val report = Converter.convert(src, o, ConvertOptions(OutputKind.SEARCHABLE_PDF, OcrLanguage.LATIN), h.models, threads = 2)
        assertEquals(2, report.pages.size)
        assertTrue(o.length() > 0)
        Loader.loadPDF(o).use { doc ->
            assertEquals(2, doc.numberOfPages)
            val text = PDFTextStripper().apply { sortByPosition = true }.getText(doc)
            assertTrue(text.contains("quick brown fox", ignoreCase = true), text.take(300))
            assertTrue(text.contains("2026-0142"), "invoice number missing in PDF layer")
            // original image-only page resources are still there (no rasterisation/re-encoding)
            val res = doc.getPage(0).resources
            assertTrue(res.xObjectNames.any(), "page 0 lost its image XObject")
        }
    }

    @Test
    fun `french two column scan keeps reading order`() {
        val h = models() ?: return
        val src = File(fixtures, "scan_fr_2col.pdf")
        val o = out("scan_fr.txt")
        val report = Converter.convert(src, o, ConvertOptions(OutputKind.TXT, OcrLanguage.LATIN), h.models, threads = 2)
        assertTrue(report.pages[0].usedOcr)
        val text = o.readText()
        val leftStart = text.indexOf("La reconnaissance", ignoreCase = true)
        val rightStart = text.indexOf("Deuxième colonne", ignoreCase = true)
        assertTrue(leftStart >= 0, "left column text missing:\n$text")
        assertTrue(rightStart > leftStart, "right column should come after the whole left column:\n$text")
        assertTrue(text.contains("activité", ignoreCase = true), "French accents missing")
        assertTrue(text.contains("œuvre") || text.contains("œuvre".uppercase()), "œ missing:\n$text")
    }

    @Test
    fun `arabic scan converts to logical order text`() {
        val h = models() ?: return
        val src = File(fixtures, "scan_ar.pdf")
        if (!src.isFile || !h.models.supports(OcrLanguage.ARABIC)) return
        val o = out("scan_ar.txt")
        val report = Converter.convert(src, o, ConvertOptions(OutputKind.TXT, OcrLanguage.ARABIC), h.models, threads = 2)
        val text = o.readText()
        // The page-orientation classifier must NOT rotate this sparse upright page.
        assertTrue(report.pages[0].meanConfidence > 0.85f, "Arabic page confidence dropped: ${report.pages[0]} notes=${report.pages[0].notes}\n$text")
        assertTrue(text.contains("وثيقة تجريبية"), "Arabic logical order wrong:\n$text")
        assertTrue(text.contains("الحروف"), "Arabic last word of title missing:\n$text")
        assertTrue(text.contains("يجب أن يعمل"), "Arabic second line garbled:\n$text")
        assertTrue(text.contains("الملفات الممسوحة"), "Arabic third line missing:\n$text")
        val iTitle = text.indexOf("وثيقة تجريبية")
        val iSecond = text.indexOf("يجب أن يعمل")
        val iThird = text.indexOf("الملفات الممسوحة")
        assertTrue(iTitle in 0 until iSecond && iSecond < iThird, "Arabic reading order wrong:\n$text")
    }

    @Test
    fun `digital pdf pages are kept without ocr`() {
        val h = models() ?: return
        val digital = out("digital.pdf")
        PDDocument().use { doc ->
            val page = org.apache.pdfbox.pdmodel.PDPage()
            doc.addPage(page)
            val font = org.apache.pdfbox.pdmodel.font.PDType1Font(
                org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA,
            )
            org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(font, 14f)
                cs.newLineAtOffset(72f, 720f)
                cs.showText("This digital document already contains selectable text for the audit test.")
                cs.endText()
            }
            doc.save(digital)
        }
        val o = out("digital.txt")
        val report = Converter.convert(digital, o, ConvertOptions(OutputKind.TXT, OcrLanguage.LATIN), h.models, threads = 2)
        assertEquals(1, report.pages.size)
        assertFalse(report.pages[0].usedOcr, "digital page should not be OCR'd")
        assertTrue(o.readText().contains("already contains selectable text"))
        assertEquals(0, report.ocrPages.size)

        // searchable-PDF mode must leave an all-digital PDF untouched (copy through)
        val o2 = out("digital-searchable.pdf")
        val report2 = Converter.convert(digital, o2, ConvertOptions(OutputKind.SEARCHABLE_PDF, OcrLanguage.LATIN), h.models, threads = 2)
        assertEquals(0, report2.ocrPages.size)
        assertTrue(o2.isFile && o2.length() > 0)
    }

    @Test
    fun `text layer aligns with the scan on rotated pages`() {
        val h = models() ?: return
        val src = File(fixtures, "scan_en.pdf")
        for (rot in listOf(90, 180, 270)) {
            val rotated = out("rot$rot.pdf")
            Loader.loadPDF(src).use { doc ->
                doc.removePage(1)
                doc.getPage(0).rotation = rot
                doc.save(rotated)
            }
            val result = out("rot$rot-searchable.pdf")
            val report = Converter.convert(rotated, result, ConvertOptions(OutputKind.SEARCHABLE_PDF, OcrLanguage.LATIN), h.models, threads = 2)
            assertTrue(report.pages[0].usedOcr, "rot $rot: page should be OCR'd")
            assertTrue(report.reviewPages.isEmpty(), "rot $rot: unexpected review flags ${report.reviewPages}")

            // 1) the invisible text is extractable and in the right words
            Loader.loadPDF(result).use { doc ->
                val text = PDFTextStripper().apply { sortByPosition = true }.getText(doc)
                assertTrue(text.contains("quick brown fox", ignoreCase = true), "rot $rot: text missing:\n${text.take(300)}")
                assertTrue(text.contains("2026-0142"), "rot $rot: invoice number missing")

                // 2) text runs horizontally in the scan's own frame (not sideways letters)
                val content = doc.getPage(0).contents.readBytes().toString(Charsets.ISO_8859_1)
                val tms = Regex("""([-\d.]+) ([-\d.]+) ([-\d.]+) ([-\d.]+) ([-\d.]+) ([-\d.]+) Tm""").findAll(content).map { it.groupValues }.toList()
                assertTrue(tms.size >= 6, "rot $rot: expected >= 6 text lines, got ${tms.size}")
                assertTrue(tms.all { it[1].toFloat() > 0.9f && kotlin.math.abs(it[2].toFloat()) < 0.15f }, "rot $rot: text layer is not horizontal in the scan frame: " + tms.joinToString(" | ") { it.drop(1).joinToString(",") })
            }

            // 3) geometric alignment: paint the invisible text red and check it sits on the scan's ink
            val (redCount, redLum, allLum) = inkAlignmentScore(rotated, result)
            assertTrue(redCount > 3000, "rot $rot: too few visible text pixels ($redCount)")
            assertTrue(redLum < allLum * 0.86f, "rot $rot: text layer does not sit on the scan's ink (redLum=$redLum allLum=$allLum)")
        }
    }

    /**
     * Renders the page once with the invisible text layer painted red and once as the plain scan.
     * Returns (red pixel count, mean scan luminance under red pixels, mean scan luminance overall).
     */
    private fun inkAlignmentScore(scanPdf: File, searchablePdf: File): Triple<Int, Double, Double> {
        val scale = 1f // 72 dpi renders the A4 page at ~595x842 px: plenty for an alignment check
        val scanImg = Loader.loadPDF(scanPdf).use { doc ->
            org.apache.pdfbox.rendering.PDFRenderer(doc).renderImage(0, scale, org.apache.pdfbox.rendering.ImageType.RGB)
        }
        val debugImg = Loader.loadPDF(searchablePdf).use { doc ->
            val page = doc.getPage(0)
            val raw = page.contents.readBytes().toString(Charsets.ISO_8859_1)
            val debug = raw.replace("3 Tr", "0 Tr").replace("BT\n", "BT\n1 0 0 rg\n").replace("BT\r\n", "BT\r\n1 0 0 rg\r\n")
            page.setContents(org.apache.pdfbox.pdmodel.common.PDStream(doc, debug.toByteArray(Charsets.ISO_8859_1).inputStream()))
            org.apache.pdfbox.rendering.PDFRenderer(doc).renderImage(0, scale, org.apache.pdfbox.rendering.ImageType.RGB)
        }
        var redCount = 0
        var redSum = 0.0
        var allSum = 0.0
        val w = minOf(scanImg.width, debugImg.width)
        val h = minOf(scanImg.height, debugImg.height)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = scanImg.getRGB(x, y)
                val lum = 0.30 * ((p shr 16) and 0xFF) + 0.59 * ((p shr 8) and 0xFF) + 0.11 * (p and 0xFF)
                allSum += lum
                val d = debugImg.getRGB(x, y)
                val r = (d shr 16) and 0xFF
                val g = (d shr 8) and 0xFF
                val b = d and 0xFF
                if (r > 130 && g < 100 && b < 100) {
                    redCount++
                    redSum += lum
                }
            }
        }
        return Triple(redCount, if (redCount == 0) 255.0 else redSum / redCount, allSum / (w * h))
    }
}
