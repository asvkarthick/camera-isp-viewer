package io.github.asvkarthick.cameraisp

import io.github.asvkarthick.cameraisp.render.FrameGeometry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Checks where the first pixel of the sensor (buffer 0,0) and its neighbour corner (1,0) end up.
 * Result coordinates: x to the right, y down.
 */
class FrameGeometryTest {
    private fun matrix(m0: Float, m1: Float, m4: Float, m5: Float, m12: Float, m13: Float) =
        floatArrayOf(m0, m1, 0f, 0f, m4, m5, 0f, 0f, 0f, 0f, 1f, 0f, m12, m13, 0f, 1f)

    /** What phones report for a back camera with sensor orientation 90. */
    private val back = matrix(0f, -1f, -1f, 0f, 1f, 1f)
    /** Front camera, sensor orientation 270, mirrored by the camera service. */
    private val front = matrix(0f, -1f, 1f, 0f, 0f, 1f)
    /** Camera whose buffer is already upright, e.g. USB. */
    private val upright = matrix(1f, 0f, 0f, -1f, 0f, 1f)

    private fun check(m: FloatArray, rotation: Int, mirror: Boolean, w: Int, h: Int, first: Pair<Float, Float>, second: Pair<Float, Float>) {
        val g = FrameGeometry.of(m, 1920, 1080, rotation, mirror)
        assertEquals("$w x $h", "${g.width} x ${g.height}")
        val out = FloatArray(2)
        g.bufferToUpright(0f, 0f, out)
        assertArrayEquals(floatArrayOf(first.first, first.second), out, 1e-5f)
        g.bufferToUpright(1f, 0f, out)
        assertArrayEquals(floatArrayOf(second.first, second.second), out, 1e-5f)
    }

    // A back sensor image must be turned 90 degrees clockwise in portrait: top-left -> top-right.
    @Test fun backPortrait() = check(back, 0, false, 1080, 1920, 1f to 0f, 1f to 1f)
    @Test fun backPortraitMirrored() = check(back, 0, true, 1080, 1920, 0f to 0f, 0f to 1f)

    // Phone turned counter-clockwise (ROTATION_90): the sensor is already aligned.
    @Test fun backLandscape() = check(back, 1, false, 1920, 1080, 0f to 0f, 1f to 0f)
    @Test fun backUpsideDown() = check(back, 2, false, 1080, 1920, 0f to 1f, 0f to 0f)
    @Test fun backReverseLandscape() = check(back, 3, false, 1920, 1080, 1f to 1f, 0f to 1f)

    // Front sensor (270): turn 270 clockwise -> top-left goes to bottom-left; mirrored -> bottom-right.
    @Test fun frontPortraitTrueView() = check(front, 0, false, 1080, 1920, 0f to 1f, 0f to 0f)
    @Test fun frontPortraitMirrored() = check(front, 0, true, 1080, 1920, 1f to 1f, 1f to 0f)

    // Android's documented formula: (270 + 90) % 360 = 0, so the true view is the plain buffer.
    @Test fun frontLandscapeTrueView() = check(front, 1, false, 1920, 1080, 0f to 0f, 1f to 0f)

    @Test fun uprightBuffer() = check(upright, 0, false, 1920, 1080, 0f to 0f, 1f to 0f)
    @Test fun uprightBufferMirrored() = check(upright, 0, true, 1920, 1080, 1f to 0f, 0f to 0f)

    @Test fun fitLetterboxes() {
        assertArrayEquals(intArrayOf(0, 219, 1000, 562), FrameGeometry.fit(1920, 1080, 1000, 1000))
        assertArrayEquals(intArrayOf(219, 0, 562, 1000), FrameGeometry.fit(1080, 1920, 1000, 1000))
    }
}
