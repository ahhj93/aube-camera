package app.aube.camera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import app.aube.camera.AfUi
import app.aube.camera.Grid
import app.aube.camera.Param
import app.aube.camera.Setting
import app.aube.camera.ShootMode
import app.aube.camera.Wb
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Tout ce que montre la visée. Rempli par l'activité, dessiné par [HudView]. */
class HudState {
    var mode = ShootMode.P
    var remaining = 0
    var buffer = 0
    var battery = 100
    var charging = false

    var speed = "--"
    var speedAuto = true
    var aperture = "F--"
    var iso = "--"
    var isoAuto = true
    /** Valeur calculée hors des capacités du capteur : elle clignote. */
    var outOfRange = false
    var ev = 0f
    var aeLock = false

    var info = 0
    var selected: Param? = null
    var ruler: List<String> = emptyList()
    var rulerIndex = 0
    var rulerTight = false

    var af = AfUi.IDLE
    /** Cadres en coordonnées image 0..1. */
    var frames: List<RectF> = emptyList()
    var wholeFrame = false
    var manualFocus = false
    var focusLabel = ""

    var zoom = 1f
    var loupe = false
    var histogram: Array<IntArray>? = null
    var rgb = false
    var peaking: Bitmap? = null
    var level = false
    var roll = 0f
    var pitch = 0f
    var grid = Grid.OFF

    var left: List<Setting> = emptyList()
    var right: List<Setting> = emptyList()
    var touchShutter: Setting? = null
    /** Réglage actif de l'écran Q, ou -1. */
    var quick = -1
    var wb = Wb.AUTO
    var kelvin = 5200
    var kelvinActive = false

    var message: String? = null
    var countdown = 0
    var shooting = false
    var review: Bitmap? = null
    var reviewName = ""
    val items get() = left + right
}

@SuppressLint("ViewConstructor")
class HudView(ctx: Context, val s: HudState, private val listener: Listener) : LcdView(ctx) {
    interface Listener {
        fun onImageTap(x: Float, y: Float)
        fun onZoom(factor: Float)
        fun onSelectParam(p: Param)
        fun onRuler(steps: Int)
        fun onQuickOpen(index: Int)
        fun onQuickOption(option: Int)
        fun onQuickClose()
        fun onKelvin(kelvin: Int)
        fun onTouchShutterToggle()
        fun onLoupe()
        fun onReviewDismiss()
        fun onUnavailable(reason: String)
    }

    /** Emplacement de l'image dans l'écran. */
    val image = RectF()
    private val r = RectF()
    private val path = Path()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val barH get() = 40 * u
    private val stripTop get() = h - 96 * u

    override fun render(c: Canvas) {
        s.review?.let { drawReview(c, it); return }
        if (s.shooting) { c.drawColor(Color.BLACK); return }
        s.peaking?.let { c.drawBitmap(it, null, image, bmpPaint) }
        if (s.quick < 0) {
            drawGrid(c)
            if (s.info == 1 && s.level) drawLevel(c)
            drawFocus(c)
        }
        if (s.quick >= 0) {
            g.box(c, 0f, 0f, w, h, Color.argb(110, 0, 0, 0))
            hit(0f, 0f, w, stripTop) { listener.onQuickClose() }
        }
        if (s.info < 3 || s.quick >= 0) drawTop(c)
        if (s.info < 2 || s.quick >= 0) drawColumns(c)
        if (s.quick >= 0) drawStrip(c)
        else {
            if (s.info == 1) drawHistogram(c)
            if (s.info < 3 || s.selected != null) drawBar(c)
            if (s.selected != null) drawRuler(c)
        }
        if (s.countdown > 0) {
            c.drawCircle(w / 2, h / 2, 54 * u, g.fill.apply { shader = null; color = Color.argb(130, 0, 0, 0) })
            g.text(c, "${s.countdown}", w / 2, h / 2, 74 * u, C.ORANGE, bold = true)
        }
        s.message?.let { drawMessage(c, it) }
    }

    // ------------------------------------------------------------------ image

