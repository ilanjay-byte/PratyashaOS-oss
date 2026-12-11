package com.agentos.app.proactive

import com.agentos.app.data.PlaceVisitEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrequentDestinationDetectorTest {

    private val homeLat = 12.9716
    private val homeLng = 77.5946
    private val farLat = 13.2000 // well over 150m away
    private val farLng = 77.8000

    private fun visit(lat: Double, lng: Double, daysAgo: Int) = PlaceVisitEntity(
        lat = lat,
        lng = lng,
        // 36h spacing per day-offset — safely crosses a calendar-day boundary in any timezone,
        // avoiding flakiness from a test that happens to run near local midnight.
        timestamp = System.currentTimeMillis() - daysAgo * 36 * 60 * 60 * 1000L,
    )

    @Test
    fun `nearby visits within the radius cluster into one place`() {
        val visits = listOf(
            visit(homeLat, homeLng, daysAgo = 0),
            visit(homeLat + 0.0005, homeLng, daysAgo = 1), // ~55m away — same cluster
            visit(homeLat, homeLng + 0.0005, daysAgo = 2),
        )
        val clusters = clusterVisits(visits)
        assertEquals(1, clusters.size)
        assertEquals(3, clusters.single().distinctDayCount)
    }

    @Test
    fun `distant visits form separate clusters`() {
        val visits = listOf(
            visit(homeLat, homeLng, daysAgo = 0),
            visit(farLat, farLng, daysAgo = 0),
        )
        val clusters = clusterVisits(visits)
        assertEquals(2, clusters.size)
    }

    @Test
    fun `repeat visits on the same day count as one distinct day`() {
        val visits = listOf(
            visit(homeLat, homeLng, daysAgo = 0),
            visit(homeLat, homeLng, daysAgo = 0),
            visit(homeLat, homeLng, daysAgo = 0),
        )
        val clusters = clusterVisits(visits)
        assertEquals(1, clusters.size)
        assertEquals(1, clusters.single().distinctDayCount)
    }

    @Test
    fun `custom cluster radius is respected`() {
        val visits = listOf(
            visit(homeLat, homeLng, daysAgo = 0),
            visit(homeLat + 0.0005, homeLng, daysAgo = 1), // ~55m away
        )
        val tightClusters = clusterVisits(visits, clusterRadiusMeters = 10.0)
        assertEquals(2, tightClusters.size)
        val looseClusters = clusterVisits(visits, clusterRadiusMeters = 150.0)
        assertEquals(1, looseClusters.size)
    }

    @Test
    fun `empty visit list produces no clusters`() {
        assertTrue(clusterVisits(emptyList()).isEmpty())
    }
}
