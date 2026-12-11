package com.agentos.app.travel

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.core.model.asParam
import com.agentos.app.native.executeGuarded
import com.agentos.app.ui.map.PlacesData
import com.agentos.app.ui.map.TripPlanner
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.travel.TripInsights
import java.time.ZoneId

/**
 * "how's the traffic to the office" / "best time to leave for the airport" / "faster route to X"
 * / "… to reach by 6 pm". After resolve_place: takes a fresh location fix, builds the trip plan
 * (TomTom live routes + alternatives + predicted later starts), speaks [TripInsights.describe]'s
 * summary and opens the trip preview, which reuses the same plan instead of fetching it again.
 */
class TrafficInsightsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.TRAFFIC_INSIGHTS, appContext) {
            val lat = (parameters["lat"] as? ParamValue.StringValue)?.value?.toDoubleOrNull() ?: error("missing 'lat' parameter")
            val lng = (parameters["lng"] as? ParamValue.StringValue)?.value?.toDoubleOrNull() ?: error("missing 'lng' parameter")
            val label = (parameters["label"] as? ParamValue.StringValue)?.value.orEmpty().ifBlank { "Your destination" }
                .replaceFirstChar { it.uppercase() }
            val zone = ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            val byText = (parameters["by"] as? ParamValue.StringValue)?.value
            val arriveBy = byText?.let { TripInsights.parseClockTime(it, now, zone) }
            val origin = PlacesData.freshFix(appContext, 8_000)?.position
                ?: error("I can't tell where you are right now — turn on location and try again")
            val destination = LatLng(lat, lng)
            val plan = TripPlanner.plan(appContext, origin, destination, label, arriveBy, zone)
                ?: error("I couldn't get a route to $label right now")
            com.agentos.app.camera.SurfaceRequests.openTrip(lat, lng, label, arriveBy)
            buildMap {
                put("summary", plan.summary.asParam())
                put("minutes", TripInsights.minutes(plan.fastest.option.travelSeconds).asParam())
                put("routes", plan.routes.size.asParam())
                (if (arriveBy != null) TripInsights.latestDeparture(plan.departures, arriveBy) else TripInsights.bestDeparture(plan.departures))
                    ?.let { put(if (arriveBy != null) "leaveBy" else "bestDeparture", TripInsights.clock(it.departMillis, zone).asParam()) }
            }
        }
}
