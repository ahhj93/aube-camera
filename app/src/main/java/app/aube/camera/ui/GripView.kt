package app.aube.camera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import java.util.Random

enum class Btn { MODE, MENU, INFO, SET, PLAY, TRASH, AE_LOCK, AF_ON, UP, DOWN, LEFT, RIGHT }

/** La poignée : déclencheur, molettes et touches, dessinés en relief et utilisables sans quitter l'image des yeux. */
@SuppressLint("ViewConstructor")
class GripView(ctx: Context, private val listener: Listener) : View(ctx) {
    interface Listener {
        fun onShutterDown()
        /** [fire] est faux si le doigt a glissé hors du déclencheur (annulation). */
        fun onShutterUp(fire: Boolean)
        fun onMainDial(steps: Int)
        fun onQuickDial(steps: Int)
        fun onButton(b: Btn, down: Boolean)
    }

    var mode = "P"
        set(v) { if (field != v) { field = v; invalidate() } }
    var aeLocked = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private val g = Gfx()
    private var u = 1f                 // une unité = 1/360 de la hauteur
    private val body = Paint()
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shutter = RectF()
    private val dial = RectF()
    private val modeDial = RectF()
    private val wheel = RectF()
    private val buttons = LinkedHashMap<Btn, RectF>()

    // Suivi multipoint : un doigt peut garder la mi-course pendant qu'un autre tourne une molette.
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

    init { setBackgroundColor(Color.BLACK) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (w == 0 || h == 0) return
        u = h / 360f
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

        // Grain du revêtement caoutchouté.
        val n = 96
        val rnd = Random(7)
        val px = IntArray(n * n) { val v = 22 + rnd.nextInt(12); Color.rgb(v, v, v + 2) }
        body.shader = BitmapShader(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), body)
        shade.shader = LinearGradient(0f, 0f, width.toFloat(), 0f,
            intArrayOf(Color.argb(170, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(30, 255, 255, 255), Color.argb(120, 0, 0, 0)),
            floatArrayOf(0f, 0.18f, 0.7f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade)
        drawModeDial(c)
        drawShutter(c)
        drawMainDial(c)
        drawWheel(c)
        for ((b, r) in buttons) drawButton(c, b, r)
    }

    private fun disc(c: Canvas, cx: Float, cy: Float, r: Float, top: Int, bottom: Int) {
        shade.shader = LinearGradient(cx, cy - r, cx, cy + r, top, bottom, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, shade)
    }

    private fun drawModeDial(c: Canvas) {
        val cx = modeDial.centerX(); val cy = modeDial.centerY(); val r = modeDial.width() / 2
        disc(c, cx, cy + 1.5f * u, r + 2 * u, Color.BLACK, Color.rgb(8, 8, 9))
        disc(c, cx, cy, r, Color.rgb(70, 70, 74), Color.rgb(24, 24, 26))
        for (i in 0 until 36) { // crantage
            val a = i * Math.PI / 18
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
        shade.shader = RadialGradient(cx - inner * 0.3f, cy - inner * 0.45f, inner * 1.5f,
            if (down) Color.rgb(96, 96, 100) else Color.rgb(142, 142, 147), Color.rgb(38, 38, 41), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, inner, shade)
    }

    private fun drawMainDial(c: Canvas) {
        g.box(c, dial.left - 2 * u, dial.top - 2 * u, dial.right + 2 * u, dial.bottom + 3 * u, Color.rgb(6, 6, 7), 6 * u)
        shade.shader = LinearGradient(dial.left, 0f, dial.right, 0f,
            intArrayOf(Color.rgb(16, 16, 17), Color.rgb(84, 84, 88), Color.rgb(16, 16, 17)), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(dial, 5 * u, 5 * u, shade)
        // Crans d'un cylindre vu de face : ils se resserrent vers les bords.
        val r = dial.width() / 2
        val count = 40
        for (i in 0 until count) {
            val a = (i + dialPhase) * 2 * Math.PI / count
            if (cos(a) <= 0.05) continue
            val x = dial.centerX() + r * sin(a).toFloat() * 0.98f
            g.line(c, x, dial.top + 3 * u, x, dial.bottom - 3 * u, Color.argb(210, 0, 0, 0), (2.6f * cos(a).toFloat() + 0.4f) * u)
        }
    }

    private fun drawWheel(c: Canvas) {
        val cx = wheel.centerX(); val cy = wheel.centerY(); val r = wheel.width() / 2
        disc(c, cx, cy + 1.5f * u, r + 2.5f * u, Color.BLACK, Color.rgb(8, 8, 9))
        shade.shader = SweepGradient(cx, cy, intArrayOf(
            Color.rgb(38, 38, 40), Color.rgb(24, 24, 26), Color.rgb(40, 40, 43), Color.rgb(86, 86, 91), Color.rgb(38, 38, 40)), null)
        c.drawCircle(cx, cy, r, shade)
        for (i in 0 until 48) {
            val a = Math.toRadians((i * 7.5f + wheelPhase).toDouble())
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

    // ------------------------------------------------------------------ gestes

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                down(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) move(e.getPointerId(i), e.getX(i), e.getY(i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                up(e.getPointerId(i), e.getX(i), e.getY(i), false)
            }
            MotionEvent.ACTION_CANCEL -> for (i in 0 until e.pointerCount) up(e.getPointerId(i), e.getX(i), e.getY(i), true)
        }
        invalidate()
        return true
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

    private fun angle(x: Float, y: Float) = Math.toDegrees(atan2(y - wheel.centerY(), x - wheel.centerX()).toDouble()).toFloat()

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
            // Un simple appui sur la couronne équivaut au multicontrôleur.
            if (!wheelTurned && !cancelled && abs(wheelAcc) < DETENT / 2) {
                val dx = x - wheel.centerX(); val dy = y - wheel.centerY()
                val b = if (abs(dx) > abs(dy)) (if (dx > 0) Btn.RIGHT else Btn.LEFT) else (if (dy > 0) Btn.DOWN else Btn.UP)
                listener.onButton(b, true); listener.onButton(b, false)
            }
        }
        held.remove(id)?.let { listener.onButton(it, false) }
    }

    private companion object { const val DETENT = 18f }
}
