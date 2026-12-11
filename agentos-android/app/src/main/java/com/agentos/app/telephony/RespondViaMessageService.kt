package com.agentos.app.telephony

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.SmsManager
import android.util.Log

private const val TAG = "RespondViaMessageService"

/**
 * AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — the last of the 4 manifest components Android
 * requires for default-SMS-app eligibility. `ACTION_RESPOND_VIA_MESSAGE` is how the *system*
 * phone UI's own "decline with message" quick-reply reaches whichever app holds the default-SMS
 * role — a different real trigger from this app's own `decline_call_with_message` task graph
 * (that one runs when *AgentOS's own* `RejectCallExecutor` handles a ringing call; this one runs
 * when Android's stock in-call UI handles it instead and needs an SMS app to actually send the
 * text). The request's data URI (`sms:`/`smsto:`/`mms:`/`mmsto:`) carries the recipient as its
 * scheme-specific part; `Intent.EXTRA_TEXT` carries the canned reply text the system itself
 * composed. Fire-and-forget — no delivery-report round trip like [com.agentos.app.native.
 * executors.SendSmsExecutor]'s own `sendAndAwaitResult`, since nothing here is waiting on the
 * result the way a CONFIRM-gated agent turn would.
 */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val number = intent?.data?.schemeSpecificPart
        val message = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (number.isNullOrBlank() || message.isNullOrBlank()) {
            Log.w(TAG, "missing number or message, nothing to send (number=$number)")
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                SmsManager.getDefault().sendTextMessage(number, null, message, null, null)
            }.onFailure { Log.e(TAG, "quick-reply send failed", it) }
                .onSuccess { Log.i(TAG, "quick-reply sent to $number") }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
