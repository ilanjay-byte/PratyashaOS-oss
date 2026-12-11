package com.agentos.app.telephony

import android.content.Context
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import com.agentos.app.native.executors.ContactsLookup

// id is the real content://sms row _ID — what MarkMessagesReadExecutor needs to address a
// specific message for a real READ=1 update. Added for the "unread messages" list card's
// "Clear all" action, same reasoning CallLogEntry's own id documents for delete_call_log_entry.
data class SmsLogEntry(val address: String, val name: String, val body: String, val isRead: Boolean, val dateMillis: Long, val id: Long)

// AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — [fromMe] distinguishes an outbound message
// (TYPE_SENT/TYPE_OUTBOX) from an inbound one, what ConversationQueryExecutor needs to render a
// real two-way transcript, not just a one-sided inbox list like [SmsLogEntry] above.
data class SmsConversationEntry(val fromMe: Boolean, val body: String, val dateMillis: Long)

/**
 * Real content://sms (inbox) query, shared by MessageLogQueryExecutor (the user-facing "read my
 * messages" / "any new texts" tool) and ResolveLastMessageSenderExecutor (reply_to_last_message's
 * internal plumbing) — one real implementation, not two, same reasoning ContactsLookup/
 * CallLogLookup document for themselves. Inbox only (Telephony.Sms.Inbox), not the combined
 * content://sms — replying to your *own* most recent outbound message would be a nonsensical
 * "reply", and a message log meant to answer "what did they say" shouldn't include what the
 * user themselves sent. Names resolved via ContactsLookup.queryByNumber, the same helper
 * IncomingSmsReceiver/CallerIdLookupExecutor use; falls back to the raw address when no contact
 * matches, the same convention they follow.
 */
object SmsLogLookup {
    /**
     * [fromAddress], when given, restricts to messages from that specific number — the resolved
     * end of "what did Priya say" / "read my last message from Priya and call her back"
     * (RuleBasedTaskGraphBuilder's `message_log_query` graph chains resolve_contact's "number"
     * straight in). Compared via [PhoneNumberUtils.compare], not string equality — a saved
     * contact's stored number and an SMS provider address routinely differ in formatting
     * (country code, spacing) for the same real number, so a naive `==` would silently miss
     * real matches. Post-filtered in Kotlin rather than pushed into the SQL `selection`, since
     * that normalization has no SQL equivalent here.
     */
    /** [excludeIds] — real content://sms row ids to skip regardless of their actual READ
     *  column — MessageLogQueryExecutor's filter="unread" path passes MarkMessagesReadExecutor's
     *  local "seen" table here, so a real ContentResolver.update(READ=1) failure (AgentOS isn't
     *  the default SMS app) doesn't leave a message the user already cleared showing up again.
     *  See MarkMessagesReadExecutor. */
    fun recent(appContext: Context, filter: String, limit: Int, fromAddress: String? = null, excludeIds: Set<Long> = emptySet()): List<SmsLogEntry> {
        val uri = Telephony.Sms.Inbox.CONTENT_URI
        val projection = arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.READ, Telephony.Sms.DATE)
        val selection = if (filter == "unread") "${Telephony.Sms.READ} = 0" else null
        val results = mutableListOf<SmsLogEntry>()
        appContext.contentResolver.query(uri, projection, selection, null, "${Telephony.Sms.DATE} DESC")?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
            val addressIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val readIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.READ)
            val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
            while (results.size < limit && cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                if (id in excludeIds) continue
                val address = cursor.getString(addressIdx) ?: continue
                if (fromAddress != null && !PhoneNumberUtils.compare(address, fromAddress)) continue
                val body = cursor.getString(bodyIdx) ?: ""
                val isRead = cursor.getInt(readIdx) != 0
                val date = cursor.getLong(dateIdx)
                val name = ContactsLookup.queryByNumber(appContext, address) ?: address
                results += SmsLogEntry(address, name, body, isRead, date, id)
            }
        }
        return results
    }

    /**
     * AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — "show me my whole conversation with Priya".
     * Unlike [recent] (inbox only, most-recent-first), this reads the combined
     * `Telephony.Sms.CONTENT_URI` (inbox *and* sent) for one resolved [address], so the real
     * back-and-forth shows both sides — the whole point of a "conversation", not just what the
     * other person said. Queried newest-first so [limit] naturally caps to the most *recent*
     * messages, then re-sorted chronologically ascending before returning, the way a real
     * conversation actually reads top-to-bottom.
     */
    fun conversation(appContext: Context, address: String, limit: Int): List<SmsConversationEntry> {
        val uri = Telephony.Sms.CONTENT_URI
        val projection = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE)
        val results = mutableListOf<SmsConversationEntry>()
        appContext.contentResolver.query(uri, projection, null, null, "${Telephony.Sms.DATE} DESC")?.use { cursor ->
            val addressIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
            val typeIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.TYPE)
            while (results.size < limit && cursor.moveToNext()) {
                val rowAddress = cursor.getString(addressIdx) ?: continue
                if (!PhoneNumberUtils.compare(rowAddress, address)) continue
                val type = cursor.getInt(typeIdx)
                val fromMe = type == Telephony.Sms.MESSAGE_TYPE_SENT || type == Telephony.Sms.MESSAGE_TYPE_OUTBOX
                results += SmsConversationEntry(fromMe, cursor.getString(bodyIdx) ?: "", cursor.getLong(dateIdx))
            }
        }
        return results.sortedBy { it.dateMillis }
    }

    /**
     * AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — every real `content://sms` row id addressed
     * to/from [address], across inbox and sent both (a real thread deletion should remove the
     * whole conversation, not just what's inbound) — what DeleteMessageThreadExecutor needs to
     * delete each row individually (no single SQL `WHERE` can express [PhoneNumberUtils.compare]'s
     * fuzzy match, so matching happens here in Kotlin, same as [conversation]/[recent] above).
     */
    fun rowIdsForAddress(appContext: Context, address: String): List<Long> {
        val ids = mutableListOf<Long>()
        appContext.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS),
            null, null, null,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
            val addressIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            while (cursor.moveToNext()) {
                val rowAddress = cursor.getString(addressIdx) ?: continue
                if (PhoneNumberUtils.compare(rowAddress, address)) ids += cursor.getLong(idIdx)
            }
        }
        return ids
    }
}
