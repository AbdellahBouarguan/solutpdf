package solutpdf.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Platform independent packed-ARGB image (0xAARRGGBB, row major).
 * Both Android Bitmaps and Desktop BufferedImages are converted to this at the edge,
 * so the whole OCR pipeline is shared.
 */
class RgbImage(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0) { "empty image" }
        require(argb.size == width * height) { "pixel buffer ${argb.size} != $width x $height" }
    }

    fun copyImage(): RgbImage = RgbImage(width, height, argb.copyOf())
}

object ImageOps {

    fun white(width: Int, height: Int): RgbImage = RgbImage(width, height, IntArray(width * height) { 0xFFFFFFFF.toInt() })

    fun crop(img: RgbImage, x: Int, y: Int, w: Int, h: Int): RgbImage {
        val x0 = x.coerceIn(0, img.width - 1)
        val y0 = y.coerceIn(0, img.height - 1)
        val x1 = (x + w).coerceIn(x0 + 1, img.width)
        val y1 = (y + h).coerceIn(y0 + 1, img.height)
        val out = IntArray((x1 - x0) * (y1 - y0))
        for (row in y0 until y1) {
            System.arraycopy(img.argb, row * img.width + x0, out, (row - y0) * (x1 - x0), x1 - x0)
        }
        return RgbImage(x1 - x0, y1 - y0, out)
    }

    /** Bilinear resize (align-corners=false). */
    fun resize(img: RgbImage, dstW: Int, dstH: Int): RgbImage {
        require(dstW > 0 && dstH > 0)
        if (dstW == img.width && dstH == img.height) return img.copyImage()
        val src = img.argb
        val sw = img.width
        val sh = img.height
        val out = IntArray(dstW * dstH)
        val xRatio = sw.toFloat() / dstW
        val yRatio = sh.toFloat() / dstH
        for (y in 0 until dstH) {
            val fy = (y + 0.5f) * yRatio - 0.5f
            val y0 = fy.toInt().coerceIn(0, sh - 1)
            val y1 = (y0 + 1).coerceAtMost(sh - 1)
            val wy = (fy - y0).coerceIn(0f, 1f)
            for (x in 0 until dstW) {
                val fx = (x + 0.5f) * xRatio - 0.5f
                val x0 = fx.toInt().coerceIn(0, sw - 1)
                val x1 = (x0 + 1).coerceAtMost(sw - 1)
                val wx = (fx - x0).coerceIn(0f, 1f)
                out[y * dstW + x] = bilinear(src[y0 * sw + x0], src[y0 * sw + x1], src[y1 * sw + x0], src[y1 * sw + x1], wx, wy)
            }
        }
        return RgbImage(dstW, dstH, out)
    }

