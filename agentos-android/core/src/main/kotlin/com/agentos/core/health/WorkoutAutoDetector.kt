package com.agentos.core.health

/**
 * Goal 1 (low priority) — identifies a recorded session's type from movement when the user just
 * said "start a workout". v1 uses step cadence from Sensor.TYPE_STEP_DETECTOR timestamps, which
 * the F34 exposes natively (no ML model, no continuous accelerometer stream):
 *  - running cadence is typically ≥ ~140 steps/min, walking ~90–130 (Tudor-Locke et al.).
 *  - a long session with very few steps is something the phone can't see well (cycling, strength,
 *    yoga) — reported as OTHER with low confidence rather than guessed.
 * The intensity guess uses the same published cadence bands: ≥100 spm ≈ moderate walking
 * (Tudor-Locke 2019), ≥160 spm running ≈ hard.
 */
object WorkoutAutoDetector {
    data class Detection(val type: WorkoutType, val intensity: Intensity, val cadenceSpm: Int?, val confident: Boolean)

    private const val MIN_ACTIVE_FRACTION = 0.4

    /**
     * [stepTimestampsMillis] — one entry per detected step during the session.
     * Cadence is measured over "active" minutes only (minutes with ≥ 30 steps), so pausing at a
     * traffic light doesn't drag a run's cadence down into walking range.
     */
    fun detect(startMillis: Long, endMillis: Long, stepTimestampsMillis: List<Long>): Detection {
        val durationMin = ((endMillis - startMillis) / 60_000.0).coerceAtLeast(1.0 / 60)
        val perMinute = stepTimestampsMillis.filter { it in startMillis..endMillis }
            .groupingBy { (it - startMillis) / 60_000L }.eachCount()
        val active = perMinute.values.filter { it >= 30 }
        val activeFraction = active.size / durationMin
        if (active.isEmpty() || activeFraction < MIN_ACTIVE_FRACTION) {
            return Detection(WorkoutType.OTHER, Intensity.MODERATE, null, confident = false)
        }
        val cadence = active.average().toInt()
        return when {
            cadence >= 140 -> Detection(WorkoutType.RUN, if (cadence >= 160) Intensity.HARD else Intensity.MODERATE, cadence, true)
            cadence >= 100 -> Detection(WorkoutType.WALK, Intensity.MODERATE, cadence, true)
            else -> Detection(WorkoutType.WALK, Intensity.EASY, cadence, true)
        }
    }

    /**
     * Intensity for a session whose type the user named, refined by cadence where that's
     * meaningful (walks/runs); otherwise the type's default. Never overrides a HARD the user chose.
     */
    fun intensityFor(type: WorkoutType, detection: Detection): Intensity = when (type) {
        WorkoutType.WALK, WorkoutType.RUN -> if (detection.confident && detection.type == type) detection.intensity else type.defaultIntensity
        else -> type.defaultIntensity
    }
}
