package com.agentos.app.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.agentos.app.MainActivity
import java.util.Calendar

/** One real, persisted AgentOS-owned alarm — enough to reschedule it after a reboot
 *  (AlarmManager alarms don't survive one on their own) and to know what to show once it
 *  actually rings. [requestCode] doubles as the real PendingIntent request code AND the
 *  AlarmRingingService/Activity's real identifier for "which alarm is this". [message]
 *  (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 5) is optional, real spoken text played back
 *  via Piper TTS when the alarm rings — distinct from [label], which is just the short display
 *  text on the ringing screen/notification and was never voice-settable before this. */
data class ScheduledAlarm(
    val requestCode: Int,
    val hour: Int,
    val minute: Int,
    val label: String,
    val triggerMillis: Long,
    val message: String? = null,
)

/**
 * Real `AlarmManager.setAlarmClock()` scheduling — AgentOS's own alarm, not a dispatch to the
 * stock Clock app (`SetAlarmExecutor` used to only do that; see AGENTOS_FEATURE_BACKLOG.md
 * 2026-08-24 for why: that app's Clock doesn't implement ACTION_DISMISS_ALARM at all, so a
 * ringing alarm could only ever be silenced by muting STREAM_ALARM, and there was no AgentOS
 * UI to dismiss/snooze from). `setAlarmClock()`, not `setExactAndAllowWhileIdle()`, is
 * deliberate: it's the AlarmManager API meant for user-visible alarm clocks, and it's exactly
 * what `AlarmManager.getNextAlarmClock()` reports — the real API `NextAlarmQueryExecutor`/
 * `HomeSummaryLoader` already read, so nothing downstream needs to change to see an
 * AgentOS-scheduled alarm as "the next alarm". It still needs a real exact-alarm permission
 * held, though — confirmed the hard way on real F34 hardware 2026-08-21: calling it without
 * `USE_EXACT_ALARM`/`SCHEDULE_EXACT_ALARM` granted throws a real `SecurityException`, contrary
 * to this project's original (incorrect) assumption that `setAlarmClock()` was exempt from
 * that gate entirely — see AndroidManifest.xml's own kdoc on those two permissions for how
 * that's handled.
 *
 * Persisted to a plain [android.content.SharedPreferences] (not Room — this is simple enough
 * key-value state, and needs to be readable from [BootRescheduleReceiver] before the rest of
 * the app, including the Room DB, has necessarily initialized) so a reboot can reschedule every
 * still-pending alarm; AlarmManager itself forgets everything across a reboot.
 */
object AlarmScheduler {
    private const val PREFS_NAME = "agentos_alarms"
    private const val KEY_NEXT_REQUEST_CODE = "next_request_code"

