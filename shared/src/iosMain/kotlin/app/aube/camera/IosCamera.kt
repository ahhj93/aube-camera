@file:OptIn(ExperimentalForeignApi::class)

package app.aube.camera

import app.aube.camera.ui.Color
import app.aube.camera.ui.RectF
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.cValue
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import platform.AVFoundation.*
import platform.CoreFoundation.CFRetain
import platform.CoreGraphics.CGPoint
import platform.CoreGraphics.CGPointMake
import platform.CoreMedia.CMSampleBufferGetImageBuffer
import platform.CoreMedia.CMSampleBufferRef
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMake
import platform.CoreMedia.CMVideoDimensions
import platform.CoreVideo.*
import platform.Foundation.CFBridgingRelease
import platform.Foundation.NSError
import platform.Foundation.NSLog
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIInterfaceOrientation
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSObject
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_time

/**
 * [CameraDriver] on top of AVFoundation. The session and the lens are only touched from [queue]; the preview layer
 * and the callbacks belong to the main thread.
 */
class IosCamera(private val photos: IosPhotos, private val interfaceOrientation: () -> UIInterfaceOrientation) : CameraDriver {
    override var listener: CameraDriver.Listener? = null
    override var nextNumber: () -> Int = { 1 }
    /** How the phone is held, which may differ from the way the screen is turned. */
    @Volatile var held: AVCaptureVideoOrientation = AVCaptureVideoOrientationLandscapeRight

    private val queue = dispatch_queue_create("app.aube.camera", null)
    private val frames = dispatch_queue_create("app.aube.frames", null)
    private val session = AVCaptureSession()
    val preview = AVCaptureVideoPreviewLayer(session = session).apply { videoGravity = AVLayerVideoGravityResizeAspectFill }
    private val photoOutput = AVCapturePhotoOutput()
    private val videoOutput = AVCaptureVideoDataOutput()
    private val faceOutput = AVCaptureMetadataOutput()

    // Main thread
    private var turned: UIInterfaceOrientation = -1
    private var faces: List<RectF> = emptyList()
    private var opened = 0

    // Camera queue
    private var caps: IosCaps? = null
    private var input: AVCaptureDeviceInput? = null
    private var params = CamParams()
    private var applied: CamParams? = null
    private var target = Dim(4032, 3024)
    private var quality = Quality.L
    private var generation = 0
    private var focusing = false      // a scan is running, or its result is held
    private var scanning = false
    private var shootWhenFocused = false
    private var burst = false
    private var inFlight = 0
    /** The lens has the settings of a photo being taken: leave it alone. */
    private var holding = false
    private var saving = 0
    private val captures = HashSet<Capture>()

    init {
        val center = NSNotificationCenter.defaultCenter
        fun on(name: String?, block: (NSNotification?) -> Unit) {
            center.addObserverForName(name, session, NSOperationQueue.mainQueue) { block(it) }
        }
        on(AVCaptureSessionRuntimeErrorNotification) { if (opened > 0) listener?.onCameraLost(Str.ERROR_OPEN()) }
        on(AVCaptureSessionWasInterruptedNotification) { if (opened > 0) listener?.onCameraError(Str.ERROR_IN_USE()) }
    }

    private fun later(ms: Long, block: () -> Unit) = dispatch_after(dispatch_time(DISPATCH_TIME_NOW, ms * 1_000_000), queue, block)
    private fun run(block: () -> Unit) = dispatch_async(queue, block)
    private fun main(block: () -> Unit) = dispatch_async(dispatch_get_main_queue(), block)

    // ------------------------------------------------------------------ session

    override fun cameras(): List<CameraCaps> = IosCaps.all()

    override fun open(caps: CameraCaps, photo: Dim, quality: Quality, params: CamParams): Boolean {
        val mine = ++opened
        turned = -1
        faces = emptyList()
        run {
            this.caps = caps as IosCaps
            this.params = params
            this.quality = quality
            target = photo
            applied = null
            focusing = false; scanning = false; shootWhenFocused = false; burst = false; inFlight = 0; holding = false
            generation = mine
            if (!configure(caps)) { main { if (mine == opened) listener?.onCameraLost(Str.ERROR_OPEN()) }; return@run }
            if (!session.running) session.startRunning()
            apply()
            main { if (mine == opened) listener?.onSessionReady() }
            report(mine)
        }
        return true
    }

