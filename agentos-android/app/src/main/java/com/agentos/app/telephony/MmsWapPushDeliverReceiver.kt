package com.agentos.app.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

private const val TAG = "MmsWapPushDeliverReceiver"

/**
 * AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — required for default-SMS-app eligibility (one of
 * the 4 manifest components Android checks for), not a real MMS feature. `WAP_PUSH_DELIVER`
 * (MMS) is delivered only to the current default SMS app, same "the OS trusts us to handle it"
 * contract [SmsDeliverReceiver] has for plain SMS — but this deliberately does *not* parse or
 * store real MMS content: this codebase's own backlog already scopes MMS/attachments as
 * "out of scope / carrier-dependent" (`AGENTOS_FEATURE_BACKLOG.md`'s Messaging section), and
 * real WAP-push MIME multipart decoding is a genuinely separate, larger feature, not something
 * to half-build as a side effect of this role. An incoming MMS is acknowledged (logged, not
 * silently dropped) but its content is never surfaced anywhere in the app.
 */
class MmsWapPushDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.i(TAG, "MMS (WAP push) received — acknowledged, content intentionally not parsed (out of scope, see AGENTOS_FEATURE_BACKLOG.md)")
    }
}
