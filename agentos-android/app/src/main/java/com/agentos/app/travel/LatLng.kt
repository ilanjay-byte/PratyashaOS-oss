package com.agentos.app.travel

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Shared coordinate pair for [GeocodingConnector]/[RoutingConnector]/[TrafficConnector] —
 *  AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md. */
data class LatLng(val lat: Double, val lng: Double)

// AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 2 — plain haversine, no external API call;
// good enough for "is this the same place" clustering at the ~150m scale this feature needs,
// not turn-by-turn precision (that's what RoutingConnector's real OSRM call is for).
private const val EARTH_RADIUS_METERS = 6_371_000.0

fun LatLng.distanceMeters(other: LatLng): Double {
    val dLat = Math.toRadians(other.lat - lat)
    val dLng = Math.toRadians(other.lng - lng)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat)) * cos(Math.toRadians(other.lat)) * sin(dLng / 2) * sin(dLng / 2)
    val c = 2 * atan2(sqrt(a), sqrt(1 - a))
    return EARTH_RADIUS_METERS * c
}
