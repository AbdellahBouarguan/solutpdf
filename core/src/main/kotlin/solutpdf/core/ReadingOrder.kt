package solutpdf.core

import solutpdf.core.ocr.OcrLine
import kotlin.math.max

/**
 * Recursive XY-cut reading order: finds whitespace gutters between columns first, then between
 * rows, so multi-column pages are read column by column instead of interleaved line by line.
 */
object ReadingOrder {

    fun order(lines: List<OcrLine>, pageWidth: Int, pageHeight: Int): List<OcrLine> {
        if (lines.size <= 1) return lines
        val ordered = xyCut(lines.indices.toList(), lines, pageWidth, depth = 0)
        return ordered.map { lines[it] }
    }

    private fun medianHeight(ids: List<Int>, lines: List<OcrLine>): Float {
        val hs = ids.map { lines[it].height }.sorted()
        return hs[hs.size / 2].coerceAtLeast(4f)
    }

    private fun xyCut(ids: List<Int>, lines: List<OcrLine>, pageWidth: Int, depth: Int): List<Int> {
        if (ids.size <= 1 || depth > 60) return ids
        val medH = medianHeight(ids, lines)
        val gapX = max(8f, medH * 0.9f)

        // 1) vertical cut: widest empty gutter between x-intervals
        val byX = ids.sortedBy { lines[it].left }
        var maxRight = lines[byX[0]].right
        var bestGap = 0f
        var split = -1
        for (i in 1 until byX.size) {
            val l = lines[byX[i]].left
            val gap = l - maxRight
            if (gap > bestGap) {
                bestGap = gap
                split = i
            }
            if (lines[byX[i]].right > maxRight) maxRight = lines[byX[i]].right
        }
        if (bestGap >= gapX && split > 0) {
            val left = xyCut(byX.subList(0, split), lines, pageWidth, depth + 1)
            val right = xyCut(byX.subList(split, byX.size), lines, pageWidth, depth + 1)
            return left + right
        }

        // 2) horizontal cut: widest empty band between y-intervals
        val byY = ids.sortedBy { lines[it].top }
        var maxBottom = lines[byY[0]].bottom
        var bestYGap = 0f
        var splitY = -1
        for (i in 1 until byY.size) {
            val t = lines[byY[i]].top
            val gap = t - maxBottom
            if (gap > bestYGap) {
                bestYGap = gap
                splitY = i
            }
            if (lines[byY[i]].bottom > maxBottom) maxBottom = lines[byY[i]].bottom
        }
        val gapY = max(2f, medH * 0.08f)
        if (bestYGap >= gapY && splitY > 0) {
            val top = xyCut(byY.subList(0, splitY), lines, pageWidth, depth + 1)
            val bottom = xyCut(byY.subList(splitY, byY.size), lines, pageWidth, depth + 1)
            return top + bottom
        }

        // 3) overlapping boxes: top-to-bottom, then left-to-right
        return ids.sortedWith(compareBy({ lines[it].centerY }, { lines[it].left }))
    }
}

/** Turns ordered OCR boxes into readable plain text. */
object TextFormat {

    fun isCjk(ch: Char): Boolean {
        val block = Character.UnicodeBlock.of(ch)
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
            block == Character.UnicodeBlock.HIRAGANA ||
            block == Character.UnicodeBlock.KATAKANA ||
            block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
            block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
    }

    fun formatPage(lines: List<OcrLine>, language: String): String {
        if (lines.isEmpty()) return ""
        val medH = lines.map { it.height }.sorted()[lines.size / 2].coerceAtLeast(4f)
        val cjkLang = language == "multi"
        val sb = StringBuilder()
        var prevRow: MutableList<OcrLine> = mutableListOf()
        var prevBottom = Float.NaN

        fun flushRow() {
            if (prevRow.isEmpty()) return
            prevRow.sortBy { it.left }
            for (i in prevRow.indices) {
                if (i > 0) {
                    val a = prevRow[i - 1]
                    val b = prevRow[i]
                    val gap = b.left - a.right
                    val bothCjk = cjkLang && isCjk(a.text.last()) && isCjk(b.text.first())
                    when {
                        bothCjk -> {}
                        gap > medH * 2.5f -> sb.append("    ")
                        else -> sb.append(' ')
                    }
                }
                sb.append(prevRow[i].text)
            }
            val lastBottom = prevRow.maxOf { it.bottom }
            prevBottom = lastBottom
            prevRow = mutableListOf()
        }

        for (line in lines) {
            if (prevRow.isNotEmpty()) {
                val ref = prevRow.last()
                val sameRow = kotlin.math.abs(line.centerY - ref.centerY) <= 0.6f * max(ref.height, line.height)
                if (sameRow) {
                    prevRow.add(line)
                    continue
                }
                flushRow()
                val gap = line.top - prevBottom
                if (gap > medH * 1.3f) sb.append("\n\n") else sb.append('\n')
            }
            prevRow.add(line)
        }
        flushRow()
        return sb.toString()
    }

    /** Formats all pages with a small page marker when there is more than one page. */
    fun formatDocument(pages: List<Pair<Int, String>>): String {
        if (pages.size == 1) return pages[0].second.trimEnd() + "\n"
        val sb = StringBuilder()
        for ((pageNo, text) in pages) {
            sb.append("===== Page ").append(pageNo).append(" =====\n")
            sb.append(text.trim()).append("\n\n")
        }
        return sb.toString().trimEnd() + "\n"
    }
}
