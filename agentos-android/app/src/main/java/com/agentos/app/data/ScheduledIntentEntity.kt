package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update

/**
 * Context DB Tier-2 (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0) — a proposal AgentOS itself
 * generated with no current-turn utterance behind it (a scheduled/background trigger), waiting
 * on an explicit tap before [taskGraphJson] ever reaches [com.agentos.core.tools.ToolRegistry].
 * The top-line rule this whole file exists to make structurally true, not just documented:
 * "every feature in this plan proposes; none of them execute without a tap" — firing (see
 * [ScheduledIntentScheduler]) only ever flips [status] to [Status.FIRED], never calls
 * [com.agentos.core.AgentFlowController.submitDirectAction] itself; that only happens once the
 * user approves the resulting card.
 *
 * [taskGraphJson]/[domain] are exactly what a live [com.agentos.core.model.TaskGraph] +
 * [com.agentos.core.model.Domain] need to re-enter [com.agentos.core.AgentFlowController]'s real
 * `submitDirectAction(Domain, TaskGraph)` on approval — see [ScheduledIntentJson] for the
 * (de)serialization. [category] keys into [SuggestionPreferences] so a whole feature can be
 * muted without deleting individual rows; [description] is the human-readable card text (kept
 * denormalized rather than recomputed from the graph at render time, since `Tool.describe()`
 * needs a live [com.agentos.core.tools.ToolRegistry] the UI reading this table for display
 * purposes shouldn't need to hold).
 */
@Entity(tableName = "scheduled_intent")
data class ScheduledIntentEntity(
    @PrimaryKey val id: String,
    val domain: String,
    val taskGraphJson: String,
    val triggerType: String,
    // JSON blob, shape depends on triggerType — TIME: {"triggerAtMillis": <long>};
    // GEOFENCE/CONTEXT_STATE: unused by Phase 0's own scheduler, reserved for Phase 2/3 features
    // that need them (see AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 3's own note on this).
    val triggerParams: String,
    val category: String,
    val description: String,
    val createdAt: Long,
    val expiresAt: Long,
    val status: String,
) {
    enum class TriggerType { TIME, GEOFENCE, CONTEXT_STATE }
    enum class Status { PENDING, FIRED, CANCELLED, EXPIRED }
}

@Dao
interface ScheduledIntentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ScheduledIntentEntity)

    @Update
    suspend fun update(entity: ScheduledIntentEntity)

    @Query("SELECT * FROM scheduled_intent WHERE id = :id")
    suspend fun get(id: String): ScheduledIntentEntity?

    @Query("SELECT * FROM scheduled_intent WHERE status = :status")
    suspend fun allWithStatus(status: String): List<ScheduledIntentEntity>

    /** Every row ever created for [category], any status — a natural-key existence check for a
     *  feature that derives its category from what it detected (e.g. one category per merchant,
     *  see `SubscriptionWatch`), so the same real-world thing isn't proposed a second time just
     *  because a later scan re-detects it. */
    @Query("SELECT * FROM scheduled_intent WHERE category = :category")
    suspend fun allWithCategory(category: String): List<ScheduledIntentEntity>

    @Query("DELETE FROM scheduled_intent WHERE id = :id")
    suspend fun delete(id: String)

    /** Emits whenever the cards showing change (a new one, a re-plan, an approve or dismiss), so
     *  the home screen can update while it sits idle. */
    @Query("SELECT id, description, expiresAt FROM scheduled_intent WHERE status = :status ORDER BY id")
    fun observeWithStatus(status: String): kotlinx.coroutines.flow.Flow<List<ShownCardKey>>
}

/** Just enough of a shown card to notice that the set of cards, or one card's text, changed. */
data class ShownCardKey(val id: String, val description: String, val expiresAt: Long)
