package com.agentos.app.native.executors

import android.Manifest
import android.content.ContentProviderOperation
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
 * Standard 2-op ContactsContract.RawContacts/Data batch insert — ACCOUNT_TYPE/ACCOUNT_NAME null
 * creates a local, phone-only contact (same "no account needed" pattern
 * CalendarWriteExecutorInstrumentedTest's local test calendar uses). Doesn't dedupe against an
 * existing contact with the same name/number — a known v1 simplification, not silently wrong
 * (it just creates another raw contact), see AGENTOS_F34_DEVICE_PLAN's follow-up conventions for
 * how known gaps get tracked rather than hidden.
 *
 * parameters: "name" (String), "number" (String), both required.
 */
class SaveContactExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.SAVE_CONTACT,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.WRITE_CONTACTS),
    ) {
        val name = (parameters["name"] as? ParamValue.StringValue)?.value
            ?: error("missing 'name' parameter")
        val number = (parameters["number"] as? ParamValue.StringValue)?.value
            ?: error("missing 'number' parameter")

        val rawContactId = withContext(Dispatchers.IO) { insertContact(name, number) }
            ?: error("contact insert failed")

        mapOf(
            "contactId" to rawContactId.asParam(),
            "name" to name.asParam(),
            "number" to number.asParam(),
        )
    }

    private fun insertContact(name: String, number: String): Long? {
        val ops = arrayListOf(
            ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                .build(),
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name)
                .build(),
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                .build(),
        )
        val results = appContext.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        val rawContactUri = results.getOrNull(0)?.uri ?: return null
        return ContentUris.parseId(rawContactUri)
    }
}
