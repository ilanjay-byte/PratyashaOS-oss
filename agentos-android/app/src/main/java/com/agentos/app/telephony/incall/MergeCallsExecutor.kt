package com.agentos.app.telephony.incall

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult

/** `Call.conference()` on [InCallState]'s two live calls — see [CallControlActions.mergeCalls]'s
 *  own kdoc. Genuinely hard to real-hardware-verify: needs two simultaneous real calls (a second
 *  phone calling in while a first call is already active), not a single-call scenario like every
 *  other telephony executor in this app. */
class MergeCallsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.MERGE_CALLS, appContext) {
            if (!CallControlActions.mergeCalls()) error("need two active calls to merge")
            emptyMap()
        }
}
