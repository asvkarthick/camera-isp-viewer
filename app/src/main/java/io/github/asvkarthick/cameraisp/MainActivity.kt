package io.github.asvkarthick.cameraisp

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import io.github.asvkarthick.cameraisp.camera.CameraCatalog
import io.github.asvkarthick.cameraisp.camera.CameraController
import io.github.asvkarthick.cameraisp.camera.CameraModes
import io.github.asvkarthick.cameraisp.camera.CameraSpec
import io.github.asvkarthick.cameraisp.camera.CaptureInfo
import io.github.asvkarthick.cameraisp.camera.Mode
import io.github.asvkarthick.cameraisp.camera.StreamRequest
import io.github.asvkarthick.cameraisp.processing.AnalysisResult
import io.github.asvkarthick.cameraisp.processing.FrameAnalyzer
import io.github.asvkarthick.cameraisp.processing.GlFilter
import io.github.asvkarthick.cameraisp.processing.Processing
import io.github.asvkarthick.cameraisp.render.FrameGeometry
import io.github.asvkarthick.cameraisp.render.PreviewRenderer
import io.github.asvkarthick.cameraisp.render.RenderStats
import io.github.asvkarthick.cameraisp.storage.SnapshotWriter
import io.github.asvkarthick.cameraisp.ui.OverlayView
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The only screen. Holds the user's choices and connects camera, renderer and views;
 * camera and image processing code live in their own packages.
 */
class MainActivity : Activity() {

    // The user's choices
    private var cameras = emptyList<CameraSpec>()
    private var camera: CameraSpec? = null
    private var modes = emptyList<Mode>()
    private var mode: Mode? = null
    private var fpsOptions = listOf<Int?>(null)
    private var fps: Int? = null
    private var analyzer: FrameAnalyzer? = null

    // Runtime state
    private var streamWanted = false
    private var resumed = false
    private var inputTexture: SurfaceTexture? = null
    private var maxTextureSize = Int.MAX_VALUE
    private val stats = LinkedHashMap<String, String>()

    private lateinit var catalog: CameraCatalog
    private lateinit var controller: CameraController
    private lateinit var renderer: PreviewRenderer
    private lateinit var snapshots: SnapshotWriter
    private val cameraManager by lazy { getSystemService(CameraManager::class.java) }
    private val displayManager by lazy { getSystemService(DisplayManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private val preview by lazy { findViewById<GLSurfaceView>(R.id.preview) }
    private val overlay by lazy { findViewById<OverlayView>(R.id.overlay) }
    private val statusView by lazy { findViewById<TextView>(R.id.status) }
    private val statsView by lazy { findViewById<TextView>(R.id.stats) }
    private val capabilitiesView by lazy { findViewById<TextView>(R.id.capabilities) }
    private val startButton by lazy { findViewById<Button>(R.id.start) }
    private val stopButton by lazy { findViewById<Button>(R.id.stop) }
    private val snapshotButton by lazy { findViewById<Button>(R.id.snapshot) }
    private val mirrorBox by lazy { findViewById<CheckBox>(R.id.mirror) }
    private val fullFovBox by lazy { findViewById<CheckBox>(R.id.fullFov) }
    private val cameraSpinner by lazy { findViewById<Spinner>(R.id.cameraSpinner) }
    private val resolutionSpinner by lazy { findViewById<Spinner>(R.id.resolutionSpinner) }
    private val fpsSpinner by lazy { findViewById<Spinner>(R.id.fpsSpinner) }
    private val filterSpinner by lazy { findViewById<Spinner>(R.id.filterSpinner) }
    private val analyzerSpinner by lazy { findViewById<Spinner>(R.id.analyzerSpinner) }

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        findViewById<TextView>(R.id.title).text = "${getString(R.string.app_name)}  v$version"

        catalog = CameraCatalog(cameraManager)
        controller = CameraController(cameraManager, cameraListener)
        snapshots = SnapshotWriter(contentResolver)
        renderer = PreviewRenderer(preview, renderListener)
        preview.setEGLContextClientVersion(3)
        preview.preserveEGLContextOnPause = true
        preview.setRenderer(renderer)
        preview.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY

        padForSystemBars()
        applyLayout(resources.configuration)
        bindControls()

        savedInstanceState?.let {
            streamWanted = it.getBoolean(KEY_STREAMING)
            mode = Mode(it.getInt(KEY_WIDTH), it.getInt(KEY_HEIGHT))
            fps = it.getInt(KEY_FPS).takeIf { value -> value > 0 }
        }
        loadCameras(savedInstanceState?.getString(KEY_CAMERA))
        updateButtons()
        showStats()

        displayManager.registerDisplayListener(displayListener, main)
        cameraManager.registerAvailabilityCallback(availabilityCallback, main)
        displayListener.onDisplayChanged(0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_STREAMING, streamWanted)
        outState.putString(KEY_CAMERA, camera?.id)
        outState.putInt(KEY_WIDTH, mode?.width ?: 0)
        outState.putInt(KEY_HEIGHT, mode?.height ?: 0)
        outState.putInt(KEY_FPS, fps ?: 0)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        preview.onResume()
        applyStream()
    }

    override fun onPause() {
        resumed = false
        controller.stop() // other apps need the camera; onResume starts it again
        preview.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        displayManager.unregisterDisplayListener(displayListener)
        cameraManager.unregisterAvailabilityCallback(availabilityCallback)
        controller.release()
        io.shutdown()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyLayout(newConfig)
    }

    // ---------- start / stop ----------

    private fun startClicked() {
        if (cameras.isEmpty()) {
            showStatus("No camera was found on this device.", R.color.err)
            return
        }
        streamWanted = true
        updateButtons()
        if (hasPermission()) {
            applyStream()
        } else {
            showStatus("Requesting camera permission…", R.color.muted)
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
        }
    }

    private fun hasPermission() =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        if (requestCode != REQUEST_CAMERA) return
        if (hasPermission()) {
            applyStream()
        } else {
            stopStream()
            showStatus(
                "Camera permission was denied. Tap “Start camera” to try again, or allow it in " +
                    "Settings > Apps > Camera ISP > Permissions.",
                R.color.err,
            )
        }
    }

