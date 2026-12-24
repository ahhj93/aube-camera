package app.aube.camera

import kotlin.math.pow

/** Kelvin white balance, based on the sensor calibration (same principle as DNG). */
object ColorMath {
    /** Chromaticity (x, y) of a light source: CIE daylight above 4000 K, black body below. */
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

    /** Temperature of the reference illuminants (EXIF codes) used by sensor calibrations. */
    fun illuminantKelvin(code: Int): Int = when (code) {
        3, 17 -> 2856 // tungsten, illuminant A
        2, 14 -> 4200 // fluorescent
        23 -> 5003
        1, 4, 9, 18, 20 -> 5503
        10, 19, 21 -> 6504
        11, 22 -> 7504
        else -> 5503
    }

    /**
     * Gains (R, G, B) that neutralize a light source at [kelvin]. [m1] and [m2] are the 3×3 (row-major)
     * XYZ → sensor matrices, valid at [k1] and [k2] kelvins.
     */
    fun gains(kelvin: Int, m1: DoubleArray, k1: Int, m2: DoubleArray?, k2: Int): DoubleArray {
        val (x, y) = chromaticity(kelvin)
        val xyz = doubleArrayOf(x / y, 1.0, (1 - x - y) / y)
        // Interpolation in inverse temperature, as required by the DNG specification.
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
        // A gain below 1 would tint the highlights.
        return DoubleArray(3) { (g[it] / min).coerceIn(1.0, 8.0) }
    }

    /**
     * Tone curve (linear input → display output, alternating x,y points).
     * [contrast] > 0 deepens the S-curve, < 0 softens it.
     */
    fun toneCurve(contrast: Double, points: Int): FloatArray {
        val out = FloatArray(points * 2)
        for (i in 0 until points) {
            // Points are denser in the shadows, where the gamma curve bends the most.
            val x = (i / (points - 1.0)).pow(2.2)
            val s = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055
            val curve = s * s * (3 - 2 * s)
            out[i * 2] = x.toFloat()
            out[i * 2 + 1] = (s + contrast * (curve - s)).coerceIn(0.0, 1.0).toFloat()
        }
        return out
    }
}
