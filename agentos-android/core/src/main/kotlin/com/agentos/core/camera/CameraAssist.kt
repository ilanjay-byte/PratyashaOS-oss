package com.agentos.core.camera

import kotlin.math.abs
import kotlin.math.roundToInt

enum class CameraMode(val label: String) {
    // Panorama is parked (AGENTOS_FEATURE_BACKLOG.md › Camera): its stitching engine stays in
    // PanoramaStitcher, but it isn't offered as a mode until hand-held parallax is solved.
    PHOTO("Photo"), PORTRAIT("Portrait"), MACRO("Macro"), VIDEO("Video");

    companion object {
        fun parse(raw: String?): CameraMode? = when (raw?.trim()?.lowercase()) {
            null, "" -> null
            "photo", "picture", "pic", "still" -> PHOTO
            "portrait", "bokeh" -> PORTRAIT
            "macro", "close-up", "closeup", "close up" -> MACRO
            "video", "record", "movie" -> VIDEO
            else -> entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        }
    }
}

enum class Lens { MAIN, ULTRAWIDE, FRONT }

/** What Camera2's AF state machine is reporting, collapsed to what the assist needs. */
enum class FocusStatus { UNKNOWN, SCANNING, FOCUSED, UNFOCUSED, FIXED_FOCUS }

enum class FlashSetting { OFF, AUTO, ON }

/** A detected face in normalized [0,1] preview coordinates. */
data class FaceBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
}

/** Everything the assist looks at for one moment of the live preview. */
data class CameraSnapshot(
    val mode: CameraMode,
    val lens: Lens,
    val frame: FrameStats?,
    val focus: FocusStatus = FocusStatus.UNKNOWN,
    /** Current lens focus distance in diopters (1/m); higher = closer. Null when unknown. */
    val focusDistanceDiopters: Float? = null,
    /** The lens's closest focus in diopters (F34 main: 10 = 10 cm). 0 for fixed-focus lenses. */
    val minFocusDiopters: Float = 0f,
    val evIndex: Int = 0,
    val evMin: Int = 0,
    val evMax: Int = 0,
    /** EV per index step (F34: 0.1). */
    val evStep: Float = 0.1f,
    val zoomRatio: Float = 1f,
    val flashAvailable: Boolean = false,
    val flash: FlashSetting = FlashSetting.OFF,
    val faces: List<FaceBox> = emptyList(),
    /** Device roll from the gravity sensor, degrees; 0 = level. Null when unknown. */
    val rollDegrees: Float? = null,
    /** Gyroscope magnitude, rad/s. */
    val angularSpeed: Float? = null,
    val recording: Boolean = false,
    /** Phone held in landscape. */
    val landscape: Boolean = false,
    /** What the sensor used for the latest frame. */
    val liveIso: Int? = null,
    val liveExposureNs: Long? = null,
    val isoMax: Int = 3200,
    val exposureMaxNs: Long = 100_000_000L,
    /** The user has set ISO + shutter manually (AE off). */
    val manualExposure: Boolean = false,
    val manualFocus: Boolean = false,
    val manualExposureSupported: Boolean = false,
    val manualFocusSupported: Boolean = false,
    val longExposureAuto: Boolean = false,
    val whiteBalanceAuto: Boolean = true,
    /** How long the phone has been held still (gyro under ~0.03 rad/s), seconds. */
    val steadySeconds: Float = 0f,
    /** Consecutive seconds AF has reported unfocused. */
    val unfocusedSeconds: Float = 0f,
)

/** One-tap fixes the camera screen knows how to apply without leaving the viewfinder. */
enum class AssistAction(val label: String) {
    FOCUS_SUBJECT("Focus"),
    EXPOSURE_UP("Brighten"),
    EXPOSURE_DOWN("Darken"),
    METER_SUBJECT("Fix"),
    FLASH_ON("Flash on"),
    FLASH_OFF("Flash off"),
    SWITCH_MACRO("Macro"),
    SWITCH_ULTRAWIDE("0.5×"),
    SWITCH_MAIN("1×"),
    ZOOM_RESET("1×"),
    // Hardware settings — improve photos with the camera's own controls, not post-processing.
    // SET_EXPOSURE carries iso + exposureNs on the tip.
    SET_EXPOSURE("Apply"),
    LONG_EXPOSURE_ON("Enable"),
    WB_TUNGSTEN("Tungsten"),
    WB_CLOUDY("Cloudy"),
    WB_AUTO("Auto WB"),
    MANUAL_FOCUS("Manual"),
    AUTO_EXPOSURE("Auto"),
    APPLY_RECOMMENDED("Apply"),
    // Camera compound demo: capture, read the text, hand it to calendar / medicine reminders.
    SCAN_DOCUMENT("Scan"),
}

