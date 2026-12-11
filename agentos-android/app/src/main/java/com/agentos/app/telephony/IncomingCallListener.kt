package com.agentos.app.telephony

import android.app.role.RoleManager
import android.content.Context
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import android.util.Log
import com.agentos.app.native.executors.ContactsLookup
import com.agentos.app.proactive.ContactContextBriefing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val TAG = "IncomingCallListener"

/**
 * Real inbound-call event source. Deliberately still uses the deprecated
 * `PhoneStateListener.LISTEN_CALL_STATE` (still present, still functional, not scheduled for
 * removal) rather than API 31's `TelephonyCallback.CallStateListener` — that replacement
 * dropped the incoming-number parameter from its callback entirely for privacy reasons;
 * getting it back needs either a `CallScreeningService` (a real telecom-role integration,
 * `RoleManager.ROLE_CALL_SCREENING`, a much larger undertaking) or polling `CallLog` after the
 * fact (unreliable timing — the log only records a call once it ends, not while ringing).
 * `PhoneStateListener` still reports it directly, gated on holding `READ_CALL_LOG` in addition
 * to `READ_PHONE_STATE` (post-Android 10 behavior for apps that aren't the default dialer) —
 * both Device-Owner silently granted alongside the rest, see `MainActivity`. Revisit if this
 * ever needs to become a real default-dialer/call-screening integration.
 *
 * Not a foreground Service like SensorFusionService/JamendoPlaybackService — those specific
 * capabilities (location, media playback) have an OS-enforced foreground-service-type
 * requirement; a plain listener registration doesn't, and AgentOS's own MainActivity is
 * already the always-alive kiosk surface (Device Owner + lock-task) this depends on staying
 * registered.
 */
