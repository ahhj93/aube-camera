package app.aube.camera

/** Every text shown in the app, in English and French. Camera markings (ISO, AWB, SET, MENU, Tv...) are not translated. */
enum class Str(private val en: String, private val fr: String) {

    // Shooting modes
    MODE_AUTO("Scene Intelligent Auto", "Scène intelligente auto"),
    MODE_AUTO_HELP("The camera picks every setting.\nJust frame and shoot.", "L'appareil choisit tous les réglages.\nCadrez, déclenchez."),
    MODE_FV("Flexible-priority AE", "Priorité flexible"),
    MODE_FV_HELP("Leave shutter speed and ISO on AUTO,\nor set either one, or both.", "Vitesse et ISO : laissez chacun sur AUTO\nou fixez l'un, l'autre, ou les deux."),
    MODE_P("Program AE", "Programme auto"),
    MODE_P_HELP("Automatic exposure. ISO, compensation,\nwhite balance and AF stay adjustable.", "Exposition automatique. ISO, correction,\nbalance des blancs et AF restent réglables."),
    MODE_TV("Shutter-priority AE", "Priorité vitesse"),
    MODE_TV_HELP("You set the shutter speed,\nthe camera adjusts the ISO.", "Vous fixez la vitesse d'obturation,\nl'appareil ajuste la sensibilité ISO."),
    MODE_M("Manual exposure", "Exposition manuelle"),
    MODE_M_HELP("You set shutter speed and ISO. The scale\nshows the offset from metered exposure.", "Vous fixez la vitesse et les ISO. L'échelle\nindique l'écart avec l'exposition mesurée."),
    MODE_UNAVAILABLE_HELP("This sensor has no manual shutter speed or ISO control.", "Ce capteur ne permet pas de régler la vitesse ni les ISO."),
    MODE_HINT("Tap a mode or turn a dial", "Touchez un mode ou tournez une molette"),

    // Settings
    ON("On", "Activé"),
    OFF("Off", "Désactivé"),
    OFF_SHORT("Off", "Arrêt"),
    YES("Yes", "Oui"),
    NO("No", "Non"),
    SHOOTING_MODE("Shooting mode", "Mode de prise de vue"),
    AF_AREA("AF area", "Zone AF"),
    AF_AREA_FACE("Face + tracking", "Visage + suivi"),
    AF_AREA_POINT("1-point AF", "AF 1 collimateur"),
    AF_AREA_WHOLE("Whole area AF", "AF zone entière"),
    AF_OPERATION("AF operation", "Opération AF"),
    AF_ONE_SHOT("One-Shot AF", "AF One-Shot"),
    AF_SERVO("Servo AF", "AF Servo"),
    MANUAL_FOCUS("Manual focus", "Mise au point manuelle"),
    DRIVE_MODE("Drive mode", "Mode d'acquisition"),
    DRIVE_SINGLE("Single shooting", "Vue par vue"),
    DRIVE_BURST("Continuous shooting", "Prise de vue en rafale"),
    DRIVE_TIMER("Self-timer: {1} s", "Retardateur {1} s"),
    METERING_MODE("Metering mode", "Mode de mesure"),
    METERING_EVALUATIVE("Evaluative metering", "Mesure évaluative"),
    METERING_SPOT("Spot metering", "Mesure spot"),
    METERING_CENTER("Center-weighted metering", "Mesure pondérée centrale"),
    IMAGE_QUALITY("Image quality", "Qualité d'image"),
    IMAGE_QUALITY_VALUE("{1} — {2} M ({3}×{4})", "{1} — {2} M ({3}×{4})"),
    IMAGE_QUALITY_UNAVAILABLE("{1} — unavailable", "{1} — indisponible"),
    ASPECT_RATIO("Aspect ratio", "Format d'image"),
    WHITE_BALANCE("White balance", "Balance des blancs"),
    WB_AUTO("Auto", "Auto"),
    WB_DAYLIGHT("Daylight, approx. 5200 K", "Lumière du jour, env. 5200 K"),
    WB_SHADE("Shade, approx. 7000 K", "Ombre, env. 7000 K"),
    WB_CLOUDY("Cloudy, approx. 6000 K", "Nuageux, env. 6000 K"),
    WB_TUNGSTEN("Tungsten light, approx. 3200 K", "Tungstène, env. 3200 K"),
    WB_FLUORESCENT("White fluorescent light, approx. 4000 K", "Lumière fluo blanche, env. 4000 K"),
    COLOR_TEMPERATURE("Color temperature", "Température de couleur"),
    COLOR_TEMPERATURE_VALUE("Color temperature: {1} K", "Température de couleur : {1} K"),
    PICTURE_STYLE("Picture Style", "Style d'image"),
    STYLE_STANDARD("Standard", "Standard"),
    STYLE_LANDSCAPE("Landscape (high contrast)", "Paysage (contrasté)"),
    STYLE_NEUTRAL("Neutral (soft)", "Neutre (doux)"),
    STYLE_MONO("Monochrome", "Monochrome"),
    FLASH("Flash", "Flash"),
    FLASH_OFF("Flash off", "Flash désactivé"),
    FLASH_AUTO("Auto flash", "Flash automatique"),
    FLASH_ON("Flash always on", "Flash forcé"),
    LENS("Lens", "Objectif"),
    LENS_FRONT("Front", "Avant"),
    LENS_REAR("Rear", "Arrière"),
    LENS_FRONT_CAMERA("Front camera", "Caméra avant"),
    LENS_REAR_VALUE("Rear {1} {2}", "Arrière {1} {2}"),
    TOUCH_SHUTTER("Touch shutter", "Déclenchement tactile"),
    TOUCH_SHUTTER_ON("Touch shutter: on", "Déclenchement tactile : activé"),
    TOUCH_SHUTTER_OFF("Touch shutter: off", "Déclenchement tactile : désactivé"),
    EXPOSURE_COMPENSATION("Exposure compensation", "Correction d'exposition"),
    EV_VALUE("{1} EV", "{1} IL"),
    ISO_SPEED("ISO speed", "Sensibilité ISO"),
    IMAGE_REVIEW("Image review", "Durée de revue"),
    SECONDS("{1} s", "{1} s"),
    GRID("Grid display", "Quadrillage"),
    GRID_DIAGONAL("3×3 + diagonals", "3×3 + diagonales"),
    HISTOGRAM("Histogram", "Histogramme"),
    BRIGHTNESS("Brightness", "Luminosité"),
    RGB("RGB", "RVB"),
    MF_PEAKING("MF peaking (sharp edges)", "Repères MF (contours nets)"),
    ELECTRONIC_LEVEL("Electronic level", "Niveau électronique"),
    BEEP("Beep", "Signal sonore"),
    DIAL_VIBRATION("Dial vibration", "Vibration des molettes"),
    RESET_SETTINGS("Reset settings", "Réinitialiser les réglages"),
    RESET_SETTINGS_CONFIRM("Restore all settings to their defaults?", "Rétablir tous les réglages par défaut ?"),

