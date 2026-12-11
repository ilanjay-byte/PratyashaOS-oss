package com.agentos.app.native.executors

import android.Manifest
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
import java.util.concurrent.TimeUnit

/** CalendarContract.Events query — see AgentOS Tool Registry.dc.html.
 *  parameters: "startMillis"/"endMillis" (LongValue), default = next 24h. */
class CalendarReadExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.CALENDAR_READ,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.READ_CALENDAR),
    ) {
        val now = System.currentTimeMillis()
        val start = (parameters["startMillis"] as? ParamValue.LongValue)?.value ?: now
        val end = (parameters["endMillis"] as? ParamValue.LongValue)?.value
            ?: (now + TimeUnit.HOURS.toMillis(24))

        val events = withContext(Dispatchers.IO) { queryEvents(start, end) }
        mapOf(
            "events" to ParamValue.ListValue(
                events.map {
                    ParamValue.StructValue(
                        mapOf(
                            "eventId" to it.eventId.asParam(),
                            "title" to it.title.asParam(),
                            "startMillis" to it.startMillis.asParam(),
                            "endMillis" to it.endMillis.asParam(),
                            "location" to it.location.asParam(),
                        ),
                    )
                },
            ),
            "count" to events.size.asParam(),
        )
    }

    // eventId is CalendarContract.Instances.EVENT_ID, not the Instances row's own _ID — it's
    // the real CalendarContract.Events row id, what DeleteCalendarEventExecutor needs to
    // address a specific event (an Instances row is per-occurrence and isn't itself
    // addressable for delete). Added for the home-screen reminders summary's delete action —
    // unused by calendar_read's own voice-triggered summary text, but real Layer 2 output.
    private data class Event(val eventId: Long, val title: String, val startMillis: Long, val endMillis: Long, val location: String)

    private fun queryEvents(startMillis: Long, endMillis: Long): List<Event> {
        val results = mutableListOf<Event>()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(startMillis.toString())
            .appendPath(endMillis.toString())
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        appContext.contentResolver.query(uri, projection, null, null, CalendarContract.Instances.BEGIN)
            ?.use { cursor ->
                val eventIdIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_ID)
                val titleIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
                val beginIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
                val endIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.END)
                val locIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)
                while (cursor.moveToNext()) {
                    results += Event(
                        eventId = cursor.getLong(eventIdIdx),
                        title = cursor.getString(titleIdx) ?: "",
                        startMillis = cursor.getLong(beginIdx),
                        endMillis = cursor.getLong(endIdx),
                        location = cursor.getString(locIdx) ?: "",
                    )
                }
            }
        return results
    }
}
