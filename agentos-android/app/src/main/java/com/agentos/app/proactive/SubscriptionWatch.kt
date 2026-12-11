package com.agentos.app.proactive

import android.content.Context
import android.util.Log
import com.agentos.app.data.AgentDatabase
import com.agentos.app.telephony.SmsLogLookup
import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 4 — rule-based recurring-amount detector over
 * the same `content://sms` access [com.agentos.app.native.executors.MessageLogQueryExecutor]
 * already has (via [SmsLogLookup], reused as-is, not a second query implementation).
 *
 * Real interpretive gap, flagged rather than silently resolved: the plan names a "SUGGEST card"
 * but doesn't say what approving one actually *does* — unlike every other Phase 1 feature, there
 * is no natural action tool ("acknowledge a subscription" isn't a real capability anywhere in
 * this codebase). [ToolNames.DEVICE_STATUS_QUERY] (SILENT, harmless, real) is used as a
 * placeholder payload purely to satisfy [com.agentos.app.data.ScheduledIntentEntity]'s schema —
 * the actual value of this card is informational (its description) plus the real, meaningful
 * interaction the plan *does* name explicitly: per-merchant mute.
 *
 * [category] is derived per-merchant (`"$CATEGORY_PREFIX:<sender>"`), not one shared category —
 * this is what makes "per-merchant mute via SuggestionPreferences" literally true rather than
 * an all-or-nothing toggle. A merchant that already has a row (any status — proposed, dismissed,
 * or the TTL expired) is never re-proposed; there's no periodic re-surfacing of the same
 * detected pattern in this first pass.
 */
object SubscriptionWatch {
    private const val TAG = "SubscriptionWatch"
    const val CATEGORY_PREFIX = "subscription_watch"

    private val AMOUNT_REGEX = Regex("""(?:rs\.?|inr|₹|\$)\s?([\d,]+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)
    private const val MIN_OCCURRENCES = 2
    private const val MIN_INTERVAL_DAYS = 20
    private const val MAX_INTERVAL_DAYS = 40
    private const val SCAN_LIMIT = 500

    /** Called from [IncomingSmsReceiver][com.agentos.app.telephony.IncomingSmsReceiver] after a
     *  new message arrives — real-time detection rather than a periodic poll, since the only
     *  thing that can change the answer is a new SMS existing at all. */
    suspend fun scanAfterNewMessage(appContext: Context) {
        runCatching { scan(appContext) }.onFailure { Log.w(TAG, "scan failed", it) }
    }

    private suspend fun scan(appContext: Context) {
        val entries = SmsLogLookup.recent(appContext, filter = "all", limit = SCAN_LIMIT)
        val transactions = entries.mapNotNull { entry ->
            extractAmount(entry.body)?.let { amount -> Triple(entry.address, amount, entry.dateMillis) }
        }
        val bySenderAndAmount = transactions.groupBy { (sender, amount, _) -> sender to amount }

        for ((key, occurrences) in bySenderAndAmount) {
            val (sender, amount) = key
            val dates = occurrences.map { it.third }
            if (!looksRecurring(dates)) continue

            val category = "$CATEGORY_PREFIX:$sender"
            if (SuggestionPreferences.isMuted(appContext, category)) continue
            val dao = AgentDatabase.get(appContext).scheduledIntentDao()
            if (dao.allWithCategory(category).isNotEmpty()) continue

            proposeWatch(appContext, sender, amount, dates.max())
        }
    }

    private fun extractAmount(body: String): String? =
        AMOUNT_REGEX.find(body)?.groupValues?.get(1)?.replace(",", "")

    private fun looksRecurring(dates: List<Long>): Boolean {
        if (dates.size < MIN_OCCURRENCES) return false
        val sorted = dates.sorted()
        for (i in 1 until sorted.size) {
            val days = TimeUnit.MILLISECONDS.toDays(sorted[i] - sorted[i - 1])
            if (days in MIN_INTERVAL_DAYS..MAX_INTERVAL_DAYS) return true
        }
        return false
    }

    private suspend fun proposeWatch(appContext: Context, sender: String, amount: String, lastChargeMillis: Long) {
        val lastChargeLabel = SimpleDateFormat("MMM d", Locale.getDefault()).format(lastChargeMillis)
        val graph = TaskGraph(listOf(ToolCall(id = "status", toolName = ToolNames.DEVICE_STATUS_QUERY)))
        ScheduledIntentScheduler.proposeNow(
            appContext = appContext,
            domain = Domain.DEVICE,
            graph = graph,
            category = "$CATEGORY_PREFIX:$sender",
            description = "$sender has charged you $amount repeatedly (last on $lastChargeLabel) — " +
                "looks like a recurring subscription. Mute this if you already know about it.",
        )
    }
}