    override fun close() {
        opened++
        run { generation = -1; session.stopRunning() }
    }

    private fun configure(c: IosCaps): Boolean {
        if (input?.device == c.device) return true
        session.beginConfiguration()
        session.sessionPreset = AVCaptureSessionPresetPhoto
        input?.let { session.removeInput(it) }
        input = null
        val next = AVCaptureDeviceInput.deviceInputWithDevice(c.device, null)
        val ok = next != null && session.canAddInput(next)
        if (ok) {
            session.addInput(next!!)
            input = next
            for (o in listOf(photoOutput, videoOutput, faceOutput)) if (o !in session.outputs && session.canAddOutput(o)) session.addOutput(o)
            videoOutput.alwaysDiscardsLateVideoFrames = true
            videoOutput.videoSettings = mapOf<Any?, Any?>(CFBridgingRelease(CFRetain(kCVPixelBufferPixelFormatTypeKey)) to kCVPixelFormatType_420YpCbCr8BiPlanarFullRange)
            videoOutput.setSampleBufferDelegate(sampler, frames)
            faceOutput.setMetadataObjectsDelegate(faceWatcher, dispatch_get_main_queue())
        }
        session.commitConfiguration()
        if (!ok) return false
        // These depend on the format of the lens, which is only settled now. A wrong value would crash the app.
        if (AVMetadataObjectTypeFace in faceOutput.availableMetadataObjectTypes) faceOutput.metadataObjectTypes = listOf(AVMetadataObjectTypeFace)
        photoOutput.maxPhotoQualityPrioritization = AVCapturePhotoQualityPrioritizationBalanced
        if (IosCaps.iosAtLeast16) IosCaps.sizes(c.device.activeFormat).maxByOrNull { it.area }?.let { photoOutput.maxPhotoDimensions = dimensions(it) }
        else photoOutput.highResolutionCaptureEnabled = true
        return true
    }

    private fun dimensions(d: Dim): CValue<CMVideoDimensions> = cValue { width = d.width; height = d.height }

    /** Sends the values chosen by the phone, about ten times a second. */
    private fun report(mine: Int) {
        if (generation != mine) return
        caps?.device?.let { d ->
            val ns = (CMTimeGetSeconds(d.exposureDuration) * 1e9).toLong()
            val iso = d.ISO.roundToInt()
            val aperture = d.lensAperture
            main { if (mine == opened) listener?.onFrame(FrameInfo(ns.takeIf { it > 0 }, iso.takeIf { it > 0 }, aperture, faces)) }
        }
        later(100) { report(mine) }
    }

    // ------------------------------------------------------------------ settings

    /** AF and metering point on the sensor. Computed on the main thread, where the preview layer lives. */
    private var point: CValue<CGPoint> = CGPointMake(0.5, 0.5)

    override fun update(p: CamParams) {
        val u = p.afU
        val onSensor = if (u == null) CGPointMake(0.5, 0.5) else preview.bounds.useContents {
            preview.captureDevicePointOfInterestForPoint(CGPointMake(u * size.width, p.afV * size.height))
        }
        run { point = onSensor; params = p; apply() }
    }

    /** Returns false if another app holds the lens. */
    private inline fun configure(device: AVCaptureDevice, block: () -> Unit): Boolean {
        if (!device.lockForConfiguration(null)) return false
        block()
        device.unlockForConfiguration()
        return true
    }

