package io.github.asvkarthick.cameraisp.camera

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.view.Surface
import io.github.asvkarthick.cameraisp.processing.AnalysisResult
import io.github.asvkarthick.cameraisp.processing.FrameAnalyzer
import io.github.asvkarthick.cameraisp.processing.YuvFrame

class StreamRequest(
    val camera: CameraSpec,
    val mode: Mode,
    val fpsRange: FpsRange?,
    val texture: SurfaceTexture,
    /** Optional second stream for CPU processing. */
    val analyzer: FrameAnalyzer?,
)

/** Values the camera really used for a frame. */
class CaptureInfo(val iso: Int?, val exposureNs: Long?, val frameDurationNs: Long?)

/**
 * Owns the camera device and its capture session.
 *
 * [start] and [stop] only record what is wanted; [reconcile] moves the camera there. That makes
 * rapid changes (switch camera, change size, rotate, leave the app) safe: whatever was asked
 * last wins, and an open() that is still in flight is dealt with when it completes.
 *
 * All state is confined to the camera thread. Listener calls arrive on background threads.
 */
class CameraController(private val manager: CameraManager, private val listener: Listener) {

    interface Listener {
        /** Frames are flowing. [analysisActive] is false if the camera refused the second stream. */
        fun onStreaming(request: StreamRequest, analysisActive: Boolean)
        fun onCaptureInfo(info: CaptureInfo)
        fun onAnalysis(analyzer: FrameAnalyzer, result: AnalysisResult)
        fun onCameraError(message: String)
    }

    private val cameraThread = HandlerThread("camera").apply { start() }
    private val camera = Handler(cameraThread.looper)
    private val analysisThread = HandlerThread("analysis").apply { start() }
    private val analysis = Handler(analysisThread.looper)

    private var wanted: StreamRequest? = null
    private var openingId: String? = null // an openCamera() call is in flight
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var reader: ImageReader? = null
    private var sessionToken = 0

    fun start(request: StreamRequest) {
        camera.post { wanted = request; reconcile() }
    }

    fun stop() {
        camera.post { wanted = null; reconcile() }
    }

    /** Closes the camera and ends both threads. The controller cannot be used afterwards. */
    fun release() {
        camera.post {
            wanted = null
            closeDevice()
            analysisThread.quitSafely()
            cameraThread.quitSafely()
        }
    }

    private fun reconcile() {
        if (openingId != null) return // deviceCallback calls reconcile() again
        val request = wanted
        val open = device
        when {
            request == null -> closeDevice()
            open != null && open.id == request.camera.id -> createSession(open, request, request.analyzer != null)
            else -> {
                closeDevice()
                openDevice(request.camera.id)
            }
        }
    }

    @SuppressLint("MissingPermission") // MainActivity asks for CAMERA before it calls start()
    private fun openDevice(id: String) {
        openingId = id
        try {
            manager.openCamera(id, deviceCallback, camera)
        } catch (e: Exception) {
            openingId = null
            fail(explain(e))
        }
    }

    private val deviceCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(d: CameraDevice) {
            openingId = null
            device = d
            reconcile()
        }

        override fun onDisconnected(d: CameraDevice) =
            lost(d, "The camera was disconnected, or another app took it over.")

        override fun onError(d: CameraDevice, error: Int) = lost(
            d,
            when (error) {
                ERROR_CAMERA_IN_USE -> "The camera is in use by another app."
                ERROR_MAX_CAMERAS_IN_USE -> "Too many cameras are open at the same time."
                ERROR_CAMERA_DISABLED -> "The camera is disabled by a device policy."
                ERROR_CAMERA_DEVICE -> "The camera hardware reported an error."
                else -> "The camera service reported an error."
            },
        )

