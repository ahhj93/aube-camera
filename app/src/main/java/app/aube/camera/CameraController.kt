package app.aube.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as CM
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.TonemapCurve
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import app.aube.camera.ui.RectF
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max

/** Camera2 pipeline, on its own thread. Everything about the view that shows the image is left to [AndroidCamera]. */
class CameraController(private val ctx: Context, private val listener: Listener) {
    /** Same as [CameraDriver.Listener], plus the size of the preview. */
    interface Listener : CameraDriver.Listener {
        fun onSession(preview: Size)
    }

    private class Shot(val number: Int, val orientation: Int)

    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("camera").apply { start() }
    private val cam = Handler(thread.looper)
    private val io = Executors.newSingleThreadExecutor()

    // Everything below is only touched from the "camera" thread.
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var jpegReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    private var caps: Camera2Caps? = null
    private var params = CamParams()
    private var streamRatio = 4.0 / 3
    private var displayDegrees = 90
    private var generation = 0

    private var afActive = false       // focus requested and held
    private var afWaiting = false
    private var afTag = 0
    private var afDeadline = 0L
    private var shootWhenFocused = false
    private var burst = false
    private var releaseWhenDone = false
    private var precapture = 0         // 0 idle, 1 triggered, 2 running
    private var precaptureDeadline = 0L

    private var inFlight = 0
    private var pendingSaves = 0
    private val jpegShots = ArrayDeque<Shot>()
    private val rawShots = ArrayDeque<Shot>()
    private val rawResults = HashMap<Long, TotalCaptureResult>()
    private val rawImages = HashMap<Long, Image>()
    private var lastFrameSent = 0L
    private var lastPreviewAt = 0L
    private var lastShotAt = 0L
    private var lastTransform: ColorSpaceTransform? = null
    private var faceRects: List<RectF> = emptyList()

    /** Physical orientation of the phone (0, 90, 180, 270) when the shutter fires; -1 if unknown. */
    @Volatile var deviceDegrees = -1
    @Volatile var nextNumber: () -> Int = { 1 }

    // ------------------------------------------------------------------ open / close

