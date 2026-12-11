package com.agentos.app.proactive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The real `AlarmManager.setExactAndAllowWhileIdle` target [ScheduledIntentScheduler.schedule]
 * registers. `onReceive` must return quickly and Room's DAO is suspend, so this uses `goAsync()`
 * (the standard BroadcastReceiver pattern for exactly this) rather than blocking or racing the
 * process getting torn down mid-write.
 */
class ScheduledIntentFireReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_ID = "id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ScheduledIntentScheduler.markFired(appContext, id)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
