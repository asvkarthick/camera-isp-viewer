package io.github.asvkarthick.cameraisp.ui

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import io.github.asvkarthick.cameraisp.processing.OverlayArea
import io.github.asvkarthick.cameraisp.processing.OverlayPainter
import io.github.asvkarthick.cameraisp.render.FrameGeometry

/** Transparent view above the preview on which analyzers draw their results. */
class OverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    var geometry: FrameGeometry? = null
        set(value) { field = value; invalidate() }

    var painter: OverlayPainter? = null
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val g = geometry ?: return
        val p = painter ?: return
        val (x, y, w, h) = FrameGeometry.fit(g.width, g.height, width, height)
        p.paint(canvas, object : OverlayArea {
            override val left = x.toFloat()
            override val top = y.toFloat()
            override val width = w.toFloat()
            override val height = h.toFloat()
            override val dp = resources.displayMetrics.density

            override fun map(x: Float, y: Float, out: FloatArray) {
                g.bufferToUpright(x, y, out)
                out[0] = left + out[0] * width
                out[1] = top + out[1] * height
            }
        })
    }
}