    @SuppressLint("MissingPermission") // checked by the activity before the call
    fun open(caps: Camera2Caps, texture: SurfaceTexture, photo: Dim, raw: Boolean, displayDegrees: Int, params: CamParams) = cam.post {
        closeNow()
        val gen = ++generation
        this.caps = caps
        this.params = params
        this.displayDegrees = displayDegrees
        val preview = caps.previewSize(photo)
        streamRatio = preview.width.toDouble() / preview.height
        texture.setDefaultBufferSize(preview.width, preview.height)
        val surface = Surface(texture)
        previewSurface = surface
        val jpeg = ImageReader.newInstance(photo.width, photo.height, ImageFormat.JPEG, 3)
        jpeg.setOnImageAvailableListener({ onJpeg(it) }, cam)
        jpegReader = jpeg
        val rawR = if (raw) caps.rawSize?.let { ImageReader.newInstance(it.width, it.height, ImageFormat.RAW_SENSOR, 3) } else null
        rawR?.setOnImageAvailableListener({ onRaw(it) }, cam)
        rawReader = rawR

        val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            mgr.openCamera(caps.id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (gen != generation) { d.close(); return }
                    device = d
                    createSession(d, listOfNotNull(surface, jpeg.surface, rawR?.surface), preview, gen)
                }

                override fun onDisconnected(d: CameraDevice) {
                    d.close()
                    if (gen == generation) lost(Str.ERROR_IN_USE())
                }

                override fun onError(d: CameraDevice, error: Int) {
                    d.close()
                    if (gen == generation) lost(Str.ERROR_DEVICE(error))
                }
            }, cam)
        } catch (e: Exception) {
            Log.e(TAG, "openCamera", e)
            lost(Str.ERROR_OPEN())
        }
    }

    @Suppress("DEPRECATION") // the SessionConfiguration overload only exists since Android 9
    private fun createSession(d: CameraDevice, surfaces: List<Surface>, preview: Size, gen: Int) {
        try {
            d.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (gen != generation) return
                    session = s
                    lastPreviewAt = SystemClock.elapsedRealtime()
                    refresh()
                    cam.removeCallbacks(watchdog)
                    cam.postDelayed(watchdog, 2000)
                    main.post { listener.onSession(preview) }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (gen == generation) fail(Str.ERROR_FORMAT())
                }
            }, cam)
        } catch (e: Exception) {
            Log.e(TAG, "createCaptureSession", e)
            fail(Str.ERROR_PREVIEW())
        }
    }

    /** Releases the camera, and waits for completion so that the next app can open it. */
    fun close() {
        val latch = CountDownLatch(1)
        cam.post { generation++; closeNow(); latch.countDown() }
        latch.await(2500, TimeUnit.MILLISECONDS)
    }

    fun shutdown() {
        close()
        thread.quitSafely()
        io.shutdown() // saves already queued will complete
    }

    private fun closeNow() {
        // A photo already exposed must not be lost: drain what is ready before closing.
        cam.removeCallbacks(watchdog)
        jpegReader?.let { runCatching { onJpeg(it) } }
        try { device?.close() } catch (e: Exception) { Log.w(TAG, "close", e) }
        device = null; session = null
        jpegReader?.close(); jpegReader = null
        rawImages.values.forEach { it.close() }
        rawImages.clear(); rawResults.clear(); jpegShots.clear(); rawShots.clear()
        // A RAW being written still uses an image from the reader, so the reader is closed afterwards.
        rawReader?.let { r -> io.execute { r.close() } }; rawReader = null
        previewSurface?.release(); previewSurface = null
        inFlight = 0; afActive = false; afWaiting = false; shootWhenFocused = false; burst = false
        releaseWhenDone = false; precapture = 0; lastTransform = null; faceRects = emptyList()
    }

    private fun lost(message: String) {
        Log.e(TAG, "camera lost: $message")
        generation++
        closeNow()
        main.post { listener.onCameraLost(message) }
    }

    /** Some drivers freeze silently: reopen the camera rather than leave a dead image. */
    private val watchdog = object : Runnable {
        override fun run() {
            if (session == null) return
            val now = SystemClock.elapsedRealtime()
            val exposureMs = if (params.autoExposure) 1000 else 2 * params.ns / 1_000_000
            val photoStuck = (inFlight > 0 || jpegShots.isNotEmpty()) && now - lastShotAt > 10_000 + exposureMs
            if (photoStuck || now - lastPreviewAt > 7000 + exposureMs) {
                lost((if (photoStuck) Str.ERROR_PHOTO_STUCK else Str.ERROR_PREVIEW_STUCK)())
            } else cam.postDelayed(this, 2000)
        }
    }

    private fun fail(message: String) = main.post { listener.onCameraError(message) }

    // ------------------------------------------------------------------ commands

    fun update(p: CamParams) = cam.post {
        if (p != params) { params = p; refresh() }
    }

    /** The phone was flipped (landscape ↔ reverse landscape). */
    fun setDisplay(degrees: Int) = cam.post { displayDegrees = degrees; refresh() }

    /** Half-press: focuses and holds. */
    fun halfPress() = cam.post { focus() }

    /** Full press: fires as soon as focus is done. */
    fun fullPress(continuous: Boolean) = cam.post {
        if (session == null) return@post
        burst = continuous
        releaseWhenDone = false
        when {
            afWaiting -> shootWhenFocused = true
            needsAf() && !afActive -> { focus(); shootWhenFocused = true }
            else -> shoot()
        }
    }

    /** Release: stops the burst and hands control back to autofocus. */
    fun release() = cam.post {
        burst = false
        if (inFlight > 0 || shootWhenFocused || precapture > 0) releaseWhenDone = true else unlockFocus()
    }

    private fun needsAf() = params.afOp == AfOp.ONE_SHOT && caps?.hasAf == true

    private fun focus() {
        val s = session ?: return
        if (!needsAf()) {
            sendAf(if (params.afOp == AfOp.SERVO) AfUi.SERVO else AfUi.OK)
            return
        }
        try {
            // Cancel any previous lock, then start a new tagged scan.
            afTag++
            afActive = true
            afWaiting = true
            afDeadline = SystemClock.elapsedRealtime() + 3000
            build(false)?.let {
                it.set(CaptureRequest.CONTROL_AF_TRIGGER, CM.CONTROL_AF_TRIGGER_CANCEL)
                s.capture(it.build(), null, cam)
            }
            afTag++
            refresh()
            build(false)?.let {
                it.set(CaptureRequest.CONTROL_AF_TRIGGER, CM.CONTROL_AF_TRIGGER_START)
                s.capture(it.build(), previewCallback, cam)
            }
            sendAf(AfUi.SEARCHING)
        } catch (e: Exception) {
            Log.w(TAG, "focus", e)
            afWaiting = false
        }
    }

    private fun unlockFocus() {
        releaseWhenDone = false
        val wasActive = afActive
        afActive = false; afWaiting = false; shootWhenFocused = false
        if (wasActive) {
            try {
                afTag++
                build(false)?.let {
                    it.set(CaptureRequest.CONTROL_AF_TRIGGER, CM.CONTROL_AF_TRIGGER_CANCEL)
                    session?.capture(it.build(), null, cam)
                }
            } catch (e: Exception) { Log.w(TAG, "unlockFocus", e) }
            refresh()
        }
        sendAf(AfUi.IDLE)
    }

    private fun sendAf(state: AfUi) = main.post { listener.onAf(state) }

    private fun shoot() {
        val c = caps ?: return
        val flashPossible = params.autoExposure && c.flash && params.flash != Flash.OFF
        if (flashPossible && precapture == 0) {
            // Pre-flash: lets exposure settle before the actual shot.
            try {
                build(false)?.let {
                    it.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CM.CONTROL_AE_PRECAPTURE_TRIGGER_START)
                    precapture = 1
                    precaptureDeadline = SystemClock.elapsedRealtime() + 2000
                    session?.capture(it.build(), previewCallback, cam)
                }
                return
            } catch (e: Exception) { Log.w(TAG, "precapture", e) }
        }
        captureStill()
    }

    private fun captureStill() {
        val s = session ?: return
        val c = caps ?: return
        precapture = 0
        if (freeBuffer() <= 0) { afterCapture(); return }
        val b = build(true) ?: return
        val orientation = Geometry.jpegOrientation(c.sensorOrientation, max(0, deviceDegrees), c.front)
        b.set(CaptureRequest.JPEG_ORIENTATION, orientation)
        b.set(CaptureRequest.JPEG_QUALITY, 96.toByte())
        val shot = Shot(nextNumber(), orientation)
        val hasRaw = rawReader != null
        Log.i(TAG, "shot ${shot.number}: device at $deviceDegrees°, JPEG at $orientation°")
        try {
            s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frame: Long) {
                    main.post { listener.onExposureStart() }
                }

                override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                    if (s !== session) return
                    if (hasRaw) {
                        result[CaptureResult.SENSOR_TIMESTAMP]?.let { rawResults[it] = result }
                        matchRaw()
                    }
                    inFlight = max(0, inFlight - 1)
                    afterCapture()
                }

                override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                    if (s !== session) return
                    Log.w(TAG, "capture failed: ${failure.reason}")
                    if (!failure.wasImageCaptured()) { jpegShots.remove(shot); rawShots.remove(shot) }
                    inFlight = max(0, inFlight - 1)
                    burst = false
                    fail(Str.ERROR_CAPTURE())
                    sendBuffer()
                    afterCapture()
                }
            }, cam)
            jpegShots.addLast(shot)
            if (hasRaw) rawShots.addLast(shot)
            inFlight++
            lastShotAt = SystemClock.elapsedRealtime()
            sendBuffer()
        } catch (e: Exception) {
            Log.e(TAG, "captureStill", e)
            fail(Str.ERROR_CAPTURE())
            burst = false
            afterCapture()
        }
    }

    private fun afterCapture() {
        // Two shots ahead are enough to keep the pace. When the buffer is full, save() resumes the burst.
        while (burst && inFlight < 2 && freeBuffer() > 0) captureStill()
        if (inFlight == 0 && releaseWhenDone) unlockFocus()
        val idle = inFlight == 0 && !burst
        main.post { listener.onCaptureDone(idle) }
    }

    private fun freeBuffer(): Int {
        val limit = if (rawReader != null) 2 else BUFFER
        return limit - pendingSaves - jpegShots.size
    }

    private fun sendBuffer() { val f = max(0, freeBuffer()); main.post { listener.onBuffer(f) } }

    // ------------------------------------------------------------------ incoming images

    private fun onJpeg(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (e: IllegalStateException) { null } ?: return
        val shot = jpegShots.removeFirstOrNull()
        val bytes = image.use { i -> i.planes[0].buffer.let { b -> ByteArray(b.remaining()).also(b::get) } }
        if (shot == null) return
        save(shot.number) { PhotoStore.saveJpeg(ctx, bytes, shot.number) }
    }

    private fun onRaw(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (e: IllegalStateException) { null } ?: return
        rawImages[image.timestamp] = image
        matchRaw()
    }

    /** A DNG needs both the image AND its metadata, which arrive in any order. */
    private fun matchRaw() {
        val chars = caps?.chars ?: return
        for (ts in rawImages.keys.sorted()) {
            val result = rawResults.remove(ts) ?: continue
            val image = rawImages.remove(ts) ?: continue
            val shot = rawShots.removeFirstOrNull()
            if (shot == null) { image.close(); continue }
            save(shot.number) {
                image.use { img ->
                    DngCreator(chars, result).use { dng ->
                        dng.setOrientation(exifOrientation(shot.orientation))
                        PhotoStore.saveDng(ctx, shot.number) { out -> dng.writeImage(out, img) }
                    }
                }
                null
            }
        }
    }

    private fun save(number: Int, block: () -> SavedPhoto?) {
        pendingSaves++
        io.execute {
            val photo = try { block() } catch (e: Exception) {
                Log.e(TAG, "saving $number", e)
                fail(Str.ERROR_SAVE())
                null
            }
            if (photo != null) main.post { listener.onSaved(photo) }
            cam.post {
                pendingSaves--
                sendBuffer()
                if (burst && inFlight == 0 && session != null) afterCapture()
            }
        }
    }

    private fun exifOrientation(degrees: Int) = when (degrees) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }

    // ------------------------------------------------------------------ requests

    private fun refresh() {
        try {
            build(false)?.let { session?.setRepeatingRequest(it.build(), previewCallback, cam) }
        } catch (e: Exception) { Log.w(TAG, "refresh", e) }
    }

    private fun build(still: Boolean): CaptureRequest.Builder? {
        val d = device ?: return null
        val c = caps ?: return null
        val p = params
        val b = d.createCaptureRequest(if (still) CameraDevice.TEMPLATE_STILL_CAPTURE else CameraDevice.TEMPLATE_PREVIEW)
        if (still) { jpegReader?.let { b.addTarget(it.surface) }; rawReader?.let { b.addTarget(it.surface) } }
        else previewSurface?.let { b.addTarget(it) }
        b.setTag(afTag)
        b.set(CaptureRequest.CONTROL_MODE, CM.CONTROL_MODE_AUTO)

        val crop = cropRegion(c, if (still || !p.loupe) p.zoom else p.zoom * LOUPE)
        b.set(CaptureRequest.SCALER_CROP_REGION, crop)

        // Exposure
        if (p.autoExposure || !c.manualSensor) {
            val wanted = when (if (c.flash) p.flash else Flash.OFF) {
                Flash.OFF -> CM.CONTROL_AE_MODE_ON
                Flash.AUTO -> CM.CONTROL_AE_MODE_ON_AUTO_FLASH
                Flash.ON -> CM.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            }
            b.set(CaptureRequest.CONTROL_AE_MODE, if (wanted in c.aeModes) wanted else CM.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, Expo.evToSteps(p.ev, c.evStep, c.evRange))
            if (c.aeLock) b.set(CaptureRequest.CONTROL_AE_LOCK, p.aeLock)
            if (c.aeRegions) {
                val r = when (p.metering) {
                    Metering.EVALUATIVE -> null
                    Metering.SPOT -> region(c, crop, p.afU ?: 0.5f, p.afV, 0.08f)
                    Metering.CENTER -> region(c, crop, 0.5f, 0.5f, 0.5f)
                }
                if (r != null) b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(r))
            }
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CM.CONTROL_AE_MODE_OFF)
            val ns = if (still) p.ns else p.previewNs
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, ns)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, if (still) p.iso else p.previewIso)
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, max(ns, 33_333_333L))
            if (still && c.flash && p.flash == Flash.ON) b.set(CaptureRequest.FLASH_MODE, CM.FLASH_MODE_SINGLE)
        }

        // White balance
        val gains = if (p.wb == Wb.KELVIN && c.supports(Wb.KELVIN)) c.wbGains(p.kelvin) else null
        val transform = lastTransform
        if (gains != null && transform != null) {
            b.set(CaptureRequest.CONTROL_AWB_MODE, CM.CONTROL_AWB_MODE_OFF)
            b.set(CaptureRequest.COLOR_CORRECTION_MODE, CM.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, transform)
            b.set(CaptureRequest.COLOR_CORRECTION_GAINS,
                RggbChannelVector(gains[0].toFloat(), gains[1].toFloat(), gains[1].toFloat(), gains[2].toFloat()))
        } else {
            b.set(CaptureRequest.CONTROL_AWB_MODE, Camera2Caps.awbMode(if (c.supports(p.wb)) p.wb else Wb.AUTO))
        }

        // Picture style
        if (p.style == Style.MONO && c.supports(Style.MONO)) b.set(CaptureRequest.CONTROL_EFFECT_MODE, CM.CONTROL_EFFECT_MODE_MONO)
        else if (c.tonePoints >= 16 && (p.style == Style.LANDSCAPE || p.style == Style.NEUTRAL)) {
            val curve = ColorMath.toneCurve(if (p.style == Style.LANDSCAPE) 0.6 else -0.35, c.tonePoints)
            b.set(CaptureRequest.TONEMAP_MODE, CM.TONEMAP_MODE_CONTRAST_CURVE)
            b.set(CaptureRequest.TONEMAP_CURVE, TonemapCurve(curve, curve, curve))
        }

        // Focus
        when {
            p.afOp == AfOp.MF && c.manualFocus -> {
                b.set(CaptureRequest.CONTROL_AF_MODE, CM.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, c.diopters(p.focus))
            }
            c.hasAf && (afActive || !c.hasContinuousAf) -> b.set(CaptureRequest.CONTROL_AF_MODE, CM.CONTROL_AF_MODE_AUTO)
            c.hasContinuousAf -> b.set(CaptureRequest.CONTROL_AF_MODE, CM.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        }
        val afU = p.afU
        if (c.afRegions && afU != null && p.afOp != AfOp.MF) {
            b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region(c, crop, afU, p.afV, 0.12f)))
        }
        if (p.faces && c.faces) b.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, c.faceMode)
        return b
    }

    private fun cropRegion(c: Camera2Caps, zoom: Float): Rect {
        val z = zoom.coerceIn(1f, max(1f, c.maxZoom))
        val w = (c.active.width() / z).toInt()
        val h = (c.active.height() / z).toInt()
        val x = (c.active.width() - w) / 2
        val y = (c.active.height() - h) / 2
        return Rect(x, y, x + w, y + h)
    }

    /** Part of the sensor visible in the preview, once the stream aspect ratio is applied. */
    private fun visible(crop: Rect): Rect {
        val r = Geometry.centerCrop(crop.width(), crop.height(), streamRatio)
        return Rect(crop.left + r[0], crop.top + r[1], crop.left + r[2], crop.top + r[3])
    }

    private fun region(c: Camera2Caps, crop: Rect, u: Float, v: Float, size: Float): MeteringRectangle {
        val rot = Geometry.sensorToDisplay(c.sensorOrientation, displayDegrees, c.front)
        val p = Geometry.displayToSensor(u, v, rot, c.front)
        val vis = visible(crop)
        val half = (vis.height() * size / 2).toInt()
        val cx = (vis.left + p.x * vis.width()).toInt()
        val cy = (vis.top + p.y * vis.height()).toInt()
        val r = Rect(cx - half, cy - half, cx + half, cy + half)
        if (!r.intersect(vis)) r.set(vis)
        return MeteringRectangle(r, MeteringRectangle.METERING_WEIGHT_MAX)
    }

    // ------------------------------------------------------------------ preview results

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (s !== session) return
            val now = SystemClock.elapsedRealtime()
            lastPreviewAt = now
            watchFocus(request, result, now)
            watchPrecapture(result, now)
            if (request[CaptureRequest.CONTROL_AWB_MODE] != CM.CONTROL_AWB_MODE_OFF) {
                val first = lastTransform == null
                lastTransform = result[CaptureResult.COLOR_CORRECTION_TRANSFORM] ?: lastTransform
                // Kelvin white balance was waiting for this color matrix to be applied.
                if (first && lastTransform != null && params.wb == Wb.KELVIN) refresh()
            }
            if (now - lastFrameSent < 90) return
            lastFrameSent = now
            faceRects = if (params.faces) faces(result) else emptyList()
            val boost = (result[CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST] ?: 100) / 100.0
            val info = FrameInfo(
                result[CaptureResult.SENSOR_EXPOSURE_TIME],
                result[CaptureResult.SENSOR_SENSITIVITY]?.let { (it * boost).toInt() },
                result[CaptureResult.LENS_APERTURE], faceRects,
            )
            main.post { listener.onFrame(info) }
        }
    }

    private fun watchFocus(request: CaptureRequest, result: TotalCaptureResult, now: Long) {
        if (!afWaiting || request.tag != afTag) return
        val done = when (result[CaptureResult.CONTROL_AF_STATE]) {
            CM.CONTROL_AF_STATE_FOCUSED_LOCKED -> AfUi.OK
            CM.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED -> AfUi.FAIL
            else -> if (now > afDeadline) AfUi.FAIL else return
        }
        afWaiting = false
        sendAf(done)
        if (shootWhenFocused) { shootWhenFocused = false; shoot() }
    }

    private fun watchPrecapture(result: TotalCaptureResult, now: Long) {
        if (precapture == 0) return
        val state = result[CaptureResult.CONTROL_AE_STATE]
        if (precapture == 1 && (state == CM.CONTROL_AE_STATE_PRECAPTURE || state == null)) precapture = 2
        val settled = precapture == 2 && state != CM.CONTROL_AE_STATE_PRECAPTURE
        if (settled || now > precaptureDeadline) captureStill()
    }

    private fun faces(result: TotalCaptureResult): List<RectF> {
        val c = caps ?: return emptyList()
        val crop = result[CaptureResult.SCALER_CROP_REGION] ?: return emptyList()
        val vis = visible(crop)
        val rot = Geometry.sensorToDisplay(c.sensorOrientation, displayDegrees, c.front)
        return result[CaptureResult.STATISTICS_FACES].orEmpty().filter { it.score >= 30 }.map { f ->
            val b = f.bounds
            val p1 = Geometry.sensorToDisplay((b.left - vis.left) / vis.width().toFloat(), (b.top - vis.top) / vis.height().toFloat(), rot, c.front)
            val p2 = Geometry.sensorToDisplay((b.right - vis.left) / vis.width().toFloat(), (b.bottom - vis.top) / vis.height().toFloat(), rot, c.front)
            RectF(minOf(p1.x, p2.x), minOf(p1.y, p2.y), maxOf(p1.x, p2.x), maxOf(p1.y, p2.y))
        }
    }

    companion object {
        private const val TAG = "Aube"
        const val BUFFER = 10
        const val LOUPE = 5f
    }
}