enum class TipId {
    OUT_OF_FOCUS, TOO_CLOSE, MACRO_DISTANCE, TOO_DARK, DARK_USE_FLASH, TOO_BRIGHT, BACKLIT, HAZY_LENS,
    SHAKY, PAN_SLOWER, TILTED, FACE_CUT_OFF, FIT_GROUP, DIGITAL_ZOOM, VIDEO_ROTATE, ULTRAWIDE_LOW_LIGHT,
    FLASH_NOT_NEEDED, FRONT_LOW_LIGHT,
    PORTRAIT_MOVE_CLOSER, PORTRAIT_STEP_BACK,
    SHUTTER_TOO_SLOW, STEADY_LOW_NOISE, HIGH_ISO_NOISE, LOW_LIGHT_LONG_EXPOSURE, WARM_CAST, COOL_CAST,
    WB_PRESET_WRONG, AF_STRUGGLING, MANUAL_UNDEREXPOSED, MANUAL_OVEREXPOSED, PORTRAIT_GET_CLOSER,
    RECOMMENDED_SETTINGS,
    DOCUMENT,
}

data class AssistTip(
    val id: TipId,
    val text: String,
    val action: AssistAction? = null,
    val actionAmount: Int = 0,
    /** For SET_EXPOSURE / APPLY_RECOMMENDED: the ISO/shutter pair to apply. */
    val iso: Int? = null,
    val exposureNs: Long? = null,
    /** For APPLY_RECOMMENDED: flash and white balance to set alongside. */
    val flash: FlashSetting? = null,
    val whiteBalance: WbPreset? = null,
    /** A second, smaller line: why these settings. */
    val detail: String? = null,
)

/** "1/125 s" style shutter label. */
fun shutterLabel(ns: Long): String = if (ns >= 500_000_000L) "%.1f s".format(ns / 1e9) else "1/${(1e9 / ns).roundToInt()} s"

/**
 * Goals 2–4 — the live camera "coach". Rules only (no ML, no LLM), ordered by how much each problem
 * ruins a shot: focus first, then exposure, then steadiness, then framing. Each tip carries at most
 * one action the camera screen can apply in place (tap-to-focus, EV ±, flash, lens switch). The
 * screen shows the result as small overlay chips; [TipDebouncer] keeps them from flickering.
 *
 * Thresholds are first drafts tuned against the F34's main camera and need on-device tuning.
 */
object CameraAssist {
    private const val DARK_MEAN = 55.0
    private const val DARK_P95 = 150
    private const val CLIPPED_HIGH = 0.06
    private const val BACKLIT_EDGE = 170.0
    private const val BACKLIT_RATIO = 0.55
    private const val HAZE_RANGE = 45
    private const val SHAKE_RAD_S = 0.6f
    private const val PAN_RAD_S = 1.2f
    private const val TILT_MIN = 2.5f
    private const val TILT_MAX = 15f

