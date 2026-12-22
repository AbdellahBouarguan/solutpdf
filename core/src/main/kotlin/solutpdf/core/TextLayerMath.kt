package solutpdf.core

import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

/**
 * Shared math for placing an invisible text run on a PDF page so it lines up with an OCR box
 * taken from a rendered page image.
 *
 * Handles:
 *  - every page /Rotate value (0, 90, 180, 270)
 *  - CropBox / MediaBox offsets
 *  - text lines that are horizontal, vertical (sideways scans) or slightly skewed, because the
 *    baseline direction is derived from the OCR box corners (TL -> TR) instead of assuming
 *    horizontal text.
 *
 * Coordinate frames:
 *  - image: pixels, origin top-left, y down
 *  - displayed page: points, origin top-left as the user sees the page, y down
 *  - PDF user space: points, origin bottom-left, y up
 */
object TextLayerMath {

    data class Placed(
        val ux: Float,       // start of baseline in PDF user space (points)
        val uy: Float,
        val angle: Float,    // text direction in user space (radians, counter-clockwise)
        val fontSize: Float, // points
        val hScalePct: Float,
    )

    /**
     * @param box OCR box corners TL, TR, BR, BL in image pixels: [x0,y0, x1,y1, x2,y2, x3,y3]
     * @param widthPerPt font advance width of the string at font size 1 (getStringWidth(text)/1000)
     * @param rotation page /Rotate normalised to 0/90/180/270
     */
    fun place(
        box: FloatArray,
        imgW: Int,
        imgH: Int,
        cropX: Float,
        cropY: Float,
        cropW: Float,
        cropH: Float,
        rotation: Int,
        widthPerPt: Float,
    ): Placed? {
        if (imgW <= 0 || imgH <= 0 || cropW <= 0f || cropH <= 0f) return null
        val rot = ((rotation % 360) + 360) % 360
        val landscapeDisplay = rot == 90 || rot == 270
        val displayWpt = if (landscapeDisplay) cropH else cropW
        val displayHpt = if (landscapeDisplay) cropW else cropH
        val kx = displayWpt / imgW      // image px -> displayed points (x)
        val ky = displayHpt / imgH      // image px -> displayed points (y, down)

        // OCR box in displayed points (origin top-left, y down)
        val tlX = box[0] * kx; val tlY = box[1] * ky
        val trX = box[2] * kx; val trY = box[3] * ky
        val blX = box[6] * kx; val blY = box[7] * ky

        val dirX = trX - tlX
        val dirY = trY - tlY
        val dirLen = hypot(dirX, dirY)
        if (dirLen < 0.5f) return null
        val tx = dirX / dirLen
        val ty = dirY / dirLen
        // "down" relative to the text line: for horizontal text (1,0) -> (0,1)
        val nx = -ty
        val ny = tx
        val thickness = max(1f, (blX - tlX) * nx + (blY - tlY) * ny)

        // Baseline start: slightly above the bottom edge of the box (boxes include descenders)
        val baseX = tlX + thickness * nx * 0.82f
        val baseY = tlY + thickness * ny * 0.82f

        val cx0 = cropX
        val cy0 = cropY
        val cx1 = cropX + cropW
        val cy1 = cropY + cropH

        // Displayed points -> PDF user space.
        // The displayed page is the un-rotated page (crop box, y up) rotated clockwise by /Rotate:
        //   0   : (dx, dy)      -> (dx, H - dy)
        //   90  : (dx, dy)      -> (dy, dx)
        //   180 : (dx, dy)      -> (W - dx, dy)
        //   270 : (dx, dy)      -> (W - dy, H - dx)
        fun toUser(dx: Float, dyTop: Float): Pair<Float, Float> = when (rot) {
            90 -> (cx0 + dyTop) to (cy0 + dx)
            180 -> (cx1 - dx) to (cy0 + dyTop)
            270 -> (cx1 - dyTop) to (cy1 - dx)
            else -> (cx0 + dx) to (cy0 + displayHpt - dyTop)
        }

        val (ux, uy) = toUser(baseX, baseY)
        val (ux2, uy2) = toUser(baseX + tx, baseY + ty)
        val angle = atan2(uy2 - uy, ux2 - ux)

        val fontSize = (0.80f * thickness).coerceAtLeast(3f)
        val natural = widthPerPt * fontSize
        if (natural <= 0f) return null
        val hScale = (100f * dirLen / natural).coerceIn(8f, 500f)
        return Placed(ux, uy, angle, fontSize, hScale)
    }
}
