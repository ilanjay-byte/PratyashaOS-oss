package com.agentos.app.travel

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TrafficConnectorTest {

    @Test
    fun `extracts current and free-flow travel time from a documented TomTom response shape`() {
        // Shaped per TomTom's own Flow Segment Data API documentation — not a live capture
        // (no registered key available at write time; see AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_
        // PLAN.md Phase 0's own gate for the real-hardware verification this still needs once a
        // key is configured).
        val json = """
            {"flowSegmentData":{"frc":"FRC0","currentSpeed":54,"freeFlowSpeed":72,
              "currentTravelTime":132,"freeFlowTravelTime":99,"confidence":0.95,
              "roadClosure":false,"coordinates":{"coordinate":[]},"@version":"traffic-service"}}
        """.trimIndent()
        val result = parseTrafficConditions(json)
        requireNotNull(result)
        assertEquals(132, result.currentTravelTimeSeconds)
        assertEquals(99, result.freeFlowTravelTimeSeconds)
        assertEquals(54, result.currentSpeed)
        assertEquals(72, result.freeFlowSpeed)
    }

    @Test
    fun `returns null on a malformed response instead of throwing`() {
        assertNull(parseTrafficConditions("""{"error":"Invalid api key"}"""))
    }

    @Test
    fun `throws on input that isn't JSON at all, rather than silently guessing`() {
        assertThrows(JSONException::class.java) { parseTrafficConditions("not json at all") }
    }
}
