package com.agentos.app.telephony

import android.Manifest
import android.content.Context
import android.telecom.Call
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.app.telephony.incall.InCallState
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult

/**
 * TelecomManager.acceptRingingCall() — answers whatever call is currently ringing. No target
 * parameter: there's exactly one call this can mean.
 *
 * Needs ANSWER_PHONE_CALLS (API 26+) — a normal dangerous runtime permission, unlike
 * AgentOsCallScreeningService's CALL_SCREENING role. It doesn't need the default-Dialer role
 * or any adb-only grant; it's silently granted the same way CALL_PHONE/WRITE_CONTACTS/etc.
 * are — see MainActivity.grantIncomingEventPermissionsSilently. Confirmed against multiple
 * independent sources (official permission docs + AOSP method signatures across several
 * mirrors), not assumed, since the primary AOSP source this project could reach directly
 * turned out to be a stale pre-API-26 snapshot where these methods were still @SystemApi/
 * hidden — that older shape is NOT what ships on the F34 (API 36) or any device back to
 * Android 8.0.
 *
 * If nothing is actually ringing, acceptRingingCall() is a documented no-op — this still
 * reports success (a "answer the call" said a beat too early/late by a fraction of a second
 * isn't a real failure worth surfacing).
 *
 * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — once AgentOS holds the default-Dialer role,
 * [InCallState] has a live [Call] reference; `call.answer()` is used instead of the blind
 * [TelecomManager] call in that case — the only way to correctly say "answer *this* one, not
 * that one" once a second (waiting) call can exist, an ambiguity `TelecomManager.
 * acceptRingingCall()` has no way to resolve. Falls back to the original `TelecomManager` path
 * when the role isn't held (or [InCallState] hasn't been populated yet).
 */
class AnswerCallExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.ANSWER_CALL,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.ANSWER_PHONE_CALLS),
    ) {
        // Set before acting — see RejectCallExecutor's identical line / CurrentRingingCall's
        // kdoc. An answered call was never missed either way, but this keeps both tools
        // consistent about when the flag gets set relative to the real telecom call.
        CurrentRingingCall.agentHandledThisRing = true
        val ringingCall = InCallState.primaryCall?.takeIf { it.state == Call.STATE_RINGING }
        if (ringingCall != null) {
            ringingCall.answer(VideoProfile.STATE_AUDIO_ONLY)
        } else {
            val telecomManager = appContext.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            telecomManager.acceptRingingCall()
        }
        emptyMap()
    }
}