    private fun drawGrid(c: Canvas) {
        val (nx, ny) = when (s.grid) { Grid.OFF -> return; Grid.G6X4 -> 6 to 4; else -> 3 to 3 }
        val col = Color.argb(130, 255, 255, 255)
        for (i in 1 until nx) { val x = image.left + image.width() * i / nx; g.line(c, x, image.top, x, image.bottom, col, 0.8f * u) }
        for (i in 1 until ny) { val y = image.top + image.height() * i / ny; g.line(c, image.left, y, image.right, y, col, 0.8f * u) }
        if (s.grid == Grid.DIAG) {
            g.line(c, image.left, image.top, image.right, image.bottom, col, 0.8f * u)
            g.line(c, image.left, image.bottom, image.right, image.top, col, 0.8f * u)
        }
    }

    private fun drawFocus(c: Canvas) {
        val color = when (s.af) {
            AfUi.OK -> C.GREEN
            AfUi.FAIL -> C.ORANGE
            AfUi.SERVO -> C.BLUE
            else -> C.WHITE
        }
        if (s.wholeFrame) {
            if (s.af == AfUi.IDLE) return
            r.set(image); r.inset(image.width() * 0.22f, image.height() * 0.2f)
            corners(c, r, 18 * u, color)
            return
        }
        for (f in s.frames) {
            r.set(image.left + f.left * image.width(), image.top + f.top * image.height(),
                image.left + f.right * image.width(), image.top + f.bottom * image.height())
            g.frame(c, r, Color.argb(120, 0, 0, 0), 3.2f * u)
            g.frame(c, r, color, 1.6f * u)
        }
    }

    private fun corners(c: Canvas, r: RectF, len: Float, color: Int) {
        for (sx in intArrayOf(0, 1)) for (sy in intArrayOf(0, 1)) {
            val x = if (sx == 0) r.left else r.right
            val y = if (sy == 0) r.top else r.bottom
            g.line(c, x, y, x + if (sx == 0) len else -len, y, color, 2 * u)
            g.line(c, x, y, x, y + if (sy == 0) len else -len, color, 2 * u)
        }
    }

    /** Niveau électronique : la barre suit l'horizon et devient verte à moins d'un degré. */
    private fun drawLevel(c: Canvas) {
        val cx = image.centerX(); val cy = image.centerY()
        val off = (s.roll + 405f) % 90f - 45f // écart au quart de tour le plus proche : vaut aussi en cadrage vertical
        val ok = abs(off) < 1f
        val okPitch = abs(s.pitch) < 1f
        val half = 62 * u
        g.line(c, cx - half - 26 * u, cy, cx - half - 6 * u, cy, C.WHITE, 2 * u)
        g.line(c, cx + half + 6 * u, cy, cx + half + 26 * u, cy, C.WHITE, 2 * u)
        val dy = (s.pitch.coerceIn(-15f, 15f)) * 2.4f * u
        c.save()
        c.rotate(s.roll, cx, cy)
        g.line(c, cx - half, cy, cx - 14 * u, cy, if (ok) C.GREEN else C.RED, 2.6f * u)
        g.line(c, cx + 14 * u, cy, cx + half, cy, if (ok) C.GREEN else C.RED, 2.6f * u)
        if (!okPitch) g.line(c, cx - 26 * u, cy + dy, cx + 26 * u, cy + dy, C.RED, 1.6f * u)
        c.restore()
        c.drawCircle(cx, cy, 2.4f * u, g.fill.apply { shader = null; this.color = if (ok && okPitch) C.GREEN else C.WHITE })
    }

    // ------------------------------------------------------------------ informations

