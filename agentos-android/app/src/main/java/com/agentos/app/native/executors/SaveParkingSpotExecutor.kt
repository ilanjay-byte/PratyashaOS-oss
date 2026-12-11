package com.agentos.app.native.executors

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.app.proactive.ParkingSpotStore
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 2 — the "Save this as your parking spot?" card's
 * approval action. A plain local write (see [ParkingSpotStore]), no Android permission needed —
 * "lat"/"lng" arrive already resolved from [com.agentos.app.proactive.ParkingSpotMemory]'s own
 * sensor-fusion location fix, not looked up again here.
 */
class SaveParkingSpotExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.SAVE_PARKING_SPOT, appContext) {
        val lat = (parameters["lat"] as? ParamValue.DoubleValue)?.value ?: error("missing 'lat' parameter")
        val lng = (parameters["lng"] as? ParamValue.DoubleValue)?.value ?: error("missing 'lng' parameter")
        ParkingSpotStore.save(appContext, lat, lng)
        mapOf("lat" to lat.asParam(), "lng" to lng.asParam())
    }
}
