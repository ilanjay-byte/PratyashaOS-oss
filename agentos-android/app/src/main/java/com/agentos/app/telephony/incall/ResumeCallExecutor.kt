package com.agentos.app.telephony.incall

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult

/** `Call.unhold()` on [InCallState]'s live call — see [HoldCallExecutor]'s own kdoc for the
 *  matching "real failure, not a no-op" reasoning. */
class ResumeCallExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.RESUME_CALL, appContext) {
            if (!CallControlActions.resumeCall()) error("no held call to resume")
            emptyMap()
        }
}
