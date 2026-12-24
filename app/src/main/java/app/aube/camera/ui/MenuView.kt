package app.aube.camera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import app.aube.camera.R
import app.aube.camera.Row
import app.aube.camera.Tab
import kotlin.math.abs

/** Menus with colored tabs, driven by touch as well as by the dials. */
@SuppressLint("ViewConstructor")
class MenuView(ctx: Context, private val tabs: List<Tab>, private val close: () -> Unit) : LcdView(ctx) {
    private var tab = 0
    private var page = 0
    private var row = 0
    /** Open option list: highlighted index, or -1. */
    private var option = -1
    private var scroll = 0f
    private var confirm: Row.Action? = null
    private var confirmYes = false
    private var note: String? = null
    private val r = RectF()

    private val rows get() = tabs[tab].pages[page]
    private val rowH get() = 38 * u
    private val top get() = 74 * u

    // ------------------------------------------------------------------ buttons

    fun turnMain(d: Int) {
        note = null
        when {
            confirm != null -> confirmYes = d > 0
            option >= 0 -> moveOption(d)
            else -> movePage(d)
        }
        invalidate()
    }

    fun turnQuick(d: Int) {
        note = null
        when {
            confirm != null -> confirmYes = d > 0
            option >= 0 -> moveOption(d)
            else -> row = (row + d).coerceIn(rows.indices)
        }
        invalidate()
    }

    fun key(b: Btn) {
        when (b) {
            Btn.UP -> turnQuick(-1)
            Btn.DOWN -> turnQuick(1)
            Btn.LEFT -> turnMain(-1)
            Btn.RIGHT -> turnMain(1)
            Btn.SET -> set()
            Btn.MENU -> back()
            else -> {}
        }
        invalidate()
    }

    /** Goes back one level; closes the menu from the main list. */
    fun back() {
        note = null
        when {
            confirm != null -> confirm = null
            option >= 0 -> option = -1
            else -> close()
        }
        invalidate()
    }

    private fun movePage(d: Int) {
        val flat = tabs.flatMapIndexed { t, tb -> tb.pages.indices.map { t to it } }
        val i = (flat.indexOf(tab to page) + d).mod(flat.size)
        tab = flat[i].first; page = flat[i].second; row = 0
    }

    private fun moveOption(d: Int) {
        val st = (rows[row] as Row.Choice).setting
        val o = st.options()
        var i = option
        repeat(abs(d)) {
            var j = i + if (d > 0) 1 else -1
            while (j in o.indices && !o[j].enabled) j += if (d > 0) 1 else -1
            if (j in o.indices) i = j
        }
        option = i
        reveal(o.size)
    }

    private fun set() {
        note = null
        confirm?.let { a -> confirm = null; if (confirmYes) a.run(); return }
        when (val x = rows[row]) {
            is Row.Choice -> {
                if (option >= 0) { val v = option; option = -1; x.setting.set(v) }
                else {
                    val why = x.setting.blocked()
                    if (why != null) note = why
                    else { option = x.setting.get().coerceAtLeast(0); scroll = 0f; reveal(x.setting.options().size) }
                }
            }
            is Row.Action -> if (x.confirm != null) { confirm = x; confirmYes = false } else x.run()
            is Row.Info -> {}
        }
    }

    /** Scrolls the list to keep the highlighted option visible. */
    private fun reveal(size: Int) {
        val visible = listHeight() / rowH
        scroll = scroll.coerceIn(option - visible + 1.4f, option.toFloat() - 0.4f)
        clampScroll(size)
    }

    private fun clampScroll(size: Int) { scroll = scroll.coerceIn(0f, (size - listHeight() / rowH).coerceAtLeast(0f)) }
    private fun listHeight() = h - 40 * u - 44 * u

    // ------------------------------------------------------------------ drawing

    override fun render(c: Canvas) {
        c.drawColor(Color.rgb(14, 14, 16))
        if (option >= 0) drawOptions(c) else drawRows(c)
        drawFooter(c)
        confirm?.let { drawConfirm(c, it) }
    }

