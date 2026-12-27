package app.aube.camera

import app.aube.camera.ui.Image
import app.aube.camera.ui.RectF
import kotlin.math.abs
import kotlin.time.TimeSource

private val start = TimeSource.Monotonic.markNow()

/** Milliseconds since the app started. */
fun nowMs(): Long = start.elapsedNow().inWholeMilliseconds

/** Settings storage. */
interface Store {
    fun string(key: String, def: String): String
    fun int(key: String, def: Int): Int
    fun long(key: String, def: Long): Long
    fun bool(key: String, def: Boolean): Boolean
    /** [value] is a String, Int, Long or Boolean. */
    fun put(key: String, value: Any)
}

enum class Sound { FOCUS, SHUTTER, TIMER, TIMER_LAST }

/** What the app needs from the phone, besides its camera and its photos. */
interface Host {
    /** Runs [block] on the main thread after a delay; the returned function cancels it. */
    fun schedule(delayMs: Long, block: () -> Unit): () -> Unit
    /** Runs [block] on a background thread, one at a time. */
    fun background(block: () -> Unit)
    /** Runs [block] on the main thread as soon as possible, from any thread. */
    fun main(block: () -> Unit)
    fun play(sound: Sound)
    /** Light [tick] of a dial, or the firmer feel of a button. */
    fun haptic(tick: Boolean)
    /** Turns on the sensor that calls [Firmware.onTilt]. */
    fun watchTilt(on: Boolean)
    fun granted(): Boolean
    fun askPermission()
    fun newImage(pixels: IntArray, width: Int, height: Int): Image
    fun formatDate(ms: Long): String
    /** Shapes the live view; must be applied before the camera opens. */
    fun setRatio(ratio: Float)
    /** The visible screen changed, see [Firmware.cover]. */
    fun screenChanged()
}

/** Calls [block] once after a delay; starting again resets the delay. */
class Later(private val host: Host, private val block: () -> Unit) {
    private var cancel: (() -> Unit)? = null
    val pending get() = cancel != null

    fun start(delayMs: Long) {
        stop()
        cancel = host.schedule(delayMs) { cancel = null; block() }
    }

    fun stop() { cancel?.invoke(); cancel = null }
}

// ------------------------------------------------------------------ camera

data class Dim(val width: Int, val height: Int) {
    val area get() = width.toLong() * height
    val ratio get() = width.toDouble() / height
}

/** What a camera module can do. Everything is optional: many old phones are limited. */
interface CameraCaps {
    val id: String
    val front: Boolean
    /** Shutter speed and ISO can be set manually. */
    val manualSensor: Boolean
    val nsRange: LongRange
    val isoRange: IntRange
    val aperture: Float
    /** 35mm-equivalent focal length; 0 if unknown. */
    val equivalent: Int
    val hasAf: Boolean
    val hasContinuousAf: Boolean
    /** The AF point can be chosen. */
    val afRegions: Boolean
    val manualFocus: Boolean
    val faces: Boolean
    val aeLock: Boolean
    val flash: Boolean
    val evStep: Double
    val evRange: IntRange
    val raw: Boolean
    val maxZoom: Float
    val aspects: List<Aspect>
    /** Shown in the setup menu. */
    val level: String

    fun supports(wb: Wb): Boolean
    fun supports(style: Style): Boolean
    /** Photo size for a quality setting, or null if the sensor offers nothing suitable. */
    fun photoSize(q: Quality, aspect: Aspect): Dim?
    /** Label of a manual focus [position], from 0 (infinity) to 1 (closest). */
    fun focusLabel(position: Float): String

    val speeds get() = if (manualSensor) Stops.speeds.filter { it.ns in nsRange } else emptyList()
    val isos get() = if (manualSensor) Stops.isos.filter { it in isoRange } else emptyList()
    fun aspectOr(wanted: Aspect) = if (wanted in aspects) wanted else aspects.first()

    val lensLabel: String
        get() = when {
            front -> Str.LENS_FRONT()
            equivalent > 0 -> "$equivalent mm"
            else -> Str.LENS_REAR()
        }
}

/** Autofocus state as shown by the AF frame. */
enum class AfUi { IDLE, SEARCHING, OK, FAIL, SERVO }

