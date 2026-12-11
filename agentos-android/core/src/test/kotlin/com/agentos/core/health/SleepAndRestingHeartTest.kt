package com.agentos.core.health

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SleepAndRestingHeartTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val nov7 = LocalDate.of(2026, 11, 7)

    @Test
    fun `resting heart rate is the low end of the sleep readings`() {
        // Every 5 minutes 00:15–04:15; mostly 55–65 with a few 49–51 lows.
        val samples = (0 until 48).map { i -> at(nov7, 0, 15) + i * 300_000L to (if (i % 8 == 0) 49 + i % 3 else 55 + i % 10) }
        val r = RestingHeartRate.fromSamples(samples, at(nov7, 0, 14), at(nov7, 4, 17))!!
        assertTrue(r in 49..55, "$r")
        assertNull(RestingHeartRate.fromSamples(samples.take(4), at(nov7, 0), at(nov7, 6)))
        // Zero = not worn; ignored.
        assertNull(RestingHeartRate.fromSamples(List(20) { at(nov7, 1) + it * 300_000L to 0 }, at(nov7, 0), at(nov7, 6)))
    }

    @Test
    fun `baseline needs three earlier days`() {
        assertNull(RestingHeartRate.baseline(listOf(55, 56)))
        assertEquals(56, RestingHeartRate.baseline(listOf(55, 56, 58)))
    }

    @Test
    fun `elevated resting heart rate lowers readiness, missing history costs nothing`() {
        val now = at(LocalDate.of(2026, 11, 10), 8)
        val base = RecoveryModel.evaluate(now, emptyList(), emptyList()).score
        assertEquals(base, RecoveryModel.evaluate(now, emptyList(), emptyList(), restingHeartRates = listOf(58)).score)
        assertEquals(base, RecoveryModel.evaluate(now, emptyList(), emptyList(), restingHeartRates = listOf(55, 56, 55, 57)).score)
        assertEquals(base - 10, RecoveryModel.evaluate(now, emptyList(), emptyList(), restingHeartRates = listOf(55, 56, 55, 61)).score)
        val high = RecoveryModel.evaluate(now, emptyList(), emptyList(), restingHeartRates = listOf(55, 56, 55, 64))
        assertEquals(base - 20, high.score)
        assertTrue(high.reasons.any { "64 bpm is 9 above your usual 55" in it })
    }

    @Test
    fun `summary wording for the real 7 Nov night`() {
        val night = SleepNight(at(nov7, 0, 14), at(nov7, 4, 17), SleepSource.TRACKER)
        val text = SleepSummary.describe(night, SleepStages(182, 61, 0, 0, 40), 51, null, zone)
        assertEquals(
            "You slept 4h 3m, 12:14 AM–4:17 AM (from your watch). 1h 1m deep, 3h 2m light. Sleep score 40/100. " +
                "Resting heart rate 51 bpm. That's under the 7-hour target.",
            text,
        )
        assertTrue(SleepSummary.describe(null, null, null, null, zone).startsWith("I don't have a sleep record"))
    }
}
