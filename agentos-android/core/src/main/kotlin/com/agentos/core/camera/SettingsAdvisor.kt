package com.agentos.core.camera

import kotlin.math.ln
import kotlin.math.roundToInt

/** White-balance presets the camera hardware offers (Camera2 CONTROL_AWB_MODE). */
enum class WbPreset(val label: String) { AUTO("Auto"), DAYLIGHT("Daylight"), CLOUDY("Cloudy"), FLUORESCENT("Fluorescent"), TUNGSTEN("Tungsten") }

/** A complete set of hardware settings for the next shot, and why. */
data class RecommendedSettings(
    val iso: Int,
    val exposureNs: Long,
    val flash: FlashSetting,
    val whiteBalance: WbPreset,
    val reasons: List<String>,
) {
    fun summary(): String = buildList {
        add("ISO $iso")
        add(shutterLabel(exposureNs))
        if (flash == FlashSetting.ON) add("Flash on")
        if (whiteBalance != WbPreset.AUTO) add(whiteBalance.label)
    }.joinToString(" · ")
}

/**
 * Item 1 of the camera brief: recommend the *camera settings* that get a good photo, using only the
 * hardware's own controls (ISO, shutter, flash, white balance, focus; the f/1.8 aperture is fixed).
 *
 * Exposure starts from what the camera's own metering just chose (live auto ISO × shutter = the
 * exposure the scene needs). From that:
 *  1. Shutter: as slow as is safe, because slower = lower ISO = less grain. Safe means 1/125 s
 *     with people or movement, 1/60 s in Macro (magnified shake), 1/30 s hand-held (the main lens
 *     has OIS), the sensor's 1/10 s maximum when the phone has been still for 2 s.
 *  2. ISO: the lowest standard stop that keeps the same exposure at that shutter.
 *  3. Flash: when ISO would have to go past 2000 and the subject is within flash range (~3 m by
 *     the lens's focus distance), or for a backlit face; never in Video.
 *  4. White balance: the preset matching the colour cast auto WB left (preview Cb/Cr).
 * Only recommended when clearly better than what auto is doing: ≥ 1 stop less ISO, a shutter auto
 * chose that's too slow for the movement, or a flash/WB change.
 */
object SettingsAdvisor {
    private const val NS = 1_000_000_000L
    const val MOTION_SHUTTER_NS = NS / 125
    const val MACRO_SHUTTER_NS = NS / 60
    const val HANDHELD_SHUTTER_NS = NS / 30
    private const val FLASH_RANGE_DIOPTERS = 1f / 3f
    private const val STEADY_SECONDS = 2f
    /** Above this the sensor is near its 3200 limit and grain gets heavy — time for flash. */
    private const val FLASH_ISO = 2000

    fun applies(s: CameraSnapshot): Boolean =
        s.manualExposureSupported && s.lens == Lens.MAIN && !s.manualExposure && !s.recording &&
            (s.mode == CameraMode.PHOTO || s.mode == CameraMode.PORTRAIT || s.mode == CameraMode.MACRO) &&
            s.liveIso != null && s.liveExposureNs != null && s.frame != null

