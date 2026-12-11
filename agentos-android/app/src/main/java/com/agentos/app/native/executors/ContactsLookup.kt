package com.agentos.app.native.executors

import android.content.Context
import android.provider.ContactsContract

// id is RAW_CONTACT_ID, not the Data row's own _ID — the real ContactsContract.RawContacts row
// id, what DeleteContactExecutor/UpdateContactExecutor need to address a specific contact
// (deleting/updating that row is the standard way to affect a local, ACCOUNT_TYPE=null contact,
// same shape SaveContactExecutor already creates). Added for delete_contact/update_contact.
data class ContactMatch(val name: String, val number: String, val id: Long)

/** Real ContactsContract query, shared by ReadContactsExecutor and ResolveContactTool
 *  (app/.../telephony/ContactResolutionTools.kt) — one real implementation, not two. */
object ContactsLookup {
    fun query(appContext: Context, query: String): List<ContactMatch> {
        val results = mutableListOf<ContactMatch>()
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.RAW_CONTACT_ID,
        )
        val selection = if (query.isNotBlank()) {
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        } else {
            null
        }
        val selectionArgs = if (query.isNotBlank()) arrayOf("%$query%") else null
        appContext.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val rawContactIdIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.RAW_CONTACT_ID)
            while (cursor.moveToNext()) {
                results += ContactMatch(
                    cursor.getString(nameIdx) ?: "",
                    cursor.getString(numberIdx) ?: "",
                    cursor.getLong(rawContactIdIdx),
                )
            }
        }
        return results
    }

    /**
     * Reverse of [query]: a phone number (from an incoming call/SMS) to a display name, via
     * [ContactsContract.PhoneLookup] rather than a LIKE-scan over [ContactsContract.CommonDataKinds.Phone] —
     * PhoneLookup normalizes formatting (spaces/dashes/country code) the way a raw string
     * comparison wouldn't. Null, not empty string, when no contact matches — callers (
     * [com.agentos.app.telephony.IncomingSmsReceiver]/`IncomingCallListener`) fall back to
     * showing the raw number itself in that case.
     */
    fun queryByNumber(appContext: Context, number: String): String? {
        val uri = ContactsContract.PhoneLookup.CONTENT_FILTER_URI.buildUpon()
            .appendPath(number)
            .build()
        val projection = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME)
        appContext.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(cursor.getColumnIndexOrThrow(ContactsContract.PhoneLookup.DISPLAY_NAME))
            }
        }
        return null
    }
}
