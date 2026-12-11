package com.agentos.app.telephony

import android.Manifest
import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Who called me" / "any missed calls" / "call log" — real CallLog.Calls query via
 * CallLogLookup. "filter" param from RuleBasedIntentClassifier's 3 call_log_query rules:
 * "missed" (CallLog.Calls.MISSED_TYPE only), "last" (single most recent call, any type — "who
 * called me"), "all" (recent history, capped at MAX_RESULTS so a bare "call log" request
 * doesn't return the phone's entire history). Read-only, no CONFIRM gate — same tier as
 * CALLER_ID_LOOKUP/READ_CONTACTS in ToolCatalog.
 */
class CallLogQueryExecutor(private val appContext: Context) : ToolExecutor {
    private companion object {
        const val MAX_RESULTS = 10
    }

    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.CALL_LOG_QUERY,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.READ_CALL_LOG),
    ) {
        val filter = (parameters["filter"] as? ParamValue.StringValue)?.value ?: "all"
        val limit = if (filter == "last") 1 else MAX_RESULTS
        val entries = withContext(Dispatchers.IO) { CallLogLookup.recent(appContext, filter, limit) }

        buildMap {
            put("count", entries.size.asParam())
            put(
                "entries",
                ParamValue.ListValue(
                    entries.map { entry ->
                        ParamValue.StructValue(
                            mapOf(
                                "id" to entry.id.asParam(),
                                "number" to entry.number.asParam(),
                                "name" to entry.name.asParam(),
                                "type" to entry.type.asParam(),
                            ),
                        )
                    },
                ),
            )
            // The most recent entry surfaces at the top level too — ToolExecutorAdapter's
            // successSummary() reads these directly rather than unpacking "entries" (a
            // ListValue collapses to a bare count through displayString(), same reason
            // ViewPhotosExecutor's kdoc documents for its own "filePaths" escape hatch).
            entries.firstOrNull()?.let { latest ->
                put("number", latest.number.asParam())
                put("name", latest.name.asParam())
                put("type", latest.type.asParam())
            }
        }
    }
}
