package com.agentos.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Fires when a real [AlarmScheduler]-scheduled alarm's trigger time arrives — starts
 *  [AlarmRingingService], which owns everything from here (sound, vibration, the real
 *  full-screen ringing UI). Not exported (manifest), so only AlarmManager itself can deliver
 *  this. */
class AlarmRingReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_REQUEST_CODE = "request_code"
        const val EXTRA_LABEL = "label"
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 5 — optional, real spoken text, null for
        // every alarm set before this feature existed.
        const val EXTRA_MESSAGE = "message"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val requestCode = intent.getIntExtra(EXTRA_REQUEST_CODE, -1)
        if (requestCode == -1) return
        val label = intent.getStringExtra(EXTRA_LABEL) ?: "AgentOS alarm"
        val message = intent.getStringExtra(EXTRA_MESSAGE)
        val serviceIntent = Intent(context, AlarmRingingService::class.java).apply {
            putExtra(AlarmRingingService.EXTRA_REQUEST_CODE, requestCode)
            putExtra(AlarmRingingService.EXTRA_LABEL, label)
            putExtra(AlarmRingingService.EXTRA_MESSAGE, message)
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}
