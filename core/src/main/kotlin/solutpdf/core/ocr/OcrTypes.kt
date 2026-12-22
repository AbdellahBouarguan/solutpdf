package solutpdf.core.ocr

import java.io.File

/** Languages exposed by SolutPDF. Each maps to one PaddleOCR recognition head. */
enum class OcrLanguage(val id: String, val label: String, val recName: String) {
    LATIN("latin", "English / Français", "rec_latin"),
    ARABIC("arabic", "العربية (Arabic)", "rec_arabic"),
    MULTI("multi", "中文 · 日本語 · 한국어 · 50+", "rec_v6_small");

    companion object {
        fun fromId(id: String?): OcrLanguage = entries.firstOrNull { it.id == id } ?: LATIN
    }
}

/**
 * A recognized text box.
 * [box] holds 4 corners in the original rendered image (pixels): TL, TR, BR, BL
 * (x0,y0, x1,y1, x2,y2, x3,y3), oriented so the text reads from TL to TR. It is used to place the
 * invisible PDF text layer and may be sideways/upside-down when the scanned page was.
 * [layoutBox] holds the same box in the upright OCR frame (used for reading order and formatting).
 */
data class OcrLine(
    val text: String,
    val confidence: Float,
    val box: FloatArray,
    val layoutBox: FloatArray = box,
) {
    val left: Float get() = minOf(layoutBox[0], layoutBox[2], layoutBox[4], layoutBox[6])
    val right: Float get() = maxOf(layoutBox[0], layoutBox[2], layoutBox[4], layoutBox[6])
    val top: Float get() = minOf(layoutBox[1], layoutBox[3], layoutBox[5], layoutBox[7])
    val bottom: Float get() = maxOf(layoutBox[1], layoutBox[3], layoutBox[5], layoutBox[7])
    val centerY: Float get() = (top + bottom) / 2f
    val height: Float get() = bottom - top
    val width: Float get() = right - left

    override fun equals(other: Any?): Boolean = this === other || (other is OcrLine && text == other.text && box.contentEquals(other.box))
    override fun hashCode(): Int = 31 * text.hashCode() + box.contentHashCode()
}

data class OcrPageResult(
    val lines: List<OcrLine>,
    val width: Int,
    val height: Int,
    val elapsedMs: Long,
) {
    val meanConfidence: Float
        get() = if (lines.isEmpty()) 0f else lines.sumOf { it.confidence.toDouble() }.toFloat() / lines.size
}

/** A recognition head: ONNX model + its character dictionary. */
class RecModel(val model: File, val dict: File)

class OcrModels(
    val det: File,
    val cls: File?,
    val rec: Map<OcrLanguage, RecModel>,
    val docOri: File? = null,
) {
    fun recFor(language: OcrLanguage): RecModel =
        rec[language] ?: rec.values.firstOrNull() ?: error("No recognition model available")

    fun supports(language: OcrLanguage): Boolean = rec.containsKey(language)
}

/**
 * Convention for the model files on disk (see tools/fetch_models.py):
 *   <dir>/det_small.onnx (or det_tiny.onnx)
 *   <dir>/rec_latin.onnx + rec_latin.dict.txt
 *   <dir>/rec_arabic.onnx + rec_arabic.dict.txt
 *   <dir>/rec_v6_small.onnx + rec_v6_small.dict.txt
 *   <dir>/cls_line.onnx (optional, 0/180 text-line orientation)
 *   <dir>/doc_ori.onnx  (optional, 0/90/180/270 page orientation)
 */
object SolutModels {
    fun fromDir(dir: File, detPreference: List<String> = listOf("det_small", "det_tiny", "det_medium")): OcrModels {
        require(dir.isDirectory) { "Models directory not found: ${dir.absolutePath}. Run tools/fetch_models.py" }
        val det = detPreference.map { File(dir, "$it.onnx") }.firstOrNull { it.isFile }
            ?: error("No detection model in ${dir.absolutePath} (expected det_small.onnx)")
        val rec = LinkedHashMap<OcrLanguage, RecModel>()
        for (lang in OcrLanguage.entries) {
            val m = File(dir, "${lang.recName}.onnx")
            val d = File(dir, "${lang.recName}.dict.txt")
            if (m.isFile && d.isFile) rec[lang] = RecModel(m, d)
        }
        require(rec.isNotEmpty()) { "No recognition model in ${dir.absolutePath}" }
        val cls = File(dir, "cls_line.onnx").takeIf { it.isFile }
        val docOri = File(dir, "doc_ori.onnx").takeIf { it.isFile }
        return OcrModels(det, cls, rec, docOri)
    }
}
