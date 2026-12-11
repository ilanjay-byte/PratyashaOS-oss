package com.agentos.app.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.agentos.app.native.executors.ContactsLookup
import com.agentos.app.proactive.ContactContextBriefing
import com.agentos.app.proactive.SubscriptionWatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val TAG = "IncomingSmsReceiver"

/**
 * Real inbound-SMS event source — manifest-registered so it fires even if AgentOS's process
 * isn't currently running (the system starts it briefly to deliver the broadcast), unlike
 * [IncomingCallListener] which needs a live registration. Needs `RECEIVE_SMS` (Device-Owner
 * silently granted, see `MainActivity.grantIncomingEventPermissions`).
 *
 * Deliberately does NOT go through `SendSmsExecutor`/the task-graph pipeline — this is a
 * passive "AgentOS noticed a real inbound message" surface (title/subtitle card + TTS, via
 * `AgentFlowController.receiveMessage`, which already existed for exactly this and had nothing
 * wired to it), not an agent-initiated action needing a safety gate.
 */
class IncomingSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        // A single SMS can arrive as multiple PDU parts (long messages) — same sender,
        // concatenate the bodies in order rather than surfacing only the first part.
        val sender = messages.first().originatingAddress ?: "Unknown"
        val body = messages.joinToString(separator = "") { it.messageBody ?: "" }

        // A quick, same-process ContentResolver query (Phase 3 measured ~30ms for the
        // equivalent forward lookup) — safe within onReceive's execution window without
        // needing goAsync().
        val name = runCatching { ContactsLookup.queryByNumber(context, sender) }.getOrNull() ?: sender

        Log.i(TAG, "SMS from $name ($sender), ${body.length} chars")
        IncomingEventBus.emit(IncomingEvent.Message(name, body))

        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 4 — a full-history re-scan is real I/O
        // (SCAN_LIMIT rows), unlike the single-row contact lookup above; goAsync() rather than
        // risking this receiver's execution window, same pattern the Phase 0 receivers use.
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                SubscriptionWatch.scanAfterNewMessage(appContext)
                // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 3.
                ContactContextBriefing.onIncomingMessage(appContext, name, sender)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
