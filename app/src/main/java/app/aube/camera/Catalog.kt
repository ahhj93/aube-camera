package app.aube.camera

import app.aube.camera.ui.C
import app.aube.camera.ui.Ic
import android.content.res.Resources
import android.graphics.Color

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
    private val res: Resources,
    private val s: Settings,
    private val caps: () -> CameraCaps?,
    private val cameras: () -> List<CameraCaps>,
    /** The parameter is true when the camera session must be recreated. */
    private val changed: (Boolean) -> Unit,
    private val openPlayback: () -> Unit,
    private val modeChosen: (ShootMode) -> Unit,
) {
    private fun t(id: Int, vararg args: Any): String = res.getString(id, *args)

    private inline fun <reified E : Enum<E>> choice(
        title: String, crossinline get: () -> E, crossinline set: (E) -> Unit, reopen: Boolean = false,
        noinline blocked: () -> String? = { null }, crossinline opt: (E) -> Opt,
    ): Setting {
        val values = enumValues<E>()
        return Setting(title, { values.map { opt(it) } }, { get().ordinal }, { set(values[it]); changed(reopen) }, blocked)
    }

    private fun toggle(title: String, get: () -> Boolean, set: (Boolean) -> Unit, icons: Pair<Ic, Ic>? = null, blocked: () -> String? = { null }) =
        Setting(title, { listOf(Opt(t(R.string.off), icons?.first, "OFF"), Opt(t(R.string.on), icons?.second, "ON")) },
            { if (get()) 1 else 0 }, { set(it == 1); changed(false) }, blocked)

    private val autoOnly = { if (s.auto) t(R.string.blocked_auto_mode) else null }

    val afArea = choice(t(R.string.af_area), { s.afArea }, { s.afArea = it }, blocked = {
        when {
            s.auto -> t(R.string.blocked_auto_mode)
            caps()?.let { !it.hasAf || !it.afRegions } == true -> t(R.string.blocked_af_area)
            else -> null
        }
    }) {
        when (it) {
            AfArea.FACE -> Opt(t(R.string.af_area_face), Ic.AF_FACE, enabled = (caps()?.faces ?: 0) != 0)
            AfArea.POINT -> Opt(t(R.string.af_area_point), Ic.AF_POINT)
            AfArea.WHOLE -> Opt(t(R.string.af_area_whole), Ic.AF_WHOLE)
        }
    }

    val afOp = choice(t(R.string.af_operation), { s.afOp }, { s.afOp = it }, blocked = {
        if (s.auto) t(R.string.blocked_auto_mode)
        else if (caps()?.hasAf == false) t(R.string.blocked_fixed_focus) else null
    }) {
        when (it) {
            AfOp.ONE_SHOT -> Opt(t(R.string.af_one_shot), short = "ONE\nSHOT")
            AfOp.SERVO -> Opt(t(R.string.af_servo), short = "SERVO", enabled = caps()?.hasContinuousAf == true)
            AfOp.MF -> Opt(t(R.string.manual_focus), short = "MF", enabled = caps()?.manualFocus == true)
        }
    }

    val drive = choice(t(R.string.drive_mode), { s.drive }, { s.drive = it }) {
        when (it) {
            Drive.SINGLE -> Opt(t(R.string.drive_single), Ic.SINGLE)
            Drive.BURST -> Opt(t(R.string.drive_burst), Ic.BURST)
            Drive.TIMER10 -> Opt(t(R.string.drive_timer, 10), Ic.TIMER10)
            Drive.TIMER2 -> Opt(t(R.string.drive_timer, 2), Ic.TIMER2)
        }
    }

    val metering = choice(t(R.string.metering_mode), { s.metering }, { s.metering = it }, blocked = autoOnly) {
        when (it) {
            Metering.EVALUATIVE -> Opt(t(R.string.metering_evaluative), Ic.METER_EVAL)
            Metering.SPOT -> Opt(t(R.string.metering_spot), Ic.METER_SPOT)
            Metering.CENTER -> Opt(t(R.string.metering_center), Ic.METER_CENTER)
        }
    }

    val quality = choice(t(R.string.image_quality), { s.quality }, { s.quality = it }, reopen = true) { q ->
        val size = caps()?.photoSize(q, s.aspect)
        val name = if (q == Quality.RAW_L) "RAW+L" else q.name
        val label = size?.let { t(R.string.image_quality_value, name, it.width * it.height / 1e6, it.width, it.height) }
            ?: t(R.string.image_quality_unavailable, name)
        Opt(label, short = if (q == Quality.RAW_L) "RAW\n+L" else "◢ $name", enabled = size != null, name = name)
    }

    val aspect = choice(t(R.string.aspect_ratio), { caps()?.aspectOr(s.aspect) ?: s.aspect }, { s.aspect = it }, reopen = true) {
        Opt(it.label, enabled = caps()?.aspects?.contains(it) ?: false)
    }

    val wb = choice(t(R.string.white_balance), { s.wb }, { s.wb = it }, blocked = autoOnly) {
        fun has(mode: Int) = caps()?.awbModes?.contains(mode) ?: false
        when (it) { // CameraMetadata.CONTROL_AWB_MODE_* values
            Wb.AUTO -> Opt(t(R.string.wb_auto), short = "AWB")
            Wb.SUN -> Opt(t(R.string.wb_daylight), Ic.SUN, enabled = has(5))
            Wb.SHADE -> Opt(t(R.string.wb_shade), Ic.SHADE, enabled = has(8))
            Wb.CLOUD -> Opt(t(R.string.wb_cloudy), Ic.CLOUD, enabled = has(6))
            Wb.TUNGSTEN -> Opt(t(R.string.wb_tungsten), Ic.BULB, enabled = has(2))
            Wb.FLUO -> Opt(t(R.string.wb_fluorescent), Ic.TUBE, enabled = has(3))
            Wb.KELVIN -> Opt(t(R.string.color_temperature_value, s.kelvin), short = "K", enabled = caps()?.kelvin == true, name = t(R.string.color_temperature))
        }
    }

    private val kelvins = (2500..10000 step 100).toList()
    val kelvin = Setting(t(R.string.color_temperature), { kelvins.map { Opt("$it K") } },
        { ((s.kelvin - 2500) / 100).coerceIn(kelvins.indices) },
        { s.kelvin = kelvins[it]; s.wb = Wb.KELVIN; changed(false) },
        { if (s.auto) t(R.string.blocked_auto_mode) else if (caps()?.kelvin != true) t(R.string.unsupported) else null })

    val style = choice(t(R.string.picture_style), { s.style }, { s.style = it }, blocked = autoOnly) {
        val curve = (caps()?.tonePoints ?: 0) >= 16
        when (it) {
            Style.STANDARD -> Opt(t(R.string.style_standard), Ic.STYLE_S)
            Style.LANDSCAPE -> Opt(t(R.string.style_landscape), Ic.STYLE_L, enabled = curve)
            Style.NEUTRAL -> Opt(t(R.string.style_neutral), Ic.STYLE_N, enabled = curve)
            Style.MONO -> Opt(t(R.string.style_mono), Ic.STYLE_M, enabled = caps()?.mono == true)
        }
    }

    val flash = choice(t(R.string.flash), { s.flash }, { s.flash = it }, blocked = {
        if (caps()?.flash == false) t(R.string.blocked_no_flash) else null
    }) {
        when (it) {
            Flash.OFF -> Opt(t(R.string.flash_off), Ic.FLASH_OFF)
            // Without auto AE, the camera cannot decide to fire the flash on its own.
            Flash.AUTO -> Opt(t(R.string.flash_auto), Ic.FLASH_AUTO, enabled = caps()?.manualSensor != true || (s.fixedNs() == null && s.fixedIso() == null))
            Flash.ON -> Opt(t(R.string.flash_on), Ic.FLASH)
        }
    }

    val lens = Setting(t(R.string.lens),
        {
            cameras().map {
                val short = it.lensLabel(res)
                Opt(if (it.front) t(R.string.lens_front_camera) else t(R.string.lens_rear_value, short, PhotoStore.apertureLabel(it.aperture)), Ic.FLIP, short)
            }
        },
        { cameras().indexOfFirst { it.id == caps()?.id }.coerceAtLeast(0) },
        { s.cameraId = cameras()[it].id; changed(true) },
        { if (cameras().size < 2) t(R.string.blocked_single_lens) else null })

    val touchShutter = toggle(t(R.string.touch_shutter), { s.touchShutter }, { s.touchShutter = it }, Ic.TOUCH_OFF to Ic.TOUCH)

    /** Settings reachable in one tap, in left then right column order. */
    val left = listOf(afArea, afOp, drive, metering, quality)
    val right = listOf(wb, style, flash, lens)

    private val mode = Setting(t(R.string.shooting_mode),
        { ShootMode.values().map { Opt("${it.label}  ${t(it.title)}", enabled = !it.needsManual || caps()?.manualSensor == true) } },
        { s.mode.ordinal }, { modeChosen(ShootMode.values()[it]) })

    private val evs = (-9..9).toList()
    private val ev = Setting(t(R.string.exposure_compensation), { evs.map { Opt(t(R.string.ev_value, Stops.evLabel(it))) } },
        { (s.ev + 9).coerceIn(evs.indices) }, { s.ev = evs[it]; changed(false) }, autoOnly)

    private val iso = Setting(t(R.string.iso_speed),
        { listOf(Opt("AUTO")) + caps()?.isos.orEmpty().map { Opt("$it") } },
        { if (s.isoChoice == 0 || caps()?.manualSensor != true) 0 else (caps()?.isos?.indexOf(s.isoChoice) ?: -1) + 1 },
        { i -> s.isoChoice = if (i == 0) 0 else caps()?.isos?.getOrNull(i - 1) ?: 0; changed(false) },
        { if (s.auto) t(R.string.blocked_auto_mode) else if (caps()?.manualSensor != true) t(R.string.unsupported) else null })

    private val reviewTimes = listOf(0, 2, 4, 8)
    private val review = Setting(t(R.string.image_review),
        { reviewTimes.map { Opt(if (it == 0) t(R.string.off_short) else t(R.string.seconds, it)) } },
        { reviewTimes.indexOf(s.reviewSec).coerceAtLeast(0) }, { s.reviewSec = reviewTimes[it]; changed(false) })

    private val grid = choice(t(R.string.grid), { s.grid }, { s.grid = it }) {
        Opt(when (it) { Grid.OFF -> t(R.string.off_short); Grid.G3X3 -> "3×3"; Grid.G6X4 -> "6×4"; Grid.DIAG -> t(R.string.grid_diagonal) })
    }

    private val histogram = Setting(t(R.string.histogram), { listOf(Opt(t(R.string.brightness)), Opt(t(R.string.rgb))) },
        { if (s.rgbHistogram) 1 else 0 }, { s.rgbHistogram = it == 1; changed(false) })

    private val peaking = toggle(t(R.string.mf_peaking), { s.peaking }, { s.peaking = it }) {
        if (caps()?.manualFocus != true) t(R.string.blocked_manual_focus) else null
    }

    private fun yes(b: Boolean) = if (b) t(R.string.yes) else t(R.string.no)

    fun tabs(): List<Tab> = listOf(
        Tab(Ic.CAMERA, "", t(R.string.tab_shoot), C.RED, listOf(
            listOf(mode, quality, aspect, drive, flash, lens).map { Row.Choice(it) },
            listOf(ev, iso, metering, wb, kelvin, style).map { Row.Choice(it) },
            listOf(touchShutter, review).map { Row.Choice(it) },
        )),
        Tab(null, "AF", t(R.string.tab_af), Color.parseColor("#C23BC0"), listOf(
            listOf(afOp, afArea, peaking).map { Row.Choice(it) },
        )),
        Tab(Ic.PLAY, "", t(R.string.tab_playback), Color.parseColor("#2F7DE1"), listOf(
            listOf(Row.Action(t(R.string.play_images), run = openPlayback), Row.Choice(histogram)),
        )),
        Tab(Ic.WRENCH, "", t(R.string.tab_setup), Color.parseColor("#D9A400"), listOf(
            listOf(
                Row.Choice(grid),
                Row.Choice(toggle(t(R.string.electronic_level), { s.level }, { s.level = it })),
                Row.Choice(toggle(t(R.string.beep), { s.beep }, { s.beep = it })),
                Row.Choice(toggle(t(R.string.dial_vibration), { s.haptic }, { s.haptic = it })),
                Row.Action(t(R.string.reset_settings), t(R.string.reset_settings_confirm)) { s.reset(); changed(true) },
            ),
            listOf(
                Row.Info(t(R.string.info_camera2_level)) { caps()?.levelLabel ?: "--" },
                Row.Info(t(R.string.info_manual_exposure)) { yes(caps()?.manualSensor == true) },
                Row.Info(t(R.string.manual_focus)) { yes(caps()?.manualFocus == true) },
                Row.Info(t(R.string.info_raw)) { yes(caps()?.rawSize != null) },
                Row.Info(t(R.string.info_shutter_range)) { caps()?.speeds?.takeIf { it.isNotEmpty() }?.let { "${it.first().label} – ${it.last().label}" } ?: "--" },
                Row.Info(t(R.string.info_iso_range)) { caps()?.isos?.takeIf { it.isNotEmpty() }?.let { "${it.first()} – ${it.last()}" } ?: "--" },
            ),
        )),
    )
}
