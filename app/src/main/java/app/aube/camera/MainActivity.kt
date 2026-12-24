package app.aube.camera

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.MediaActionSound
import android.media.ToneGenerator
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import app.aube.camera.ui.BodyLayout
import app.aube.camera.ui.Btn
import app.aube.camera.ui.GripView
import app.aube.camera.ui.HudState
import app.aube.camera.ui.HudView
import app.aube.camera.ui.MenuView
import app.aube.camera.ui.ModeView
import app.aube.camera.ui.PlaybackView
import java.util.Objects
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** Conductor: ties the camera, the settings and the screens together, like a camera's firmware. */
class MainActivity : Activity(), CameraController.Listener, GripView.Listener, HudView.Listener,
    PlaybackView.Listener, SensorEventListener, TextureView.SurfaceTextureListener {

    private enum class Screen { SHOOT, MODE, MENU, PLAY }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val analyzer = Analyzer()

    private lateinit var s: Settings
    private lateinit var catalog: Catalog
    private lateinit var controller: CameraController
    private lateinit var texture: TextureView
    private lateinit var hud: HudView
    private lateinit var grip: GripView
    private lateinit var modeView: ModeView
    private lateinit var menuView: MenuView
    private lateinit var playback: PlaybackView
    private lateinit var body: BodyLayout
    private lateinit var orientation: OrientationEventListener
    private lateinit var sensors: SensorManager
    private lateinit var sound: MediaActionSound
    private var tone: ToneGenerator? = null

    private val st = HudState()
    private var screen = Screen.SHOOT
    private var cameras: List<CameraCaps> = emptyList()
    private var caps: CameraCaps? = null
    private var preview: Size? = null
    private var resumed = false
    private var ready = false
    /** Reopen attempts since the camera last ran properly. */
    private var retries = 0
    private var lastQuick = 0

    // Exposure
    private var product = 10_000_000.0 * 100
    private var lastInfo: FrameInfo? = null
    private var meter = 0.0
    private var aeLock = false
    private var analysing = false
    private var small: Bitmap? = null
    private var peakingBitmap: Bitmap? = null

    // Focus
    private var afU = 0.5f
    private var afV = 0.5f
    /** In face AF, the point is only imposed after a tap or once a face is detected. */
    private var afTouched = false
    private var facePoint: Pair<Float, Float>? = null
    private var focusPos = 0
    private var zoom = 1f
    private var loupe = false

    private var ignoreRelease = false
    private var countdownStep: Runnable? = null
    private var permissionAsked = false

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        }
        s = Settings(getSharedPreferences("aube", MODE_PRIVATE))
        controller = CameraController(applicationContext, this)
        controller.nextNumber = { PhotoStore.nextFree(s.fileNo).also { s.fileNo = it } }
        catalog = Catalog(resources, s, { caps }, { cameras }, ::settingsChanged, { show(Screen.PLAY) }, ::chooseMode)
        st.left = catalog.left; st.right = catalog.right; st.touchShutter = catalog.touchShutter

        texture = TextureView(this).also { it.surfaceTextureListener = this }
        hud = HudView(this, st, this)
        grip = GripView(this, this)
        modeView = ModeView(this, { !it.needsManual || caps?.manualSensor != false }, ::chooseMode)
        menuView = MenuView(this, catalog.tabs()) { show(Screen.SHOOT) }
        playback = PlaybackView(this, this)
        body = BodyLayout(this, texture, hud, grip, listOf(modeView, menuView, playback))
        if (Build.VERSION.SDK_INT >= 28) body.setOnApplyWindowInsetsListener { _, i ->
            body.setCutout(i.displayCutout?.safeInsetLeft ?: 0, i.displayCutout?.safeInsetRight ?: 0); i
        }
        setContentView(body)
        show(Screen.SHOOT)

        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK); load(MediaActionSound.FOCUS_COMPLETE) }
        tone = try { ToneGenerator(AudioManager.STREAM_SYSTEM, 60) } catch (e: RuntimeException) { null }
        orientation = object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return // phone lying flat: keep the last orientation
                val near = (o + 45) / 90 * 90 % 360
                val gap = Math.abs((o - near + 540) % 360 - 180)
                if (gap < 35) controller.deviceDegrees = near
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        immersive()
        orientation.enable()
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displayListener, main)
        registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        updateLevelSensor()
        if (granted()) openCamera() else if (!permissionAsked) askPermission()
        main.post(tick)
        refresh()
    }

    override fun onPause() {
        resumed = false
        ready = false
        cancelCountdown()
        main.removeCallbacks(tick)
        main.removeCallbacks(reopen)
        main.removeCallbacks(stable)
        controller.close()
        orientation.disable()
        sensors.unregisterListener(this)
        unregisterReceiver(battery)
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener)
        super.onPause()
    }

    override fun onDestroy() {
        controller.shutdown()
        playback.shutdown()
        worker.shutdown()
        sound.release()
        tone?.release()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        if (focus) immersive()
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) {
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            st.battery = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / scale
            st.charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            hud.invalidate()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) = followRotation()
    }

    private var appliedDegrees = -1

    /**
     * From one landscape to the other, Android does not notify the activity, and the display it knows may
     * still report the old rotation: read the real display, and let the refresh loop check again.
     */
    private fun followRotation() {
        val d = displayDegrees()
        if (!ready || d == appliedDegrees) return
        controller.setDisplay(d)
        applyTransform()
        st.peaking = null
    }

    private val realDisplay by lazy { (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY) }
    private fun displayDegrees() = realDisplay.rotation * 90

    // ------------------------------------------------------------------ permissions

    private fun needed(): List<String> = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT < 29) { add(Manifest.permission.WRITE_EXTERNAL_STORAGE); add(Manifest.permission.READ_EXTERNAL_STORAGE) }
    }

    private fun granted() = needed().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun askPermission() {
        val denied = needed().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (permissionAsked && denied.none { shouldShowRequestPermissionRationale(it) }) {
            // Permanently denied: only the settings screen can undo it.
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            return
        }
        permissionAsked = true
        requestPermissions(denied.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        if (granted()) { if (resumed) openCamera() } else message(getString(R.string.ask_permission), 0)
    }

    // ------------------------------------------------------------------ camera

    private fun openCamera() {
        val surface = texture.surfaceTexture
        if (!resumed || !granted() || surface == null) return
        if (cameras.isEmpty()) {
            cameras = try { CameraCaps.all(this) } catch (e: Exception) { emptyList() }
        }
        val c = cameras.firstOrNull { it.id == s.cameraId } ?: cameras.firstOrNull()
        if (c == null) { message(getString(R.string.no_camera), 0); return }
        if (c.id != caps?.id) { zoom = 1f; focusPos = 0; aeLock = false; adapt(c) }
        caps = c
        val photo = c.photoSize(s.quality, s.aspect) ?: c.photoSize(Quality.L, s.aspect)!!.also { s.quality = Quality.L }
        ready = false
        preview = null
        lastInfo = null
        loupe = false
        body.setRatio(photo.width.toFloat() / photo.height)
        st.remaining = PhotoStore.remaining(photo.width, photo.height, s.quality == Quality.RAW_L)
        st.buffer = if (s.quality == Quality.RAW_L) 2 else CameraController.BUFFER
        st.message = null
        // Initial value only: from then on, the orientation sensor is the reference.
        if (controller.deviceDegrees < 0) controller.deviceDegrees = (360 - displayDegrees()) % 360
        controller.open(c, surface, photo, s.quality == Quality.RAW_L, displayDegrees(), params())
        refresh()
    }

    /** Falls back to supported values for settings this module does not know. */
    private fun adapt(c: CameraCaps) {
        if (!c.manualSensor && s.mode.needsManual) s.mode = ShootMode.P
        if (s.afOp == AfOp.MF && !c.manualFocus) s.afOp = AfOp.ONE_SHOT
        if (s.afOp == AfOp.SERVO && !c.hasContinuousAf) s.afOp = AfOp.ONE_SHOT
        if (s.afArea == AfArea.FACE && c.faces == 0) s.afArea = AfArea.POINT
        if (s.wb == Wb.KELVIN && !c.kelvin) s.wb = Wb.AUTO
        if (s.style == Style.MONO && !c.mono || s.style in listOf(Style.LANDSCAPE, Style.NEUTRAL) && c.tonePoints < 16) s.style = Style.STANDARD
        if (!c.flash) s.flash = Flash.OFF
    }

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) = openCamera()
    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {
        // TextureView has just forced the view size on the frames: restore the preview size.
        preview?.let { t.setDefaultBufferSize(it.width, it.height) }
        applyTransform()
    }
    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { controller.close(); return true }
    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}

    override fun onSessionReady(caps: CameraCaps, preview: Size) {
        this.preview = preview
        ready = true
        controller.setDisplay(displayDegrees()) // may have changed while opening
        main.removeCallbacks(stable)
        main.postDelayed(stable, 8000)
        applyTransform()
        pushParams()
        refresh()
    }

    /** Straightens the preview: TextureView delivers it in the phone's natural orientation, stretched to the view. */
    private fun applyTransform() {
        val c = caps ?: return
        val p = preview ?: return
        val vw = texture.width.toFloat(); val vh = texture.height.toFloat()
        if (vw == 0f || vh == 0f) return
        val deg = displayDegrees()
        val turned = c.sensorOrientation % 180 != 0
        val a = (if (turned) p.height else p.width).toFloat()
        val b = (if (turned) p.width else p.height).toFloat()
        val cx = vw / 2; val cy = vh / 2
        val m = Matrix()
        m.setRectToRect(RectF(0f, 0f, vw, vh), RectF(cx - a / 2, cy - b / 2, cx + a / 2, cy + b / 2), Matrix.ScaleToFit.FILL)
        m.postRotate(-deg.toFloat(), cx, cy)
        val k = if (deg % 180 != 0) max(vw / b, vh / a) else max(vw / a, vh / b)
        m.postScale(k, k, cx, cy)
        texture.setTransform(m)
        appliedDegrees = deg
    }

    /** The phone's AE, or exposure driven by the app (see Expo). */
    private fun hardwareAe() = caps?.manualSensor != true || (s.fixedNs() == null && s.fixedIso() == null)

    private fun solve(c: CameraCaps) = Expo.solve(product, s.fixedNs(), s.fixedIso(), c.nsRange, c.isoRange)

    private fun area() = if (!s.auto) s.afArea else if ((caps?.faces ?: 0) != 0) AfArea.FACE else AfArea.WHOLE

    private fun afPoint(): Pair<Float, Float>? = when (area()) {
        AfArea.POINT -> afU to afV
        AfArea.FACE -> facePoint ?: if (afTouched) afU to afV else null
        AfArea.WHOLE -> null
    }

    private fun params(): CamParams {
        val c = caps ?: return CamParams()
        val hw = hardwareAe()
        val point = afPoint()
        var p = CamParams(
            autoExposure = hw, aeLock = aeLock,
            evSteps = if (s.auto) 0 else Expo.evToSteps(s.ev, c.evStep, c.evRange),
            wb = if (s.auto) Wb.AUTO else s.wb, kelvin = s.kelvin, style = if (s.auto) Style.STANDARD else s.style,
            afOp = if (s.auto) AfOp.ONE_SHOT else s.afOp, focusDiopters = diopters(),
            afU = point?.first, afV = point?.second ?: 0.5f,
            metering = if (s.auto) Metering.EVALUATIVE else s.metering,
            flash = s.flash, zoom = zoom, loupe = loupe, faces = area() == AfArea.FACE,
        )
        if (!hw) {
            val e = solve(c)
            val (pns, piso) = Expo.forPreview(e.ns, e.iso, c.isoRange)
            p = p.copy(ns = e.ns, iso = e.iso, previewNs = pns, previewIso = piso)
        }
        return p
    }

    private fun pushParams() { if (ready) controller.update(params()) }

    private fun settingsChanged(reopen: Boolean) {
        if (s.flash == Flash.AUTO && !hardwareAe()) s.flash = Flash.OFF
        if (reopen) openCamera() else pushParams()
        updateLevelSensor()
        refresh()
        menuView.invalidate()
    }

    override fun onFrame(info: FrameInfo) {
        lastInfo = info
        if (hardwareAe() && info.ns != null && info.iso != null) product = Expo.product(info.ns, info.iso)
        refresh(force = false)
    }

    // ------------------------------------------------------------------ preview metering

    private val tick = object : Runnable {
        override fun run() {
            if (!resumed) return
            followRotation()
            if (ready && screen == Screen.SHOOT && !analysing && st.review == null) analyse()
            main.postDelayed(this, 130)
        }
    }

    private fun analyse() {
        val c = caps ?: return
        val p = preview ?: return
        val mf = s.afOp == AfOp.MF && s.peaking && c.manualFocus && !s.auto
        val soft = !hardwareAe()
        if (!soft && !mf && s.info != 1) return // nothing to measure: save battery
        val long = if (mf) 320 else 128
        val short = (long.toLong() * p.height / p.width).toInt().coerceAtLeast(16)
        val turned = c.sensorOrientation % 180 != 0
        val nw = if (turned) short else long
        val nh = if (turned) long else short
        val bmp = small?.takeIf { it.width == nw && it.height == nh } ?: Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888).also { small = it }
        texture.getBitmap(bmp)
        val measured = lastInfo?.let { i -> if (i.ns != null && i.iso != null) Expo.product(i.ns, i.iso) else null }
        val deg = displayDegrees()
        val point = afPoint()
        analysing = true
        worker.execute {
            val px = IntArray(nw * nh)
            bmp.getPixels(px, 0, nw, 0, 0, nw, nh)
            val r = analyzer.run(px, nw, nh, deg, s.metering, point?.first ?: 0.5f, point?.second ?: 0.5f, mf)
            main.post {
                analysing = false
                // A frame measured before the screen turned would be drawn, and metered, sideways.
                if (resumed && deg == displayDegrees()) measured(r, measured)
            }
        }
    }

    private fun measured(r: Analyzer.Result, measured: Double?) {
        st.histogram = r.hist
        st.peaking = r.peaking?.let { px ->
            val b = peakingBitmap?.takeIf { it.width == r.width && it.height == r.height }
                ?: Bitmap.createBitmap(r.width, r.height, Bitmap.Config.ARGB_8888).also { peakingBitmap = it }
            b.setPixels(px, 0, r.width, 0, 0, r.width, r.height)
            b
        }
        if (!hardwareAe() && measured != null && measured > 0) {
            val ev = Expo.meterEv(r.linear)
            if (s.fixedNs() != null && s.fixedIso() != null) {
                // Fully manual: offset between the requested exposure and the one the camera would have picked.
                val c = caps ?: return
                val asked = solve(c)
                val now = ev + log2(Expo.product(asked.ns, asked.iso) / measured)
                meter += (now - meter) * 0.5
            } else if (!aeLock) {
                product = Expo.step(measured, ev, s.ev / 3.0)
                pushParams()
            }
        }
        refresh(force = false)
    }

    // ------------------------------------------------------------------ display

    private var shown = 0

    /** Recomputes the display. Without [force], only redraws if a visible value changed (battery). */
    private fun refresh(force: Boolean = true) {
        val c = caps
        st.mode = s.mode
        st.info = s.info
        st.zoom = zoom
        st.loupe = loupe
        st.rgb = s.rgbHistogram
        st.level = s.level
        st.grid = s.grid
        st.aeLock = aeLock
        st.wb = s.wb
        st.kelvin = s.kelvin
        st.kelvinActive = st.quick >= 0 && st.items.getOrNull(st.quick) === catalog.wb && s.wb == Wb.KELVIN && c?.kelvin == true
        // A setting kept from another lens does not count if this one cannot apply it.
        st.speedAuto = hardwareAe() || s.fixedNs() == null
        st.isoAuto = hardwareAe() || s.fixedIso() == null
        st.aperture = PhotoStore.apertureLabel(lastInfo?.aperture?.takeIf { it > 0 } ?: c?.aperture ?: 0f)
        st.outOfRange = false
        if (c != null && !hardwareAe()) {
            val e = solve(c)
            st.speed = Stops.nearestSpeed(e.ns).label
            st.iso = "${Stops.nearestIso(e.iso)}"
            st.outOfRange = e.outOfRange
        } else {
            val i = lastInfo
            st.speed = i?.ns?.let { Stops.nearestSpeed(it).label } ?: "AUTO"
            st.iso = i?.iso?.let { "${Stops.nearestIso(it)}" } ?: "AUTO"
        }
        val full = !st.speedAuto && !st.isoAuto
        st.ev = if (s.auto) 0f else if (full && c?.manualSensor == true) meter.toFloat() else s.ev / 3f

        st.mainDial = dialParam(true)
        st.rearDial = dialParam(false)

        st.manualFocus = !s.auto && s.afOp == AfOp.MF && c?.manualFocus == true
        if (!st.manualFocus) st.peaking = null
        st.focusLabel = distanceLabel(diopters())
        refreshFrames(c)
        refreshRuler(c)
        grip.mode = s.mode.label
        grip.aeLocked = aeLock
        val now = Objects.hash(st.speed, st.iso, st.aperture, (st.ev * 12).roundToInt(), st.frames, st.wholeFrame,
            st.focusLabel, if (st.info == 1) System.identityHashCode(st.histogram) else 0,
            if (st.outOfRange) System.currentTimeMillis() / 400 else 0L)
        if (screen == Screen.SHOOT && (force || now != shown || st.peaking != null)) hud.invalidate()
        shown = now
    }

    private fun refreshFrames(c: CameraCaps?) {
        val hx = 0.055f
        val hy = hx * (hud.image.width() / max(1f, hud.image.height()))
        fun box(u: Float, v: Float) = RectF(u - hx, v - hy, u + hx, v + hy)
        val faces = lastInfo?.faces.orEmpty()
        st.wholeFrame = false
        st.frames = when {
            c == null || !ready || st.manualFocus -> emptyList()
            !c.hasAf || !c.afRegions -> { st.wholeFrame = true; emptyList() }
            area() == AfArea.POINT -> listOf(box(afU, afV))
            area() == AfArea.FACE && faces.isNotEmpty() -> faces
            area() == AfArea.FACE && afTouched -> listOf(box(afU, afV))
            else -> { st.wholeFrame = true; emptyList() }
        }
    }

    private fun refreshRuler(c: CameraCaps?) {
        st.rulerTight = st.selected == Param.FOCUS
        when (st.selected) {
            null -> {}
            Param.SPEED -> {
                val l = c?.speeds.orEmpty()
                val fv = s.mode == ShootMode.FV
                st.ruler = (if (fv) listOf("AUTO") else emptyList()) + l.map { it.label }
                val cur = s.fixedNs()?.let { l.indexOf(Stops.nearestSpeed(it, l)) } ?: -1
                st.rulerIndex = if (fv) cur + 1 else cur.coerceAtLeast(0)
            }
            Param.ISO -> {
                val l = c?.isos.orEmpty()
                st.ruler = listOf("AUTO") + l.map { "$it" }
                st.rulerIndex = s.fixedIso()?.let { l.indexOf(Stops.nearestIso(it, l)) + 1 } ?: 0
            }
            Param.EV -> { st.ruler = (-9..9).map { Stops.evLabel(it) }; st.rulerIndex = s.ev + 9 }
            Param.FOCUS -> {
                st.ruler = (0..FOCUS_STEPS).map { if (it % 6 == 0) distanceLabel(dioptersAt(it)) else "" }
                st.rulerIndex = focusPos
            }
        }
    }

    private fun dioptersAt(pos: Int): Float = (caps?.minFocus ?: 0f) * (pos / FOCUS_STEPS.toFloat()).pow(1.8f)
    private fun diopters() = dioptersAt(focusPos)

    private fun distanceLabel(d: Float): String {
        if (d < 0.05f) return "∞"
        val m = 1 / d
        return if (m >= 3) "%.0f m".format(m) else if (m >= 1) "%.1f m".format(m) else "%.0f cm".format(m * 100)
    }

    /** Short overlay message; [ms] = 0 keeps it on screen. */
    private fun message(text: String, ms: Long = 2200) {
        st.message = text
        main.removeCallbacks(clearMessage)
        if (ms > 0) main.postDelayed(clearMessage, ms)
        hud.invalidate()
    }

    private val clearMessage = Runnable { st.message = null; hud.invalidate() }

    private fun show(target: Screen) {
        val was = screen
        screen = target
        modeView.visibility = if (target == Screen.MODE) View.VISIBLE else View.GONE
        menuView.visibility = if (target == Screen.MENU) View.VISIBLE else View.GONE
        playback.visibility = if (target == Screen.PLAY) View.VISIBLE else View.GONE
        if (target != Screen.SHOOT) {
            cancelCountdown()
            st.quick = -1
            st.selected = null
            dismissReview()
        }
        when (target) {
            Screen.MODE -> modeView.selected = s.mode
            Screen.PLAY -> if (was != Screen.PLAY) playback.open()
            Screen.SHOOT -> refresh()
            Screen.MENU -> {}
        }
    }

    private fun chooseMode(m: ShootMode) {
        val c = caps
        if (m.needsManual && c != null && !c.manualSensor) {
            show(Screen.SHOOT)
            message(getString(R.string.refuse_mode, m.label))
            return
        }
        s.mode = m
        // First use: start from the metered exposure rather than an arbitrary value.
        val ns = lastInfo?.ns
        val iso = lastInfo?.iso
        if (c != null && (m == ShootMode.TV || m == ShootMode.M) && s.speedNs == 0L) {
            s.speedNs = Stops.nearestSpeed(ns ?: 8_000_000L, c.speeds.ifEmpty { Stops.speeds }).ns
        }
        if (c != null && m == ShootMode.M && s.mIso < 0) s.mIso = Stops.nearestIso(iso ?: 200, c.isos.ifEmpty { Stops.isos })
        meter = 0.0
        aeLock = false
        st.selected = null
        settingsChanged(false)
        if (screen == Screen.MODE) show(Screen.SHOOT)
    }

    // ------------------------------------------------------------------ direct settings

    private fun tickHaptic() {
        if (s.haptic) grip.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** Why [p] cannot be adjusted right now, or null. */
    private fun refusal(p: Param): String? {
        val manual = caps?.manualSensor == true
        return when {
            s.auto -> getString(R.string.refuse_auto)
            p == Param.SPEED && !manual -> getString(R.string.refuse_speed)
            p == Param.SPEED && s.mode == ShootMode.P -> getString(R.string.refuse_speed_mode)
            p == Param.ISO && !manual -> getString(R.string.refuse_iso)
            p == Param.EV && s.fixedNs() != null && s.fixedIso() != null -> getString(R.string.refuse_ev)
            else -> null
        }
    }

    private fun adjust(p: Param, d: Int) {
        refusal(p)?.let { message(it); return }
        val c = caps ?: return
        when (p) {
            Param.SPEED -> {
                val l = c.speeds
                if (l.isEmpty()) return
                val cur = s.fixedNs()?.let { l.indexOf(Stops.nearestSpeed(it, l)) } ?: -1
                if (s.mode == ShootMode.FV) {
                    // From AUTO, the first click starts at the metered shutter speed.
                    val from = if (cur < 0 && d > 0) l.indexOf(Stops.nearestSpeed(lastInfo?.ns ?: 8_000_000L, l)) - 1 else cur
                    val i = (from + d).coerceIn(-1, l.lastIndex)
                    s.fvSpeedNs = if (i < 0) 0 else l[i].ns
                } else s.speedNs = l[(cur + d).coerceIn(l.indices)].ns
            }
            Param.ISO -> {
                val l = c.isos
                if (l.isEmpty()) return
                val cur = s.fixedIso()?.let { l.indexOf(Stops.nearestIso(it, l)) } ?: -1
                val i = (cur + d).coerceIn(-1, l.lastIndex)
                s.isoChoice = if (i < 0) 0 else l[i]
            }
            Param.EV -> s.ev = (s.ev + d).coerceIn(-9, 9)
            Param.FOCUS -> focusPos = (focusPos + d).coerceIn(0, FOCUS_STEPS)
        }
        tickHaptic()
        settingsChanged(false)
    }

    private fun moveQuick(d: Int) {
        val st0 = st.items.getOrNull(st.quick) ?: return
        st0.blocked()?.let { message(it); return }
        st0.step(d)
        tickHaptic()
        refresh()
    }

    override fun onSelectParam(p: Param) {
        refusal(p)?.let { message(it); return }
        st.selected = if (st.selected == p) null else p
        refresh()
    }

    override fun onRuler(steps: Int) { st.selected?.let { adjust(it, steps) } }

    override fun onQuickOpen(index: Int) {
        st.selected = null
        var i = if (index >= 0) index else lastQuick
        // In A+, select the first setting still available.
        if (st.items[i].blocked() != null) i = st.items.indexOfFirst { it.blocked() == null }.coerceAtLeast(0)
        st.quick = i
        lastQuick = i
        refresh()
    }

    override fun onQuickOption(option: Int) {
        val item = st.items.getOrNull(st.quick) ?: return
        if (option == item.get() && item !== catalog.wb) onQuickClose() else item.set(option)
        tickHaptic()
        refresh()
    }

    override fun onQuickClose() { st.quick = -1; refresh() }
    override fun onKelvin(kelvin: Int) { if (kelvin != s.kelvin) { s.kelvin = kelvin; tickHaptic(); settingsChanged(false) } }
    override fun onTouchShutterToggle() {
        s.touchShutter = !s.touchShutter
        message(getString(if (s.touchShutter) R.string.touch_shutter_on else R.string.touch_shutter_off), 1400)
        refresh()
    }

    override fun onLoupe() { loupe = !loupe; pushParams(); refresh() }
    override fun onUnavailable(reason: String) = message(reason)
    override fun onReviewDismiss() = dismissReview()

    override fun onZoom(factor: Float) {
        val m = caps?.maxZoom ?: 1f
        zoom = (zoom * factor).coerceIn(1f, m)
        pushParams(); refresh()
    }

    // ------------------------------------------------------------------ grip

    override fun onMainDial(steps: Int) = turn(steps, true)
    override fun onQuickDial(steps: Int) = turn(steps, false)

    /** Value driven by a dial in live view: the selected one, or the usual one for the shooting mode. */
    private fun dialParam(mainDial: Boolean): Param? = when {
        s.auto -> null
        st.selected != null -> st.selected
        s.mode == ShootMode.M -> if (mainDial) Param.SPEED else Param.ISO
        s.mode == ShootMode.TV || s.mode == ShootMode.FV -> if (mainDial) Param.SPEED else Param.EV
        else -> Param.EV
    }

    private fun turn(d: Int, mainDial: Boolean) {
        when (screen) {
            Screen.MODE -> { modeView.move(d); tickHaptic() }
            Screen.MENU -> { if (mainDial) menuView.turnMain(d) else menuView.turnQuick(d); tickHaptic() }
            Screen.PLAY -> { playback.turn(d); tickHaptic() }
            Screen.SHOOT -> {
                dismissReview()
                if (st.quick >= 0) {
                    if (st.kelvinActive && !mainDial) onKelvin((s.kelvin + d * 100).coerceIn(2500, 10000)) else moveQuick(d)
                    return
                }
                adjust(dialParam(mainDial) ?: Param.EV, d) // in A+, adjust() explains why nothing moves
            }
        }
    }

    override fun onButton(b: Btn, down: Boolean) {
        if (b == Btn.AF_ON) {
            if (screen != Screen.SHOOT) { if (down) show(Screen.SHOOT); return }
            if (down) { dismissReview(); if (st.quick >= 0) onQuickClose(); focusNow() } else controller.release()
            return
        }
        if (!down) return
        if (s.haptic) grip.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (b == Btn.MODE) { show(if (screen == Screen.MODE) Screen.SHOOT else Screen.MODE); return }
        when (screen) {
            Screen.MODE -> when (b) {
                Btn.LEFT, Btn.UP -> modeView.move(-1)
                Btn.RIGHT, Btn.DOWN -> modeView.move(1)
                Btn.SET -> modeView.confirm()
                Btn.MENU -> show(Screen.MENU)
                Btn.PLAY -> show(Screen.PLAY)
                else -> {}
            }
            Screen.MENU -> if (b == Btn.PLAY) show(Screen.PLAY) else menuView.key(b)
            Screen.PLAY -> if (b == Btn.MENU) show(Screen.MENU) else playback.key(b)
            Screen.SHOOT -> shootButton(b)
        }
    }

    private fun shootButton(b: Btn) {
        if (st.review != null) dismissReview()
        when (b) {
            Btn.MENU -> show(Screen.MENU)
            Btn.PLAY -> show(Screen.PLAY)
            Btn.INFO -> { s.info = (s.info + 1) % 4; updateLevelSensor(); refresh() }
            Btn.SET -> when {
                st.quick >= 0 -> onQuickClose()
                st.selected != null -> { st.selected = null; refresh() }
                else -> onQuickOpen(-1)
            }
            Btn.AE_LOCK -> when {
                s.auto -> message(getString(R.string.refuse_ae_lock_auto))
                hardwareAe() && caps?.aeLock == false -> message(getString(R.string.refuse_ae_lock))
                else -> { aeLock = !aeLock; pushParams(); refresh() }
            }
            Btn.TRASH -> { afU = 0.5f; afV = 0.5f; afTouched = false; pushParams(); refresh() } // re-centers the AF point
            Btn.LEFT, Btn.RIGHT -> {
                val d = if (b == Btn.RIGHT) 1 else -1
                if (st.quick >= 0) moveQuick(d) else moveAf(d * 0.04f, 0f)
            }
            Btn.UP, Btn.DOWN -> {
                val d = if (b == Btn.DOWN) 1 else -1
                if (st.quick >= 0) {
                    var i = st.quick
                    do { i = (i + d).mod(st.items.size) } while (i != st.quick && st.items[i].blocked() != null)
                    st.quick = i; lastQuick = i; refresh()
                } else moveAf(0f, d * 0.05f)
            }
            else -> {}
        }
    }

    private fun moveAf(du: Float, dv: Float) {
        if (area() != AfArea.POINT) return
        afU = (afU + du).coerceIn(0.06f, 0.94f)
        afV = (afV + dv).coerceIn(0.08f, 0.92f)
        pushParams(); refresh()
    }

    // ------------------------------------------------------------------ shutter release

    /** Starts focusing on the main face, the AF point or the whole area. */
    private fun focusNow() {
        main.removeCallbacks(unlock)
        facePoint = if (area() == AfArea.FACE) lastInfo?.faces?.maxByOrNull { it.width() * it.height() }
            ?.let { it.centerX().coerceIn(0f, 1f) to it.centerY().coerceIn(0f, 1f) } else null
        if (loupe && s.afOp != AfOp.MF) loupe = false
        pushParams()
        controller.halfPress()
    }

    private val unlock = Runnable { controller.release() }

    override fun onShutterDown() {
        if (s.haptic) grip.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        // As on a real camera, a half-press always returns to shooting.
        if (screen != Screen.SHOOT) { ignoreRelease = true; show(Screen.SHOOT); return }
        if (countdownStep != null) { ignoreRelease = true; cancelCountdown(); return }
        if (!ready) { ignoreRelease = true; onImageTap(0.5f, 0.5f); return }
        dismissReview()
        if (st.quick >= 0) onQuickClose()
        if (st.selected != null && st.selected != Param.FOCUS) { st.selected = null; refresh() }
        focusNow()
        if (s.drive == Drive.BURST) controller.fullPress(true)
    }

    override fun onShutterUp(fire: Boolean) {
        if (ignoreRelease) { ignoreRelease = false; return }
        if (!fire || s.drive == Drive.BURST) { controller.release(); return }
        when (s.drive) {
            Drive.TIMER10 -> startCountdown(10)
            Drive.TIMER2 -> startCountdown(2)
            else -> fire()
        }
    }

    private fun fire() {
        controller.fullPress(false)
        controller.release()
    }

    override fun onImageTap(x: Float, y: Float) {
        if (!granted()) { askPermission(); return }
        if (!ready) { retries = 0; openCamera(); return }
        if (countdownStep != null) { cancelCountdown(); return }
        if (area() != AfArea.WHOLE) {
            afU = x.coerceIn(0.06f, 0.94f); afV = y.coerceIn(0.08f, 0.92f); afTouched = true
        }
        focusNow()
        // Tapping a point overrides the detected face.
        if (area() == AfArea.FACE) { facePoint = null; pushParams(); controller.halfPress() }
        refresh()
        if (s.touchShutter) when (s.drive) {
            Drive.TIMER10 -> startCountdown(10)
            Drive.TIMER2 -> startCountdown(2)
            else -> fire()
        } else main.postDelayed(unlock, 4000)
    }

    private fun startCountdown(seconds: Int) {
        st.countdown = seconds
        hud.invalidate()
        val step = object : Runnable {
            override fun run() {
                st.countdown--
                if (st.countdown <= 0) { countdownStep = null; hud.invalidate(); fire(); return }
                if (s.beep) tone?.startTone(ToneGenerator.TONE_PROP_BEEP, if (st.countdown <= 2) 120 else 50)
                hud.invalidate()
                main.postDelayed(this, 1000)
            }
        }
        countdownStep = step
        main.postDelayed(step, 1000)
    }

    private fun cancelCountdown() {
        val step = countdownStep ?: return
        main.removeCallbacks(step)
        countdownStep = null
        st.countdown = 0
        controller.release()
        hud.invalidate()
    }

    override fun onAf(state: AfUi) {
        if (state == AfUi.OK && st.af != AfUi.OK && s.beep && !st.manualFocus && caps?.hasAf == true) sound.play(MediaActionSound.FOCUS_COMPLETE)
        if (state == AfUi.IDLE) { facePoint = null; afTouched = afTouched && area() == AfArea.FACE }
        st.af = state
        hud.invalidate()
    }

    override fun onExposureStart() {
        if (s.beep) sound.play(MediaActionSound.SHUTTER_CLICK)
        if (screen != Screen.SHOOT) return
        st.shooting = true
        hud.invalidate()
        val ns = if (hardwareAe()) lastInfo?.ns ?: 0 else caps?.let { solve(it).ns } ?: 0
        // Brief blackout, like a shutter; for a long exposure it lasts as long as the exposure.
        main.postDelayed(endBlackout, (ns / 1_000_000).coerceIn(70, 32_000))
    }

    private val endBlackout = Runnable { st.shooting = false; hud.invalidate() }

    override fun onCaptureDone(idle: Boolean) {
        if (idle) { main.removeCallbacks(endBlackout); main.postDelayed(endBlackout, 60) }
    }

    override fun onBuffer(free: Int) { st.buffer = free; hud.invalidate() }

    override fun onSaved(photo: SavedPhoto) {
        st.remaining = (st.remaining - 1).coerceAtLeast(0)
        if (s.reviewSec == 0 || s.drive == Drive.BURST || screen != Screen.SHOOT || worker.isShutdown) return
        worker.execute {
            val b = try { PhotoStore.decode(photo.bytes, 1280) } catch (e: OutOfMemoryError) { null }
            main.post {
                if (b == null || screen != Screen.SHOOT || !resumed) return@post
                st.review = b
                st.reviewName = photo.name
                main.removeCallbacks(endReview)
                main.postDelayed(endReview, s.reviewSec * 1000L)
                hud.invalidate()
            }
        }
    }

    private val endReview = Runnable { dismissReview() }

    private fun dismissReview() {
        if (st.review == null) return
        st.review = null
        main.removeCallbacks(endReview)
        hud.invalidate()
    }

    private val reopen = Runnable { openCamera() }
    private val stable = Runnable { retries = 0 }

    override fun onCameraLost(message: String) {
        ready = false
        main.removeCallbacks(stable)
        st.shooting = false
        st.af = AfUi.IDLE
        cancelCountdown()
        if (!resumed) return
        if (retries < 4) {
            message(getString(R.string.reconnecting, message), 0)
            main.removeCallbacks(reopen)
            main.postDelayed(reopen, 700L shl retries++)
        } else message(getString(R.string.tap_to_retry, message), 0)
        refresh()
    }

    override fun onCameraError(message: String) {
        if (resumed) message(message, 4000)
    }

    // ------------------------------------------------------------------ playback

    override fun onPlaybackClosed() = show(Screen.SHOOT)

    override fun onShare(p: Photo) {
        val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, p.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, getString(R.string.share, p.name)))
    }

    // ------------------------------------------------------------------ hardware keys

    private var keyDown = false

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_CAMERA -> {
                if (!keyDown) { keyDown = true; onShutterDown() }
                return true
            }
            KeyEvent.KEYCODE_FOCUS -> { if (e.repeatCount == 0 && screen == Screen.SHOOT && ready) focusNow(); return true }
        }
        return super.onKeyDown(code, e)
    }

    override fun onKeyUp(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_CAMERA -> {
                if (keyDown) { keyDown = false; onShutterUp(true) }
                return true
            }
            KeyEvent.KEYCODE_FOCUS -> { if (!keyDown) controller.release(); return true }
        }
        return super.onKeyUp(code, e)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            screen == Screen.MENU -> menuView.back()
            screen == Screen.PLAY -> playback.back()
            screen == Screen.MODE -> show(Screen.SHOOT)
            countdownStep != null -> cancelCountdown()
            st.quick >= 0 -> onQuickClose()
            st.selected != null -> { st.selected = null; refresh() }
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ------------------------------------------------------------------ electronic level

    private fun updateLevelSensor() {
        sensors.unregisterListener(this)
        if (!resumed || s.info != 1 || !s.level) return
        val g = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensors.registerListener(this, g, SensorManager.SENSOR_DELAY_UI)
    }

    private val gravity = FloatArray(3)

    override fun onSensorChanged(e: SensorEvent) {
        for (i in 0..2) gravity[i] += (e.values[i] - gravity[i]) * 0.25f
        val (ax, ay, az) = gravity
        val (x, y) = when (displayDegrees()) {
            90 -> -ay to ax
            180 -> -ax to -ay
            270 -> ay to -ax
            else -> ax to ay
        }
        st.roll = Math.toDegrees(atan2(x, y).toDouble()).toFloat()
        st.pitch = -Math.toDegrees(atan2(az, hypot(x, y)).toDouble()).toFloat()
        if (screen == Screen.SHOOT) hud.invalidate()
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private companion object { const val FOCUS_STEPS = 60 }
}
