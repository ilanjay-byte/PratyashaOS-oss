package com.agentos.app.telephony

import android.Manifest
import android.content.Context
import android.provider.Telephony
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
 * AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — "delete my message thread with Priya" /
 * "block Priya and delete our message thread". Real `ContentResolver.delete` per matched row
 * (via [SmsLogLookup.rowIdsForAddress]) — genuinely restricted to whichever app holds the
 * default-SMS-app role, same real Android restriction [MarkMessagesReadExecutor] already
 * documents for writes, except there's no honest local-only fallback here: a message that still
 * exists in the real inbox isn't actually "deleted" the way a local "seen" flag can stand in for
 * "read". Left ungated by [executeGuarded]'s own permission list (deletion needs no special
 * runtime permission beyond the role itself) — a `SecurityException` from the real
 * `ContentResolver.delete` call surfaces as a normal typed failure via `executeGuarded`'s
 * existing catch-all, honestly reporting "can't delete" rather than a partial/fake success.
 */
class DeleteMessageThreadExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.DELETE_MESSAGE_THREAD,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.READ_SMS),
    ) {
        val number = (parameters["number"] as? ParamValue.StringValue)?.value ?: error("missing 'number' parameter")
        val name = (parameters["name"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() } ?: number

        val deletedCount = withContext(Dispatchers.IO) {
            val ids = SmsLogLookup.rowIdsForAddress(appContext, number)
            if (ids.isEmpty()) return@withContext 0
            var count = 0
            for (id in ids) {
                count += appContext.contentResolver.delete(
                    Telephony.Sms.CONTENT_URI,
                    "${Telephony.Sms._ID} = ?",
                    arrayOf(id.toString()),
                )
            }
            count
        }

        mapOf("deletedCount" to deletedCount.asParam(), "name" to name.asParam())
    }
}
