package com.agentos.app.telephony

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/** Flips [UnknownCallerPolicy]'s persisted toggle on — a local SharedPreferences write, no
 *  permission needed. [AgentOsCallScreeningService] reads it on the very next incoming call;
 *  nothing already ringing is affected retroactively. */
class SilenceUnknownCallersExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SILENCE_UNKNOWN_CALLERS, appContext) {
            UnknownCallerPolicy.setSilencingUnknownCallers(appContext, true)
            mapOf("silencingUnknownCallers" to true.asParam())
        }
}

class StopSilencingUnknownCallersExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.STOP_SILENCING_UNKNOWN_CALLERS, appContext) {
            UnknownCallerPolicy.setSilencingUnknownCallers(appContext, false)
            mapOf("silencingUnknownCallers" to false.asParam())
        }
}
