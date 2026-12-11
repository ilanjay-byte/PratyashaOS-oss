package com.agentos.core.travel

import com.agentos.core.health.TimeSpan
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LeaveNowWorkoutTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(h: Int, m: Int = 0, day: Int = 9) = ZonedDateTime.of(2026, 11, day, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private fun clock(ms: Long) = TripInsights.clock(ms, zone)

    @Test fun `slot goes before the trip when there's room`() {
        // Now 12:00, a meeting 13:00–14:00, leave 17:05 for an 18:00 event.
        val slot = LeaveNowWorkout.workoutSlot(at(12), 30, listOf(TimeSpan(at(13), at(14))), at(17, 5), at(19), 45 * 60, zone)!!
        assertEquals("12:15 PM", clock(slot.startMillis)) // before the meeting, 10-min buffers
    }

    @Test fun `slot keeps clear of getting ready and the drive home`() {
        // Busy 12:00–16:30; leaving 17:05 needs the walk done by 16:35 (20 min ready + 10 buffer) → no room before.
        val busy = listOf(TimeSpan(at(12), at(16, 30)))
        val slot = LeaveNowWorkout.workoutSlot(at(11, 50), 30, busy, at(17, 5), at(19), 45 * 60, zone)!!
        // After the event (19:00) + 45 min drive + 10 min buffer → 19:55, rounded to 20:00.
        assertEquals("8:00 PM", clock(slot.startMillis))
    }

    @Test fun `no slot today returns null rather than tomorrow`() {
        val busy = listOf(TimeSpan(at(12), at(16, 30)))
        assertNull(LeaveNowWorkout.workoutSlot(at(11, 50), 30, busy, at(17, 5), at(20, 30), 45 * 60, zone))
    }

    @Test fun `card wording with a workout before leaving`() {
        val s = LeaveNowWorkout.describe(
            LeaveNowWorkout.Card("Dentist", at(18), at(17, 5), 45, "Outer Ring Road", 6, "30-min easy Walk", TimeSpan(at(15, 30), at(16))),
            zone,
        )
        assertEquals(
            "Dentist at 6:00 PM: leave by 5:05 PM — 45 min drive via Outer Ring Road, traffic heavier than usual right now. " +
                "You're free at 3:30 PM for today's 30-min easy Walk, done in time to get ready. " +
                "Approve to add it to your calendar, set a 5:05 PM leave alarm and see the route.",
            s,
        )
    }

    @Test fun `card wording without a workout gives the reason`() {
        val s = LeaveNowWorkout.describe(
            LeaveNowWorkout.Card("Dentist", at(18), at(17, 5), 45, null, null, null, null, "You've already worked out today."),
            zone,
        )
        assertTrue(s.endsWith("You've already worked out today. Approve to set a 5:05 PM leave alarm and see the route."), s)
    }

    @Test fun `card says which drive is the forecast when traffic now differs`() {
        // The live F34 card, 2026-12-04: 48 min right now (8 over usual), 34 min forecast for 10:37.
        val s = LeaveNowWorkout.describe(
            LeaveNowWorkout.Card("Test", at(11, 27), at(10, 37), 34, "Mahadevapura Outer Ring Road", 8, null, null, nowDriveMinutes = 48),
            zone,
        )
        assertTrue(
            s.startsWith("Test at 11:27 AM: leave by 10:37 AM — 34 min drive then via Mahadevapura Outer Ring Road. " +
                "Traffic is heavier than usual right now (48 min if you left now). Approve"),
            s,
        )
        // Same drive either way: the old single sentence.
        val same = LeaveNowWorkout.describe(
            LeaveNowWorkout.Card("Test", at(11, 27), at(10, 37), 34, null, 8, null, null, nowDriveMinutes = 34),
            zone,
        )
        assertTrue(same.startsWith("Test at 11:27 AM: leave by 10:37 AM — 34 min drive, traffic heavier than usual right now."), same)
    }
}
