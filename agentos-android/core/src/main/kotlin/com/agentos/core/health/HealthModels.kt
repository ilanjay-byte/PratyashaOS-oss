package com.agentos.core.health

/**
 * AGENTOS_HEALTH_FITNESS_PLAN.md — the pure data contract for AgentOS's own health capability.
 * Everything in this package is plain Kotlin with no android.* imports, so the decision logic
 * (recovery, recommendation, medication precautions, sleep estimation, workout auto-detection)
 * is unit-testable on the JVM. AgentOS owns this data end to end: no Health Connect, no Samsung
 * Health, no Google Fit — workouts come from AgentOS's own recorder, a manual log, or an
 * open-standard Bluetooth heart-rate monitor.
 */

enum class WorkoutCategory { CARDIO, STRENGTH, MOBILITY }

/**
 * Session-RPE values (Foster's CR-10 scale) used for training load: load = minutes × [rpe].
 * Fixed per level rather than user-reported per session — a documented simplification, so a
 * recorded or logged workout always has a load even when the user never rated it.
 */
enum class Intensity(val rpe: Int) {
    EASY(3), MODERATE(5), HARD(8);

    fun atMost(cap: Intensity): Intensity = if (ordinal > cap.ordinal) cap else this
}

enum class WorkoutType(val label: String, val category: WorkoutCategory, val defaultIntensity: Intensity) {
    WALK("walk", WorkoutCategory.CARDIO, Intensity.EASY),
    RUN("run", WorkoutCategory.CARDIO, Intensity.MODERATE),
    CYCLE("cycle", WorkoutCategory.CARDIO, Intensity.MODERATE),
    SWIM("swim", WorkoutCategory.CARDIO, Intensity.MODERATE),
    HIIT("HIIT session", WorkoutCategory.CARDIO, Intensity.HARD),
    STRENGTH("strength session", WorkoutCategory.STRENGTH, Intensity.MODERATE),
    YOGA("yoga session", WorkoutCategory.MOBILITY, Intensity.EASY),
    OTHER("workout", WorkoutCategory.CARDIO, Intensity.MODERATE),
    ;

    companion object {
        /** Lenient name lookup for classifier slots and stored rows ("running" → RUN). */
        fun parse(raw: String?): WorkoutType? {
            val text = raw?.trim()?.lowercase() ?: return null
            if (text.isEmpty()) return null
            return when {
                text.startsWith("walk") || text == "hike" || text.startsWith("hiking") -> WALK
                text.startsWith("run") || text.startsWith("jog") -> RUN
                text.startsWith("cycl") || text.startsWith("bik") || text.startsWith("ride") || text == "spin" -> CYCLE
                text.startsWith("swim") -> SWIM
                text.startsWith("hiit") || text.startsWith("interval") || text.startsWith("circuit") -> HIIT
                text.startsWith("strength") || text.startsWith("weight") || text.startsWith("gym") ||
                    text.startsWith("lift") || text.startsWith("resistance") -> STRENGTH
                text.startsWith("yoga") || text.startsWith("stretch") || text.startsWith("mobility") ||
                    text.startsWith("pilates") -> YOGA
                else -> entries.firstOrNull { it.name.equals(text, ignoreCase = true) }
            }
        }
    }
}

enum class WorkoutSource { RECORDED, MANUAL, TRACKER }

data class WorkoutRecord(
    val type: WorkoutType,
    val intensity: Intensity,
    val startMillis: Long,
    val endMillis: Long,
    val steps: Int? = null,
    val avgHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    val source: WorkoutSource = WorkoutSource.MANUAL,
) {
    val durationMinutes: Int get() = ((endMillis - startMillis) / 60_000L).toInt().coerceAtLeast(0)

    /** Session-RPE training load (arbitrary units). */
    val load: Int get() = durationMinutes * intensity.rpe
}

enum class SleepSource { ESTIMATED, LOGGED, TRACKER }

/** One night's sleep, keyed by when the user woke up. */
data class SleepNight(
    val startMillis: Long,
    val endMillis: Long,
    val source: SleepSource,
    /** Brief screen-on wake-ups inside the window (estimates only). */
    val interruptions: Int = 0,
    /** Time actually asleep when known (an estimate subtracts its brief wake-ups); else the span. */
    val asleepMillis: Long? = null,
) {
    val hours: Double get() = (asleepMillis ?: (endMillis - startMillis)).coerceAtLeast(0L) / 3_600_000.0
}

/**
 * Weekly targets per goal. GENERAL_FITNESS mirrors the WHO adult guideline (150 min moderate
 * aerobic activity + 2 muscle-strengthening days/week); WEIGHT_LOSS uses ACSM's 200–300 min/week
 * range for weight management. Vigorous minutes count double toward [cardioMinutes], as in the
 * WHO guideline. These are general public-health numbers, not personalized prescriptions.
 */
enum class FitnessGoal(val label: String, val cardioMinutes: Int, val strengthSessions: Int, val dailySteps: Int) {
    GENERAL_FITNESS("general fitness", 150, 2, 7_000),
    ENDURANCE("endurance", 200, 1, 8_000),
    STRENGTH("strength", 90, 3, 7_000),
    WEIGHT_LOSS("weight loss", 250, 2, 10_000),
    ;

    companion object {
        fun parse(raw: String?): FitnessGoal? {
            val text = raw?.trim()?.lowercase() ?: return null
            return when {
                Regex("""lose|weight\s*loss|fat|slim|lean""").containsMatchIn(text) -> WEIGHT_LOSS
                Regex("""strength|strong|muscle|bulk|lift|tone""").containsMatchIn(text) -> STRENGTH
                Regex("""endurance|stamina|marathon|\b(?:5|10|21)\s*k\b|cardio|run|cycl""").containsMatchIn(text) -> ENDURANCE
                Regex("""general|fit|health|active|maintain""").containsMatchIn(text) -> GENERAL_FITNESS
                else -> entries.firstOrNull { it.name.equals(text, ignoreCase = true) }
            }
        }
    }
}
