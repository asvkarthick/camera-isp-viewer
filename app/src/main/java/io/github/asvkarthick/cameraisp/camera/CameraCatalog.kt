package io.github.asvkarthick.cameraisp.camera

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata

/** Everything the app needs to know about one camera, read once from CameraCharacteristics. */
class CameraSpec(
    val id: String,
    val label: String,
    val isFront: Boolean,
    val sensorAspect: Double,
    /** Sizes that can be streamed to the GPU preview, smallest first. */
    val previewModes: List<Mode>,
    /** YUV_420_888 sizes for the CPU analysis stream. */
    val analysisModes: List<Mode>,
    val fpsRanges: List<FpsRange>,
    val afMode: Int,
    val description: String,
)

class CameraCatalog(private val manager: CameraManager) {

    /** Cameras that produce images; depth-only cameras and cameras that fail to answer are skipped. */
    fun load(): List<CameraSpec> = manager.cameraIdList.mapNotNull { id ->
        runCatching { read(id, manager.getCameraCharacteristics(id)) }.getOrNull()
    }

    private fun read(id: String, c: CC): CameraSpec? {
        val map = c[CC.SCALER_STREAM_CONFIGURATION_MAP] ?: return null
        val preview = map.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            .map { Mode(it.width, it.height, map.getOutputMinFrameDuration(SurfaceTexture::class.java, it)) }
            .sortedBy { it.pixels }
        if (preview.isEmpty()) return null

        val yuv = map.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
            .map { Mode(it.width, it.height, map.getOutputMinFrameDuration(ImageFormat.YUV_420_888, it)) }
        val raw = map.getOutputSizes(ImageFormat.RAW_SENSOR).orEmpty()
        val fps = c[CC.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES].orEmpty().map { FpsRange(it.lower, it.upper) }

        val facing = when (c[CC.LENS_FACING]) {
            CameraMetadata.LENS_FACING_FRONT -> "Front"
            CameraMetadata.LENS_FACING_BACK -> "Back"
            else -> "External"
        }
        val level = when (c[CC.INFO_SUPPORTED_HARDWARE_LEVEL]) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "unknown"
        }
        val array = c[CC.SENSOR_INFO_ACTIVE_ARRAY_SIZE]
        val af = c[CC.CONTROL_AF_AVAILABLE_MODES] ?: IntArray(0)
        val apertures = c[CC.LENS_INFO_AVAILABLE_APERTURES]
        val focals = c[CC.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]
        val capabilities = c[CC.REQUEST_AVAILABLE_CAPABILITIES] ?: IntArray(0)

        val description = buildString {
            appendLine("camera id       $id ($facing)")
            appendLine("hardware level  $level")
            appendLine("active array    ${array?.let { "${it.width()} × ${it.height()}" } ?: "–"}")
            appendLine("orientation     ${c[CC.SENSOR_ORIENTATION] ?: "–"}°")
            appendLine("Bayer pattern   ${bayer(c[CC.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT])}")
            appendLine("focal length    ${focals?.joinToString { "$it mm" } ?: "–"}")
            appendLine("aperture        ${apertures?.joinToString { "f/$it" } ?: "–"}")
            appendLine("ISO             ${c[CC.SENSOR_INFO_SENSITIVITY_RANGE]?.let { "${it.lower}–${it.upper}" } ?: "–"}")
            appendLine("exposure        ${c[CC.SENSOR_INFO_EXPOSURE_TIME_RANGE]?.let {
                "${it.lower / 1000} µs – ${it.upper / 1_000_000} ms" } ?: "–"}")
            appendLine("fps ranges      ${fps.joinToString()}")
            appendLine("preview sizes   ${preview.size}, up to ${preview.last()}")
            appendLine("RAW capture     ${raw.maxByOrNull { it.width * it.height }?.let { "${it.width} × ${it.height}" } ?: "no"}")
            append("manual sensor   ${if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capabilities) "yes" else "no"}")
        }

        return CameraSpec(
            id = id,
            label = "$facing ($id)" + (focals?.firstOrNull()?.let { "  $it mm" } ?: ""),
            isFront = facing == "Front",
            sensorAspect = array?.takeIf { it.height() > 0 }
                ?.let { it.width().toDouble() / it.height() } ?: preview.last().aspect,
            previewModes = preview,
            analysisModes = yuv,
            fpsRanges = fps,
            afMode = listOf(
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
            ).firstOrNull { it in af } ?: CameraMetadata.CONTROL_AF_MODE_OFF,
            description = description,
        )
    }

    private fun bayer(cfa: Int?) = when (cfa) {
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> "RGGB"
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> "GRBG"
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> "GBRG"
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> "BGGR"
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGB -> "RGB"
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_MONO -> "mono"
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_NIR -> "NIR"
        else -> "–"
    }

    private fun <T> Array<T>?.orEmpty(): List<T> = this?.toList() ?: emptyList()
}
