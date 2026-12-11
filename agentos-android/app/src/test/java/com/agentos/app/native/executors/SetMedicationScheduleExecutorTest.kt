package com.agentos.app.native.executors

import org.junit.Assert.assertEquals
import org.junit.Test

class SetMedicationScheduleExecutorTest {

    @Test
    fun `once daily gets a single morning dose time`() {
        assertEquals(listOf(9 to 0), doseTimesFor(1))
    }

    @Test
    fun `twice daily spaces morning and evening doses`() {
        assertEquals(listOf(9 to 0, 21 to 0), doseTimesFor(2))
    }

    @Test
    fun `three times daily spaces doses across the day`() {
        assertEquals(listOf(8 to 0, 14 to 0, 20 to 0), doseTimesFor(3))
    }

    @Test
    fun `four times daily spaces doses evenly within an 8am-8pm window`() {
        assertEquals(listOf(8 to 0, 12 to 0, 16 to 0, 20 to 0), doseTimesFor(4))
    }

    @Test
    fun `clamps an out-of-range timesPerDay to the nearest supported value`() {
        // PrescriptionParser already clamps to 1-4 before this ever runs, but this proves the
        // executor's own fallback is real, not just documented, for any other caller.
        assertEquals(doseTimesFor(4), doseTimesFor(9))
        assertEquals(doseTimesFor(1), doseTimesFor(0))
        assertEquals(doseTimesFor(1), doseTimesFor(-3))
    }

    @Test
    fun `every dose-time count produces that many distinct times, no duplicates`() {
        for (timesPerDay in 1..4) {
            val times = doseTimesFor(timesPerDay)
            assertEquals(timesPerDay, times.size)
            assertEquals(times.size, times.toSet().size)
        }
    }
}
