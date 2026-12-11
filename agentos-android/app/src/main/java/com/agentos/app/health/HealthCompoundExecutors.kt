package com.agentos.app.health

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.health.TimeSpan
import com.agentos.core.health.WakeTimePlanner
import com.agentos.core.health.WorkoutSlotFinder
import com.agentos.core.health.WorkoutType
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * Health compound demos (AGENTOS_HEALTH_FITNESS_PLAN.md) — the read-only planning halves. Their
 * outputs are exactly the next tool's params, which reach it by TaskGraphExecution's
 * context-merge: plan_workout_slot → calendar_write, plan_wake_time → set_alarm. All decisions
 * are in core (HealthCompoundPlanning.kt); these only gather inputs.
 */

internal data class CalendarEvent(val title: String, val startMillis: Long, val endMillis: Long, val allDay: Boolean)

internal suspend fun calendarEvents(appContext: Context, startMillis: Long, endMillis: Long): List<CalendarEvent> = withContext(Dispatchers.IO) {
    val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().appendPath(startMillis.toString()).appendPath(endMillis.toString()).build()
    val projection = arrayOf(
        CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
    )
    buildList {
        appContext.contentResolver.query(uri, projection, null, null, CalendarContract.Instances.BEGIN)?.use { c ->
            while (c.moveToNext()) add(CalendarEvent(c.getString(0) ?: "Event", c.getLong(1), c.getLong(2), c.getInt(3) != 0))
        }
    }
}

private fun timeOfDay(millis: Long): String = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(millis))

class PlanWorkoutSlotExecutor(private val appContext: Context, private val zone: ZoneId = ZoneId.systemDefault()) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.PLAN_WORKOUT_SLOT, appContext, listOf(Manifest.permission.READ_CALENDAR)) {
            val now = System.currentTimeMillis()
            val plan = HealthRepository(appContext, zone).recommend(now)
            // A named type overrides the recommendation's type but keeps its sensible duration.
            val requested = WorkoutType.parse((parameters["type"] as? ParamValue.StringValue)?.value)
            val type = requested ?: plan.type
            val minutes = plan.durationMinutes.takeIf { it > 0 } ?: 20
            val tomorrow = (parameters["day"] as? ParamValue.StringValue)?.value == "tomorrow"
            val busy = calendarEvents(appContext, now, now + 3 * HealthRepository.DAY_MS)
                .filter { !it.allDay }.map { TimeSpan(it.startMillis, it.endMillis) }
            val slot = WorkoutSlotFinder.find(now, minutes, busy, zone, preferTomorrow = tomorrow)
                ?: error("Your calendar has no free $minutes-minute gap between 6:30 AM and 9 PM today or tomorrow")
            val slotDate = Instant.ofEpochMilli(slot.startMillis).atZone(zone).toLocalDate()
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val dayWord = if (slotDate == today) "today" else "tomorrow"
            val intensity = if (requested == null) "${plan.intensity.name.lowercase()} " else ""
            val title = "$minutes-min $intensity${type.label}".replaceFirstChar { it.uppercase() }
            val why = if (requested == null) (if (plan.isRestDay) " — a gentle one, since it's a rest day" else " — today's suggestion") else ""
            mapOf(
                "summary" to "Free $dayWord at ${timeOfDay(slot.startMillis)} for a $title$why".asParam(),
                "title" to title.asParam(),
                "startMillis" to slot.startMillis.asParam(),
                "endMillis" to slot.endMillis.asParam(),
                "type" to type.name.asParam(),
            )
        }
}

class PlanWakeTimeExecutor(private val appContext: Context, private val zone: ZoneId = ZoneId.systemDefault()) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.PLAN_WAKE_TIME, appContext) {
            val now = System.currentTimeMillis()
            val nights = HealthRepository(appContext, zone).sleepNights(now)
            // Calendar is optional input: without the permission, plan on sleep alone.
            val canReadCalendar = appContext.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            val wakeDate = WakeTimePlanner.wakeDate(now, zone)
            val first = if (canReadCalendar) {
                val from = wakeDate.atStartOfDay(zone).toInstant().toEpochMilli()
                calendarEvents(appContext, from, wakeDate.atTime(14, 0).atZone(zone).toInstant().toEpochMilli())
                    .firstOrNull { !it.allDay && it.startMillis >= from }
                    ?.let { WakeTimePlanner.FirstEvent(it.title, it.startMillis) }
            } else null
            val plan = WakeTimePlanner.plan(now, nights, first, zone)
            val summary = WakeTimePlanner.describe(plan, zone) + if (!canReadCalendar) " (Calendar access is off, so I didn't check tomorrow's events.)" else ""
            mapOf(
                "summary" to summary.asParam(),
                "hour" to plan.hour.asParam(),
                "minute" to plan.minute.asParam(),
                "label" to "Wake up".asParam(),
                "message" to WakeTimePlanner.morningMessage(plan, zone).asParam(),
                "sleepHours" to plan.sleepHours.asParam(),
            )
        }
}
