package app.aube.camera.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

enum class Btn { MODE, MENU, INFO, SET, PLAY, TRASH, AE_LOCK, AF_ON, UP, DOWN, LEFT, RIGHT }

/** The grip: shutter button, dials and buttons, drawn in relief and usable without looking away from the image. */
class GripView(private val listener: Listener, newImage: (IntArray, Int, Int) -> Image) : Panel() {
    interface Listener {
        fun onShutterDown()
        /** [fire] is false if the finger slid off the shutter button (cancel). */
        fun onShutterUp(fire: Boolean)
        fun onMainDial(steps: Int)
        fun onQuickDial(steps: Int)
        fun onButton(b: Btn, down: Boolean)
    }

    var mode = "P"
        set(v) { if (field != v) { field = v; invalidate() } }
    var aeLocked = false
        set(v) { if (field != v) { field = v; invalidate() } }

    /** Grain of the rubber coating. */
    private val grain = Random(7).let { rnd ->
        newImage(IntArray(GRAIN * GRAIN) { val v = 22 + rnd.nextInt(12); Color.rgb(v, v, v + 2) }, GRAIN, GRAIN)
    }
    private val shutter = RectF()
    private val dial = RectF()
    private val modeDial = RectF()
    private val wheel = RectF()
    private val buttons = LinkedHashMap<Btn, RectF>()

    // Multi-touch tracking: one finger can hold the half-press while another turns a dial.
    private var shutterPointer = -1
    private var dialPointer = -1
    private var dialX = 0f
    private var dialLast = 0f
    private var dialPhase = 0f
    private var wheelPointer = -1
    private var wheelAngle = 0f
    private var wheelAcc = 0f
    private var wheelTurned = false
    private var wheelPhase = 0f
    private val held = HashMap<Int, Btn>()

    override fun onResize() {
        val cx = w / 2f
        val half = min(w / 2f, 100 * u)
        fun circle(r: RectF, x: Float, y: Float, rad: Float) = r.set(x - rad, y - rad, x + rad, y + rad)
        circle(modeDial, cx - half + 38 * u, 42 * u, 29 * u)
        circle(shutter, cx + half - 44 * u, 44 * u, 35 * u)
        dial.set(cx - half + 12 * u, 90 * u, cx + half - 12 * u, 120 * u)
        circle(wheel, cx, 238 * u, 62 * u)
        buttons.clear()
        fun button(b: Btn, x: Float, y: Float) { buttons[b] = RectF().also { circle(it, x, y, 15 * u) } }
        val dx = half - 28 * u
        button(Btn.AE_LOCK, cx - dx, 146 * u)
        button(Btn.AF_ON, cx, 146 * u)
        button(Btn.INFO, cx + dx, 146 * u)
        button(Btn.MENU, cx - dx, 330 * u)
        button(Btn.PLAY, cx, 330 * u)
        button(Btn.TRASH, cx + dx, 330 * u)
    }

