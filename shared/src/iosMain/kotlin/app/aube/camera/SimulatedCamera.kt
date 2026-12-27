@file:OptIn(ExperimentalForeignApi::class)

package app.aube.camera

import app.aube.camera.ui.Color
import app.aube.camera.ui.imageOf
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSUserDefaults
import platform.Foundation.dataWithContentsOfFile
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImageView
import platform.UIKit.UIViewContentMode
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Stands in for the camera in the iPhone simulator, which has none: a coast at dawn whose brightness really depends
 * on the shutter speed and ISO, so that metering and the manual modes can be tried.
 */
class SimulatedCamera(private val host: Host, private val photos: IosPhotos) : CameraDriver {
    private class Lens(override val id: String, override val front: Boolean, override val equivalent: Int, override val aperture: Float, override val raw: Boolean) : CameraCaps {
        override val manualSensor = true
        override val nsRange = 15_000L..1_000_000_000L
        override val isoRange = 34..3264
        override val hasAf = true
        override val hasContinuousAf = true
        override val afRegions = true
        override val manualFocus = true
        override val faces = false
        override val aeLock = true
        override val flash = false
        override val evStep = 1.0 / 3
        override val evRange = -9..9
        override val maxZoom = 10f
        override val aspects = Aspect.entries.toList()
        override val level = "Simulator"
        override fun supports(wb: Wb) = true
        override fun supports(style: Style) = style == Style.STANDARD
        override fun focusLabel(position: Float) = if (position < 0.01f) "∞" else "${max(1, (position * 100).toInt())}"
        override fun photoSize(q: Quality, aspect: Aspect): Dim? {
            val w = when (q) { Quality.L -> 4032; Quality.M -> 2850; Quality.S -> 2016; Quality.RAW_L -> if (raw) 4032 else return null }
            return if (aspect.ratio >= 4 / 3.0) Dim(w, (w / aspect.ratio).toInt()) else Dim((w * 0.75 * aspect.ratio).toInt(), w * 3 / 4)
        }
    }

    override var listener: CameraDriver.Listener? = null
    override var nextNumber: () -> Int = { 1 }
    val view = UIImageView().apply { contentMode = UIViewContentMode.UIViewContentModeScaleAspectFill; clipsToBounds = true }

    private var lens: CameraCaps? = null
    private var params = CamParams()
    private var ratio = 4 / 3.0
    private var quality = Quality.L
    /** Path of a DNG file given at launch, saved with the photos to try RAW+JPEG. */
    private val rawSample = NSUserDefaults.standardUserDefaults.stringForKey("rawSample")
    private var pixels = IntArray(W * H)
    private var ns = 8_000_000L
    private var iso = 100
    private var focused = false
    private var burst = false
    private val frame: Later = Later(host) { onFrame() }

    override fun cameras(): List<CameraCaps> = listOf(Lens("wide", false, 26, 1.8f, rawSample != null), Lens("ultrawide", false, 13, 2.4f, false), Lens("front", true, 23, 2.2f, false))

    override fun open(caps: CameraCaps, photo: Dim, quality: Quality, params: CamParams): Boolean {
        lens = caps
        ratio = photo.ratio
        this.quality = quality
        this.params = params
        host.main { listener?.onSessionReady(); frame.start(0) }
        return true
    }

    override fun close() { lens = null; frame.stop() }
    override fun update(p: CamParams) { params = p }

    override fun halfPress() {
        listener?.onAf(if (params.afOp == AfOp.ONE_SHOT) AfUi.SEARCHING else AfUi.SERVO)
        host.schedule(250) { focused = true; if (params.afOp != AfOp.SERVO) listener?.onAf(AfUi.OK) }
    }

    override fun fullPress(continuous: Boolean) {
        burst = continuous
        host.schedule(if (focused) 0 else 300) { shoot() }
    }

    override fun release() {
        burst = false
        host.schedule(400) { focused = false; listener?.onAf(AfUi.IDLE) }
    }

    private fun shoot() {
        if (lens == null) return
        listener?.onExposureStart()
        val image = imageOf(pixels, W, H).image
        val size = Dim(1600, (1600 / ratio).toInt())
        UIGraphicsBeginImageContextWithOptions(CGSizeMake(size.width.toDouble(), size.height.toDouble()), true, 1.0)
        image.drawInRect(CGRectMake(0.0, (size.height - 1200) / 2.0, 1600.0, 1200.0))
        val photo = UIGraphicsGetImageFromCurrentImageContext()
        UIGraphicsEndImageContext()
        val jpeg = photo?.let { UIImageJPEGRepresentation(it, 0.9) } ?: return
        val raw = if (quality == Quality.RAW_L) rawSample?.let { NSData.dataWithContentsOfFile(it) } else null
        photos.save(nextNumber(), jpeg, raw, size) { saved, problem ->
            if (saved != null) listener?.onSaved(saved)
            problem?.let { listener?.onCameraError(it) }
        }
        listener?.onCaptureDone(!burst)
        if (burst) host.schedule(200) { if (burst) shoot() }
    }

