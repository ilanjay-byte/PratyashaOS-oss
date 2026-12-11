package com.agentos.app.proactive

import android.content.Context
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.PlaceVisitEntity
import com.agentos.core.model.LocationContext

/**
 * AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 0 — thin wrapper around the
 * [com.agentos.app.data.PlaceVisitDao] insert, kept out of SensorFusionService itself for
 * testability (same "extract the non-Android part" reasoning ActivityClassifier/
 * computeLeaveByPlan already follow elsewhere in this codebase).
 */
object PlaceVisitLog {
    suspend fun record(appContext: Context, location: LocationContext) {
        AgentDatabase.get(appContext).placeVisitDao().insert(
            PlaceVisitEntity(
                lat = location.lat,
                lng = location.lng,
                timestamp = System.currentTimeMillis(),
            ),
        )
    }
}
