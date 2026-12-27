package app.aube.camera.ui

/** Base of the screens shown on the "LCD": touch areas are declared while drawing. */
abstract class LcdView : Panel() {
    private class Hit(val r: RectF, val action: () -> Unit)

    private val hits = ArrayList<Hit>()

    final override fun draw(c: Canvas) {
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
