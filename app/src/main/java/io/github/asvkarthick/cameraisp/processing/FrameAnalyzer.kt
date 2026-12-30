package io.github.asvkarthick.cameraisp.processing

import android.graphics.Canvas
import android.media.Image
import java.nio.ByteBuffer

/**
 * One computer vision step on the CPU. Gets small YUV frames (up to 640x480) on its own thread;
 * frames that arrive while [analyze] is busy are dropped.
 */
interface FrameAnalyzer {
    val label: String

    /** The buffers in [frame] are only valid during this call. Copy what you want to keep. */
    fun analyze(frame: YuvFrame): AnalysisResult
}

/** [summary] is shown in the stats, [overlay] is drawn on top of the preview. */
class AnalysisResult(val summary: String, val overlay: OverlayPainter? = null)

fun interface OverlayPainter {
    fun paint(canvas: Canvas, area: OverlayArea)
}

/** Where the picture is on screen. */
interface OverlayArea {
    val left: Float
    val top: Float
    val width: Float
    val height: Float
    /** One density-independent pixel. */
    val dp: Float

    /** Screen position of a point in the analysed frame (0..1, unrotated). Writes x, y to [out]. */
    fun map(x: Float, y: Float, out: FloatArray)
}

/**
 * A YUV_420_888 frame exactly as the sensor delivers it: not rotated and not mirrored.
 * Mind the strides: rows can be padded, and U/V samples can be interleaved.
 */
class YuvFrame(
    val width: Int,
    val height: Int,
    val y: Plane,
    val u: Plane,
    val v: Plane,
    val timestampNs: Long,
) {
    class Plane(val data: ByteBuffer, val rowStride: Int, val pixelStride: Int)

    companion object {
        fun of(image: Image): YuvFrame {
            val (y, u, v) = image.planes.map { Plane(it.buffer, it.rowStride, it.pixelStride) }
            return YuvFrame(image.width, image.height, y, u, v, image.timestamp)
        }
    }
}
