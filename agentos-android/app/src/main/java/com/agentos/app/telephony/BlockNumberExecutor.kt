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
 * Adds a number to the local spam/block list (SpamListStore) — CONFIRM-gated ("with user
 * confirmation" per the product ask), no permission needed (local Room write only). This is the
 * *list membership* half of spam blocking; AgentOsCallScreeningService is the real call-control
 * half — it checks this same list at screening time (before a blocked number ever rings) and
 * actually rejects the call, once AgentOS holds `android.app.role.CALL_SCREENING` (see its kdoc
 * for the one-time adb grant). IncomingCallListener's ringing-time flag remains a fallback for
 * whenever that role isn't held.
 */
class BlockNumberExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.BLOCK_NUMBER, appContext) {
        val number = (parameters["number"] as? ParamValue.StringValue)?.value
            ?: error("missing 'number' parameter")
        SpamListStore.block(appContext, number)
        mapOf("number" to number.asParam())
    }
}
