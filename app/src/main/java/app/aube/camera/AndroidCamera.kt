package app.aube.camera

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.util.Size
import android.view.Display
import android.view.TextureView
import kotlin.math.max

/** [CameraDriver] made of a [CameraController] and of the [TextureView] that shows its preview, kept upright here. */
class AndroidCamera(private val activity: Activity, private val onLiveViewReady: () -> Unit) :
    CameraDriver, CameraController.Listener, TextureView.SurfaceTextureListener {

    override var listener: CameraDriver.Listener? = null
    private val controller = CameraController(activity.applicationContext, this)
    val texture = TextureView(activity).also { it.surfaceTextureListener = this }

    private var caps: Camera2Caps? = null
    private var preview: Size? = null
    private var appliedDegrees = -1
    private var small: Bitmap? = null
    private val display by lazy { (activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY) }

    override var nextNumber: () -> Int
        get() = controller.nextNumber
        set(v) { controller.nextNumber = v }

    /** Physical orientation of the phone, from its sensor. */
    var deviceDegrees: Int
        get() = controller.deviceDegrees
        set(v) { controller.deviceDegrees = v }

    fun displayDegrees() = display.rotation * 90

    override fun cameras(): List<CameraCaps> = try { Camera2Caps.all(activity) } catch (e: Exception) { emptyList() }

    override fun open(caps: CameraCaps, photo: Dim, quality: Quality, params: CamParams): Boolean {
        val surface = texture.surfaceTexture ?: return false
        this.caps = caps as Camera2Caps
        preview = null
        // Initial value only: from then on, the orientation sensor is the reference.
        if (deviceDegrees < 0) deviceDegrees = (360 - displayDegrees()) % 360
        controller.open(caps, surface, photo, quality == Quality.RAW_L, displayDegrees(), params)
        return true
    }

    override fun close() = controller.close()
    fun shutdown() = controller.shutdown()
    override fun update(p: CamParams) { controller.update(p) }
    override fun halfPress() { controller.halfPress() }
    override fun fullPress(continuous: Boolean) { controller.fullPress(continuous) }
    override fun release() { controller.release() }
    override fun buffer(quality: Quality) = if (quality == Quality.RAW_L) 2 else CameraController.BUFFER

    override fun grab(size: Int): PreviewFrame? {
        val c = caps ?: return null
        val p = preview ?: return null
        val short = (size.toLong() * p.height / p.width).toInt().coerceAtLeast(16)
        // TextureView.getBitmap() ignores the view transform: ask for the phone's natural orientation.
        val turned = c.sensorOrientation % 180 != 0
        val w = if (turned) short else size
        val h = if (turned) size else short
        val b = small?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { small = it }
        texture.getBitmap(b)
        return PreviewFrame(IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }, w, h, displayDegrees())
    }

    override fun isCurrent(frame: PreviewFrame) = frame.degrees == displayDegrees()

    // ------------------------------------------------------------------ preview

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) = onLiveViewReady()

    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {
        // TextureView has just forced the view size on the frames: restore the preview size.
        preview?.let { t.setDefaultBufferSize(it.width, it.height) }
        applyTransform()
    }

    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { controller.close(); return true }
    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}

    /**
     * From one landscape to the other, Android does not notify the activity, and the display it knows may still
     * report the old rotation: read the real display, and let the refresh loop check again.
     */
    override fun followRotation() {
        val d = displayDegrees()
        if (preview == null || d == appliedDegrees) return
        controller.setDisplay(d)
        applyTransform()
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

    // ------------------------------------------------------------------ events

    override fun onSession(preview: Size) {
        this.preview = preview
        controller.setDisplay(displayDegrees()) // may have changed while opening
        applyTransform()
        onSessionReady()
    }

    override fun onSessionReady() { listener?.onSessionReady() }
    override fun onFrame(info: FrameInfo) { listener?.onFrame(info) }
    override fun onAf(state: AfUi) { listener?.onAf(state) }
    override fun onExposureStart() { listener?.onExposureStart() }
    override fun onCaptureDone(idle: Boolean) { listener?.onCaptureDone(idle) }
    override fun onSaved(photo: SavedPhoto) { listener?.onSaved(photo) }
    override fun onBuffer(free: Int) { listener?.onBuffer(free) }
    override fun onCameraError(message: String) { listener?.onCameraError(message) }
    override fun onCameraLost(message: String) { listener?.onCameraLost(message) }
}
