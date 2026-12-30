package io.github.asvkarthick.cameraisp.render

import kotlin.math.abs
import kotlin.math.min

/**
 * How a camera buffer becomes an upright picture.
 *
 * Coordinates are normalised to 0..1. "Buffer" has its origin at the first pixel in memory
 * (y down). "GL" is the upright image with y up, as OpenGL expects it.
 *
 * Maps GL (u, v) to buffer (s, t):  s = a*u + b*v + c,  t = d*u + e*v + f
 */
data class FrameGeometry(
    val width: Int,
    val height: Int,
    private val a: Float, private val b: Float, private val c: Float,
    private val d: Float, private val e: Float, private val f: Float,
) {
    /** Column-major 4x4 matrix for the vertex shader. */
    fun textureMatrix() = floatArrayOf(
        a, d, 0f, 0f,
        b, e, 0f, 0f,
        0f, 0f, 1f, 0f,
        c, f, 0f, 1f,
    )

    /**
     * Position in the upright image (y down) of a point in the camera buffer. Use it to draw
     * detections made on the unrotated CPU analysis frames. Writes x, y to [out].
     */
    fun bufferToUpright(s: Float, t: Float, out: FloatArray) {
        val det = a * e - b * d
        out[0] = (e * (s - c) - b * (t - f)) / det
        out[1] = 1f - (a * (t - f) - d * (s - c)) / det
    }

    companion object {
        /**
         * @param m matrix from SurfaceTexture.getTransformMatrix(). It turns the image upright for
         *   the device's natural orientation, and the camera service also mirrors front cameras in it.
         * @param displayRotation Surface.ROTATION_* value (0..3, number of quarter turns)
         * @param mirror whether the result shall be a mirror image
         */
        fun of(m: FloatArray, bufferWidth: Int, bufferHeight: Int, displayRotation: Int, mirror: Boolean): FrameGeometry {
            // SurfaceTexture matrices contain one vertical flip (det < 0). A second flip means the
            // camera service has mirrored the picture already. Reading this from the matrix, instead
            // of assuming "front = mirrored", keeps external cameras and emulators correct.
            val alreadyMirrored = m[0] * m[5] - m[4] * m[1] > 0
            val flip = mirror != alreadyMirrored

            // Upright-in-UI (u, v) -> upright-in-natural-orientation (x, y)
            fun natural(u: Float, v: Float): Pair<Float, Float> {
                val h = if (flip) 1f - u else u
                return when (displayRotation and 3) {
                    0 -> h to v
                    1 -> v to 1f - h
                    2 -> 1f - h to 1f - v
                    else -> 1f - v to h
                }
            }
            fun buffer(u: Float, v: Float): Pair<Float, Float> {
                val (x, y) = natural(u, v)
                return m[0] * x + m[4] * y + m[12] to m[1] * x + m[5] * y + m[13]
            }

            // An affine map is fixed by the images of three points.
            val (c, f) = buffer(0f, 0f)
            val (s1, t1) = buffer(1f, 0f)
            val (s2, t2) = buffer(0f, 1f)
            val swapped = abs(s2 - c) > abs(s1 - c)
            return FrameGeometry(
                width = if (swapped) bufferHeight else bufferWidth,
                height = if (swapped) bufferWidth else bufferHeight,
                a = s1 - c, b = s2 - c, c = c,
                d = t1 - f, e = t2 - f, f = f,
            )
        }

        /** Largest centred rectangle with the picture's aspect ratio: left, top, width, height. */
        fun fit(imageWidth: Int, imageHeight: Int, viewWidth: Int, viewHeight: Int): IntArray {
            val scale = min(viewWidth.toDouble() / imageWidth, viewHeight.toDouble() / imageHeight)
            val w = (imageWidth * scale).toInt()
            val h = (imageHeight * scale).toInt()
            return intArrayOf((viewWidth - w) / 2, (viewHeight - h) / 2, w, h)
        }
    }
}
