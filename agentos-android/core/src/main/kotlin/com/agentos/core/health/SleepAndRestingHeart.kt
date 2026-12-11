package com.agentos.core.health

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** What a tracker knows about a night beyond its start/end (the Noise watch's SESleepData). */
data class SleepStages(
    val lightMinutes: Int?,
    val deepMinutes: Int?,
    val remMinutes: Int?,
    val awakeMinutes: Int?,
    /** The watch's own 0–100 sleep score. */
    val score: Int?,
)

/**
 * Resting heart rate from the watch's 5-minute samples. The Noise watch never fills its own
 * resting field (2026-11-09), so it's derived: the mean of the lowest 20% of readings taken while
 * asleep — or between midnight and 6 AM when there's no sleep record — needing at least 30
 * minutes of readings. Pure; times are epoch millis.
 */
object RestingHeartRate {
    const val MIN_SAMPLES = 6
    /** Rise over the personal baseline that costs readiness (first-draft cut-offs, human checkpoint). */
    const val MILD_RISE_BPM = 5
    const val HIGH_RISE_BPM = 8

    fun fromSamples(samples: List<Pair<Long, Int>>, windowStart: Long, windowEnd: Long): Int? {
        val inWindow = samples.filter { (t, bpm) -> bpm in 30..200 && t in windowStart until windowEnd }.map { it.second }.sorted()
        if (inWindow.size < MIN_SAMPLES) return null
        val lowest = inWindow.take(maxOf(3, inWindow.size / 5))
        return lowest.average().roundToInt()
    }

    /** Median of the earlier days' values — the personal "usual", from at least 3 days. */
    fun baseline(previous: List<Int>): Int? {
        val v = previous.takeLast(7).sorted()
        if (v.size < 3) return null
        return if (v.size % 2 == 1) v[v.size / 2] else ((v[v.size / 2 - 1] + v[v.size / 2]) / 2.0).roundToInt()
    }
}

object SleepSummary {
    private fun clock(ms: Long, zone: ZoneId) = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH).format(Instant.ofEpochMilli(ms).atZone(zone))
    private fun mins(m: Int) = if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"

    /** "how did I sleep" — code-owned wording, never model-generated. */
    fun describe(night: SleepNight?, stages: SleepStages?, restingHr: Int?, usualHr: Int?, zone: ZoneId): String {
        if (night == null) {
            return "I don't have a sleep record for last night. Wear your watch to bed (and sync it), or tell me — \"I slept 7 hours\"."
        }
        return buildString {
            append("You slept ${RecoveryModel.fmtHours(night.hours)}, ${clock(night.startMillis, zone)}–${clock(night.endMillis, zone)}")
            append(when (night.source) { SleepSource.TRACKER -> " (from your watch)"; SleepSource.ESTIMATED -> " (estimated from phone use)"; else -> "" })
            append(".")
            if (stages != null) {
                val parts = listOfNotNull(
                    stages.deepMinutes?.let { "${mins(it)} deep" },
                    stages.lightMinutes?.let { "${mins(it)} light" },
                    stages.remMinutes?.takeIf { it > 0 }?.let { "${mins(it)} REM" },
                    stages.awakeMinutes?.takeIf { it > 0 }?.let { "${mins(it)} awake" },
                )
                if (parts.isNotEmpty()) append(" ").append(parts.joinToString(", ").replaceFirstChar { it.uppercase() }).append(".")
                stages.score?.let { append(" Sleep score $it/100.") }
            }
            restingHr?.let { r ->
                append(" Resting heart rate $r bpm")
                if (usualHr != null) {
                    val d = r - usualHr
                    append(when {
                        d >= RestingHeartRate.MILD_RISE_BPM -> " — $d above your usual $usualHr, so take it a little easier today"
                        d <= -3 -> " — below your usual $usualHr"
                        else -> ", about your usual"
                    })
                }
                append(".")
            }
            if (night.hours < RecoveryModel.SLEEP_TARGET_HOURS) append(" That's under the 7-hour target.")
        }
    }
}
