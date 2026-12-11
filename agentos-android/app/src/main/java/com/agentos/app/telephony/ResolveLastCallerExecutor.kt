package com.agentos.app.telephony

import android.Manifest
import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Resolves "them"/"that call" in callback_last_call into the most recent call-log entry's
 * number, via CallLogLookup — the same "internal plumbing, not a user-facing gate" role
 * ResolveRingingNumberExecutor plays for decline_call_with_message, just reading history
 * instead of live ringing state. Fails (not a graceful empty result) with an empty call log:
 * callback_last_call's whole point is calling back a *specific* number — silently calling no
 * one, or the wrong one, would be a real, silent wrong-behavior, same reasoning
 * ResolveRingingNumberExecutor documents for its own failure-not-no-op choice.
 */
class ResolveLastCallerExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.RESOLVE_LAST_CALLER,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.READ_CALL_LOG),
    ) {
        val number = CallLogLookup.recent(appContext, filter = "all", limit = 1).firstOrNull()?.number
            ?: error("no calls in the call log")
        mapOf("number" to number.asParam())
    }
}
