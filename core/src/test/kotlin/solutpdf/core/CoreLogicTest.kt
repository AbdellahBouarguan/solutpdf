package solutpdf.core

import solutpdf.core.ocr.OcrLine
import solutpdf.core.ocr.RtlText
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreLogicTest {

    // ---------- RtlText ----------

    @Test
    fun `arabic visual order is reversed back to logical order`() {
        // visual order of "وثيقة تجريبية للتعرف الضوئي على الحروف"
        val visual = "فورحلا ىلع يئوضلا فرعتلل ةيبيرجت ةقيثو"
        assertEquals("وثيقة تجريبية للتعرف الضوئي على الحروف", RtlText.visualToLogical(visual))
    }

    @Test
    fun `rtl fix keeps numbers and latin runs readable`() {
        val visual = "2026 مقر" // reversed "رقم 2026"
        val logical = RtlText.visualToLogical(visual)
        assertTrue(logical.contains("2026"), "digits must stay in order: $logical")
        assertEquals("رقم 2026", logical)
        assertEquals("abc 5,12", RtlText.visualToLogical("5,12 abc"))
    }

    // ---------- Audit ----------

    @Test
    fun `empty page is scanned`() {
        val a = PageAudit.inspect("   \n\n  ")
        assertEquals(PageKind.SCANNED, a.kind)
    }

    @Test
    fun `normal text page is digital`() {
        val text = "The quick brown fox jumps over the lazy dog. Invoice 2026-0142, total 1,480.50 MAD.\n"
        val a = PageAudit.inspect(text)
        assertEquals(PageKind.DIGITAL, a.kind)
        assertTrue(a.meaningfulRatio > 0.7f)
    }

    @Test
    fun `garbage text layer is broken`() {
        val garbage = "\u0001\u0002\uFFFD" + "\u0003".repeat(40) + "ab"
        val a = PageAudit.inspect(garbage)
        assertEquals(PageKind.BROKEN, a.kind)
        assertTrue(a.suspiciousRatio > 0.12f)
    }

    @Test
    fun `ocr review flags weak pages instead of dropping them`() {
        val blank = solutpdf.core.ocr.OcrPageResult(emptyList(), 100, 100, 1)
        assertTrue(PageAudit.reviewNotes(blank).isNotEmpty())

        val weak = solutpdf.core.ocr.OcrPageResult(listOf(OcrLine("hello", 0.31f, floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 10f))), 100, 100, 1)
        val notes = PageAudit.reviewNotes(weak)
        assertTrue(notes.any { it.contains("confidence") })
        assertTrue(notes.any { it.contains("little text") })

        val strong = solutpdf.core.ocr.OcrPageResult(
            listOf(
                OcrLine("A confident line of recognized text that is long enough.", 0.97f, floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 10f)),
            ),
            100, 100, 1,
        )
        assertTrue(PageAudit.reviewNotes(strong).isEmpty())
    }

    // ---------- Reading order ----------

    private fun line(text: String, left: Float, top: Float, right: Float, bottom: Float) =
        OcrLine(text, 0.99f, floatArrayOf(left, top, right, top, right, bottom, left, bottom))

    @Test
    fun `two columns are read column by column`() {
        // Left column lines L1..L3, right column lines R1..R3 interleaved in input order.
        val lines = listOf(
            line("R1", 600f, 200f, 900f, 230f),
            line("L1", 100f, 200f, 450f, 230f),
            line("R2", 600f, 250f, 900f, 280f),
            line("L2", 100f, 250f, 450f, 280f),
            line("R3", 600f, 300f, 900f, 330f),
            line("L3", 100f, 300f, 450f, 330f),
        )
        val ordered = ReadingOrder.order(lines, 1000, 1400).map { it.text }
        assertEquals(listOf("L1", "L2", "L3", "R1", "R2", "R3"), ordered)
    }

    @Test
    fun `full width title comes before the columns`() {
        val lines = listOf(
            line("colA1", 100f, 300f, 450f, 330f),
            line("Title spanning the whole page", 100f, 100f, 900f, 150f),
            line("colB1", 600f, 300f, 900f, 330f),
            line("colA2", 100f, 350f, 450f, 380f),
            line("colB2", 600f, 350f, 900f, 380f),
        )
        val ordered = ReadingOrder.order(lines, 1000, 1400).map { it.text }
        assertEquals(listOf("Title spanning the whole page", "colA1", "colA2", "colB1", "colB2"), ordered)
    }

    @Test
    fun `format page joins words on the same visual row`() {
        val lines = listOf(
            line("Hello", 100f, 100f, 200f, 130f),
            line("world", 215f, 101f, 320f, 130f),
            line("Second line", 100f, 160f, 300f, 190f),
        )
        val text = TextFormat.formatPage(lines, "latin")
        assertEquals("Hello world\nSecond line", text)
    }

    @Test
    fun `format page merges cjk without spaces`() {
        val lines = listOf(
            line("文档", 100f, 100f, 180f, 130f),
            line("解析", 185f, 100f, 265f, 130f),
        )
        assertEquals("文档解析", TextFormat.formatPage(lines, "multi"))
    }

    // ---------- Text layer math ----------

    private fun hbox(left: Float, right: Float, top: Float, bottom: Float) =
        floatArrayOf(left, top, right, top, right, bottom, left, bottom)

    private fun vbox(left: Float, right: Float, top: Float, bottom: Float) =
        // vertical text line reading top -> bottom: the glyph tops are on the right, "below the line" is to the left
        floatArrayOf(right, top, right, bottom, left, bottom, left, top)

    @Test
    fun `horizontal line on a non rotated page`() {
        val p = TextLayerMath.place(hbox(100f, 300f, 100f, 130f), 600, 800, 0f, 0f, 600f, 800f, 0, 1f)!!
        // 0.18*30 = 5.4 above the bottom edge (130) => baseline y_from_top = 124.6 => user y = 800 - 124.6
        assertTrue(abs(p.ux - 100f) < 0.01f)
        assertTrue(abs(p.uy - (800f - 124.6f)) < 0.05f, "uy=${p.uy}")
        assertEquals(0f, p.angle)
        assertTrue(abs(p.fontSize - 24f) < 0.01f, "fontSize=${p.fontSize}")
        // target width 200 pt, natural width = 24 -> clamped to 500 %
        assertTrue(abs(p.hScalePct - 500f) < 0.01f)
    }

    @Test
    fun `horizontal displayed line maps to a vertical user-space baseline on rotated pages`() {
        // displayed page is 800 x 600 pt (crop 600x800 rotated)
        val imgW = 800; val imgH = 600
        val p90 = TextLayerMath.place(hbox(100f, 300f, 100f, 130f), imgW, imgH, 0f, 0f, 600f, 800f, 90, 0.5f)!!
        assertTrue(abs(p90.angle - (Math.PI / 2).toFloat()) < 1e-4f, "rot90 angle=${p90.angle}")
        assertTrue(abs(p90.fontSize - 24f) < 0.01f)
        val p180 = TextLayerMath.place(hbox(100f, 300f, 100f, 130f), 600, 800, 0f, 0f, 600f, 800f, 180, 0.5f)!!
        assertTrue(abs(p180.angle - Math.PI.toFloat()) < 1e-4f, "rot180 angle=${p180.angle}")
        val p270 = TextLayerMath.place(hbox(100f, 300f, 100f, 130f), imgW, imgH, 0f, 0f, 600f, 800f, 270, 0.5f)!!
        assertTrue(abs(p270.angle + (Math.PI / 2).toFloat()) < 1e-4f, "rot270 angle=${p270.angle}")
    }

    @Test
    fun `top-left corner maps to the expected user-space corner for every rotation`() {
        // displayed top-left corner in user space:
        // rot 0 -> (0, 800), rot 90 -> (0, 0), rot 180 -> (600, 800), rot 270 -> (600, 800)
        val expected = mapOf(
            0 to Pair(0f, 800f),   // displayed top-left = un-rotated top-left
            90 to Pair(0f, 0f),    // rotated 90 CW: un-rotated bottom-left moves to the top-left
            180 to Pair(600f, 0f), // rotated 180: un-rotated bottom-right moves to the top-left
            270 to Pair(600f, 800f), // rotated 90 CCW: un-rotated top-right moves to the top-left
        )
        for ((rot, exp) in expected) {
            val imgW = if (rot == 90 || rot == 270) 800 else 600
            val imgH = if (rot == 90 || rot == 270) 600 else 800
            val p = TextLayerMath.place(hbox(0f, 10f, 0f, 10f), imgW, imgH, 0f, 0f, 600f, 800f, rot, 1f)!!
            val dist = Math.hypot((p.ux - exp.first).toDouble(), (p.uy - exp.second).toDouble())
            assertTrue(dist < 12.0, "rot $rot: got (${p.ux}, ${p.uy}) expected near $exp")
        }
    }

    @Test
    fun `vertical text line on a rotated page becomes horizontal user-space text`() {
        // Sideways scan displayed on a /Rotate 90 page: the line runs top->bottom in the display.
        // Displayed page is 800 x 600 (crop 600x800 rotated 90), image 800x600 px (1 px = 1 pt).
        val p = TextLayerMath.place(vbox(400f, 430f, 100f, 300f), 800, 600, 0f, 0f, 600f, 800f, 90, 1f)!!
        assertTrue(abs(p.angle) < 1e-4f, "vertical displayed text on a rot90 page must be horizontal in user space, angle=${p.angle}")
        assertTrue(abs(p.fontSize - 24f) < 0.01f, "fontSize=${p.fontSize}")
    }

    @Test
    fun `skewed line angle follows the box direction`() {
        // line tilted 10 degrees clockwise in the display (y down)
        val a = Math.toRadians(10.0)
        val c = kotlin.math.cos(a).toFloat(); val s = kotlin.math.sin(a).toFloat()
        val len = 200f; val th = 30f
        val ox = 100f; val oy = 100f
        fun pt(u: Float, v: Float) = floatArrayOf(ox + u * c - v * s, oy + u * s + v * c)
        val tl = pt(0f, 0f); val tr = pt(len, 0f); val br = pt(len, th); val bl = pt(0f, th)
        val box = floatArrayOf(tl[0], tl[1], tr[0], tr[1], br[0], br[1], bl[0], bl[1])
        val p = TextLayerMath.place(box, 600, 800, 0f, 0f, 600f, 800f, 0, 0.25f)!!
        // display y is down, user space y is up -> angle is -10 degrees
        assertTrue(abs(p.angle - (-a).toFloat()) < 1e-3f, "angle=${p.angle}")
        assertTrue(abs(p.fontSize - 24f) < 0.05f, "fontSize=${p.fontSize}")
    }

    @Test
    fun `degenerate input is skipped`() {
        assertNull(TextLayerMath.place(hbox(0f, 0f, 0f, 10f), 600, 800, 0f, 0f, 600f, 800f, 0, 1f))
        assertNull(TextLayerMath.place(hbox(100f, 300f, 100f, 130f), 600, 800, 0f, 0f, 600f, 800f, 0, 0f))
    }
}
