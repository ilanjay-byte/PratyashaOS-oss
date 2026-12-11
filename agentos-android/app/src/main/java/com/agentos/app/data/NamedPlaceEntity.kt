package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — a user-voiced nickname ("the gym")
 * for a real place, saved via SaveNamedPlaceExecutor and looked up by ResolvePlaceExecutor
 * before it ever falls back to a real Nominatim geocode (a personal nickname isn't something
 * any geocoding API could resolve on its own).
 */
@Entity(tableName = "named_place")
data class NamedPlaceEntity(
    @PrimaryKey val label: String,
    val lat: Double,
    val lng: Double,
    val createdAt: Long,
)

@Dao
interface NamedPlaceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(place: NamedPlaceEntity)

    @Query("SELECT * FROM named_place WHERE label = :label COLLATE NOCASE")
    suspend fun findByLabel(label: String): NamedPlaceEntity?

    @Query("SELECT * FROM named_place")
    suspend fun all(): List<NamedPlaceEntity>

    @Query("DELETE FROM named_place WHERE label = :label COLLATE NOCASE")
    suspend fun deleteByLabel(label: String): Int
}