    private fun drawTop(c: Canvas) {
        val y = 20 * u
        r.set(8 * u, 6 * u, 46 * u, 34 * u)
        g.box(c, r, C.GLASS, 3 * u)
        g.frame(c, r, C.WHITE, 1.4f * u, 3 * u)
        g.text(c, s.mode.label, r.centerX(), y, 19 * u, bold = true)
        g.box(c, 52 * u, 8 * u, (if (s.zoom > 1.01f) 206 else 164) * u, 32 * u, C.GLASS, 3 * u)
        g.text(c, "[ ${if (s.remaining > 9999) 9999 else s.remaining} ]", 88 * u, y, 15 * u, shadow = true)
        Icons.draw(c, Ic.BURST, 130 * u, y, 15 * u, C.WHITE)
        g.text(c, "${s.buffer}", 149 * u, y, 15 * u, shadow = true)
        if (s.zoom > 1.01f) g.text(c, "%.1f×".format(s.zoom), 184 * u, y, 15 * u, C.WHITE, bold = true, shadow = true)

        // Batterie
        val bx = w - 40 * u
        val low = s.battery <= 15
        g.box(c, bx - 7 * u, 8 * u, w - 6 * u, 32 * u, C.GLASS, 3 * u)
        r.set(bx, 13 * u, bx + 26 * u, 27 * u)
        g.frame(c, r, if (low) C.RED else C.WHITE, 1.4f * u, 2 * u)
        g.box(c, r.right + 1 * u, 17 * u, r.right + 3.5f * u, 23 * u, if (low) C.RED else C.WHITE, 1 * u)
        val bars = when { s.battery > 80 -> 4; s.battery > 50 -> 3; s.battery > 25 -> 2; else -> 1 }
        for (i in 0 until bars) {
            val x = bx + (2.6f + i * 5.4f) * u
            g.box(c, x, 15.6f * u, x + 4.4f * u, 24.4f * u, if (low) C.RED else if (s.charging) C.GREEN else C.WHITE, 0.6f * u)
        }
    }

    private fun drawColumns(c: Canvas) {
        val cw = 46 * u; val ch = 34 * u; val step = 39 * u
        var y = 42 * u
        s.left.forEachIndexed { i, st -> cell(c, 6 * u, y, cw, ch, st, i); y += step }
        y = 42 * u
        val rx = w - 6 * u - cw
        r.set(rx, y, rx + cw, y + ch)
        val open = s.quick >= 0
        g.box(c, r, if (open) C.ORANGE else C.GLASS, 4 * u)
        g.frame(c, r, if (open) C.ORANGE else C.GREY, 1 * u, 4 * u)
        g.text(c, if (open) "↩" else "Q", r.centerX(), r.centerY(), 20 * u, bold = true)
        hit(r) { if (s.quick >= 0) listener.onQuickClose() else listener.onQuickOpen(-1) }
        y += step
        s.right.forEachIndexed { i, st -> cell(c, rx, y, cw, ch, st, s.left.size + i); y += step }

        if (s.quick >= 0) return
        val by = h - barH - 44 * u - if (s.selected != null) 50 * u else 0f
        s.touchShutter?.takeIf { s.selected == null }?.let { t ->
            r.set(6 * u, by, 6 * u + cw, by + ch)
            g.box(c, r, C.GLASS, 4 * u)
            Icons.draw(c, t.current?.icon ?: Ic.TOUCH, r.centerX(), r.centerY(), 24 * u, if (t.get() == 1) C.WHITE else C.GREY)
            hit(r) { listener.onTouchShutterToggle() }
        }
        if (s.manualFocus) {
            r.set(6 * u + cw + 6 * u, by, 6 * u + cw + 72 * u, by + ch)
            g.box(c, r, C.GLASS, 4 * u)
            g.text(c, "MF ${s.focusLabel}", r.centerX(), r.centerY(), 14 * u, if (s.selected == Param.FOCUS) C.ORANGE else C.WHITE, bold = true, maxW = 60 * u)
            hit(r) { listener.onSelectParam(Param.FOCUS) }
        }
        if (s.selected == null || s.selected == Param.FOCUS) {
            val lx = if (s.selected == null) rx else rx - cw - 6 * u // la réglette repousse la loupe hors de la colonne
            r.set(lx, by, lx + cw, by + ch)
            g.box(c, r, if (s.loupe) C.ORANGE else C.GLASS, 4 * u)
            Icons.draw(c, Ic.LOUPE, r.centerX(), r.centerY(), 21 * u, C.WHITE)
            hit(r) { listener.onLoupe() }
        }
    }

