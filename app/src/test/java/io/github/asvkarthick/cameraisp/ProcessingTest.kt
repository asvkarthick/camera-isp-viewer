package io.github.asvkarthick.cameraisp

import io.github.asvkarthick.cameraisp.processing.LumaStats
import io.github.asvkarthick.cameraisp.processing.YuvFrame
import io.github.asvkarthick.cameraisp.render.FpsMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class ProcessingTest {
    @Test fun lumaStatsIgnoreRowPaddingAndFindBrightestBlock() {
        val width = 64
        val height = 32
        val stride = 80
        val bytes = ByteArray(stride * height) { 99 } // padding must not be counted
        for (y in 0 until height) for (x in 0 until width) {
            bytes[y * stride + x] = (if (x in 32..47 && y >= 16) 255 else 0).toByte()
        }
        val plane = YuvFrame.Plane(ByteBuffer.wrap(bytes), stride, 1)
        val stats = LumaStats.of(YuvFrame(width, height, plane, plane, plane, 0))

        assertEquals(0, stats.histogram[99])
        assertEquals(255 / 8.0, stats.mean, 1e-6)
        assertEquals(12.5, stats.brightPercent, 1e-6)
        assertEquals(87.5, stats.darkPercent, 1e-6)
        assertEquals(40f / 64, stats.brightestX, 1e-6f)
        assertEquals(24f / 32, stats.brightestY, 1e-6f)
    }

    @Test fun fpsMeterReportsOncePerWindow() {
        val meter = FpsMeter()
        val reports = (0..30).mapNotNull { meter.tick(1_000L + it * 33_333_333L) }
        assertEquals(1, reports.size)
        assertEquals(30.0, reports[0], 0.01)
        assertEquals(31, meter.total)
        meter.reset()
        assertEquals(0, meter.total)
        assertNull(meter.tick(5))
    }
}
