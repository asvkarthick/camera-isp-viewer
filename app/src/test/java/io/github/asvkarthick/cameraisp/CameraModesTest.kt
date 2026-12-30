package io.github.asvkarthick.cameraisp

import io.github.asvkarthick.cameraisp.camera.CameraModes
import io.github.asvkarthick.cameraisp.camera.FpsRange
import io.github.asvkarthick.cameraisp.camera.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraModesTest {
    private val vga = Mode(640, 480)
    private val hd = Mode(1280, 720)
    private val fullHd = Mode(1920, 1080, 33_340_000)
    private val full = Mode(4080, 3072, 33_340_000)
    private val all = listOf(vga, hd, fullHd, full)
    private val ranges = listOf(FpsRange(15, 15), FpsRange(15, 30), FpsRange(30, 30), FpsRange(15, 60), FpsRange(60, 60))

    @Test fun labels() {
        assertEquals("1920 × 1080  (Full HD 1080p)", CameraModes.label(fullHd))
        assertEquals("4080 × 3072  (12.5 MP)", CameraModes.label(full))
        assertEquals("720 × 480", CameraModes.label(Mode(720, 480)))
    }

    @Test fun defaultKeepsPreviousSizeThen720pThenLargestUpTo1080p() {
        assertEquals(vga, CameraModes.chooseDefault(all, Mode(640, 480)))
        assertEquals(hd, CameraModes.chooseDefault(all, Mode(999, 999)))
        assertEquals(fullHd, CameraModes.chooseDefault(listOf(vga, fullHd, full), null))
        assertEquals(full, CameraModes.chooseDefault(listOf(full), null))
        assertNull(CameraModes.chooseDefault(emptyList(), null))
    }

    @Test fun fullFieldOfViewKeepsSensorAspect() {
        assertEquals(listOf(vga, full), CameraModes.fullFieldOfView(all, 4080.0 / 3072))
        assertEquals(all, CameraModes.fullFieldOfView(all, 1.0))
    }

    @Test fun fpsOptionsRespectMinimumFrameDuration() {
        assertEquals(listOf(15, 30), CameraModes.fpsOptions(ranges, fullHd))
        assertEquals(listOf(15, 30, 60), CameraModes.fpsOptions(ranges, hd))
    }

    @Test fun fpsRangePrefersFixedRate() {
        assertEquals(FpsRange(30, 30), CameraModes.chooseFpsRange(ranges, 30))
        assertEquals(FpsRange(15, 30), CameraModes.chooseFpsRange(listOf(FpsRange(7, 30), FpsRange(15, 30)), 30))
        assertNull(CameraModes.chooseFpsRange(ranges, null))
        assertNull(CameraModes.chooseFpsRange(ranges, 24))
    }

    @Test fun analysisSizeMatchesPreviewAspect() {
        val yuv = listOf(Mode(320, 240), vga, Mode(640, 360), hd, full)
        assertEquals(Mode(640, 360), CameraModes.chooseAnalysisSize(yuv, fullHd))
        assertEquals(vga, CameraModes.chooseAnalysisSize(yuv, full))
        assertEquals(hd, CameraModes.chooseAnalysisSize(listOf(hd, full), vga))
        assertNull(CameraModes.chooseAnalysisSize(emptyList(), vga))
    }
}