    fun evaluate(s: CameraSnapshot): List<AssistTip> {
        val tips = mutableListOf<AssistTip>()
        val f = s.frame
        val dark = f != null && f.meanLuma < DARK_MEAN && f.p95 < DARK_P95
        val oneEvSteps = (1f / s.evStep).roundToInt().coerceAtLeast(1)

        // --- Focus -----------------------------------------------------------------------------
        if (s.lens == Lens.MAIN && s.focus == FocusStatus.UNFOCUSED) {
            val atClosest = s.minFocusDiopters > 0f && (s.focusDistanceDiopters ?: 0f) >= s.minFocusDiopters * 0.9f
            when {
                atClosest && s.mode == CameraMode.MACRO ->
                    tips += AssistTip(TipId.MACRO_DISTANCE, "Too close — hold about ${cm(s.minFocusDiopters)} cm away", AssistAction.FOCUS_SUBJECT)
                atClosest ->
                    tips += AssistTip(TipId.TOO_CLOSE, "Too close to focus — step back or use Macro", AssistAction.SWITCH_MACRO)
                else ->
                    tips += AssistTip(TipId.OUT_OF_FOCUS, "Subject out of focus — tap Focus to recalibrate", AssistAction.FOCUS_SUBJECT)
            }
        }

        // --- Document in view (camera → OCR → calendar / medicine reminders) -------------------
        // Right after focus: a sharp page is what OCR needs, and it's an offer, not a fix.
        if (f?.document == true && s.mode == CameraMode.PHOTO && !s.recording && s.lens != Lens.FRONT) {
            tips += AssistTip(TipId.DOCUMENT, "Looks like a document — scan its text?", AssistAction.SCAN_DOCUMENT)
        }

        // --- Exposure (auto) -------------------------------------------------------------------
        // In manual exposure EV compensation does nothing; hardwareTips' meter covers it.
        if (f != null && !s.manualExposure) {
            val backlit = f.edgeLuma > BACKLIT_EDGE && f.centerLuma < f.edgeLuma * BACKLIT_RATIO
            // On the main lens the settings advisor recommends real ISO/shutter/flash instead of EV.
            val advisor = SettingsAdvisor.applies(s)
            when {
                advisor && !backlit -> Unit
                backlit && !s.recording && s.flashAvailable && s.lens == Lens.MAIN && s.flash == FlashSetting.OFF && s.faces.isNotEmpty() ->
                    tips += AssistTip(TipId.BACKLIT, "Backlit face — try fill flash", AssistAction.FLASH_ON)
                backlit ->
                    tips += AssistTip(TipId.BACKLIT, "Subject is backlit — tap Fix to expose for it", AssistAction.METER_SUBJECT)
                dark && s.lens == Lens.ULTRAWIDE ->
                    tips += AssistTip(TipId.ULTRAWIDE_LOW_LIGHT, "Ultra-wide is weak in low light — switch to 1×", AssistAction.SWITCH_MAIN)
                dark && s.lens == Lens.FRONT && s.evIndex >= s.evMax ->
                    tips += AssistTip(TipId.FRONT_LOW_LIGHT, "Too dark for a selfie — face a light source")
                dark && s.evIndex < s.evMax ->
                    tips += AssistTip(TipId.TOO_DARK, "Scene is dark — brighten exposure", AssistAction.EXPOSURE_UP, oneEvSteps)
                dark && s.flashAvailable && s.flash != FlashSetting.ON && s.mode != CameraMode.VIDEO ->
                    tips += AssistTip(TipId.DARK_USE_FLASH, "Still dark — turn on the flash", AssistAction.FLASH_ON)
                f.clippedHighFraction > CLIPPED_HIGH && s.evIndex > s.evMin ->
                    tips += AssistTip(TipId.TOO_BRIGHT, "Bright areas are washed out — darken exposure", AssistAction.EXPOSURE_DOWN, oneEvSteps)
            }
            if (!advisor && !dark && f.meanLuma > 120 && s.flash == FlashSetting.ON && s.mode != CameraMode.VIDEO) {
                tips += AssistTip(TipId.FLASH_NOT_NEEDED, "Plenty of light — flash not needed", AssistAction.FLASH_OFF)
            }
            // A sharp-focus lock that still yields a flat, low-contrast frame in normal light
            // usually means a smudged lens.
            if (s.focus == FocusStatus.FOCUSED && !dark && f.meanLuma in 70.0..190.0 && f.p95 - f.p05 < HAZE_RANGE) {
                tips += AssistTip(TipId.HAZY_LENS, "Image looks hazy — wipe the lens")
            }
        }

        // --- Hardware settings (ISO / shutter / white balance / manual focus) --------------------
        tips += hardwareTips(s, dark)

        // --- Mode-specific coaching -------------------------------------------------------------
        if (s.mode == CameraMode.PORTRAIT && s.faces.isNotEmpty()) {
            val width = s.faces.maxOf { it.right - it.left }
            when {
                width < 0.10f -> tips += AssistTip(TipId.PORTRAIT_MOVE_CLOSER, "Move closer for a stronger background blur")
                width > 0.55f -> tips += AssistTip(TipId.PORTRAIT_STEP_BACK, "Too close — step back to fit head and shoulders")
            }
        }
        // --- Steadiness ------------------------------------------------------------------------
        val speed = s.angularSpeed
        if (speed != null) {
            if (s.recording && speed > PAN_RAD_S) {
                tips += AssistTip(TipId.PAN_SLOWER, "Pan slower for smoother video")
            } else if (!s.recording && s.mode != CameraMode.VIDEO && speed > SHAKE_RAD_S && (dark || s.mode == CameraMode.MACRO || s.zoomRatio >= 2f)) {
                tips += AssistTip(TipId.SHAKY, "Hold steady — shake will blur this shot")
            }
        }

        // --- Framing ---------------------------------------------------------------------------
        val roll = s.rollDegrees
        if (roll != null && s.lens != Lens.FRONT && abs(roll) in TILT_MIN..TILT_MAX) {
            tips += AssistTip(TipId.TILTED, "Tilted ${abs(roll).roundToInt()}° — level the phone")
        }
        if (s.faces.isNotEmpty()) {
            val edgeFace = s.faces.any { it.left < 0.02f || it.right > 0.98f || it.top < 0.02f || it.bottom > 0.98f }
            if (s.lens == Lens.MAIN && s.zoomRatio <= 1.05f && s.faces.size >= 3 && edgeFace) {
                tips += AssistTip(TipId.FIT_GROUP, "Group doesn't fit — switch to ultra-wide", AssistAction.SWITCH_ULTRAWIDE)
            } else if (edgeFace) {
                tips += AssistTip(TipId.FACE_CUT_OFF, "A face is cut off at the edge — reframe")
            }
        }
        if (s.lens == Lens.MAIN && s.mode == CameraMode.PHOTO && s.zoomRatio > 2.5f) {
            tips += AssistTip(TipId.DIGITAL_ZOOM, "Digital zoom loses detail — move closer instead", AssistAction.ZOOM_RESET)
        }
        if (s.mode == CameraMode.VIDEO && !s.recording && !s.landscape) {
            tips += AssistTip(TipId.VIDEO_ROTATE, "Turn the phone sideways for landscape video")
        }
        return tips
    }

