package app.aube.camera

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/** Mesure la lumière, l'histogramme et les contours nets de l'aperçu. Hors du fil d'interface. */
class Analyzer {
    class Result(
        val linear: Double,
        /** 4 × 64 classes : luminance, rouge, vert, bleu. */
        val hist: Array<IntArray>,
        /** Image ARGB des contours nets, dans l'orientation de l'écran, ou null. */
        val peaking: IntArray?,
        val width: Int,
        val height: Int,
    )

    private val toLinear = DoubleArray(256) {
        val s = it / 255.0
        if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    /**
     * [px] est une image [nw]×[nh] dans l'orientation naturelle du téléphone, affichée après rotation de
     * [displayDegrees]. ([mu], [mv]) est le point de mesure en coordonnées écran.
     */
    fun run(px: IntArray, nw: Int, nh: Int, displayDegrees: Int, metering: Metering, mu: Float, mv: Float, peaking: Boolean): Result {
        val swap = displayDegrees % 180 != 0
        val w = if (swap) nh else nw
        val h = if (swap) nw else nh
        val hist = Array(4) { IntArray(64) }
        val luma = IntArray(w * h)
        var sum = 0.0
        var weights = 0.0
        for (y in 0 until h) {
            val v = (y + 0.5f) / h
            for (x in 0 until w) {
                val u = (x + 0.5f) / w
                val n = when (displayDegrees) {
                    90 -> x * nw + (nw - 1 - y)
                    180 -> (nh - 1 - y) * nw + (nw - 1 - x)
                    270 -> (nh - 1 - x) * nw + y
                    else -> y * nw + x
                }
                val p = px[n]
                val r = p shr 16 and 255
                val g = p shr 8 and 255
                val b = p and 255
                val l = (r * 54 + g * 183 + b * 19) shr 8
                luma[y * w + x] = l
                hist[0][l shr 2]++; hist[1][r shr 2]++; hist[2][g shr 2]++; hist[3][b shr 2]++
                val weight = weight(metering, u, v, mu, mv)
                sum += weight * (0.2126 * toLinear[r] + 0.7152 * toLinear[g] + 0.0722 * toLinear[b])
                weights += weight
            }
        }
        return Result(if (weights > 0) sum / weights else 0.0, hist, if (peaking) edges(luma, w, h) else null, w, h)
    }

    private fun weight(m: Metering, u: Float, v: Float, mu: Float, mv: Float): Double = when (m) {
        // Évaluative : toute l'image, avec un avantage au collimateur actif.
        Metering.EVALUATIVE -> 1.0 + 2.0 * exp(-(sq(u - mu) + sq(v - mv)) / 0.06)
        Metering.SPOT -> if (sq(u - mu) + sq((v - mv) * 0.75f) < 0.0036) 1.0 else 0.0
        Metering.CENTER -> exp(-(sq(u - 0.5f) + sq(v - 0.5f)) / 0.07) + 0.05
    }

    private fun sq(a: Float) = (a * a).toDouble()

    private fun edges(l: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val g = abs(l[i + 1] - l[i - 1]) + abs(l[i + w] - l[i - w])
            if (g > 70) out[i] = 0xFFFF3B30.toInt()
        }
        return out
    }
}
