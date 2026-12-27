package app.aube.camera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

class AndroidImage(val bitmap: Bitmap) : Image {
    override val width get() = bitmap.width
    override val height get() = bitmap.height
}

/** [Canvas] on top of the Android one. */
class AndroidCanvas : Canvas {
    lateinit var c: android.graphics.Canvas

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val bitmap = Paint(Paint.FILTER_BITMAP_FLAG)
    private val r = android.graphics.RectF()
    private val p = android.graphics.Path()

    override fun save() { c.save() }
    override fun restore() = c.restore()
    override fun translate(dx: Float, dy: Float) = c.translate(dx, dy)
    override fun scale(sx: Float, sy: Float) = c.scale(sx, sy)
    override fun rotate(degrees: Float, cx: Float, cy: Float) = c.rotate(degrees, cx, cy)
    override fun clip(l: Float, t: Float, r: Float, b: Float) { c.clipRect(l, t, r, b) }

    override fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) = c.drawRoundRect(l, t, r, b, radius, radius, fill(color))
    override fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float, gradient: Gradient) = c.drawRoundRect(l, t, r, b, radius, radius, fill(gradient))
    override fun frame(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int, width: Float) = c.drawRoundRect(l, t, r, b, radius, radius, stroke(color, width))
    override fun circle(cx: Float, cy: Float, radius: Float, color: Int) = c.drawCircle(cx, cy, radius, fill(color))
    override fun circle(cx: Float, cy: Float, radius: Float, gradient: Gradient) = c.drawCircle(cx, cy, radius, fill(gradient))

    override fun arc(l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float, color: Int, width: Float, butt: Boolean) {
        this.r.set(l, t, r, b)
        c.drawArc(this.r, start, sweep, false, stroke(color, width, if (butt) Paint.Cap.BUTT else Paint.Cap.ROUND))
    }

    override fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) = c.drawLine(x1, y1, x2, y2, stroke(color, width))
    override fun fill(path: Path, color: Int) = c.drawPath(convert(path), fill(color))
    override fun stroke(path: Path, color: Int, width: Float) = c.drawPath(convert(path), stroke(color, width))

    override fun text(s: String, x: Float, cy: Float, size: Float, color: Int, align: Align, face: Face, squeeze: Float, shadow: Boolean) {
        font(size, face)
        text.color = color
        text.textAlign = when (align) { Align.LEFT -> Paint.Align.LEFT; Align.CENTER -> Paint.Align.CENTER; Align.RIGHT -> Paint.Align.RIGHT }
        text.textScaleX = squeeze
        if (shadow) text.setShadowLayer(size * 0.18f, 0f, 0f, Color.BLACK) else text.clearShadowLayer()
        c.drawText(s, x, cy - (text.ascent() + text.descent()) / 2, text)
    }

    override fun textWidth(s: String, size: Float, face: Face): Float {
        font(size, face)
        text.textScaleX = 1f
        return text.measureText(s)
    }

    override fun image(image: Image, l: Float, t: Float, r: Float, b: Float) {
        this.r.set(l, t, r, b)
        c.drawBitmap((image as AndroidImage).bitmap, null, this.r, bitmap)
    }

    private fun font(size: Float, face: Face) {
        text.typeface = if (face == Face.BOLD) BOLD else REGULAR
        text.textSize = size
    }

    private fun fill(color: Int) = fill.also { it.color = color }

    private fun fill(g: Gradient) = shade.also {
        it.shader = when (g) {
            is Gradient.Linear -> LinearGradient(g.x1, g.y1, g.x2, g.y2, g.colors, g.stops, Shader.TileMode.CLAMP)
            is Gradient.Radial -> RadialGradient(g.cx, g.cy, g.radius, g.inner, g.outer, Shader.TileMode.CLAMP)
            is Gradient.Sweep -> SweepGradient(g.cx, g.cy, g.colors, null)
        }
    }

    private fun stroke(color: Int, width: Float, cap: Paint.Cap = Paint.Cap.ROUND) = stroke.also {
        it.color = color; it.strokeWidth = width; it.strokeCap = cap
    }

    private fun convert(path: Path): android.graphics.Path {
        p.rewind()
        var i = 0
        for (v in path.verbs) when (v) {
            Path.Verb.MOVE -> { p.moveTo(path[i], path[i + 1]); i += 2 }
            Path.Verb.LINE -> { p.lineTo(path[i], path[i + 1]); i += 2 }
            Path.Verb.CUBIC -> { p.cubicTo(path[i], path[i + 1], path[i + 2], path[i + 3], path[i + 4], path[i + 5]); i += 6 }
            Path.Verb.CLOSE -> p.close()
        }
        return p
    }

    private companion object {
        val REGULAR: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        val BOLD: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
}

/** Native view that shows a [Panel] and forwards touches to it. */
@SuppressLint("ViewConstructor")
class PanelView(ctx: Context, private val panel: Panel) : View(ctx) {
    private val canvas = AndroidCanvas()

    init { panel.invalidate = { invalidate() } }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = panel.resize(w.toFloat(), h.toFloat())

    override fun onDraw(c: android.graphics.Canvas) {
        canvas.c = c
        panel.draw(canvas)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val type = when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> Touch.Type.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> Touch.Type.POINTER_DOWN
            MotionEvent.ACTION_MOVE -> Touch.Type.MOVE
            MotionEvent.ACTION_POINTER_UP -> Touch.Type.POINTER_UP
            MotionEvent.ACTION_UP -> Touch.Type.UP
            MotionEvent.ACTION_CANCEL -> Touch.Type.CANCEL
            else -> return true
        }
        panel.touch(Touch(type, List(e.pointerCount) { Pointer(e.getPointerId(it), e.getX(it), e.getY(it)) }, e.actionIndex, e.eventTime))
        return true
    }
}