    private const val SLOW_FOR_MOTION_NS = 1_000_000_000L / 60 // slower than 1/60 s blurs movement
    private const val MOTION_SHUTTER_NS = 1_000_000_000L / 125
    private const val STEADY_SECONDS = 2f

    /** Rounds to a standard ISO stop. */
    internal fun isoStop(iso: Int): Int = listOf(50, 100, 200, 400, 800, 1600, 3200).minByOrNull { abs(it - iso) } ?: iso

    /**
     * Recommendations that change a real camera setting. Exposure maths keeps brightness constant:
     * ISO × shutter time is held fixed when trading one for the other (one stop = ×2).
     */
    private fun hardwareTips(s: CameraSnapshot, dark: Boolean): List<AssistTip> = buildList {
        val f = s.frame
        val iso = s.liveIso
        val t = s.liveExposureNs
        val canManual = s.manualExposureSupported && s.lens == Lens.MAIN && s.mode != CameraMode.VIDEO && !s.recording

        // Manual exposure: an exposure meter, since auto isn't correcting anything any more. The fix
        // keeps the user's intent where it can: underexposure raises ISO first (keeps the shutter
        // they chose for motion), overexposure lowers ISO first, then speeds up the shutter.
        if (s.manualExposure && f != null && iso != null && t != null) {
            val stops = kotlin.math.ln(f.meanLuma.coerceAtLeast(1.0) / 118.0) / kotlin.math.ln(2.0)
            val over = stops > 1.0 || f.clippedHighFraction > 0.1
            if (stops < -1.0) {
                val factor = Math.pow(2.0, -stops)
                var newIso = (iso * factor).toInt().coerceAtMost(s.isoMax)
                val remaining = factor * iso / newIso
                val newT = (t * remaining).toLong().coerceAtMost(s.exposureMaxNs)
                newIso = isoStop(newIso)
                add(AssistTip(TipId.MANUAL_UNDEREXPOSED, "Underexposed by ${"%.1f".format(-stops)} stops — try ISO $newIso · ${shutterLabel(newT)}",
                    AssistAction.SET_EXPOSURE, iso = newIso, exposureNs = newT))
            } else if (over) {
                val factor = Math.pow(2.0, stops.coerceAtLeast(1.0))
                var newIso = (iso / factor).toInt().coerceAtLeast(50)
                val remaining = factor * newIso / iso
                val newT = (t / remaining).toLong().coerceAtLeast(1_000_000_000L / 4000)
                newIso = isoStop(newIso)
                add(AssistTip(TipId.MANUAL_OVEREXPOSED, "Overexposed — try ISO $newIso · ${shutterLabel(newT)}",
                    AssistAction.SET_EXPOSURE, iso = newIso, exposureNs = newT))
            }
        }

        // Auto exposure on the main lens: one complete recommendation (ISO, shutter, flash, WB).
        SettingsAdvisor.recommend(s)?.let { r ->
            add(AssistTip(TipId.RECOMMENDED_SETTINGS, "Recommended: ${r.summary()}", AssistAction.APPLY_RECOMMENDED,
                iso = r.iso, exposureNs = r.exposureNs, flash = r.flash, whiteBalance = r.whiteBalance,
                detail = r.reasons.firstOrNull()?.replaceFirstChar { it.uppercase() }))
        }
        // Other lenses (no manual exposure here): flash when ISO is maxed in the dark.
        if (!canManual && dark && iso != null && iso >= s.isoMax && s.flashAvailable && s.flash == FlashSetting.OFF && s.mode != CameraMode.VIDEO) {
            add(AssistTip(TipId.HIGH_ISO_NOISE, "ISO $iso is at its limit — photos will be grainy; flash helps", AssistAction.FLASH_ON))
        }
        // A preset the user picked that clearly doesn't match the light.
        if (f != null && !dark && !s.whiteBalanceAuto) {
            val warm = f.meanCr - 128 > 14 && f.meanCb - 128 < -10
            val cool = f.meanCb - 128 > 12 && f.meanCr - 128 < -6
            if (warm || cool) add(AssistTip(TipId.WB_PRESET_WRONG, "Colours look off with this white balance preset", AssistAction.WB_AUTO))
        }

        // Autofocus keeps failing (low contrast, glass, dim light): offer manual focus.
        if (s.manualFocusSupported && !s.manualFocus && s.unfocusedSeconds >= 3f && s.lens == Lens.MAIN) {
            add(AssistTip(TipId.AF_STRUGGLING, "Autofocus can't lock — focus manually", AssistAction.MANUAL_FOCUS))
        }

        // Portrait without processing: real background blur at f/1.8 needs a close subject.
        if (s.mode == CameraMode.PORTRAIT && s.lens == Lens.MAIN) {
            val d = s.focusDistanceDiopters
            if (d != null && d in 0.01f..1.0f) add(AssistTip(TipId.PORTRAIT_GET_CLOSER, "Subject is ${"%.1f".format(1f / d)} m away — get within 1 m for natural background blur"))
        }
    }