    /** Sends to the lens what changed since the last time. */
    private fun apply() {
        val c = caps ?: return
        val d = c.device
        val p = params
        val old = applied
        if (p == old || holding) return
        applied = p
        configure(d) {
            val zoom = (if (p.loupe) p.zoom * LOUPE else p.zoom).toDouble().coerceIn(1.0, d.activeFormat.videoMaxZoomFactor)
            if (d.videoZoomFactor != zoom) d.videoZoomFactor = zoom

            if (p.autoExposure || !c.manualSensor) {
                val spot = p.metering == Metering.SPOT
                if (d.isExposurePointOfInterestSupported()) d.exposurePointOfInterest = if (spot) point else CGPointMake(0.5, 0.5)
                val mode = if (p.aeLock && c.aeLock) AVCaptureExposureModeLocked else AVCaptureExposureModeContinuousAutoExposure
                if (d.isExposureModeSupported(mode) && (d.exposureMode != mode || spot)) d.exposureMode = mode
                val bias = (p.ev / 3f).coerceIn(d.minExposureTargetBias, d.maxExposureTargetBias)
                if (d.exposureTargetBias != bias) d.setExposureTargetBias(bias, null)
            } else expose(d, p.previewNs, p.previewIso, null)

            if (old == null || old.wb != p.wb || old.kelvin != p.kelvin) whiteBalance(d, p)
            if (!focusing) idleFocus(c, p)
        }
    }

    /** Sets the exposure by hand, then runs [done] once a frame uses it. The device must be locked. */
    private fun expose(d: AVCaptureDevice, ns: Long, iso: Int, done: (() -> Unit)?) {
        val f = d.activeFormat
        val time = ns.coerceIn((CMTimeGetSeconds(f.minExposureDuration) * 1e9).toLong() + 1, (CMTimeGetSeconds(f.maxExposureDuration) * 1e9).toLong())
        d.setExposureModeCustomWithDuration(CMTimeMake(time, 1_000_000_000), iso.toFloat().coerceIn(f.minISO, f.maxISO)) { done?.invoke() }
    }

    private fun whiteBalance(d: AVCaptureDevice, p: CamParams) {
        val kelvin = when (p.wb) {
            Wb.AUTO -> {
                if (d.isWhiteBalanceModeSupported(AVCaptureWhiteBalanceModeContinuousAutoWhiteBalance)) d.whiteBalanceMode = AVCaptureWhiteBalanceModeContinuousAutoWhiteBalance
                return
            }
            Wb.SUN -> 5200
            Wb.SHADE -> 7000
            Wb.CLOUD -> 6000
            Wb.TUNGSTEN -> 3200
            Wb.FLUO -> 4000
            Wb.KELVIN -> p.kelvin
        }
        if (!d.isLockingWhiteBalanceWithCustomDeviceGainsSupported()) return
        val top = d.maxWhiteBalanceGain
        val gains = d.deviceWhiteBalanceGainsForTemperatureAndTintValues(cValue { temperature = kelvin.toFloat(); tint = 0f }).useContents {
            floatArrayOf(redGain, greenGain, blueGain)
        }
        d.setWhiteBalanceModeLockedWithDeviceWhiteBalanceGains(cValue {
            redGain = gains[0].coerceIn(1f, top); greenGain = gains[1].coerceIn(1f, top); blueGain = gains[2].coerceIn(1f, top)
        }, null)
    }

    /** Focus while no scan is held. The device must be locked. */
    private fun idleFocus(c: IosCaps, p: CamParams) {
        val d = c.device
        if (p.afOp == AfOp.MF && c.manualFocus) {
            val lens = 1 - p.focus // for iOS, 1 is infinity
            if (d.focusMode != AVCaptureFocusModeLocked || abs(d.lensPosition - lens) > 0.002f) d.setFocusModeLockedWithLensPosition(lens, null)
        } else if (c.hasContinuousAf && d.focusMode != AVCaptureFocusModeContinuousAutoFocus) {
            if (c.afRegions) d.focusPointOfInterest = CGPointMake(0.5, 0.5)
            d.focusMode = AVCaptureFocusModeContinuousAutoFocus
        }
    }

    // ------------------------------------------------------------------ focus

    private fun af(state: AfUi) = main { listener?.onAf(state) }
    private fun needsAf() = params.afOp == AfOp.ONE_SHOT && caps?.hasAf == true

    override fun halfPress() = run { focus() }