    /** Makes the camera match the current choices. Does nothing unless everything is ready. */
    private fun applyStream() {
        val camera = camera ?: return
        val mode = mode ?: return
        val texture = inputTexture ?: return // onInputReady calls again
        if (!streamWanted || !resumed || !hasPermission()) return

        val range = CameraModes.chooseFpsRange(camera.fpsRanges, fps)
        listOf("Stream", "Sensor", "Rendered", "Render FPS", "Frames", "Analysis").forEach(stats::remove)
        stats["Requested"] = "$mode" + (range?.let { " @ $it" } ?: "")
        stats["Camera"] = camera.label
        showStats()
        overlay.painter = null
        showStatus("Starting $mode…", R.color.muted)
        renderer.start(mode.width, mode.height)
        controller.start(StreamRequest(camera, mode, range, texture, analyzer))
    }

    private fun stopStream() {
        streamWanted = false
        controller.stop()
        renderer.stop()
        overlay.painter = null
        stats.clear()
        showStats()
        updateButtons()
    }

    private fun takeSnapshot() = renderer.snapshot { bitmap ->
        // The activity may be finishing, so the executor can already be closed.
        runCatching {
            io.execute {
                val result = runCatching { snapshots.save(bitmap) }
                runOnUiThread {
                    result.onSuccess { showStatus("Saved Pictures/CameraISP/$it", R.color.ok) }
                        .onFailure { showStatus("Snapshot failed: ${it.message}", R.color.err) }
                }
            }
        }
    }

    // ---------- choices ----------

