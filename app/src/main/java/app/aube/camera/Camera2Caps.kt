package app.aube.camera

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as CM
import android.hardware.camera2.params.ColorSpaceTransform
import android.util.Size
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

/** [CameraCaps] of a Camera2 module. */
class Camera2Caps(override val id: String, val chars: CC) : CameraCaps {
    override val front = chars[CC.LENS_FACING] == CM.LENS_FACING_FRONT
    val sensorOrientation: Int = chars[CC.SENSOR_ORIENTATION] ?: 90
    private val hardware: Int = chars[CC.INFO_SUPPORTED_HARDWARE_LEVEL] ?: CM.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
    private val capabilities = chars[CC.REQUEST_AVAILABLE_CAPABILITIES] ?: intArrayOf()

    val active: Rect = chars[CC.SENSOR_INFO_ACTIVE_ARRAY_SIZE] ?: Rect(0, 0, 4000, 3000)
    override val nsRange: LongRange = chars[CC.SENSOR_INFO_EXPOSURE_TIME_RANGE]?.let { it.lower..it.upper } ?: LongRange.EMPTY
    override val isoRange: IntRange = chars[CC.SENSOR_INFO_SENSITIVITY_RANGE]?.let { it.lower..it.upper } ?: IntRange.EMPTY

    override val manualSensor = CM.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capabilities && !nsRange.isEmpty() && !isoRange.isEmpty()
    private val manualPost = CM.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in capabilities

    override val speeds = super.speeds
    override val isos = super.isos