    private fun drawRows(c: Canvas) {
        val t = tabs[tab]
        val tw = (w - 24 * u) / tabs.size
        tabs.forEachIndexed { i, tb ->
            val l = 12 * u + tw * i
            val on = i == tab
            r.set(l + 2 * u, 6 * u, l + tw - 2 * u, 40 * u)
            g.box(c, r, if (on) tb.color else Color.rgb(36, 36, 40), 4 * u)
            val col = if (on) C.WHITE else tb.color
            if (tb.icon != null) Icons.draw(c, tb.icon, r.centerX(), r.centerY(), 23 * u, col)
            else g.text(c, tb.short, r.centerX(), r.centerY(), 20 * u, col, bold = true)
            hit(l, 0f, l + tw, 44 * u) { note = null; tab = i; page = 0; row = 0; invalidate() }
        }
        g.line(c, 0f, 42 * u, w, 42 * u, t.color, 2 * u)
        // Page numbers
        t.pages.indices.forEach { i ->
            val x = 28 * u + i * 38 * u
            if (i == page) g.box(c, x - 13 * u, 48 * u, x + 13 * u, 68 * u, t.color, 3 * u)
            g.text(c, "${i + 1}", x, 58 * u, 15 * u, if (i == page) C.WHITE else C.GREY, bold = true)
            hit(x - 19 * u, 44 * u, x + 19 * u, 73 * u) { note = null; page = i; row = 0; invalidate() }
        }
        g.text(c, "${t.name} ${page + 1}", w - 16 * u, 58 * u, 13 * u, C.GREY, Paint.Align.RIGHT, bold = true)

        rows.forEachIndexed { i, x ->
            val y = top + i * rowH
            val blocked = (x as? Row.Choice)?.setting?.blocked() != null
            r.set(10 * u, y + 1 * u, w - 10 * u, y + rowH - 1 * u)
            if (i == row) { g.box(c, r, Color.rgb(44, 44, 49), 3 * u); g.frame(c, r, t.color, 2 * u, 3 * u) }
            else g.line(c, 14 * u, y + rowH, w - 14 * u, y + rowH, Color.rgb(34, 34, 38), 1 * u)
            val cy = y + rowH / 2
            g.text(c, x.title, 22 * u, cy, 17 * u, if (blocked) C.DIM else C.WHITE, Paint.Align.LEFT, maxW = w * 0.5f)
            val value = when (x) {
                is Row.Choice -> x.setting.current?.label.orEmpty()
                is Row.Info -> x.value()
                is Row.Action -> ""
            }
            g.text(c, value, w - 22 * u, cy, 16 * u, if (blocked) C.DIM else C.WHITE, Paint.Align.RIGHT, bold = true, maxW = w * 0.42f)
            hit(r) { row = i; set(); invalidate() }
        }
    }

    private fun drawOptions(c: Canvas) {
        val st = (rows[row] as Row.Choice).setting
        val color = tabs[tab].color
        val list = st.options()
        clampScroll(list.size)
        val head = 40 * u
        c.save()
        c.clipRect(0f, head, w, h - 40 * u)
        val now = st.get()
        list.forEachIndexed { i, o ->
            val y = head + 4 * u + (i - scroll) * rowH
            if (y > h - 40 * u || y + rowH < head) return@forEachIndexed
            r.set(24 * u, y + 1 * u, w - 30 * u, y + rowH - 1 * u)
            if (i == option) { g.box(c, r, Color.rgb(44, 44, 49), 3 * u); g.frame(c, r, C.ORANGE, 2 * u, 3 * u) }
            val col = if (o.enabled) C.WHITE else C.DIM
            val cy = r.centerY()
            if (i == now) g.triangle(c, 40 * u, cy, 11 * u, 0f, C.ORANGE)
            if (o.icon != null) Icons.draw(c, o.icon, 70 * u, cy, 23 * u, col)
            g.text(c, o.label, if (o.icon != null) 94 * u else 58 * u, cy, 17 * u, col, Paint.Align.LEFT, bold = i == option, maxW = w - 150 * u)
            hit(r.left, maxOf(r.top, head), r.right, minOf(r.bottom, h - 40 * u)) {
                if (o.enabled) { option = i; set() } else note = context.getString(R.string.unsupported)
                invalidate()
            }
        }
        c.restore()
        g.box(c, 0f, 0f, w, head, color)
        g.text(c, st.title, 18 * u, head / 2, 18 * u, align = Paint.Align.LEFT, bold = true)
        val visible = listHeight() / rowH
        if (list.size > visible) {
            val track = h - 40 * u - head - 8 * u
            val y0 = head + 4 * u + track * scroll / list.size
            g.box(c, w - 14 * u, head + 4 * u, w - 10 * u, head + 4 * u + track, Color.rgb(40, 40, 44), 2 * u)
            g.box(c, w - 14 * u, y0, w - 10 * u, y0 + track * visible / list.size, C.GREY, 2 * u)
        }
    }

