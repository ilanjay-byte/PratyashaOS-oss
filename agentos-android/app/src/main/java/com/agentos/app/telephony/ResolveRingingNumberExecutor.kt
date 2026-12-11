package com.agentos.app.telephony

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Reads [CurrentRingingCall] — no permission needed, it's an in-process read, not a system
 * query. Fails (not a graceful empty result) when nothing is currently ringing: unlike
 * AnswerCallExecutor/RejectCallExecutor, whose underlying TelecomManager calls are themselves
 * documented no-ops with nothing ringing, decline_call_with_message's whole point is texting a
 * *specific* caller — silently sending to no one (or a stale number) would be a real, silent
 * wrong-behavior, not a harmless no-op.
 */
class ResolveRingingNumberExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.RESOLVE_RINGING_NUMBER, appContext) {
        val number = CurrentRingingCall.number ?: error("no call currently ringing")
        mapOf("number" to number.asParam())
    }
}
