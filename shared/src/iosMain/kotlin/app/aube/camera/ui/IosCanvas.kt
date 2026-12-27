@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.aube.camera.ui

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.cValue
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.*
import platform.Foundation.NSOperatingSystemVersion
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSString
import platform.Foundation.create
import platform.UIKit.NSFontAttributeName
import platform.UIKit.NSForegroundColorAttributeName
import platform.UIKit.NSShadow
import platform.UIKit.NSShadowAttributeName
import platform.UIKit.UIColor
import platform.UIKit.UIEvent
import platform.UIKit.UIFont
import platform.UIKit.UIFontWeightBold
import platform.UIKit.UIFontWeightRegular
import platform.UIKit.UIGraphicsGetCurrentContext
import platform.UIKit.UIImage
import platform.UIKit.UITouch
import platform.UIKit.UIView
import platform.UIKit.drawAtPoint
import platform.UIKit.sizeWithAttributes
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class IosImage(val image: UIImage) : Image {
    override val width = image.size.useContents { (width * image.scale).toInt() }
    override val height = image.size.useContents { (height * image.scale).toInt() }
}

/** Builds an image from ARGB pixels, each either opaque or fully transparent. */
fun imageOf(pixels: IntArray, width: Int, height: Int): IosImage = pixels.usePinned { p ->
    val space = CGColorSpaceCreateDeviceRGB()
    val info = CGImageAlphaInfo.kCGImageAlphaPremultipliedFirst.value or kCGBitmapByteOrder32Little
    val context = CGBitmapContextCreate(p.addressOf(0), width.toULong(), height.toULong(), 8u, (width * 4).toULong(), space, info)
    val image = CGBitmapContextCreateImage(context)
    CGContextRelease(context)
    CGColorSpaceRelease(space)
    IosImage(UIImage.imageWithCGImage(image)).also { CGImageRelease(image) }
}

/** ARGB pixels of an image, scaled to [width] x [height]. */
fun pixelsOf(image: UIImage, width: Int, height: Int): IntArray {
    val out = IntArray(width * height)
    out.usePinned { p ->
        val space = CGColorSpaceCreateDeviceRGB()
        val info = CGImageAlphaInfo.kCGImageAlphaPremultipliedFirst.value or kCGBitmapByteOrder32Little
        val context = CGBitmapContextCreate(p.addressOf(0), width.toULong(), height.toULong(), 8u, (width * 4).toULong(), space, info)
        CGContextDrawImage(context, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), image.CGImage)
        CGContextRelease(context)
        CGColorSpaceRelease(space)
    }
    return out
}

fun uiColor(c: Int) = UIColor(red = part(c, 16), green = part(c, 8), blue = part(c, 0), alpha = part(c, 24))
private fun part(c: Int, shift: Int) = (c ushr shift and 255) / 255.0

fun iosAtLeast(major: Long) = NSProcessInfo.processInfo.isOperatingSystemAtLeastVersion(cValue<NSOperatingSystemVersion> { majorVersion = major })

/** [Canvas] on top of Core Graphics, drawing in the view being refreshed. */
class IosCanvas : Canvas {
    private var c: CGContextRef? = null

    fun begin() { c = UIGraphicsGetCurrentContext() }

    override fun save() = CGContextSaveGState(c)
    override fun restore() = CGContextRestoreGState(c)
    override fun translate(dx: Float, dy: Float) = CGContextTranslateCTM(c, dx.toDouble(), dy.toDouble())
    override fun scale(sx: Float, sy: Float) = CGContextScaleCTM(c, sx.toDouble(), sy.toDouble())

    override fun rotate(degrees: Float, cx: Float, cy: Float) {
        translate(cx, cy)
        CGContextRotateCTM(c, radians(degrees))
        translate(-cx, -cy)
    }

    override fun clip(l: Float, t: Float, r: Float, b: Float) = CGContextClipToRect(c, box(l, t, r, b))

