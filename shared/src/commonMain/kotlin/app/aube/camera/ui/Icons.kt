package app.aube.camera.ui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class Ic {
    SINGLE, BURST, TIMER10, TIMER2, METER_EVAL, METER_SPOT, METER_CENTER, AF_POINT, AF_FACE, AF_WHOLE,
    SUN, SHADE, CLOUD, BULB, TUBE, FLASH, FLASH_AUTO, FLASH_OFF, TOUCH, TOUCH_OFF, LOUPE, FLIP, PLAY, TRASH,
    CAMERA, WRENCH, SHARE, STYLE_S, STYLE_L, STYLE_N, STYLE_M,
}

/** Vector icons drawn on a 24-unit grid. */
object Icons {
    private const val LINE = 1.7f
    private val p = Path()
    private var color = 0

    fun draw(c: Canvas, icon: Ic, cx: Float, cy: Float, size: Float, color: Int) {
        this.color = color
        c.save()
        c.translate(cx - size / 2, cy - size / 2)
        c.scale(size / 24f, size / 24f)
        when (icon) {
            Ic.SINGLE -> rect(c, 4f, 6f, 20f, 18f, 1.5f)
            Ic.BURST -> {
                rect(c, 2.5f, 9.5f, 14.5f, 19f, 1f)
                poly(c, 6f, 9f, 6f, 6.5f, 18f, 6.5f, 18f, 15.5f, 15f, 15.5f)
                poly(c, 9.5f, 6f, 9.5f, 3.5f, 21.5f, 3.5f, 21.5f, 12.5f, 18.5f, 12.5f)
            }
            Ic.TIMER10 -> { clock(c); text(c, "10", 17.5f, 12f, 10f) }
            Ic.TIMER2 -> { clock(c); text(c, "2", 17.5f, 12f, 11f) }
            Ic.METER_EVAL -> {
                rect(c, 2.5f, 5f, 21.5f, 19f, 1.5f)
                c.circle(12f, 12f, 1.6f, color)
                c.arc(7f, 7f, 17f, 17f, 125f, 110f, color, LINE)
                c.arc(7f, 7f, 17f, 17f, -55f, 110f, color, LINE)
            }
            Ic.METER_SPOT -> { rect(c, 2.5f, 5f, 21.5f, 19f, 1.5f); c.circle(12f, 12f, 2f, color) }
            Ic.METER_CENTER -> { rect(c, 2.5f, 5f, 21.5f, 19f, 1.5f); c.arc(6.5f, 8f, 17.5f, 16f, 0f, 360f, color, LINE) }
            Ic.AF_POINT -> { corners(c, 2.5f, 4.5f, 21.5f, 19.5f, 3.5f); rect(c, 9f, 9f, 15f, 15f, 0.5f) }
            Ic.AF_WHOLE -> {
                corners(c, 2.5f, 4.5f, 21.5f, 19.5f, 3.5f)
                for (x in intArrayOf(8, 12, 16)) for (y in intArrayOf(9, 12, 15)) c.rect(x - 1f, y - 0.9f, x + 1f, y + 0.9f, 0f, color)
            }
            Ic.AF_FACE -> {
                corners(c, 2.5f, 4.5f, 21.5f, 19.5f, 3.5f)
                ring(c, 12f, 10f, 2.6f)
                c.arc(7.2f, 14f, 16.8f, 22f, 180f, 180f, color, LINE)
            }
            Ic.SUN -> {
                ring(c, 12f, 12f, 4f)
                for (i in 0 until 8) {
                    val a = i * PI / 4
                    c.line(12 + 6.8f * cos(a).toFloat(), 12 + 6.8f * sin(a).toFloat(), 12 + 9.4f * cos(a).toFloat(), 12 + 9.4f * sin(a).toFloat(), color, LINE)
                }
            }
            Ic.SHADE -> {
                poly(c, 2.5f, 12f, 9.5f, 5f, 16.5f, 12f)
                poly(c, 4.8f, 11f, 4.8f, 19f, 14.2f, 19f, 14.2f, 11f)
                for (x in 16..21 step 2) c.line(x + 0.5f, 19f, x + 2.5f, 14f, color, LINE)
            }
            Ic.CLOUD -> {
                p.rewind()
                p.moveTo(6.5f, 18f)
                p.cubicTo(1f, 18f, 1.5f, 11f, 6.5f, 11.5f)
                p.cubicTo(7f, 4.5f, 16.5f, 4.5f, 17f, 10.5f)
                p.cubicTo(23f, 10f, 23f, 18f, 17.5f, 18f)
                p.close()
                c.stroke(p, color, LINE)
            }
            Ic.BULB -> {
                c.arc(6.5f, 3f, 17.5f, 14f, 125f, 290f, color, LINE)
                poly(c, 9f, 13.3f, 9.2f, 17f, 14.8f, 17f, 15f, 13.3f)
                c.line(9.8f, 20f, 14.2f, 20f, color, LINE)
            }
            Ic.TUBE -> {
                rect(c, 3f, 9.5f, 21f, 14.5f, 1.5f)
                for (x in intArrayOf(6, 12, 18)) { c.line(x + 0f, 6.5f, x + 0f, 4f, color, LINE); c.line(x + 0f, 17.5f, x + 0f, 20f, color, LINE) }
            }
            Ic.FLASH -> bolt(c, 0f)
            Ic.FLASH_AUTO -> { bolt(c, -4f); text(c, "A", 18f, 8.5f, 11f) }
            Ic.FLASH_OFF -> { bolt(c, 0f); c.line(4f, 4f, 20f, 20f, color, LINE) }
            Ic.TOUCH, Ic.TOUCH_OFF -> {
                rect(c, 2f, 3.5f, 22f, 16f, 1.5f)
                p.rewind()
                p.moveTo(10.5f, 21.5f); p.lineTo(10.5f, 9.6f)
                p.cubicTo(10.5f, 7.6f, 13.5f, 7.6f, 13.5f, 9.6f)
                p.lineTo(13.5f, 14.5f); p.lineTo(17.5f, 15.8f); p.lineTo(17f, 21.5f); p.close()
                c.fill(p, color)
                if (icon == Ic.TOUCH_OFF) text(c, "OFF", 6.3f, 9.8f, 5.5f)
            }
            Ic.LOUPE -> {
                ring(c, 10f, 10f, 6.5f); c.line(15f, 15f, 21f, 21f, color, LINE)
                c.line(7f, 10f, 13f, 10f, color, LINE); c.line(10f, 7f, 10f, 13f, color, LINE)
            }
            Ic.FLIP -> {
                c.arc(3.5f, 3.5f, 20.5f, 20.5f, 200f, 120f, color, LINE)
                c.arc(3.5f, 3.5f, 20.5f, 20.5f, 20f, 120f, color, LINE)
                poly(c, 14.8f, 6.6f, 18.7f, 6.6f, 18.9f, 2.6f)
                poly(c, 9.2f, 17.4f, 5.3f, 17.4f, 5.1f, 21.4f)
            }
            Ic.PLAY -> {
                rect(c, 2.5f, 5f, 21.5f, 19f, 1.5f)
                p.rewind(); p.moveTo(9.5f, 8.3f); p.lineTo(9.5f, 15.7f); p.lineTo(15.8f, 12f); p.close(); c.fill(p, color)
            }
            Ic.TRASH -> {
                c.line(4f, 6.5f, 20f, 6.5f, color, LINE)
                poly(c, 9f, 6f, 9f, 3.5f, 15f, 3.5f, 15f, 6f)
                poly(c, 6f, 7f, 7f, 20.5f, 17f, 20.5f, 18f, 7f)
                for (x in floatArrayOf(10f, 14f)) c.line(x, 10.5f, x, 17f, color, LINE)
            }
            Ic.CAMERA -> {
                p.rewind()
                p.moveTo(2.5f, 7.5f); p.lineTo(7.5f, 7.5f); p.lineTo(9f, 4.5f); p.lineTo(15f, 4.5f); p.lineTo(16.5f, 7.5f)
                p.lineTo(21.5f, 7.5f); p.lineTo(21.5f, 19.5f); p.lineTo(2.5f, 19.5f); p.close()
                c.stroke(p, color, LINE); ring(c, 12f, 13f, 3.7f)
            }
            Ic.WRENCH -> {
                c.line(5f, 19f, 13.5f, 10.5f, color, 3.2f)
                c.arc(11.5f, 3.5f, 20.5f, 12.5f, -10f, 290f, color, 2.4f)
            }
            Ic.SHARE -> {
                c.line(7f, 12f, 17f, 6f, color, LINE); c.line(7f, 12f, 17f, 18f, color, LINE)
                c.circle(6f, 12f, 2.8f, color); c.circle(17.5f, 5.5f, 2.8f, color); c.circle(17.5f, 18.5f, 2.8f, color)
            }
            Ic.STYLE_S -> style(c, "S")
            Ic.STYLE_L -> style(c, "L")
            Ic.STYLE_N -> style(c, "N")
            Ic.STYLE_M -> style(c, "M")
        }
        c.restore()
    }

