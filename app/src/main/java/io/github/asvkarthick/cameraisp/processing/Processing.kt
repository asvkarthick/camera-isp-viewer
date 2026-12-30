package io.github.asvkarthick.cameraisp.processing

/**
 * All processing steps the app offers. To add one, write the class and list it here;
 * it then appears in the "GPU filter" or "CPU analysis" menu.
 */
object Processing {
    val filters: List<GlFilter> = listOf(SobelFilter())
    val analyzers: List<FrameAnalyzer> = listOf(LumaAnalyzer())
}
