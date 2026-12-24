package app.aube.camera

import app.aube.camera.ui.C
import app.aube.camera.ui.Ic
import android.graphics.Color

class Opt(val label: String, val icon: Ic? = null, val short: String = label, val enabled: Boolean = true)

/** Un réglage à choix, partagé tel quel par l'écran Q et par les menus. */
class Setting(
    val title: String,
    val options: () -> List<Opt>,
    val get: () -> Int,
    val set: (Int) -> Unit,
    /** Raison pour laquelle le réglage est indisponible, ou null. */
    val blocked: () -> String? = { null },
) {
    val current: Opt? get() = options().getOrNull(get())

    /** Passe à l'option disponible suivante dans la direction donnée. */
    fun step(delta: Int) {
        if (blocked() != null || delta == 0) return
        val o = options()
        val dir = if (delta > 0) 1 else -1
        var i = get()
        repeat(kotlin.math.abs(delta)) {
            var j = i + dir
            while (j in o.indices && !o[j].enabled) j += dir
            if (j in o.indices) i = j
        }
        if (i != get()) set(i)
    }
}

sealed class Row(val title: String) {
    class Choice(val setting: Setting) : Row(setting.title)
    class Action(title: String, val confirm: String? = null, val run: () -> Unit) : Row(title)
    class Info(title: String, val value: () -> String) : Row(title)
}

class Tab(val icon: Ic?, val short: String, val name: String, val color: Int, val pages: List<List<Row>>)

