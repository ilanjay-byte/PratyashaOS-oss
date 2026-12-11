package com.agentos.app.travel

import android.util.Log
import com.agentos.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "TrafficConnector"

data class TrafficConditions(
    val currentTravelTimeSeconds: Int,
    val freeFlowTravelTimeSeconds: Int,
    val currentSpeed: Int,
    val freeFlowSpeed: Int,
)

/**
 * TomTom's real Flow Segment Data API — current vs. free-flow travel time/speed at a point, the
 * real signal `TravelRoutingPrompt`'s "leave-now" urgency needs (comparing `currentTravelTime` to
 * `freeFlowTravelTime` is the real "how much worse than usual is traffic right now" measure — see
 * AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 0). Unlike [GeocodingConnector]/
 * [RoutingConnector], this is the one connector in the travel layer that needs a real registered
 * API key — no free, keyless live-traffic data source was found anywhere; traffic is inherently a
 * real-time, infrastructure-heavy product no purely open dataset substitutes for. Free tier:
 * 2,500 requests/day, no credit card required. Same `BuildConfig`/`local.properties`
 * key-management convention as `JAMENDO_CLIENT_ID`/`PIXABAY_API_KEY` — blank
 * key degrades to `null`, same as those.
 */
class TrafficConnector {

    suspend fun currentConditions(point: LatLng): TrafficConditions? {
        if (BuildConfig.MAPS_TRAFFIC_API_KEY.isBlank()) {
            Log.w(TAG, "No MAPS_TRAFFIC_API_KEY configured (see local.properties) — can't read live traffic")
            return null
        }
        return withContext(Dispatchers.IO) { currentConditionsSync(point) }
    }

    private fun currentConditionsSync(point: LatLng): TrafficConditions? {
        val url = URL(
            "https://api.tomtom.com/traffic/services/4/flowSegmentData/absolute/10/json" +
                "?key=${BuildConfig.MAPS_TRAFFIC_API_KEY}&point=${point.lat},${point.lng}",
        )
        val connection = url.openConnection() as HttpURLConnection
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Traffic request failed: HTTP ${connection.responseCode}")
                return null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseTrafficConditions(body)
        } catch (e: Exception) {
            Log.e(TAG, "Traffic request failed", e)
            null
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        @Volatile private var instance: TrafficConnector? = null

        fun get(): TrafficConnector =
            instance ?: synchronized(this) { instance ?: TrafficConnector().also { instance = it } }
    }
}

/** Package-visible for a direct unit test of the parsing logic — see [GeocodingConnector]'s own
 *  kdoc for why this convention exists. */
fun parseTrafficConditions(responseJson: String): TrafficConditions? {
    val segment = JSONObject(responseJson).optJSONObject("flowSegmentData") ?: return null
    if (!segment.has("currentTravelTime") || !segment.has("freeFlowTravelTime")) return null
    return TrafficConditions(
        currentTravelTimeSeconds = segment.optInt("currentTravelTime", -1),
        freeFlowTravelTimeSeconds = segment.optInt("freeFlowTravelTime", -1),
        currentSpeed = segment.optInt("currentSpeed", -1),
        freeFlowSpeed = segment.optInt("freeFlowSpeed", -1),
    )
}