    private fun cell(c: Canvas, x: Float, y: Float, cw: Float, ch: Float, st: Setting, index: Int) {
        r.set(x, y, x + cw, y + ch)
        val active = s.quick == index
        val blocked = st.blocked()
        // En A+, comme sur un vrai boîtier, on masque ce qui n'est pas réglable.
        if (blocked != null && s.mode == ShootMode.AUTO && !active) return
        g.box(c, r, C.GLASS, 4 * u)
        if (active) g.frame(c, r, C.ORANGE, 2.4f * u, 4 * u)
        drawOption(c, st, r, if (blocked != null) C.DIM else C.WHITE)
        hit(r) { if (blocked != null) listener.onUnavailable(blocked) else listener.onQuickOpen(index) }
    }

    private fun drawOption(c: Canvas, st: Setting, r: RectF, color: Int) {
        val o = st.current ?: return
        val icon = o.icon
        if (icon == Ic.FLIP) {
            Icons.draw(c, icon, r.centerX(), r.centerY() - 5 * u, 17 * u, color)
            g.text(c, o.short, r.centerX(), r.bottom - 7 * u, 10 * u, color, maxW = r.width() - 6 * u)
        } else if (icon != null) Icons.draw(c, icon, r.centerX(), r.centerY(), 25 * u, color)
        else {
            val label = if (st === s.right.firstOrNull() && s.wb == Wb.KELVIN) "K\n${s.kelvin}" else o.short
            lines(c, label, r, color, 15 * u)
        }
    }

    private fun lines(c: Canvas, s: String, r: RectF, color: Int, size: Float) {
        val l = s.split('\n')
        val sz = if (l.size > 1) size * 0.82f else size
        l.forEachIndexed { i, t ->
            g.text(c, t, r.centerX(), r.centerY() + (i - (l.size - 1) / 2f) * sz * 1.05f, sz, color, bold = true, maxW = r.width() - 6 * u)
        }
    }

    private fun drawHistogram(c: Canvas) {
        val hist = s.histogram ?: return
        val hw = 112 * u; val hh = 58 * u
        val x = w - 60 * u - hw
        val y = 42 * u
        g.box(c, x, y, x + hw, y + hh, Color.argb(150, 0, 0, 0))
        val curves = if (s.rgb) listOf(1 to Color.argb(150, 255, 60, 60), 2 to Color.argb(150, 60, 230, 90), 3 to Color.argb(150, 80, 130, 255))
        else listOf(0 to Color.argb(225, 235, 235, 235))
        for ((i, color) in curves) histogram(c, hist[i], x, y, hw, hh, color)
        for (i in 1..3) g.line(c, x + hw * i / 4, y, x + hw * i / 4, y + hh, Color.argb(70, 255, 255, 255), 0.7f * u)
        r.set(x, y, x + hw, y + hh)
        g.frame(c, r, C.GREY, 0.8f * u)
    }

    private fun histogram(c: Canvas, v: IntArray, x: Float, y: Float, hw: Float, hh: Float, color: Int) {
        // On écrête les pics isolés pour garder le reste de la courbe lisible.
        val top = max(1, v.sortedArray()[v.size - 3])
        path.rewind()
        path.moveTo(x, y + hh)
        for (i in v.indices) path.lineTo(x + hw * i / (v.size - 1), y + hh - hh * 0.92f * min(1f, v[i].toFloat() / top))
        path.lineTo(x + hw, y + hh)
        path.close()
        c.drawPath(path, g.fill.apply { shader = null; this.color = color })
    }

    // ------------------------------------------------------------------ barre d'exposition

