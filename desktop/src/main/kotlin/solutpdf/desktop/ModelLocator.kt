package solutpdf.desktop

import java.io.File

/** Finds the OCR model pack: explicit property -> ./models -> bundled resources -> ~/.cache. */
object ModelLocator {
    val BUNDLED = listOf(
        "det_small.onnx", "cls_line.onnx",
        "rec_latin.onnx", "rec_latin.dict.txt",
        "rec_arabic.onnx", "rec_arabic.dict.txt",
        "rec_v6_small.onnx", "rec_v6_small.dict.txt", "doc_ori.onnx",
    )

    fun hasModels(dir: File): Boolean = File(dir, "det_small.onnx").isFile

    fun resolve(): File {
        System.getProperty("solutpdf.models")?.let { File(it) }?.takeIf { hasModels(it) }?.let { return it }
        System.getenv("SOLUTPDF_MODELS")?.let { File(it) }?.takeIf { hasModels(it) }?.let { return it }
        for (cand in listOf(File("models"), File("../models"), File("../../models"))) {
            if (hasModels(cand)) return cand.absoluteFile
        }
        val cache = File(System.getProperty("user.home"), ".cache/solutpdf/models")
        cache.mkdirs()
        for (name in BUNDLED) {
            val out = File(cache, name)
            if (out.isFile && out.length() > 1024) continue
            val res = ModelLocator::class.java.getResourceAsStream("/solutpdf/models/$name") ?: continue
            res.use { input -> out.outputStream().use { input.copyTo(it) } }
        }
        if (hasModels(cache)) return cache
        error("OCR models not found. Run: python3 tools/fetch_models.py")
    }
}
