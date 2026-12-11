package com.agentos.app.native.executors

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** CalendarContract.Events insert — see AgentOS Tool Registry.dc.html.
 *  parameters: "title" (String), "startMillis"/"endMillis" (Long, required). */
class CalendarWriteExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.CALENDAR_WRITE,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.WRITE_CALENDAR, Manifest.permission.READ_CALENDAR),
    ) {
        val title = (parameters["title"] as? ParamValue.StringValue)?.value
            ?: error("missing 'title' parameter")
        val startMillis = (parameters["startMillis"] as? ParamValue.LongValue)?.value
            ?: error("missing 'startMillis' parameter")
        val endMillis = (parameters["endMillis"] as? ParamValue.LongValue)?.value
            ?: error("missing 'endMillis' parameter")

        val eventId = withContext(Dispatchers.IO) { insertEvent(title, startMillis, endMillis) }
            ?: error("no writable calendar found on this device")

        mapOf(
            "eventId" to eventId.asParam(),
            "startMillis" to startMillis.asParam(),
        )
    }

    private fun insertEvent(title: String, startMillis: Long, endMillis: Long): Long? {
        val calendarId = firstWritableCalendarId() ?: return null
        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
        }
        val uri = appContext.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
        return uri?.lastPathSegment?.toLongOrNull()
    }

    private fun firstWritableCalendarId(): Long? {
        val projection = arrayOf(CalendarContract.Calendars._ID)
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        appContext.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getLong(cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID))
            }
        }
        return null
    }
}
