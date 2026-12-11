package com.agentos.app.telephony

import android.Manifest
import android.content.Context
import android.os.Build
import android.telecom.Call
import android.telecom.TelecomManager
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.app.telephony.incall.InCallState
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult

/**
 * TelecomManager.endCall() — ends the current call. While a call is ringing (the case this
 * tool is for), that's a decline rather than hanging up an active one; endCall() itself makes
 * no such distinction — whatever call is foreground, ringing or already answered, is what it
 * ends. "Reject/decline the call" and "hang up" both reach this same real API.
 *
 * Same ANSWER_PHONE_CALLS permission as AnswerCallExecutor covers this too — see its kdoc.
 * `endCall()` itself is API 28+; this app's minSdk is 26 (build.gradle.kts), so it's guarded
 * rather than assumed available (the real F34 is API 36, well past this, but minSdk callers
 * on 26/27 would otherwise hit a real NoSuchMethodError, not a graceful failure).
 *
 * `endCall()` returns false if there was nothing to end (already hung up, or an emergency call
 * it refuses to touch) — surfaced as a real failure, not silently swallowed like
 * AnswerCallExecutor's no-op case, since "declined" vs "nothing to decline" is a meaningful
 * difference worth showing the user here.
 *
 * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — same [InCallState]-first, `TelecomManager`-
 * fallback shape [AnswerCallExecutor] uses, for the same "answer/end *this* one, not that one"
 * reason once a second (waiting) call can exist. `Call.reject()`/`Call.disconnect()` are
 * fire-and-forget (no boolean to check) — a live [InCallState] call reference is itself the
 * success signal here, same "found something real to act on" reasoning
 * [AnswerCallExecutor]'s own branch uses.
 */
class RejectCallExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.REJECT_CALL,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.ANSWER_PHONE_CALLS),
    ) {
        // Set before acting, not after — IncomingCallListener's RINGING->IDLE transition (or,
        // once the Dialer role is held, AgentOsInCallService's own equivalent handling) can fire
        // essentially immediately once the call ends, and needs this flag already in place to
        // correctly skip MissedCallAutoResponder for a call AgentOS itself just declined. See
        // CurrentRingingCall's kdoc.
        CurrentRingingCall.agentHandledThisRing = true
        val call = InCallState.primaryCall
        if (call != null) {
            if (call.state == Call.STATE_RINGING) call.reject(false, null) else call.disconnect()
        } else {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                error("endCall() needs Android 9 (API 28)+, this device is API ${Build.VERSION.SDK_INT}")
            }
            val telecomManager = appContext.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            if (!telecomManager.endCall()) {
                error("no call to end")
            }
        }
        emptyMap()
    }
}
