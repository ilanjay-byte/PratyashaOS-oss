package com.agentos.app.native.executors

import com.agentos.app.data.StepSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class FitnessInsightsExecutorTest {

    @Test
    fun `computes steps as the delta between first and last sample`() {
        val samples = listOf(
            StepSampleEntity(timestamp = 1_000, cumulativeSteps = 5_000),
            StepSampleEntity(timestamp = 2_000, cumulativeSteps = 5_120),
            StepSampleEntity(timestamp = 3_000, cumulativeSteps = 5_431),
        )
        assertEquals(431, stepsToday(samples))
    }

    @Test
    fun `returns 0 for an empty sample list`() {
        assertEquals(0, stepsToday(emptyList()))
    }

    @Test
    fun `counts steps on both sides of a mid-day reboot`() {
        // TYPE_STEP_COUNTER resets to 0 on device reboot — steps before the reboot and the
        // post-reboot count both belong to the day (used to clamp the whole day to 0).
        val samples = listOf(
            StepSampleEntity(timestamp = 1_000, cumulativeSteps = 8_000),
            StepSampleEntity(timestamp = 1_500, cumulativeSteps = 8_300),
            StepSampleEntity(timestamp = 2_000, cumulativeSteps = 42), // post-reboot
        )
        assertEquals(342, stepsToday(samples))
    }

    @Test
    fun `a single sample yields 0 steps, not the raw cumulative count`() {
        val samples = listOf(StepSampleEntity(timestamp = 1_000, cumulativeSteps = 12_345))
        assertEquals(0, stepsToday(samples))
    }
}
