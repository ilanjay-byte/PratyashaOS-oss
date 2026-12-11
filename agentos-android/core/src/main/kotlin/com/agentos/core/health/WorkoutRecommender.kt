package com.agentos.core.health

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlin.math.ceil
import kotlin.math.roundToInt

data class WeeklyProgress(
    val goal: FitnessGoal,
    /** WHO-style equivalent minutes: vigorous ×2, moderate ×1, easy ×0.5. */
    val cardioMinutes: Int,
    val strengthSessions: Int,
    val workouts: Int,
    /** Days left in the week including today (Monday-start week): 7 on Monday, 1 on Sunday. */
    val daysLeft: Int,
    val weekStartMillis: Long,
) {
    val cardioRemaining: Int get() = (goal.cardioMinutes - cardioMinutes).coerceAtLeast(0)
    val strengthRemaining: Int get() = (goal.strengthSessions - strengthSessions).coerceAtLeast(0)
    val cardioFraction: Double get() = cardioMinutes.toDouble() / goal.cardioMinutes
    val strengthFraction: Double get() = if (goal.strengthSessions == 0) 1.0 else strengthSessions.toDouble() / goal.strengthSessions

    fun summaryLines(): List<String> = listOf(
        "$cardioMinutes of ${goal.cardioMinutes} cardio minutes this week",
        "$strengthSessions of ${goal.strengthSessions} strength session${if (goal.strengthSessions == 1) "" else "s"} this week",
    )
}

data class WorkoutPlan(
    val type: WorkoutType,
    val intensity: Intensity,
    val durationMinutes: Int,
    val isRestDay: Boolean,
    val headline: String,
    val readiness: Readiness,
    val weekly: WeeklyProgress,
    val reasons: List<String>,
    val cautions: List<String>,
)

/**
 * Goals 3–6 — picks the next workout. Decision order, each step only ever able to make the plan
 * *easier* than the step before it:
 *  1. Readiness ([RecoveryModel]) sets the ceiling: REST → rest/gentle movement only, MODERATE →
 *     no HARD sessions.
 *  2. The weekly goal decides *what*: whichever of cardio/strength is furthest behind its target,
 *     skipping strength if the last strength session was under 48h ago.
 *  3. The user's own history decides the cardio *type* (their most frequent one — goal 5,
 *     "based on the user's activities"), falling back to a goal default.
 *  4. Confirmed medication precautions cap intensity and swap out excluded types (goal 6).
 * Pure function: no clock, no IO — callers pass `nowMillis`/`zone`.
 */
object WorkoutRecommender {
    private const val HOUR_MS = 3_600_000L
    const val BEGINNER_MAX_MINUTES = 30

    fun weeklyProgress(nowMillis: Long, workouts: List<WorkoutRecord>, goal: FitnessGoal, zone: ZoneId): WeeklyProgress {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(zone).toInstant().toEpochMilli()
        val thisWeek = workouts.filter { it.startMillis >= weekStart && it.startMillis <= nowMillis }
        val cardio = thisWeek.filter { it.type.category == WorkoutCategory.CARDIO }.sumOf { w ->
            when (w.intensity) {
                Intensity.HARD -> w.durationMinutes * 2.0
                Intensity.MODERATE -> w.durationMinutes.toDouble()
                Intensity.EASY -> w.durationMinutes * 0.5
            }
        }
        return WeeklyProgress(
            goal = goal,
            cardioMinutes = cardio.roundToInt(),
            strengthSessions = thisWeek.count { it.type.category == WorkoutCategory.STRENGTH },
            workouts = thisWeek.size,
            daysLeft = 8 - today.dayOfWeek.value,
            weekStartMillis = weekStart,
        )
    }

    /** The user's most frequent steady cardio type over the history, or a goal-based default. */
    internal fun preferredCardio(workouts: List<WorkoutRecord>, goal: FitnessGoal): WorkoutType {
        val steady = setOf(WorkoutType.WALK, WorkoutType.RUN, WorkoutType.CYCLE, WorkoutType.SWIM)
        val favourite = workouts.filter { it.type in steady }
            .groupingBy { it.type }.eachCount()
            .maxWithOrNull(compareBy<Map.Entry<WorkoutType, Int>> { it.value }.thenBy { -it.key.ordinal })
            ?.key
        return favourite ?: if (goal == FitnessGoal.ENDURANCE) WorkoutType.RUN else WorkoutType.WALK
    }