    private fun drawBar(c: Canvas) {
        val top = h - barH
        val cy = top + barH / 2
        g.box(c, 0f, top, w, h, Color.argb(165, 0, 0, 0))
        val editable = s.mode != ShootMode.AUTO
        val blink = s.outOfRange && System.currentTimeMillis() / 400 % 2 == 0L
        val bigger = 23 * u

        if (s.aeLock) g.text(c, "✱", 12 * u, cy, 18 * u, C.WHITE, bold = true)
        param(c, Param.SPEED, w * 0.035f, w * 0.225f, top)
        if (!(blink && s.speedAuto && !s.isoAuto)) g.text(c, s.speed, w * 0.13f, cy, bigger, tint(Param.SPEED), bold = true, maxW = w * 0.17f)
        if (s.speedAuto && editable && s.mode == ShootMode.FV) g.text(c, "AUTO", w * 0.13f, h - 5 * u, 8 * u, C.GREY)
        hit(0f, top, w * 0.23f, h) { listener.onSelectParam(Param.SPEED) }

        g.text(c, s.aperture, w * 0.29f, cy, bigger, C.WHITE, bold = true, maxW = w * 0.11f)

        param(c, Param.EV, w * 0.36f, w * 0.74f, top)
        drawScale(c, w * 0.385f, w * 0.715f, cy)
        hit(w * 0.35f, top, w * 0.75f, h) { listener.onSelectParam(Param.EV) }

        param(c, Param.ISO, w * 0.76f, w * 0.985f, top)
        g.text(c, "ISO", w * 0.80f, cy + 3 * u, 12 * u, tint(Param.ISO), bold = true)
        if (!(blink && s.isoAuto && !s.speedAuto)) g.text(c, s.iso, w * 0.905f, cy, bigger, tint(Param.ISO), bold = true, maxW = w * 0.14f)
        if (s.isoAuto && editable) g.text(c, "AUTO", w * 0.80f, cy - 9 * u, 8 * u, C.GREY)
        hit(w * 0.76f, top, w, h) { listener.onSelectParam(Param.ISO) }
    }

    private fun tint(p: Param) = if (s.selected == p) C.ORANGE else C.WHITE

    private fun param(c: Canvas, p: Param, l: Float, ri: Float, top: Float) {
        if (s.selected != p) return
        r.set(l, top + 4 * u, ri, h - 4 * u)
        g.frame(c, r, C.ORANGE, 1.6f * u, 4 * u)
    }

    /** Échelle « -3..2..1..0..1..2..3+ » et son repère. */
    private fun drawScale(c: Canvas, l: Float, ri: Float, cy: Float) {
        val mid = (l + ri) / 2
        val unit = (ri - l) / 2 / 3.35f
        val color = tint(Param.EV)
        for (i in -9..9) {
            val x = mid + unit * i / 3
            if (i % 3 == 0) {
                if (i == 0) g.triangle(c, x, cy - 9 * u, 7 * u, 90f, color)
                else g.text(c, "${abs(i / 3)}", x, cy - 8 * u, 12 * u, color, bold = true)
                g.line(c, x, cy + 0.5f * u, x, cy + 5 * u, color, 1.6f * u)
            } else g.line(c, x, cy + 2.5f * u, x, cy + 5 * u, color, 1.2f * u)
        }
        g.text(c, "−", l, cy - 8 * u, 13 * u, color, bold = true)
        g.text(c, "+", ri, cy - 8 * u, 13 * u, color, bold = true)
        val over = abs(s.ev) > 3.05f
        val x = mid + unit * s.ev.coerceIn(-3.2f, 3.2f)
        if (over) g.triangle(c, x, cy + 12 * u, 9 * u, if (s.ev > 0) 0f else 180f, C.WHITE)
        else g.box(c, x - 1.6f * u, cy + 7 * u, x + 1.6f * u, cy + 16 * u, C.WHITE, 0.8f * u)
    }

