package com.agentos.app.native.executors

import android.os.SystemClock
import com.agentos.app.native.ToolExecutor
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * The other passively-collected `AgentContext` fields, distinct from
 * FitnessInsightsExecutor's steps/activity: battery level, network online/offline,
 * and deviceInPocket (proximity). All already populated at 1Hz by
 * SensorFusionService — this is a pure read of the live snapshot, same pattern as
 * GetLocationExecutor/FitnessInsightsExecutor. No permissions, no system service
 * calls, no Room access — nothing here requires anything beyond the `context`
 * parameter already passed to every executor.
 */
class DeviceStatusQueryExecutor : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult {
        val start = SystemClock.elapsedRealtime()
        return ToolResult(
            toolName = ToolNames.DEVICE_STATUS_QUERY,
            success = true,
            output = mapOf(
                "batteryLevel" to context.batteryLevel.asParam(),
                "networkState" to context.networkState.name.asParam(),
                "deviceInPocket" to context.deviceInPocket.asParam(),
            ),
            latencyMs = SystemClock.elapsedRealtime() - start,
        )
    }
}
