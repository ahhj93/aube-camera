package app.aube.camera

/** Conversions between the displayed image, the phone's natural orientation and the sensor. Coordinates in 0..1. */
object Geometry {
    class Pt(val x: Float, val y: Float)

    /** Clockwise rotation to apply to the sensor image so that it is upright on screen. */
    fun sensorToDisplay(sensorOrientation: Int, displayDegrees: Int, front: Boolean): Int =
        if (front) (sensorOrientation + displayDegrees) % 360
        else (sensorOrientation - displayDegrees + 360) % 360

    fun displayToSensor(u: Float, v: Float, rotation: Int, mirrored: Boolean): Pt {
        val x = if (mirrored) 1 - u else u
        return when (rotation) {
            90 -> Pt(v, 1 - x)
            180 -> Pt(1 - x, 1 - v)
            270 -> Pt(1 - v, x)
            else -> Pt(x, v)
        }
    }

    fun sensorToDisplay(x: Float, y: Float, rotation: Int, mirrored: Boolean): Pt {
        val p = when (rotation) {
            90 -> Pt(1 - y, x)
            180 -> Pt(1 - x, 1 - y)
            270 -> Pt(y, 1 - x)
            else -> Pt(x, y)
        }
        return if (mirrored) Pt(1 - p.x, p.y) else p
    }

    /** EXIF/JPEG orientation to request, depending on how the phone is held (0, 90, 180, 270). */
    fun jpegOrientation(sensorOrientation: Int, deviceDegrees: Int, front: Boolean): Int =
        (sensorOrientation + (if (front) -deviceDegrees else deviceDegrees) + 360) % 360

    /**
     * TextureView.getBitmap() ignores the display transform: the image comes out in the phone's natural
     * orientation. Returns the natural point matching a point of the displayed image.
     */
    fun displayToNatural(u: Float, v: Float, displayDegrees: Int): Pt = when (displayDegrees) {
        90 -> Pt(1 - v, u)
        180 -> Pt(1 - u, 1 - v)
        270 -> Pt(v, 1 - u)
        else -> Pt(u, v)
    }

    /** Part (left, top, right, bottom) of a [w]×[h] area actually visible in a stream of aspect ratio [ratio]. */
    fun centerCrop(w: Int, h: Int, ratio: Double): IntArray {
        val own = w.toDouble() / h
        return if (ratio > own) {
            val ch = (w / ratio).toInt()
            intArrayOf(0, (h - ch) / 2, w, (h - ch) / 2 + ch)
        } else {
            val cw = (h * ratio).toInt()
            intArrayOf((w - cw) / 2, 0, (w - cw) / 2 + cw, h)
        }
    }
}
