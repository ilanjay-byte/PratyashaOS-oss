package com.agentos.app.health

import android.content.Context
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.HealthPrecautionEntity
import com.agentos.app.data.WorkoutEntity
import com.agentos.core.health.ActivePrecaution
import com.agentos.core.health.Intensity
import com.agentos.core.health.PrecautionFlag
import com.agentos.core.health.ScreenEvent
import com.agentos.core.health.SleepEstimator
import com.agentos.core.health.SleepNight
import com.agentos.core.health.SleepSource
import com.agentos.core.health.WeeklyProgress
import com.agentos.core.health.WorkoutPlan
import com.agentos.core.health.WorkoutRecommender
import com.agentos.core.health.WorkoutRecord
import com.agentos.core.health.WorkoutSource
import com.agentos.core.health.WorkoutType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Reads AgentOS's own health store and turns it into the pure inputs [WorkoutRecommender] /
 * [com.agentos.core.health.RecoveryModel] take. The only place Room rows become core models.
 */
class HealthRepository(private val appContext: Context, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val db get() = AgentDatabase.get(appContext)

    suspend fun workouts(sinceMillis: Long): List<WorkoutRecord> = db.workoutDao().since(sinceMillis).mapNotNull { it.toRecord() }

    /** Steps since local midnight: the phone's reboot-aware count, or the watch's last-synced total
     *  when that's higher (the watch sees steps taken without the phone). Never summed — both
     *  count the same walking whenever the phone is in a pocket. */
    suspend fun stepsToday(nowMillis: Long): Int {
        val date = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val midnight = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val phone = StepTimeline.totalSteps(db.stepSampleDao().since(midnight))
        val watch = db.trackerDayDao().get(date.toString())?.steps ?: 0
        return maxOf(phone, watch)
    }

    /** Daily resting heart rates over the last [days] days, oldest first (watch-derived). */
    suspend fun restingHeartRates(nowMillis: Long, days: Long = 8): List<Int> {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return db.trackerDayDao().since(today.minusDays(days).toString()).mapNotNull { it.restingHeartRate }
    }

    /** The tracker's stage breakdown for [night], when it came from the watch. */
    suspend fun stagesOf(night: SleepNight): com.agentos.core.health.SleepStages? =
        db.sleepLogDao().at(night.startMillis, night.endMillis)?.takeIf { it.score != null || it.deepMinutes != null }?.let {
            com.agentos.core.health.SleepStages(it.lightMinutes, it.deepMinutes, it.remMinutes, it.awakeMinutes, it.score)
        }

    /** Latest resting heart rate the watch reported in the last week, if any. */
    suspend fun restingHeartRate(nowMillis: Long): Int? {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return db.trackerDayDao().since(today.minusDays(7).toString()).lastOrNull { it.restingHeartRate != null }?.restingHeartRate
    }

    /**
     * The last [nights] nights, newest first: a logged night wins, then a watch-tracked one; otherwise the phone-use
     * estimate for that wake-up date, when there's enough screen data to make one.
     */
    suspend fun sleepNights(nowMillis: Long, nights: Int = 7): List<SleepNight> {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val since = today.minusDays(nights.toLong() + 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val logged = db.sleepLogDao().since(since).map {
            SleepNight(it.startMillis, it.endMillis, runCatching { SleepSource.valueOf(it.source) }.getOrDefault(SleepSource.LOGGED))
        }
        val screen = db.screenEventDao().since(since).map { ScreenEvent(it.timestamp, it.screenOn) }
        val steps = StepTimeline.stepTimestamps(db.stepSampleDao().since(since))
        val result = mutableListOf<SleepNight>()
        for (offset in 0 until nights) {
            val wakeDate = today.minusDays(offset.toLong())
            // What the user said beats what the watch measured beats the phone-use estimate.
            val loggedNight = logged.filter { wakeDateOf(it.endMillis) == wakeDate }
                .sortedWith(compareBy<SleepNight> { if (it.source == SleepSource.LOGGED) 0 else 1 }.thenByDescending { it.endMillis })
                .firstOrNull()
            val night = loggedNight ?: SleepEstimator.estimateNight(wakeDate, screen, steps, zone)
                ?.takeIf { it.endMillis <= nowMillis }
            night?.let(result::add)
        }
        return result
    }

    private fun wakeDateOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    suspend fun activePrecautions(nowMillis: Long): List<ActivePrecaution> =
        db.healthPrecautionDao().active(nowMillis).map { it.toActive() }

    suspend fun recommend(nowMillis: Long = System.currentTimeMillis()): WorkoutPlan = WorkoutRecommender.recommend(
        nowMillis = nowMillis,
        goal = FitnessProfileStore.goal(appContext),
        workouts = workouts(nowMillis - 28 * DAY_MS),
        sleep = sleepNights(nowMillis),
        stepsToday = stepsToday(nowMillis),
        precautions = activePrecautions(nowMillis),
        zone = zone,
        restingHeartRates = restingHeartRates(nowMillis),
    )

    suspend fun weekly(nowMillis: Long = System.currentTimeMillis()): WeeklyProgress =
        WorkoutRecommender.weeklyProgress(nowMillis, workouts(nowMillis - 8 * DAY_MS), FitnessProfileStore.goal(appContext), zone)

    companion object {
        const val DAY_MS = 86_400_000L

        fun WorkoutEntity.toRecord(): WorkoutRecord? {
            val type = runCatching { WorkoutType.valueOf(type) }.getOrNull() ?: return null
            return WorkoutRecord(
                type = type,
                intensity = runCatching { Intensity.valueOf(intensity) }.getOrDefault(type.defaultIntensity),
                startMillis = startMillis,
                endMillis = endMillis,
                steps = steps,
                avgHeartRate = avgHeartRate,
                maxHeartRate = maxHeartRate,
                source = runCatching { WorkoutSource.valueOf(source) }.getOrDefault(WorkoutSource.MANUAL),
            )
        }

        fun HealthPrecautionEntity.toActive(): ActivePrecaution = ActivePrecaution(
            drugName = displayName,
            flags = flags.split(",").mapNotNull { f -> runCatching { PrecautionFlag.valueOf(f.trim()) }.getOrNull() }.toSet(),
        )
    }
}
