package com.agentos.app.native.executors

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.provider.ContactsContract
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
 * ContentResolver.delete on ContactsContract.RawContacts by id (see ResolveContactTool's
 * "contactId" output, which this consumes) — the standard way to remove a local, phone-only
 * contact, same shape SaveContactExecutor already creates one in (ACCOUNT_TYPE/ACCOUNT_NAME
 * null). Deleting the raw contact cascades to its Data rows (name, phone number) via the
 * Contacts Provider's own foreign-key relationship — no separate cleanup needed.
 *
 * parameters: "contactId" (Long, required).
 */
class DeleteContactExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.DELETE_CONTACT,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.WRITE_CONTACTS),
    ) {
        val contactId = (parameters["contactId"] as? ParamValue.LongValue)?.value
            ?: error("missing 'contactId' parameter")

        val deleted = withContext(Dispatchers.IO) {
            val uri = ContentUris.withAppendedId(ContactsContract.RawContacts.CONTENT_URI, contactId)
            appContext.contentResolver.delete(uri, null, null)
        }
        if (deleted <= 0) error("no contact found with id $contactId")
        mapOf("contactId" to contactId.asParam())
    }
}