    private fun bindControls() {
        startButton.setOnClickListener { startClicked() }
        stopButton.setOnClickListener {
            stopStream()
            showStatus("Camera stopped.", R.color.muted)
        }
        snapshotButton.setOnClickListener { takeSnapshot() }
        findViewById<Button>(R.id.rescan).setOnClickListener {
            loadCameras(camera?.id)
            applyStream()
            if (!streamWanted) showStatus("Found ${cameras.size} camera(s).", R.color.muted)
        }
        mirrorBox.setOnCheckedChangeListener { _, checked -> renderer.mirror = checked }
        fullFovBox.setOnCheckedChangeListener { _, _ ->
            val before = mode
            loadModes()
            if (mode != before) applyStream()
        }

        // A spinner also reports selections made by code, hence the "is it new?" checks.
        cameraSpinner.onSelect { i ->
            if (cameras[i].id != camera?.id) {
                selectCamera(cameras[i])
                applyStream()
            }
        }
        resolutionSpinner.onSelect { i ->
            if (modes[i] != mode) {
                mode = modes[i]
                loadFpsOptions()
                applyStream()
            }
        }
        fpsSpinner.onSelect { i ->
            if (fpsOptions[i] != fps) {
                fps = fpsOptions[i]
                applyStream()
            }
        }

        val none = getString(R.string.none)
        filterSpinner.fill(listOf(none) + Processing.filters.map { it.label }, 0)
        filterSpinner.onSelect { i ->
            renderer.filters = if (i == 0) emptyList() else listOf(Processing.filters[i - 1])
        }
        analyzerSpinner.fill(listOf(none) + Processing.analyzers.map { it.label }, 0)
        analyzerSpinner.onSelect { i ->
            val selected = if (i == 0) null else Processing.analyzers[i - 1]
            if (selected !== analyzer) {
                analyzer = selected
                applyStream() // the camera needs a second output, or one less
            }
        }
    }

    private fun loadCameras(preferredId: String?) {
        cameras = runCatching { catalog.load() }.getOrElse {
            Log.e(TAG, "Camera list", it)
            emptyList()
        }
        val selected = cameras.firstOrNull { it.id == preferredId } ?: cameras.firstOrNull()
        cameraSpinner.fill(cameras.map { it.label }, cameras.indexOf(selected))
        if (selected != null) {
            selectCamera(selected)
        } else {
            camera = null
            capabilitiesView.text = "–"
            showStatus("No camera was found on this device.", R.color.err)
        }
    }

    private fun selectCamera(selected: CameraSpec) {
        // Selfie cameras are normally shown as a mirror image, back cameras are not.
        if (selected.id != camera?.id) mirrorBox.isChecked = selected.isFront
        camera = selected
        capabilitiesView.text = selected.description
        loadModes()
    }

    private fun loadModes() {
        val camera = camera ?: return
        val usable = camera.previewModes.filter { maxOf(it.width, it.height) <= maxTextureSize }
        modes = if (fullFovBox.isChecked) CameraModes.fullFieldOfView(usable, camera.sensorAspect) else usable
        mode = CameraModes.chooseDefault(modes, mode)
        resolutionSpinner.fill(modes.map(CameraModes::label), modes.indexOf(mode))
        loadFpsOptions()
    }

    private fun loadFpsOptions() {
        val camera = camera ?: return
        val mode = mode ?: return
        fpsOptions = listOf(null) + CameraModes.fpsOptions(camera.fpsRanges, mode)
        if (fps !in fpsOptions) fps = null
        fpsSpinner.fill(fpsOptions.map { it?.let { n -> "$n fps" } ?: getString(R.string.auto) }, fpsOptions.indexOf(fps))
    }

    // ---------- callbacks (background threads -> UI thread) ----------

    private val renderListener = object : PreviewRenderer.Listener {
        override fun onInputReady(texture: SurfaceTexture, maxTextureSize: Int) = runOnUiThread {
            inputTexture = texture
            this@MainActivity.maxTextureSize = maxTextureSize
            loadModes()
            applyStream()
        }

        override fun onGeometry(geometry: FrameGeometry) = runOnUiThread {
            overlay.geometry = geometry
            stat("Rendered", "${geometry.width} × ${geometry.height}")
        }

        override fun onRenderStats(stats: RenderStats) = runOnUiThread {
            stat("Render FPS", String.format(Locale.US, "%.1f", stats.fps))
            stat("Frames", "${stats.frames} drawn, ${stats.skipped} skipped")
        }

        override fun onFilterError(filter: GlFilter, message: String) = runOnUiThread {
            showStatus("${filter.label}: $message", R.color.err)
        }
    }

