package com.agentos.app.travel

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val TAG = "GeocodingConnector"

/**
 * Nominatim (nominatim.openstreetmap.org) — real, free, **no API key** geocoding of a plain-text
 * place/address string into coordinates, same "real external connector, degrade to null on any
 * failure" shape as `ArchiveOrgConnector`.
 * AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 0.
 *
 * The public instance's own usage policy caps requests at 1/sec and **requires** a real,
 * descriptive `User-Agent` identifying the calling application — not the bare default a plain
 * `HttpURLConnection` would send — this is a policy condition of using the free public instance
 * at all, not an optional nicety. Both are trivially respected at this app's real personal-use
 * volume (checking a handful of calendar-event locations, never bulk/systematic geocoding, which
 * the same policy separately prohibits outright).
 */
class GeocodingConnector(private val appContext: Context) {

    /**
     * [near] (usually the phone's own position) biases the search to that area. Without it a bare
     * calendar location like "Manyata" resolved to a village in Tanzania (2026-12-04, live F34
     * test), and TomTom rejected the cross-continent route with HTTP 400.
     */
    suspend fun geocode(query: String, near: LatLng? = null): LatLng? = withContext(Dispatchers.IO) { geocodeSync(query, near) }

    /** "Kalyan Nagar, Bengaluru"-style area name for a point (Nominatim reverse, same policy UA). */
    suspend fun areaName(point: LatLng): String? = withContext(Dispatchers.IO) {
        val url = URL("https://nominatim.openstreetmap.org/reverse?lat=${point.lat}&lon=${point.lng}&format=json&zoom=17&addressdetails=1")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.setRequestProperty("User-Agent", "AgentOS/${appContext.packageName} (on-device personal agent)")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) null
            else parseAreaName(connection.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            Log.e(TAG, "Reverse geocode failed", e); null
        } finally {
            connection.disconnect()
        }
    }

    private fun geocodeSync(query: String, near: LatLng?): LatLng? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        // A viewbox with bounded=0 ranks nearby matches first without excluding far ones (a
        // real trip to another city still resolves); several results so the best local one
        // can be picked (selectGeocodeResult).
        val bias = near?.let {
            val d = NEAR_BOX_DEGREES
            "&limit=5&viewbox=${it.lng - d},${it.lat + d},${it.lng + d},${it.lat - d}&bounded=0"
        } ?: "&limit=1"
        val url = URL("https://nominatim.openstreetmap.org/search?q=$encoded&format=json$bias")
        val connection = url.openConnection() as HttpURLConnection
        return try {
            // Policy-required — see this class's own kdoc. Package name + a real contact-free
            // identifier is the documented minimum Nominatim's own usage policy expects.
            connection.setRequestProperty("User-Agent", "AgentOS/${appContext.packageName} (on-device personal agent)")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Geocode failed: HTTP ${connection.responseCode}")
                return null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            if (near == null) parseGeocodeResult(body) else selectGeocodeResult(body, near)
        } catch (e: Exception) {
            Log.e(TAG, "Geocode request failed", e)
            null
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        @Volatile private var instance: GeocodingConnector? = null

        fun get(appContext: Context): GeocodingConnector =
            instance ?: synchronized(this) {
                instance ?: GeocodingConnector(appContext.applicationContext).also { instance = it }
            }
    }
}

/** Package-visible for a direct unit test of the parsing logic, same pattern
 *  `parseCallerIdInfo`/`parseFirstPixabayVideo` already use. Nominatim returns a JSON array
 *  (possibly empty — no match), never a single object. */
fun parseGeocodeResult(responseJson: String): LatLng? {
    val results = JSONArray(responseJson)
    if (results.length() == 0) return null
    val first = results.getJSONObject(0)
    val lat = first.optString("lat", "").toDoubleOrNull() ?: return null
    val lon = first.optString("lon", "").toDoubleOrNull() ?: return null
    return LatLng(lat, lon)
}

/** Half-width of the search bias box: about 55 km, a city and its outskirts. */
private const val NEAR_BOX_DEGREES = 0.5

/** Results farther than this from [selectGeocodeResult]'s `near` only count if nothing is closer. */
internal const val NEAR_RADIUS_METERS = 150_000.0

/**
 * The best of several Nominatim results for someone at [near]: the most important one (Nominatim's
 * own prominence score) within [NEAR_RADIUS_METERS], so "Manyata" means Manyata Tech Park (0.18),
 * not a restaurant or a site under construction that shares the name (0.08 or less). If nothing is
 * that close, Nominatim's own first choice — a genuinely distant destination.
 */
fun selectGeocodeResult(responseJson: String, near: LatLng): LatLng? {
    val results = JSONArray(responseJson)
    val candidates = (0 until results.length()).mapNotNull { i ->
        val r = results.getJSONObject(i)
        val lat = r.optString("lat", "").toDoubleOrNull() ?: return@mapNotNull null
        val lon = r.optString("lon", "").toDoubleOrNull() ?: return@mapNotNull null
        LatLng(lat, lon) to r.optDouble("importance", 0.0)
    }
    return candidates.filter { it.first.distanceMeters(near) <= NEAR_RADIUS_METERS }.maxByOrNull { it.second }?.first
        ?: candidates.firstOrNull()?.first
}

/** Road + neighbourhood (or suburb) + city from a Nominatim reverse reply. */
fun parseAreaName(responseJson: String): String? {
    val a = JSONObject(responseJson).optJSONObject("address") ?: return null
    fun pick(vararg keys: String) = keys.firstNotNullOfOrNull { k -> a.optString(k).takeIf { it.isNotBlank() } }
    val parts = listOfNotNull(
        pick("amenity", "building", "road"),
        pick("neighbourhood", "suburb", "quarter", "city_district"),
        pick("city", "town", "village"),
    ).distinct()
    return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
}
