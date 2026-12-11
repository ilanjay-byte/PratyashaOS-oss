package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey

/**
 * Context DB Tier 1 — the append-only conversation spine (AgentOS Context DB.dc.html).
 * Trimmed from the full doc's columns (no parent_turn_id/turn_kind/confidence yet —
 * this codebase doesn't track clarification chains or LLM confidence scores today).
 */
@Entity(tableName = "conversation_turn")
data class ConversationTurnEntity(
    @PrimaryKey val turnId: String,
    val utterance: String,
    val domain: String?,
    val action: String?,
    val createdAt: Long,
)

@Dao
interface ConversationTurnDao {
    @Insert
    suspend fun insert(turn: ConversationTurnEntity)
}