    private fun rect(c: Canvas, l: Float, t: Float, ri: Float, b: Float, rad: Float) {
        c.frame(l, t, ri, b, rad, color, LINE)
    }

    private fun ring(c: Canvas, cx: Float, cy: Float, rad: Float) = c.arc(cx - rad, cy - rad, cx + rad, cy + rad, 0f, 360f, color, LINE)

    private fun poly(c: Canvas, vararg v: Float) {
        p.rewind(); p.moveTo(v[0], v[1])
        for (i in 2 until v.size step 2) p.lineTo(v[i], v[i + 1])
        c.stroke(p, color, LINE)
    }

    private fun corners(c: Canvas, l: Float, t: Float, ri: Float, b: Float, s: Float) {
        poly(c, l, t + s, l, t, l + s, t); poly(c, ri - s, t, ri, t, ri, t + s)
        poly(c, ri, b - s, ri, b, ri - s, b); poly(c, l + s, b, l, b, l, b - s)
    }

    private fun clock(c: Canvas) {
        ring(c, 7f, 13f, 5.2f)
        poly(c, 7f, 10.3f, 7f, 13f, 9f, 14f)
        c.line(5.5f, 5f, 8.5f, 5f, color, LINE)
    }

    private fun bolt(c: Canvas, dx: Float) {
        p.rewind()
        p.moveTo(14f + dx, 2f); p.lineTo(6.5f + dx, 13.5f); p.lineTo(11.5f + dx, 13.5f); p.lineTo(9.5f + dx, 22f)
        p.lineTo(17.5f + dx, 10f); p.lineTo(12.3f + dx, 10f); p.close()
        c.fill(p, color)
    }

    /** Picture style: three overlapping circles and the initial of the style. */
    private fun style(c: Canvas, s: String) {
        ring(c, 6.5f, 9f, 3.6f); ring(c, 11.5f, 9f, 3.6f); ring(c, 9f, 13.5f, 3.6f)
        text(c, s, 19f, 14.5f, 11f)
    }

    private fun text(c: Canvas, s: String, x: Float, cy: Float, size: Float) {
        c.text(s, x, cy, size, color, Align.CENTER, Face.BOLD, 1f, false)
    }
}
