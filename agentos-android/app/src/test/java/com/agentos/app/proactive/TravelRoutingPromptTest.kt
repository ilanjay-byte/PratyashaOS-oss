package com.agentos.app.proactive

import com.agentos.app.travel.RouteEstimate
import com.agentos.app.travel.TrafficConditions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TravelRoutingPromptTest {

    private val eventStartMillis = 1_000_000_000L
    private val route = RouteEstimate(durationSeconds = 20 * 60, distanceMeters = 15_000)

    @Test
    fun `falls back to static route duration when no traffic data`() {
        val plan = computeLeaveByPlan(eventStartMillis, route, traffic = null)

        assertEquals(20, plan.driveMinutes)
        assertFalse(plan.hasHeavyTraffic)
        assertEquals(eventStartMillis - 30 * 60_000L, plan.leaveByMillis)
    }

    @Test
    fun `normal traffic does not trigger heavier-than-usual note`() {
        val traffic = TrafficConditions(
            currentTravelTimeSeconds = 21 * 60,
            freeFlowTravelTimeSeconds = 20 * 60,
            currentSpeed = 40,
            freeFlowSpeed = 42,
        )

        val plan = computeLeaveByPlan(eventStartMillis, route, traffic)

        assertEquals(21, plan.driveMinutes)
        assertFalse(plan.hasHeavyTraffic)
    }

    @Test
    fun `heavy traffic over 15 percent above free-flow triggers the note`() {
        val traffic = TrafficConditions(
            currentTravelTimeSeconds = 30 * 60,
            freeFlowTravelTimeSeconds = 20 * 60,
            currentSpeed = 20,
            freeFlowSpeed = 42,
        )

        val plan = computeLeaveByPlan(eventStartMillis, route, traffic)

        assertEquals(30, plan.driveMinutes)
        assertTrue(plan.hasHeavyTraffic)
        assertEquals(eventStartMillis - 40 * 60_000L, plan.leaveByMillis)
    }

    @Test
    fun `custom arrival buffer shifts the leave-by time`() {
        val plan = computeLeaveByPlan(eventStartMillis, route, traffic = null, arrivalBufferMinutes = 5)

        assertEquals(eventStartMillis - 25 * 60_000L, plan.leaveByMillis)
    }

    @Test
    fun `segment travel times scale the route, they don't replace it`() {
        // Real TomTom reply, Bangalore 2026-11-06: a 32-minute *segment* at 18 vs 26 km/h.
        val traffic = TrafficConditions(currentTravelTimeSeconds = 1929, freeFlowTravelTimeSeconds = 1335, currentSpeed = 18, freeFlowSpeed = 26)
        val plan = computeLeaveByPlan(eventStartMillis, route, traffic)
        assertEquals(28, plan.driveMinutes) // 20 min route × 1.44, not 32
        assertTrue(plan.hasHeavyTraffic)
    }

    @Test
    fun `faster than free-flow or unusable data never shortens the route`() {
        val quick = TrafficConditions(currentTravelTimeSeconds = 300, freeFlowTravelTimeSeconds = 400, currentSpeed = 50, freeFlowSpeed = 40)
        assertEquals(20, computeLeaveByPlan(eventStartMillis, route, quick).driveMinutes)
        val bad = TrafficConditions(currentTravelTimeSeconds = -1, freeFlowTravelTimeSeconds = -1, currentSpeed = -1, freeFlowSpeed = -1)
        assertEquals(20, computeLeaveByPlan(eventStartMillis, route, bad).driveMinutes)
        val closure = TrafficConditions(currentTravelTimeSeconds = 9000, freeFlowTravelTimeSeconds = 600, currentSpeed = 1, freeFlowSpeed = 40)
        assertEquals(60, computeLeaveByPlan(eventStartMillis, route, closure).driveMinutes) // capped at 3×
    }

    @Test
    fun `a card is re-planned once, within the hour before leave-by`() {
        val now = 1_796_360_000_000L
        val min = 60_000L
        // Card made hours ahead, not yet re-planned.
        assertFalse(needsReplan("""{"originLat":13.03,"originLng":77.66,"replanned":false}""", now + 90 * min, now))
        assertTrue(needsReplan("""{"originLat":13.03,"originLng":77.66,"replanned":false}""", now + 45 * min, now))
        // Already re-planned (or made inside the window): left alone.
        assertFalse(needsReplan("""{"originLat":13.03,"originLng":77.66,"replanned":true}""", now + 45 * min, now))
        // Cards from before this field existed have "{}".
        assertTrue(needsReplan("{}", now + 30 * min, now))
        assertTrue(needsReplan("not json", now + 30 * min, now))
    }
}