    private val cameraListener = object : CameraController.Listener {
        override fun onStreaming(request: StreamRequest, analysisActive: Boolean) = runOnUiThread {
            if (!streamWanted) return@runOnUiThread
            stat("Stream", "${request.mode}" + (request.fpsRange?.let { " @ $it" } ?: " @ auto"))
            if (request.analyzer != null && !analysisActive) {
                showStatus("Streaming ${request.mode}. The camera cannot run CPU analysis at this size; " +
                    "choose a smaller resolution.", R.color.warn)
            } else {
                showStatus("Streaming ${request.mode}.", R.color.ok)
            }
        }

        override fun onCaptureInfo(info: CaptureInfo) = runOnUiThread {
            val parts = listOfNotNull(
                info.iso?.let { "ISO $it" },
                info.exposureNs?.takeIf { it > 0 }?.let { exposure(it) },
                info.frameDurationNs?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f fps", 1e9 / it) },
            )
            if (parts.isNotEmpty()) stat("Sensor", parts.joinToString("  "))
        }

        override fun onAnalysis(analyzer: FrameAnalyzer, result: AnalysisResult) = runOnUiThread {
            if (!streamWanted || analyzer !== this@MainActivity.analyzer) return@runOnUiThread
            overlay.painter = result.overlay
            stat("Analysis", result.summary)
        }

        override fun onCameraError(message: String) = runOnUiThread {
            stopStream()
            showStatus(message, R.color.err)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        @Suppress("DEPRECATION") // defaultDisplay: needed for Android 10
        override fun onDisplayChanged(displayId: Int) {
            val rotation = if (Build.VERSION.SDK_INT >= 30) display?.rotation else windowManager.defaultDisplay.rotation
            if (rotation != null && rotation != renderer.displayRotation) renderer.displayRotation = rotation
        }
    }

    /** Notices USB cameras being plugged in or removed. */
    private val availabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) = refresh()
        override fun onCameraUnavailable(cameraId: String) = refresh()

        private fun refresh() {
            val ids = runCatching { cameraManager.cameraIdList.toSet() }.getOrNull() ?: return
            if (ids == knownIds) return
            val first = knownIds == null
            knownIds = ids
            if (!first) {
                val before = camera?.id
                loadCameras(before)
                if (camera?.id != before) applyStream()
            }
        }

        private var knownIds: Set<String>? = null
    }

    // ---------- view helpers ----------

    private fun showStatus(text: String, color: Int) {
        statusView.text = text
        statusView.setTextColor(getColor(color))
    }

    private fun stat(name: String, value: String) {
        if (!streamWanted) return // late callback after Stop
        stats[name] = value
        showStats()
    }

    private fun showStats() {
        statsView.text = STAT_NAMES.joinToString("\n") { name ->
            name.padEnd(STAT_WIDTH) + (stats[name] ?: "–").replace("\n", "\n" + " ".repeat(STAT_WIDTH))
        }
    }

    private fun updateButtons() {
        startButton.isEnabled = !streamWanted
        stopButton.isEnabled = streamWanted
        snapshotButton.isEnabled = streamWanted
        if (streamWanted) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun exposure(ns: Long) =
        if (ns < 500_000_000) "1/${Math.round(1e9 / ns)} s" else String.format(Locale.US, "%.1f s", ns / 1e9)

    /** Preview above the controls in portrait, beside them in landscape. */
    private fun applyLayout(config: Configuration) {
        val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        findViewById<LinearLayout>(R.id.body).orientation =
            if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        fun weigh(id: Int, weight: Float) {
            val fill = LinearLayout.LayoutParams.MATCH_PARENT
            findViewById<View>(id).layoutParams =
                if (landscape) LinearLayout.LayoutParams(0, fill, weight) else LinearLayout.LayoutParams(fill, 0, weight)
        }
        weigh(R.id.stage, if (landscape) 3f else 1f)
        weigh(R.id.panel, if (landscape) 2f else 1f)
    }

    /** Android 15 and later draw apps behind the system bars. */
    @Suppress("DEPRECATION") // systemWindowInset*: needed for Android 10
    private fun padForSystemBars() {
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
    }

    private fun Spinner.fill(items: List<String>, selected: Int) {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, items).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        if (selected >= 0) setSelection(selected, false)
    }

    private fun Spinner.onSelect(action: (Int) -> Unit) {
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = action(position)
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private companion object {
        const val TAG = "CameraISP"
        const val REQUEST_CAMERA = 1
        const val KEY_STREAMING = "streaming"
        const val KEY_CAMERA = "camera"
        const val KEY_WIDTH = "width"
        const val KEY_HEIGHT = "height"
        const val KEY_FPS = "fps"
        const val STAT_WIDTH = 12
        val STAT_NAMES = listOf("Camera", "Requested", "Stream", "Sensor", "Rendered", "Render FPS", "Frames", "Analysis")
    }
}