object IncomingCallListener {
    @Volatile private var listener: PhoneStateListener? = null
    // onCallStateChanged is a synchronous system callback — the local spam-list check
    // (SpamListStore.isBlocked, a Room read) is suspend, so it needs a scope to run in. A
    // dedicated scope, not GlobalScope, so it's at least traceable to this object if it ever
    // needs cancelling — nothing currently cancels it, same lifetime as the listener itself.
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun start(appContext: Context) {
        if (listener != null) return // already registered
        val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        if (telephonyManager == null) {
            Log.w(TAG, "No TelephonyManager on this device — skipping incoming-call listening")
            return
        }
        val newListener = object : PhoneStateListener() {
            // Tracks the number currently ringing across callbacks, separately from
            // CurrentRingingCall.number (which ResolveRingingNumberExecutor reads live) — needed
            // here specifically to tell a RINGING->IDLE transition (never answered — a genuine
            // miss) apart from RINGING->OFFHOOK (answered), which the old single "not RINGING"
            // branch below couldn't distinguish.
            private var trackedRingingNumber: String? = null

            @Deprecated("Deprecated in Java", ReplaceWith("super.onCallStateChanged(state, phoneNumber)"))
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — once AgentOS holds
                // RoleManager.ROLE_DIALER, com.agentos.app.telephony.incall.AgentOsInCallService's
                // own Call.Callback becomes the authoritative source for this exact bookkeeping
                // (CurrentRingingCall/IncomingEventBus.emit(IncomingEvent.Call)/
                // MissedCallAutoResponder) — it sees richer, race-free state (HOLDING, a genuine
                // DISCONNECTED vs never-connected) than this deprecated PhoneStateListener ever
                // could. Short-circuiting entirely here (not just the emit) avoids double-firing
                // both paths for the same real event; this remains the only signal when the role
                // isn't held (never granted, or revoked — RoleManager gives no durable guarantee).
                if (isDialerRoleHeld(appContext)) return
                when (state) {
                    TelephonyManager.CALL_STATE_RINGING -> {
                        if (phoneNumber.isNullOrBlank()) return
                        CurrentRingingCall.number = phoneNumber
                        CurrentRingingCall.agentHandledThisRing = false
                        trackedRingingNumber = phoneNumber
                        val name = runCatching { ContactsLookup.queryByNumber(appContext, phoneNumber) }.getOrNull() ?: phoneNumber
                        // Local-list check only (no network lookup here) — this fires from a
                        // real system callback at ringing time, and a network round-trip has no
                        // place adding latency to that; on-demand caller_id_lookup covers the
                        // carrier/line-type enrichment separately. This flag is now a fallback,
                        // not the primary defense: when AgentOS holds
                        // android.app.role.CALL_SCREENING, AgentOsCallScreeningService rejects a
                        // known-spam number before it ever reaches RINGING, so this branch only
                        // fires for spam numbers when that role isn't held (or a screening/
                        // ringing race).
                        scope.launch {
                            val isSpam = runCatching { SpamListStore.isBlocked(appContext, phoneNumber) }.getOrDefault(false)
                            val displayName = if (isSpam) "⚠ Possible spam: $name" else name
                            Log.i(TAG, "Incoming call from $displayName ($phoneNumber)")
                            IncomingEventBus.emit(IncomingEvent.Call(displayName, phoneNumber))
                            // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 3 — skipped for a
                            // flagged-spam number; a memory briefing about a spam caller isn't
                            // useful and this scope is already doing real work at ringing time.
                            if (!isSpam) ContactContextBriefing.onIncomingCall(appContext, name, phoneNumber)
                        }
                    }
                    TelephonyManager.CALL_STATE_OFFHOOK -> {
                        // Answered — whether by AnswerCallExecutor or (no dialer UI exists on
                        // this kiosk device, but in principle) any other means. Not a miss either
                        // way, so nothing further to track for it.
                        CurrentRingingCall.number = null
                        trackedRingingNumber = null
                    }
                    TelephonyManager.CALL_STATE_IDLE -> {
                        val missedNumber = trackedRingingNumber
                        val handledByAgent = CurrentRingingCall.agentHandledThisRing
                        CurrentRingingCall.number = null
                        trackedRingingNumber = null
                        // A tracked ring that ended in IDLE (never reached OFFHOOK) without
                        // AgentOS's own reject_call/answer_call having acted on it is a genuine
                        // miss — see MissedCallAutoResponder / CurrentRingingCall's kdoc for why
                        // an explicit reject_call (bare or with decline_call_with_message's own
                        // message) is deliberately excluded here.
                        if (missedNumber != null && !handledByAgent) {
                            MissedCallAutoResponder.onMissedCall(appContext, missedNumber)
                        }
                    }
                }
            }
        }
        try {
            @Suppress("DEPRECATION")
            telephonyManager.listen(newListener, PhoneStateListener.LISTEN_CALL_STATE)
            listener = newListener
        } catch (e: SecurityException) {
            // READ_PHONE_STATE missing (silent-grant failed, or not Device Owner) — same
            // "log clearly, don't crash, no runtime-prompt flow yet" pattern MainActivity's
            // SensorFusionService start uses.
            Log.w(TAG, "Skipping incoming-call listening — READ_PHONE_STATE not granted", e)
        }
    }

    fun stop(appContext: Context) {
        val current = listener ?: return
        val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        @Suppress("DEPRECATION")
        telephonyManager?.listen(current, PhoneStateListener.LISTEN_NONE)
        listener = null
    }

    /** API 29+ only — `RoleManager` doesn't exist below that, so this is unconditionally false
     *  pre-Q, same as `ROLE_DIALER` simply not being requestable there (see
     *  `MainActivity.requestDefaultDialerRoleOnCurrentInstance`'s own kdoc). */
    private fun isDialerRoleHeld(appContext: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return false
        val roleManager = appContext.getSystemService(RoleManager::class.java) ?: return false
        return roleManager.isRoleHeld(RoleManager.ROLE_DIALER)
    }
}
