@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package app.aube.camera

import app.aube.camera.ui.Image
import app.aube.camera.ui.PanelView
import app.aube.camera.ui.RectF
import app.aube.camera.ui.imageOf
import app.aube.camera.ui.uiColor
import kotlin.experimental.ExperimentalNativeApi
import kotlin.math.roundToInt
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.AVFoundation.*
import platform.AudioToolbox.AudioServicesPlaySystemSound
import platform.CoreGraphics.CGRectMake
import platform.CoreMotion.CMMotionManager
import platform.Foundation.NSBundle
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Photos.PHAccessLevelReadWrite
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHAuthorizationStatusLimited
import platform.Photos.PHAuthorizationStatusNotDetermined
import platform.Photos.PHPhotoLibrary
import platform.QuartzCore.CATransaction
import platform.UIKit.*
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_time

/** The iPhone app, created and shown by the Swift entry point: gives the shared [Firmware] what it needs from iOS. */
class AubeApp : Host {
    val controller: UIViewController by lazy { CameraViewController(this) }
    private val view get() = controller.view

    private val simulated = NSProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] != null
    private val photos = IosPhotos { controller }
    private val real = if (simulated) null else IosCamera(photos) { view.window?.windowScene?.interfaceOrientation ?: UIInterfaceOrientationLandscapeRight }
    private val fake = if (simulated) SimulatedCamera(this, photos) else null

    private lateinit var firmware: Firmware
    private lateinit var hud: PanelView
    private lateinit var grip: PanelView
    private lateinit var covers: List<Pair<app.aube.camera.ui.Panel, PanelView>>
    private val lcd = UIView()
    private val live = UIView()
    private var ratio = 4f / 3

    private val worker = dispatch_queue_create("app.aube.worker", null)
    private val motion = CMMotionManager()
    private var tilt = false
    private val battery: Later = Later(this) { updateBattery() }
    private val selection = UISelectionFeedbackGenerator()
    private val impact = UIImpactFeedbackGenerator(UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium)

    // ------------------------------------------------------------------ lifecycle

    internal fun load(view: UIView) {
        Lang.french = (NSBundle.mainBundle.preferredLocalizations.firstOrNull() as? String)?.startsWith("fr") == true
        firmware = Firmware(this, real ?: fake!!, photos, DefaultsStore())
        hud = PanelView(firmware.hud)
        grip = PanelView(firmware.grip)
        covers = firmware.covers.map { it to PanelView(it) }
        view.backgroundColor = uiColor(0xFF0C0C0D.toInt())
        lcd.backgroundColor = UIColor.blackColor
        live.clipsToBounds = true
        real?.let { live.layer.addSublayer(it.preview) }
        fake?.let { live.addSubview(it.view) }
        for (v in listOf(lcd, live, hud) + covers.map { it.second } + grip) view.addSubview(v)
        screenChanged()

        UIDevice.currentDevice.batteryMonitoringEnabled = true
        startMotion()
        startDemo()
    }

    /** The app is in front of the user. */
    fun resume() {
        UIApplication.sharedApplication.idleTimerDisabled = true
        firmware.resume()
        updateBattery()
        // Never open the settings on our own: coming back from them would open them again, forever.
        if (!granted() && !ask()) firmware.onPermission()
    }

    /** The app is leaving the screen. */
    fun pause() {
        UIApplication.sharedApplication.idleTimerDisabled = false
        battery.stop()
        firmware.pause()
    }

    /** Volume buttons and Camera Control. */
    fun shutter(down: Boolean) { if (down) firmware.onShutterDown() else firmware.onShutterUp(true) }

    internal fun place() {
        val (w, h) = view.bounds.useContents { size.width.toFloat() to size.height.toFloat() }
        if (w <= h) return // still turning to landscape
        val (left, right) = view.safeAreaInsets.useContents { left.toFloat() to right.toFloat() }
        val b = BodyLayout(w, h, left, right, ratio)
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        put(grip, b.grip)
        for (v in listOf(lcd, hud) + covers.map { it.second }) put(v, b.lcd)
        put(live, b.image)
        real?.preview?.frame = live.bounds
        fake?.view?.setFrame(live.bounds)
        CATransaction.commit()
        firmware.hud.image.set(b.image.left - b.lcd.left, b.image.top - b.lcd.top, b.image.right - b.lcd.left, b.image.bottom - b.lcd.top)
        hud.setNeedsDisplay()
    }

    private fun put(v: UIView, r: RectF) = v.setFrame(CGRectMake(r.left.toDouble(), r.top.toDouble(), r.width().toDouble(), r.height().toDouble()))

    // ------------------------------------------------------------------ permissions

    private fun photosAllowed() = PHPhotoLibrary.authorizationStatusForAccessLevel(PHAccessLevelReadWrite)
        .let { it == PHAuthorizationStatusAuthorized || it == PHAuthorizationStatusLimited }

    private fun cameraAllowed() = simulated || AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo) == AVAuthorizationStatusAuthorized

    override fun granted() = cameraAllowed() && (photosAllowed() || demo != null)

    override fun askPermission() {
        // Already refused: only the settings can undo it.
        if (!ask()) NSURL.URLWithString(UIApplicationOpenSettingsURLString)?.let { UIApplication.sharedApplication.openURL(it, emptyMap<Any?, Any?>(), null) }
    }

    private var asking = false

    /** Shows the system's questions that have no answer yet. Returns false if there are none. */
    private fun ask(): Boolean {
        val cameraNew = !simulated && AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo) == AVAuthorizationStatusNotDetermined
        val photosNew = PHPhotoLibrary.authorizationStatusForAccessLevel(PHAccessLevelReadWrite) == PHAuthorizationStatusNotDetermined
        if (!cameraNew && !photosNew) return false
        if (asking) return true // the question makes the app inactive, then active again
        asking = true
        val answered = { main { asking = false; firmware.onPermission() } }
        val askPhotos = { if (photosNew) PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelReadWrite) { answered() } else answered() }
        if (cameraNew) AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { askPhotos() } else askPhotos()
        return true
    }

    // ------------------------------------------------------------------ services

    override fun schedule(delayMs: Long, block: () -> Unit): () -> Unit {
        var live = true
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, delayMs * 1_000_000), dispatch_get_main_queue()) { if (live) block() }
        return { live = false }
    }

    override fun background(block: () -> Unit) = dispatch_async(worker, block)
    override fun main(block: () -> Unit) = dispatch_async(dispatch_get_main_queue(), block)

    override fun play(sound: Sound) {
        when (sound) {
            Sound.FOCUS -> AudioServicesPlaySystemSound(1057u)
            Sound.SHUTTER -> {} // iOS plays its own, and does not let apps silence it
            Sound.TIMER -> AudioServicesPlaySystemSound(1103u)
            Sound.TIMER_LAST -> AudioServicesPlaySystemSound(1057u)
        }
    }

    override fun haptic(tick: Boolean) = if (tick) selection.selectionChanged() else impact.impactOccurred()
    override fun newImage(pixels: IntArray, width: Int, height: Int): Image = imageOf(pixels, width, height)

    override fun formatDate(ms: Long): String =
        NSDateFormatter.localizedStringFromDate(NSDate.dateWithTimeIntervalSince1970(ms / 1000.0), NSDateFormatterShortStyle, NSDateFormatterMediumStyle)

    override fun setRatio(ratio: Float) {
        if (ratio == this.ratio) return
        this.ratio = ratio
        place()
    }

    override fun screenChanged() { for ((panel, view) in covers) view.hidden = panel !== firmware.cover }

    private fun updateBattery() {
        val d = UIDevice.currentDevice
        val charging = d.batteryState == UIDeviceBatteryState.UIDeviceBatteryStateCharging || d.batteryState == UIDeviceBatteryState.UIDeviceBatteryStateFull
        firmware.onBattery(if (d.batteryLevel < 0) 100 else (d.batteryLevel * 100).roundToInt(), charging)
        battery.start(30_000)
    }

    // ------------------------------------------------------------------ motion

    override fun watchTilt(on: Boolean) { tilt = on }

    /** Gravity tells how the phone is held, for the photos, and drives the electronic level. */
    private fun startMotion() {
        if (!motion.deviceMotionAvailable) return
        motion.deviceMotionUpdateInterval = 1 / 15.0
        motion.startDeviceMotionUpdatesToQueue(NSOperationQueue.mainQueue) { m, _ ->
            m?.gravity?.useContents {
                // Gravity points down; the level wants the way up, in screen coordinates.
                val ux = -x.toFloat(); val uy = -y.toFloat(); val uz = -z.toFloat()
                real?.let { c ->
                    if (uy > 0.75f) c.held = AVCaptureVideoOrientationPortrait
                    else if (uy < -0.75f) c.held = AVCaptureVideoOrientationPortraitUpsideDown
                    else if (ux > 0.75f) c.held = AVCaptureVideoOrientationLandscapeRight
                    else if (ux < -0.75f) c.held = AVCaptureVideoOrientationLandscapeLeft
                }
                if (tilt) {
                    if (view.window?.windowScene?.interfaceOrientation == UIInterfaceOrientationLandscapeLeft) firmware.onTilt(uy, -ux, uz)
                    else firmware.onTilt(-uy, ux, uz)
                }
            }
        }
    }

    // ------------------------------------------------------------------ settings

    private class DefaultsStore : Store {
        private val d = NSUserDefaults.standardUserDefaults

        override fun string(key: String, def: String) = d.stringForKey(key) ?: def
        override fun int(key: String, def: Int) = if (d.objectForKey(key) == null) def else d.integerForKey(key).toInt()
        override fun long(key: String, def: Long) = if (d.objectForKey(key) == null) def else d.integerForKey(key)
        override fun bool(key: String, def: Boolean) = if (d.objectForKey(key) == null) def else d.boolForKey(key)
        override fun put(key: String, value: Any) = d.setObject(value, key)
    }

    // ------------------------------------------------------------------ simulator

    /** In the simulator, "-demo menu" and the like open a screen at startup, for automatic screenshots. */
    private val demo = if (simulated) NSUserDefaults.standardUserDefaults.stringForKey("demo") else null

    private fun startDemo() {
        demo?.split(',')?.forEachIndexed { i, step -> schedule(2500L + 700 * i) { demoStep(step) } }
    }

    private fun demoStep(step: String) {
        when (step) {
            "shoot" -> { shutter(true); shutter(false) }
            "speed" -> firmware.onSelectParam(Param.SPEED)
            "focus" -> firmware.onSelectParam(Param.FOCUS)
            else -> app.aube.camera.ui.Btn.entries.firstOrNull { it.name.equals(step, ignoreCase = true) }?.let { firmware.onButton(it, true); firmware.onButton(it, false) }
        }
    }
}

private class CameraViewController(private val app: AubeApp) : UIViewController(nibName = null, bundle = null) {
    override fun viewDidLoad() {
        super.viewDidLoad()
        app.load(view)
    }

    override fun viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        app.place()
    }
}