    override val aperture: Float = chars[CC.LENS_INFO_AVAILABLE_APERTURES]?.firstOrNull() ?: 0f
    private val focal: Float = chars[CC.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull() ?: 0f

    /** From the sensor diagonal. */
    override val equivalent: Int = chars[CC.SENSOR_INFO_PHYSICAL_SIZE]?.let {
        val diag = hypot(it.width, it.height)
        if (diag > 0 && focal > 0) (focal * 43.27f / diag).roundToInt() else 0
    } ?: 0

    private val afModes = chars[CC.CONTROL_AF_AVAILABLE_MODES] ?: intArrayOf()
    override val hasAf = CM.CONTROL_AF_MODE_AUTO in afModes
    override val hasContinuousAf = CM.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes
    /** Diopters at the minimum focus distance; 0 = fixed-focus lens. */
    private val minFocus: Float = chars[CC.LENS_INFO_MINIMUM_FOCUS_DISTANCE] ?: 0f
    override val manualFocus = minFocus > 0 && manualSensor && CM.CONTROL_AF_MODE_OFF in afModes
    override val afRegions = (chars[CC.CONTROL_MAX_REGIONS_AF] ?: 0) > 0
    val aeRegions = (chars[CC.CONTROL_MAX_REGIONS_AE] ?: 0) > 0
    /** Face detection mode to request; 0 if there is none. */
    val faceMode: Int = (chars[CC.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES] ?: intArrayOf())
        .filter { it != CM.STATISTICS_FACE_DETECT_MODE_OFF }.minOrNull() ?: 0
    override val faces = faceMode != 0

    val aeModes = chars[CC.CONTROL_AE_AVAILABLE_MODES] ?: intArrayOf()
    override val evStep: Double = chars[CC.CONTROL_AE_COMPENSATION_STEP]?.toDouble() ?: 0.0
    override val evRange: IntRange = chars[CC.CONTROL_AE_COMPENSATION_RANGE]?.let { it.lower..it.upper } ?: 0..0
    override val aeLock = chars[CC.CONTROL_AE_LOCK_AVAILABLE] ?: (hardware != CM.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY)
    override val flash = chars[CC.FLASH_INFO_AVAILABLE] ?: false
    private val awbModes = chars[CC.CONTROL_AWB_AVAILABLE_MODES] ?: intArrayOf()
    private val mono = CM.CONTROL_EFFECT_MODE_MONO in (chars[CC.CONTROL_AVAILABLE_EFFECTS] ?: intArrayOf())
    val tonePoints: Int =
        if (manualPost && CM.TONEMAP_MODE_CONTRAST_CURVE in (chars[CC.TONEMAP_AVAILABLE_TONE_MAP_MODES] ?: intArrayOf()))
            (chars[CC.TONEMAP_MAX_CURVE_POINTS] ?: 0).coerceAtMost(64) else 0
    override val maxZoom: Float = (chars[CC.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM] ?: 1f).coerceIn(1f, 10f)

    private val colorMatrix1 = chars[CC.SENSOR_COLOR_TRANSFORM1]?.toArray()
    private val colorMatrix2 = chars[CC.SENSOR_COLOR_TRANSFORM2]?.toArray()
    private val k1 = ColorMath.illuminantKelvin(chars[CC.SENSOR_REFERENCE_ILLUMINANT1] ?: 0)
    private val k2 = ColorMath.illuminantKelvin(chars[CC.SENSOR_REFERENCE_ILLUMINANT2]?.toInt() ?: 0)
    private val kelvin = manualPost && colorMatrix1 != null && CM.CONTROL_AWB_MODE_OFF in awbModes

    fun wbGains(kelvin: Int): DoubleArray? = colorMatrix1?.let { ColorMath.gains(kelvin, it, k1, colorMatrix2, k2) }

    private val map = chars[CC.SCALER_STREAM_CONFIGURATION_MAP]
    private val jpegSizes: List<Size> = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
    private val previewSizes: List<Size> = map?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
    val rawSize: Size? =
        if (CM.REQUEST_AVAILABLE_CAPABILITIES_RAW in capabilities)
            map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { area(it) } else null

    override val raw = rawSize != null

    override val aspects: List<Aspect> = Aspect.entries.filter { a -> jpegSizes.any { matches(it, a) && area(it) > 900_000 } }
        .ifEmpty { listOf(Aspect.R4_3) }

    override fun supports(wb: Wb) = if (wb == Wb.KELVIN) kelvin else awbMode(wb) in awbModes

    override fun supports(style: Style) = when (style) {
        Style.STANDARD -> true
        Style.MONO -> mono
        else -> tonePoints >= 16
    }

    /** Lens position in diopters: finer near infinity, where the eye needs it. */
    fun diopters(position: Float) = minFocus * position.pow(1.8f)

    override fun focusLabel(position: Float): String {
        val d = diopters(position)
        if (d < 0.05f) return "∞"
        val m = 1.0 / d
        return if (m >= 3) "${decimal(m, 0)} m" else if (m >= 1) "${decimal(m)} m" else "${decimal(m * 100, 0)} cm"
    }

    override fun photoSize(q: Quality, aspect: Aspect): Dim? {
        val a = aspectOr(aspect)
        val sizes = jpegSizes.filter { matches(it, a) }.ifEmpty { jpegSizes }.sortedByDescending { area(it) }
        val large = sizes.firstOrNull() ?: return null
        val limit = when (q) {
            Quality.L -> return large.toDim()
            Quality.RAW_L -> return if (raw) large.toDim() else null
            Quality.M -> 0.60
            Quality.S -> 0.30
        }
        return sizes.firstOrNull { area(it) <= area(large) * limit && area(it) > 700_000 }?.toDim()
    }

    /** Preview with the same framing as the photo, capped at 1080 lines. */
    fun previewSize(photo: Dim): Size {
        val ratio = photo.ratio
        val usable = previewSizes.filter { it.height <= 1080 && it.width <= 1920 }.ifEmpty { previewSizes }
        val same = usable.filter { abs(it.width.toDouble() / it.height - ratio) < 0.03 }
        return same.maxByOrNull { area(it) }
            ?: usable.minByOrNull { abs(it.width.toDouble() / it.height - ratio) }
            ?: Size(640, 480)
    }

    override val level: String
        get() = when (hardware) {
            CM.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CM.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CM.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            3 -> "LEVEL 3"
            4 -> "EXTERNAL"
            else -> "?"
        }

    private fun matches(s: Size, a: Aspect) = abs(s.width.toDouble() / s.height - a.ratio) < 0.03
    private fun area(s: Size) = s.width.toLong() * s.height
    private fun Size.toDim() = Dim(width, height)

    private fun ColorSpaceTransform.toArray() = DoubleArray(9) { getElement(it % 3, it / 3).toDouble() }

    companion object {
        fun awbMode(wb: Wb) = when (wb) {
            Wb.SUN -> CM.CONTROL_AWB_MODE_DAYLIGHT
            Wb.SHADE -> CM.CONTROL_AWB_MODE_SHADE
            Wb.CLOUD -> CM.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            Wb.TUNGSTEN -> CM.CONTROL_AWB_MODE_INCANDESCENT
            Wb.FLUO -> CM.CONTROL_AWB_MODE_FLUORESCENT
            Wb.AUTO, Wb.KELVIN -> CM.CONTROL_AWB_MODE_AUTO
        }

        /** Usable modules, rear ones first. */
        fun all(ctx: Context): List<Camera2Caps> {
            val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            return mgr.cameraIdList.mapNotNull { id ->
                try {
                    Camera2Caps(id, mgr.getCameraCharacteristics(id)).takeIf { it.jpegSizes.isNotEmpty() && it.previewSizes.isNotEmpty() }
                } catch (e: Exception) {
                    null // advertised but unreadable module: skip it rather than block the others
                }
            }.sortedBy { it.front }
        }
    }
}
