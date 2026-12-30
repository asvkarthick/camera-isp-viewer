package io.github.asvkarthick.cameraisp.render

/** Counts frames and reports the rate once per [windowNs]. */
class FpsMeter(private val windowNs: Long = 500_000_000L) {
    var total = 0L
        private set
    private var windowFrames = 0
    private var windowStart = 0L

    fun reset() {
        total = 0
        windowFrames = 0
        windowStart = 0
    }

    /** Call once per rendered frame. Returns the frame rate when a window is complete, else null. */
    fun tick(nowNs: Long): Double? {
        total++
        if (windowStart == 0L) { // the first frame only opens the window
            windowStart = nowNs
            return null
        }
        windowFrames++
        val elapsed = nowNs - windowStart
        if (elapsed < windowNs) return null
        val fps = windowFrames * 1e9 / elapsed
        windowFrames = 0
        windowStart = nowNs
        return fps
    }
}
