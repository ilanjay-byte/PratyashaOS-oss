package com.agentos.app.native.executors

import android.os.SystemClock
import com.agentos.app.native.ToolExecutor
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Reads AgentContext.location (pre-populated by SensorFusionService) rather
 * than querying a location API itself — near-zero latency by design. No
 * appContext, no permission check, and deliberately doesn't use
 * executeGuarded: there's nothing to guard, it only reads its own parameter.
 *
 * Also emits "message" — a plain-text Maps-link sentence built from the same lat/lng, unused
 * by the bare "where am I" query but what lets RuleBasedTaskGraphBuilder's send_location
 * compound ("text Priya my location") chain straight into send_sms's own "message" param via
 * the usual context-merge, with no separate formatting node needed.
 */
class GetLocationExecutor : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult {
        val start = SystemClock.elapsedRealtime()
        val location = context.location
            ?: return ToolResult(
                toolName = ToolNames.GET_LOCATION,
                success = false,
                errorReason = "LOCATION_UNAVAILABLE",
                latencyMs = SystemClock.elapsedRealtime() - start,
            )
        val mapsLink = "https://maps.google.com/?q=%.5f,%.5f".format(location.lat, location.lng)
        return ToolResult(
            toolName = ToolNames.GET_LOCATION,
            success = true,
            output = mapOf(
                "lat" to location.lat.asParam(),
                "lng" to location.lng.asParam(),
                "accuracy" to location.accuracy.toDouble().asParam(),
                "speedKmh" to location.speedKmh.toDouble().asParam(),
                "message" to "My location: $mapsLink".asParam(),
            ),
            latencyMs = SystemClock.elapsedRealtime() - start,
        )
    }
}
