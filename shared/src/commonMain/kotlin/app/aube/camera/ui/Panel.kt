package app.aube.camera.ui

import kotlin.math.hypot

class Pointer(val id: Int, val x: Float, val y: Float)

/** Touch event. [pointers] holds every finger, [index] the one that went down or up. */
class Touch(val type: Type, val pointers: List<Pointer>, val index: Int, val timeMs: Long) {
    enum class Type { DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP, CANCEL }

    val x get() = pointers[0].x
    val y get() = pointers[0].y
}

/** A part of the screen drawn and handled here, hosted by a native view on each platform. */
abstract class Panel {
    var w = 0f
        private set
    var h = 0f
        private set
    /** Every size is a multiple of this unit: 1/360 of the height. */
    protected var u = 1f
        private set
    protected val g = Gfx()

    /** Asks the native view for a redraw. */
    var invalidate: () -> Unit = {}

    fun resize(width: Float, height: Float) {
        w = width; h = height; u = height / 360f
        if (width > 0 && height > 0) onResize()
    }

    protected open fun onResize() {}
    abstract fun draw(c: Canvas)
    abstract fun touch(e: Touch)
}

/** Two-finger zoom. */
class Pinch(private val onEnd: () -> Unit = {}, private val onScale: (factor: Float, x: Float, y: Float) -> Unit) {
    private var span = 0f

    fun touch(e: Touch) {
        when (e.type) {
            Touch.Type.POINTER_DOWN, Touch.Type.MOVE -> if (e.pointers.size == 2) {
                val (a, b) = e.pointers
                val now = hypot(a.x - b.x, a.y - b.y)
                if (span > 0 && now > 0 && now != span && e.type == Touch.Type.MOVE) onScale(now / span, (a.x + b.x) / 2, (a.y + b.y) / 2)
                span = now
            }
            else -> if (span > 0) { span = 0f; onEnd() }
        }
    }
}