        private fun lost(d: CameraDevice, message: String) {
            if (d.id != openingId && d !== device) { // late callback of a camera we already left
                d.close()
                return
            }
            openingId = null
            device = d
            closeDevice()
            when (wanted?.camera?.id) {
                null -> Unit
                d.id -> fail(message)
                else -> reconcile() // another camera was selected meanwhile
            }
        }
    }

    private fun createSession(d: CameraDevice, request: StreamRequest, withAnalysis: Boolean) {
        val token = ++sessionToken
        val oldSurface = previewSurface
        val oldReader = reader
        reader = null
        previewSurface = null
        session?.close()
        session = null
        try {
            // The size of the SurfaceTexture decides the preview resolution.
            request.texture.setDefaultBufferSize(request.mode.width, request.mode.height)
            val preview = Surface(request.texture).also { previewSurface = it }
            val analysisSurface = if (withAnalysis) openReader(request) else null
            val targets = listOfNotNull(preview, analysisSurface)

            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (token != sessionToken) return
                    session = s
                    try {
                        s.setRepeatingRequest(buildRequest(d, request, targets), captureCallback(token), camera)
                        listener.onStreaming(request, analysisActive = analysisSurface != null)
                    } catch (e: Exception) {
                        fail(explain(e))
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (token == sessionToken) configureFailed(d, request, withAnalysis, null)
                }
            }
            d.createCaptureSession(
                SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR, targets.map { OutputConfiguration(it) },
                    { camera.post(it) }, callback,
                ),
            )
        } catch (e: Exception) {
            configureFailed(d, request, withAnalysis, e)
        } finally {
            oldSurface?.release()
            closeReader(oldReader)
        }
    }

    /** Not every size combination is guaranteed. If two streams are refused, keep the preview. */
    private fun configureFailed(d: CameraDevice, request: StreamRequest, hadAnalysis: Boolean, e: Exception?) {
        Log.w(TAG, "Session for ${request.mode} (analysis=$hadAnalysis) failed", e)
        if (hadAnalysis && d === device) createSession(d, request, withAnalysis = false)
        else fail(e?.let(::explain) ?: "The camera cannot stream ${request.mode}. Choose another resolution.")
    }

    private fun buildRequest(d: CameraDevice, request: StreamRequest, targets: List<Surface>): CaptureRequest =
        d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            targets.forEach(::addTarget)
            set(CaptureRequest.CONTROL_AF_MODE, request.camera.afMode)
            request.fpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.min, it.max)) }
            // Manual ISP controls (exposure, ISO, WB gains, tone map, noise reduction) go here.
        }.build()

    private fun captureCallback(token: Int) = object : CameraCaptureSession.CaptureCallback() {
        private var lastReport = 0L

        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            val now = SystemClock.elapsedRealtime()
            if (token != sessionToken || now - lastReport < 500) return
            lastReport = now
            listener.onCaptureInfo(
                CaptureInfo(
                    result[CaptureResult.SENSOR_SENSITIVITY],
                    result[CaptureResult.SENSOR_EXPOSURE_TIME],
                    result[CaptureResult.SENSOR_FRAME_DURATION],
                ),
            )
        }
    }

    private fun openReader(request: StreamRequest): Surface? {
        val analyzer = request.analyzer ?: return null
        val size = CameraModes.chooseAnalysisSize(request.camera.analysisModes, request.mode) ?: return null
        val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 3)
        r.setOnImageAvailableListener({ source ->
            // acquireLatestImage drops older frames, so a slow analyzer never adds latency.
            source.acquireLatestImage()?.use { image ->
                try {
                    listener.onAnalysis(analyzer, analyzer.analyze(YuvFrame.of(image)))
                } catch (e: Exception) {
                    Log.e(TAG, "${analyzer.label} failed", e)
                    listener.onAnalysis(analyzer, AnalysisResult("failed: ${e.message}"))
                }
            }
        }, analysis)
        reader = r
        return r.surface
    }

    /** Closed on the analysis thread so that no analyzer is reading its buffers at that moment. */
    private fun closeReader(r: ImageReader?) {
        if (r != null) analysis.post { r.close() }
    }

    private fun closeDevice() {
        sessionToken++
        session = null // closing the device closes its session
        device?.close()
        device = null
        previewSurface?.release()
        previewSurface = null
        closeReader(reader)
        reader = null
    }

    private fun fail(message: String) {
        wanted = null
        closeDevice()
        listener.onCameraError(message)
    }

    private fun explain(e: Exception): String = when {
        e is SecurityException -> "Camera permission is missing."
        e is CameraAccessException && e.reason == CameraAccessException.CAMERA_IN_USE ->
            "The camera is in use by another app."
        e is CameraAccessException && e.reason == CameraAccessException.CAMERA_DISABLED ->
            "The camera is disabled (device policy or privacy switch)."
        else -> "The camera could not be started: ${e.message ?: e.javaClass.simpleName}"
    }

    private companion object {
        const val TAG = "CameraController"
    }
}
