package app.aube.camera

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Exposition semi-automatique logicielle.
 *
 * Camera2 ne connaît que « tout auto » ou « tout manuel ». Dès que l'utilisateur fixe la vitesse OU les ISO,
 * on coupe l'AE du téléphone et on ajuste l'autre paramètre ici, d'après la luminance de l'aperçu.
 * L'exposition est manipulée comme un produit « temps (ns) × ISO », l'ouverture d'un téléphone étant fixe.
 */
object Expo {
    /** Gris moyen à 18 %, en lumière linéaire. */
    const val GREY = 0.18

    /** Au-delà, l'aperçu saccaderait : on simule la pose longue en montant les ISO de l'aperçu. */
    const val MAX_PREVIEW_NS = 66_666_667L

    class Solved(val ns: Long, val iso: Int, val outOfRange: Boolean)

    /** Écart en IL entre la luminance mesurée et le gris moyen (positif = trop clair). */
    fun meterEv(linear: Double): Double = log2(linear.coerceIn(0.0005, 1.0) / GREY)

    fun product(ns: Long, iso: Int): Double = ns.toDouble() * iso

    /** Prochain produit visé, à partir de l'exposition réellement appliquée à l'image mesurée. */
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

    // Un sixième d'IL de tolérance, pour ne pas clignoter à la limite exacte de la plage.
    private fun outside(v: Double, lo: Double, hi: Double) = v < lo * 0.89 || v > hi * 1.12

    /** Couple (ns, iso) d'aperçu qui reproduit le rendu de la photo tout en restant fluide. */
    fun forPreview(ns: Long, iso: Int, isoRange: IntRange): Pair<Long, Int> {
        if (ns <= MAX_PREVIEW_NS) return ns to iso
        val boosted = (product(ns, iso) / MAX_PREVIEW_NS).roundToInt().coerceIn(isoRange)
        return MAX_PREVIEW_NS to boosted
    }

    /** Convertit une correction en tiers d'IL vers les pas natifs de l'AE du téléphone. */
    fun evToSteps(thirds: Int, step: Double, range: IntRange): Int =
        if (step <= 0) 0 else (thirds / 3.0 / step).roundToInt().coerceIn(range)
}
