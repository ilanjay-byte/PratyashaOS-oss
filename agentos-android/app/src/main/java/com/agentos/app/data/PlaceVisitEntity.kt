package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 0 — one row per real dwell episode
 * (see SensorFusionService's generalized dwell detection), not a continuous GPS trail. Same
 * append-only-log shape as StepSampleEntity, but a more sensitive data category — a growing
 * real-world location history, not a momentary reading — so rows are deleted on a 90-day
 * rolling retention by FrequentDestinationDetector's own daily sweep, not kept forever.
 */
@Entity(tableName = "place_visit")
data class PlaceVisitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val lat: Double,
    val lng: Double,
    val timestamp: Long,
)

@Dao
interface PlaceVisitDao {
    @Insert
    suspend fun insert(visit: PlaceVisitEntity)

    @Query("SELECT * FROM place_visit")
    suspend fun all(): List<PlaceVisitEntity>

    /** Debug harness only — removes seeded test visits at one exact point. */
    @Query("DELETE FROM place_visit WHERE ABS(lat - :lat) < 0.000001 AND ABS(lng - :lng) < 0.000001")
    suspend fun deleteAt(lat: Double, lng: Double): Int

    @Query("DELETE FROM place_visit WHERE timestamp < :cutoffMillis")
    suspend fun deleteOlderThan(cutoffMillis: Long)
}
