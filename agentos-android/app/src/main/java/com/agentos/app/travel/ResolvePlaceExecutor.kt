package com.agentos.app.travel

import android.content.Context
import com.agentos.app.data.AgentDatabase
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 1 — node 1 of the direct-voice-command
 * `open_navigation` graph, mirroring `resolve_contact`'s own "resolve first, act second" role for
 * `make_call`. Outputs `lat`/`lng` into the shared execution context, which `open_navigation`'s
 * own node receives automatically via [com.agentos.core.execution.TaskGraphExecution]'s existing
 * context-merge — same mechanism `number`/`name` already flow through from `resolve_contact` into
 * `make_call`/`send_sms`, no new plumbing needed.
 *
 * AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — checks a user-voiced
 * [com.agentos.app.data.NamedPlaceEntity] nickname first, before ever falling back to a real
 * Nominatim geocode: a personal nickname ("the gym") isn't something any geocoding API could
 * resolve on its own, and skipping the network call for a known name is also just faster.
 */
class ResolvePlaceExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.RESOLVE_PLACE, appContext) {
            val target = (parameters["target"] as? ParamValue.StringValue)?.value
                ?: error("missing 'target' parameter")
            val namedPlace = AgentDatabase.get(appContext).namedPlaceDao().findByLabel(target)
            val place = namedPlace?.let { LatLng(it.lat, it.lng) }
                ?: GeocodingConnector.get(appContext).geocode(target, near = context.location?.let { LatLng(it.lat, it.lng) })
                ?: error("couldn't find a location for \"$target\"")
            mapOf(
                "lat" to place.lat.toString().asParam(),
                "lng" to place.lng.toString().asParam(),
                "label" to target.asParam(),
            )
        }
}
