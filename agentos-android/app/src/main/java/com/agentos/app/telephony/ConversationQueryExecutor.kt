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

/**
 * AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — "show me my whole conversation with Priya".
 * Reuses [com.agentos.app.ui.screen.cards.MessageListCard] (built for `message_log_query`'s own
 * unread-messages list) rather than a new dedicated UI: encodes the real two-way transcript
 * ([SmsLogLookup.conversation]'s own `fromMe` per entry becomes the display "name" — "You" for
 * an outbound message, the resolved contact name otherwise) into the same "messageEntries"
 * field/separator convention [MessageLogQueryExecutor] already established, decoded by the same
 * [com.agentos.core.synthesis.ResultSynthesizer]. Known, accepted imperfection from that reuse:
 * the card's "Clear all" button still reads `mark_messages_read` regardless of which tool
 * produced the card — real and harmless here (marking messages read is never wrong), just not a
 * perfectly-labeled action for a conversation view specifically. Not fixed here — rebuilding the
 * shared card for one more caller's own action button is a larger, separate change.
 */
class ConversationQueryExecutor(private val appContext: Context) : ToolExecutor {
    private companion object {
        const val MAX_RESULTS = 50

        // Must exactly match ResultSynthesizer's own decode chars — see MessageLogQueryExecutor's
        // own "messageEntries" kdoc for why real ASCII control chars, not "|".
        const val FIELD_SEPARATOR = ''
        const val ENTRY_SEPARATOR = ''
    }

    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.CONVERSATION_QUERY,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.READ_SMS),
    ) {
        val number = (parameters["number"] as? ParamValue.StringValue)?.value ?: error("missing 'number' parameter")
        val name = (parameters["name"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() } ?: number
        val entries = SmsLogLookup.conversation(appContext, number, MAX_RESULTS)

        buildMap {
            put("count", entries.size.asParam())
            put("name", name.asParam())
            if (entries.isNotEmpty()) {
                put(
                    "messageEntries",
                    entries.joinToString(ENTRY_SEPARATOR.toString()) { entry ->
                        "${if (entry.fromMe) "You" else name}$FIELD_SEPARATOR${entry.body}"
                    }.asParam(),
                )
            }
        }
    }
}
