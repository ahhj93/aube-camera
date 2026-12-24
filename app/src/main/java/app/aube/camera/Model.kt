package app.aube.camera

import android.content.SharedPreferences
import kotlin.math.abs
import kotlin.math.ln
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class ShootMode(val label: String, val title: String, val help: String, val needsManual: Boolean) {
    AUTO("A+", "Scène intelligente auto", "L'appareil choisit tous les réglages.\nCadrez, déclenchez.", false),
    FV("Fv", "Priorité flexible", "Vitesse et ISO : laissez chacun sur AUTO\nou fixez l'un, l'autre, ou les deux.", true),
    P("P", "Programme auto", "Exposition automatique. ISO, correction,\nbalance des blancs et AF restent réglables.", false),
    TV("Tv", "Priorité vitesse", "Vous fixez la vitesse d'obturation,\nl'appareil ajuste la sensibilité ISO.", true),
    M("M", "Exposition manuelle", "Vous fixez la vitesse et les ISO. L'échelle\nindique l'écart avec l'exposition mesurée.", true),
}

enum class Drive { SINGLE, BURST, TIMER10, TIMER2 }
enum class AfOp { ONE_SHOT, SERVO, MF }
enum class AfArea { FACE, POINT, WHOLE }
enum class Metering { EVALUATIVE, SPOT, CENTER }
enum class Flash { OFF, AUTO, ON }
enum class Quality { L, M, S, RAW_L }
enum class Style { STANDARD, LANDSCAPE, NEUTRAL, MONO }
enum class Wb { AUTO, SUN, SHADE, CLOUD, TUNGSTEN, FLUO, KELVIN }
enum class Grid { OFF, G3X3, G6X4, DIAG }
enum class Aspect(val label: String, val ratio: Double) {
    R4_3("4:3", 4.0 / 3), R3_2("3:2", 1.5), R16_9("16:9", 16.0 / 9), R1_1("1:1", 1.0)
}

/** Réglage actuellement piloté par la molette et la réglette tactile. */
enum class Param { SPEED, ISO, EV, FOCUS }

/** Échelles normalisées au tiers de diaphragme, avec la notation habituelle des boîtiers. */
object Stops {
    class Speed(val label: String, val ns: Long)

    val speeds: List<Speed> = buildList {
        for ((l, s) in listOf(
            "30\"" to 30.0, "25\"" to 25.0, "20\"" to 20.0, "15\"" to 15.0, "13\"" to 13.0, "10\"" to 10.0,
            "8\"" to 8.0, "6\"" to 6.0, "5\"" to 5.0, "4\"" to 4.0, "3\"2" to 3.2, "2\"5" to 2.5,
            "2\"" to 2.0, "1\"6" to 1.6, "1\"3" to 1.3, "1\"" to 1.0, "0\"8" to 0.8, "0\"6" to 0.6,
            "0\"5" to 0.5, "0\"4" to 0.4, "0\"3" to 0.3,
        )) add(Speed(l, (s * 1e9).toLong()))
        for (d in intArrayOf(
            4, 5, 6, 8, 10, 13, 15, 20, 25, 30, 40, 50, 60, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640,
            800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000,
        )) add(Speed("1/$d", 1_000_000_000L / d))
    }

    val isos: List<Int> = listOf(
        50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200,
        4000, 5000, 6400, 8000, 10000, 12800, 16000, 20000, 25600,
    )

    fun nearestSpeed(ns: Long, among: List<Speed> = speeds): Speed =
        among.minByOrNull { abs(ln(it.ns.toDouble() / ns.coerceAtLeast(1))) } ?: speeds[36]

    fun nearestIso(iso: Int, among: List<Int> = isos): Int =
        among.minByOrNull { abs(ln(it.toDouble() / iso.coerceAtLeast(1))) } ?: 100

    /** « +1 1/3 », « -2/3 », « ±0 » à partir de tiers de diaphragme. */
    fun evLabel(thirds: Int): String {
        if (thirds == 0) return "±0"
        val sign = if (thirds > 0) "+" else "-"
        val a = abs(thirds)
        val whole = a / 3
        val frac = when (a % 3) { 1 -> "1/3"; 2 -> "2/3"; else -> "" }
        return sign + listOf(if (whole > 0) "$whole" else "", frac).filter { it.isNotEmpty() }.joinToString(" ")
    }
}

