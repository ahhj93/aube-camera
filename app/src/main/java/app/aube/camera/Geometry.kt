package app.aube.camera

/** Conversions entre l'image affichée, l'orientation naturelle du téléphone et le capteur. Coordonnées 0..1. */
object Geometry {
    class Pt(val x: Float, val y: Float)

    /** Rotation horaire à appliquer à l'image du capteur pour qu'elle soit droite à l'écran. */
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

    /** Orientation EXIF/JPEG à demander, selon la façon dont le téléphone est tenu (0, 90, 180, 270). */
    fun jpegOrientation(sensorOrientation: Int, deviceDegrees: Int, front: Boolean): Int =
        (sensorOrientation + (if (front) -deviceDegrees else deviceDegrees) + 360) % 360

    /**
     * TextureView.getBitmap() ignore la transformation d'affichage : l'image sort dans l'orientation naturelle
     * du téléphone. Renvoie le point naturel correspondant à un point de l'image affichée.
     */
    fun displayToNatural(u: Float, v: Float, displayDegrees: Int): Pt = when (displayDegrees) {
        90 -> Pt(1 - v, u)
        180 -> Pt(1 - u, 1 - v)
        270 -> Pt(v, 1 - u)
        else -> Pt(u, v)
    }

    /** Portion (gauche, haut, droite, bas) d'une zone [w]×[h] réellement visible dans un flux de ratio [ratio]. */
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