    private fun focus() {
        val c = caps ?: return
        if (generation < 0) return
        if (!needsAf()) { af(if (params.afOp == AfOp.SERVO) AfUi.SERVO else AfUi.OK); return }
        focusing = true
        scanning = true
        val mine = ++scan
        configure(c.device) {
            if (c.afRegions) c.device.focusPointOfInterest = point
            c.device.focusMode = AVCaptureFocusModeAutoFocus
        }
        af(AfUi.SEARCHING)
        later(150) { watchFocus(mine, nowMs() + 3000) }
    }

    private var scan = 0

    /** iOS only tells when the lens stops moving, not whether the result is sharp. */
    private fun watchFocus(mine: Int, deadline: Long) {
        if (mine != scan || !scanning) return
        val moving = caps?.device?.isAdjustingFocus() == true
        if (moving && nowMs() < deadline) { later(40) { watchFocus(mine, deadline) }; return }
        scanning = false
        af(if (moving) AfUi.FAIL else AfUi.OK)
        if (shootWhenFocused) { shootWhenFocused = false; capture() }
    }

    override fun fullPress(continuous: Boolean) = run {
        if (generation >= 0) {
            burst = continuous
            if (scanning) shootWhenFocused = true
            else if (needsAf() && !focusing) { focus(); shootWhenFocused = true }
            else capture()
        }
    }

    override fun release() = run {
        burst = false
        if (shootWhenFocused || inFlight > 0) releaseWhenDone = true else unlock()
    }

    private var releaseWhenDone = false

    private fun unlock() {
        releaseWhenDone = false
        scan++
        scanning = false
        if (focusing) {
            focusing = false
            caps?.let { c -> configure(c.device) { idleFocus(c, params) } }
        }
        af(AfUi.IDLE)
    }

    // ------------------------------------------------------------------ photos

    override fun buffer(quality: Quality) = if (quality == Quality.RAW_L) 3 else BUFFER

    private var shotCount = 0

    private fun free() = max(0, buffer(quality) - inFlight - saving)
    private fun sendBuffer() { val n = free(); main { listener?.onBuffer(n) } }

    private fun capture() {
        val c = caps ?: return
        val p = params
        if (free() == 0) { afterCapture(); return }
        inFlight++
        sendBuffer()
        // The live view simulates long exposures and may be magnified: set the real values just for the photo.
        holding = true
        val mine = generation
        val shots = ++shotCount
        later(12_000 + 2 * p.ns / 1_000_000) {
            if (mine == generation && inFlight > 0 && shots == shotCount) main { listener?.onCameraLost(Str.ERROR_PHOTO_STUCK()) }
        }
        if (p.loupe) configure(c.device) { c.device.videoZoomFactor = p.zoom.toDouble() }
        val manual = !p.autoExposure && c.manualSensor && (p.ns != p.previewNs || p.iso != p.previewIso)
        if (manual && configure(c.device) { expose(c.device, p.ns, p.iso) { run { if (mine == generation) shoot(c, p) } } }) return
        if (p.loupe) later(200) { if (mine == generation) shoot(c, p) } else shoot(c, p)
    }

