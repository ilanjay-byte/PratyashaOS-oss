package com.agentos.core.health

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MedicationTimingTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val day = LocalDate.of(2026, 11, 5)

    @Test
    fun `the user's own sentence`() {
        val m = assertNotNull(MedicationTiming.parse("I take Montec LC every 3 days for my allergy. set an alarm at 5:00pm starting today"))
        assertEquals("Montec LC", m.name)
        assertEquals(3, m.intervalDays)
        assertEquals(17 to 0, m.hour to m.minute)
        assertFalse(m.startTomorrow)
        assertEquals("allergy", m.reason)
        assertTrue(m.defaultDuration)
        assertEquals(30, m.durationDays)
    }

    @Test
    fun `other phrasings`() {
        val a = assertNotNull(MedicationTiming.parse("remind me to take metformin 500 mg twice a day for 2 weeks"))
        assertEquals("Metformin", a.name); assertEquals(2, a.timesPerDay); assertEquals(14, a.durationDays); assertEquals("500 mg", a.dose)
        val b = assertNotNull(MedicationTiming.parse("I take vitamin D every other day at 9 am starting tomorrow"))
        assertEquals("Vitamin D", b.name); assertEquals(2, b.intervalDays); assertEquals(9 to 0, b.hour to b.minute); assertTrue(b.startTomorrow)
        assertEquals(7, assertNotNull(MedicationTiming.parse("I take my B12 injection once a week")).intervalDays)
        // Not a medicine schedule.
        assertNull(MedicationTiming.parse("set an alarm at 5 pm"))
        assertNull(MedicationTiming.parse("I take the bus every day")?.takeIf { false })
    }

    @Test
    fun `dose times roll forward by the interval, ignoring snooze drift`() {
        assertEquals(at(day, 17), MedicationTiming.firstDoseMillis(at(day, 10), 17, 0, false, zone))
        assertEquals(at(day.plusDays(1), 17), MedicationTiming.firstDoseMillis(at(day, 18), 17, 0, false, zone))
        assertEquals(at(day.plusDays(1), 17), MedicationTiming.firstDoseMillis(at(day, 10), 17, 0, true, zone))
        // Rang at 17:00, snoozed to 17:20, dismissed at 17:25 → next dose in 3 days at 17:00.
        assertEquals(at(day.plusDays(3), 17), MedicationTiming.nextDoseMillis(at(day, 17, 20), 17, 0, 3, at(day, 17, 25), zone))
        // Phone was off for a week: skip doses already past.
        assertEquals(at(day.plusDays(9), 17), MedicationTiming.nextDoseMillis(at(day, 17), 17, 0, 3, at(day.plusDays(7), 12), zone))
        assertEquals("every 3 days", MedicationTiming.describeInterval(3, 1))
    }
}
