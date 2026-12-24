package app.aube.camera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import kotlin.math.min

/** Lays out the camera body: screen on the left, grip on the right, whatever the phone's shape. */
@SuppressLint("ViewConstructor")
class BodyLayout(ctx: Context, private val texture: View, private val hud: HudView, private val grip: GripView, private val covers: List<View>) : ViewGroup(ctx) {
    private var ratio = 4f / 3
    private var cutLeft = 0
    private var cutRight = 0
    private val lcd = Rect()
    private val g = Gfx()

    init {
        setBackgroundColor(Color.rgb(12, 12, 13))
        addView(texture); addView(hud); covers.forEach { addView(it) }; addView(grip)
    }

    fun setCutout(left: Int, right: Int) {
        if (left != cutLeft || right != cutRight) { cutLeft = left; cutRight = right; requestLayout() }
    }

    /** Applies the aspect ratio right away: the preview size must be settled before opening the camera. */
    fun setRatio(r: Float) {
        if (r == ratio) return
        ratio = r
        if (width > 0) place(width, height)
        hud.invalidate()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(wSpec), MeasureSpec.getSize(hSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = place(r - l, b - t)

    private fun place(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val unit = h / 360f
        val usable = w - cutLeft - cutRight
        val gripW = (usable * 0.25f).coerceIn(150 * unit, 205 * unit).toInt()
        val lcdW = min(usable - gripW, (h * 1.62f).toInt())
        val lcdH = min(h, (lcdW / 1.32f).toInt())
        val right = w - cutRight - gripW
        lcd.set(right - lcdW, (h - lcdH) / 2, right, (h - lcdH) / 2 + lcdH)
        put(grip, right, 0, w, h)
        put(hud, lcd.left, lcd.top, lcd.right, lcd.bottom)
        covers.forEach { put(it, lcd.left, lcd.top, lcd.right, lcd.bottom) }
        // Image centered on the screen, in the chosen aspect ratio.
        var iw = lcdW; var ih = (lcdW / ratio).toInt()
        if (ih > lcdH) { ih = lcdH; iw = (lcdH * ratio).toInt() }
        val il = (lcdW - iw) / 2; val it = (lcdH - ih) / 2
        hud.image.set(il.toFloat(), it.toFloat(), (il + iw).toFloat(), (it + ih).toFloat())
        put(texture, lcd.left + il, lcd.top + it, lcd.left + il + iw, lcd.top + it + ih)
    }

    private fun put(v: View, l: Int, t: Int, r: Int, b: Int) {
        v.measure(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY))
        v.layout(l, t, r, b)
    }

    override fun dispatchDraw(c: Canvas) {
        g.box(c, lcd.left.toFloat(), lcd.top.toFloat(), lcd.right.toFloat(), lcd.bottom.toFloat(), Color.BLACK)
        super.dispatchDraw(c)
    }
}