    override fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
        fill(color)
        if (radius <= 0) CGContextFillRect(c, box(l, t, r, b)) else { round(l, t, r, b, radius); CGContextFillPath(c) }
    }

    override fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float, gradient: Gradient) = shade(gradient) { round(l, t, r, b, radius) }

    override fun frame(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int, width: Float) {
        pen(color, width)
        round(l, t, r, b, radius)
        CGContextStrokePath(c)
    }

    override fun circle(cx: Float, cy: Float, radius: Float, color: Int) {
        fill(color)
        CGContextFillEllipseInRect(c, box(cx - radius, cy - radius, cx + radius, cy + radius))
    }

    override fun circle(cx: Float, cy: Float, radius: Float, gradient: Gradient) =
        shade(gradient) { CGContextAddEllipseInRect(c, box(cx - radius, cy - radius, cx + radius, cy + radius)) }

    override fun arc(l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float, color: Int, width: Float, butt: Boolean) {
        pen(color, width, butt)
        // Drawn as a scaled circle, but stroked with an even width.
        save()
        translate((l + r) / 2, (t + b) / 2)
        scale((r - l) / 2, (b - t) / 2)
        CGContextAddArc(c, 0.0, 0.0, 1.0, radians(start), radians(start + sweep), 0)
        restore()
        CGContextStrokePath(c)
    }

    override fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) {
        pen(color, width)
        CGContextMoveToPoint(c, x1.toDouble(), y1.toDouble())
        CGContextAddLineToPoint(c, x2.toDouble(), y2.toDouble())
        CGContextStrokePath(c)
    }

    override fun fill(path: Path, color: Int) { fill(color); add(path); CGContextFillPath(c) }
    override fun stroke(path: Path, color: Int, width: Float) { pen(color, width); add(path); CGContextStrokePath(c) }

    override fun text(s: String, x: Float, cy: Float, size: Float, color: Int, align: Align, face: Face, squeeze: Float, shadow: Boolean) {
        val font = font(size, face)
        val attributes = mutableMapOf<Any?, Any?>(NSFontAttributeName to font, NSForegroundColorAttributeName to uiColor(color))
        if (shadow) attributes[NSShadowAttributeName] = NSShadow().apply {
            setShadowColor(UIColor.blackColor)
            setShadowBlurRadius(size * 0.3)
        }
        val text = plain(s)
        val w = if (align == Align.LEFT) 0.0 else text.sizeWithAttributes(attributes).useContents { width }
        val offset = when (align) { Align.LEFT -> 0.0; Align.CENTER -> -w / 2; Align.RIGHT -> -w }
        save()
        translate(x, cy)
        CGContextScaleCTM(c, squeeze.toDouble(), 1.0)
        text.drawAtPoint(CGPointMake(offset, -(font.ascender - font.descender) / 2), withAttributes = attributes)
        restore()
    }

    override fun textWidth(s: String, size: Float, face: Face): Float =
        plain(s).sizeWithAttributes(mapOf<Any?, Any?>(NSFontAttributeName to font(size, face))).useContents { width.toFloat() }

    override fun image(image: Image, l: Float, t: Float, r: Float, b: Float) = (image as IosImage).image.drawInRect(box(l, t, r, b))

    // ------------------------------------------------------------------ helpers

    /** Keeps the return arrow a plain character: iOS would draw a blue emoji. */
    private fun plain(s: String) = NSString.create(string = s.replace("\u21A9", "\u21A9\uFE0E"))
    private fun radians(degrees: Float) = degrees * PI / 180
    private fun box(l: Float, t: Float, r: Float, b: Float): CValue<CGRect> = CGRectMake(l.toDouble(), t.toDouble(), (r - l).toDouble(), (b - t).toDouble())
    private fun fill(color: Int) = CGContextSetRGBFillColor(c, part(color, 16), part(color, 8), part(color, 0), part(color, 24))

    private fun pen(color: Int, width: Float, butt: Boolean = false) {
        CGContextSetRGBStrokeColor(c, part(color, 16), part(color, 8), part(color, 0), part(color, 24))
        CGContextSetLineWidth(c, width.toDouble())
        CGContextSetLineCap(c, if (butt) CGLineCap.kCGLineCapButt else CGLineCap.kCGLineCapRound)
        CGContextSetLineJoin(c, CGLineJoin.kCGLineJoinRound)
    }

    private fun round(l: Float, t: Float, r: Float, b: Float, radius: Float) {
        val k = minOf(radius, (r - l) / 2, (b - t) / 2).coerceAtLeast(0f).toDouble()
        val path = CGPathCreateWithRoundedRect(box(l, t, maxOf(l, r), maxOf(t, b)), k, k, null)
        CGContextAddPath(c, path)
        CGPathRelease(path)
    }

    private fun add(path: Path) {
        fun p(i: Int) = path[i].toDouble()
        var i = 0
        for (v in path.verbs) when (v) {
            Path.Verb.MOVE -> { CGContextMoveToPoint(c, p(i), p(i + 1)); i += 2 }
            Path.Verb.LINE -> { CGContextAddLineToPoint(c, p(i), p(i + 1)); i += 2 }
            Path.Verb.CUBIC -> { CGContextAddCurveToPoint(c, p(i), p(i + 1), p(i + 2), p(i + 3), p(i + 4), p(i + 5)); i += 6 }
            Path.Verb.CLOSE -> CGContextClosePath(c)
        }
    }

    /** Fills the shape added by [outline] with a gradient. */
    private fun shade(g: Gradient, outline: () -> Unit) {
        save()
        outline()
        CGContextClip(c)
        val options = kCGGradientDrawsBeforeStartLocation or kCGGradientDrawsAfterEndLocation
        when (g) {
            is Gradient.Linear -> gradient(g.colors, g.stops) {
                CGContextDrawLinearGradient(c, it, CGPointMake(g.x1.toDouble(), g.y1.toDouble()), CGPointMake(g.x2.toDouble(), g.y2.toDouble()), options)
            }
            is Gradient.Radial -> gradient(intArrayOf(g.inner, g.outer), null) {
                val center = CGPointMake(g.cx.toDouble(), g.cy.toDouble())
                CGContextDrawRadialGradient(c, it, center, 0.0, center, g.radius.toDouble(), options)
            }
            is Gradient.Sweep -> wedges(g)
        }
        restore()
    }

    private fun gradient(colors: IntArray, stops: FloatArray?, draw: (CGGradientRef?) -> Unit) {
        val parts = DoubleArray(colors.size * 4) { part(colors[it / 4], intArrayOf(16, 8, 0, 24)[it % 4]) }
        val at = DoubleArray(colors.size) { stops?.get(it)?.toDouble() ?: (it / (colors.size - 1.0)) }
        val space = CGColorSpaceCreateDeviceRGB()
        val gradient = parts.usePinned { p -> at.usePinned { a -> CGGradientCreateWithColorComponents(space, p.addressOf(0), a.addressOf(0), colors.size.toULong()) } }
        draw(gradient)
        CGGradientRelease(gradient)
        CGColorSpaceRelease(space)
    }

    /** Core Graphics has no sweep gradient before iOS 17: narrow slices look the same. */
    private fun wedges(g: Gradient.Sweep) {
        val far = 4000.0
        val slices = 120
        for (i in 0 until slices) {
            val f = i / slices.toFloat() * (g.colors.size - 1)
            val a = g.colors[f.toInt()]; val b = g.colors[minOf(f.toInt() + 1, g.colors.lastIndex)]
            val k = f - f.toInt()
            fun mix(shift: Int) = ((a ushr shift and 255) * (1 - k) + (b ushr shift and 255) * k).toInt()
            fill(Color.argb(mix(24), mix(16), mix(8), mix(0)))
            val from = i * 2 * PI / slices; val to = (i + 1.2) * 2 * PI / slices
            CGContextMoveToPoint(c, g.cx.toDouble(), g.cy.toDouble())
            CGContextAddLineToPoint(c, g.cx + far * cos(from), g.cy + far * sin(from))
            CGContextAddLineToPoint(c, g.cx + far * cos(to), g.cy + far * sin(to))
            CGContextClosePath(c)
            CGContextFillPath(c)
        }
    }

    private companion object {
        /** UIFontWidthCondensed; the constant itself does not exist before iOS 16. */
        const val CONDENSED = -0.2
        val modern = iosAtLeast(16)
        val fonts = HashMap<Int, UIFont>()

        fun font(size: Float, face: Face): UIFont = fonts.getOrPut((size * 20).toInt() * 2 + face.ordinal) {
            val bold = face == Face.BOLD
            if (modern) UIFont.systemFontOfSize(size.toDouble(), weight = if (bold) UIFontWeightBold else UIFontWeightRegular, width = CONDENSED)
            else UIFont.fontWithName(if (bold) "HelveticaNeue-CondensedBold" else "AvenirNextCondensed-Regular", size.toDouble()) ?: UIFont.systemFontOfSize(size.toDouble())
        }
    }
}

