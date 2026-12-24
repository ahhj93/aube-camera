package app.aube.camera.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View

/** Base des écrans affichés sur le « LCD » : unité proportionnelle à la hauteur et zones tactiles nommées au dessin. */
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

    /** Exécute l'action de la zone touchée la plus récente (donc au-dessus). */
    protected fun tap(x: Float, y: Float): Boolean {
        val t = hits.lastOrNull { it.r.contains(x, y) } ?: return false
        t.action()
        return true
    }
}
