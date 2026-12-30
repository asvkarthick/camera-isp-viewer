package io.github.asvkarthick.cameraisp.render

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.util.Log
import io.github.asvkarthick.cameraisp.processing.GlFilter
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class RenderStats(val fps: Double, val frames: Long, val skipped: Long)

/**
 * GPU side of the preview:
 *
 *   camera buffer (external texture) -> upright RGBA at frame resolution -> filters -> screen
 *
 * Filters therefore always see an upright, correctly mirrored RGB picture at 1:1 pixels, and a
 * snapshot is exactly what the last filter produced. Each camera frame is drawn once.
 */
class PreviewRenderer(private val view: GLSurfaceView, private val listener: Listener) : GLSurfaceView.Renderer {

    /** Called on the GL thread. */
    interface Listener {
        /** A texture that can receive camera frames. Called again if the GL context is lost. */
        fun onInputReady(texture: SurfaceTexture, maxTextureSize: Int)
        fun onGeometry(geometry: FrameGeometry)
        fun onRenderStats(stats: RenderStats)
        fun onFilterError(filter: GlFilter, message: String)
    }

    private class Input(val width: Int, val height: Int)

    @Volatile private var input = Input(0, 0)
    @Volatile private var active = false

    @Volatile var mirror = false
        set(value) { field = value; view.requestRender() }

    @Volatile var displayRotation = 0
        set(value) { field = value; view.requestRender() }

    /** Applied in order. Replace the list to change the pipeline. */
    @Volatile var filters: List<GlFilter> = emptyList()
        set(value) { field = value; view.requestRender() }

    private val pendingFrames = AtomicInteger()
    private val snapshotRequest = AtomicReference<((Bitmap) -> Unit)?>()
    private val resetStats = AtomicInteger()

    // Everything below belongs to the GL thread.
    private var viewWidth = 0
    private var viewHeight = 0
    private var cameraTexture = 0
    private var cameraProgram = 0
    private var copyProgram = 0
    private var surfaceTexture: SurfaceTexture? = null
    private val surfaceMatrix = FloatArray(16)
    private var hasFrame = false
    private var geometry: FrameGeometry? = null
    private var targets = emptyList<RenderTarget>()
    private val programs = HashMap<GlFilter, Int>() // 0 = failed to compile
    private val meter = FpsMeter()
    private var skipped = 0L

    /** Show frames of this size from now on. */
    fun start(width: Int, height: Int) {
        input = Input(width, height)
        active = true
        resetStats.set(1)
    }

    /** Show black. */
    fun stop() {
        active = false
        snapshotRequest.set(null)
        view.requestRender()
    }

    /** Delivers the next rendered picture at full frame resolution, on the GL thread. */
    fun snapshot(callback: (Bitmap) -> Unit) {
        snapshotRequest.set(callback)
        view.requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // New context: every GL object of the previous one is gone.
        programs.clear()
        targets = emptyList()
        geometry = null
        hasFrame = false
        pendingFrames.set(0)
        cameraProgram = Gl.program(Shaders.CAMERA_VERTEX, Shaders.CAMERA_FRAGMENT)
        copyProgram = Gl.program(Shaders.FILTER_VERTEX, Shaders.COPY_FRAGMENT)
        cameraTexture = Gl.texture(GL_TEXTURE_EXTERNAL_OES)
        surfaceTexture?.release()
        val texture = SurfaceTexture(cameraTexture)
        texture.setOnFrameAvailableListener {
            pendingFrames.incrementAndGet()
            view.requestRender()
        }
        surfaceTexture = texture
        val maxSize = IntArray(1)
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, maxSize, 0)
        listener.onInputReady(texture, maxSize[0])
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
    }

    override fun onDrawFrame(gl: GL10?) {
        val texture = surfaceTexture ?: return
        if (resetStats.getAndSet(0) != 0) {
            meter.reset()
            skipped = 0
        }

        // Several frames can arrive between two draws. Take them all, or the queue stays full
        // and the preview lags behind permanently.
        val newFrames = pendingFrames.getAndSet(0)
        repeat(newFrames) { texture.updateTexImage() }
        if (newFrames > 0) {
            texture.getTransformMatrix(surfaceMatrix)
            hasFrame = true
        }

        val size = input
        if (!active || !hasFrame || size.width == 0) {
            hasFrame = hasFrame && active
            clearScreen()
            return
        }

        val g = FrameGeometry.of(surfaceMatrix, size.width, size.height, displayRotation, mirror)
        if (g != geometry) {
            geometry = g
            listener.onGeometry(g)
        }
        val picture = runFilters(drawCamera(g))
        snapshotRequest.getAndSet(null)?.let { callback -> callback(read(picture)) }
        drawToScreen(picture)

        if (newFrames > 0) {
            skipped += newFrames - 1
            meter.tick(System.nanoTime())?.let { listener.onRenderStats(RenderStats(it, meter.total, skipped)) }
        }
    }

    private fun drawCamera(g: FrameGeometry): RenderTarget {
        if (targets.firstOrNull()?.let { it.width == g.width && it.height == g.height } != true) {
            targets.forEach(RenderTarget::delete)
            targets = List(2) { RenderTarget(g.width, g.height) }
        }
        val target = targets[0]
        target.bind()
        glUseProgram(cameraProgram)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        glUniform1i(glGetUniformLocation(cameraProgram, "uTexture"), 0)
        glUniformMatrix4fv(glGetUniformLocation(cameraProgram, "uTexMatrix"), 1, false, g.textureMatrix(), 0)
        Gl.drawQuad()
        return target
    }

    private fun runFilters(source: RenderTarget): RenderTarget {
        var current = source
        for (filter in filters) {
            val program = programs.getOrPut(filter) { compile(filter) }
            if (program == 0) continue
            val next = if (current === targets[0]) targets[1] else targets[0]
            next.bind()
            useWithTexture(program, current)
            filter.setUniforms(program)
            Gl.drawQuad()
            current = next
        }
        return current
    }

    private fun compile(filter: GlFilter): Int = try {
        Gl.program(Shaders.FILTER_VERTEX, filter.fragmentShader)
    } catch (e: IllegalStateException) {
        Log.e("PreviewRenderer", "Filter ${filter.label}", e)
        listener.onFilterError(filter, e.message.orEmpty())
        0
    }

    private fun drawToScreen(picture: RenderTarget) {
        clearScreen()
        val (left, top, width, height) = FrameGeometry.fit(picture.width, picture.height, viewWidth, viewHeight)
        glViewport(left, viewHeight - top - height, width, height)
        useWithTexture(copyProgram, picture)
        Gl.drawQuad()
    }

    private fun useWithTexture(program: Int, source: RenderTarget) {
        glUseProgram(program)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, source.texture)
        glUniform1i(glGetUniformLocation(program, "uTexture"), 0)
        glUniform2f(glGetUniformLocation(program, "uTexelSize"), 1f / source.width, 1f / source.height)
    }

    private fun clearScreen() {
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, viewWidth, viewHeight)
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
    }

    private fun read(picture: RenderTarget): Bitmap {
        picture.bind()
        val pixels = ByteBuffer.allocateDirect(picture.width * picture.height * 4)
        glReadPixels(0, 0, picture.width, picture.height, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
        val bottomUp = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        bottomUp.copyPixelsFromBuffer(pixels)
        // OpenGL rows start at the bottom, bitmap rows at the top.
        val flip = Matrix().apply { setScale(1f, -1f) }
        return Bitmap.createBitmap(bottomUp, 0, 0, bottomUp.width, bottomUp.height, flip, false)
            .also { bottomUp.recycle() }
    }
}
