package com.agentos.app.proactive

import android.content.Context
import android.util.Log
import com.agentos.app.alarm.AlarmScheduler
import com.agentos.app.native.executors.CalendarReadExecutor
import com.agentos.core.model.AgentContext
import com.agentos.core.model.Domain
import com.agentos.core.model.ParamValue
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import com.agentos.core.model.asParam
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 1 — deterministic (no LLM) gap analysis: today's
 * calendar events with no lead-time reminder already scheduled, proposed once as a SUGGEST
 * batch on the first app open of a new day.
 *
 * Real deviation from the plan's literal wording, flagged rather than silently done: the plan
 * names `next_alarm_query` as the second input, but that tool wraps
 * `AlarmManager.getNextAlarmClock()` — the single system-wide *next* alarm, not a list, which
 * can't answer "does *this specific* event already have a reminder" for more than one event a
 * day. [AlarmScheduler.allPending] (AgentOS's own persisted alarms, a real per-alarm list) is
 * what the gap check actually needs and is used here instead.
 */
object DayAheadSchedulePrompt {
    private const val TAG = "DayAheadSchedulePrompt"
    const val CATEGORY = "day_ahead_schedule"
    private const val PREFS_NAME = "day_ahead_schedule_prompt"
    private const val KEY_LAST_RUN_DATE = "last_run_date"

    // A reminder is proposed 30 minutes before the event; an existing alarm anywhere in
    // [event - 60m, event - 5m] counts as "already has a lead-time reminder" — wide enough to
    // recognize a reminder the user set themselves at a slightly different offset, narrow
    // enough not to match an unrelated alarm that just happens to fall earlier that day.
    private const val PROPOSED_LEAD_MINUTES = 30
    private const val EXISTING_REMINDER_WINDOW_START_MINUTES = 60
    private const val EXISTING_REMINDER_WINDOW_END_MINUTES = 5
    // Don't propose a reminder for something starting imminently — there's no useful lead time
    // left to give, and the proposed alarm's own trigger time could even land in the past.
    private const val MIN_EVENT_LEAD_MINUTES = 20

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(System.currentTimeMillis())

    /** Called from `MainActivity.onCreate()` — idempotent per real calendar day, same
     *  safe-to-call-every-onCreate shape every other startup check in this app already has;
     *  the date-guard is what makes repeat calls within the same day a no-op. */
    suspend fun runIfNewDay(appContext: Context) {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayKey()
        if (prefs.getString(KEY_LAST_RUN_DATE, null) == today) return
        prefs.edit().putString(KEY_LAST_RUN_DATE, today).apply()
        runCatching { runGapAnalysis(appContext) }
            .onFailure { Log.w(TAG, "runGapAnalysis failed, will retry tomorrow", it) }
    }

    private suspend fun runGapAnalysis(appContext: Context) {
        if (SuggestionPreferences.isMuted(appContext, CATEGORY)) {
            Log.i(TAG, "runGapAnalysis: category muted, skipping")
            return
        }
        val now = System.currentTimeMillis()
        val endOfDay = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis

        val calendarResult = CalendarReadExecutor(appContext).execute(
            mapOf("startMillis" to now.asParam(), "endMillis" to endOfDay.asParam()),
            AgentContext(),
        )
        if (!calendarResult.success) {
            // Most likely READ_CALENDAR not granted — a background job silently doing nothing
            // (not crashing, not nagging) is the right degradation; the user will hit the real
            // permission-recovery flow the next time they actually ask a calendar_read question.
            Log.i(TAG, "runGapAnalysis: calendar_read failed (${calendarResult.errorReason}), skipping")
            return
        }
        val events = (calendarResult.output["events"] as? ParamValue.ListValue)?.items.orEmpty()
        val pendingAlarms = AlarmScheduler.allPending(appContext)
        Log.i(TAG, "runGapAnalysis: ${events.size} event(s) today, ${pendingAlarms.size} pending alarm(s)")

        for (eventValue in events) {
            val fields = (eventValue as? ParamValue.StructValue)?.fields ?: continue
            val title = (fields["title"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() } ?: continue
            val startMillis = (fields["startMillis"] as? ParamValue.LongValue)?.value ?: continue
            val minutesUntilStart = (startMillis - now) / 60_000
            if (minutesUntilStart < MIN_EVENT_LEAD_MINUTES) continue

            val windowStart = startMillis - EXISTING_REMINDER_WINDOW_START_MINUTES * 60_000L
            val windowEnd = startMillis - EXISTING_REMINDER_WINDOW_END_MINUTES * 60_000L
            val hasReminder = pendingAlarms.any { it.triggerMillis in windowStart..windowEnd }
            if (hasReminder) continue

            proposeReminder(appContext, title, startMillis)
        }
    }

    private suspend fun proposeReminder(appContext: Context, eventTitle: String, eventStartMillis: Long) {
        val triggerMillis = (eventStartMillis - PROPOSED_LEAD_MINUTES * 60_000L)
            .coerceAtLeast(System.currentTimeMillis() + 60_000L)
        val cal = Calendar.getInstance().apply { timeInMillis = triggerMillis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val message = "Reminder: $eventTitle"

        val graph = TaskGraph(
            listOf(
                ToolCall(
                    id = "alarm",
                    toolName = ToolNames.SET_ALARM,
                    params = mapOf("hour" to hour.toString(), "minute" to minute.toString(), "message" to message),
                ),
            ),
        )
        val timeLabel = SimpleDateFormat("h:mm a", Locale.getDefault()).format(triggerMillis)
        ScheduledIntentScheduler.proposeNow(
            appContext = appContext,
            domain = Domain.CALENDAR,
            graph = graph,
            category = CATEGORY,
            description = "Set a reminder for \"$eventTitle\" at $timeLabel?",
        )
    }
}
