package com.agentos.app.travel

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class RoutingConnectorTest {

    @Test
    fun `extracts duration and distance from a real-shaped OSRM response`() {
        // Real response captured live from routing.openstreetmap.de during development.
        val json = """
            {"code":"Ok","routes":[{"legs":[{"steps":[],"weight":633.7,"summary":"",
              "duration":633.7,"distance":4303.8}],"weight_name":"routability","weight":633.7,
              "duration":633.7,"distance":4303.8}],"waypoints":[]}
        """.trimIndent()
        val result = parseRouteEstimate(json)
        requireNotNull(result)
        assertEquals(633, result.durationSeconds)
        assertEquals(4303, result.distanceMeters)
    }

    @Test
    fun `a real 'no route found' response returns null instead of throwing`() {
        // OSRM's real error shape when no path exists between the two points.
        assertNull(parseRouteEstimate("""{"code":"NoRoute","message":"Impossible route between points"}"""))
    }

    @Test
    fun `an Ok response with an empty routes array returns null`() {
        assertNull(parseRouteEstimate("""{"code":"Ok","routes":[]}"""))
    }

    @Test
    fun `throws on input that isn't JSON at all, rather than silently guessing`() {
        assertThrows(JSONException::class.java) { parseRouteEstimate("not json at all") }
    }
}