    fun recommend(s: CameraSnapshot): RecommendedSettings? {
        if (!applies(s)) return null
        val f = s.frame!!
        val autoIso = s.liveIso!!
        val autoT = s.liveExposureNs!!
        val reasons = mutableListOf<String>()
        var exposure = autoIso.toDouble() * autoT // ISO·ns — what the scene needs
        if (f.clippedHighFraction > 0.06) {
            exposure /= 2 // protect blown highlights by one stop
            reasons += "one stop darker to keep the bright areas"
        }

        val moving = s.faces.isNotEmpty() || (s.angularSpeed ?: 0f) > 0.25f
        val steady = s.steadySeconds >= STEADY_SECONDS && s.faces.isEmpty()
        val maxT = when {
            moving -> MOTION_SHUTTER_NS
            s.mode == CameraMode.MACRO -> MACRO_SHUTTER_NS
            steady -> s.exposureMaxNs
            else -> HANDHELD_SHUTTER_NS
        }
        // Lowest standard ISO that reaches the exposure at the slowest safe shutter, then the
        // shutter fine-tuned so brightness matches what the meter asked for.
        val isoNeeded = exposure / maxT
        var iso = STOPS.firstOrNull { it >= isoNeeded && it <= s.isoMax } ?: s.isoMax
        var t = (exposure / iso).toLong().coerceIn(NS / 4000, maxT)
        val underBy = exposure / (iso.toDouble() * t) // > 1 means still too dark at max ISO
        when {
            moving && t <= MOTION_SHUTTER_NS -> reasons += "1/125 s freezes ${if (s.faces.isNotEmpty()) "people" else "movement"}"
            steady && t > HANDHELD_SHUTTER_NS -> reasons += "phone is still, so a slow shutter keeps ISO low"
        }
        if (iso <= 200 && autoIso > 200) reasons += "ISO $iso keeps grain low"

        val subjectInFlashRange = (s.focusDistanceDiopters ?: 0f) >= FLASH_RANGE_DIOPTERS
        val backlit = f.edgeLuma > 170 && f.centerLuma < f.edgeLuma * 0.55
        val flash = when {
            !s.flashAvailable -> s.flash
            (iso > FLASH_ISO || underBy > 1.4) && subjectInFlashRange -> {
                // With flash the ambient exposure can drop: shorter shutter, lower ISO. That replaces
                // the slow-shutter plan, so its reasons no longer apply — flash leads.
                t = minOf(t, MOTION_SHUTTER_NS); iso = 400
                reasons.removeAll { "slow shutter" in it || "freezes" in it || "grain low" in it }
                reasons.add(0, "low light and the subject is close enough for flash")
                FlashSetting.ON
            }
            backlit && s.faces.isNotEmpty() -> { reasons += "fill flash lights a backlit face"; FlashSetting.ON }
            s.flash == FlashSetting.ON && iso <= 400 -> { reasons += "enough light without flash"; FlashSetting.OFF }
            else -> s.flash
        }
        if (flash != FlashSetting.ON && underBy > 1.4) reasons += "still dark at ISO ${s.isoMax} — add light or hold very still"

        val warm = f.meanCr - 128 > 14 && f.meanCb - 128 < -10
        val cool = f.meanCb - 128 > 12 && f.meanCr - 128 < -6
        val wb = when {
            !s.whiteBalanceAuto -> null // the user picked a preset; WB_PRESET_WRONG covers a bad one
            warm -> { reasons += "Tungsten white balance for warm indoor light"; WbPreset.TUNGSTEN }
            cool -> { reasons += "Cloudy white balance warms bluish light"; WbPreset.CLOUDY }
            else -> WbPreset.AUTO
        } ?: WbPreset.AUTO

        // Aperture is fixed at f/1.8: very close subjects have a razor-thin sharp zone.
        val d = s.focusDistanceDiopters
        if (d != null && d >= 3.3f) reasons += "f/1.8 is fixed — at ${(100f / d).roundToInt()} cm only a thin slice is sharp, so tap to focus on the key detail"

        // Only surface it when it clearly beats auto.
        val isoGainStops = ln(autoIso.toDouble() / iso) / ln(2.0)
        val shutterFix = autoT > maxT && moving
        val flashChange = flash != s.flash && flash == FlashSetting.ON
        val wbChange = wb != WbPreset.AUTO
        if (isoGainStops < 1.0 && !shutterFix && !flashChange && !wbChange) return null
        if (shutterFix && reasons.none { "freezes" in it }) reasons.add(0, "auto chose ${shutterLabel(autoT)}, too slow for movement")
        return RecommendedSettings(iso, t, flash, wb, reasons)
    }

    /** Standard ⅓-stop ISO series — picking the next one up costs at most ⅓ stop of extra grain. */
    private val STOPS = listOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200)
}
