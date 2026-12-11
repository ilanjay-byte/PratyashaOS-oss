package com.agentos.app.native.executors

import android.Manifest
import android.content.ContentValues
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
 * ContentResolver.update on the relevant ContactsContract.Data rows for a contactId (see
 * ResolveContactTool's "contactId" output) — the same two Data rows SaveContactExecutor's own
 * batch insert creates (StructuredName.DISPLAY_NAME, Phone.NUMBER), updated in place rather than
 * replaced. At least one of "newNumber"/"newName" must be present; either or both are applied.
 *
 * parameters: "newNumber" (String, optional), "newName" (String, optional) — at least one
 * required.
 */
class UpdateContactExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.UPDATE_CONTACT,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.WRITE_CONTACTS),
    ) {
        val contactId = (parameters["contactId"] as? ParamValue.LongValue)?.value
            ?: error("missing 'contactId' parameter")
        val newNumber = (parameters["newNumber"] as? ParamValue.StringValue)?.value
        val newName = (parameters["newName"] as? ParamValue.StringValue)?.value
        if (newNumber == null && newName == null) error("missing both 'newNumber' and 'newName' — nothing to update")

        val updated = withContext(Dispatchers.IO) {
            var rows = 0
            newNumber?.let { rows += updateDataRow(contactId, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Phone.NUMBER, it) }
            newName?.let { rows += updateDataRow(contactId, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, it) }
            rows
        }
        if (updated <= 0) error("no contact found with id $contactId")

        buildMap {
            put("contactId", contactId.asParam())
            newNumber?.let { put("newNumber", it.asParam()) }
            newName?.let { put("newName", it.asParam()) }
        }
    }

    private fun updateDataRow(contactId: Long, mimeType: String, column: String, value: String): Int {
        val values = ContentValues().apply { put(column, value) }
        val selection = "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?"
        return appContext.contentResolver.update(
            ContactsContract.Data.CONTENT_URI,
            values,
            selection,
            arrayOf(contactId.toString(), mimeType),
        )
    }
}
