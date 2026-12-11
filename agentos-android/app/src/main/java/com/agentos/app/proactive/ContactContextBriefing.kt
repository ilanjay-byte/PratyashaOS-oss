package com.agentos.app.proactive

import android.content.Context
import android.util.Log
import com.agentos.app.native.executors.MemorySearchExecutor
import com.agentos.core.model.AgentContext
import com.agentos.core.model.Domain
import com.agentos.core.model.ParamValue
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import com.agentos.core.model.asParam
import java.util.concurrent.TimeUnit

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 3 — hooks the existing
 * [com.agentos.app.telephony.IncomingCallListener]/[com.agentos.app.telephony.IncomingSmsReceiver]
 * event paths, calls the real `memory_search` executor for the resolved contact/number, and
 * proposes a SUGGEST card when it finds something genuinely relevant — "before the user answers
 * or opens the thread" means this has to be fast and has to not nag on every call with nothing
 * to say, both satisfied by [SIMILARITY_THRESHOLD] filtering out weak matches rather than
 * showing whatever `memory_search`'s top-3 happens to return regardless of relevance.
 *
 * Same real gap as [SubscriptionWatch]'s own kdoc: there's no "acknowledge a briefing" action
 * tool, so [ToolNames.DEVICE_STATUS_QUERY] stands in as a harmless placeholder payload — the
 * card's actual value is its description, read before the user picks up.
 */
object ContactContextBriefing {
    private const val TAG = "ContactContextBriefing"
    const val CATEGORY = "contact_context_briefing"
    private const val SIMILARITY_THRESHOLD = 0.5
    private const val MAX_MATCHES_SHOWN = 2
    // Short-lived on purpose — a briefing about a call/message that's already over by the time
    // the TTL would matter isn't useful; unlike every other Phase 1 category, this one doesn't
    // want the plan's own 24h default.
    private val TTL_MILLIS = TimeUnit.MINUTES.toMillis(5)

    suspend fun onIncomingCall(appContext: Context, name: String, number: String) =
        checkAndPropose(appContext, name, number, "calling")

    suspend fun onIncomingMessage(appContext: Context, name: String, number: String) =
        checkAndPropose(appContext, name, number, "messaging")

    private suspend fun checkAndPropose(appContext: Context, name: String, number: String, verb: String) {
        if (SuggestionPreferences.isMuted(appContext, CATEGORY)) return
        runCatching { search(appContext, name, number, verb) }
            .onFailure { Log.w(TAG, "search failed", it) }
    }

    private suspend fun search(appContext: Context, name: String, number: String, verb: String) {
        // The resolved display name when one exists, the raw number otherwise — same fallback
        // IncomingCallListener/IncomingSmsReceiver already apply before this is ever called.
        val query = name.takeIf { it != number } ?: number
        val result = MemorySearchExecutor(appContext).execute(mapOf("query" to query.asParam()), AgentContext())
        if (!result.success) return

        val matches = (result.output["matches"] as? ParamValue.ListValue)?.items.orEmpty()
        val relevant = matches.mapNotNull { match ->
            val fields = (match as? ParamValue.StructValue)?.fields ?: return@mapNotNull null
            val score = (fields["score"] as? ParamValue.DoubleValue)?.value ?: return@mapNotNull null
            val summary = (fields["summary"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() }
            summary.takeIf { score >= SIMILARITY_THRESHOLD }
        }.take(MAX_MATCHES_SHOWN)
        if (relevant.isEmpty()) return

        val description = "$query is $verb you. You mentioned before: ${relevant.joinToString(" · ")}"
        val graph = TaskGraph(listOf(ToolCall(id = "status", toolName = ToolNames.DEVICE_STATUS_QUERY)))
        ScheduledIntentScheduler.proposeNow(
            appContext = appContext,
            domain = Domain.MEMORY,
            graph = graph,
            category = CATEGORY,
            description = description,
            ttlMillis = TTL_MILLIS,
        )
    }
}
