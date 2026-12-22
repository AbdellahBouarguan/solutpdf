package solutpdf.core

import solutpdf.core.ocr.OcrPageResult

enum class PageKind { DIGITAL, SCANNED, BROKEN }

/** Signals from a page's embedded text layer (pdfmux-style audit). */
data class TextAudit(
    val chars: Int,
    val meaningful: Int,
    val suspicious: Int,
    val words: Int,
) {
    val meaningfulRatio: Float get() = if (chars == 0) 0f else meaningful.toFloat() / chars
    val suspiciousRatio: Float get() = if (chars == 0) 0f else suspicious.toFloat() / chars

    val kind: PageKind
        get() = when {
            chars < MIN_CHARS -> PageKind.SCANNED
            suspiciousRatio > 0.12f -> PageKind.BROKEN
            meaningfulRatio < 0.45f -> PageKind.BROKEN
            else -> PageKind.DIGITAL
        }

    companion object {
        const val MIN_CHARS = 25
    }
}

object PageAudit {

    fun inspect(nativeText: String): TextAudit {
        var chars = 0
        var meaningful = 0
        var suspicious = 0
        var words = 0
        var inWord = false
        for (ch in nativeText) {
            when (ch) {
                '\n', '\r', '\t', '\u000C' -> {
                    inWord = false
                    continue
                }
            }
            chars++
            when {
                Character.isLetterOrDigit(ch) -> {
                    meaningful++
                    if (!inWord) {
                        words++
                        inWord = true
                    }
                }
                Character.isWhitespace(ch) -> inWord = false
                else -> {
                    inWord = false
                    val type = Character.getType(ch)
                    if (type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt() ||
                        type == Character.PRIVATE_USE.toInt() || type == Character.SURROGATE.toInt() ||
                        type == Character.UNASSIGNED.toInt() || ch == '\uFFFD'
                    ) {
                        suspicious++
                    }
                }
            }
        }
        return TextAudit(chars, meaningful, suspicious, words)
    }

    /** OCR review flags (pdfmux-style): never silently accept a weak page. */
    fun reviewNotes(result: OcrPageResult): List<String> {
        val notes = ArrayList<String>()
        val textChars = result.lines.sumOf { it.text.length }
        if (result.lines.isEmpty()) {
            notes.add("no text detected (blank page or unrecognized scan)")
        } else {
            if (result.meanConfidence < 0.60f) notes.add("low mean confidence %.2f".format(result.meanConfidence))
            if (textChars < 20) notes.add("very little text ($textChars chars)")
            val short = result.lines.count { it.text.length <= 2 && it.confidence < 0.75f }
            if (short > maxOf(3, result.lines.size / 4)) notes.add("$short uncertain fragments")
        }
        return notes
    }
}
