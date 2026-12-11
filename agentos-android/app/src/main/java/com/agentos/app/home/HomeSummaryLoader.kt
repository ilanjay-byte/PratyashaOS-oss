package com.agentos.app.home

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.MedicationScheduleEntity
import com.agentos.app.data.ScheduledIntentEntity
import com.agentos.app.native.executors.CalendarReadExecutor
import com.agentos.app.telephony.CallLogQueryExecutor
import com.agentos.app.telephony.MessageLogQueryExecutor
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.asParam

/** [showIntent] is the real AlarmClockInfo.showIntent — fired on tap to open the Clock app's
 *  own edit screen for this alarm (see HomeSummaryLoader's kdoc for why this reads AlarmManager
 *  directly rather than through NextAlarmQueryExecutor). */
data class ReminderAlarm(val triggerMillis: Long, val showIntent: PendingIntent?)
data class ReminderEvent(val eventId: Long, val title: String, val startMillis: Long)

data class HomeSummaryState(
    val nextAlarm: ReminderAlarm? = null,
    val upcomingEvents: List<ReminderEvent> = emptyList(),
    val missedCallCount: Int = 0,
    val unreadMessageCount: Int = 0,
    // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 — FIRED ScheduledIntentEntity rows, the real
    // dismissible/approvable SUGGEST cards every Phase 1 feature proposes into. The entity
    // itself (not a slimmer DTO) is passed straight through — NeedsYouSection only ever
    // needs its id/description, but ScheduledIntentScheduler.approve()/dismiss() need the id
    // back regardless, so there's nothing a wrapper type would save here.
    val pendingSuggestions: List<ScheduledIntentEntity> = emptyList(),
    // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — active medication reminder courses, for
    // the home-screen medication summary's own explicit delete control.
    val activeMedicationSchedules: List<MedicationScheduleEntity> = emptyList(),
    // Look-and-feel pass 2026-12-04: the briefing's "today" tiles. Null until loaded, or if
    // reading health data fails (the tiles are skipped, never shown with made-up numbers).
    val today: TodaySnapshot? = null,
)

data class TodaySnapshot(
    val steps: Int,
    val stepGoal: Int,
    /** Null when nothing was logged today. */
    val kcalEaten: Int?,
    /** Null until the body profile is complete. */
    val kcalTarget: Int?,
)

/**
 * Passive dashboard reads for the home-screen reminders/notifications summary. Calls real
 * Layer 2 executors directly, bypassing AgentFlowController entirely — this isn't a
 * user-initiated turn, matching the precedent
 * [com.agentos.app.hardwareaudit.HardwareAuditDebugReceiver] already sets for calling executors
 * directly outside the classify->plan->execute pipeline.
 *
 * The alarm read goes to AlarmManager.getNextAlarmClock() directly rather than through
 * NextAlarmQueryExecutor's ToolResult: the dashboard needs the real
 * AlarmClockInfo.showIntent PendingIntent (to open the Clock app's own edit screen on tap)
 * alongside the trigger time, and [ParamValue]'s string/int/long/bool/list/struct model has no
 * slot for a raw platform object like that — same real API NextAlarmQueryExecutor itself uses,
 * just read directly here instead of through the string-bridged Tool contract meant for the
 * voice/text pipeline.
 *
 * Missed-call/unread-message counts are capped at each executor's own internal MAX_RESULTS
 * (10) — a heavier inbox under-reports rather than over-fetching for a dashboard badge, the
 * same trade-off those executors already made for their own voice-triggered summaries.
 */
object HomeSummaryLoader {
    private const val EVENT_LIMIT = 3

    suspend fun load(appContext: Context): HomeSummaryState {
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val alarmInfo = runCatching { alarmManager.nextAlarmClock }.getOrNull()
        val nextAlarm = alarmInfo?.let { ReminderAlarm(it.triggerTime, it.showIntent) }

        val calendarResult = CalendarReadExecutor(appContext).execute(emptyMap(), AgentContext())
        val events = ((calendarResult.output["events"] as? ParamValue.ListValue)?.items.orEmpty())
            .filterIsInstance<ParamValue.StructValue>()
            .mapNotNull { struct ->
                val eventId = (struct.fields["eventId"] as? ParamValue.LongValue)?.value
                val start = (struct.fields["startMillis"] as? ParamValue.LongValue)?.value
                if (eventId == null || start == null) return@mapNotNull null
                val title = (struct.fields["title"] as? ParamValue.StringValue)?.value.orEmpty()
                ReminderEvent(eventId, title, start)
            }
            .take(EVENT_LIMIT)

        val missedResult = CallLogQueryExecutor(appContext).execute(mapOf("filter" to "missed".asParam()), AgentContext())
        val missedCount = (missedResult.output["count"] as? ParamValue.IntValue)?.value ?: 0

        val unreadResult = MessageLogQueryExecutor(appContext).execute(mapOf("filter" to "unread".asParam()), AgentContext())
        val unreadCount = (unreadResult.output["count"] as? ParamValue.IntValue)?.value ?: 0

        val now = System.currentTimeMillis()
        val suggestions = AgentDatabase.get(appContext).scheduledIntentDao()
            .allWithStatus(ScheduledIntentEntity.Status.FIRED.name)
            // A row past its own TTL that the periodic sweep hasn't reached yet — filtered here
            // too rather than trusting the sweep's cadence alone, same defensive redundancy
            // GetLocationExecutor's own staleness checks already model elsewhere.
            .filter { it.expiresAt > now }

        val medicationSchedules = AgentDatabase.get(appContext).medicationScheduleDao().all()

        val today = runCatching {
            val health = com.agentos.app.health.HealthRepository(appContext)
            val nutrition = com.agentos.app.nutrition.NutritionRepository(appContext, java.time.ZoneId.systemDefault())
            val (eaten, meals) = nutrition.eatenToday(now)
            TodaySnapshot(
                steps = health.stepsToday(now),
                stepGoal = health.weekly(now).goal.dailySteps,
                kcalEaten = if (meals == 0) null else eaten.kcal?.toInt(),
                kcalTarget = runCatching { nutrition.target(now)?.targetKcal?.toInt() }.getOrNull(),
            )
        }.getOrNull()

        return HomeSummaryState(
            nextAlarm = nextAlarm,
            upcomingEvents = events,
            missedCallCount = missedCount,
            unreadMessageCount = unreadCount,
            pendingSuggestions = suggestions,
            activeMedicationSchedules = medicationSchedules,
            today = today,
        )
    }
}
