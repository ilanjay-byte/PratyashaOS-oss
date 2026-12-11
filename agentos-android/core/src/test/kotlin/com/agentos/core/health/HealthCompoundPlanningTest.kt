package com.agentos.core.health

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HealthCompoundPlanningTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 11, 5)
    private fun at(h: Int, m: Int = 0, d: LocalDate = day) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun span(h1: Int, m1: Int, h2: Int, m2: Int, d: LocalDate = day) = TimeSpan(at(h1, m1, d), at(h2, m2, d))
    private fun clock(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).let { it.toLocalDate() to it.toLocalTime() }

    @Test
    fun `music follows the workout's energy`() {
        assertEquals("energetic workout", WorkoutMusic.categoryFor(WorkoutType.RUN))
        assertEquals("calm workout", WorkoutMusic.categoryFor(WorkoutType.YOGA))
        assertEquals("rock workout", WorkoutMusic.categoryFor(WorkoutType.STRENGTH))
        assertEquals("energetic workout", WorkoutMusic.categoryFor(null))
        assertEquals(listOf("verylow", "low"), WorkoutMusic.jamendoFor(WorkoutType.YOGA).speeds)
        assertTrue("veryhigh" in WorkoutMusic.jamendoFor(WorkoutType.HIIT).speeds)
        assertTrue("rock" in WorkoutMusic.jamendoFor(WorkoutType.STRENGTH).tags)
    }

    @Test
    fun `slot finder skips busy time with buffers and rounds to quarter hours`() {
        // Now 08:05; meetings 08:30–09:30 and 09:45–10:30.
        val slot = WorkoutSlotFinder.find(at(8, 5), 30, listOf(span(8, 30, 9, 30), span(9, 45, 10, 30)), zone)!!
        assertEquals(day to LocalTime.of(10, 45), clock(slot.startMillis))
        assertEquals(day to LocalTime.of(11, 15), clock(slot.endMillis))
        // A gap just big enough (09:30 meeting end + 10 min buffer, 30 min, 10 min before 10:30).
        val fits = WorkoutSlotFinder.find(at(8, 5), 30, listOf(span(8, 30, 9, 30), span(10, 30, 11, 0)), zone)!!
        assertEquals(day to LocalTime.of(9, 45), clock(fits.startMillis))
    }

    @Test
    fun `slot finder moves to tomorrow when today is full and ignores all-day events`() {
        val late = WorkoutSlotFinder.find(at(20, 40), 30, emptyList(), zone)!!
        assertEquals(day.plusDays(1) to LocalTime.of(6, 30), clock(late.startMillis))
        val allDay = TimeSpan(at(0, 0), at(0, 0, day.plusDays(1)))
        assertEquals(day to LocalTime.of(9, 0), clock(WorkoutSlotFinder.find(at(8, 40), 30, listOf(allDay), zone)!!.startMillis))
        assertEquals(day.plusDays(1) to LocalTime.of(6, 30), clock(WorkoutSlotFinder.find(at(8, 40), 30, emptyList(), zone, preferTomorrow = true)!!.startMillis))
        // Two fully booked days → nothing.
        val booked = listOf(span(6, 0, 13, 0), span(13, 0, 21, 0), span(6, 0, 13, 0, day.plusDays(1)), span(13, 0, 21, 0, day.plusDays(1)))
        assertNull(WorkoutSlotFinder.find(at(8, 0), 30, booked, zone))
    }

    private fun night(hours: Double) = SleepNight(0, (hours * 3_600_000).toLong(), SleepSource.TRACKER)

    @Test
    fun `wake time gives the target sleep from now when it's bedtime`() {
        val p = WakeTimePlanner.plan(at(22, 50), listOf(night(7.0)), null, zone)
        assertEquals(6 to 35, p.hour to p.minute) // 22:50 + 15 min to fall asleep + 7.5 h
        assertFalse(p.assumedBedtime); assertFalse(p.constrained); assertFalse(p.catchUp)
        assertEquals(day.plusDays(1), WakeTimePlanner.wakeDate(at(22, 50), zone))
        assertEquals(day, WakeTimePlanner.wakeDate(at(1, 0), zone))
    }

    @Test
    fun `short recent sleep adds catch-up, daytime asks assume a 10 30 bedtime`() {
        val p = WakeTimePlanner.plan(at(15, 0), listOf(night(5.0), night(5.5), night(6.0)), null, zone)
        assertTrue(p.assumedBedtime); assertTrue(p.catchUp)
        assertEquals(6 to 45, p.hour to p.minute) // 22:30 + 15 min + 8 h
        assertTrue("added 30 minutes" in WakeTimePlanner.describe(p, zone))
    }

    @Test
    fun `an early first event caps the wake time and says why`() {
        val event = WakeTimePlanner.FirstEvent("Standup", at(7, 30, day.plusDays(1)))
        val p = WakeTimePlanner.plan(at(23, 0), emptyList(), event, zone)
        assertEquals(6 to 15, p.hour to p.minute) // 07:30 − 75 min
        assertTrue(p.constrained)
        assertTrue("\"Standup\" at 7:30 AM" in WakeTimePlanner.describe(p, zone))
        assertEquals("Good morning. First up: Standup at 7:30 AM.", WakeTimePlanner.morningMessage(p, zone))
        // A later event doesn't change the plan, but is mentioned.
        val relaxed = WakeTimePlanner.plan(at(23, 0), emptyList(), event.copy(startMillis = at(10, 0, day.plusDays(1))), zone)
        assertFalse(relaxed.constrained); assertNotNull(relaxed.firstEvent)
        // An event the day after the wake date is ignored.
        assertNull(WakeTimePlanner.plan(at(23, 0), emptyList(), event.copy(startMillis = at(9, 0, day.plusDays(2))), zone).firstEvent)
    }
}
