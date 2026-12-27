package app.aube.camera

import app.aube.camera.ui.Btn
import app.aube.camera.ui.GripView
import app.aube.camera.ui.HudState
import app.aube.camera.ui.HudView
import app.aube.camera.ui.MenuView
import app.aube.camera.ui.ModeView
import app.aube.camera.ui.Panel
import app.aube.camera.ui.PlaybackView
import app.aube.camera.ui.RectF
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Ties the camera, the settings and the screens together, like a camera's firmware. Shared by every platform and
 * only used from the main thread.
 */
class Firmware(private val host: Host, private val camera: CameraDriver, library: PhotoLibrary, store: Store) :
    CameraDriver.Listener, GripView.Listener, HudView.Listener {

    private enum class Screen { SHOOT, MODE, MENU, PLAY }

    private val library = library
    private val s = Settings(store)
    private val analyzer = Analyzer()
    private val st = HudState()
    private var cameras: List<CameraCaps> = emptyList()
    private var caps: CameraCaps? = null

    private val catalog = Catalog(s, { caps }, { cameras }, ::settingsChanged, { show(Screen.PLAY) }, ::chooseMode)
    val hud = HudView(st, this)
    val grip = GripView(this, host::newImage)
    private val modeView = ModeView({ !it.needsManual || caps?.manualSensor != false }, ::chooseMode)
    private val menuView = MenuView(catalog.tabs()) { show(Screen.SHOOT) }
    private val playback = PlaybackView(host, library) { show(Screen.SHOOT) }
    /** Every screen that may cover the live view. */
    val covers: List<Panel> = listOf(modeView, menuView, playback)
    /** The one currently covering it, or null. */
    val cover: Panel?
        get() = when (screen) {
            Screen.SHOOT -> null
            Screen.MODE -> modeView
            Screen.MENU -> menuView
            Screen.PLAY -> playback
        }

    private var screen = Screen.SHOOT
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

    private val clearMessage = Later(host) { st.message = null; hud.invalidate() }
    private val unlock = Later(host) { camera.release() }
    private val endBlackout = Later(host) { st.shooting = false; hud.invalidate() }
    private val endReview = Later(host) { dismissReview() }
    private val reopen = Later(host) { openCamera() }
    private val stable = Later(host) { retries = 0 }
    private val countdown: Later = Later(host) { countDown() }
    private val tick: Later = Later(host) { onTick() }

    init {
        st.left = catalog.left; st.right = catalog.right; st.touchShutter = catalog.touchShutter
        camera.listener = this
        camera.nextNumber = { library.nextFree(s.fileNo).also { s.fileNo = it } }
        refresh()
    }

    // ------------------------------------------------------------------ lifecycle

    fun resume() {
        resumed = true
        watchTilt()
        if (host.granted()) openCamera()
        tick.start(0)
        refresh()
    }

    fun pause() {
        resumed = false
        ready = false
        cancelCountdown()
        for (l in listOf(tick, reopen, stable, unlock)) l.stop()
        camera.close()
        watchTilt()
    }

    /** The user answered the permission request. */
    fun onPermission() {
        if (host.granted()) { if (resumed) openCamera() } else message(Str.ASK_PERMISSION(), 0)
    }

    /** The live view has just appeared on screen, so the camera can be opened. */
    fun onLiveViewReady() = openCamera()

    fun onBattery(percent: Int, charging: Boolean) {
        st.battery = percent
        st.charging = charging
        hud.invalidate()
    }

    /** Goes back one level. Returns false from the live view, when there is nothing to leave. */
    fun back(): Boolean {
        when {
            screen == Screen.MENU -> menuView.back()
            screen == Screen.PLAY -> playback.back()
            screen == Screen.MODE -> show(Screen.SHOOT)
            countdown.pending -> cancelCountdown()
            st.quick >= 0 -> onQuickClose()
            st.selected != null -> { st.selected = null; refresh() }
            else -> return false
        }
        return true
    }

    // ------------------------------------------------------------------ camera

    private fun openCamera() {
        if (!resumed || !host.granted()) return
        if (cameras.isEmpty()) cameras = camera.cameras()
        val c = cameras.firstOrNull { it.id == s.cameraId } ?: cameras.firstOrNull()
        if (c == null) { message(Str.NO_CAMERA(), 0); return }
        if (c.id != caps?.id) { zoom = 1f; focusPos = 0; aeLock = false; adapt(c) }
        caps = c
        if (c.photoSize(s.quality, s.aspect) == null) s.quality = Quality.L
        val photo = c.photoSize(s.quality, s.aspect) ?: return
        ready = false
        lastInfo = null
        loupe = false
        host.setRatio(photo.ratio.toFloat())
        st.remaining = library.remaining(photo, s.quality == Quality.RAW_L)
        st.buffer = camera.buffer(s.quality)
        st.message = null
        camera.open(c, photo, s.quality, params())
        refresh()
    }

    /** Falls back to supported values for settings this module does not know. */
    private fun adapt(c: CameraCaps) {
        if (!c.manualSensor && s.mode.needsManual) s.mode = ShootMode.P
        if (s.afOp == AfOp.MF && !c.manualFocus) s.afOp = AfOp.ONE_SHOT
        if (s.afOp == AfOp.SERVO && !c.hasContinuousAf) s.afOp = AfOp.ONE_SHOT
        if (s.afArea == AfArea.FACE && !c.faces) s.afArea = AfArea.POINT
        if (s.wb == Wb.KELVIN && !c.supports(Wb.KELVIN)) s.wb = Wb.AUTO
        if (!c.supports(s.style)) s.style = Style.STANDARD
        if (!c.flash) s.flash = Flash.OFF
    }

    override fun onSessionReady() {
        ready = true
        camera.followRotation()
        stable.start(8000)
        pushParams()
        refresh()
    }

    /** The phone's AE, or exposure driven by the app (see Expo). */
    private fun hardwareAe() = caps?.manualSensor != true || (s.fixedNs() == null && s.fixedIso() == null)

    private fun solve(c: CameraCaps) = Expo.solve(product, s.fixedNs(), s.fixedIso(), c.nsRange, c.isoRange)

    private fun area() = if (!s.auto) s.afArea else if (caps?.faces == true) AfArea.FACE else AfArea.WHOLE

    private fun afPoint(): Pair<Float, Float>? = when (area()) {
        AfArea.POINT -> afU to afV
        AfArea.FACE -> facePoint ?: if (afTouched) afU to afV else null
        AfArea.WHOLE -> null
    }

    private fun params(): CamParams {
        val c = caps ?: return CamParams()
        val hw = hardwareAe()
        val point = afPoint()
        val p = CamParams(
            autoExposure = hw, aeLock = aeLock, ev = if (s.auto) 0 else s.ev,
            wb = if (s.auto) Wb.AUTO else s.wb, kelvin = s.kelvin, style = if (s.auto) Style.STANDARD else s.style,
            afOp = if (s.auto) AfOp.ONE_SHOT else s.afOp, focus = focusPos / FOCUS_STEPS.toFloat(),
            afU = point?.first, afV = point?.second ?: 0.5f,
            metering = if (s.auto) Metering.EVALUATIVE else s.metering,
            flash = s.flash, zoom = zoom, loupe = loupe, faces = area() == AfArea.FACE,
        )
        if (hw) return p
        val e = solve(c)
        val (ns, iso) = Expo.forPreview(e.ns, e.iso, c.isoRange)
        return p.copy(ns = e.ns, iso = e.iso, previewNs = ns, previewIso = iso)
    }

    private fun pushParams() { if (ready) camera.update(params()) }

    private fun settingsChanged(reopen: Boolean) {
        if (s.flash == Flash.AUTO && !hardwareAe()) s.flash = Flash.OFF
        if (reopen) openCamera() else pushParams()
        watchTilt()
        refresh()
        menuView.invalidate()
    }

    override fun onFrame(info: FrameInfo) {
        lastInfo = info
        if (hardwareAe() && info.ns != null && info.iso != null) product = Expo.product(info.ns, info.iso)
        refresh(force = false)
    }

    override fun onCameraLost(message: String) {
        ready = false
        stable.stop()
        st.shooting = false
        st.af = AfUi.IDLE
        cancelCountdown()
        if (!resumed) return
        if (retries < 4) {
            message(Str.RECONNECTING(message), 0)
            reopen.start(700L shl retries++)
        } else message(Str.TAP_TO_RETRY(message), 0)
        refresh()
    }

    override fun onCameraError(message: String) {
        if (resumed) message(message, 4000)
    }

    // ------------------------------------------------------------------ preview metering

    private fun onTick() {
        if (!resumed) return
        if (ready) camera.followRotation()
        if (ready && screen == Screen.SHOOT && !analysing && st.review == null) analyse()
        tick.start(130)
    }

    private fun analyse() {
        val mf = s.afOp == AfOp.MF && s.peaking && caps?.manualFocus == true && !s.auto
        if (hardwareAe() && !mf && s.info != 1) return // nothing to measure: save battery
        val frame = camera.grab(if (mf) 320 else 128) ?: return
        val measured = lastInfo?.let { i -> if (i.ns != null && i.iso != null) Expo.product(i.ns, i.iso) else null }
        val (u, v) = afPoint() ?: (0.5f to 0.5f)
        val metering = s.metering
        analysing = true
        host.background {
            val r = analyzer.run(frame.pixels, frame.width, frame.height, frame.degrees, metering, u, v, mf)
            host.main {
                analysing = false
                // A frame measured before the screen turned would be drawn, and metered, sideways.
                if (resumed && camera.isCurrent(frame)) measured(r, measured) else st.peaking = null
            }
        }
    }

    private fun measured(r: Analyzer.Result, measured: Double?) {
        st.histogram = r.hist
        st.peaking = r.peaking?.let { host.newImage(it, r.width, r.height) }
        if (!hardwareAe() && measured != null && measured > 0) {
            val ev = Expo.meterEv(r.linear)
            if (s.fixedNs() != null && s.fixedIso() != null) {
                // Fully manual: offset between the requested exposure and the one the camera would have picked.
                val asked = solve(caps ?: return)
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

    private var shown: List<Any?> = emptyList()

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
        st.kelvinActive = st.quick >= 0 && st.items.getOrNull(st.quick) === catalog.wb && s.wb == Wb.KELVIN && c?.supports(Wb.KELVIN) == true
        // A setting kept from another lens does not count if this one cannot apply it.
        st.speedAuto = hardwareAe() || s.fixedNs() == null
        st.isoAuto = hardwareAe() || s.fixedIso() == null
        st.aperture = apertureLabel(lastInfo?.aperture?.takeIf { it > 0 } ?: c?.aperture ?: 0f)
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
        st.focusLabel = focusLabel(focusPos)
        refreshFrames(c)
        refreshRuler(c)
        grip.mode = s.mode.label
        grip.aeLocked = aeLock
        val now = listOf(st.speed, st.iso, st.aperture, (st.ev * 12).roundToInt(), st.frames, st.wholeFrame, st.focusLabel,
            if (st.info == 1) st.histogram else null, if (st.outOfRange) nowMs() / 400 else 0L)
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
                st.ruler = (0..FOCUS_STEPS).map { if (it % 6 == 0) focusLabel(it) else "" }
                st.rulerIndex = focusPos
            }
        }
    }

    private fun focusLabel(pos: Int) = caps?.focusLabel(pos / FOCUS_STEPS.toFloat()) ?: ""

    /** Short overlay message; [ms] = 0 keeps it on screen. */
    private fun message(text: String, ms: Long = 2200) {
        st.message = text
        clearMessage.stop()
        if (ms > 0) clearMessage.start(ms)
        hud.invalidate()
    }

    private fun show(target: Screen) {
        val was = screen
        screen = target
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
        host.screenChanged()
        cover?.invalidate?.invoke()
    }

    private fun chooseMode(m: ShootMode) {
        val c = caps
        if (m.needsManual && c != null && !c.manualSensor) {
            show(Screen.SHOOT)
            message(Str.REFUSE_MODE(m.label))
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

    private fun haptic(tick: Boolean) { if (s.haptic) host.haptic(tick) }

    /** Why [p] cannot be adjusted right now, or null. */
    private fun refusal(p: Param): String? {
        val manual = caps?.manualSensor == true
        return when {
            s.auto -> Str.REFUSE_AUTO()
            p == Param.SPEED && !manual -> Str.REFUSE_SPEED()
            p == Param.SPEED && s.mode == ShootMode.P -> Str.REFUSE_SPEED_MODE()
            p == Param.ISO && !manual -> Str.REFUSE_ISO()
            p == Param.EV && s.fixedNs() != null && s.fixedIso() != null -> Str.REFUSE_EV()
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
        haptic(true)
        settingsChanged(false)
    }

    private fun moveQuick(d: Int) {
        val item = st.items.getOrNull(st.quick) ?: return
        item.blocked()?.let { message(it); return }
        item.step(d)
        haptic(true)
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
        haptic(true)
        refresh()
    }

    override fun onQuickClose() { st.quick = -1; refresh() }

    override fun onKelvin(kelvin: Int) {
        if (kelvin == s.kelvin) return
        s.kelvin = kelvin
        haptic(true)
        settingsChanged(false)
    }

    override fun onTouchShutterToggle() {
        s.touchShutter = !s.touchShutter
        message((if (s.touchShutter) Str.TOUCH_SHUTTER_ON else Str.TOUCH_SHUTTER_OFF)(), 1400)
        refresh()
    }

    override fun onLoupe() { loupe = !loupe; pushParams(); refresh() }
    override fun onUnavailable(reason: String) = message(reason)
    override fun onReviewDismiss() = dismissReview()

    override fun onZoom(factor: Float) {
        zoom = (zoom * factor).coerceIn(1f, caps?.maxZoom ?: 1f)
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
            Screen.MODE -> { modeView.move(d); haptic(true) }
            Screen.MENU -> { if (mainDial) menuView.turnMain(d) else menuView.turnQuick(d); haptic(true) }
            Screen.PLAY -> { playback.turn(d); haptic(true) }
            Screen.SHOOT -> {
                dismissReview()
                when {
                    st.quick < 0 -> adjust(dialParam(mainDial) ?: Param.EV, d) // in A+, adjust() explains why nothing moves
                    st.kelvinActive && !mainDial -> onKelvin((s.kelvin + d * 100).coerceIn(2500, 10000))
                    else -> moveQuick(d)
                }
            }
        }
    }

    override fun onButton(b: Btn, down: Boolean) {
        if (b == Btn.AF_ON) {
            if (screen != Screen.SHOOT) { if (down) show(Screen.SHOOT); return }
            if (down) { dismissReview(); if (st.quick >= 0) onQuickClose(); focusNow() } else camera.release()
            return
        }
        if (!down) return
        haptic(false)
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
        dismissReview()
        when (b) {
            Btn.MENU -> show(Screen.MENU)
            Btn.PLAY -> show(Screen.PLAY)
            Btn.INFO -> { s.info = (s.info + 1) % 4; watchTilt(); refresh() }
            Btn.SET -> when {
                st.quick >= 0 -> onQuickClose()
                st.selected != null -> { st.selected = null; refresh() }
                else -> onQuickOpen(-1)
            }
            Btn.AE_LOCK -> when {
                s.auto -> message(Str.REFUSE_AE_LOCK_AUTO())
                hardwareAe() && caps?.aeLock == false -> message(Str.REFUSE_AE_LOCK())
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
        unlock.stop()
        facePoint = if (area() == AfArea.FACE) lastInfo?.faces?.maxByOrNull { it.width() * it.height() }
            ?.let { it.centerX().coerceIn(0f, 1f) to it.centerY().coerceIn(0f, 1f) } else null
        if (loupe && s.afOp != AfOp.MF) loupe = false
        pushParams()
        camera.halfPress()
    }

    /** Dedicated half-press key of some phones. */
    fun onFocusKey(down: Boolean) {
        if (!down) camera.release() else if (screen == Screen.SHOOT && ready) focusNow()
    }

    override fun onShutterDown() {
        haptic(false)
        // As on a real camera, a half-press always returns to shooting.
        if (screen != Screen.SHOOT) { ignoreRelease = true; show(Screen.SHOOT); return }
        if (countdown.pending) { ignoreRelease = true; cancelCountdown(); return }
        if (!ready) { ignoreRelease = true; onImageTap(0.5f, 0.5f); return }
        dismissReview()
        if (st.quick >= 0) onQuickClose()
        if (st.selected != null && st.selected != Param.FOCUS) { st.selected = null; refresh() }
        focusNow()
        if (s.drive == Drive.BURST) camera.fullPress(true)
    }

    override fun onShutterUp(fire: Boolean) {
        if (ignoreRelease) { ignoreRelease = false; return }
        if (!fire || s.drive == Drive.BURST) camera.release() else shoot()
    }

    /** Fires now, or starts the self-timer. */
    private fun shoot() = when (s.drive) {
        Drive.TIMER10 -> startCountdown(10)
        Drive.TIMER2 -> startCountdown(2)
        else -> fire()
    }

    private fun fire() {
        camera.fullPress(false)
        camera.release()
    }

    override fun onImageTap(x: Float, y: Float) {
        if (!host.granted()) { host.askPermission(); return }
        if (!ready) { retries = 0; openCamera(); return }
        if (countdown.pending) { cancelCountdown(); return }
        if (area() != AfArea.WHOLE) {
            afU = x.coerceIn(0.06f, 0.94f); afV = y.coerceIn(0.08f, 0.92f); afTouched = true
        }
        focusNow()
        // Tapping a point overrides the detected face.
        if (area() == AfArea.FACE) { facePoint = null; pushParams(); camera.halfPress() }
        refresh()
        if (s.touchShutter) shoot() else unlock.start(4000)
    }

    private fun startCountdown(seconds: Int) {
        st.countdown = seconds
        countdown.start(1000)
        hud.invalidate()
    }

    private fun countDown() {
        st.countdown--
        hud.invalidate()
        if (st.countdown <= 0) { fire(); return }
        if (s.beep) host.play(if (st.countdown <= 2) Sound.TIMER_LAST else Sound.TIMER)
        countdown.start(1000)
    }

    private fun cancelCountdown() {
        if (!countdown.pending) return
        countdown.stop()
        st.countdown = 0
        camera.release()
        hud.invalidate()
    }

    override fun onAf(state: AfUi) {
        if (state == AfUi.OK && st.af != AfUi.OK && s.beep && !st.manualFocus && caps?.hasAf == true) host.play(Sound.FOCUS)
        if (state == AfUi.IDLE) { facePoint = null; afTouched = afTouched && area() == AfArea.FACE }
        st.af = state
        hud.invalidate()
    }

    override fun onExposureStart() {
        if (s.beep) host.play(Sound.SHUTTER)
        if (screen != Screen.SHOOT) return
        st.shooting = true
        hud.invalidate()
        val ns = if (hardwareAe()) lastInfo?.ns ?: 0 else caps?.let { solve(it).ns } ?: 0
        // Brief blackout, like a shutter; for a long exposure it lasts as long as the exposure.
        endBlackout.start((ns / 1_000_000).coerceIn(70, 32_000))
    }

    override fun onCaptureDone(idle: Boolean) { if (idle) endBlackout.start(60) }

    override fun onBuffer(free: Int) { st.buffer = free; hud.invalidate() }

    override fun onSaved(photo: SavedPhoto) {
        st.remaining = (st.remaining - 1).coerceAtLeast(0)
        if (s.reviewSec == 0 || s.drive == Drive.BURST || screen != Screen.SHOOT || !resumed) return
        host.background {
            val image = try { photo.decode(1280) } catch (e: Throwable) { null } // including out of memory
            host.main {
                if (image == null || screen != Screen.SHOOT || !resumed) return@main
                st.review = image
                st.reviewName = photo.name
                endReview.start(s.reviewSec * 1000L)
                hud.invalidate()
            }
        }
    }

    private fun dismissReview() {
        if (st.review == null) return
        st.review = null
        endReview.stop()
        hud.invalidate()
    }

    // ------------------------------------------------------------------ electronic level

    private fun watchTilt() = host.watchTilt(resumed && s.info == 1 && s.level)

    private val gravity = FloatArray(3)

    /** Opposite of gravity in screen coordinates: [x] to the right, [y] up, [z] towards the user. */
    fun onTilt(x: Float, y: Float, z: Float) {
        gravity[0] += (x - gravity[0]) * 0.25f
        gravity[1] += (y - gravity[1]) * 0.25f
        gravity[2] += (z - gravity[2]) * 0.25f
        val (gx, gy, gz) = gravity
        st.roll = (atan2(gx, gy) * 180 / PI).toFloat()
        st.pitch = -(atan2(gz, hypot(gx, gy)) * 180 / PI).toFloat()
        if (screen == Screen.SHOOT) hud.invalidate()
    }

    private companion object { const val FOCUS_STEPS = 60 }
}

/** Places the camera body on a screen: display on the left, grip on the right, whatever the phone's shape. */
class BodyLayout(width: Float, height: Float, cutLeft: Float, cutRight: Float, ratio: Float) {
    val lcd: RectF
    val grip: RectF
    /** Live view, in screen coordinates. */
    val image: RectF

    init {
        val u = height / 360f
        val usable = width - cutLeft - cutRight
        val gripW = (usable * 0.25f).coerceIn(150 * u, 205 * u)
        val lcdW = minOf(usable - gripW, height * 1.62f)
        val lcdH = minOf(height, lcdW / 1.32f)
        val right = width - cutRight - gripW
        val top = (height - lcdH) / 2
        lcd = RectF(right - lcdW, top, right, top + lcdH)
        grip = RectF(right, 0f, width, height)
        val iw = minOf(lcdW, lcdH * ratio)
        val ih = iw / ratio
        val l = lcd.left + (lcdW - iw) / 2
        val t = lcd.top + (lcdH - ih) / 2
        image = RectF(l, t, l + iw, t + ih)
    }
}
