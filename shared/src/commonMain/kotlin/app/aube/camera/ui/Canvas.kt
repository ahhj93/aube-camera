package app.aube.camera.ui

/** Drawing surface provided by each platform. Angles are in degrees, clockwise, starting at 3 o'clock. */
interface Canvas {
    fun save()
    fun restore()
    fun translate(dx: Float, dy: Float)
    fun scale(sx: Float, sy: Float)
    fun rotate(degrees: Float, cx: Float, cy: Float)
    fun clip(l: Float, t: Float, r: Float, b: Float)

    fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int)
    fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float, gradient: Gradient)
    fun frame(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int, width: Float)
    fun circle(cx: Float, cy: Float, radius: Float, color: Int)
    fun circle(cx: Float, cy: Float, radius: Float, gradient: Gradient)
    /** Part of an ellipse; [butt] cuts the ends square instead of rounding them. */
    fun arc(l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float, color: Int, width: Float, butt: Boolean = false)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float)
    fun fill(path: Path, color: Int)
    fun stroke(path: Path, color: Int, width: Float)

    /** [cy] is the vertical center of the text, [squeeze] its horizontal scale. */
    fun text(s: String, x: Float, cy: Float, size: Float, color: Int, align: Align, face: Face, squeeze: Float, shadow: Boolean)
    fun textWidth(s: String, size: Float, face: Face): Float
    fun image(image: Image, l: Float, t: Float, r: Float, b: Float)
}

/** Platform bitmap. */
interface Image {
    val width: Int
    val height: Int
}

enum class Align { LEFT, CENTER, RIGHT }
enum class Face { REGULAR, BOLD }

sealed class Gradient {
    class Linear(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val colors: IntArray, val stops: FloatArray? = null) : Gradient()
    class Radial(val cx: Float, val cy: Float, val radius: Float, val inner: Int, val outer: Int) : Gradient()
    class Sweep(val cx: Float, val cy: Float, val colors: IntArray) : Gradient()
}

/** Colors are 0xAARRGGBB integers. */
object Color {
    const val BLACK = 0xFF shl 24
    fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    fun rgb(r: Int, g: Int, b: Int) = argb(255, r, g, b)
    fun hex(rgb: Int) = BLACK or rgb
}

data class RectF(var left: Float = 0f, var top: Float = 0f, var right: Float = 0f, var bottom: Float = 0f) {
    fun set(l: Float, t: Float, r: Float, b: Float) { left = l; top = t; right = r; bottom = b }
    fun set(r: RectF) = set(r.left, r.top, r.right, r.bottom)
    fun inset(dx: Float, dy: Float) = set(left + dx, top + dy, right - dx, bottom - dy)
    fun width() = right - left
    fun height() = bottom - top
    fun centerX() = (left + right) / 2
    fun centerY() = (top + bottom) / 2
    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
}

class Path {
    enum class Verb { MOVE, LINE, CUBIC, CLOSE }

    val verbs = ArrayList<Verb>()
    private var data = FloatArray(32)
    private var size = 0

    fun rewind() { verbs.clear(); size = 0 }
    fun moveTo(x: Float, y: Float) = add(Verb.MOVE, x, y)
    fun lineTo(x: Float, y: Float) = add(Verb.LINE, x, y)
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = add(Verb.CUBIC, x1, y1, x2, y2, x, y)
    fun close() = add(Verb.CLOSE)

    /** Coordinate [i] of the points, in the order they were added. */
    operator fun get(i: Int) = data[i]

    private fun add(verb: Verb, vararg v: Float) {
        verbs += verb
        if (size + v.size > data.size) data = data.copyOf(data.size * 2)
        v.copyInto(data, size)
        size += v.size
    }
}
