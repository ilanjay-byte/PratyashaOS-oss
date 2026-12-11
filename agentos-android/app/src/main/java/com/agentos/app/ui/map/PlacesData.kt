package com.agentos.app.ui.map

import android.content.Context
import com.agentos.app.data.AgentDatabase
import com.agentos.app.native.sensor.AgentContextRepository
import com.agentos.app.proactive.ParkingSpotStore
import com.agentos.app.proactive.clusterVisits
import com.agentos.app.travel.LatLng
import com.agentos.app.travel.TomTomRoutingConnector
import com.agentos.app.travel.TrafficRoute
import com.agentos.app.travel.RoutingConnector
import com.agentos.app.travel.TrafficConnector
import com.agentos.app.travel.distanceMeters
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await

/** One row of the Places list. */
data class PlaceItem(
    val title: String, val subtitle: String, val position: LatLng, val kind: MapPin.Kind,
    /** The stored label, for a saved place (rename/remove). */
    val label: String? = null,
)

/** Where you are, and how sure: GPS fixes are metres; Wi-Fi/cell estimates can be 100 m+ off. */
data class MyFix(val position: LatLng, val accuracyMeters: Float?, val precise: Boolean) {
    val label: String get() = when {
        accuracyMeters == null -> "approximate"
        precise -> "GPS ±${accuracyMeters.toInt()} m"
        else -> "approximate (Wi-Fi/cell ±${accuracyMeters.toInt()} m)"
    }
}

object PlacesData {
    fun myLocation(): LatLng? = AgentContextRepository.current().location?.let { LatLng(it.lat, it.lng) }

    /**
     * A fresh, high-accuracy fix for the map (2026-11-06: the background service asks for
     * balanced-power fixes — Wi-Fi/cell only, no GPS — so the "you" point could be well off).
     * Falls back to the service's last fix if GPS can't get one within [timeoutMs].
     */
    @android.annotation.SuppressLint("MissingPermission")
    suspend fun freshFix(context: Context, timeoutMs: Long = 12_000): MyFix? {
        val app = context.applicationContext
        val granted = app.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            val loc = runCatching {
                kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
                    val cts = com.google.android.gms.tasks.CancellationTokenSource()
                    try {
                        com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(app)
                            .getCurrentLocation(com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                            .await()
                    } finally { cts.cancel() }
                }
            }.getOrNull()
            if (loc != null) {
                return MyFix(LatLng(loc.latitude, loc.longitude), if (loc.hasAccuracy()) loc.accuracy else null, loc.hasAccuracy() && loc.accuracy <= 30f)
            }
        }
        return AgentContextRepository.current().location?.let { MyFix(LatLng(it.lat, it.lng), it.accuracy, it.accuracy <= 30f) }
    }

    /** Named places, the parking spot, and frequently visited spots that have no name yet. */
    suspend fun load(context: Context, me: LatLng? = myLocation()): List<PlaceItem> {
        val app = context.applicationContext
        val db = AgentDatabase.get(app)
        fun away(p: LatLng) = me?.let { " · ${formatDistance(it.distanceMeters(p))} away" } ?: ""
        val named = db.namedPlaceDao().all().map { PlaceItem(it.label.replaceFirstChar { c -> c.uppercase() }, "Saved place" + away(LatLng(it.lat, it.lng)), LatLng(it.lat, it.lng), MapPin.Kind.PLACE, label = it.label) }
        val parking = ParkingSpotStore.current(app)?.let {
            val at = java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it.savedAtMillis))
            PlaceItem("Parking spot", "Saved $at" + away(LatLng(it.lat, it.lng)), LatLng(it.lat, it.lng), MapPin.Kind.PARKING)
        }
        val frequent = clusterVisits(db.placeVisitDao().all())
            .filter { c -> c.distinctDayCount >= 2 && named.none { it.position.distanceMeters(c.centroid) <= 150.0 } }
            .sortedByDescending { it.distinctDayCount }
            .take(5)
            .map { PlaceItem("Frequent spot", "Visited on ${it.distinctDayCount} days · tap to name it" + away(it.centroid), it.centroid, MapPin.Kind.FREQUENT) }
        return named + listOfNotNull(parking) + frequent
    }

    /** Save [position] under [label] ("Home", "Office" …), replacing [oldLabel] when renaming. */
    suspend fun saveName(context: Context, position: LatLng, label: String, oldLabel: String? = null) {
        val dao = AgentDatabase.get(context.applicationContext).namedPlaceDao()
        if (oldLabel != null && !oldLabel.equals(label, ignoreCase = true)) dao.deleteByLabel(oldLabel)
        dao.upsert(com.agentos.app.data.NamedPlaceEntity(label = label, lat = position.lat, lng = position.lng, createdAt = System.currentTimeMillis()))
    }

    suspend fun removeName(context: Context, label: String) = AgentDatabase.get(context.applicationContext).namedPlaceDao().deleteByLabel(label)

    fun formatDistance(m: Double) = when {
        m < 1000 -> "${m.toInt()} m"
        m < 100_000 -> "%.1f km".format(m / 1000)
        else -> "%,d km".format((m / 1000).toInt())
    }
}

