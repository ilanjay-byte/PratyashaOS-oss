package com.agentos.core.synthesis

import com.agentos.core.model.Domain
import com.agentos.core.model.MessageEntrySummary
import com.agentos.core.model.SynthesizedResult
import com.agentos.core.model.ToolCallResult

object ResultSynthesizer {
    // Same real ASCII control chars MessageLogQueryExecutor encodes "messageEntries" with —
    // see that field's own kdoc for why not "|" (a real message body can contain "|").
    private const val ENTRY_SEPARATOR = '\u001E'
    private const val FIELD_SEPARATOR = '\u001F'

    fun synthesize(domain: Domain, results: List<ToolCallResult>): SynthesizedResult {
        val last = results.lastOrNull()
        val subtitle = last?.details?.let { details ->
            // "filePaths"/"messageEntries" are excluded from the generic fallback — neither a
            // raw on-device file path nor the encoded message list is something to show a user
            // as a plain subtitle; imagePaths/messageEntries (below) are how that tool's real
            // content reaches the UI instead.
            // "subtitle" is an explicit choice by the tool (health tools use it for their fixed
            // disclaimer, or "" for none); "summary" is already the card's headline, never repeated.
            details["subtitle"] ?: details["number"] ?: details["time"] ?: details["duration"]
                ?: details.entries.firstOrNull { (key, _) -> key != "filePaths" && key != "messageEntries" && key != "summary" && key != com.agentos.core.assistant.FollowUps.KEY }?.value
        } ?: ""
        // view_photos is the one tool whose result the UI needs as a real list, not a flat
        // string — ViewPhotosExecutor encodes it as "|"-joined paths under "filePaths" (see its
        // kdoc for why: ToolCallResult.details is Map<String,String>, a ParamValue.ListValue
        // would otherwise collapse to a bare count via ToolExecutorAdapter's displayString()).
        val imagePaths = last?.details?.get("filePaths")
            ?.split("|")
            ?.filter { it.isNotBlank() }
            ?: emptyList()
        // Same idea for message_log_query(filter="unread") — see MessageLogQueryExecutor's own
        // "messageEntries" kdoc for the encoding.
        val messageEntries = last?.details?.get("messageEntries")
            ?.split(ENTRY_SEPARATOR)
            ?.filter { it.isNotBlank() }
            ?.map { entry ->
                val parts = entry.split(FIELD_SEPARATOR, limit = 2)
                MessageEntrySummary(name = parts.getOrElse(0) { "" }, body = parts.getOrElse(1) { "" })
            }
            ?: emptyList()
        val count = last?.details?.get("count")?.toIntOrNull() ?: 0
        // Compound plans (e.g. "call X and save it as Y") pass more than one result here —
        // AgentFlowController has already filtered out internal resolution/hand-off nodes (see
        // ToolCall.includeInSummary), so every result reaching this point is something the user
        // actually asked for and should be told happened, not just the last one silently
        // swallowing the rest.
        val title = when (results.size) {
            0 -> "Done"
            1 -> last?.summary ?: "Done"
            else -> results.joinToString(" · ") { it.summary }
        }
        return SynthesizedResult(
            domain = domain,
            title = title,
            subtitle = subtitle,
            imagePaths = imagePaths,
            messageEntries = messageEntries,
            count = count,
        )
    }
}
