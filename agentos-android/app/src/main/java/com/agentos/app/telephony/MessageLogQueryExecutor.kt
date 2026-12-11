package com.agentos.app.telephony

import android.Manifest
import android.content.Context
import com.agentos.app.data.AgentDatabase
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
 * "Read my messages" / "any new texts" / "who texted me" — real content://sms (inbox) query
 * via SmsLogLookup. "filter" param from RuleBasedIntentClassifier's 3 message_log_query rules:
 * "unread" (Telephony.Sms.READ = 0 only), "last" (single most recent inbound message, any read
 * state — "who texted me"), "all" (recent history, capped at MAX_RESULTS). Read-only, no
 * CONFIRM gate — same tier as CALL_LOG_QUERY in ToolCatalog.
 *
 * "number", when present, restricts to a single specific sender instead — the compound
 * "what did Priya say" / "read my last message from Priya and call her back" case, where a
 * resolve_contact/resolve_last_caller node upstream hands its own "number" result straight in
 * via the usual dependsOn context-merge (same key those tools already emit for MAKE_CALL/
 * SEND_SMS, reused here rather than inventing a parallel "fromAddress" param name). "filter" is
 * ignored in that mode — see RuleBasedTaskGraphBuilder's message_log_query graph.
 */
class MessageLogQueryExecutor(private val appContext: Context) : ToolExecutor {
    private companion object {
        const val MAX_RESULTS = 10

        // Separates the sender name from the body within one "messageEntries" entry, and
        // separates entries from each other below — see that field's own kdoc for why real
        // ASCII control chars, not "|" (a real message body can contain "|"; it essentially
        // never contains U+001E/U+001F). Written as explicit \u escapes, not literal control
        // bytes in source, for readability/editor-safety.
        const val FIELD_SEPARATOR = '\u001F'
        const val ENTRY_SEPARATOR = '\u001E'
    }

    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.MESSAGE_LOG_QUERY,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.READ_SMS),
    ) {
        val fromNumber = (parameters["number"] as? ParamValue.StringValue)?.value
        val filter = (parameters["filter"] as? ParamValue.StringValue)?.value ?: "all"
        val limit = if (filter == "last" || fromNumber != null) 1 else MAX_RESULTS
        // "unread" also excludes whatever MarkMessagesReadExecutor's local "seen" table has —
        // see SmsLogLookup#recent's excludeIds kdoc for why a real content://sms READ=1 write
        // alone can't be relied on to make this honest.
        val excludeIds = if (filter == "unread") {
            withContext(Dispatchers.IO) { AgentDatabase.get(appContext).seenMessageDao().allIds().toSet() }
        } else {
            emptySet()
        }
        val entries = withContext(Dispatchers.IO) { SmsLogLookup.recent(appContext, filter, limit, fromNumber, excludeIds) }

        buildMap {
            put("count", entries.size.asParam())
            put(
                "entries",
                ParamValue.ListValue(
                    entries.map { entry ->
                        ParamValue.StructValue(
                            mapOf(
                                "address" to entry.address.asParam(),
                                "name" to entry.name.asParam(),
                                "body" to entry.body.asParam(),
                                "isRead" to entry.isRead.asParam(),
                            ),
                        )
                    },
                ),
            )
            // ENTRY_SEPARATOR-joined, same idea as ViewPhotosExecutor's "|"-joined filePaths —
            // ToolCallResult.details is Map<String,String>, no real list slot otherwise. See
            // ResultSynthesizer for the decode side. Only populated for filter="unread", the
            // one path with a real "list + clear" card (MessageListCard) to feed — see
            // AGENTOS_FEATURE_BACKLOG.md.
            if (filter == "unread" && entries.isNotEmpty()) {
                put(
                    "messageEntries",
                    entries.joinToString(ENTRY_SEPARATOR.toString()) { "${it.name}$FIELD_SEPARATOR${it.body}" }.asParam(),
                )
            }
            // The most recent entry surfaces at the top level too — ToolExecutorAdapter's
            // successSummary() reads these directly, same "ListValue collapses to a bare count"
            // escape hatch call_log_query/view_photos already use.
            entries.firstOrNull()?.let { latest ->
                put("name", latest.name.asParam())
                put("body", latest.body.asParam())
            }
        }
    }
}