    private fun bilinear(p00: Int, p10: Int, p01: Int, p11: Int, wx: Float, wy: Float): Int {
        val w00 = (1 - wx) * (1 - wy)
        val w10 = wx * (1 - wy)
        val w01 = (1 - wx) * wy
        val w11 = wx * wy
        val a = ((p00 ushr 24) and 0xFF) * w00 + ((p10 ushr 24) and 0xFF) * w10 + ((p01 ushr 24) and 0xFF) * w01 + ((p11 ushr 24) and 0xFF) * w11
        val r = ((p00 shr 16) and 0xFF) * w00 + ((p10 shr 16) and 0xFF) * w10 + ((p01 shr 16) and 0xFF) * w01 + ((p11 shr 16) and 0xFF) * w11
        val g = ((p00 shr 8) and 0xFF) * w00 + ((p10 shr 8) and 0xFF) * w10 + ((p01 shr 8) and 0xFF) * w01 + ((p11 shr 8) and 0xFF) * w11
        val b = (p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 + (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11
        return (a.roundToInt().coerceIn(0, 255) shl 24) or (r.roundToInt().coerceIn(0, 255) shl 16) or
            (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
    }

    fun rotate180(img: RgbImage): RgbImage {
        val n = img.argb.size
        val out = IntArray(n)
        for (i in 0 until n) out[n - 1 - i] = img.argb[i]
        return RgbImage(img.width, img.height, out)
    }

    /** Rotate clockwise by 90 degrees. */
    fun rotate90CW(img: RgbImage): RgbImage {
        val w = img.width
        val h = img.height
        val out = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                // (x, y) -> (h - 1 - y, x)
                out[x * h + (h - 1 - y)] = img.argb[y * w + x]
            }
        }
        return RgbImage(h, w, out)
    }

    /**
     * Resize + normalize straight into an NCHW float tensor (as expected by PaddleOCR ONNX models).
     * Channel order is BGR by default because PaddleOCR's preprocessing reads images with OpenCV.
     */
    fun toNchw(
        img: RgbImage,
        dstW: Int,
        dstH: Int,
        bgr: Boolean,
        mean: FloatArray,
        std: FloatArray,
        scale: Float,
    ): FloatArray {
        val plane = dstW * dstH
        val out = FloatArray(3 * plane)
        val src = img.argb
        val sw = img.width
        val sh = img.height
        val xRatio = sw.toFloat() / dstW
        val yRatio = sh.toFloat() / dstH
        val o0 = if (bgr) 2 else 0 // index of the channel stored in plane 0 (R=0,G=1,B=2 in ARGB int)
        val o2 = 2 - o0
        for (y in 0 until dstH) {
            val fy = (y + 0.5f) * yRatio - 0.5f
            val y0 = fy.toInt().coerceIn(0, sh - 1)
            val y1 = (y0 + 1).coerceAtMost(sh - 1)
            val wy = (fy - y0).coerceIn(0f, 1f)
            val rowBase = y * dstW
            for (x in 0 until dstW) {
                val fx = (x + 0.5f) * xRatio - 0.5f
                val x0 = fx.toInt().coerceIn(0, sw - 1)
                val x1 = (x0 + 1).coerceAtMost(sw - 1)
                val wx = (fx - x0).coerceIn(0f, 1f)
                val p00 = src[y0 * sw + x0]
                val p10 = src[y0 * sw + x1]
                val p01 = src[y1 * sw + x0]
                val p11 = src[y1 * sw + x1]
                val w00 = (1 - wx) * (1 - wy)
                val w10 = wx * (1 - wy)
                val w01 = (1 - wx) * wy
                val w11 = wx * wy
                val r = (((p00 shr 16) and 0xFF) * w00 + ((p10 shr 16) and 0xFF) * w10 + ((p01 shr 16) and 0xFF) * w01 + ((p11 shr 16) and 0xFF) * w11)
                val g = (((p00 shr 8) and 0xFF) * w00 + ((p10 shr 8) and 0xFF) * w10 + ((p01 shr 8) and 0xFF) * w01 + ((p11 shr 8) and 0xFF) * w11)
                val b = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 + (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11)
                val c0 = if (bgr) b else r
                val c2 = if (bgr) r else b
                val idx = rowBase + x
                out[idx] = (c0 * scale - mean[0]) / std[0]
                out[plane + idx] = (g * scale - mean[1]) / std[1]
                out[2 * plane + idx] = (c2 * scale - mean[2]) / std[2]
            }
        }
        return out
    }

    /**
     * Maps the destination rectangle (0,0)-(dstW,dstH) onto the source quad
     * [x0,y0, x1,y1, x2,y2, x3,y3] (TL,TR,BR,BL) with bilinear sampling.
     */
    fun perspectiveCrop(img: RgbImage, quad: FloatArray, dstW: Int, dstH: Int): RgbImage {
        val out = IntArray(dstW * dstH)
        val h = solveHomography(
            doubleArrayOf(0.0, 0.0, dstW.toDouble(), 0.0, dstW.toDouble(), dstH.toDouble(), 0.0, dstH.toDouble()),
            doubleArrayOf(
                quad[0].toDouble(), quad[1].toDouble(), quad[2].toDouble(), quad[3].toDouble(),
                quad[4].toDouble(), quad[5].toDouble(), quad[6].toDouble(), quad[7].toDouble(),
            ),
        )
        if (h == null) {
            return resize(crop(img, quad[0].toInt(), quad[1].toInt(), dstW, dstH), dstW, dstH)
        }
        val src = img.argb
        val sw = img.width
        val sh = img.height
        for (y in 0 until dstH) {
            val dy = y + 0.5
            for (x in 0 until dstW) {
                val dx = x + 0.5
                val den = h[6] * dx + h[7] * dy + 1.0
                val fx = ((h[0] * dx + h[1] * dy + h[2]) / den).toFloat() - 0.5f
                val fy = ((h[3] * dx + h[4] * dy + h[5]) / den).toFloat() - 0.5f
                val x0 = fx.toInt().coerceIn(0, sw - 1)
                val y0 = fy.toInt().coerceIn(0, sh - 1)
                val x1 = (x0 + 1).coerceAtMost(sw - 1)
                val y1 = (y0 + 1).coerceAtMost(sh - 1)
                val wx = (fx - x0).coerceIn(0f, 1f)
                val wy = (fy - y0).coerceIn(0f, 1f)
                out[y * dstW + x] = bilinear(src[y0 * sw + x0], src[y0 * sw + x1], src[y1 * sw + x0], src[y1 * sw + x1], wx, wy)
            }
        }
        return RgbImage(dstW, dstH, out)
    }

    /** Solves for h[0..7] with (X,Y) = (h0 x + h1 y + h2)/(h6 x + h7 y + 1), etc. Returns null if singular. */
    internal fun solveHomography(from: DoubleArray, to: DoubleArray): DoubleArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = from[2 * i]
            val y = from[2 * i + 1]
            val X = to[2 * i]
            val Y = to[2 * i + 1]
            val r1 = 2 * i
            val r2 = 2 * i + 1
            a[r1][0] = x; a[r1][1] = y; a[r1][2] = 1.0; a[r1][6] = -x * X; a[r1][7] = -y * X; a[r1][8] = X
            a[r2][3] = x; a[r2][4] = y; a[r2][5] = 1.0; a[r2][6] = -x * Y; a[r2][7] = -y * Y; a[r2][8] = Y
        }
        for (col in 0 until 8) {
            var pivot = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            if (abs(a[pivot][col]) < 1e-12) return null
            val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
            val div = a[col][col]
            for (c in col until 9) a[col][c] /= div
            for (r in 0 until 8) {
                if (r == col) continue
                val f = a[r][col]
                if (f == 0.0) continue
                for (c in col until 9) a[r][c] -= f * a[col][c]
            }
        }
        return DoubleArray(8) { a[it][8] }
    }

    /** Rotate by an arbitrary angle (radians, clockwise positive in image coordinates), expanding the canvas. */
    fun rotate(img: RgbImage, radians: Double): RgbImage {
        if (abs(radians) < 1e-4) return img.copyImage()
        val c = cos(radians)
        val s = sin(radians)
        val w = img.width
        val h = img.height
        val nw = ceil(abs(w * c) + abs(h * s)).toInt()
        val nh = ceil(abs(w * s) + abs(h * c)).toInt()
        val out = IntArray(nw * nh) { 0xFFFFFFFF.toInt() }
        val cxSrc = w / 2.0
        val cySrc = h / 2.0
        val cxDst = nw / 2.0
        val cyDst = nh / 2.0
        val src = img.argb
        for (y in 0 until nh) {
            for (x in 0 until nw) {
                val dx = x + 0.5 - cxDst
                val dy = y + 0.5 - cyDst
                // inverse rotation (clockwise dest -> counter-clockwise source)
                val sx = dx * c + dy * s + cxSrc - 0.5
                val sy = -dx * s + dy * c + cySrc - 0.5
                if (sx < -1 || sy < -1 || sx > w || sy > h) continue
                val x0 = sx.toInt().coerceIn(0, w - 1)
                val y0 = sy.toInt().coerceIn(0, h - 1)
                val x1 = (x0 + 1).coerceAtMost(w - 1)
                val y1 = (y0 + 1).coerceAtMost(h - 1)
                val wx = (sx - x0).toFloat().coerceIn(0f, 1f)
                val wy = (sy - y0).toFloat().coerceIn(0f, 1f)
                out[y * nw + x] = bilinear(src[y0 * w + x0], src[y0 * w + x1], src[y1 * w + x0], src[y1 * w + x1], wx, wy)
            }
        }
        return RgbImage(nw, nh, out)
    }
}