    private fun shoot(c: IosCaps, p: CamParams) {
        val connection = photoOutput.connectionWithMediaType(AVMediaTypeVideo)
        if (connection == null || !connection.active || !session.running) {
            // A phone call or another app took the camera: asking for a photo now would crash the app.
            burst = false
            main { listener?.onCameraError(Str.ERROR_CAPTURE()) }
            finished()
            return
        }
        // iOS refuses to combine RAW and digital zoom: the photo is then a plain JPEG.
        val zoomed = c.device.videoZoomFactor != 1.0
        val raw = if (quality == Quality.RAW_L && !zoomed) IosCaps.bayer(photoOutput) else null
        val noRaw = if (quality != Quality.RAW_L || raw != null) null else if (zoomed) Str.RAW_ZOOMED() else Str.RAW_NOT_SAVED("AVFoundation")
        val jpeg = mapOf<Any?, Any?>(AVVideoCodecKey to AVVideoCodecTypeJPEG)
        val settings = if (raw != null) AVCapturePhotoSettings.photoSettingsWithRawPixelFormatType(raw, jpeg) else AVCapturePhotoSettings.photoSettingsWithFormat(jpeg)
        if (IosCaps.iosAtLeast16) {
            // The smallest size that still covers the one asked for.
            val sizes = IosCaps.sizes(c.device.activeFormat).sortedBy { it.area }
            (sizes.firstOrNull { it.width >= target.width && it.height >= target.height } ?: sizes.lastOrNull())?.let { settings.maxPhotoDimensions = dimensions(it) }
        } else settings.highResolutionPhotoEnabled = true
        settings.photoQualityPrioritization = if (burst || raw != null) AVCapturePhotoQualityPrioritizationSpeed else AVCapturePhotoQualityPrioritizationBalanced
        val flash = when (p.flash) {
            Flash.OFF -> AVCaptureFlashModeOff
            Flash.AUTO -> AVCaptureFlashModeAuto
            Flash.ON -> AVCaptureFlashModeOn
        }
        if (photoOutput.supportedFlashModes.any { (it as NSNumber).longValue == flash }) settings.flashMode = flash
        if (connection.supportsVideoOrientation) connection.videoOrientation = held
        val shot = Capture(nextNumber(), target, noRaw)
        captures += shot
        photoOutput.capturePhotoWithSettings(settings, shot)
    }

    /** One photo, until its files are ready. [noRaw] says why there will be no RAW file, if one was asked for. */
    private inner class Capture(private val number: Int, private val size: Dim, private val noRaw: String?) : NSObject(), AVCapturePhotoCaptureDelegateProtocol {
        private var jpeg: platform.Foundation.NSData? = null
        private var raw: platform.Foundation.NSData? = null

        override fun captureOutput(output: AVCapturePhotoOutput, willCapturePhotoForResolvedSettings: AVCaptureResolvedPhotoSettings) = main { listener?.onExposureStart() }

        override fun captureOutput(output: AVCapturePhotoOutput, didFinishProcessingPhoto: AVCapturePhoto, error: NSError?) {
            if (error != null) { NSLog("Aube: photo $number failed"); return }
            val data = didFinishProcessingPhoto.fileDataRepresentation()
            if (didFinishProcessingPhoto.isRawPhoto()) raw = data else jpeg = data
        }

        override fun captureOutput(output: AVCapturePhotoOutput, didFinishCaptureForResolvedSettings: AVCaptureResolvedPhotoSettings, error: NSError?) = run {
            captures -= this
            val data = jpeg
            if (data == null) {
                burst = false
                main { listener?.onCameraError(Str.ERROR_CAPTURE()) }
            } else {
                saving++
                photos.save(number, data, raw, size) { saved, problem ->
                    main {
                        if (saved != null) listener?.onSaved(saved)
                        (problem ?: noRaw)?.let { listener?.onCameraError(it) }
                    }
                    run { saving--; sendBuffer(); if (burst && inFlight == 0) afterCapture() }
                }
            }
            finished()
        }
    }

    /** A photo has left the sensor, or could not be taken. */
    private fun finished() {
        inFlight = max(0, inFlight - 1)
        sendBuffer()
        if (inFlight == 0) {
            holding = false
            applied = null // back to the values of the live view
            apply()
        }
        afterCapture()
    }

    private fun afterCapture() {
        while (burst && inFlight < 2 && free() > 0) capture()
        if (inFlight == 0 && releaseWhenDone) unlock()
        val idle = inFlight == 0 && !burst
        main { listener?.onCaptureDone(idle) }
    }

    // ------------------------------------------------------------------ live view

