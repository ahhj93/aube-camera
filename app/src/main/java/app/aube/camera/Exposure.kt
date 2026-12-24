package app.aube.camera

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Software semi-automatic exposure.
 *
 * Camera2 only knows "all auto" or "all manual". As soon as the user sets the shutter speed OR the ISO,
 * the phone's AE is turned off and the other parameter is adjusted here, from the preview luminance.
 * Exposure is handled as a "time (ns) × ISO" product, since a phone's aperture is fixed.
 */
object Expo {
    /** 18% middle grey, in linear light. */
    const val GREY = 0.18

    /** Beyond this the preview would stutter: long exposures are simulated by raising the preview ISO. */
    const val MAX_PREVIEW_NS = 66_666_667L

    class Solved(val ns: Long, val iso: Int, val outOfRange: Boolean)

    /** Offset in EV between the measured luminance and middle grey (positive = too bright). */
    fun meterEv(linear: Double): Double = log2(linear.coerceIn(0.0005, 1.0) / GREY)

    fun product(ns: Long, iso: Int): Double = ns.toDouble() * iso

    /** Next target product, based on the exposure actually applied to the measured frame. */
    fun step(measuredProduct: Double, meterEv: Double, targetEv: Double): Double {
        val error = targetEv - meterEv
        if (abs(error) < 0.08) return measuredProduct
        return measuredProduct * 2.0.pow((error * 0.7).coerceIn(-2.0, 2.0))
    }

    fun solve(product: Double, fixedNs: Long?, fixedIso: Int?, nsRange: LongRange, isoRange: IntRange): Solved {
        if (fixedNs != null && fixedIso != null) {
            return Solved(fixedNs.coerceIn(nsRange), fixedIso.coerceIn(isoRange), false)
        }
        if (fixedNs != null) {
            val ns = fixedNs.coerceIn(nsRange)
            val iso = product / ns
            return Solved(ns, iso.roundToInt().coerceIn(isoRange), outside(iso, isoRange.first.toDouble(), isoRange.last.toDouble()))
        }
        val iso = (fixedIso ?: isoRange.first).coerceIn(isoRange)
        val ns = product / iso
        return Solved(ns.roundToLong().coerceIn(nsRange), iso, outside(ns, nsRange.first.toDouble(), nsRange.last.toDouble()))
    }

    // 1/6 EV of tolerance, so the value does not blink right at the edge of the range.
    private fun outside(v: Double, lo: Double, hi: Double) = v < lo * 0.89 || v > hi * 1.12

    /** Preview (ns, iso) pair that looks like the photo while staying smooth. */
    fun forPreview(ns: Long, iso: Int, isoRange: IntRange): Pair<Long, Int> {
        if (ns <= MAX_PREVIEW_NS) return ns to iso
        val boosted = (product(ns, iso) / MAX_PREVIEW_NS).roundToInt().coerceIn(isoRange)
        return MAX_PREVIEW_NS to boosted
    }

    /** Converts a compensation in 1/3 EV to the native steps of the phone's AE. */
    fun evToSteps(thirds: Int, step: Double, range: IntRange): Int =
        if (step <= 0) 0 else (thirds / 3.0 / step).roundToInt().coerceIn(range)
}
