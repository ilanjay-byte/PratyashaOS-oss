package com.agentos.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.agentos.app.proactive.MedicationScheduleSweep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * AlarmManager forgets every registered alarm across a reboot — a real platform behavior, not
 * something AgentOS can opt out of — so every still-pending [ScheduledAlarm] persisted by
 * [AlarmScheduler] needs a fresh `setAlarmClock()` call once the device comes back up (see
 * [AlarmScheduler.reschedule]). A real clock-time alarm (hour/minute both real, 0-23/0-59)
 * whose stored `triggerMillis` already passed while the device was off is re-armed for its next
 * real occurrence, not fired immediately on boot; an in-progress snooze (hour/minute == -1, see
 * [AlarmScheduler.snooze]) is the one exception — its exact `triggerMillis` stands even if
 * already past-due, since there's no "next occurrence" of an ad-hoc snooze time to recompute,
 * and it rings essentially immediately, the same honest outcome a real snooze that was about to
 * fire right as the device rebooted would have anyway.
 */
class BootRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val appContext = context.applicationContext
        // Drop orphaned medication reminders first so they aren't re-armed (needs Room, hence
        // goAsync + a coroutine; the re-arm loop itself is unchanged).
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching { MedicationScheduleSweep.sweepOrphanedAlarms(appContext) }
                rescheduleAll(appContext)
            } finally {
                pending.finish()
            }
        }
    }

    private fun rescheduleAll(appContext: Context) {
        for (alarm in AlarmScheduler.allPending(appContext)) {
            val isRealClockTime = alarm.hour in 0..23 && alarm.minute in 0..59
            val now = System.currentTimeMillis()
            val medication = AlarmStore.owner(appContext, alarm.requestCode) == AlarmStore.OWNER_MEDICATION
            val triggerMillis = if (isRealClockTime && alarm.triggerMillis <= now && medication) {
                // Missed while off: the next dose on its own every-N-days rhythm, not "tomorrow".
                com.agentos.core.health.MedicationTiming.nextDoseMillis(
                    alarm.triggerMillis, alarm.hour, alarm.minute, AlarmStore.intervalDays(appContext, alarm.requestCode),
                    now, java.time.ZoneId.systemDefault(),
                )
            } else if (isRealClockTime && alarm.triggerMillis <= now) {
                AlarmScheduler.nextTriggerMillis(alarm.hour, alarm.minute)
            } else {
                alarm.triggerMillis
            }
            AlarmScheduler.reschedule(appContext, alarm, triggerMillis)
        }
    }
}