    override fun followRotation() {
        val now = interfaceOrientation()
        if (now == turned) return
        turned = now
        val video = if (now == UIInterfaceOrientationLandscapeLeft) AVCaptureVideoOrientationLandscapeLeft else AVCaptureVideoOrientationLandscapeRight
        preview.connection?.let { if (it.supportsVideoOrientation) it.videoOrientation = video }
        run {
            videoOutput.connectionWithMediaType(AVMediaTypeVideo)?.let {
                if (it.supportsVideoOrientation) it.videoOrientation = video
                // Same as the live view, which shows the front camera like a mirror.
                if (it.supportsVideoMirroring) { it.automaticallyAdjustsVideoMirroring = false; it.videoMirrored = caps?.front == true }
            }
        }
    }

    @Volatile private var wanted = 0
    @Volatile private var latest: PreviewFrame? = null

    /** Returns the last copy, and has the next frame copied. */
    override fun grab(size: Int): PreviewFrame? {
        wanted = size
        return latest?.takeIf { max(it.width, it.height) == size }?.also { latest = null }
    }

    override fun isCurrent(frame: PreviewFrame) = true

    private val sampler = object : NSObject(), AVCaptureVideoDataOutputSampleBufferDelegateProtocol {
        override fun captureOutput(output: AVCaptureOutput, didOutputSampleBuffer: CMSampleBufferRef?, fromConnection: AVCaptureConnection) {
            val size = wanted
            if (size == 0) return
            wanted = 0
            latest = copy(CMSampleBufferGetImageBuffer(didOutputSampleBuffer) ?: return, size)
        }
    }

    /** Small RGB copy of the visible part of a frame. */
    private fun copy(buffer: CVImageBufferRef, size: Int): PreviewFrame? {
        CVPixelBufferLockBaseAddress(buffer, kCVPixelBufferLock_ReadOnly)
        try {
            val luma: CPointer<UByteVar> = CVPixelBufferGetBaseAddressOfPlane(buffer, 0u)?.reinterpret() ?: return null
            val chroma: CPointer<UByteVar> = CVPixelBufferGetBaseAddressOfPlane(buffer, 1u)?.reinterpret() ?: return null
            val lumaRow = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0u).toInt()
            val chromaRow = CVPixelBufferGetBytesPerRowOfPlane(buffer, 1u).toInt()
            val bw = CVPixelBufferGetWidth(buffer).toInt(); val bh = CVPixelBufferGetHeight(buffer).toInt()
            val (l, t, r, b) = Geometry.centerCrop(bw, bh, target.ratio)
            val w = size; val h = max(16, (size / target.ratio).toInt())
            val px = IntArray(w * h)
            for (y in 0 until h) {
                val sy = t + (b - t) * y / h
                for (x in 0 until w) {
                    val sx = l + (r - l) * x / w
                    val c = sy / 2 * chromaRow + sx / 2 * 2
                    val yy = luma[sy * lumaRow + sx].toInt()
                    val cb = chroma[c].toInt() - 128; val cr = chroma[c + 1].toInt() - 128
                    val red = (yy + (cr * 359 shr 8)).coerceIn(0, 255)
                    val green = (yy - (cb * 88 + cr * 183 shr 8)).coerceIn(0, 255)
                    val blue = (yy + (cb * 454 shr 8)).coerceIn(0, 255)
                    px[y * w + x] = Color.rgb(red, green, blue)
                }
            }
            return PreviewFrame(px, w, h, 0)
        } finally {
            CVPixelBufferUnlockBaseAddress(buffer, kCVPixelBufferLock_ReadOnly)
        }
    }

    private val faceWatcher = object : NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {
        override fun captureOutput(output: AVCaptureOutput, didOutputMetadataObjects: List<*>, fromConnection: AVCaptureConnection) {
            val (vw, vh) = preview.bounds.useContents { size.width to size.height }
            if (vw <= 0 || vh <= 0) return
            faces = didOutputMetadataObjects.mapNotNull { o ->
                preview.transformedMetadataObjectForMetadataObject(o as AVMetadataObject)?.bounds?.useContents {
                    RectF((origin.x / vw).toFloat(), (origin.y / vh).toFloat(), ((origin.x + size.width) / vw).toFloat(), ((origin.y + size.height) / vh).toFloat())
                }
            }
        }
    }

    private companion object {
        const val BUFFER = 10
        const val LOUPE = 5f
    }
}