/**
 * A previewed trip: routes fastest first (each with its live traffic), predicted drive times for
 * later starts, and the spoken summary. [trafficAware] is false on the OSRM fallback (no key).
 */
data class TripPlan(
    val routes: List<TrafficRoute>,
    val departures: List<com.agentos.core.travel.DepartureOption>,
    val summary: String,
    val trafficAware: Boolean,
    val origin: LatLng,
    val destination: LatLng,
    val arriveByMillis: Long?,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val fastest: TrafficRoute get() = routes.first()
}

object TripPlanner {
    /** The last plan, so the preview opened by a traffic question doesn't fetch it all again. */
    @Volatile private var last: TripPlan? = null

    suspend fun plan(
        context: Context, origin: LatLng, destination: LatLng, label: String = "Your destination",
        arriveByMillis: Long? = null, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): TripPlan? {
        last?.takeIf {
            System.currentTimeMillis() - it.createdAt < 3 * 60_000L && it.arriveByMillis == arriveByMillis &&
                it.destination.distanceMeters(destination) < 50 && it.origin.distanceMeters(origin) < 300
        }?.let { return it }
        val now = System.currentTimeMillis()
        // The live request alone first, then predictions two at a time: the free tier rejects
        // bursts (HTTP 429 on the F34 when all 9 went at once, 2026-11-09).
        val plan = if (TomTomRoutingConnector.available) kotlinx.coroutines.coroutineScope {
            val routes = TomTomRoutingConnector.routes(origin, destination)?.sortedBy { it.option.travelSeconds }?.takeIf { it.isNotEmpty() }
            val gate = kotlinx.coroutines.sync.Semaphore(2)
            val later = if (routes == null) emptyList() else com.agentos.core.travel.TripInsights.candidateDepartures(now, arriveByMillis).drop(1).map { t ->
                async {
                    gate.withPermit {
                        TomTomRoutingConnector.routes(origin, destination, 0, t)?.firstOrNull()?.let { com.agentos.core.travel.DepartureOption(t, it.option.travelSeconds) }
                    }
                }
            }
            routes?.let {
                val departures = listOf(com.agentos.core.travel.DepartureOption(now, it.first().option.travelSeconds)) + later.awaitAll().filterNotNull()
                TripPlan(it, departures, com.agentos.core.travel.TripInsights.describe(label, it.map { r -> r.option }, departures, now, arriveByMillis, zone), true, origin, destination, arriveByMillis)
            }
        } else null
        return (plan ?: fallback(context, origin, destination, label, arriveByMillis, zone, now))?.also { last = it }
    }

    /** No TomTom key or no reply: OSRM's route, scaled by the flow-segment slowdown at the origin. */
    private suspend fun fallback(context: Context, origin: LatLng, destination: LatLng, label: String, arriveBy: Long?, zone: java.time.ZoneId, now: Long): TripPlan? {
        val route = RoutingConnector.get(context.applicationContext).route(origin, destination) ?: return null
        val traffic = runCatching { TrafficConnector.get().currentConditions(origin) }.getOrNull()
        val slowdown = traffic?.let { t ->
            if (t.currentTravelTimeSeconds <= 0 || t.freeFlowTravelTimeSeconds <= 0) null
            else (t.currentTravelTimeSeconds.toDouble() / t.freeFlowTravelTimeSeconds).coerceIn(1.0, 3.0)
        } ?: 1.0
        val travel = (route.estimate.durationSeconds * slowdown).toInt()
        val option = com.agentos.core.travel.RouteOption(travel, route.estimate.distanceMeters, route.estimate.durationSeconds, null, travel - route.estimate.durationSeconds, null)
        val departures = listOf(com.agentos.core.travel.DepartureOption(now, travel))
        val summary = com.agentos.core.travel.TripInsights.describe(label, listOf(option), departures, now, arriveBy, zone) +
            if (traffic == null) " I couldn't read live traffic, so that's an estimate." else ""
        return TripPlan(listOf(TrafficRoute(option, route.points)), departures, summary, false, origin, destination, arriveBy)
    }

    /**
     * A point on [alt] far from [primary], so Google Maps can be steered onto the route the user
     * picked (it only takes waypoints, not a route). Null when the routes barely differ.
     */
    fun steerPoint(alt: TrafficRoute, primary: TrafficRoute): LatLng? {
        val prim = primary.points.filterIndexed { i, _ -> i % 3 == 0 }.ifEmpty { return null }
        return alt.points.filterIndexed { i, _ -> i % 3 == 0 }
            .map { p -> p to prim.minOf { it.distanceMeters(p) } }
            .maxByOrNull { it.second }?.takeIf { it.second > 300 }?.first
    }
}