    /** Real next occurrence of [hour]:[minute] — today if that time hasn't passed yet, else
     *  tomorrow, the same "next occurrence of a clock time" semantics the stock Clock app's
     *  own ACTION_SET_ALARM used to give us for free. Returns the real [ScheduledAlarm] that
     *  was actually registered with AlarmManager. */
    fun schedule(context: Context, hour: Int, minute: Int, label: String, message: String? = null, owner: String? = null): ScheduledAlarm {
        val appContext = context.applicationContext
        val triggerMillis = nextTriggerMillis(hour, minute)
        val requestCode = nextRequestCode(appContext)
        val alarm = ScheduledAlarm(requestCode, hour, minute, label, triggerMillis, message)

        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val operationIntent = PendingIntent.getBroadcast(
            appContext, requestCode,
            Intent(appContext, AlarmRingReceiver::class.java).apply {
                putExtra(AlarmRingReceiver.EXTRA_REQUEST_CODE, requestCode)
                putExtra(AlarmRingReceiver.EXTRA_LABEL, label)
                putExtra(AlarmRingReceiver.EXTRA_MESSAGE, message)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // No real "edit this alarm" screen exists (unlike the Clock app) — this just opens
        // AgentOS itself when the user taps the system's own next-alarm affordance, an honest
        // simplification, not a regression (editing was never a real capability either way).
        val showIntent = PendingIntent.getActivity(
            appContext, requestCode,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerMillis, showIntent), operationIntent)

        AlarmStore.save(appContext, alarm)
        owner?.let { AlarmStore.setOwner(appContext, requestCode, it) }
        return alarm
    }

    /** Cancels the real AlarmManager registration and forgets the persisted entry — used by
     *  both [AlarmRingingService]'s dismiss() (the alarm rang, then was dismissed) and could be
     *  called before it ever rings too (not currently exposed as its own voice tool — see
     *  AGENTOS_FEATURE_BACKLOG.md for that scope decision). */
    /**
     * A dose alarm finished (dismissed). Medication alarms used to be one-shot like any other —
     * dismissing cancelled them, so a "daily" medicine reminder rang exactly once (found
     * 2026-11-06). They now re-arm for the next dose: [AlarmStore.intervalDays] after the day it
     * was due, at its own time (snoozes don't drift it). The schedule's end is still enforced by
     * MedicationScheduleSweep, which cancels its alarms once it expires. Returns true if re-armed.
     */
    fun finishDose(context: Context, requestCode: Int): Boolean {
        val appContext = context.applicationContext
        if (AlarmStore.owner(appContext, requestCode) != AlarmStore.OWNER_MEDICATION) return false
        val alarm = AlarmStore.all(appContext).firstOrNull { it.requestCode == requestCode } ?: return false
        if (alarm.hour !in 0..23 || alarm.minute !in 0..59) return false
        val next = com.agentos.core.health.MedicationTiming.nextDoseMillis(
            alarm.triggerMillis, alarm.hour, alarm.minute, AlarmStore.intervalDays(appContext, requestCode),
            System.currentTimeMillis(), java.time.ZoneId.systemDefault(),
        )
        reschedule(appContext, alarm, next)
        return true
    }

    fun cancel(context: Context, requestCode: Int) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val operationIntent = PendingIntent.getBroadcast(
            appContext, requestCode,
            Intent(appContext, AlarmRingReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.cancel(operationIntent)
        AlarmStore.remove(appContext, requestCode)
    }

    /** Re-registers [requestCode] [minutes] from now, same real path [schedule] uses — the
     *  Snooze button's real action. Reuses the same requestCode (and PendingIntent identity),
     *  not a new one, so the persisted entry is updated in place rather than leaking a second
     *  row for what's still logically the same alarm. */
    fun snooze(context: Context, requestCode: Int, label: String, minutes: Int, message: String? = null): ScheduledAlarm {
        val appContext = context.applicationContext
        val triggerMillis = System.currentTimeMillis() + minutes * 60_000L
        val alarm = ScheduledAlarm(requestCode, -1, -1, label, triggerMillis, message)

        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val operationIntent = PendingIntent.getBroadcast(
            appContext, requestCode,
            Intent(appContext, AlarmRingReceiver::class.java).apply {
                putExtra(AlarmRingReceiver.EXTRA_REQUEST_CODE, requestCode)
                putExtra(AlarmRingReceiver.EXTRA_LABEL, label)
                putExtra(AlarmRingReceiver.EXTRA_MESSAGE, message)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val showIntent = PendingIntent.getActivity(
            appContext, requestCode,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerMillis, showIntent), operationIntent)
        AlarmStore.save(appContext, alarm)
        return alarm
    }

    /** All still-pending alarms, for [BootRescheduleReceiver] to re-register with a fresh
     *  AlarmManager after a reboot wiped its own state. */
    fun allPending(context: Context): List<ScheduledAlarm> = AlarmStore.all(context.applicationContext)

    /** Re-arms an already-persisted [alarm] with the exact same requestCode after a reboot —
     *  unlike [schedule]/[snooze], doesn't allocate a new requestCode or persist a new entry,
     *  just refreshes the real AlarmManager registration [BootRescheduleReceiver] needs after
     *  it wiped everything. [triggerMillis], when the caller has already recomputed a fresher
     *  one (a real clock-time alarm that's now due tomorrow instead of whenever it was set
     *  for), defaults to the alarm's own stored value otherwise (an in-progress snooze, whose
     *  ad-hoc time has no "next occurrence" to recompute). */
    fun reschedule(context: Context, alarm: ScheduledAlarm, triggerMillis: Long = alarm.triggerMillis) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val operationIntent = PendingIntent.getBroadcast(
            appContext, alarm.requestCode,
            Intent(appContext, AlarmRingReceiver::class.java).apply {
                putExtra(AlarmRingReceiver.EXTRA_REQUEST_CODE, alarm.requestCode)
                putExtra(AlarmRingReceiver.EXTRA_LABEL, alarm.label)
                putExtra(AlarmRingReceiver.EXTRA_MESSAGE, alarm.message)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val showIntent = PendingIntent.getActivity(
            appContext, alarm.requestCode,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerMillis, showIntent), operationIntent)
        AlarmStore.save(appContext, alarm.copy(triggerMillis = triggerMillis))
    }

    /** Exposed (not private) for [BootRescheduleReceiver] to recompute a past-due real
     *  clock-time alarm's next occurrence after a reboot. */
    internal fun nextTriggerMillis(hour: Int, minute: Int): Long {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (!target.after(now)) target.add(Calendar.DAY_OF_YEAR, 1)
        return target.timeInMillis
    }

    private fun nextRequestCode(appContext: Context): Int {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val next = prefs.getInt(KEY_NEXT_REQUEST_CODE, 1)
        prefs.edit().putInt(KEY_NEXT_REQUEST_CODE, next + 1).apply()
        return next
    }
}
