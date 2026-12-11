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
 * Resolves "that"/"the last text" in reply_to_last_message into the most recent inbound SMS's
 * sender address, via SmsLogLookup — the same "internal plumbing, not a user-facing gate" role
 * ResolveLastCallerExecutor plays for callback_last_call, just reading the SMS provider instead
 * of the call log. Fails (not a graceful empty result) with an empty inbox: reply_to_last_
 * message's whole point is replying to a *specific* sender — silently sending to no one, or the
 * wrong one, would be a real, silent wrong-behavior, same reasoning ResolveLastCallerExecutor
 * documents for its own failure-not-no-op choice.
 */
class ResolveLastMessageSenderExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.RESOLVE_LAST_MESSAGE_SENDER,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.READ_SMS),
    ) {
        val address = SmsLogLookup.recent(appContext, filter = "all", limit = 1).firstOrNull()?.address
            ?: error("no messages in the inbox")
        mapOf("number" to address.asParam())
    }
}
