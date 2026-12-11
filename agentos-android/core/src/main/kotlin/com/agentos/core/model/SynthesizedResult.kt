package com.agentos.core.model

/** One unread message, as shown by MessageListCard — real sender name/address (whichever
 *  MessageLogQueryExecutor resolved) and the real message body, never truncated/fabricated. */
data class MessageEntrySummary(val name: String, val body: String)

/** The typed-card-ready summary of a completed task graph, shown on the output surface.
 *  [imagePaths] is empty for every domain except view_photos — see ResultSynthesizer — where
 *  it carries the on-device file paths GenericResultCard renders as a thumbnail row.
 *  [messageEntries] is the same idea for message_log_query(filter="unread"): the real per-
 *  message sender/body list MessageListCard renders instead of a single collapsed summary
 *  line, plus its own "Clear all" action. Neither is a general-purpose attachment mechanism,
 *  just what each tool needs since [ToolCallResult]'s flat string-keyed `details` can't carry
 *  a real list through otherwise. [count], when the underlying tool reported one (most read-
 *  only queries do, via a "count" detail), drives things like GenericResultCard's
 *  notifications "Clear all" action only showing when there's actually something to clear. */
data class SynthesizedResult(
    val domain: Domain,
    val title: String,
    val subtitle: String,
    val imagePaths: List<String> = emptyList(),
    val messageEntries: List<MessageEntrySummary> = emptyList(),
    val count: Int = 0,
)
