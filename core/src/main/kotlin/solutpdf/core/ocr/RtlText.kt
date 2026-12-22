package solutpdf.core.ocr

/**
 * PaddleOCR's Arabic recognition head decodes characters in visual order (left-to-right across the
 * glyphs), so a line comes out with its letters and words reversed. This converts that visual order
 * back to logical order while keeping embedded numbers / Latin runs ("2026", "1,480.50", "PDF")
 * readable.
 */
object RtlText {

    private fun isLtrChar(c: Char): Boolean {
        if (c in 'A'..'Z' || c in 'a'..'z') return true
        if (c in '0'..'9') return true
        if (c in '\u0660'..'\u0669' || c in '\u06F0'..'\u06F9') return true // Arabic-Indic digits
        return c in ".,:/-+%$€£()[]" || c == '\u00A0'
    }

    fun visualToLogical(text: String): String {
        if (text.isEmpty()) return text
        val rev = text.reversed()
        val sb = StringBuilder(rev.length)
        var i = 0
        while (i < rev.length) {
            val c = rev[i]
            if (isLtrChar(c)) {
                var j = i
                while (j < rev.length && isLtrChar(rev[j])) j++
                val run = rev.substring(i, j)
                val hasAlnum = run.any { it.isLetterOrDigit() || it in '\u0660'..'\u0669' }
                sb.append(if (hasAlnum) run.reversed() else run)
                i = j
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