    // Menu tabs
    TAB_SHOOT("SHOOT", "PRISE DE VUE"),
    TAB_AF("AF", "AUTOFOCUS"),
    TAB_PLAYBACK("PLAYBACK", "LECTURE"),
    TAB_SETUP("SET UP", "CONFIGURATION"),
    PLAY_IMAGES("Play images", "Lire les images"),
    INFO_CAMERA2_LEVEL("Camera2 level", "Niveau Camera2"),
    INFO_MANUAL_EXPOSURE("Manual shutter speed and ISO", "Vitesse et ISO manuels"),
    INFO_RAW("RAW (DNG)", "RAW (DNG)"),
    INFO_SHUTTER_RANGE("Shutter speed range", "Plage de vitesses"),
    INFO_ISO_RANGE("ISO range", "Plage ISO"),
    SELECT("Select", "Choisir"),
    OK("OK", "OK"),
    CANCEL("Cancel", "Annuler"),

    // Why a setting is unavailable
    BLOCKED_AUTO_MODE("Set automatically in A+ mode", "Réglage automatique en mode A+"),
    BLOCKED_AF_AREA("This lens cannot select an AF point", "Cet objectif ne permet pas de choisir le collimateur"),
    BLOCKED_FIXED_FOCUS("Fixed-focus lens", "Objectif à mise au point fixe"),
    BLOCKED_NO_FLASH("This lens has no flash", "Cet objectif n'a pas de flash"),
    BLOCKED_SINGLE_LENS("Only one lens available", "Un seul objectif disponible"),
    BLOCKED_MANUAL_FOCUS("Manual focus unavailable", "Mise au point manuelle indisponible"),
    UNSUPPORTED("Not supported by this sensor", "Non pris en charge par ce capteur"),
    UNSUPPORTED_OPTION("{1}: not supported by this sensor", "{1} : non pris en charge par ce capteur"),
    REFUSE_AUTO("A+ mode: turn the mode dial to adjust exposure", "Mode A+ : tournez la molette de mode pour régler l'exposition"),
    REFUSE_SPEED("This sensor cannot set the shutter speed", "Ce capteur ne permet pas de régler la vitesse"),
    REFUSE_SPEED_MODE("Shutter speed can be set in Tv, M and Fv modes", "Vitesse réglable en modes Tv, M et Fv"),
    REFUSE_ISO("This sensor cannot set the ISO speed", "Ce capteur ne permet pas de régler les ISO"),
    REFUSE_EV("No compensation when shutter speed and ISO are both set", "Correction inutile quand vitesse et ISO sont fixés"),
    REFUSE_MODE("{1} mode unavailable: no manual sensor control", "Mode {1} impossible : capteur sans réglage manuel"),
    REFUSE_AE_LOCK_AUTO("AE lock is unavailable in A+ mode", "Mémorisation d'exposition indisponible en A+"),
    REFUSE_AE_LOCK("AE lock is not supported by this sensor", "Mémorisation non prise en charge par ce capteur"),