/** Snapshot of the settings, handed to the camera. */
data class CamParams(
    /** true: the phone's auto exposure; false: [ns]/[iso] are imposed. */
    val autoExposure: Boolean = true,
    val ns: Long = 10_000_000, val iso: Int = 100,
    val previewNs: Long = 10_000_000, val previewIso: Int = 100,
    /** Exposure compensation, in 1/3 stops. */
    val ev: Int = 0, val aeLock: Boolean = false,
    val wb: Wb = Wb.AUTO, val kelvin: Int = 5200, val style: Style = Style.STANDARD,
    val afOp: AfOp = AfOp.ONE_SHOT,
    /** Manual focus, from 0 (infinity) to 1 (closest). */
    val focus: Float = 0f,
    /** AF point in screen coordinates 0..1, or null to let the camera choose. */
    val afU: Float? = null, val afV: Float = 0.5f, val metering: Metering = Metering.EVALUATIVE,
    val flash: Flash = Flash.OFF, val zoom: Float = 1f, val loupe: Boolean = false, val faces: Boolean = false,
)

/** Values reported along with the preview. */
class FrameInfo(
    val ns: Long?, val iso: Int?, val aperture: Float?,
    /** Faces in screen coordinates 0..1. */
    val faces: List<RectF>,
)

/** Small copy of the live view. [degrees] is the clockwise rotation of the screen since the pixels' own orientation. */
class PreviewFrame(val pixels: IntArray, val width: Int, val height: Int, val degrees: Int)

class SavedPhoto(val name: String, /** Decodes the photo, off the main thread. */ val decode: (maxSide: Int) -> Image?)

/** The phone's camera. Commands may be sent at any time; they are ignored while it is closed. */
interface CameraDriver {
    /** Every callback runs on the main thread. */
    interface Listener {
        fun onSessionReady()
        fun onFrame(info: FrameInfo)
        fun onAf(state: AfUi)
        fun onExposureStart()
        /** A shot is finished on the sensor side; [idle] tells that no other one is in progress. */
        fun onCaptureDone(idle: Boolean)
        fun onSaved(photo: SavedPhoto)
        fun onBuffer(free: Int)
        fun onCameraError(message: String)
        /** The camera no longer responds and must be reopened. */
        fun onCameraLost(message: String)
    }

    var listener: Listener?
    /** Gives the number of the next photo. */
    var nextNumber: () -> Int

    /** Usable modules, rear ones first. */
    fun cameras(): List<CameraCaps>
    /** Returns false if the live view is not on screen yet; the caller tries again later. */
    fun open(caps: CameraCaps, photo: Dim, quality: Quality, params: CamParams): Boolean
    fun close()
    fun update(p: CamParams)
    /** Half-press: focuses and holds. */
    fun halfPress()
    /** Full press: fires as soon as focus is done, and again until released when [continuous]. */
    fun fullPress(continuous: Boolean)
    fun release()
    /** Shots that can be queued for a quality setting. */
    fun buffer(quality: Quality): Int
    /** Follows the phone when it is flipped; called several times a second. */
    fun followRotation()
    /** Copies the live view, [size] pixels on its long side, or null if there is none. */
    fun grab(size: Int): PreviewFrame?
    /** Whether [frame] still matches the way the screen is turned. */
    fun isCurrent(frame: PreviewFrame): Boolean
}

// ------------------------------------------------------------------ photos

class Photo(val id: String, val name: String, val takenMs: Long, val size: Long, val hasRaw: Boolean)

/** EXIF data shown on the playback screen. */
class PhotoInfo(
    val speed: String?, val aperture: String?, val iso: String?, val ev: String?, val focal: String?,
    val width: Int, val height: Int,
)

/** The app's photos. Everything but [delete] and [share] is called off the main thread. */
interface PhotoLibrary {
    /** Oldest first. */
    fun list(): List<Photo>
    fun decode(p: Photo, maxSide: Int): Image?
    fun info(p: Photo): PhotoInfo?
    /** 64-bin luminance histogram. */
    fun histogram(p: Photo): IntArray
    /** Next free number after [last]. */
    fun nextFree(last: Int): Int
    /** Estimated number of remaining shots. */
    fun remaining(size: Dim, raw: Boolean): Int
    /** Deletes the photo and its RAW file, if any, then tells whether the system allowed it. */
    fun delete(p: Photo, done: (Boolean) -> Unit)
    fun share(p: Photo)
}

/** "F1.8", or "F--" when unknown. */
fun apertureLabel(f: Float): String {
    if (f <= 0) return "F--"
    val tenths = kotlin.math.round(abs(f) * 10).toInt()
    return if (tenths % 10 == 0) "F${tenths / 10}" else "F${tenths / 10}.${tenths % 10}"
}
