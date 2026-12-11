package com.agentos.app.proactive

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import com.agentos.core.proactive.SuggestionCategories

/**
 * AGENTOS_PROACTIVE_BACKLOG.md item 12 — the first real (non-debug) way to see and reverse
 * [SuggestionPreferences] mutes, including the dismiss-streak auto-mute. Voice-first; names come
 * from core [SuggestionCategories]. Muting a feature stops future cards only — existing ones stay.
 */
private fun Map<String, ParamValue>.category() = (this["category"] as? ParamValue.StringValue)?.value

class MuteSuggestionsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.MUTE_SUGGESTIONS, appContext) {
            val c = SuggestionCategories.byKey(parameters.category() ?: error("missing 'category'")) ?: error("unknown suggestion category")
            SuggestionPreferences.mute(appContext, c.key)
            mapOf("summary" to "Okay — no more ${c.label}. Say \"turn ${c.label} back on\" anytime".asParam(), "category" to c.key.asParam())
        }
}

class UnmuteSuggestionsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.UNMUTE_SUGGESTIONS, appContext) {
            val key = parameters.category() ?: error("missing 'category'")
            val summary = if (key == "all") {
                val was = SuggestionPreferences.unmuteAll(appContext)
                if (was.isEmpty()) "Nothing was muted — every suggestion is already on"
                else "Turned back on: ${SuggestionCategories.summarize(was)}"
            } else {
                val c = SuggestionCategories.byKey(key) ?: error("unknown suggestion category")
                val was = SuggestionPreferences.unmuteFeature(appContext, c.key)
                if (was.isEmpty()) "${c.label.replaceFirstChar { it.uppercase() }} weren't muted — they're on"
                else "${c.label.replaceFirstChar { it.uppercase() }} are back on"
            }
            mapOf("summary" to summary.asParam(), "category" to key.asParam())
        }
}

class ListMutedSuggestionsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.LIST_MUTED_SUGGESTIONS, appContext) {
            val muted = SuggestionPreferences.mutedCategories(appContext)
            val summary = SuggestionCategories.summarize(muted)?.let { "Muted: $it. Say \"turn … back on\" to bring one back, or \"unmute all suggestions\"" }
                ?: "Nothing is muted — you'll see every kind of suggestion"
            mapOf("summary" to summary.asParam(), "count" to muted.size.asParam())
        }
}
