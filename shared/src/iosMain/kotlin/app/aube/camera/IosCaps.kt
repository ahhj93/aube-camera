@file:OptIn(ExperimentalForeignApi::class)

package app.aube.camera

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.AVFoundation.*
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSNumber
import platform.Foundation.NSValue
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/** [CameraCaps] of an iPhone lens, for the [format] it uses when taking photos. */
class IosCaps(val device: AVCaptureDevice, private val format: AVCaptureDeviceFormat, override val raw: Boolean) : CameraCaps {
    override val id: String = device.uniqueID
    override val front = device.position == AVCaptureDevicePositionFront
    override val manualSensor = device.isExposureModeSupported(AVCaptureExposureModeCustom)
    override val nsRange = (CMTimeGetSeconds(format.minExposureDuration) * 1e9).toLong() + 1..(CMTimeGetSeconds(format.maxExposureDuration) * 1e9).toLong()
    override val isoRange = format.minISO.toInt() + 1..format.maxISO.toInt()
    override val speeds = super.speeds
    override val isos = super.isos
    override val aperture = device.lensAperture
    override val equivalent = (36 / (2 * tan(format.videoFieldOfView * PI / 360))).let { if (it.isFinite() && it < 1000) it.roundToInt() else 0 }

    override val hasAf = device.isFocusModeSupported(AVCaptureFocusModeAutoFocus)
    override val hasContinuousAf = device.isFocusModeSupported(AVCaptureFocusModeContinuousAutoFocus)
    override val afRegions = device.isFocusPointOfInterestSupported()
    override val manualFocus = device.isLockingFocusWithCustomLensPositionSupported()
    override val faces = true
    override val aeLock = device.isExposureModeSupported(AVCaptureExposureModeLocked)
    override val flash = device.hasFlash
    override val evStep = 1.0 / 3
    override val evRange = -9..9
    override val maxZoom = minOf(10.0, format.videoMaxZoomFactor).toFloat()
    /** Photos are always 4:3; the other shapes are cropped, in live view as in the file. */
    override val aspects = Aspect.entries.toList()
    override val level = "AVFoundation"

    override fun supports(wb: Wb) = wb == Wb.AUTO || device.isLockingWhiteBalanceWithCustomDeviceGainsSupported()
    override fun supports(style: Style) = style == Style.STANDARD

    /** Largest photo the sensor can take. */
    private val full: Dim = sizes(format).maxByOrNull { it.area } ?: Dim(4032, 3024)
    /** Plain sensor data only exists in the smallest one. */
    private val fullRaw: Dim = sizes(format).minByOrNull { it.area } ?: full

    override fun photoSize(q: Quality, aspect: Aspect): Dim? {
        val side = when (q) {
            Quality.L -> 1.0
            Quality.RAW_L -> if (raw) 1.0 else return null
            Quality.M -> sqrt(0.5)
            Quality.S -> 0.5
        }
        val base = if (q == Quality.RAW_L) fullRaw else full
        val w = base.width * side; val h = base.height * side
        fun even(v: Double) = v.toInt() / 2 * 2
        return if (aspect.ratio >= w / h) Dim(even(w), even(w / aspect.ratio)) else Dim(even(h * aspect.ratio), even(h))
    }

    /** iPhones do not tell distances: the scale goes from infinity to 100, the closest. */
    override fun focusLabel(position: Float) = if (position < 0.01f) "∞" else "${max(1, (position * 100).roundToInt())}"

    companion object {
        val iosAtLeast16 = app.aube.camera.ui.iosAtLeast(16)

        /** Photo sizes offered by a format, before any crop. */
        fun sizes(f: AVCaptureDeviceFormat): List<Dim> =
            if (iosAtLeast16) f.supportedMaxPhotoDimensions.map { (it as NSValue).CMVideoDimensionsValue.useContents { Dim(width, height) } }
            else listOf(f.highResolutionStillImageDimensions.useContents { Dim(width, height) })

        fun all(): List<IosCaps> {
            val types = listOf(AVCaptureDeviceTypeBuiltInWideAngleCamera, AVCaptureDeviceTypeBuiltInUltraWideCamera, AVCaptureDeviceTypeBuiltInTelephotoCamera)
            return AVCaptureDeviceDiscoverySession.discoverySessionWithDeviceTypes(types, AVMediaTypeVideo, AVCaptureDevicePositionUnspecified)
                .devices.mapNotNull { probe(it as AVCaptureDevice) }
                .sortedBy { (if (it.front) 100 else 0) + if (it.device.deviceType == AVCaptureDeviceTypeBuiltInWideAngleCamera) 0 else 1 }
        }

        /** Sets up a photo session without starting it: only then does iOS tell what the lens can really do. */
        private fun probe(device: AVCaptureDevice): IosCaps? {
            val input = AVCaptureDeviceInput.deviceInputWithDevice(device, null) ?: return null
            val session = AVCaptureSession()
            val output = AVCapturePhotoOutput()
            session.beginConfiguration()
            session.sessionPreset = AVCaptureSessionPresetPhoto
            if (!session.canAddInput(input)) return null
            session.addInput(input)
            if (session.canAddOutput(output)) session.addOutput(output)
            session.commitConfiguration()
            val caps = IosCaps(device, device.activeFormat, bayer(output) != null)
            session.removeInput(input)
            return caps
        }

        /** Plain sensor data, as opposed to Apple ProRAW, or null. */
        fun bayer(output: AVCapturePhotoOutput): UInt? =
            output.availableRawPhotoPixelFormatTypes.map { (it as NSNumber).unsignedIntValue }
                .firstOrNull { AVCapturePhotoOutput.isBayerRAWPixelFormat(it) }
    }
}