/** Native view that shows a [Panel] and forwards touches to it. */
class PanelView(private val panel: Panel) : UIView(CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    private val canvas = IosCanvas()
    /** Fingers on this view, with the number each one keeps until it leaves. */
    private val fingers = ArrayList<Pair<Int, UITouch>>()

    init {
        opaque = false
        backgroundColor = UIColor.clearColor
        multipleTouchEnabled = true
        panel.invalidate = { setNeedsDisplay() }
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        bounds.useContents { panel.resize(size.width.toFloat(), size.height.toFloat()) }
        setNeedsDisplay()
    }

    override fun drawRect(rect: CValue<CGRect>) {
        canvas.begin()
        panel.draw(canvas)
    }

    override fun touchesBegan(touches: Set<*>, withEvent: UIEvent?) {
        for (t in touches) {
            val id = generateSequence(0) { it + 1 }.first { n -> fingers.none { it.first == n } }
            fingers += id to t as UITouch
            send(if (fingers.size == 1) Touch.Type.DOWN else Touch.Type.POINTER_DOWN, fingers.lastIndex)
        }
    }

    override fun touchesMoved(touches: Set<*>, withEvent: UIEvent?) = send(Touch.Type.MOVE, 0)

    override fun touchesEnded(touches: Set<*>, withEvent: UIEvent?) {
        for (t in touches) {
            val i = fingers.indexOfFirst { it.second == t }
            if (i < 0) continue
            send(if (fingers.size == 1) Touch.Type.UP else Touch.Type.POINTER_UP, i)
            fingers.removeAt(i)
        }
    }

    override fun touchesCancelled(touches: Set<*>, withEvent: UIEvent?) {
        send(Touch.Type.CANCEL, 0)
        fingers.clear()
    }

    private fun send(type: Touch.Type, index: Int) {
        if (fingers.isEmpty()) return
        val pointers = fingers.map { (id, t) -> t.locationInView(this).useContents { Pointer(id, x.toFloat(), y.toFloat()) } }
        panel.touch(Touch(type, pointers, index, (NSProcessInfo.processInfo.systemUptime * 1000).toLong()))
    }
}
