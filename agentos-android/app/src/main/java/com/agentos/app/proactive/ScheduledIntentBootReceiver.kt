package com.agentos.app.proactive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * AlarmManager forgets every registered alarm across a reboot (the same real platform fact
 * [com.agentos.app.alarm.BootRescheduleReceiver] already handles for the separate alarm-clock
 * table) — this is that same reboot-survival guarantee for [ScheduledIntentEntity][
 * com.agentos.app.data.ScheduledIntentEntity] rows, verified directly on the F34 (reboot, not
 * assumed), per AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0's own gate.
 */
class ScheduledIntentBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ScheduledIntentScheduler.reregisterAllPending(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