/** Tous les réglages de l'application, avec leurs contraintes matérielles. */
class Catalog(
    private val s: Settings,
    private val caps: () -> CameraCaps?,
    private val cameras: () -> List<CameraCaps>,
    /** Le paramètre vaut true si la session caméra doit être recréée. */
    private val changed: (Boolean) -> Unit,
    private val openPlayback: () -> Unit,
    private val modeChosen: (ShootMode) -> Unit,
) {
    private inline fun <reified E : Enum<E>> choice(
        title: String, crossinline get: () -> E, crossinline set: (E) -> Unit, reopen: Boolean = false,
        noinline blocked: () -> String? = { null }, crossinline opt: (E) -> Opt,
    ): Setting {
        val values = enumValues<E>()
        return Setting(title, { values.map { opt(it) } }, { get().ordinal }, { set(values[it]); changed(reopen) }, blocked)
    }

    private fun toggle(title: String, get: () -> Boolean, set: (Boolean) -> Unit, icons: Pair<Ic, Ic>? = null, blocked: () -> String? = { null }) =
        Setting(title, { listOf(Opt("Désactivé", icons?.first, "OFF"), Opt("Activé", icons?.second, "ON")) },
            { if (get()) 1 else 0 }, { set(it == 1); changed(false) }, blocked)

    private val autoOnly = { if (s.auto) "Réglage automatique en mode A+" else null }

    val afArea = choice("Zone AF", { s.afArea }, { s.afArea = it }, blocked = {
        when {
            s.auto -> "Réglage automatique en mode A+"
            caps()?.let { !it.hasAf || !it.afRegions } == true -> "Cet objectif ne permet pas de choisir le collimateur"
            else -> null
        }
    }) {
        when (it) {
            AfArea.FACE -> Opt("Visage + suivi", Ic.AF_FACE, enabled = (caps()?.faces ?: 0) != 0)
            AfArea.POINT -> Opt("AF 1 collimateur", Ic.AF_POINT)
            AfArea.WHOLE -> Opt("AF zone entière", Ic.AF_WHOLE)
        }
    }

    val afOp = choice("Opération AF", { s.afOp }, { s.afOp = it }, blocked = {
        if (s.auto) "Réglage automatique en mode A+"
        else if (caps()?.hasAf == false) "Objectif à mise au point fixe" else null
    }) {
        when (it) {
            AfOp.ONE_SHOT -> Opt("AF One-Shot", short = "ONE\nSHOT")
            AfOp.SERVO -> Opt("AF Servo", short = "SERVO", enabled = caps()?.hasContinuousAf == true)
            AfOp.MF -> Opt("Mise au point manuelle", short = "MF", enabled = caps()?.manualFocus == true)
        }
    }

    val drive = choice("Mode d'acquisition", { s.drive }, { s.drive = it }) {
        when (it) {
            Drive.SINGLE -> Opt("Vue par vue", Ic.SINGLE)
            Drive.BURST -> Opt("Prise de vue en rafale", Ic.BURST)
            Drive.TIMER10 -> Opt("Retardateur 10 s", Ic.TIMER10)
            Drive.TIMER2 -> Opt("Retardateur 2 s", Ic.TIMER2)
        }
    }

    val metering = choice("Mode de mesure", { s.metering }, { s.metering = it }, blocked = autoOnly) {
        when (it) {
            Metering.EVALUATIVE -> Opt("Mesure évaluative", Ic.METER_EVAL)
            Metering.SPOT -> Opt("Mesure spot", Ic.METER_SPOT)
            Metering.CENTER -> Opt("Mesure pondérée centrale", Ic.METER_CENTER)
        }
    }

    val quality = choice("Qualité d'image", { s.quality }, { s.quality = it }, reopen = true) { q ->
        val size = caps()?.photoSize(q, s.aspect)
        val mp = size?.let { " — %.1f M (%d×%d)".format(it.width * it.height / 1e6, it.width, it.height) } ?: " — indisponible"
        val name = if (q == Quality.RAW_L) "RAW+L" else q.name
        Opt(name + mp, short = if (q == Quality.RAW_L) "RAW\n+L" else "◢ $name", enabled = size != null)
    }

    val aspect = choice("Format d'image", { caps()?.aspectOr(s.aspect) ?: s.aspect }, { s.aspect = it }, reopen = true) {
        Opt(it.label, enabled = caps()?.aspects?.contains(it) ?: false)
    }

    val wb = choice("Balance des blancs", { s.wb }, { s.wb = it }, blocked = autoOnly) {
        fun has(mode: Int) = caps()?.awbModes?.contains(mode) ?: false
        when (it) { // valeurs de CameraMetadata.CONTROL_AWB_MODE_*
            Wb.AUTO -> Opt("Auto", short = "AWB")
            Wb.SUN -> Opt("Lumière du jour, env. 5200 K", Ic.SUN, enabled = has(5))
            Wb.SHADE -> Opt("Ombre, env. 7000 K", Ic.SHADE, enabled = has(8))
            Wb.CLOUD -> Opt("Nuageux, env. 6000 K", Ic.CLOUD, enabled = has(6))
            Wb.TUNGSTEN -> Opt("Tungstène, env. 3200 K", Ic.BULB, enabled = has(2))
            Wb.FLUO -> Opt("Lumière fluo blanche, env. 4000 K", Ic.TUBE, enabled = has(3))
            Wb.KELVIN -> Opt("Température de couleur : ${s.kelvin} K", short = "K", enabled = caps()?.kelvin == true)
        }
    }

    private val kelvins = (2500..10000 step 100).toList()
    val kelvin = Setting("Température de couleur", { kelvins.map { Opt("$it K") } },
        { ((s.kelvin - 2500) / 100).coerceIn(kelvins.indices) },
        { s.kelvin = kelvins[it]; s.wb = Wb.KELVIN; changed(false) },
        { if (s.auto) "Réglage automatique en mode A+" else if (caps()?.kelvin != true) "Non pris en charge par ce capteur" else null })

    val style = choice("Style d'image", { s.style }, { s.style = it }, blocked = autoOnly) {
        val curve = (caps()?.tonePoints ?: 0) >= 16
        when (it) {
            Style.STANDARD -> Opt("Standard", Ic.STYLE_S)
            Style.LANDSCAPE -> Opt("Paysage (contrasté)", Ic.STYLE_L, enabled = curve)
            Style.NEUTRAL -> Opt("Neutre (doux)", Ic.STYLE_N, enabled = curve)
            Style.MONO -> Opt("Monochrome", Ic.STYLE_M, enabled = caps()?.mono == true)
        }
    }

    val flash = choice("Flash", { s.flash }, { s.flash = it }, blocked = {
        if (caps()?.flash == false) "Cet objectif n'a pas de flash" else null
    }) {
        when (it) {
            Flash.OFF -> Opt("Flash désactivé", Ic.FLASH_OFF)
            // Sans AE automatique, l'appareil ne peut pas décider seul de l'éclair.
            Flash.AUTO -> Opt("Flash automatique", Ic.FLASH_AUTO, enabled = caps()?.manualSensor != true || (s.fixedNs() == null && s.fixedIso() == null))
            Flash.ON -> Opt("Flash forcé", Ic.FLASH)
        }
    }

    val lens = Setting("Objectif",
        { cameras().map { Opt(if (it.front) "Caméra avant" else "Arrière ${it.lensLabel} ${PhotoStore.apertureLabel(it.aperture)}", Ic.FLIP, it.lensLabel) } },
        { cameras().indexOfFirst { it.id == caps()?.id }.coerceAtLeast(0) },
        { s.cameraId = cameras()[it].id; changed(true) },
        { if (cameras().size < 2) "Un seul objectif disponible" else null })

    val touchShutter = toggle("Déclenchement tactile", { s.touchShutter }, { s.touchShutter = it }, Ic.TOUCH_OFF to Ic.TOUCH)

    /** Réglages accessibles d'un geste, dans l'ordre des colonnes gauche puis droite. */
    val left = listOf(afArea, afOp, drive, metering, quality)
    val right = listOf(wb, style, flash, lens)

    private val mode = Setting("Mode de prise de vue",
        { ShootMode.values().map { Opt("${it.label}  ${it.title}", enabled = !it.needsManual || caps()?.manualSensor == true) } },
        { s.mode.ordinal }, { modeChosen(ShootMode.values()[it]) })

    private val evs = (-9..9).toList()
    private val ev = Setting("Correction d'exposition", { evs.map { Opt("${Stops.evLabel(it)} IL") } },
        { (s.ev + 9).coerceIn(evs.indices) }, { s.ev = evs[it]; changed(false) }, autoOnly)

    private val iso = Setting("Sensibilité ISO",
        { listOf(Opt("AUTO")) + caps()?.isos.orEmpty().map { Opt("$it") } },
        { if (s.isoChoice == 0 || caps()?.manualSensor != true) 0 else (caps()?.isos?.indexOf(s.isoChoice) ?: -1) + 1 },
        { i -> s.isoChoice = if (i == 0) 0 else caps()?.isos?.getOrNull(i - 1) ?: 0; changed(false) },
        { if (s.auto) "Réglage automatique en mode A+" else if (caps()?.manualSensor != true) "Non pris en charge par ce capteur" else null })

    private val reviewTimes = listOf(0, 2, 4, 8)
    private val review = Setting("Durée de revue",
        { reviewTimes.map { Opt(if (it == 0) "Arrêt" else "$it s") } },
        { reviewTimes.indexOf(s.reviewSec).coerceAtLeast(0) }, { s.reviewSec = reviewTimes[it]; changed(false) })

    private val grid = choice("Quadrillage", { s.grid }, { s.grid = it }) {
        Opt(when (it) { Grid.OFF -> "Arrêt"; Grid.G3X3 -> "3×3"; Grid.G6X4 -> "6×4"; Grid.DIAG -> "3×3 + diagonales" })
    }

    private val histogram = Setting("Histogramme", { listOf(Opt("Luminosité"), Opt("RVB")) },
        { if (s.rgbHistogram) 1 else 0 }, { s.rgbHistogram = it == 1; changed(false) })

    private val peaking = toggle("Repères MF (contours nets)", { s.peaking }, { s.peaking = it }) {
        if (caps()?.manualFocus != true) "Mise au point manuelle indisponible" else null
    }

    private fun yes(b: Boolean) = if (b) "Oui" else "Non"

    fun tabs(): List<Tab> = listOf(
        Tab(Ic.CAMERA, "", "PRISE DE VUE", C.RED, listOf(
            listOf(mode, quality, aspect, drive, flash, lens).map { Row.Choice(it) },
            listOf(ev, iso, metering, wb, kelvin, style).map { Row.Choice(it) },
            listOf(touchShutter, review).map { Row.Choice(it) },
        )),
        Tab(null, "AF", "AUTOFOCUS", Color.parseColor("#C23BC0"), listOf(
            listOf(afOp, afArea, peaking).map { Row.Choice(it) },
        )),
        Tab(Ic.PLAY, "", "LECTURE", Color.parseColor("#2F7DE1"), listOf(
            listOf(Row.Action("Lire les images", run = openPlayback), Row.Choice(histogram)),
        )),
        Tab(Ic.WRENCH, "", "CONFIGURATION", Color.parseColor("#D9A400"), listOf(
            listOf(
                Row.Choice(grid),
                Row.Choice(toggle("Niveau électronique", { s.level }, { s.level = it })),
                Row.Choice(toggle("Signal sonore", { s.beep }, { s.beep = it })),
                Row.Choice(toggle("Vibration des molettes", { s.haptic }, { s.haptic = it })),
                Row.Action("Réinitialiser les réglages", "Rétablir tous les réglages par défaut ?") { s.reset(); changed(true) },
            ),
            listOf(
                Row.Info("Niveau Camera2") { caps()?.levelLabel ?: "--" },
                Row.Info("Vitesse et ISO manuels") { yes(caps()?.manualSensor == true) },
                Row.Info("Mise au point manuelle") { yes(caps()?.manualFocus == true) },
                Row.Info("RAW (DNG)") { yes(caps()?.rawSize != null) },
                Row.Info("Plage de vitesses") { caps()?.speeds?.takeIf { it.isNotEmpty() }?.let { "${it.first().label} – ${it.last().label}" } ?: "--" },
                Row.Info("Plage ISO") { caps()?.isos?.takeIf { it.isNotEmpty() }?.let { "${it.first()} – ${it.last()}" } ?: "--" },
            ),
        )),
    )
}
