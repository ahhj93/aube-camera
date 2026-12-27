package app.aube.camera.ui

import app.aube.camera.Str
import app.aube.camera.ShootMode

/** Mode guide: what the camera shows when the mode dial is turned. */
class ModeView(private val available: (ShootMode) -> Boolean, private val choose: (ShootMode) -> Unit) : LcdView() {
    var selected = ShootMode.P
        set(v) { field = v; invalidate() }

    private val r = RectF()

    fun move(delta: Int) {
        val all = ShootMode.entries
        selected = all[(selected.ordinal + delta).coerceIn(all.indices)]
    }

    fun confirm() = choose(selected)

    override fun render(c: Canvas) {
        c.rect(0f, 0f, w, h, 0f, Gradient.Linear(0f, 0f, 0f, h, intArrayOf(Color.rgb(30, 30, 33), Color.rgb(8, 8, 9))))
        val ok = available(selected)
        r.set(26 * u, 40 * u, 130 * u, 144 * u)
        g.frame(c, r, if (ok) C.WHITE else C.DIM, 2.4f * u, 10 * u)
        g.text(c, selected.label, r.centerX(), r.centerY(), 56 * u, if (ok) C.WHITE else C.DIM, bold = true)
        val x = 152 * u
        g.text(c, selected.title(), x, 56 * u, 24 * u, if (ok) C.WHITE else C.GREY, Align.LEFT, bold = true, maxW = w - x - 16 * u)
        selected.help().split('\n').forEachIndexed { i, l ->
            g.text(c, l, x, (90 + i * 21) * u, 15.5f * u, C.GREY, Align.LEFT, maxW = w - x - 16 * u)
        }
        if (!ok) g.text(c, Str.MODE_UNAVAILABLE_HELP(), x, 142 * u, 14 * u, C.ORANGE, Align.LEFT, maxW = w - x - 16 * u)

        val all = ShootMode.entries
        val cw = (w - 40 * u) / all.size
        all.forEachIndexed { i, m ->
            val cx = 20 * u + cw * i
            r.set(cx + 5 * u, 200 * u, cx + cw - 5 * u, 268 * u)
            g.box(c, r, if (m == selected) Color.rgb(58, 42, 26) else Color.rgb(40, 40, 44), 6 * u)
            if (m == selected) g.frame(c, r, C.ORANGE, 2.6f * u, 6 * u)
            g.text(c, m.label, r.centerX(), r.centerY(), 30 * u, if (available(m)) C.WHITE else C.DIM, bold = true)
            hit(r) { if (m == selected) confirm() else selected = m }
        }
        r.set(w - 112 * u, 306 * u, w - 20 * u, 338 * u)
        g.box(c, r, Color.rgb(54, 54, 58), 5 * u)
        g.box(c, r.left + 8 * u, r.top + 8 * u, r.left + 40 * u, r.bottom - 8 * u, C.WHITE, 3 * u)
        g.text(c, "SET", r.left + 24 * u, r.centerY(), 13 * u, Color.BLACK, bold = true)
        g.text(c, Str.OK(), r.right - 26 * u, r.centerY(), 17 * u, bold = true)
        hit(r) { confirm() }
        g.text(c, Str.MODE_HINT(), 26 * u, 322 * u, 13 * u, C.GREY, Align.LEFT)
    }

    override fun touch(e: Touch) {
        if (e.type == Touch.Type.UP) tap(e.x, e.y)
    }
}
