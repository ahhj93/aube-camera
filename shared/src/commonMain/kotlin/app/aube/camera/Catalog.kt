package app.aube.camera

import app.aube.camera.ui.C
import app.aube.camera.ui.Color
import app.aube.camera.ui.Ic

/** [short] fits a Q screen cell; [name] is used in messages, without the details that [label] may carry. */
class Opt(
    val label: String, val icon: Ic? = null, val short: String = label, val enabled: Boolean = true,
    val name: String = label,
)

/** A multiple-choice setting, shared as is by the Q screen and the menus. */
class Setting(
    val title: String,
    val options: () -> List<Opt>,
    val get: () -> Int,
    val set: (Int) -> Unit,
    /** Why the setting is unavailable, or null. */
    val blocked: () -> String? = { null },
) {
    val current: Opt? get() = options().getOrNull(get())

    /** Moves to the next available option in the given direction. */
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

/** Every setting of the app, with its hardware constraints. */
class Catalog(
    private val s: Settings,
    private val caps: () -> CameraCaps?,
    private val cameras: () -> List<CameraCaps>,
    /** The parameter is true when the camera session must be recreated. */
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
        Setting(title, { listOf(Opt(Str.OFF(), icons?.first, "OFF"), Opt(Str.ON(), icons?.second, "ON")) },
            { if (get()) 1 else 0 }, { set(it == 1); changed(false) }, blocked)

    private val autoOnly = { if (s.auto) Str.BLOCKED_AUTO_MODE() else null }

    val afArea = choice(Str.AF_AREA(), { s.afArea }, { s.afArea = it }, blocked = {
        when {
            s.auto -> Str.BLOCKED_AUTO_MODE()
            caps()?.let { !it.hasAf || !it.afRegions } == true -> Str.BLOCKED_AF_AREA()
            else -> null
        }
    }) {
        when (it) {
            AfArea.FACE -> Opt(Str.AF_AREA_FACE(), Ic.AF_FACE, enabled = caps()?.faces == true)
            AfArea.POINT -> Opt(Str.AF_AREA_POINT(), Ic.AF_POINT)
            AfArea.WHOLE -> Opt(Str.AF_AREA_WHOLE(), Ic.AF_WHOLE)
        }
    }

    val afOp = choice(Str.AF_OPERATION(), { s.afOp }, { s.afOp = it }, blocked = {
        if (s.auto) Str.BLOCKED_AUTO_MODE()
        else if (caps()?.hasAf == false) Str.BLOCKED_FIXED_FOCUS() else null
    }) {
        when (it) {
            AfOp.ONE_SHOT -> Opt(Str.AF_ONE_SHOT(), short = "ONE\nSHOT")
            AfOp.SERVO -> Opt(Str.AF_SERVO(), short = "SERVO", enabled = caps()?.hasContinuousAf == true)
            AfOp.MF -> Opt(Str.MANUAL_FOCUS(), short = "MF", enabled = caps()?.manualFocus == true)
        }
    }

    val drive = choice(Str.DRIVE_MODE(), { s.drive }, { s.drive = it }) {
        when (it) {
            Drive.SINGLE -> Opt(Str.DRIVE_SINGLE(), Ic.SINGLE)
            Drive.BURST -> Opt(Str.DRIVE_BURST(), Ic.BURST)
            Drive.TIMER10 -> Opt(Str.DRIVE_TIMER(10), Ic.TIMER10)
            Drive.TIMER2 -> Opt(Str.DRIVE_TIMER(2), Ic.TIMER2)
        }
    }

    val metering = choice(Str.METERING_MODE(), { s.metering }, { s.metering = it }, blocked = autoOnly) {
        when (it) {
            Metering.EVALUATIVE -> Opt(Str.METERING_EVALUATIVE(), Ic.METER_EVAL)
            Metering.SPOT -> Opt(Str.METERING_SPOT(), Ic.METER_SPOT)
            Metering.CENTER -> Opt(Str.METERING_CENTER(), Ic.METER_CENTER)
        }
    }

    val quality = choice(Str.IMAGE_QUALITY(), { s.quality }, { s.quality = it }, reopen = true) { q ->
        val size = caps()?.photoSize(q, s.aspect)
        val name = if (q == Quality.RAW_L) "RAW+L" else q.name
        val label = size?.let { Str.IMAGE_QUALITY_VALUE(name, decimal(it.area / 1e6), it.width, it.height) }
            ?: Str.IMAGE_QUALITY_UNAVAILABLE(name)
        Opt(label, short = if (q == Quality.RAW_L) "RAW\n+L" else "◢ $name", enabled = size != null, name = name)
    }

    val aspect = choice(Str.ASPECT_RATIO(), { caps()?.aspectOr(s.aspect) ?: s.aspect }, { s.aspect = it }, reopen = true) {
        Opt(it.label, enabled = caps()?.aspects?.contains(it) ?: false)
    }

    val wb = choice(Str.WHITE_BALANCE(), { s.wb }, { s.wb = it }, blocked = autoOnly) {
        val ok = caps()?.supports(it) == true
        when (it) {
            Wb.AUTO -> Opt(Str.WB_AUTO(), short = "AWB")
            Wb.SUN -> Opt(Str.WB_DAYLIGHT(), Ic.SUN, enabled = ok)
            Wb.SHADE -> Opt(Str.WB_SHADE(), Ic.SHADE, enabled = ok)
            Wb.CLOUD -> Opt(Str.WB_CLOUDY(), Ic.CLOUD, enabled = ok)
            Wb.TUNGSTEN -> Opt(Str.WB_TUNGSTEN(), Ic.BULB, enabled = ok)
            Wb.FLUO -> Opt(Str.WB_FLUORESCENT(), Ic.TUBE, enabled = ok)
            Wb.KELVIN -> Opt(Str.COLOR_TEMPERATURE_VALUE(s.kelvin), short = "K", enabled = ok, name = Str.COLOR_TEMPERATURE())
        }
    }

    private val kelvins = (2500..10000 step 100).toList()
    val kelvin = Setting(Str.COLOR_TEMPERATURE(), { kelvins.map { Opt("$it K") } },
        { ((s.kelvin - 2500) / 100).coerceIn(kelvins.indices) },
        { s.kelvin = kelvins[it]; s.wb = Wb.KELVIN; changed(false) },
        { if (s.auto) Str.BLOCKED_AUTO_MODE() else if (caps()?.supports(Wb.KELVIN) != true) Str.UNSUPPORTED() else null })

    val style = choice(Str.PICTURE_STYLE(), { s.style }, { s.style = it }, blocked = autoOnly) {
        val ok = caps()?.supports(it) == true
        when (it) {
            Style.STANDARD -> Opt(Str.STYLE_STANDARD(), Ic.STYLE_S)
            Style.LANDSCAPE -> Opt(Str.STYLE_LANDSCAPE(), Ic.STYLE_L, enabled = ok)
            Style.NEUTRAL -> Opt(Str.STYLE_NEUTRAL(), Ic.STYLE_N, enabled = ok)
            Style.MONO -> Opt(Str.STYLE_MONO(), Ic.STYLE_M, enabled = ok)
        }
    }

    val flash = choice(Str.FLASH(), { s.flash }, { s.flash = it }, blocked = {
        if (caps()?.flash == false) Str.BLOCKED_NO_FLASH() else null
    }) {
        when (it) {
            Flash.OFF -> Opt(Str.FLASH_OFF(), Ic.FLASH_OFF)
            // Without auto AE, the camera cannot decide to fire the flash on its own.
            Flash.AUTO -> Opt(Str.FLASH_AUTO(), Ic.FLASH_AUTO, enabled = caps()?.manualSensor != true || (s.fixedNs() == null && s.fixedIso() == null))
            Flash.ON -> Opt(Str.FLASH_ON(), Ic.FLASH)
        }
    }

    val lens = Setting(Str.LENS(),
        {
            cameras().map {
                val short = it.lensLabel
                Opt(if (it.front) Str.LENS_FRONT_CAMERA() else Str.LENS_REAR_VALUE(short, apertureLabel(it.aperture)), Ic.FLIP, short)
            }
        },
        { cameras().indexOfFirst { it.id == caps()?.id }.coerceAtLeast(0) },
        { s.cameraId = cameras()[it].id; changed(true) },
        { if (cameras().size < 2) Str.BLOCKED_SINGLE_LENS() else null })

    val touchShutter = toggle(Str.TOUCH_SHUTTER(), { s.touchShutter }, { s.touchShutter = it }, Ic.TOUCH_OFF to Ic.TOUCH)

    /** Settings reachable in one tap, in left then right column order. */
    val left = listOf(afArea, afOp, drive, metering, quality)
    val right = listOf(wb, style, flash, lens)

    private val mode = Setting(Str.SHOOTING_MODE(),
        { ShootMode.entries.map { Opt("${it.label}  ${it.title()}", enabled = !it.needsManual || caps()?.manualSensor == true) } },
        { s.mode.ordinal }, { modeChosen(ShootMode.entries[it]) })

    private val evs = (-9..9).toList()
    private val ev = Setting(Str.EXPOSURE_COMPENSATION(), { evs.map { Opt(Str.EV_VALUE(Stops.evLabel(it))) } },
        { (s.ev + 9).coerceIn(evs.indices) }, { s.ev = evs[it]; changed(false) }, autoOnly)

    private val iso = Setting(Str.ISO_SPEED(),
        { listOf(Opt("AUTO")) + caps()?.isos.orEmpty().map { Opt("$it") } },
        { if (s.isoChoice == 0 || caps()?.manualSensor != true) 0 else (caps()?.isos?.indexOf(s.isoChoice) ?: -1) + 1 },
        { i -> s.isoChoice = if (i == 0) 0 else caps()?.isos?.getOrNull(i - 1) ?: 0; changed(false) },
        { if (s.auto) Str.BLOCKED_AUTO_MODE() else if (caps()?.manualSensor != true) Str.UNSUPPORTED() else null })

    private val reviewTimes = listOf(0, 2, 4, 8)
    private val review = Setting(Str.IMAGE_REVIEW(),
        { reviewTimes.map { Opt(if (it == 0) Str.OFF_SHORT() else Str.SECONDS(it)) } },
        { reviewTimes.indexOf(s.reviewSec).coerceAtLeast(0) }, { s.reviewSec = reviewTimes[it]; changed(false) })

    private val grid = choice(Str.GRID(), { s.grid }, { s.grid = it }) {
        Opt(when (it) { Grid.OFF -> Str.OFF_SHORT(); Grid.G3X3 -> "3×3"; Grid.G6X4 -> "6×4"; Grid.DIAG -> Str.GRID_DIAGONAL() })
    }

    private val histogram = Setting(Str.HISTOGRAM(), { listOf(Opt(Str.BRIGHTNESS()), Opt(Str.RGB())) },
        { if (s.rgbHistogram) 1 else 0 }, { s.rgbHistogram = it == 1; changed(false) })

    private val peaking = toggle(Str.MF_PEAKING(), { s.peaking }, { s.peaking = it }) {
        if (caps()?.manualFocus != true) Str.BLOCKED_MANUAL_FOCUS() else null
    }

    private fun yes(b: Boolean) = if (b) Str.YES() else Str.NO()

    fun tabs(): List<Tab> = listOf(
        Tab(Ic.CAMERA, "", Str.TAB_SHOOT(), C.RED, listOf(
            listOf(mode, quality, aspect, drive, flash, lens).map { Row.Choice(it) },
            listOf(ev, iso, metering, wb, kelvin, style).map { Row.Choice(it) },
            listOf(touchShutter, review).map { Row.Choice(it) },
        )),
        Tab(null, "AF", Str.TAB_AF(), Color.hex(0xC23BC0), listOf(
            listOf(afOp, afArea, peaking).map { Row.Choice(it) },
        )),
        Tab(Ic.PLAY, "", Str.TAB_PLAYBACK(), Color.hex(0x2F7DE1), listOf(
            listOf(Row.Action(Str.PLAY_IMAGES(), run = openPlayback), Row.Choice(histogram)),
        )),
        Tab(Ic.WRENCH, "", Str.TAB_SETUP(), Color.hex(0xD9A400), listOf(
            listOf(
                Row.Choice(grid),
                Row.Choice(toggle(Str.ELECTRONIC_LEVEL(), { s.level }, { s.level = it })),
                Row.Choice(toggle(Str.BEEP(), { s.beep }, { s.beep = it })),
                Row.Choice(toggle(Str.DIAL_VIBRATION(), { s.haptic }, { s.haptic = it })),
                Row.Action(Str.RESET_SETTINGS(), Str.RESET_SETTINGS_CONFIRM()) { s.reset(); changed(true) },
            ),
            listOf(
                Row.Info(Str.INFO_CAMERA2_LEVEL()) { caps()?.level ?: "--" },
                Row.Info(Str.INFO_MANUAL_EXPOSURE()) { yes(caps()?.manualSensor == true) },
                Row.Info(Str.MANUAL_FOCUS()) { yes(caps()?.manualFocus == true) },
                Row.Info(Str.INFO_RAW()) { yes(caps()?.raw == true) },
                Row.Info(Str.INFO_SHUTTER_RANGE()) { caps()?.speeds?.takeIf { it.isNotEmpty() }?.let { "${it.first().label} – ${it.last().label}" } ?: "--" },
                Row.Info(Str.INFO_ISO_RANGE()) { caps()?.isos?.takeIf { it.isNotEmpty() }?.let { "${it.first()} – ${it.last()}" } ?: "--" },
            ),
        )),
    )
}
