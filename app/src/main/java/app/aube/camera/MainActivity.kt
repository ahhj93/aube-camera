package app.aube.camera

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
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
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import app.aube.camera.ui.AndroidImage
import app.aube.camera.ui.Color
import app.aube.camera.ui.Image
import app.aube.camera.ui.PanelView
import app.aube.camera.ui.RectF
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.abs
import kotlin.math.roundToInt

/** Gives the shared [Firmware] what it needs from Android. */
class MainActivity : Activity(), Host, SensorEventListener {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private lateinit var camera: AndroidCamera
    private lateinit var firmware: Firmware
    private lateinit var body: Body
    private lateinit var orientation: OrientationEventListener
    private lateinit var sensors: SensorManager
    private lateinit var sound: MediaActionSound
    private var tone: ToneGenerator? = null
    private var permissionAsked = false

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        }
        Lang.french = resources.configuration.locales[0].language == "fr"
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sound = MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK); load(MediaActionSound.FOCUS_COMPLETE) }
        tone = try { ToneGenerator(AudioManager.STREAM_SYSTEM, 60) } catch (e: RuntimeException) { null }

        camera = AndroidCamera(this) { firmware.onLiveViewReady() }
        firmware = Firmware(this, camera, AndroidPhotos(this), PreferencesStore(getSharedPreferences("aube", MODE_PRIVATE)))
        body = Body(this)
        if (Build.VERSION.SDK_INT >= 28) body.setOnApplyWindowInsetsListener { _, i ->
            body.setCutout(i.displayCutout?.safeInsetLeft ?: 0, i.displayCutout?.safeInsetRight ?: 0); i
        }
        setContentView(body)
        screenChanged()

        orientation = object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return // phone lying flat: keep the last orientation
                val near = (o + 45) / 90 * 90 % 360
                val gap = abs((o - near + 540) % 360 - 180)
                if (gap < 35) camera.deviceDegrees = near
            }
        }
    }

    override fun onResume() {
        super.onResume()
        immersive()
        orientation.enable()
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displayListener, handler)
        registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        firmware.resume()
        if (!granted() && !permissionAsked) askPermission()
    }

    override fun onPause() {
        firmware.pause()
        orientation.disable()
        unregisterReceiver(battery)
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener)
        super.onPause()
    }

    override fun onDestroy() {
        camera.shutdown()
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
            firmware.onBattery(i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / scale, i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) = camera.followRotation()
    }

    // ------------------------------------------------------------------ permissions

    private fun needed(): List<String> = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT < 29) { add(Manifest.permission.WRITE_EXTERNAL_STORAGE); add(Manifest.permission.READ_EXTERNAL_STORAGE) }
    }

    override fun granted() = needed().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun askPermission() {
        val denied = needed().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (permissionAsked && denied.none { shouldShowRequestPermissionRationale(it) }) {
            // Permanently denied: only the settings screen can undo it.
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            return
        }
        permissionAsked = true
        requestPermissions(denied.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) = firmware.onPermission()

    // ------------------------------------------------------------------ services

    override fun schedule(delayMs: Long, block: () -> Unit): () -> Unit {
        val r = Runnable(block)
        handler.postDelayed(r, delayMs)
        return { handler.removeCallbacks(r) }
    }

    override fun background(block: () -> Unit) {
        try { worker.execute(block) } catch (e: RejectedExecutionException) { /* the app is closing */ }
    }

    override fun main(block: () -> Unit) { handler.post(block) }

    override fun play(sound: Sound) {
        when (sound) {
            Sound.FOCUS -> this.sound.play(MediaActionSound.FOCUS_COMPLETE)
            Sound.SHUTTER -> this.sound.play(MediaActionSound.SHUTTER_CLICK)
            Sound.TIMER -> tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 50)
            Sound.TIMER_LAST -> tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
        }
    }

    override fun haptic(tick: Boolean) {
        body.performHapticFeedback(if (tick) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.VIRTUAL_KEY)
    }

    override fun newImage(pixels: IntArray, width: Int, height: Int): Image =
        AndroidImage(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888))

    private val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
    override fun formatDate(ms: Long): String = date.format(Date(ms))
    override fun setRatio(ratio: Float) = body.setRatio(ratio)
    override fun screenChanged() { if (::body.isInitialized) body.showCover() }

    // ------------------------------------------------------------------ hardware keys

    private var keyDown = false

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_CAMERA -> {
                if (!keyDown) { keyDown = true; firmware.onShutterDown() }
                return true
            }
            KeyEvent.KEYCODE_FOCUS -> { if (e.repeatCount == 0) firmware.onFocusKey(true); return true }
        }
        return super.onKeyDown(code, e)
    }

    override fun onKeyUp(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_CAMERA -> {
                if (keyDown) { keyDown = false; firmware.onShutterUp(true) }
                return true
            }
            KeyEvent.KEYCODE_FOCUS -> { if (!keyDown) firmware.onFocusKey(false); return true }
        }
        return super.onKeyUp(code, e)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!firmware.back()) @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ------------------------------------------------------------------ electronic level

    override fun watchTilt(on: Boolean) {
        sensors.unregisterListener(this)
        if (!on) return
        val g = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensors.registerListener(this, g, SensorManager.SENSOR_DELAY_UI)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val (ax, ay, az) = e.values
        when (camera.displayDegrees()) {
            90 -> firmware.onTilt(-ay, ax, az)
            180 -> firmware.onTilt(-ax, -ay, az)
            270 -> firmware.onTilt(ay, -ax, az)
            else -> firmware.onTilt(ax, ay, az)
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    // ------------------------------------------------------------------ views

    /** Native views placed by the shared [BodyLayout]. */
    @SuppressLint("ViewConstructor")
    private inner class Body(ctx: Context) : ViewGroup(ctx) {
        private val hud = PanelView(ctx, firmware.hud)
        private val grip = PanelView(ctx, firmware.grip)
        private val covers = firmware.covers.map { it to PanelView(ctx, it) }
        private val lcdBackground = View(ctx).apply { setBackgroundColor(Color.BLACK) }
        private var ratio = 4f / 3
        private var cutLeft = 0
        private var cutRight = 0

        init {
            setBackgroundColor(Color.rgb(12, 12, 13))
            for (v in listOf(lcdBackground, camera.texture, hud) + covers.map { it.second } + grip) addView(v)
        }

        fun setCutout(left: Int, right: Int) {
            if (left != cutLeft || right != cutRight) { cutLeft = left; cutRight = right; requestLayout() }
        }

        /** Applied right away: the preview size must be settled before opening the camera. */
        fun setRatio(r: Float) {
            if (r == ratio) return
            ratio = r
            if (width > 0) place(width, height)
            hud.invalidate()
        }

        fun showCover() { for ((panel, view) in covers) view.visibility = if (panel === firmware.cover) VISIBLE else GONE }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = place(r - l, b - t)

        private fun place(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            val b = BodyLayout(w.toFloat(), h.toFloat(), cutLeft.toFloat(), cutRight.toFloat(), ratio)
            put(grip, b.grip)
            for (v in listOf(lcdBackground, hud) + covers.map { it.second }) put(v, b.lcd)
            firmware.hud.image.set(b.image.left - b.lcd.left, b.image.top - b.lcd.top, b.image.right - b.lcd.left, b.image.bottom - b.lcd.top)
            put(camera.texture, b.image)
        }

        private fun put(v: View, r: RectF) {
            val l = r.left.roundToInt(); val t = r.top.roundToInt(); val ri = r.right.roundToInt(); val b = r.bottom.roundToInt()
            v.measure(MeasureSpec.makeMeasureSpec(ri - l, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY))
            v.layout(l, t, ri, b)
        }
    }

    /** Settings kept in the app's preferences, with the types used since the first version. */
    private class PreferencesStore(private val sp: SharedPreferences) : Store {
        override fun string(key: String, def: String) = sp.getString(key, def) ?: def
        override fun int(key: String, def: Int) = sp.getInt(key, def)
        override fun long(key: String, def: Long) = sp.getLong(key, def)
        override fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)
        override fun put(key: String, value: Any) {
            val e = sp.edit()
            when (value) {
                is String -> e.putString(key, value)
                is Int -> e.putInt(key, value)
                is Long -> e.putLong(key, value)
                is Boolean -> e.putBoolean(key, value)
            }
            e.apply()
        }
    }
}
