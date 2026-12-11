package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — things the person asked AgentOS to do that it can't
 * yet, kept as future-feature candidates. One row per [key] (the short "what", lower case, or
 * the request itself when there is none), so asking again only raises [count].
 */
@Entity(tableName = "feature_request")
data class FeatureRequestEntity(
    @PrimaryKey val key: String,
    /** "order food", or the request as said when nothing shorter was known. */
    val what: String,
    /** The most recent wording. */
    val lastRequest: String,
    val count: Int,
    val firstAskedAt: Long,
    val lastAskedAt: Long,
)

@Dao
interface FeatureRequestDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: FeatureRequestEntity)

    @Query("SELECT * FROM feature_request WHERE `key` = :key LIMIT 1")
    suspend fun find(key: String): FeatureRequestEntity?

    @Query("SELECT * FROM feature_request ORDER BY count DESC, lastAskedAt DESC")
    suspend fun all(): List<FeatureRequestEntity>
}

/** Records and reads the feature-request log. */
object FeatureRequestLog {
    suspend fun record(context: android.content.Context, request: String, what: String?, now: Long = System.currentTimeMillis()) {
        val label = what?.trim()?.takeIf { it.isNotEmpty() } ?: request.trim().trimEnd('.', '!', '?')
        if (label.isEmpty()) return
        val key = label.lowercase()
        val dao = AgentDatabase.get(context.applicationContext).featureRequestDao()
        val old = dao.find(key)
        dao.upsert(
            FeatureRequestEntity(
                key = key, what = label, lastRequest = request.trim(),
                count = (old?.count ?: 0) + 1, firstAskedAt = old?.firstAskedAt ?: now, lastAskedAt = now,
            ),
        )
    }

    suspend fun all(context: android.content.Context): List<FeatureRequestEntity> =
        AgentDatabase.get(context.applicationContext).featureRequestDao().all()
}
