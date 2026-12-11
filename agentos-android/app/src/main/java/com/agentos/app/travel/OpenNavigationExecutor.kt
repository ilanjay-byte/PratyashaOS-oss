package com.agentos.app.travel

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult

/**
 * AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 1 — real `geo:` `ACTION_VIEW` intent,
 * letting Android's own chooser pick whatever maps app is installed rather than hardcoding a
 * Google Maps package dependency (same "let the OS resolve it" precedent the Dialer-role work's
 * `tel:`/`ACTION_DIAL` intents already established). Follows the exact existing prior-art shape
 * for "launch an external Activity as the tool's real action" that `SetTimerExecutor`/
 * `CancelAlarmExecutor`/`BluetoothOnExecutor` already use: `resolveActivity()`-guard,
 * `startActivity()`, report success once the intent resolves and launches — honest about not
 * confirming what happens *after* handoff, same honesty limit every one of those existing tools
 * already documents for itself.
 *
 * `lat`/`lng` arrive either from [ResolvePlaceExecutor]'s own context-merge (a direct voice
 * command) or already-resolved on the stored `TaskGraph` (`TravelRoutingPrompt`'s own SUGGEST
 * card, which geocoded the destination itself before ever proposing the card).
 */
class OpenNavigationExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.OPEN_NAVIGATION, appContext) {
            val lat = (parameters["lat"] as? ParamValue.StringValue)?.value ?: error("missing 'lat' parameter")
            val lng = (parameters["lng"] as? ParamValue.StringValue)?.value ?: error("missing 'lng' parameter")
            val label = (parameters["label"] as? ParamValue.StringValue)?.value.orEmpty()

            // 2026-11-06: show AgentOS's own trip preview (route, drive time, live traffic,
            // leave-by) first; its "Start navigation" button makes the geo: hand-off below.
            val latD = lat.toDoubleOrNull() ?: error("bad 'lat'")
            val lngD = lng.toDoubleOrNull() ?: error("bad 'lng'")
            val arriveBy = (parameters["arriveBy"] as? ParamValue.StringValue)?.value?.toLongOrNull()
            com.agentos.app.camera.SurfaceRequests.openTrip(latD, lngD, label.ifBlank { "Destination" }, arriveBy)
            @Suppress("UNUSED_VARIABLE") val handOff = Uri.parse("geo:0,0?q=$lat,$lng(${Uri.encode(label)})") // see TripPreviewScreen
            mapOf("lat" to parameters.getValue("lat"), "lng" to parameters.getValue("lng"))
        }
}
