package io.github.asvkarthick.cameraisp.processing

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.util.Locale

/** Brightness statistics of one frame. Plain Kotlin, so it can be unit tested. */
class LumaStats(
    val histogram: IntArray,
    val mean: Double,
    val darkPercent: Double,
    val brightPercent: Double,
    /** Centre of the brightest block, 0..1 in frame coordinates. */
    val brightestX: Float,
    val brightestY: Float,
) {
    companion object {
        private const val BLOCK = 16
        private const val STEP = 2 // every second pixel in both directions is enough for statistics

        fun of(frame: YuvFrame): LumaStats {
            val data = frame.y.data
            val stride = frame.y.rowStride
            val histogram = IntArray(256)
            val columns = frame.width / BLOCK
            val rows = frame.height / BLOCK
            var bestSum = -1
            var bestColumn = 0
            var bestRow = 0
            for (row in 0 until rows) for (column in 0 until columns) {
                var sum = 0
                for (y in row * BLOCK until (row + 1) * BLOCK step STEP) {
                    val line = y * stride
                    for (x in column * BLOCK until (column + 1) * BLOCK step STEP) {
                        val value = data.get(line + x).toInt() and 0xFF
                        histogram[value]++
                        sum += value
                    }
                }
                if (sum > bestSum) {
                    bestSum = sum
                    bestColumn = column
                    bestRow = row
                }
            }
            val count = histogram.sum().coerceAtLeast(1)
            var total = 0L
            histogram.forEachIndexed { value, n -> total += value.toLong() * n }
            return LumaStats(
                histogram = histogram,
                mean = total.toDouble() / count,
                darkPercent = 100.0 * (0..2).sumOf { histogram[it] } / count,
                brightPercent = 100.0 * (253..255).sumOf { histogram[it] } / count,
                brightestX = (bestColumn + 0.5f) * BLOCK / frame.width,
                brightestY = (bestRow + 0.5f) * BLOCK / frame.height,
            )
        }
    }
}

/**
 * Luma histogram plus a marker on the brightest area. Serves as the template for new CPU
 * analyzers: the marker shows how a position found in the raw frame is drawn on the preview.
 */
class LumaAnalyzer : FrameAnalyzer {
    override val label = "Luma histogram"

    override fun analyze(frame: YuvFrame): AnalysisResult {
        val stats = LumaStats.of(frame)
        val summary = String.format(
            Locale.US, "%d×%d  mean %.0f\ndark %.1f%%  clipped %.1f%%",
            frame.width, frame.height, stats.mean, stats.darkPercent, stats.brightPercent,
        )
        return AnalysisResult(summary) { canvas, area -> paint(canvas, area, stats) }
    }

    private val background = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val bars = Paint().apply { color = Color.WHITE }
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(242, 184, 75)
        style = Paint.Style.STROKE
    }

    private fun paint(canvas: Canvas, area: OverlayArea, stats: LumaStats) {
        val margin = 8 * area.dp
        val width = minOf(128 * area.dp, area.width - 2 * margin)
        val height = 56 * area.dp
        val left = area.left + margin
        val bottom = area.top + area.height - margin
        canvas.drawRect(left, bottom - height, left + width, bottom, background)

        val bins = IntArray(64) { bin -> (0..3).sumOf { stats.histogram[bin * 4 + it] } }
        val peak = bins.max().coerceAtLeast(1)
        val barWidth = width / bins.size
        bins.forEachIndexed { i, n ->
            canvas.drawRect(left + i * barWidth, bottom - height * n / peak, left + (i + 1) * barWidth, bottom, bars)
        }

        val point = FloatArray(2)
        area.map(stats.brightestX, stats.brightestY, point)
        marker.strokeWidth = 2 * area.dp
        canvas.drawCircle(point[0], point[1], 14 * area.dp, marker)
    }
}