    private fun drawRuler(c: Canvas) {
        val bottom = h - barH
        val top = bottom - 46 * u
        val cy = (top + bottom) / 2
        g.box(c, 0f, top, w, bottom, Color.argb(200, 12, 12, 14))
        g.line(c, 0f, top, w, top, C.LINE, 1 * u)
        val gap = rulerGap()
        for (i in s.ruler.indices) {
            val x = w / 2 + (i - s.rulerIndex) * gap - rulerDrag
            if (x < -40 * u || x > w + 40 * u) continue
            val on = i == s.rulerIndex
            if (s.rulerTight) {
                g.line(c, x, bottom - 6 * u, x, bottom - (if (s.ruler[i].isEmpty()) 12 else 17) * u, if (on) C.ORANGE else C.GREY, 1.4f * u)
                if (s.ruler[i].isNotEmpty()) g.text(c, s.ruler[i], x, top + 15 * u, 13 * u, C.WHITE)
            } else {
                g.text(c, s.ruler[i], x, cy, (if (on) 21 else 16) * u, if (on) C.ORANGE else C.WHITE, bold = on, maxW = gap - 6 * u)
            }
        }
        if (s.rulerTight) g.triangle(c, w / 2, bottom - 3 * u, 7 * u, 270f, C.ORANGE)
        else {
            r.set(w / 2 - gap / 2, top + 5 * u, w / 2 + gap / 2, bottom - 5 * u)
            g.frame(c, r, C.ORANGE, 1.8f * u, 4 * u)
        }
        g.box(c, 0f, top, 34 * u, bottom, Color.argb(210, 12, 12, 14))
        g.box(c, w - 34 * u, top, w, bottom, Color.argb(210, 12, 12, 14))
        g.triangle(c, 17 * u, cy, 11 * u, 180f, C.ORANGE)
        g.triangle(c, w - 17 * u, cy, 11 * u, 0f, C.ORANGE)
        hit(0f, top, w * 0.42f, bottom) { listener.onRuler(-1) }
        hit(w * 0.58f, top, w, bottom) { listener.onRuler(1) }
        hit(w * 0.42f, top, w * 0.58f, bottom) { s.selected?.let { listener.onSelectParam(it) } }
        rulerTop = top; rulerBottom = bottom
    }

    private fun rulerGap() = (if (s.rulerTight) 12 else 62) * u

    // ------------------------------------------------------------------ écran Q

    private fun drawStrip(c: Canvas) {
        val st = s.items.getOrNull(s.quick) ?: return
        val top = stripTop
        g.box(c, 0f, top, w, h, Color.argb(225, 16, 16, 18))
        g.line(c, 0f, top, w, top, C.ORANGE, 1.4f * u)
        val blocked = st.blocked()
        g.text(c, st.title, 14 * u, top + 16 * u, 13 * u, C.GREY, Paint.Align.LEFT)
        val titleW = g.width(st.title, 13 * u)
        val opts = st.options()
        val sel = st.get()
        g.text(c, blocked ?: opts.getOrNull(sel)?.label.orEmpty(), 26 * u + titleW, top + 16 * u, 15 * u,
            if (blocked != null) C.DIM else C.WHITE, Paint.Align.LEFT, bold = true, maxW = w - titleW - 40 * u)
        if (blocked != null) return
        val slider = s.kelvinActive
        val area = if (slider) w * 0.62f else w
        val cw = min(64 * u, (area - 20 * u) / opts.size)
        val ch = 44 * u
        var x = if (slider) 10 * u else (w - cw * opts.size) / 2
        val y = top + 38 * u
        opts.forEachIndexed { i, o ->
            r.set(x + 2 * u, y, x + cw - 2 * u, y + ch)
            g.box(c, r, if (i == sel) Color.rgb(58, 42, 26) else Color.rgb(38, 38, 42), 4 * u)
            if (i == sel) g.frame(c, r, C.ORANGE, 2.2f * u, 4 * u)
            val color = if (!o.enabled) C.DIM else C.WHITE
            if (o.icon != null && o.icon != Ic.FLIP) Icons.draw(c, o.icon, r.centerX(), r.centerY(), min(28 * u, cw * 0.62f), color)
            else lines(c, o.short, r, color, 15 * u)
            hit(x, y - 4 * u, x + cw, h) {
                if (o.enabled) listener.onQuickOption(i) else listener.onUnavailable("${o.label.substringBefore(" — ").substringBefore(" : ")} : non pris en charge par ce capteur")
            }
            x += cw
        }
        kelvinL = 0f; kelvinR = 0f
        if (slider) {
            kelvinL = area + 22 * u; kelvinR = w - 24 * u
            val sy = y + 30 * u
            val t = (s.kelvin - 2500) / 7500f
            val kx = kelvinL + (kelvinR - kelvinL) * t
            for (i in 0 until 40) {
                val f = i / 40f
                // Du bleu au doré : effet du réglage sur l'image.
                g.box(c, kelvinL + (kelvinR - kelvinL) * f, sy - 3 * u, kelvinL + (kelvinR - kelvinL) * (f + 0.026f), sy + 3 * u,
                    Color.rgb((90 + 165 * f).toInt(), (150 + 30 * f).toInt(), (255 - 175 * f).toInt()))
            }
            c.drawCircle(kx, sy, 8 * u, g.fill.apply { shader = null; color = C.WHITE })
            g.text(c, "${s.kelvin} K", (kelvinL + kelvinR) / 2, y + 8 * u, 18 * u, C.ORANGE, bold = true)
        }
    }

