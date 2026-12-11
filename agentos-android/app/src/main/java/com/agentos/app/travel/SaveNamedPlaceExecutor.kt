package com.agentos.app.travel

import android.content.Context
import android.os.SystemClock
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.NamedPlaceEntity
import com.agentos.app.native.ToolExecutor
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — "save this place as the gym". Reads
 * [context].location directly, same live-read pattern GetLocationExecutor already uses,
 * rather than expecting lat/lng as params the way SaveParkingSpotExecutor does (that one's
 * coordinates arrive pre-resolved from a proactive card; this one is voice-triggered live).
 * Deliberately doesn't use executeGuarded — there's no Android permission to guard, only a
 * plain local Room upsert, same reasoning GetLocationExecutor's own kdoc gives for skipping it.
 */
class SaveNamedPlaceExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult {
        val start = SystemClock.elapsedRealtime()
        val label = (parameters["label"] as? ParamValue.StringValue)?.value
            ?: return ToolResult(
                toolName = ToolNames.SAVE_NAMED_PLACE,
                success = false,
                errorReason = "MISSING_LABEL",
                latencyMs = SystemClock.elapsedRealtime() - start,
            )
        val location = context.location
            ?: return ToolResult(
                toolName = ToolNames.SAVE_NAMED_PLACE,
                success = false,
                errorReason = "LOCATION_UNAVAILABLE",
                latencyMs = SystemClock.elapsedRealtime() - start,
            )
        AgentDatabase.get(appContext).namedPlaceDao().upsert(
            NamedPlaceEntity(
                label = label,
                lat = location.lat,
                lng = location.lng,
                createdAt = System.currentTimeMillis(),
            ),
        )
        return ToolResult(
            toolName = ToolNames.SAVE_NAMED_PLACE,
            success = true,
            output = mapOf("label" to label.asParam()),
            latencyMs = SystemClock.elapsedRealtime() - start,
        )
    }
}
