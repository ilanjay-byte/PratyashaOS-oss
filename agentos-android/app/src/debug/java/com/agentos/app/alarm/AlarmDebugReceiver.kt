package com.agentos.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Debug-only: make an existing alarm ring soon, and dismiss the ringing one — for checking that a
 * medicine dose re-arms for its next dose after dismissal.
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.alarm.debug.RING_SOON --ei requestCode 46 --ei seconds 20
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.alarm.debug.DISMISS
 */
class AlarmDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            "com.agentos.app.alarm.debug.RING_SOON" -> {
                val code = intent.getIntExtra("requestCode", -1)
                val alarm = AlarmStore.all(app).firstOrNull { it.requestCode == code } ?: run { Log.w(TAG, "no alarm $code"); return }
                val at = System.currentTimeMillis() + intent.getIntExtra("seconds", 20) * 1000L
                AlarmScheduler.reschedule(app, alarm, at)
                Log.i(TAG, "alarm $code will ring at $at")
            }
            "com.agentos.app.alarm.debug.DISMISS" -> {
                Log.i(TAG, "dismiss -> ${AlarmRingingService.dismiss()}; pending=${AlarmStore.all(app).map { "${it.requestCode}@${it.triggerMillis}" }}")
            }
        }
    }

    private companion object { const val TAG = "AlarmDebug" }
}
