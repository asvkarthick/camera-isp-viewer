package io.github.asvkarthick.cameraisp.camera

import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Selection rules for resolutions and frame rates.
 * No Android types here, so everything in this file is covered by JVM unit tests.
 */

/** One output size of a camera. [minFrameDurationNs] is 0 when the camera does not report it. */
data class Mode(val width: Int, val height: Int, val minFrameDurationNs: Long = 0L) {
    val pixels: Long get() = width.toLong() * height
    val aspect: Double get() = width.toDouble() / height

    override fun toString() = "$width × $height"
}

data class FpsRange(val min: Int, val max: Int) {
    override fun toString() = if (min == max) "$max fps" else "$min–$max fps"
}

object CameraModes {
    /** Common names, taken from the web app's js/resolutions.js. */
    private val names = mapOf(
        (160 to 120) to "QQVGA", (176 to 144) to "QCIF", (320 to 240) to "QVGA",
        (352 to 288) to "CIF", (640 to 360) to "nHD", (640 to 480) to "VGA",
        (800 to 600) to "SVGA", (960 to 540) to "qHD", (1024 to 768) to "XGA",
        (1280 to 720) to "HD 720p", (1280 to 960) to "SXGA-", (1600 to 900) to "HD+",
        (1600 to 1200) to "UXGA", (1920 to 1080) to "Full HD 1080p",
        (2560 to 1440) to "QHD 1440p", (2592 to 1944) to "5 MP",
        (3840 to 2160) to "4K UHD", (4096 to 2160) to "DCI 4K",
    )

    fun label(mode: Mode): String {
        val name = names[mode.width to mode.height]
            ?: if (mode.pixels >= 2_000_000) "${(mode.pixels / 100_000.0).roundToInt() / 10.0} MP" else null
        return if (name == null) mode.toString() else "$mode  ($name)"
    }

    /**
     * Sizes with the sensor's own aspect ratio, i.e. sizes that need no crop.
     * Falls back to the whole list if the camera has none.
     */
    fun fullFieldOfView(modes: List<Mode>, sensorAspect: Double): List<Mode> =
        modes.filter { sameAspect(it.aspect, sensorAspect) }.ifEmpty { modes }

    /** Keep the previous size if possible, else 720p, else the largest size up to 1080p. */
    fun chooseDefault(modes: List<Mode>, preferred: Mode?): Mode? {
        fun find(w: Int, h: Int) = modes.firstOrNull { it.width == w && it.height == h }
        return preferred?.let { find(it.width, it.height) }
            ?: find(1280, 720)
            ?: modes.filter { it.pixels <= 1920L * 1080 }.maxByOrNull { it.pixels }
            ?: modes.minByOrNull { it.pixels }
    }

    /** Frame rates the camera can hold at [mode]. */
    fun fpsOptions(ranges: List<FpsRange>, mode: Mode): List<Int> {
        // 2 % tolerance: 30 fps modes are often reported as 33.34 ms.
        val limit = if (mode.minFrameDurationNs > 0) 1.02e9 / mode.minFrameDurationNs else Double.MAX_VALUE
        return ranges.map { it.max }.filter { it <= limit }.distinct().sorted()
    }

    /** The narrowest auto-exposure range ending at [fps]: a fixed rate where the camera has one. */
    fun chooseFpsRange(ranges: List<FpsRange>, fps: Int?): FpsRange? =
        if (fps == null) null else ranges.filter { it.max == fps }.maxByOrNull { it.min }

    /**
     * Size of the CPU analysis stream: same aspect ratio as the preview, so both streams
     * show the same field of view, and small enough to process every frame.
     */
    fun chooseAnalysisSize(sizes: List<Mode>, preview: Mode, maxPixels: Long = 640L * 480): Mode? {
        val small = sizes.filter { it.pixels <= maxPixels }.ifEmpty { listOfNotNull(sizes.minByOrNull { it.pixels }) }
        return small.filter { sameAspect(it.aspect, preview.aspect) }.maxByOrNull { it.pixels }
            ?: small.minWithOrNull(compareBy({ abs(it.aspect - preview.aspect) }, { -it.pixels }))
    }

    private fun sameAspect(a: Double, b: Double) = abs(a - b) / b < 0.02
}