/** Réglages persistants ; les valeurs sont gardées en mémoire car l'affichage les lit à chaque image. */
class Settings(private val sp: SharedPreferences) {
    var mode by enumPref("mode", ShootMode.P)
    var drive by enumPref("drive", Drive.SINGLE)
    var afOp by enumPref("afOp", AfOp.ONE_SHOT)
    var afArea by enumPref("afArea", AfArea.POINT)
    var metering by enumPref("metering", Metering.EVALUATIVE)
    var flash by enumPref("flash", Flash.OFF)
    var quality by enumPref("quality", Quality.L)
    var aspect by enumPref("aspect", Aspect.R4_3)
    var style by enumPref("style", Style.STANDARD)
    var wb by enumPref("wb", Wb.AUTO)
    var grid by enumPref("grid", Grid.OFF)

    var kelvin by intPref("kelvin", 5200)
    /** Correction d'exposition, en tiers de diaphragme. */
    var ev by intPref("ev", 0)
    /** Vitesse des modes Tv et M, en ns ; 0 = jamais réglée (reprise de la mesure au premier usage). */
    var speedNs by longPref("speedNs", 0L)
    /** ISO des modes P et Tv ; 0 = AUTO. */
    var iso by intPref("iso", 0)
    /** ISO du mode M ; 0 = AUTO, -1 = jamais réglé. */
    var mIso by intPref("mIso", -1)
    var fvSpeedNs by longPref("fvSpeedNs", 0L)
    var fvIso by intPref("fvIso", 0)

    var touchShutter by boolPref("touchShutter", false)
    var beep by boolPref("beep", true)
    var haptic by boolPref("haptic", true)
    var level by boolPref("level", true)
    var rgbHistogram by boolPref("rgbHistogram", false)
    var peaking by boolPref("peaking", true)
    var reviewSec by intPref("reviewSec", 2)
    var info by intPref("info", 0)
    var cameraId by stringPref("cameraId", "")
    var fileNo by intPref("fileNo", 0)

    val auto get() = mode == ShootMode.AUTO

    /** Vitesse imposée par l'utilisateur dans le mode courant, ou null si automatique. */
    fun fixedNs(): Long? = when (mode) {
        ShootMode.AUTO, ShootMode.P -> null
        ShootMode.FV -> fvSpeedNs.takeIf { it > 0 }
        ShootMode.TV, ShootMode.M -> speedNs.takeIf { it > 0 }
    }

    /** ISO choisi dans le mode courant ; 0 = AUTO. */
    var isoChoice: Int
        get() = when (mode) { ShootMode.AUTO -> 0; ShootMode.FV -> fvIso; ShootMode.M -> mIso.coerceAtLeast(0); else -> iso }
        set(v) = when (mode) { ShootMode.AUTO -> {}; ShootMode.FV -> fvIso = v; ShootMode.M -> mIso = v; else -> iso = v }

    fun fixedIso(): Int? = isoChoice.takeIf { it > 0 }

    /** Remet les réglages de prise de vue par défaut, sans toucher à la numérotation des fichiers. */
    fun reset() {
        mode = ShootMode.P; drive = Drive.SINGLE; afOp = AfOp.ONE_SHOT; afArea = AfArea.POINT
        metering = Metering.EVALUATIVE; flash = Flash.OFF; quality = Quality.L; aspect = Aspect.R4_3
        style = Style.STANDARD; wb = Wb.AUTO; grid = Grid.OFF; kelvin = 5200; ev = 0; speedNs = 0; iso = 0; mIso = -1
        fvSpeedNs = 0; fvIso = 0; touchShutter = false; beep = true; haptic = true; level = true
        rgbHistogram = false; peaking = true; reviewSec = 2; info = 0; cameraId = ""
    }

    private inline fun <reified E : Enum<E>> enumPref(key: String, def: E): ReadWriteProperty<Any?, E> =
        Cached(enumValues<E>().firstOrNull { it.name == sp.getString(key, null) } ?: def) {
            sp.edit().putString(key, it.name).apply()
        }

    private fun intPref(key: String, def: Int) = Cached(sp.getInt(key, def)) { sp.edit().putInt(key, it).apply() }
    private fun longPref(key: String, def: Long) = Cached(sp.getLong(key, def)) { sp.edit().putLong(key, it).apply() }
    private fun boolPref(key: String, def: Boolean) = Cached(sp.getBoolean(key, def)) { sp.edit().putBoolean(key, it).apply() }
    private fun stringPref(key: String, def: String) = Cached(sp.getString(key, def) ?: def) { sp.edit().putString(key, it).apply() }

    private class Cached<T>(@Volatile private var v: T, private val save: (T) -> Unit) : ReadWriteProperty<Any?, T> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = v
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            if (v != value) { v = value; save(value) }
        }
    }
}
