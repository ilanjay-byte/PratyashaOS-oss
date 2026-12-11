package com.agentos.app.telephony

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.util.Log
import com.agentos.app.native.executors.ContactsLookup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val TAG = "AgentOsCallScreening"

/**
 * Real call-control half of "seek confirmation to reject spam calls" (#7) — closes the follow-up
 * BlockNumberExecutor/IncomingCallListener left open when this project could only *flag* a spam
 * caller in the notification card, not actually reject the call. Holding
 * `android.app.role.CALL_SCREENING` means the system calls [onScreenCall] for every incoming
 * call BEFORE it rings, which is the only point a call can genuinely be rejected —
 * [CallResponse.Builder.setDisallowCall] silently ends it, no ring, no dialer UI.
 *
 * The role has no Device Owner hook to grant it silently the way MainActivity grants runtime
 * permissions — `RoleManager` isn't a DPM-controlled surface, and self-granting needs the
 * system-signature `MANAGE_ROLE_HOLDERS` permission this app can't hold. It's granted once via
 * adb instead, the same "adb does what Device Owner provisioning can't" precedent Phase 1 set
 * for kiosk setup:
 *   adb shell cmd role add-role-holder android.app.role.CALL_SCREENING com.agentos.app
 * See DEVICE_OWNER_SETUP.md. Without the role held, this service is simply never invoked — the
 * system falls back to whatever the default dialer/call-screening app (or nothing) already does,
 * and IncomingCallListener's ringing-time flag remains the only signal, exactly today's behavior.
 *
 * `onScreenCall` must call [respondToCall] itself — there's no return-value contract — and the
 * platform allows some latency for it (SpamListStore.isBlocked/UnknownCallerPolicy reads are
 * single local Room/SharedPreferences reads, well under any real timeout), so doing the lookup
 * in a coroutine rather than blocking the callback thread is safe here.
 *
 * Also the enforcement point for [UnknownCallerPolicy] (Telephony Tier 1, 2026-09-01, "silence
 * unknown callers") — checked after the spam list, only when that toggle is on. Unlike a known
 * spam number (genuinely rejected — [reject]), an unknown-but-not-spam caller is silenced, not
 * terminated: [CallResponse.Builder.setSilenceCall] (API 31+) lets the call keep ringing/appear
 * normally in the dialer UI while suppressing the audible/vibration alert, the real gentler
 * primitive an earlier pass here assumed didn't exist. Falls back to the old hard-reject
 * behavior on API < 31 (this app's `minSdk` is 26) — a real, honest degradation, not a silent
 * behavior change on older devices.
 */
class AgentOsCallScreeningService : CallScreeningService() {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onScreenCall(callDetails: Call.Details) {
        val number = callDetails.handle?.schemeSpecificPart
        if (number.isNullOrBlank()) {
            respondToCall(callDetails, CallResponse.Builder().build()) // nothing to check — allow
            return
        }
        scope.launch {
            val isSpam = runCatching { SpamListStore.isBlocked(applicationContext, number) }.getOrDefault(false)
            if (isSpam) {
                Log.i(TAG, "Rejecting known-spam call from $number")
                val name = runCatching { ContactsLookup.queryByNumber(applicationContext, number) }.getOrNull() ?: number
                IncomingEventBus.emit(IncomingEvent.CallBlocked(name, number))
                respondToCall(callDetails, reject())
                return@launch
            }
            val silencingUnknown = UnknownCallerPolicy.isSilencingUnknownCallers(applicationContext)
            if (silencingUnknown) {
                val isContact = runCatching { ContactsLookup.queryByNumber(applicationContext, number) }.getOrNull() != null
                if (!isContact) {
                    Log.i(TAG, "Silencing unknown-number call from $number (silence-unknown-callers is on)")
                    IncomingEventBus.emit(IncomingEvent.UnknownCallSilenced(number))
                    respondToCall(callDetails, silence())
                    return@launch
                }
            }
            respondToCall(callDetails, CallResponse.Builder().build()) // allow — let it ring normally
        }
    }

    // The real, terminal reject — used only for known spam, which should be genuinely blocked,
    // not just silenced.
    private fun reject(): CallResponse = CallResponse.Builder()
        .setDisallowCall(true)
        .setRejectCall(true)
        .setSkipCallLog(false) // still auditable in the system call log as blocked
        .setSkipNotification(true) // the IncomingEventBus event just emitted is our own trace of it
        .build()

    // The gentler primitive for an unknown-but-not-spam caller: the call still rings/appears
    // normally (so it's not lost — the user can see it and answer if they want to), only the
    // audible/vibration alert is suppressed. setSilenceCall is API 31+; older devices fall back
    // to the same hard reject() used for spam, since there's genuinely no gentler primitive
    // available pre-S.
    private fun silence(): CallResponse =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            CallResponse.Builder().setSilenceCall(true).build()
        } else {
            reject()
        }
}
