package app.aube.camera.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface

object C {
    val ORANGE = Color.parseColor("#FF8A1F")
    val WHITE = Color.parseColor("#F4F4F4")
    val GREY = Color.parseColor("#9A9A9E")
    val DIM = Color.parseColor("#5C5C62")
    val PANEL = Color.parseColor("#1B1B1E")
    val LINE = Color.parseColor("#34343A")
    val GREEN = Color.parseColor("#3DDC5B")
    val BLUE = Color.parseColor("#4DA3FF")
    val RED = Color.parseColor("#E5342B")
    val GLASS = Color.argb(120, 0, 0, 0)
}

/** Petits raccourcis de dessin ; une instance par vue, uniquement sur le fil d'interface. */
class Gfx {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val tmp = RectF()
    private val path = Path()

    /** [cy] est le centre vertical du texte. [maxW] > 0 resserre le texte s'il déborde. */
    fun text(
        c: Canvas, s: String, x: Float, cy: Float, size: Float, color: Int = C.WHITE,
        align: Paint.Align = Paint.Align.CENTER, bold: Boolean = false, maxW: Float = 0f, shadow: Boolean = false,
    ) {
        text.typeface = if (bold) BOLD else REGULAR
        text.textSize = size
        text.color = color
        text.textAlign = align
        text.textScaleX = 1f
        if (maxW > 0) {
            val w = text.measureText(s)
            if (w > maxW) text.textScaleX = maxW / w
        }
        if (shadow) text.setShadowLayer(size * 0.18f, 0f, 0f, Color.BLACK) else text.clearShadowLayer()
        c.drawText(s, x, cy - (text.ascent() + text.descent()) / 2, text)
    }

    fun width(s: String, size: Float, bold: Boolean = false): Float {
        text.typeface = if (bold) BOLD else REGULAR
        text.textSize = size
        text.textScaleX = 1f
        return text.measureText(s)
    }

    fun box(c: Canvas, r: RectF, color: Int, radius: Float = 0f) {
        fill.shader = null
        fill.color = color
        c.drawRoundRect(r, radius, radius, fill)
    }

    fun box(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int, radius: Float = 0f) {
        tmp.set(l, t, r, b); box(c, tmp, color, radius)
    }

    fun frame(c: Canvas, r: RectF, color: Int, width: Float, radius: Float = 0f) {
        stroke.color = color
        stroke.strokeWidth = width
        c.drawRoundRect(r, radius, radius, stroke)
    }

    fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) {
        stroke.color = color
        stroke.strokeWidth = width
        c.drawLine(x1, y1, x2, y2, stroke)
    }

    /** Triangle pointant vers [dir] : 0 droite, 90 bas, 180 gauche, 270 haut. */
    fun triangle(c: Canvas, cx: Float, cy: Float, s: Float, dir: Float, color: Int) {
        path.rewind()
        path.moveTo(cx + s * 0.6f, cy)
        path.lineTo(cx - s * 0.4f, cy - s * 0.6f)
        path.lineTo(cx - s * 0.4f, cy + s * 0.6f)
        path.close()
        c.save()
        c.rotate(dir, cx, cy)
        fill.shader = null
        fill.color = color
        c.drawPath(path, fill)
        c.restore()
    }

    companion object {
        val REGULAR: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        val BOLD: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
}
