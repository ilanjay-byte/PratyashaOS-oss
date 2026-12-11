package com.agentos.app.travel

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "RoutingConnector"

data class RouteEstimate(val durationSeconds: Int, val distanceMeters: Int)

/**
 * The public OSRM (Open Source Routing Machine) demo router at routing.openstreetmap.de — real,
 * free, **no API key** driving-route duration/distance between two coordinates.
 * AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 0. Same respectful-personal-use-volume
 * reasoning [GeocodingConnector]'s own kdoc documents — this app calls it for a handful of
 * upcoming located calendar events, not bulk/systematic routing.
 *
 * Real F34 finding (2026-09-16): a request with Android's own default `HttpURLConnection`
 * User-Agent got a real `HTTP 403` from this server, while the exact same URL from a desktop
 * `curl` (default UA `curl/x.x.x`) succeeded — the same public-instance identification
 * courtesy [GeocodingConnector]'s own kdoc already documents for Nominatim turned out to matter
 * here too, not just there. Takes [appContext] now (removed as "unused" during Phase 0, before
 * this was known) specifically to build that header.
 */
class RoutingConnector(private val appContext: Context) {

    /** The route with its shape, for drawing on a map (OSRM `overview=full`, GeoJSON). */
    suspend fun route(origin: LatLng, destination: LatLng): RouteWithShape? = withContext(Dispatchers.IO) {
        val url = URL(
            "https://routing.openstreetmap.de/routed-car/route/v1/driving/" +
                "${origin.lng},${origin.lat};${destination.lng},${destination.lat}?overview=full&geometries=geojson",
        )
        val connection = url.openConnection() as HttpURLConnection
        connection.setRequestProperty("User-Agent", "AgentOS/${appContext.packageName} (on-device personal agent)")
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) { Log.e(TAG, "Route request failed: HTTP ${connection.responseCode}"); null }
            else parseRouteWithShape(connection.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            Log.e(TAG, "Route request failed", e); null
        } finally {
            connection.disconnect()
        }
    }

    suspend fun estimateRoute(origin: LatLng, destination: LatLng): RouteEstimate? =
        withContext(Dispatchers.IO) { estimateRouteSync(origin, destination) }

    private fun estimateRouteSync(origin: LatLng, destination: LatLng): RouteEstimate? {
        // OSRM coordinates are lon,lat (not lat,lon) — a real, easy-to-get-backwards gotcha,
        // confirmed against OSRM's own API docs, not assumed.
        val url = URL(
            "https://routing.openstreetmap.de/routed-car/route/v1/driving/" +
                "${origin.lng},${origin.lat};${destination.lng},${destination.lat}?overview=false",
        )
        val connection = url.openConnection() as HttpURLConnection
        connection.setRequestProperty("User-Agent", "AgentOS/${appContext.packageName} (on-device personal agent)")
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Route request failed: HTTP ${connection.responseCode}")
                return null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseRouteEstimate(body)
        } catch (e: Exception) {
            Log.e(TAG, "Route request failed", e)
            null
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        @Volatile private var instance: RoutingConnector? = null

        fun get(appContext: Context): RoutingConnector =
            instance ?: synchronized(this) { instance ?: RoutingConnector(appContext).also { instance = it } }
    }
}

/** Package-visible for a direct unit test of the parsing logic — see [GeocodingConnector]'s own
 *  kdoc for why this convention exists. `code != "Ok"` covers both a real routing failure (no
 *  path found) and a malformed request, treated identically as "no estimate available." */
fun parseRouteEstimate(responseJson: String): RouteEstimate? {
    val json = JSONObject(responseJson)
    if (json.optString("code") != "Ok") return null
    val routes = json.optJSONArray("routes") ?: return null
    if (routes.length() == 0) return null
    val route = routes.getJSONObject(0)
    val duration = route.optDouble("duration", -1.0)
    val distance = route.optDouble("distance", -1.0)
    if (duration < 0 || distance < 0) return null
    return RouteEstimate(durationSeconds = duration.toInt(), distanceMeters = distance.toInt())
}

data class RouteWithShape(val estimate: RouteEstimate, val points: List<LatLng>)

/** OSRM `geometries=geojson` → estimate + [lng,lat] coordinate list flipped to [LatLng]. */
fun parseRouteWithShape(responseJson: String): RouteWithShape? {
    val estimate = parseRouteEstimate(responseJson) ?: return null
    val coords = JSONObject(responseJson).optJSONArray("routes")?.optJSONObject(0)
        ?.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return RouteWithShape(estimate, emptyList())
    val points = (0 until coords.length()).mapNotNull { i ->
        coords.optJSONArray(i)?.let { c -> if (c.length() >= 2) LatLng(c.optDouble(1), c.optDouble(0)) else null }
    }
    return RouteWithShape(estimate, points)
}
