package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * AGENTOS_HEALTH_FITNESS_PLAN.md — AgentOS's own health store (schema v9). The source of truth for
 * workouts, logged sleep, the screen on/off log the sleep estimator reads, and user-confirmed
 * medication precautions. Nothing here syncs anywhere; every row stays in agentos.db on-device.
 */

/** One finished workout — recorded by WorkoutSession, logged by voice, or (later) from a tracker. */
@Entity(tableName = "workout")
data class WorkoutEntity(
    @PrimaryKey val id: String,
    /** [com.agentos.core.health.WorkoutType] name. */
    val type: String,
    /** [com.agentos.core.health.Intensity] name. */
    val intensity: String,
    val startMillis: Long,
    val endMillis: Long,
    val steps: Int?,
    val avgHeartRate: Int?,
    val maxHeartRate: Int?,
    val hrvRmssdMs: Double?,
    /** [com.agentos.core.health.WorkoutSource] name. */
    val source: String,
    /** True when the type was inferred from cadence rather than named by the user. */
    val autoDetected: Boolean,
    val createdAt: Long,
)

@Dao
interface WorkoutDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(workout: WorkoutEntity)

    @Query("SELECT * FROM workout WHERE endMillis >= :sinceMillis ORDER BY startMillis ASC")
    suspend fun since(sinceMillis: Long): List<WorkoutEntity>

    @Query("SELECT * FROM workout ORDER BY endMillis DESC LIMIT 1")
    suspend fun latest(): WorkoutEntity?

    /** Debug harness only — removes seeded demo rows (ids start with the given prefix). */
    @Query("DELETE FROM workout WHERE id LIKE :prefix || '%'")
    suspend fun deleteByIdPrefix(prefix: String): Int

    /** Debug harness only — removes rows a test session created. */
    @Query("DELETE FROM workout WHERE createdAt >= :sinceMillis")
    suspend fun deleteCreatedSince(sinceMillis: Long): Int
}

/** A sleep night the user stated ("I slept 6 hours") — wins over the phone-use estimate. */
@Entity(tableName = "sleep_log")
data class SleepLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMillis: Long,
    val endMillis: Long,
    /** [com.agentos.core.health.SleepSource] name. */
    val source: String,
    val createdAt: Long,
    // A tracker's stage breakdown and score (schema v11); null for logged/estimated nights.
    val lightMinutes: Int? = null,
    val deepMinutes: Int? = null,
    val remMinutes: Int? = null,
    val awakeMinutes: Int? = null,
    val score: Int? = null,
)

@Dao
interface SleepLogDao {
    @Insert
    suspend fun insert(entry: SleepLogEntity)

    @Query("SELECT * FROM sleep_log WHERE endMillis >= :sinceMillis ORDER BY endMillis ASC")
    suspend fun since(sinceMillis: Long): List<SleepLogEntity>

    @Query("SELECT * FROM sleep_log WHERE startMillis = :startMillis AND endMillis = :endMillis LIMIT 1")
    suspend fun at(startMillis: Long, endMillis: Long): SleepLogEntity?

    /** A tracker re-sync replaces the night it already stored for the same start time. */
    @Query("DELETE FROM sleep_log WHERE source = :source AND startMillis = :startMillis")
    suspend fun deleteBySourceAt(source: String, startMillis: Long): Int

    /** Debug harness only — removes seeded demo rows. */
    @Query("DELETE FROM sleep_log WHERE source = :source")
    suspend fun deleteBySource(source: String): Int

    /** Debug harness only — removes rows a test session created. */
    @Query("DELETE FROM sleep_log WHERE createdAt >= :sinceMillis")
    suspend fun deleteCreatedSince(sinceMillis: Long): Int
}

/** Screen on/off transitions from SensorFusionService — the sleep estimator's main signal. */
@Entity(tableName = "screen_event")
data class ScreenEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val screenOn: Boolean,
)

@Dao
interface ScreenEventDao {
    @Insert
    suspend fun insert(event: ScreenEventEntity)

    @Query("SELECT * FROM screen_event WHERE timestamp >= :sinceMillis ORDER BY timestamp ASC")
    suspend fun since(sinceMillis: Long): List<ScreenEventEntity>

    /** Retention: the estimator only ever looks back a week, so older rows are pruned. */
    @Query("DELETE FROM screen_event WHERE timestamp < :beforeMillis")
    suspend fun deleteBefore(beforeMillis: Long)

    @Query("SELECT COUNT(*) FROM screen_event")
    suspend fun count(): Int
}

/** A medication precaution the user approved on its SUGGEST card. Health data — explicit delete. */
@Entity(tableName = "health_precaution")
data class HealthPrecautionEntity(
    /** The table's generic drug name — one row per drug, re-confirming replaces it. */
    @PrimaryKey val generic: String,
    /** The name as read off the prescription. */
    val displayName: String,
    val drugClass: String,
    /** Comma-joined [com.agentos.core.health.PrecautionFlag] names. */
    val flags: String,
    val confirmedAt: Long,
    /** End of the medication course (from the prescription's duration); the flag lapses after. */
    val expiresAt: Long,
)

@Dao
interface HealthPrecautionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(precaution: HealthPrecautionEntity)

    @Query("SELECT * FROM health_precaution WHERE expiresAt > :nowMillis ORDER BY confirmedAt ASC")
    suspend fun active(nowMillis: Long): List<HealthPrecautionEntity>

    @Query("SELECT * FROM health_precaution WHERE generic = :generic")
    suspend fun get(generic: String): HealthPrecautionEntity?

    @Query("DELETE FROM health_precaution")
    suspend fun deleteAll(): Int

    /** One medicine, from the Your profile screen. */
    @Query("DELETE FROM health_precaution WHERE generic = :generic")
    suspend fun delete(generic: String): Int
}

/**
 * One day of data pulled off a fitness watch (schema v10) — the Noise Pulse Go Buzz today. Hourly
 * arrays are kept as comma-joined ints (24 hourly step counts; heart-rate samples every
 * [hrIntervalMinutes], 0 = not worn). Distance/calories are stored as the watch's raw units until
 * they're checked against the watch face, and nothing reads them yet.
 */
@Entity(tableName = "tracker_day")
data class TrackerDayEntity(
    /** ISO local date (yyyy-MM-dd). */
    @PrimaryKey val date: String,
    val steps: Int,
    val hourlySteps: String,
    val rawDistance: Int,
    val rawCalories: Int,
    val restingHeartRate: Int?,
    val minHeartRate: Int?,
    val maxHeartRate: Int?,
    val hrIntervalMinutes: Int,
    val heartRateSamples: String,
    /** Which tracker — "NOISE". */
    val source: String,
    val syncedAt: Long,
)

@Dao
interface TrackerDayDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(day: TrackerDayEntity)

    @Query("SELECT * FROM tracker_day WHERE date = :date")
    suspend fun get(date: String): TrackerDayEntity?

    @Query("SELECT * FROM tracker_day WHERE date >= :sinceDate ORDER BY date ASC")
    suspend fun since(sinceDate: String): List<TrackerDayEntity>
}
