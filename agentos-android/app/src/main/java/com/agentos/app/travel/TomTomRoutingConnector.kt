package com.agentos.app.travel

import android.util.Log
import com.agentos.app.BuildConfig
import com.agentos.core.travel.Jam
import com.agentos.core.travel.RouteOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val TAG = "TomTomRouting"

/** A traffic-aware route and its shape for the map. */
data class TrafficRoute(val option: RouteOption, val points: List<LatLng>)

/**
 * TomTom's Routing API with live and predicted traffic, using the same MAPS_TRAFFIC_API_KEY as
 * [TrafficConnector] (one key covers both; verified 2026-11-09, HTTP 200).
 * - Now: up to 2 alternatives, each with its live/no-traffic/usual drive time, the jams on it, and
 *   the road it mostly follows (from the turn instructions' street names).
 * - Later ([departAtMillis]): TomTom's predicted drive time for that start, from its historic
 *   speed profiles — what "best time to leave" compares.
 * Free tier: 2,500 requests/day; a full insight costs ~9 (1 live + 8 predictions), only on demand.
 * Blank key → null, and the trip preview falls back to OSRM + the flow-segment slowdown.
 */
object TomTomRoutingConnector {
    val available: Boolean get() = BuildConfig.MAPS_TRAFFIC_API_KEY.isNotBlank()

    suspend fun routes(origin: LatLng, destination: LatLng, alternatives: Int = 2, departAtMillis: Long? = null): List<TrafficRoute>? {
        if (!available) return null
        val detailed = departAtMillis == null
        val url = buildString {
            append("https://api.tomtom.com/routing/1/calculateRoute/${origin.lat},${origin.lng}:${destination.lat},${destination.lng}/json")
            append("?key=${BuildConfig.MAPS_TRAFFIC_API_KEY}&traffic=true&routeType=fastest&travelMode=car&computeTravelTimeFor=all")
            if (detailed) append("&maxAlternatives=$alternatives&sectionType=traffic&instructionsType=text&language=en-GB")
            departAtMillis?.let {
                val t = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).withNano(0))
                append("&departAt=${java.net.URLEncoder.encode(t, "UTF-8")}")
            }
        }
        return withContext(Dispatchers.IO) {
            // 429 = over the free tier's requests-per-second cap: wait and retry, twice at most.
            for (attempt in 0..2) {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 15_000
                try {
                    when (val code = c.responseCode) {
                        HttpURLConnection.HTTP_OK -> return@withContext parseTomTomRoutes(c.inputStream.bufferedReader().use { it.readText() })
                        429 -> Log.w(TAG, "rate limited, retry ${attempt + 1}")
                        else -> { Log.e(TAG, "route failed: HTTP $code"); return@withContext null }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "route failed: ${e.message}"); return@withContext null
                } finally { c.disconnect() }
                kotlinx.coroutines.delay(700L * (attempt + 1))
            }
            null
        }
    }
}

/** TomTom calculateRoute JSON → routes in the order given. Package-visible for unit tests. */
fun parseTomTomRoutes(json: String): List<TrafficRoute> {
    val routes = JSONObject(json).optJSONArray("routes") ?: return emptyList()
    data class Raw(val route: TrafficRoute, val streets: List<Pair<String, Int>>)
    val raw = (0 until routes.length()).mapNotNull { i ->
        val r = routes.getJSONObject(i)
        val s = r.optJSONObject("summary") ?: return@mapNotNull null
        val points = buildList {
            val legs = r.optJSONArray("legs")
            for (l in 0 until (legs?.length() ?: 0)) {
                val pts = legs!!.getJSONObject(l).optJSONArray("points") ?: continue
                for (p in 0 until pts.length()) pts.getJSONObject(p).let { add(LatLng(it.optDouble("latitude"), it.optDouble("longitude"))) }
            }
        }
        // Instruction street names: distance along each road, and the road at each point index.
        val instructions = r.optJSONObject("guidance")?.optJSONArray("instructions")
        val length = s.optInt("lengthInMeters")
        val streetAt = mutableListOf<Pair<Int, String>>() // (pointIndex, street)
        val streetLen = linkedMapOf<String, Int>()
        if (instructions != null) {
            for (k in 0 until instructions.length()) {
                val ins = instructions.getJSONObject(k)
                val street = ins.optString("street").ifBlank { null } ?: continue
                val next = if (k + 1 < instructions.length()) instructions.getJSONObject(k + 1).optInt("routeOffsetInMeters", length) else length
                streetLen[street] = (streetLen[street] ?: 0) + (next - ins.optInt("routeOffsetInMeters")).coerceAtLeast(0)
                streetAt += ins.optInt("pointIndex") to street
            }
        }
        val jams = buildList {
            val sections = r.optJSONArray("sections")
            for (k in 0 until (sections?.length() ?: 0)) {
                val sec = sections!!.getJSONObject(k)
                if (sec.optString("sectionType") != "TRAFFIC") continue
                val start = sec.optInt("startPointIndex")
                add(Jam(sec.optInt("delayInSeconds"), streetAt.lastOrNull { it.first <= start }?.second, sec.optString("simpleCategory")))
            }
        }
        Raw(
            TrafficRoute(
                RouteOption(
                    travelSeconds = s.optInt("travelTimeInSeconds"),
                    lengthMeters = length,
                    noTrafficSeconds = s.optInt("noTrafficTravelTimeInSeconds", s.optInt("travelTimeInSeconds")),
                    historicSeconds = s.optInt("historicTrafficTravelTimeInSeconds", -1).takeIf { it > 0 },
                    delaySeconds = s.optInt("trafficDelayInSeconds"),
                    via = null,
                    jams = jams,
                ),
                points,
            ),
            streetLen.entries.sortedByDescending { it.value }.map { it.key to it.value },
        )
    }
    // "via": each route's longest road that an earlier route isn't already named after, so two
    // routes never get the same label.
    val used = mutableSetOf<String>()
    return raw.map { r ->
        val via = r.streets.firstOrNull { it.first !in used }?.first
        via?.let { used += it }
        r.route.copy(option = r.route.option.copy(via = via))
    }
}
