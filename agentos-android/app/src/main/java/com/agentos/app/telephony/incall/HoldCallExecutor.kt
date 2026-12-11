package com.agentos.app.telephony.incall

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult

/** `Call.hold()` on [InCallState]'s live call — see [CallControlActions.holdCall]'s own kdoc.
 *  Reports real failure ("no active call to hold") if nothing is being tracked, unlike
 *  [com.agentos.app.telephony.AnswerCallExecutor]'s no-op tolerance — there's no live-call
 *  precondition for that tool the way there genuinely is here. */
class HoldCallExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.HOLD_CALL, appContext) {
            if (!CallControlActions.holdCall()) error("no active call to hold")
            emptyMap()
        }
}
