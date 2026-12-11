package com.agentos.app.telephony

import android.content.Context
import android.provider.CallLog
import com.agentos.app.native.executors.ContactsLookup

// id is the real content://call_log/calls row _ID — what DeleteCallLogEntryExecutor needs to
// address a specific entry. Added for the home-screen notifications summary's delete action.
data class CallLogEntry(val number: String, val name: String, val type: String, val dateMillis: Long, val id: Long)

/**
 * Real CallLog.Calls query, shared by CallLogQueryExecutor (the user-facing "who called me" /
 * "any missed calls" tool) and ResolveLastCallerExecutor (callback_last_call's internal
 * plumbing) — one real implementation, not two, same reasoning ContactsLookup documents for
 * itself. Names resolved via ContactsLookup.queryByNumber, the same helper
 * IncomingCallListener/CallerIdLookupExecutor use; falls back to the raw number when no
 * contact matches, the same convention they follow.
 */
object CallLogLookup {
    fun recent(appContext: Context, filter: String, limit: Int): List<CallLogEntry> {
        val uri = CallLog.Calls.CONTENT_URI
        val projection = arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE)
        val selection = if (filter == "missed") "${CallLog.Calls.TYPE} = ?" else null
        val selectionArgs = if (filter == "missed") arrayOf(CallLog.Calls.MISSED_TYPE.toString()) else null
        val results = mutableListOf<CallLogEntry>()
        appContext.contentResolver.query(uri, projection, selection, selectionArgs, "${CallLog.Calls.DATE} DESC")?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(CallLog.Calls._ID)
            val numberIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
            val typeIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.TYPE)
            val dateIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE)
            while (results.size < limit && cursor.moveToNext()) {
                val number = cursor.getString(numberIdx) ?: continue
                val type = describeType(cursor.getInt(typeIdx))
                val date = cursor.getLong(dateIdx)
                val id = cursor.getLong(idIdx)
                val name = ContactsLookup.queryByNumber(appContext, number) ?: number
                results += CallLogEntry(number, name, type, date, id)
            }
        }
        return results
    }

    private fun describeType(type: Int): String = when (type) {
        CallLog.Calls.MISSED_TYPE -> "missed"
        CallLog.Calls.INCOMING_TYPE -> "incoming"
        CallLog.Calls.OUTGOING_TYPE -> "outgoing"
        CallLog.Calls.REJECTED_TYPE -> "rejected"
        CallLog.Calls.BLOCKED_TYPE -> "blocked"
        else -> "unknown"
    }
}
