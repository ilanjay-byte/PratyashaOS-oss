package com.agentos.app.health

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.WorkoutEntity
import com.agentos.core.health.HeartRateAggregate
import com.agentos.core.health.HeartRateMeasurement
import com.agentos.core.health.Intensity
import com.agentos.core.health.WorkoutAutoDetector
import com.agentos.core.health.WorkoutSource
import com.agentos.core.health.WorkoutType
import java.util.UUID

/**
 * Goal 1 — the one active workout recording. Its start time/type live in SharedPreferences, so a
 * session survives process death; steps and cadence are read back at stop time from the step
 * counter rows SensorFusionService already persists, so nothing is lost if the process dies
 * mid-run. Only live heart rate (from [WorkoutSessionService]) is in-memory.
 */
object WorkoutSession {
    private const val PREFS = "workout_session"
    private const val KEY_START = "start"
    private const val KEY_TYPE = "type"
    const val MIN_DURATION_MS = 60_000L

    data class Active(val startMillis: Long, val type: WorkoutType?)

    /** [entity] is null when the session was under [MIN_DURATION_MS] and was discarded. */
    data class Finished(val entity: WorkoutEntity?, val type: WorkoutType, val autoDetected: Boolean, val cadenceSpm: Int?)

    @Volatile private var heartRate = HeartRateAggregate()
    @Volatile var latestBpm: Int? = null
        private set

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun active(context: Context): Active? {
        val p = prefs(context)
        val start = p.getLong(KEY_START, 0L).takeIf { it > 0 } ?: return null
        return Active(start, p.getString(KEY_TYPE, null)?.let { runCatching { WorkoutType.valueOf(it) }.getOrNull() })
    }

    /** Starts recording; returns the existing session unchanged if one is already running. */
    fun start(context: Context, type: WorkoutType?, nowMillis: Long = System.currentTimeMillis()): Pair<Active, Boolean> {
        active(context)?.let { return it to false }
        prefs(context).edit().putLong(KEY_START, nowMillis).putString(KEY_TYPE, type?.name).apply()
        heartRate = HeartRateAggregate()
        latestBpm = null
        ContextCompat.startForegroundService(context, Intent(context, WorkoutSessionService::class.java))
        return Active(nowMillis, type) to true
    }

    fun onHeartRate(m: HeartRateMeasurement) {
        heartRate.add(m)
        if (m.bpm > 0) latestBpm = m.bpm
    }

    /** Ends the session and saves it; null when nothing is recording. */
    suspend fun stop(context: Context, intensityOverride: Intensity?, nowMillis: Long = System.currentTimeMillis()): Finished? {
        val session = active(context) ?: return null
        prefs(context).edit().clear().apply()
        context.stopService(Intent(context, WorkoutSessionService::class.java))
        val hr = heartRate
        heartRate = HeartRateAggregate()
        latestBpm = null
        if (nowMillis - session.startMillis < MIN_DURATION_MS) {
            return Finished(null, session.type ?: WorkoutType.OTHER, false, null)
        }

        val samples = AgentDatabase.get(context).stepSampleDao().since(session.startMillis - 5 * 60_000L)
        val steps = StepTimeline.stepsBetween(samples, session.startMillis, nowMillis)
        val detection = WorkoutAutoDetector.detect(session.startMillis, nowMillis, StepTimeline.stepTimestamps(samples))
        val type = session.type ?: detection.type
        val intensity = intensityOverride ?: if (session.type == null) detection.intensity else WorkoutAutoDetector.intensityFor(type, detection)
        val entity = WorkoutEntity(
            id = UUID.randomUUID().toString(),
            type = type.name,
            intensity = intensity.name,
            startMillis = session.startMillis,
            endMillis = nowMillis,
            steps = steps,
            avgHeartRate = hr.average,
            maxHeartRate = hr.max.takeIf { hr.samples > 0 },
            hrvRmssdMs = hr.rmssdMs(),
            source = WorkoutSource.RECORDED.name,
            autoDetected = session.type == null,
            createdAt = nowMillis,
        )
        AgentDatabase.get(context).workoutDao().insert(entity)
        return Finished(entity, type, session.type == null, detection.cadenceSpm)
    }
}