    override fun draw(c: Canvas) {
        var y = 0f
        while (y < h) {
            var x = 0f
            while (x < w) { c.image(grain, x, y, x + GRAIN, y + GRAIN); x += GRAIN }
            y += GRAIN
        }
        c.rect(0f, 0f, w, h, 0f, Gradient.Linear(0f, 0f, w, 0f,
            intArrayOf(Color.argb(170, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(30, 255, 255, 255), Color.argb(120, 0, 0, 0)),
            floatArrayOf(0f, 0.18f, 0.7f, 1f)))
        drawModeDial(c)
        drawShutter(c)
        drawMainDial(c)
        drawWheel(c)
        for ((b, r) in buttons) drawButton(c, b, r)
    }

    private fun disc(c: Canvas, cx: Float, cy: Float, r: Float, top: Int, bottom: Int) {
        c.circle(cx, cy, r, Gradient.Linear(cx, cy - r, cx, cy + r, intArrayOf(top, bottom)))
    }

    private fun drawModeDial(c: Canvas) {
        val cx = modeDial.centerX(); val cy = modeDial.centerY(); val r = modeDial.width() / 2
        disc(c, cx, cy + 1.5f * u, r + 2 * u, Color.BLACK, Color.rgb(8, 8, 9))
        disc(c, cx, cy, r, Color.rgb(70, 70, 74), Color.rgb(24, 24, 26))
        for (i in 0 until 36) { // knurling
            val a = i * PI / 18
            g.line(c, cx + (r - 4 * u) * cos(a).toFloat(), cy + (r - 4 * u) * sin(a).toFloat(),
                cx + (r - 0.8f * u) * cos(a).toFloat(), cy + (r - 0.8f * u) * sin(a).toFloat(), Color.argb(170, 0, 0, 0), 1.4f * u)
        }
        disc(c, cx, cy, r - 6 * u, Color.rgb(30, 30, 32), Color.rgb(46, 46, 49))
        g.text(c, mode, cx, cy - 2 * u, 21 * u, C.WHITE, bold = true)
        g.text(c, "MODE", cx, cy + 14 * u, 7 * u, C.GREY)
    }

    private fun drawShutter(c: Canvas) {
        val cx = shutter.centerX(); val cy = shutter.centerY(); val r = shutter.width() / 2
        val down = shutterPointer >= 0
        disc(c, cx, cy + 1.5f * u, r + 2 * u, Color.BLACK, Color.rgb(10, 10, 11))
        disc(c, cx, cy, r, Color.rgb(96, 96, 100), Color.rgb(28, 28, 30))
        disc(c, cx, cy, r - 5 * u, Color.rgb(16, 16, 17), Color.rgb(52, 52, 55))
        val inner = r - (if (down) 9f else 7f) * u
        c.circle(cx, cy, inner, Gradient.Radial(cx - inner * 0.3f, cy - inner * 0.45f, inner * 1.5f,
            if (down) Color.rgb(96, 96, 100) else Color.rgb(142, 142, 147), Color.rgb(38, 38, 41)))
    }

    private fun drawMainDial(c: Canvas) {
        g.box(c, dial.left - 2 * u, dial.top - 2 * u, dial.right + 2 * u, dial.bottom + 3 * u, Color.rgb(6, 6, 7), 6 * u)
        c.rect(dial.left, dial.top, dial.right, dial.bottom, 5 * u, Gradient.Linear(dial.left, 0f, dial.right, 0f,
            intArrayOf(Color.rgb(16, 16, 17), Color.rgb(84, 84, 88), Color.rgb(16, 16, 17))))
        // Ridges of a cylinder seen from the front: they get closer towards the edges.
        val r = dial.width() / 2
        val count = 40
        for (i in 0 until count) {
            val a = (i + dialPhase) * 2 * PI / count
            if (cos(a) <= 0.05) continue
            val x = dial.centerX() + r * sin(a).toFloat() * 0.98f
            g.line(c, x, dial.top + 3 * u, x, dial.bottom - 3 * u, Color.argb(210, 0, 0, 0), (2.6f * cos(a).toFloat() + 0.4f) * u)
        }
    }

    private fun drawWheel(c: Canvas) {
        val cx = wheel.centerX(); val cy = wheel.centerY(); val r = wheel.width() / 2
        disc(c, cx, cy + 1.5f * u, r + 2.5f * u, Color.BLACK, Color.rgb(8, 8, 9))
        c.circle(cx, cy, r, Gradient.Sweep(cx, cy, intArrayOf(
            Color.rgb(38, 38, 40), Color.rgb(24, 24, 26), Color.rgb(40, 40, 43), Color.rgb(86, 86, 91), Color.rgb(38, 38, 40))))
        for (i in 0 until 48) {
            val a = (i * 7.5f + wheelPhase) * PI / 180
            g.line(c, cx + (r - 7 * u) * cos(a).toFloat(), cy + (r - 7 * u) * sin(a).toFloat(),
                cx + (r - 2 * u) * cos(a).toFloat(), cy + (r - 2 * u) * sin(a).toFloat(), Color.argb(150, 0, 0, 0), 1.6f * u)
        }
        disc(c, cx, cy, r - 9 * u, Color.rgb(30, 30, 32), Color.rgb(44, 44, 47))
        val d = r - 20 * u
        val pressed = held.values
        g.triangle(c, cx, cy - d, 7 * u, 270f, if (Btn.UP in pressed) C.ORANGE else C.GREY)
        g.triangle(c, cx, cy + d, 7 * u, 90f, if (Btn.DOWN in pressed) C.ORANGE else C.GREY)
        g.triangle(c, cx - d, cy, 7 * u, 180f, if (Btn.LEFT in pressed) C.ORANGE else C.GREY)
        g.triangle(c, cx + d, cy, 7 * u, 0f, if (Btn.RIGHT in pressed) C.ORANGE else C.GREY)
        val s = 25 * u
        disc(c, cx, cy + u, s + 1.5f * u, Color.BLACK, Color.rgb(12, 12, 13))
        val on = Btn.SET in pressed
        disc(c, cx, cy, s, if (on) Color.rgb(30, 30, 32) else Color.rgb(74, 74, 78), Color.rgb(32, 32, 34))
        g.text(c, "Q", cx, cy - 5 * u, 16 * u, C.WHITE, bold = true)
        g.text(c, "SET", cx, cy + 10 * u, 9 * u, C.WHITE, bold = true)
    }

    private fun drawButton(c: Canvas, b: Btn, r: RectF) {
        val cx = r.centerX(); val cy = r.centerY(); val rad = r.width() / 2
        val on = b in held.values
        disc(c, cx, cy + u, rad + 1.5f * u, Color.BLACK, Color.rgb(10, 10, 11))
        disc(c, cx, cy, rad, if (on) Color.rgb(28, 28, 30) else Color.rgb(68, 68, 72), Color.rgb(28, 28, 30))
        when (b) {
            Btn.PLAY -> Icons.draw(c, Ic.PLAY, cx, cy, 18 * u, C.BLUE)
            Btn.TRASH -> Icons.draw(c, Ic.TRASH, cx, cy, 17 * u, C.BLUE)
            Btn.AE_LOCK -> g.text(c, "✱", cx, cy, 16 * u, if (aeLocked) C.ORANGE else C.WHITE, bold = true)
            Btn.AF_ON -> g.text(c, "AF-ON", cx, cy, 9 * u, C.WHITE, bold = true)
            else -> g.text(c, b.name, cx, cy, 10 * u, C.WHITE, bold = true)
        }
    }

    // ------------------------------------------------------------------ gestures

    override fun touch(e: Touch) {
        val p = e.pointers.getOrNull(e.index) ?: return
        when (e.type) {
            Touch.Type.DOWN, Touch.Type.POINTER_DOWN -> down(p.id, p.x, p.y)
            Touch.Type.MOVE -> for (q in e.pointers) move(q.id, q.x, q.y)
            Touch.Type.UP, Touch.Type.POINTER_UP -> up(p.id, p.x, p.y, false)
            Touch.Type.CANCEL -> for (q in e.pointers) up(q.id, q.x, q.y, true)
        }
        invalidate()
    }

    private fun near(r: RectF, x: Float, y: Float, slack: Float) = hypot(x - r.centerX(), y - r.centerY()) <= r.width() / 2 + slack

    private fun down(id: Int, x: Float, y: Float) {
        when {
            near(shutter, x, y, 8 * u) && shutterPointer < 0 -> { shutterPointer = id; listener.onShutterDown() }
            near(modeDial, x, y, 5 * u) -> press(id, Btn.MODE)
            x in dial.left - 6 * u..dial.right + 6 * u && y in dial.top - 6 * u..dial.bottom + 4 * u && dialPointer < 0 -> {
                dialPointer = id; dialX = x; dialLast = x
            }
            near(wheel, x, y, 4 * u) -> {
                if (hypot(x - wheel.centerX(), y - wheel.centerY()) < 27 * u) press(id, Btn.SET)
                else if (wheelPointer < 0) {
                    wheelPointer = id; wheelAngle = angle(x, y); wheelAcc = 0f; wheelTurned = false
                }
            }
            else -> buttons.entries.filter { near(it.value, x, y, 7 * u) }
                .minByOrNull { hypot(x - it.value.centerX(), y - it.value.centerY()) }?.let { press(id, it.key) }
        }
    }

    private fun press(id: Int, b: Btn) { held[id] = b; listener.onButton(b, true) }

    private fun angle(x: Float, y: Float) = (atan2(y - wheel.centerY(), x - wheel.centerX()) * 180 / PI).toFloat()

    private fun move(id: Int, x: Float, y: Float) {
        when (id) {
            dialPointer -> {
                val notch = 13 * u
                dialPhase += (x - dialLast) / notch
                dialLast = x
                val steps = ((x - dialX) / notch).toInt()
                if (steps != 0) {
                    dialX += steps * notch
                    listener.onMainDial(steps)
                }
            }
            wheelPointer -> {
                val a = angle(x, y)
                var d = a - wheelAngle
                if (d > 180) d -= 360 else if (d < -180) d += 360
                wheelAngle = a
                wheelAcc += d
                wheelPhase += d
                if (abs(wheelAcc) >= DETENT) {
                    val steps = (wheelAcc / DETENT).toInt()
                    wheelAcc -= steps * DETENT
                    wheelTurned = true
                    listener.onQuickDial(steps)
                }
            }
        }
    }

    private fun up(id: Int, x: Float, y: Float, cancelled: Boolean) {
        if (id == shutterPointer) {
            shutterPointer = -1
            listener.onShutterUp(!cancelled && near(shutter, x, y, 30 * u))
        }
        if (id == dialPointer) dialPointer = -1
        if (id == wheelPointer) {
            wheelPointer = -1
            // A plain tap on the ring acts as the multi-controller.
            if (!wheelTurned && !cancelled && abs(wheelAcc) < DETENT / 2) {
                val dx = x - wheel.centerX(); val dy = y - wheel.centerY()
                val b = if (abs(dx) > abs(dy)) (if (dx > 0) Btn.RIGHT else Btn.LEFT) else (if (dy > 0) Btn.DOWN else Btn.UP)
                listener.onButton(b, true); listener.onButton(b, false)
            }
        }
        held.remove(id)?.let { listener.onButton(it, false) }
    }

    private companion object { const val DETENT = 18f; const val GRAIN = 96 }
}