    // ------------------------------------------------------------------ divers

    private fun drawMessage(c: Canvas, m: String) {
        val size = 15 * u
        val tw = min(g.width(m, size), w - 60 * u)
        val y = h * 0.62f
        r.set(w / 2 - tw / 2 - 16 * u, y - 16 * u, w / 2 + tw / 2 + 16 * u, y + 16 * u)
        g.box(c, r, Color.argb(215, 20, 20, 22), 4 * u)
        g.frame(c, r, C.GREY, 1 * u, 4 * u)
        g.text(c, m, w / 2, y, size, maxW = w - 60 * u)
    }

    private fun drawReview(c: Canvas, b: Bitmap) {
        c.drawColor(Color.BLACK)
        val k = min(w / b.width, h / b.height)
        r.set(w / 2 - b.width * k / 2, h / 2 - b.height * k / 2, w / 2 + b.width * k / 2, h / 2 + b.height * k / 2)
        c.drawBitmap(b, null, r, bmpPaint)
        g.text(c, s.reviewName, w - 12 * u, 18 * u, 15 * u, align = Paint.Align.RIGHT, shadow = true)
        hit(0f, 0f, w, h) { listener.onReviewDismiss() }
    }

    // ------------------------------------------------------------------ tactile

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var moved = false
    private var rulerTop = 0f
    private var rulerBottom = 0f
    private var rulerDrag = 0f
    private var onRuler = false
    private var onKelvin = false
    private var kelvinL = 0f
    private var kelvinR = 0f

    private val pinch = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { listener.onZoom(d.scaleFactor); moved = true; return true }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (s.quick < 0 && s.review == null) pinch.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; moved = false; rulerDrag = 0f
                onRuler = s.selected != null && s.quick < 0 && s.review == null && e.y in rulerTop..rulerBottom
                onKelvin = s.quick >= 0 && kelvinR > kelvinL && e.y > stripTop + 34 * u && e.x > kelvinL - 14 * u
                if (onKelvin) kelvin(e.x)
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.x - downX, e.y - downY) > 10 * u) moved = true
                if (onRuler) {
                    rulerDrag += lastX - e.x
                    val gap = rulerGap()
                    val steps = (rulerDrag / gap).let { if (abs(it) >= 0.5f) Math.round(it) else 0 }
                    if (steps != 0) { rulerDrag -= steps * gap; listener.onRuler(steps) }
                    invalidate()
                }
                if (onKelvin) kelvin(e.x)
                lastX = e.x
            }
            MotionEvent.ACTION_UP -> {
                rulerDrag = 0f
                if (!moved && !onKelvin && !tap(e.x, e.y) && image.contains(e.x, e.y)) {
                    listener.onImageTap((e.x - image.left) / image.width(), (e.y - image.top) / image.height())
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { rulerDrag = 0f; invalidate() }
        }
        return true
    }

    private fun kelvin(x: Float) {
        val t = ((x - kelvinL) / (kelvinR - kelvinL)).coerceIn(0f, 1f)
        listener.onKelvin(2500 + Math.round(t * 75) * 100)
    }
}
