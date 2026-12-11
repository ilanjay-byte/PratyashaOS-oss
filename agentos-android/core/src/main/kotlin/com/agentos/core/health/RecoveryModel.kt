package com.agentos.core.health

import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

enum class ReadinessLevel { READY, MODERATE, REST }

data class Readiness(
    val score: Int,
    val level: ReadinessLevel,
    /** Plain-language reasons, most important first — shown to the user verbatim. */
    val reasons: List<String>,
    val lastNightSleepHours: Double?,
    val acuteChronicRatio: Double?,
    val hoursSinceLastHard: Double?,
)

/**
 * Goals 3 and 4 — "has the user recovered enough for the next workout?". A transparent,
 * rule-based score (no ML, no LLM) so every point deducted can be explained back to the user.
 *
 * Inputs and the literature each rule leans on:
 *  - Training load = session-RPE × minutes (Foster 2001). Acute (7-day) vs chronic (28-day weekly
 *    average) load ratio — the ACWR "sweet spot" is roughly 0.8–1.3, with injury risk rising above
 *    ~1.5 (Gabbett 2016). Only used once there are 14+ days of history, since a chronic average
 *    from a few days is meaningless.
 *  - Hours since the last HARD session — 48h is the common rule of thumb for recovering from a
 *    high-intensity session.
 *  - Last night's sleep against the 7h adult guideline (CDC/AASM), plus a 3-night sleep debt.
 *
 * HUMAN CHECKPOINT: the deduction sizes and level cut-offs are a first draft and need review,
 * same as [PrecautionFlag]'s caution text. Missing data never costs points — it just means the
 * corresponding reason says so, so a new user isn't told to rest for lack of history.
 */
object RecoveryModel {
    const val SLEEP_TARGET_HOURS = 7.0
    const val READY_THRESHOLD = 75
    const val MODERATE_THRESHOLD = 45

    private const val DAY_MS = 86_400_000L
    private const val HOUR_MS = 3_600_000L

