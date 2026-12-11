package com.agentos.app.health

import com.agentos.app.data.StepSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StepTimelineTest {
    private fun s(t: Long, c: Long) = StepSampleEntity(timestamp = t, cumulativeSteps = c)

    @Test
    fun `steps between respects the window and reboots`() {
        val samples = listOf(s(0, 100), s(60_000, 200), s(120_000, 350), s(180_000, 20))
        assertEquals(150, StepTimeline.stepsBetween(samples, 60_000, 120_000))
        assertEquals(270, StepTimeline.stepsBetween(samples, 0, 180_000))
    }

    @Test
    fun `timestamps are spread inside the bracketing samples, capped to two minutes`() {
        val ts = StepTimeline.stepTimestamps(listOf(s(0, 0), s(60_000, 120), s(3_600_000, 130)))
        assertEquals(130, ts.size)
        assertTrue(ts.take(120).all { it in 1..60_000 })
        // The 10 steps after a long silent gap land in the 2 minutes before the later sample.
        assertTrue(ts.drop(120).all { it >= 3_600_000 - 120_000 })
    }
}