    fun recommend(
        nowMillis: Long,
        goal: FitnessGoal,
        workouts: List<WorkoutRecord>,
        sleep: List<SleepNight>,
        stepsToday: Int?,
        precautions: List<ActivePrecaution> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault(),
        restingHeartRates: List<Int> = emptyList(),
    ): WorkoutPlan {
        val readiness = RecoveryModel.evaluate(nowMillis, workouts, sleep, precautions, zone, restingHeartRates)
        val weekly = weeklyProgress(nowMillis, workouts, goal, zone)
        val combined = MedicationPrecautions.combine(precautions)
        val past = workouts.filter { it.endMillis <= nowMillis }
        val reasons = readiness.reasons.toMutableList()
        reasons += weekly.summaryLines()
        stepsToday?.let { reasons += "%,d of %,d steps so far today".format(it, goal.dailySteps) }

        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val loadToday = past.filter { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() == today }.sumOf { it.load }
        if (loadToday >= 150) reasons += "You've already trained today"

        // 1. Rest days.
        if (readiness.level == ReadinessLevel.REST || loadToday >= 150) {
            val gentle = if ((stepsToday ?: 0) < goal.dailySteps / 2) WorkoutType.WALK else WorkoutType.YOGA
            val type = substitute(gentle, combined.excludedTypes, WorkoutType.YOGA)
            val minutes = 20
            val headline = if (loadToday >= 150) {
                "You've done enough for today — a gentle ${minutes}-minute ${type.label} at most, if you feel like it"
            } else {
                "Take a rest day — a gentle ${minutes}-minute ${type.label} at most"
            }
            return WorkoutPlan(type, Intensity.EASY, minutes, true, headline, readiness, weekly, reasons, combined.cautions)
        }

        // 2. What the week still needs.
        val lastStrength = past.filter { it.type.category == WorkoutCategory.STRENGTH }.maxByOrNull { it.endMillis }
        val strengthRecovered = lastStrength == null || (nowMillis - lastStrength.endMillis) >= 48 * HOUR_MS
        // Whichever is further behind; on a tie the goal's own focus wins.
        val wantStrength = weekly.strengthRemaining > 0 && strengthRecovered && (
            weekly.cardioRemaining == 0 ||
                weekly.strengthFraction < weekly.cardioFraction ||
                (weekly.strengthFraction == weekly.cardioFraction && goal == FitnessGoal.STRENGTH)
            )

        val levelCap = if (readiness.level == ReadinessLevel.READY) Intensity.HARD else Intensity.MODERATE
        val cap = levelCap.atMost(combined.intensityCap)
        val hardRecovered = readiness.hoursSinceLastHard == null || readiness.hoursSinceLastHard >= 72
        val hardThisWeek = past.any { it.intensity == Intensity.HARD && it.startMillis >= weekly.weekStartMillis }

        var type: WorkoutType
        var intensity: Intensity
        var minutes: Int
        if (wantStrength) {
            type = WorkoutType.STRENGTH
            intensity = if (goal == FitnessGoal.STRENGTH && readiness.level == ReadinessLevel.READY) Intensity.HARD else Intensity.MODERATE
            minutes = if (goal == FitnessGoal.STRENGTH) 45 else 30
        } else {
            type = preferredCardio(past, goal)
            val pushHard = readiness.level == ReadinessLevel.READY && hardRecovered && !hardThisWeek &&
                (goal == FitnessGoal.ENDURANCE || goal == FitnessGoal.WEIGHT_LOSS) && weekly.cardioRemaining > 0
            intensity = if (pushHard) Intensity.HARD else Intensity.MODERATE
            minutes = if (weekly.cardioRemaining == 0) {
                30
            } else {
                val sessionsLeft = ceil(weekly.daysLeft * 4.0 / 7.0).toInt().coerceAtLeast(1)
                val equivalent = weekly.cardioRemaining.toDouble() / sessionsLeft
                if (intensity == Intensity.HARD) equivalent / 2 else equivalent
            }.let { roundTo5(it.toDouble()).coerceIn(20, 60) }
            if (weekly.cardioRemaining == 0 && weekly.strengthRemaining == 0) {
                reasons += "You've already hit this week's targets — this one just keeps you moving"
            }
        }

        // 3. Caps and exclusions — only ever easier.
        intensity = intensity.atMost(cap)
        // Not fully recovered: keep the session shorter as well as capped below HARD.
        if (readiness.level == ReadinessLevel.MODERATE) {
            val shortened = roundTo5(minutes * 0.75).coerceAtLeast(20)
            if (shortened < minutes) {
                minutes = shortened
                reasons += "Kept shorter because you're not fully recovered"
            }
        }
        // Starting out: with no workouts in the history window there's no evidence the user can
        // handle the weekly-target-derived dose yet, so begin small and build up.
        if (past.isEmpty()) {
            intensity = intensity.atMost(Intensity.MODERATE)
            minutes = minutes.coerceAtMost(BEGINNER_MAX_MINUTES)
            reasons += "Starting with a shorter session since there's no workout history yet"
        }
        val fallback = if (type.category == WorkoutCategory.STRENGTH) WorkoutType.WALK else WorkoutType.YOGA
        val swapped = substitute(type, combined.excludedTypes, fallback)
        if (swapped != type) {
            reasons += "Swapped ${type.label} for ${swapped.label} because of your medication precautions"
            type = swapped
        }
        if (intensity == Intensity.EASY) minutes = minutes.coerceAtMost(30)

        val effort = when (intensity) {
            Intensity.EASY -> "easy"
            Intensity.MODERATE -> if (type == WorkoutType.WALK) "brisk" else "moderate"
            Intensity.HARD -> if (type == WorkoutType.RUN || type == WorkoutType.CYCLE) "interval" else "hard"
        }
        val headline = "Go for a $minutes-minute $effort ${type.label}"
        return WorkoutPlan(type, intensity, minutes, false, headline, readiness, weekly, reasons, combined.cautions)
    }

    /** [preferred] unless it's excluded, then the first non-excluded of WALK/CYCLE/[fallback]. */
    internal fun substitute(preferred: WorkoutType, excluded: Set<WorkoutType>, fallback: WorkoutType): WorkoutType =
        listOf(preferred, WorkoutType.WALK, WorkoutType.CYCLE, fallback, WorkoutType.YOGA).first { it !in excluded }

    private fun roundTo5(value: Double): Int = ((value / 5.0).roundToInt() * 5)

    /** One readable paragraph for a card or voice reply. Disclaimer is appended by the caller. */
    fun describe(plan: WorkoutPlan): String = buildString {
        append(plan.headline).append('.')
        append(" Readiness ${plan.readiness.score}/100.")
        val why = plan.reasons.take(4)
        if (why.isNotEmpty()) append(" ").append(why.joinToString("; ")).append('.')
        if (plan.cautions.isNotEmpty()) append(" ").append(plan.cautions.joinToString(" "))
    }
}
