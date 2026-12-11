package com.agentos.core.travel

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TripInsightsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 11, 9, 17, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun at(min: Int, driveMin: Int) = DepartureOption(now + min * 60_000L, driveMin * 60)

    private val orr = RouteOption(2400, 18657, 2076, 2200, 300, "Outer Ring Road", listOf(Jam(240, "Outer Ring Road", "JAM")))
    private val banaswadi = RouteOption(2100, 11304, 1808, 2700, 0, "Chikka Banaswadi Road")

    @Test fun `waiting must save at least five minutes`() {
        assertEquals(now, TripInsights.bestDeparture(listOf(at(0, 40), at(15, 37), at(30, 36)))!!.departMillis)
        assertEquals(now + 30 * 60_000L, TripInsights.bestDeparture(listOf(at(0, 40), at(15, 37), at(30, 33)))!!.departMillis)
    }

    @Test fun `deadline keeps only departures that arrive ten minutes early`() {
        val arrive = now + 60 * 60_000L
        // 0+40=40 ok, 15+37=52 > 50 not ok; in between, x + 40 − x/5 ≤ 50 → x ≤ 12.5 → 12 min.
        val latest = TripInsights.latestDeparture(listOf(at(0, 40), at(15, 37)), arrive)!!
        assertEquals(now + 12 * 60_000L, latest.departMillis)
        assertTrue(latest.arriveMillis <= arrive - 10 * 60_000L)
        assertNull(TripInsights.latestDeparture(listOf(at(0, 55)), arrive))
    }

    @Test fun `latest departure is refined to the minute, never late`() {
        // The live F34 case: samples at 10:37 (34 min) and 10:52 (assume 41), event 11:27 → target 11:17.
        val t0 = now
        val arrive = t0 + 50 * 60_000L
        val latest = TripInsights.latestDeparture(listOf(DepartureOption(t0, 34 * 60), DepartureOption(t0 + 15 * 60_000L, 41 * 60)), arrive)!!
        assertTrue(latest.departMillis > t0, "should be later than the 15-min sample")
        assertTrue(latest.arriveMillis <= arrive - 10 * 60_000L, "must still arrive 10 min early")
        assertEquals(0L, latest.departMillis % 60_000L)
        // Last sample on time: hold its drive time, for at most one more step.
        val held = TripInsights.latestDeparture(listOf(at(0, 10)), now + 90 * 60_000L)!!
        assertEquals(now + 15 * 60_000L, held.departMillis)
        val heldShort = TripInsights.latestDeparture(listOf(at(0, 30)), now + 45 * 60_000L)!!
        assertEquals(now + 5 * 60_000L, heldShort.departMillis)
        // Already exact: unchanged.
        assertEquals(now, TripInsights.latestDeparture(listOf(at(0, 50), at(15, 60)), now + 60 * 60_000L)!!.departMillis)
    }

    @Test fun `summary names the fastest route, traffic and the alternative`() {
        val s = TripInsights.describe("Office", listOf(orr, banaswadi), listOf(at(0, 35), at(15, 38), at(120, 52)), now, null, zone)
        assertTrue(s.startsWith("Office is 35 min away right now (11.3 km via Chikka Banaswadi Road)."), s)
        assertTrue(s.contains("Traffic is lighter than usual"), s)
        assertTrue(s.contains("fastest of 2 routes; via Outer Ring Road takes 5 min longer"), s)
        assertTrue(s.contains("Now is the best time to leave in the next 2 hours."), s)
        assertTrue(s.contains("It gets slower later — 52 min if you leave at 7:00 PM."), s)
    }

    @Test fun `a small saving says waiting won't help much`() {
        val s = TripInsights.describe("MG Road", listOf(banaswadi), listOf(at(0, 41), at(30, 38), at(120, 37)), now, null, zone)
        assertTrue(s.contains("Waiting won't help much — the most you'd save in the next 2 hours is 4 min."), s)
    }

    @Test fun `summary suggests a later start and calls out the jam`() {
        val s = TripInsights.describe("MG Road", listOf(orr), listOf(at(0, 40), at(45, 31)), now, null, zone)
        assertTrue(s.contains("heavier than usual — about 3 min slower"), s)
        assertTrue(s.contains("The biggest hold-up is 4 min on Outer Ring Road."), s)
        assertTrue(s.contains("leaving at 5:45 PM cuts it to 31 min — 9 min quicker"), s)
    }

    @Test fun `summary with a deadline gives leave-by`() {
        val arrive = now + 120 * 60_000L
        val s = TripInsights.describe("Airport", listOf(banaswadi), listOf(at(0, 35), at(30, 40), at(60, 45), at(75, 50)), now, arrive, zone)
        assertTrue(s.contains("To get there by 7:00 PM, leave by 6:03 PM (46 min drive then)."), s)
        val late = TripInsights.describe("Airport", listOf(banaswadi), listOf(at(0, 35)), now, now + 30 * 60_000L, zone)
        assertTrue(late.contains("Leave now — even then you'd get there around 5:35 PM, after 5:30 PM."), late)
    }

    @Test fun `clock times resolve to the next occurrence`() {
        fun t(s: String) = TripInsights.parseClockTime(s, now, zone)?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime().toString() }
        assertEquals("2026-11-09T18:00", t("6 pm"))
        assertEquals("2026-11-09T18:30", t("6:30pm"))
        assertEquals("2026-11-09T18:00", t("6"))
        assertEquals("2026-11-10T09:00", t("9 am"))
        assertEquals("2026-11-09T19:15", t("19:15"))
        assertNull(t("tomorrow"))
    }

    @Test fun `candidates every fifteen minutes up to the deadline`() {
        assertEquals(9, TripInsights.candidateDepartures(now).size)
        // deadline in 60 min: last start at +40, then +25, +10 (+-5 is too soon) → now, 10, 25, 40
        assertEquals(listOf(0L, 10L, 25L, 40L), TripInsights.candidateDepartures(now, now + 60 * 60_000L).map { (it - now) / 60_000L })
        assertEquals(9, TripInsights.candidateDepartures(now, now + 10 * 3_600_000L).size)
    }
}
