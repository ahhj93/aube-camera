package app.aube.camera

import kotlin.math.pow

/** Balance des blancs en kelvins, à partir de l'étalonnage du capteur (même principe que le DNG). */
object ColorMath {
    /** Chromaticité (x, y) d'une source : lumière du jour CIE au-dessus de 4000 K, corps noir en dessous. */
    fun chromaticity(kelvin: Int): Pair<Double, Double> {
        val t = kelvin.toDouble().coerceIn(1667.0, 25000.0)
        if (t >= 4000) {
            val x = if (t <= 7000) -4.6070e9 / t.pow(3) + 2.9678e6 / t.pow(2) + 0.09911e3 / t + 0.244063
            else -2.0064e9 / t.pow(3) + 1.9018e6 / t.pow(2) + 0.24748e3 / t + 0.237040
            return x to (-3.0 * x * x + 2.870 * x - 0.275)
        }
        val x = -0.2661239e9 / t.pow(3) - 0.2343589e6 / t.pow(2) + 0.8776956e3 / t + 0.179910
        val y = if (t <= 2222) -1.1063814 * x.pow(3) - 1.34811020 * x * x + 2.18555832 * x - 0.20219683
        else -0.9549476 * x.pow(3) - 1.37418593 * x * x + 2.09137015 * x - 0.16748867
        return x to y
    }

    /** Température des illuminants de référence (codes EXIF) utilisés par les étalonnages de capteur. */
    fun illuminantKelvin(code: Int): Int = when (code) {
        3, 17 -> 2856 // tungstène, illuminant A
        2, 14 -> 4200 // fluorescent
        23 -> 5003
        1, 4, 9, 18, 20 -> 5503
        10, 19, 21 -> 6504
        11, 22 -> 7504
        else -> 5503
    }

    /**
     * Gains (R, V, B) neutralisant une source à [kelvin]. [m1] et [m2] sont les matrices 3×3 (par lignes)
     * XYZ → capteur, valables à [k1] et [k2] kelvins.
     */
    fun gains(kelvin: Int, m1: DoubleArray, k1: Int, m2: DoubleArray?, k2: Int): DoubleArray {
        val (x, y) = chromaticity(kelvin)
        val xyz = doubleArrayOf(x / y, 1.0, (1 - x - y) / y)
        // Interpolation en température inverse, comme le prescrit la spécification DNG.
        val w = if (m2 == null || k1 == k2) 1.0
        else ((1.0 / kelvin - 1.0 / k2) / (1.0 / k1 - 1.0 / k2)).coerceIn(0.0, 1.0)
        val rgb = DoubleArray(3) { r ->
            (0..2).sumOf { c ->
                val a = m1[r * 3 + c]
                val m = if (m2 == null) a else a * w + m2[r * 3 + c] * (1 - w)
                m * xyz[c]
            }.coerceAtLeast(1e-3)
        }
        val g = doubleArrayOf(rgb[1] / rgb[0], 1.0, rgb[1] / rgb[2])
        val min = g.minOrNull() ?: 1.0
        // Un gain inférieur à 1 teinterait les hautes lumières.
        return DoubleArray(3) { (g[it] / min).coerceIn(1.0, 8.0) }
    }

    /**
     * Courbe de rendu (entrée linéaire → sortie affichée, points x,y alternés).
     * [contrast] > 0 creuse la courbe en S, < 0 l'adoucit.
     */
    fun toneCurve(contrast: Double, points: Int): FloatArray {
        val out = FloatArray(points * 2)
        for (i in 0 until points) {
            // Points resserrés dans les ombres, là où la courbe gamma tourne le plus.
            val x = (i / (points - 1.0)).pow(2.2)
            val s = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055
            val curve = s * s * (3 - 2 * s)
            out[i * 2] = x.toFloat()
            out[i * 2 + 1] = (s + contrast * (curve - s)).coerceIn(0.0, 1.0).toFloat()
        }
        return out
    }
}
