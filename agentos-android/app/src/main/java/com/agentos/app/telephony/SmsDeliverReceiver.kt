package com.agentos.app.telephony

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log

private const val TAG = "SmsDeliverReceiver"

/**
 * AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — one of the 4 manifest components Android
 * requires before it will even offer AgentOS as a candidate default SMS app (see
 * `AndroidManifest.xml`'s own note on the full set). `SMS_DELIVER_ACTION` — unlike
 * [IncomingSmsReceiver]'s `SMS_RECEIVED_ACTION`, which fires for every app holding `READ_SMS`
 * regardless of role — is delivered *only* to the current default SMS app, which the OS trusts
 * to actually persist the message: nothing else writes it to `content://sms` once a default app
 * exists.
 *
 * Deliberately does only that one job. [IncomingSmsReceiver] keeps its own existing
 * notify/TTS/`ContactContextBriefing`/`SubscriptionWatch` responsibilities entirely — both
 * receivers fire for the same real incoming message once AgentOS holds the role (Android
 * broadcasts `SMS_RECEIVED_ACTION` regardless), and duplicating that reactive logic here too
 * would double-fire it. This receiver's only contract is "the message now genuinely exists in
 * the real inbox", nothing else.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val sender = messages.first().originatingAddress ?: return
        // A single SMS can arrive as multiple PDU parts (long messages) — same concatenation
        // IncomingSmsReceiver already does for the notify/TTS side.
        val body = messages.joinToString(separator = "") { it.messageBody ?: "" }
        val timestampMillis = messages.first().timestampMillis

        val appContext = context.applicationContext
        val threadId = runCatching {
            Telephony.Threads.getOrCreateThreadId(appContext, setOf(sender))
        }.getOrDefault(0L)

        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, sender)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, timestampMillis)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
            if (threadId != 0L) put(Telephony.Sms.THREAD_ID, threadId)
        }
        val inserted = runCatching { appContext.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values) }.getOrNull()
        Log.i(TAG, "persisted inbound SMS from $sender: ${if (inserted != null) "ok ($inserted)" else "FAILED"}")
    }
}
