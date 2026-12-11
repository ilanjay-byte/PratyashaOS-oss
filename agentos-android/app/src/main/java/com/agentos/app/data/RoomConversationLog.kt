package com.agentos.app.data

import com.agentos.app.ai.MiniLmEmbedder
import com.agentos.core.context.ConversationLog
import com.agentos.core.model.Domain
import java.util.UUID

/**
 * Real Context DB Tier 1 + Tier 3 writer — every submitted turn (including unresolved
 * ones, domain=null) gets a `conversation_turn` row and a real MiniLM embedding, tied
 * together by [turnId] so MemorySearchExecutor's retrieval can join back to the turn's
 * text (see AgentOS Context DB.dc.html's retrieval flow). Written together, not as two
 * independently-injected ConversationLogs, since every turn always needs both.
 */
class RoomConversationLog(
    private val db: AgentDatabase,
    private val embedder: MiniLmEmbedder,
) : ConversationLog {
    override suspend fun record(utterance: String, domain: Domain?, action: String?) {
        val turnId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        db.conversationTurnDao().insert(
            ConversationTurnEntity(
                turnId = turnId,
                utterance = utterance,
                domain = domain?.name,
                action = action,
                createdAt = now,
            ),
        )
        val vector = embedder.embed(utterance)
        db.memoryEmbeddingDao().insert(
            MemoryEmbeddingEntity(
                embeddingId = UUID.randomUUID().toString(),
                turnId = turnId,
                domain = domain?.name,
                summaryText = utterance,
                vector = vector.toByteArray(),
                createdAt = now,
            ),
        )
    }
}
