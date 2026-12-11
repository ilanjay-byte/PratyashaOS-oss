package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Real Sensor.TYPE_STEP_COUNTER readings (see SensorFusionService), persisted so
 * "steps today" survives process death — AgentContextRepository is in-memory-only
 * and unsuitable for a cumulative daily figure. cumulativeSteps is the sensor's
 * own since-last-reboot counter, not a per-sample delta — see
 * FitnessInsightsExecutor#stepsToday for how a daily figure is derived from it.
 */
@Entity(tableName = "step_sample")
data class StepSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val cumulativeSteps: Long,
)

@Dao
interface StepSampleDao {
    @Insert
    suspend fun insert(sample: StepSampleEntity)

    @Query("SELECT * FROM step_sample WHERE timestamp >= :startOfDayMillis ORDER BY timestamp ASC")
    suspend fun since(startOfDayMillis: Long): List<StepSampleEntity>
}
