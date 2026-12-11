package com.agentos.app.health

import com.agentos.app.data.StepSampleEntity

/**
 * Pure helpers over persisted Sensor.TYPE_STEP_COUNTER rows (see SensorFusionService). The
 * counter is cumulative since the last reboot, so a sample smaller than its predecessor means the
 * device rebooted in between — the new value is then steps-since-reboot and counts in full,
 * rather than the whole day collapsing to 0 (the earlier clamp-to-0 simplification).
 */
object StepTimeline {
    /** A gap this long between samples means the counter batched/delayed delivery; the steps are
     *  placed just before the later sample rather than smeared across the whole gap. */
    private const val MAX_SPREAD_MS = 2 * 60_000L

    private fun delta(previous: StepSampleEntity, next: StepSampleEntity): Long =
        if (next.cumulativeSteps >= previous.cumulativeSteps) next.cumulativeSteps - previous.cumulativeSteps
        else next.cumulativeSteps // reboot: counter restarted from 0

    /** Steps taken in (startMillis, endMillis]. [samples] must be ascending by timestamp. */
    fun stepsBetween(samples: List<StepSampleEntity>, startMillis: Long, endMillis: Long): Int =
        samples.zipWithNext().filter { (_, b) -> b.timestamp in (startMillis + 1)..endMillis }
            .sumOf { (a, b) -> delta(a, b) }.toInt()

    /** All steps across [samples] (first sample is the baseline). */
    fun totalSteps(samples: List<StepSampleEntity>): Int =
        samples.zipWithNext().sumOf { (a, b) -> delta(a, b) }.toInt()

    /** One synthetic timestamp per step, spread evenly between the samples that bracket them —
     *  the input WorkoutAutoDetector (cadence) and SleepEstimator (movement) consume. */
    fun stepTimestamps(samples: List<StepSampleEntity>, maxSteps: Int = 250_000): List<Long> {
        val out = ArrayList<Long>()
        for ((a, b) in samples.zipWithNext()) {
            val n = delta(a, b).toInt()
            if (n <= 0) continue
            val spreadStart = maxOf(a.timestamp, b.timestamp - MAX_SPREAD_MS)
            val span = b.timestamp - spreadStart
            for (i in 1..n) {
                if (out.size >= maxSteps) return out
                out += spreadStart + span * i / n
            }
        }
        return out
    }
}
