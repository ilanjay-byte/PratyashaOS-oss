package com.agentos.app.proactive

import android.content.Context
import com.agentos.core.model.Domain
import com.agentos.core.model.LocationContext
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 2 — proposes saving [location] as the user's
 * parking spot, called by [com.agentos.app.native.sensor.SensorFusionService] once it's
 * confident a real IN_VEHICLE -> STATIONARY transition just happened (see that class's own
 * `handleParkingSpotTransition`, including the dwell-time debounce a raw one-tick transition
 * isn't enough to trust — a car briefly reading as "stationary" at a red light is a real,
 * expected false trigger otherwise).
 */
object ParkingSpotMemory {
    const val CATEGORY = "parking_spot_memory"

    suspend fun proposeSaveParkingSpot(appContext: Context, location: LocationContext) {
        val graph = TaskGraph(
            listOf(
                ToolCall(
                    id = "save_parking_spot",
                    toolName = ToolNames.SAVE_PARKING_SPOT,
                    params = mapOf("lat" to location.lat.toString(), "lng" to location.lng.toString()),
                ),
            ),
        )
        ScheduledIntentScheduler.proposeNow(
            appContext = appContext,
            domain = Domain.LOCATION,
            graph = graph,
            category = CATEGORY,
            description = "Save this as your parking spot?",
        )
    }
}
