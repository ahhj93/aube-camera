package app.aube.camera.ui

object C {
    val ORANGE = Color.hex(0xFF8A1F)
    val WHITE = Color.hex(0xF4F4F4)
    val GREY = Color.hex(0x9A9A9E)
    val DIM = Color.hex(0x5C5C62)
    val LINE = Color.hex(0x34343A)
    val GREEN = Color.hex(0x3DDC5B)
    val BLUE = Color.hex(0x4DA3FF)
    val RED = Color.hex(0xE5342B)
    val GLASS = Color.argb(120, 0, 0, 0)
}

/** Small drawing helpers; one instance per view, UI thread only. */
class Gfx {
    private val path = Path()

    /** [cy] is the vertical center of the text. [maxW] > 0 condenses text that would overflow. */
    fun text(
        c: Canvas, s: String, x: Float, cy: Float, size: Float, color: Int = C.WHITE,
        align: Align = Align.CENTER, bold: Boolean = false, maxW: Float = 0f, shadow: Boolean = false,
    ) {
        val face = if (bold) Face.BOLD else Face.REGULAR
        var squeeze = 1f
        if (maxW > 0) {
            val w = c.textWidth(s, size, face)
            if (w > maxW) squeeze = maxW / w
        }
        c.text(s, x, cy, size, color, align, face, squeeze, shadow)
    }

    fun width(c: Canvas, s: String, size: Float, bold: Boolean = false) = c.textWidth(s, size, if (bold) Face.BOLD else Face.REGULAR)

    fun box(c: Canvas, r: RectF, color: Int, radius: Float = 0f) = c.rect(r.left, r.top, r.right, r.bottom, radius, color)
    fun box(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int, radius: Float = 0f) = c.rect(l, t, r, b, radius, color)
    fun frame(c: Canvas, r: RectF, color: Int, width: Float, radius: Float = 0f) = c.frame(r.left, r.top, r.right, r.bottom, radius, color, width)
    fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) = c.line(x1, y1, x2, y2, color, width)
    fun image(c: Canvas, i: Image, r: RectF) = c.image(i, r.left, r.top, r.right, r.bottom)

    /** Triangle pointing towards [dir]: 0 right, 90 down, 180 left, 270 up. */
    fun triangle(c: Canvas, cx: Float, cy: Float, s: Float, dir: Float, color: Int) {
        path.rewind()
        path.moveTo(cx + s * 0.6f, cy)
        path.lineTo(cx - s * 0.4f, cy - s * 0.6f)
        path.lineTo(cx - s * 0.4f, cy + s * 0.6f)
        path.close()
        c.save()
        c.rotate(dir, cx, cy)
        c.fill(path, color)
        c.restore()
    }
}
