package solutpdf.core.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import solutpdf.core.ImageOps
import solutpdf.core.ReadingOrder
import solutpdf.core.RgbImage
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Local PaddleOCR-style OCR engine (PP-OCR ONNX models via ONNX Runtime):
 *  1. DBNet text detection  -> probability map -> connected components -> PCA oriented boxes -> unclip
 *  2. optional text-line orientation classifier (0/180)
 *  3. CTC text recognition (batched, dynamic width)
 *  4. reading order (XY-cut) so multi-column pages come out right
 *
 * Runs unchanged on Android (onnxruntime-android) and Desktop (onnxruntime JVM).
 */
class PaddleOcrEngine(
    private val models: OcrModels,
    val language: OcrLanguage,
    threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
    private val detLimitSide: Int = 960,
    private val detThreshold: Float = 0.3f,
    private val detBoxThreshold: Float = 0.55f,
    private val unclipRatio: Float = 1.6f,
    private val recBatchSize: Int = 6,
    private val useCls: Boolean = true,
) : AutoCloseable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val sessions = ArrayList<OrtSession>(3)
    private val det: OrtSession
    private val rec: OrtSession
    private val cls: OrtSession?
    private val docOri: OrtSession?
    private val detInput: String
    private val recInput: String
    private val clsInput: String?
    private val docOriInput: String?
    private val chars: MutableList<String>
    val recClasses: Int

    init {
        val recModel = models.recFor(language)
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads.coerceAtLeast(1))
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setCPUArenaAllocator(false) // keep peak RSS predictable on phones
            setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
        }
        det = env.createSession(models.det.absolutePath, opts).also { sessions.add(it) }
        rec = env.createSession(recModel.model.absolutePath, opts).also { sessions.add(it) }
        cls = if (useCls && models.cls != null) env.createSession(models.cls.absolutePath, opts).also { sessions.add(it) } else null
        detInput = det.inputNames.first()
        recInput = rec.inputNames.first()
        clsInput = cls?.inputNames?.first()
        docOri = if (useCls && models.docOri != null) env.createSession(models.docOri.absolutePath, opts).also { sessions.add(it) } else null
        docOriInput = docOri?.inputNames?.first()

        val loaded = loadChars(recModel.dict)
        recClasses = (rec.outputInfo.values.first().info as ai.onnxruntime.TensorInfo).shape.last().toInt()
        // Classes = [blank] + dict + [space]. Reconcile with the model to be safe.
        while (loaded.size < recClasses) loaded.add(" ")
        if (loaded.size > recClasses) {
            chars = loaded.subList(0, recClasses).toMutableList()
        } else {
            chars = loaded
        }
    }

    private fun loadChars(dict: File): MutableList<String> {
        val raw = dict.readText(Charsets.UTF_8).split("\n").map { it.removeSuffix("\r") }.toMutableList()
        if (raw.isNotEmpty() && raw.last().isEmpty()) raw.removeAt(raw.size - 1)
        val out = ArrayList<String>(raw.size + 2)
        out.add("") // CTC blank
        out.addAll(raw)
        if (" " !in raw) out.add(" ")
        return out
    }

    private fun run(session: OrtSession, inputName: String, data: FloatArray, shape: LongArray): Pair<FloatArray, LongArray> {
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                val out = result.get(0) as OnnxTensor
                val buffer = out.floatBuffer
                val arr = FloatArray(buffer.remaining())
                buffer.get(arr)
                return arr to out.info.shape
            }
        }
    }

    internal class DetBox(val box: FloatArray, val score: Float)

    private fun detect(image: RgbImage): List<DetBox> {
        val srcW = image.width
        val srcH = image.height
        val ratio = min(1.0, detLimitSide.toDouble() / max(srcW, srcH))
        val rw = max(32, (srcW * ratio / 32.0).roundToInt() * 32)
        val rh = max(32, (srcH * ratio / 32.0).roundToInt() * 32)
        val data = ImageOps.toNchw(image, rw, rh, bgr = true, mean = DET_MEAN, std = DET_STD, scale = 1f / 255f)
        val (prob, shape) = run(det, detInput, data, longArrayOf(1, 3, rh.toLong(), rw.toLong()))
        val mapH = shape[2].toInt()
        val mapW = shape[3].toInt()
        val sx = srcW.toFloat() / mapW
        val sy = srcH.toFloat() / rh

        val n = mapW * mapH
        val visited = BooleanArray(n)
        val stack = IntArray(n)
        var comp = IntArray(4096)
        val boxes = ArrayList<DetBox>()
        val pageArea = srcW.toDouble() * srcH

        for (start in 0 until n) {
            if (visited[start] || prob[start] <= detThreshold) continue
            var sp = 0
            stack[sp++] = start
            visited[start] = true
            var count = 0
            var scoreSum = 0.0
            while (sp > 0) {
                val idx = stack[--sp]
                if (count == comp.size) comp = comp.copyOf(comp.size * 2)
                comp[count++] = idx
                scoreSum += prob[idx]
                val x = idx % mapW
                val y = idx / mapW
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= mapH) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx < 0 || nx >= mapW) continue
                        val ni = ny * mapW + nx
                        if (!visited[ni] && prob[ni] > detThreshold) {
                            visited[ni] = true
                            stack[sp++] = ni
                        }
                    }
                }
            }
            if (count < 6) continue
            val score = (scoreSum / count).toFloat()
            if (score < detBoxThreshold) continue

            // Oriented bounding box from image moments (PCA), then DB unclip.
            var sumX = 0.0
            var sumY = 0.0
            for (i in 0 until count) {
                val p = comp[i]
                sumX += p % mapW
                sumY += p / mapW
            }
            val mx = sumX / count
            val my = sumY / count
            var cxx = 0.0
            var cyy = 0.0
            var cxy = 0.0
            for (i in 0 until count) {
                val p = comp[i]
                val dx = (p % mapW) - mx
                val dy = (p / mapW) - my
                cxx += dx * dx
                cyy += dy * dy
                cxy += dx * dy
            }
            val theta = 0.5 * atan2(2 * cxy, cxx - cyy)
            var ux = cos(theta)
            var uy = sin(theta)
            // Orient the long axis: horizontal-ish lines read left->right, vertical-ish top->bottom.
            if (abs(ux) >= abs(uy)) {
                if (ux < 0) { ux = -ux; uy = -uy }
            } else {
                if (uy < 0) { ux = -ux; uy = -uy }
            }
            val vx = -uy
            val vy = ux

            var minU = Double.MAX_VALUE
            var maxU = -Double.MAX_VALUE
            var minV = Double.MAX_VALUE
            var maxV = -Double.MAX_VALUE
            for (i in 0 until count) {
                val p = comp[i]
                val px = (p % mapW).toDouble()
                val py = (p / mapW).toDouble()
                val pu = px * ux + py * uy
                val pv = px * vx + py * vy
                if (pu < minU) minU = pu
                if (pu > maxU) maxU = pu
                if (pv < minV) minV = pv
                if (pv > maxV) maxV = pv
            }
            var w = (maxU - minU) + 1.0
            var h = (maxV - minV) + 1.0
            if (w < 3 || h < 2) continue
            val cu = (minU + maxU + 1.0) / 2.0
            val cv = (minV + maxV + 1.0) / 2.0
            val cx = cu * ux + cv * vx
            val cy = cu * uy + cv * vy
            val d = (w * h) * unclipRatio / (2.0 * (w + h))
            w += 2 * d
            h += 2 * d
            val srcBoxW = w * sx
            val srcBoxH = h * sy
            if (srcBoxW * srcBoxH > 0.5 * pageArea) continue // photo/frame blob, not text
            if (srcBoxW < 3 || srcBoxH < 3) continue

            val hw = w / 2.0
            val hh = h / 2.0
            // TL, TR, BR, BL
            val box = FloatArray(8)
            fun put(i: Int, su: Double, sv: Double) {
                val px = cx + su * hw * ux + sv * hh * vx
                val py = cy + su * hw * uy + sv * hh * vy
                box[2 * i] = (px * sx).toFloat()
                box[2 * i + 1] = (py * sy).toFloat()
            }
            put(0, -1.0, -1.0)
            put(1, 1.0, -1.0)
            put(2, 1.0, 1.0)
            put(3, -1.0, 1.0)
            boxes.add(DetBox(box, score))
        }
        return boxes
    }

    private fun cropForBox(image: RgbImage, box: FloatArray): RgbImage {
        val cw = max(1, hypot((box[2] - box[0]).toDouble(), (box[3] - box[1]).toDouble()).roundToInt())
        val ch = max(1, hypot((box[6] - box[0]).toDouble(), (box[7] - box[1]).toDouble()).roundToInt())
        return ImageOps.perspectiveCrop(image, box, cw, ch)
    }

    /** Returns true if the classifier is >90% sure the crop is upside down. */
    private fun isUpsideDown(crop: RgbImage): Boolean {
        val session = cls ?: return false
        if (crop.width < 8 || crop.height < 8) return false
        val data = ImageOps.toNchw(crop, 160, 80, bgr = true, mean = CLS_MEAN, std = CLS_STD, scale = 1f / 255f)
        val (out, _) = run(session, clsInput!!, data, longArrayOf(1, 3, 80, 160))
        if (out.size < 2) return false
        return out[1] > out[0] && out[1] > 0.9f
    }

    private class RecItem(val index: Int, val crop: RgbImage, val width: Int)

    /**
     * Page orientation (documented labels 0/90/180/270 = clockwise angle of the page image).
     * Returns the clockwise rotation to apply to make the page upright: 0, 90, 180 or 270.
     */
    private fun pageRotation(image: RgbImage): Int {
        val session = docOri ?: return 0
        val shortSide = min(image.width, image.height).toFloat()
        if (shortSide < 32) return 0
        val scale = 256f / shortSide
        val rw = max(224, (image.width * scale).roundToInt())
        val rh = max(224, (image.height * scale).roundToInt())
        val resized = ImageOps.resize(image, rw, rh)
        val crop = ImageOps.crop(resized, (rw - 224) / 2, (rh - 224) / 2, 224, 224)
        val data = ImageOps.toNchw(crop, 224, 224, bgr = true, mean = DET_MEAN, std = DET_STD, scale = 1f / 255f)
        val (out, _) = run(session, docOriInput!!, data, longArrayOf(1, 3, 224, 224))
        if (out.size < 4) return 0
        val sum = out.take(4).sum()
        val isProb = out.take(4).all { it in 0f..1f } && abs(sum - 1f) < 0.05f
        val probs: FloatArray
        if (isProb) {
            probs = out.copyOf(4)
        } else {
            val m = out.take(4).max()
            var s = 0f
            probs = FloatArray(4) { i -> (kotlin.math.exp((out[i] - m).toDouble()).toFloat()).also { s += it } }
            for (i in 0 until 4) probs[i] /= s
        }
        var best = 0
        for (i in 1 until 4) if (probs[i] > probs[best]) best = i
        if (best == 0) return 0
        val sorted = probs.sortedDescending()
        // Sparse or noisy pages (e.g. a mostly blank Arabic scan) can get a confident-looking but
        // wrong label, so only rotate when the classifier is clearly sure: >= 0.80 and margin >= 0.20.
        if (sorted[0] < 0.80f || sorted[0] - sorted[1] < 0.20f) return 0
        // label = CW rotation of the page image -> rotate CW by (360 - label) to make it upright
        return ((4 - best) % 4) * 90
    }

    /** Maps a box from the upright (rotated) work image back to the original rendered image. */
    private fun unrotateBox(box: FloatArray, cwRotation: Int, origW: Int, origH: Int): FloatArray {
        if (cwRotation == 0) return box
        val w = origW.toFloat()
        val h = origH.toFloat()
        val out = FloatArray(8)
        var i = 0
        while (i < 8) {
            val xr = box[i]
            val yr = box[i + 1]
            when (cwRotation) {
                90 -> { out[i] = yr; out[i + 1] = h - xr }
                180 -> { out[i] = w - xr; out[i + 1] = h - yr }
                270 -> { out[i] = w - yr; out[i + 1] = xr }
                else -> { out[i] = xr; out[i + 1] = yr }
            }
            i += 2
        }
        return out
    }

    /** Full page OCR: page orientation -> detect -> crop -> line orient -> recognize -> reading order. */
    fun recognize(image: RgbImage): OcrPageResult {
        val t0 = System.nanoTime()
        val correction = pageRotation(image)
        val work: RgbImage = when (correction) {
            90 -> ImageOps.rotate90CW(image)
            180 -> ImageOps.rotate180(image)
            270 -> ImageOps.rotate90CW(ImageOps.rotate90CW(ImageOps.rotate90CW(image)))
            else -> image
        }
        val detBoxes = detect(work)
        if (detBoxes.isEmpty()) {
            return OcrPageResult(emptyList(), image.width, image.height, (System.nanoTime() - t0) / 1_000_000)
        }
        val crops = detBoxes.map { b ->
            val c = cropForBox(work, b.box)
            if (cls != null && isUpsideDown(c)) ImageOps.rotate180(c) else c
        }
        val sortedRecs = recognizeCropsOrdered(crops)
        val lines = ArrayList<OcrLine>(detBoxes.size)
        for (i in detBoxes.indices) {
            val (raw, conf) = sortedRecs[i]
            val fixed = if (language == OcrLanguage.ARABIC) RtlText.visualToLogical(raw) else raw
            val text = fixed.trim()
            if (text.isEmpty() || conf < 0.30f) continue
            lines.add(OcrLine(text, conf, unrotateBox(detBoxes[i].box, correction, image.width, image.height), detBoxes[i].box))
        }
        val ordered = ReadingOrder.order(lines, image.width, image.height)
        return OcrPageResult(ordered, image.width, image.height, (System.nanoTime() - t0) / 1_000_000)
    }

    /** Recognizes crops and returns results in the same order as [crops]. */
    private fun recognizeCropsOrdered(crops: List<RgbImage>): List<Pair<String, Float>> {
        val items = crops.mapIndexed { i, c ->
            val w = (ceil(48.0 * c.width / c.height / 8.0).toInt() * 8).coerceIn(16, 3200)
            RecItem(i, c, w)
        }.sortedBy { it.width }
        val results = arrayOfNulls<Pair<String, Float>>(crops.size)
        var start = 0
        while (start < items.size) {
            val end = min(items.size, start + recBatchSize)
            val batch = items.subList(start, end)
            val n = batch.size
            val wMax = batch.maxOf { it.width }
            val tensor = FloatArray(n * 3 * 48 * wMax)
            for ((bi, item) in batch.withIndex()) {
                val chw = ImageOps.toNchw(item.crop, item.width, 48, bgr = true, mean = REC_MEAN, std = REC_STD, scale = 1f / 127.5f)
                val plane = item.width * 48
                for (p in 0 until 3) {
                    for (row in 0 until 48) {
                        System.arraycopy(
                            chw, p * plane + row * item.width,
                            tensor, bi * 3 * 48 * wMax + p * 48 * wMax + row * wMax,
                            item.width,
                        )
                    }
                }
            }
            val (out, shape) = run(rec, recInput, tensor, longArrayOf(n.toLong(), 3, 48, wMax.toLong()))
            val steps = shape[1].toInt()
            val classes = shape[2].toInt()
            for (bi in 0 until n) {
                val sb = StringBuilder()
                var probSum = 0f
                var count = 0
                var prev = 0
                val base = bi * steps * classes
                for (t in 0 until steps) {
                    var best = 0
                    var bestP = out[base + t * classes]
                    for (c in 1 until classes) {
                        val p = out[base + t * classes + c]
                        if (p > bestP) {
                            bestP = p
                            best = c
                        }
                    }
                    if (best != 0 && best != prev) {
                        if (best < chars.size) {
                            sb.append(chars[best])
                            probSum += bestP
                            count++
                        }
                    }
                    prev = best
                }
                val conf = if (count == 0) 0f else probSum / count
                results[batch[bi].index] = sb.toString() to conf
            }
            start = end
        }
        return results.map { it ?: ("" to 0f) }
    }

    override fun close() {
        for (s in sessions) runCatching { s.close() }
        sessions.clear()
    }

    companion object {
        private val DET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val DET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)
        private val REC_MEAN = floatArrayOf(0.5f, 0.5f, 0.5f)
        private val REC_STD = floatArrayOf(0.5f, 0.5f, 0.5f)
        private val CLS_MEAN = floatArrayOf(0.5f, 0.5f, 0.5f)
        private val CLS_STD = floatArrayOf(0.5f, 0.5f, 0.5f)
    }
}
