package com.agentos.core.context

import com.agentos.core.model.Domain

/**
 * Tier 1 of the Context DB (AgentOS Context DB.dc.html) — the append-only conversation
 * spine every turn is written to. The real implementation ([RoomConversationLog] in
 * `app/`) persists this; `:core` only owns the contract, same shape as
 * [com.agentos.core.voice.VoiceTranscriber]/[com.agentos.core.voice.Speaker].
 */
fun interface ConversationLog {
    suspend fun record(utterance: String, domain: Domain?, action: String?)
}