    fun evaluate(
        nowMillis: Long,
        workouts: List<WorkoutRecord>,
        sleep: List<SleepNight>,
        precautions: List<ActivePrecaution> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault(),
        /** Daily resting heart rates, oldest first, today's/last night's last (watch-derived). */
        restingHeartRates: List<Int> = emptyList(),
    ): Readiness {
        val reasons = mutableListOf<String>()
        var score = 100

        // --- Sleep ---------------------------------------------------------------------------
        val recentSleep = sleep.filter { it.endMillis <= nowMillis && nowMillis - it.endMillis < 3 * DAY_MS }
            .sortedByDescending { it.endMillis }
        val lastNight = recentSleep.firstOrNull()?.takeIf { nowMillis - it.endMillis < 20 * HOUR_MS }
        val lastNightHours = lastNight?.hours
        if (lastNightHours == null) {
            reasons += "No sleep recorded for last night, so sleep isn't counted"
        } else {
            val estimated = if (lastNight.source == SleepSource.ESTIMATED) " (estimated from phone use)" else ""
            val deduction = when {
                lastNightHours < 5.0 -> 40
                lastNightHours < 6.0 -> 30
                lastNightHours < SLEEP_TARGET_HOURS -> 10
                else -> 0
            }
            score -= deduction
            reasons += if (deduction > 0) {
                "You slept ${fmtHours(lastNightHours)} last night$estimated, under the ${SLEEP_TARGET_HOURS.toInt()}h target"
            } else {
                "You slept ${fmtHours(lastNightHours)} last night$estimated"
            }
        }
        val debt = recentSleep.take(3).sumOf { (SLEEP_TARGET_HOURS - it.hours).coerceAtLeast(0.0) }
        if (recentSleep.size >= 2 && debt > 2.0) {
            score -= if (debt > 4.0) 15 else 8
            reasons += "You're about ${fmtHours(debt)} short on sleep over the last ${recentSleep.take(3).size} nights"
        }

        // --- Resting heart rate vs the personal baseline -------------------------------------
        // An elevated morning resting HR is a classic incomplete-recovery sign. Needs 3+ earlier
        // days for a baseline; without one it's reported but costs nothing (missing data rule).
        restingHeartRates.lastOrNull()?.let { latest ->
            val usual = RestingHeartRate.baseline(restingHeartRates.dropLast(1))
            if (usual == null) {
                reasons += "Resting heart rate $latest bpm (a few more nights on the watch will give a baseline)"
            } else {
                val rise = latest - usual
                when {
                    rise >= RestingHeartRate.HIGH_RISE_BPM -> { score -= 20; reasons += "Resting heart rate $latest bpm is $rise above your usual $usual — you may not be fully recovered" }
                    rise >= RestingHeartRate.MILD_RISE_BPM -> { score -= 10; reasons += "Resting heart rate $latest bpm is a little above your usual $usual" }
                    else -> reasons += "Resting heart rate $latest bpm, in line with your usual $usual"
                }
            }
        }

        // --- Recent hard effort --------------------------------------------------------------
        val past = workouts.filter { it.endMillis <= nowMillis }
        val lastHard = past.filter { it.intensity == Intensity.HARD }.maxByOrNull { it.endMillis }
        val hoursSinceHard = lastHard?.let { (nowMillis - it.endMillis).toDouble() / HOUR_MS }
        if (hoursSinceHard != null && hoursSinceHard < 48) {
            score -= if (hoursSinceHard < 24) 30 else 15
            reasons += "Your last hard ${lastHard.type.label} was ${hoursSinceHard.roundToInt()}h ago (48h is a typical recovery window)"
        }

        // --- Training load (ACWR) ------------------------------------------------------------
        val historyDays = past.minOfOrNull { it.startMillis }?.let { (nowMillis - it) / DAY_MS } ?: 0
        val acute = past.filter { nowMillis - it.endMillis < 7 * DAY_MS }.sumOf { it.load }
        val chronicWeekly = past.filter { nowMillis - it.endMillis < 28 * DAY_MS }.sumOf { it.load } / 4.0
        val acwr = if (historyDays >= 14 && chronicWeekly > 0) acute / chronicWeekly else null
        if (acwr != null) {
            when {
                acwr > 1.5 -> {
                    score -= 30
                    reasons += "This week's training load is ${"%.1f".format(acwr)}× your 4-week average — a big jump"
                }
                acwr > 1.3 -> {
                    score -= 10
                    reasons += "This week's training load is ${"%.1f".format(acwr)}× your 4-week average — on the high side"
                }
            }
        }

        // --- Consecutive training days -------------------------------------------------------
        val streak = consecutiveTrainingDays(nowMillis, past, zone)
        if (streak >= 3) {
            score -= 10
            reasons += "You've trained $streak days in a row"
        }

        // --- Medication precautions (conservative only) --------------------------------------
        val combined = MedicationPrecautions.combine(precautions)
        if (PrecautionFlag.ACUTE_INFECTION in precautions.flatMap { it.flags }) {
            if (score > MODERATE_THRESHOLD - 1) {
                score = MODERATE_THRESHOLD - 1
            }
            reasons += "You're on an antibiotic course, so recovery comes first"
        } else if (combined.intensityCap == Intensity.EASY && score >= READY_THRESHOLD) {
            score = READY_THRESHOLD - 1
        }

        score = score.coerceIn(0, 100)
        val level = when {
            score >= READY_THRESHOLD -> ReadinessLevel.READY
            score >= MODERATE_THRESHOLD -> ReadinessLevel.MODERATE
            else -> ReadinessLevel.REST
        }
        if (past.isEmpty()) reasons += "No workouts logged yet — log or record one so recovery can be tracked"
        return Readiness(score, level, reasons, lastNightHours, acwr, hoursSinceHard)
    }

    /** Calendar days (ending yesterday or today) with at least one workout, counted backwards. */
    internal fun consecutiveTrainingDays(nowMillis: Long, workouts: List<WorkoutRecord>, zone: ZoneId): Int {
        if (workouts.isEmpty()) return 0
        val dayIndex = { millis: Long -> Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay() }
        val days = workouts.map { dayIndex(it.startMillis) }.toSet()
        var day = dayIndex(nowMillis)
        if (day !in days) day -= 1
        var count = 0
        while (day in days) {
            count++
            day--
        }
        return count
    }

    fun fmtHours(hours: Double): String {
        val totalMinutes = (hours * 60).roundToInt()
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return if (m == 0) "${h}h" else "${h}h ${m}m"
    }
}