    // Camera messages
    ASK_PERMISSION("Allow camera and storage access: tap the screen", "Autorisez l'appareil photo et le stockage : touchez l'écran"),
    NO_CAMERA("No camera found", "Aucune caméra détectée"),
    ERROR_IN_USE("Camera in use by another app", "Caméra utilisée par une autre application"),
    ERROR_DEVICE("Err {1}: camera unavailable", "Err {1} : caméra indisponible"),
    ERROR_OPEN("Could not open the camera", "Impossible d'ouvrir la caméra"),
    ERROR_FORMAT("Format not supported by this sensor", "Format non pris en charge par ce capteur"),
    ERROR_PREVIEW("Could not start the live view", "Impossible de démarrer l'aperçu"),
    ERROR_PHOTO_STUCK("Err 70: the photo never arrived", "Err 70 : la photo n'est pas arrivée"),
    ERROR_PREVIEW_STUCK("Err 80: live view interrupted", "Err 80 : aperçu interrompu"),
    ERROR_CAPTURE("The photo could not be taken", "La photo n'a pas pu être prise"),
    ERROR_SAVE("Could not save: storage full or read-only", "Enregistrement impossible : mémoire pleine ou protégée"),
    ERROR_SAVE_REFUSED("The photo library refused the photo ({1})", "La photothèque a refusé la photo ({1})"),
    RAW_NOT_SAVED("RAW not saved, JPEG only ({1})", "RAW non enregistré, JPEG seul ({1})"),
    RAW_ZOOMED("Zoom in use: JPEG only, no RAW", "Zoom utilisé : JPEG seul, pas de RAW"),
    RECONNECTING("{1} — reconnecting…", "{1} — reconnexion…"),
    TAP_TO_RETRY("{1} — tap the screen to retry", "{1} — touchez l'écran pour réessayer"),

    // Playback
    NO_IMAGE("No images", "Aucune image"),
    SHARE("Share {1}", "Partager {1}"),
    ERASE("Erase", "Effacer"),
    ERASE_CONFIRM("Erase this image?", "Effacer cette image ?"),
    ERASE_CONFIRM_RAW("Erase this image (RAW+JPEG)?", "Effacer cette image (RAW+JPEG) ?"),
    ERASE_PROTECTED("Android protects this image: delete it from the gallery", "Android protège cette image : effacez-la depuis la galerie"),
    FILE_SIZE("{1} MB", "{1} Mo"),
    ;

    /** The text in the phone's language, with {1}, {2}... replaced by [args]. */
    operator fun invoke(vararg args: Any): String {
        var s = if (Lang.french) fr else en
        args.forEachIndexed { i, a -> s = s.replace("{${i + 1}}", a.toString()) }
        return s
    }

    /** Both versions, for the tests. */
    internal val versions get() = listOf(en, fr)
}

object Lang {
    /** Set once at startup; English is the default for every other language. */
    var french = false
}

/** "12.2", or "12,2" in French. */
fun decimal(v: Double, digits: Int = 1): String {
    var unit = 1L
    repeat(digits) { unit *= 10 }
    val n = kotlin.math.round(kotlin.math.abs(v) * unit).toLong()
    val sign = if (v < 0 && n != 0L) "-" else ""
    val whole = "$sign${n / unit}"
    return if (digits == 0) whole else whole + (if (Lang.french) "," else ".") + (n % unit).toString().padStart(digits, '0')
}
