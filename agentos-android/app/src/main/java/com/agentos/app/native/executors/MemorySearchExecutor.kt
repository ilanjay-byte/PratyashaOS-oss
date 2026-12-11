package com.agentos.app.native.executors

import android.content.Context
import com.agentos.app.ai.MiniLmEmbedder
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.cosineSimilarity
import com.agentos.app.data.toFloatArray
import com.agentos.app.native.ToolExecutor
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

private const val TOP_K = 3

/**
 * Context DB Tier 3 retrieval (AgentOS Context DB.dc.html) — the first real executor
 * for the long-reserved `memory_search` catalog entry. Embeds the query with the same
 * MiniLM model [com.agentos.app.data.RoomConversationLog] used to embed every turn, then
 * ranks stored turns by cosine similarity (see VectorCodec) — a brute-force scan, not a
 * real FAISS index, which is the deliberate scope call for this data scale.
 */
class MemorySearchExecutor(appContext: Context) : ToolExecutor {
    private val db = AgentDatabase.get(appContext)
    private val embedder = MiniLmEmbedder.get(appContext)

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult {
        val start = android.os.SystemClock.elapsedRealtime()
        val query = (parameters["query"] as? ParamValue.StringValue)?.value.orEmpty()
        val queryVector = embedder.embed(query)
        val matches = db.memoryEmbeddingDao().all()
            .map { it to cosineSimilarity(queryVector, it.vector.toFloatArray()) }
            .sortedByDescending { (_, score) -> score }
            .take(TOP_K)
        return ToolResult(
            toolName = ToolNames.MEMORY_SEARCH,
            success = true,
            output = mapOf(
                "matches" to ParamValue.ListValue(
                    matches.map { (entity, score) ->
                        ParamValue.StructValue(
                            mapOf(
                                "summary" to entity.summaryText.asParam(),
                                "domain" to (entity.domain ?: "").asParam(),
                                "score" to score.toDouble().asParam(),
                            ),
                        )
                    },
                ),
                "count" to matches.size.asParam(),
            ),
            latencyMs = android.os.SystemClock.elapsedRealtime() - start,
        )
    }
}
