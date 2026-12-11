package com.agentos.app.native.executors

import android.Manifest
import android.content.ContentUris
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

/**
 * ContentResolver.delete on CalendarContract.Events by id — the home-screen reminders summary's
 * delete action on a calendar event (see CalendarReadExecutor's "eventId" output, which this
 * consumes). A real, standard Calendar Provider write — unlike SMS, Android doesn't restrict
 * this to a "default calendar app" role. Deleting a recurring event's base row removes the
 * whole series, not just the occurrence shown in the summary — real, documented Calendar
 * Provider behavior (there's no per-occurrence delete without writing a recurrence exception,
 * out of scope here), not a bug to work around.
 *
 * parameters: "eventId" (Long, required).
 */
class DeleteCalendarEventExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.DELETE_CALENDAR_EVENT,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.WRITE_CALENDAR),
    ) {
        val eventId = (parameters["eventId"] as? ParamValue.LongValue)?.value
            ?: error("missing 'eventId' parameter")

        val deleted = withContext(Dispatchers.IO) {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
            appContext.contentResolver.delete(uri, null, null)
        }
        if (deleted <= 0) error("no calendar event found with id $eventId")
        mapOf("eventId" to eventId.asParam())
    }
}
