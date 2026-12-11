package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Context DB Tier 2 — MEDIA domain capability facts (AgentOS Context DB.dc.html's "one
 * table family per domain" rule, extended here to a domain the original doc didn't
 * cover). [preferredQuality] is user-declared today (see PlayMediaExecutor's
 * clarification prompt), not auto-detected — Spotify's Web API removed subscription-tier
 * reporting in Feb 2026, and audio quality was never exposed to remote-control
 * integrations. `connected`/`preferredQuality` are exactly the two facts a future
 * auto-detection path (e.g. Spotify's UserApi.getCapabilities()) would also produce, so
 * swapping the source in later doesn't need a schema change.
 */
@Entity(tableName = "service_subscription")
data class ServiceSubscriptionEntity(
    @PrimaryKey val provider: String,
    val connected: Boolean,
    val preferredQuality: String,
    val connectedAt: Long?,
)

@Dao
interface ServiceSubscriptionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(subscription: ServiceSubscriptionEntity)

    @Query("SELECT * FROM service_subscription WHERE connected = 1 LIMIT 1")
    suspend fun firstConnected(): ServiceSubscriptionEntity?
}