    private fun cm(diopters: Float): Int = if (diopters <= 0f) 0 else (100f / diopters).roundToInt()
}

/**
 * Goal 5 — keeps the overlay calm: a tip appears only after its condition has held for
 * [showAfterMs], lingers [hideAfterMs] after it clears (no flicker as stats wobble), stays hidden
 * [dismissCooldownMs] after the user dismisses or applies it, and at most [maxVisible] show at once
 * (the earliest-priority ones from [CameraAssist.evaluate]'s order). Pure; time is passed in.
 */
class TipDebouncer(
    private val showAfterMs: Long = 800,
    private val hideAfterMs: Long = 1_500,
    private val dismissCooldownMs: Long = 30_000,
    private val maxVisible: Int = 2,
) {
    private val firstSeen = mutableMapOf<TipId, Long>()
    private val lastSeen = mutableMapOf<TipId, Long>()
    private val latest = mutableMapOf<TipId, AssistTip>()
    private val order = mutableMapOf<TipId, Int>()
    private val suppressedUntil = mutableMapOf<TipId, Long>()

    fun update(nowMs: Long, raw: List<AssistTip>): List<AssistTip> {
        val present = raw.map { it.id }.toSet()
        raw.forEachIndexed { i, tip ->
            firstSeen.putIfAbsent(tip.id, nowMs)
            lastSeen[tip.id] = nowMs
            latest[tip.id] = tip
            order[tip.id] = i
        }
        // Forget conditions that have been absent long enough.
        for (id in latest.keys.toList()) {
            if (id !in present && nowMs - (lastSeen[id] ?: 0) > hideAfterMs) {
                firstSeen.remove(id); lastSeen.remove(id); latest.remove(id); order.remove(id)
            }
        }
        return latest.values
            .filter { nowMs - (firstSeen[it.id] ?: nowMs) >= showAfterMs }
            .filter { (suppressedUntil[it.id] ?: 0) <= nowMs }
            .sortedBy { order[it.id] ?: Int.MAX_VALUE }
            .take(maxVisible)
    }

    /** User dismissed or applied [id]: hide it for the cooldown. */
    fun suppress(id: TipId, nowMs: Long) {
        suppressedUntil[id] = nowMs + dismissCooldownMs
    }
}
