package app.aube.camera.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View

/** Base of the screens shown on the "LCD": height-based unit, and touch areas declared while drawing. */
abstract class LcdView(ctx: Context) : View(ctx) {
    private class Hit(val r: RectF, val action: () -> Unit)

    protected val g = Gfx()
    protected var u = 1f
    protected val w get() = width.toFloat()
    protected val h get() = height.toFloat()
    private val hits = ArrayList<Hit>()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { u = h / 360f }

    final override fun onDraw(c: Canvas) {
        hits.clear()
        render(c)
    }

    protected abstract fun render(c: Canvas)

    protected fun hit(l: Float, t: Float, r: Float, b: Float, action: () -> Unit) { hits += Hit(RectF(l, t, r, b), action) }
    protected fun hit(r: RectF, action: () -> Unit) = hit(r.left, r.top, r.right, r.bottom, action)

    /** Runs the action of the most recent touched area (hence the topmost one). */
    protected fun tap(x: Float, y: Float): Boolean {
        val t = hits.lastOrNull { it.r.contains(x, y) } ?: return false
        t.action()
        return true
    }
}