    private fun drawFooter(c: Canvas) {
        val y = h - 18 * u
        g.box(c, 0f, h - 38 * u, w, h, Color.rgb(24, 24, 27))
        note?.let { g.text(c, it, 18 * u, y, 14 * u, C.ORANGE, Paint.Align.LEFT, maxW = w - 220 * u) }
        val set = option >= 0
        key(c, w - 98 * u, y, "SET", context.getString(if (set) R.string.ok else R.string.select)) { set(); invalidate() }
        key(c, w - 200 * u, y, "MENU", "↩") { back() }
    }

    private fun key(c: Canvas, x: Float, y: Float, name: String, label: String, action: () -> Unit) {
        r.set(x, y - 10 * u, x + 38 * u, y + 10 * u)
        g.box(c, r, C.WHITE, 3 * u)
        g.text(c, name, r.centerX(), y, 12 * u, Color.BLACK, bold = true)
        g.text(c, label, x + 44 * u, y, 14 * u, align = Paint.Align.LEFT)
        hit(x - 4 * u, h - 38 * u, x + 92 * u, h, action)
    }

    private fun drawConfirm(c: Canvas, a: Row.Action) {
        g.box(c, 0f, 0f, w, h, Color.argb(170, 0, 0, 0))
        hit(0f, 0f, w, h) {}
        r.set(w * 0.14f, h * 0.26f, w * 0.86f, h * 0.72f)
        g.box(c, r, Color.rgb(34, 34, 38), 6 * u)
        g.frame(c, r, C.GREY, 1 * u, 6 * u)
        g.text(c, a.title, w / 2, h * 0.36f, 18 * u, bold = true)
        g.text(c, a.confirm.orEmpty(), w / 2, h * 0.46f, 15 * u, C.GREY, maxW = w * 0.66f)
        for ((i, label) in listOf(context.getString(R.string.cancel), context.getString(R.string.ok)).withIndex()) {
            val on = confirmYes == (i == 1)
            val l = w * (if (i == 0) 0.2f else 0.52f)
            r.set(l, h * 0.55f, l + w * 0.28f, h * 0.66f)
            g.box(c, r, Color.rgb(52, 52, 57), 4 * u)
            if (on) g.frame(c, r, C.ORANGE, 2.4f * u, 4 * u)
            g.text(c, label, r.centerX(), r.centerY(), 17 * u, bold = true)
            hit(r) { confirmYes = i == 1; set(); invalidate() }
        }
    }

    // ------------------------------------------------------------------ touch

    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var moved = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastY = e.y; moved = false }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.y - downY) > 10 * u || abs(e.x - downX) > 10 * u) moved = true
                if (moved && option >= 0) { scroll += (lastY - e.y) / rowH; invalidate() }
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - downX
                if (!moved) tap(e.x, e.y)
                else if (option < 0 && confirm == null && abs(dx) > 60 * u) { movePage(if (dx < 0) 1 else -1); invalidate() }
            }
        }
        return true
    }
}
