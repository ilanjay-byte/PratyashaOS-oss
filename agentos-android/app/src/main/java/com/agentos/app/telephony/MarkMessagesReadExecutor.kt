package com.agentos.app.telephony

import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.SeenMessageEntity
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
 * The "unread messages" list card's "Clear all" action. Two real, independent signals, both
 * reported honestly (same dual-signal pattern CancelAlarmExecutor's
 * dismissIntentResolved/mutedAlarmStream already documents):
 *
 * 1. [realUpdateCount] — a genuine `ContentResolver.update(content://sms, {READ=1}, ...)` per
 *    currently-unread row. This is real, but the Android SMS content provider restricts
 *    *writes* (unlike reads — READ_SMS alone is enough for MessageLogQueryExecutor) to
 *    whichever app currently holds the default-SMS-app role, which AgentOS doesn't — every row
 *    is expected to throw `SecurityException` on a normal install, wrapped in `runCatching` per
 *    row rather than one big try/catch so a partial success (if AgentOS is ever made default)
 *    is still counted correctly.
 * 2. [locallyMarkedCount] — every currently-unread row is unconditionally recorded into the
 *    local [SeenMessageEntity] table regardless of whether (1) succeeded — this is what
 *    actually makes "Clear all" work from the user's point of view even when (1) is denied,
 *    since MessageLogQueryExecutor's filter="unread" path excludes anything in that table.
 */
class MarkMessagesReadExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.MARK_MESSAGES_READ, appContext) {
        val db = AgentDatabase.get(appContext)
        val alreadySeen = withContext(Dispatchers.IO) { db.seenMessageDao().allIds().toSet() }
        val unread = withContext(Dispatchers.IO) { SmsLogLookup.recent(appContext, "unread", Int.MAX_VALUE, excludeIds = alreadySeen) }

        var realUpdateCount = 0
        withContext(Dispatchers.IO) {
            for (entry in unread) {
                val updated = runCatching {
                    appContext.contentResolver.update(
                        Telephony.Sms.CONTENT_URI,
                        ContentValues().apply { put(Telephony.Sms.READ, 1) },
                        "${Telephony.Sms._ID} = ?",
                        arrayOf(entry.id.toString()),
                    )
                }.getOrDefault(0)
                if (updated > 0) realUpdateCount++
            }
            if (unread.isNotEmpty()) {
                val now = System.currentTimeMillis()
                db.seenMessageDao().insertAll(unread.map { SeenMessageEntity(smsId = it.id, clearedAt = now) })
            }
        }

        mapOf(
            "realUpdateCount" to realUpdateCount.asParam(),
            "locallyMarkedCount" to unread.size.asParam(),
        )
    }
}