    override fun buffer(quality: Quality) = 10
    override fun followRotation() {}

    override fun grab(size: Int): PreviewFrame? {
        val w = size; val h = max(16, (size / ratio).toInt())
        val (l, t, r, b) = Geometry.centerCrop(W, H, ratio)
        return PreviewFrame(IntArray(w * h) { pixels[(t + (b - t) * (it / w) / h) * W + l + (r - l) * (it % w) / w] }, w, h, 0)
    }

    override fun isCurrent(frame: PreviewFrame) = true

    // ------------------------------------------------------------------ scene

    private fun onFrame() {
        val c = lens ?: return
        if (params.autoExposure) {
            // The scene is well exposed at 1/125 s, ISO 100.
            val product = 8_000_000.0 * 100 * 2.0.pow(params.ev / 3.0)
            ns = 8_000_000; iso = (product / ns).toInt().coerceIn(c.isoRange)
            if (iso == c.isoRange.first) ns = (product / iso).toLong()
        } else { ns = params.previewNs; iso = params.previewIso }
        render((ns.toDouble() * iso / 8e8).toFloat())
        view.image = imageOf(pixels, W, H).image
        listener?.onFrame(FrameInfo(ns, iso, c.aperture, emptyList()))
        frame.start(100)
    }

    private fun render(gain: Float) {
        val curve = IntArray(1025) { val v = it / 1024f; (255 * (if (v <= 0.0031308f) 12.92f * v else 1.055f * v.pow(1 / 2.4f) - 0.055f)).toInt() }
        for (i in 0 until W * H) {
            fun part(k: Int) = curve[(min(1f, scene[i * 3 + k] * gain) * 1024).toInt()]
            pixels[i] = Color.rgb(part(0), part(1), part(2))
        }
    }

    private companion object {
        const val W = 480
        const val H = 360

        /** Linear light of the scene. */
        val scene by lazy {
            FloatArray(W * H * 3).also { out ->
                val horizon = 0.56f
                for (y in 0 until H) for (x in 0 until W) {
                    val u = x / W.toFloat(); val v = y / H.toFloat()
                    val sun = exp(-((u - 0.34f).pow(2) * 1.78f + (v - 0.5f).pow(2)) / 0.004f) * 1.6f
                    val glow = exp(-((u - 0.34f).pow(2) * 1.2f + (v - 0.54f).pow(2)) / 0.09f)
                    val c: FloatArray
                    if (v < horizon) {
                        val k = v / horizon
                        val cloud = max(0f, sin(u * 9 + sin(v * 30) * 1.4f) * sin(v * 26 + u * 3) - 0.35f) * 0.25f * k
                        c = floatArrayOf(0.09f + 0.35f * k * k + 0.55f * glow + cloud, 0.15f + 0.17f * k + 0.24f * glow + cloud * 0.6f, 0.34f + 0.02f * k + 0.05f * glow + cloud * 0.5f)
                        c[0] += sun; c[1] += sun * 0.8f; c[2] += sun * 0.45f
                    } else {
                        val k = (v - horizon) / (1 - horizon)
                        val wave = 0.75f + 0.25f * sin(y * (1.9f - k) + sin(u * 40 + y * 0.7f) * 1.6f)
                        val path = exp(-(u - 0.34f).pow(2) / (0.002f + 0.012f * k)) * wave * wave
                        c = floatArrayOf((0.10f + 0.12f * (1 - k)) * wave + 0.75f * path, (0.13f + 0.06f * (1 - k)) * wave + 0.36f * path, (0.20f + 0.03f * (1 - k)) * wave + 0.10f * path)
                    }
                    // Cliffs on the right, a lighthouse at their end.
                    val edge = 0.60f + 0.05f * sin(v * 23) + 0.03f * sin(v * 61) - max(0f, v - horizon) * 0.35f
                    val top = 0.33f + 0.05f * sin(u * 17) + 0.10f * max(0f, 0.86f - u) + 0.012f * sin(u * 90)
                    if (u > edge && v > top) {
                        val lit = (0.45f + 0.55f * exp(-(u - edge) * 9)) * (0.8f + 0.2f * sin(v * 95 + sin(u * 33) * 2))
                        c[0] = 0.21f * lit; c[1] = 0.105f * lit; c[2] = 0.062f * lit
                        if (v < top + 0.03f) { c[0] = 0.05f; c[1] = 0.075f; c[2] = 0.025f }
                    }
                    if (abs(u - 0.70f) < 0.008f + 0.004f * (v - 0.2f) && v in 0.20f..0.42f) for (k in 0..2) c[k] = if (v < 0.225f) 0.9f else 0.42f - k * 0.05f
                    for (k in 0..2) out[(y * W + x) * 3 + k] = c[k]
                }
            }
        }
    }
}
