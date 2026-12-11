package com.agentos.app.telephony

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.provider.CallLog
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
 * ContentResolver.delete on content://call_log/calls by id — the home-screen notifications
 * summary's delete action on a missed-call entry (see CallLogQueryExecutor's "id" output, which
 * this consumes). A real, standard write — unlike the SMS provider's write restrictions, the
 * call log doesn't require holding the default-Dialer role to delete an entry, just
 * WRITE_CALL_LOG (a normal dangerous permission, silently granted the same way as the rest here).
 *
 * parameters: "callId" (Long, required).
 */
class DeleteCallLogEntryExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.DELETE_CALL_LOG_ENTRY,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.WRITE_CALL_LOG),
    ) {
        val callId = (parameters["callId"] as? ParamValue.LongValue)?.value
            ?: error("missing 'callId' parameter")

        val deleted = withContext(Dispatchers.IO) {
            val uri = ContentUris.withAppendedId(CallLog.Calls.CONTENT_URI, callId)
            appContext.contentResolver.delete(uri, null, null)
        }
        if (deleted <= 0) error("no call log entry found with id $callId")
        mapOf("callId" to callId.asParam())
    }
}
