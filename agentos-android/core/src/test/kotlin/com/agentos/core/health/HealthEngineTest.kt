package com.agentos.core.health

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HealthEngineTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val hour = 3_600_000L
    private val day = 24 * hour

    /** Wednesday 2026-11-04 09:00 IST. */
    private val now = LocalDate.of(2026, 11, 4).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

    private fun workout(endHoursAgo: Double, minutes: Int, type: WorkoutType = WorkoutType.RUN, intensity: Intensity = Intensity.MODERATE): WorkoutRecord {
        val end = now - (endHoursAgo * hour).toLong()
        return WorkoutRecord(type, intensity, end - minutes * 60_000L, end)
    }

    private fun sleep(hours: Double, wokeHoursAgo: Double = 1.0): SleepNight {
        val end = now - (wokeHoursAgo * hour).toLong()
        return SleepNight(end - (hours * hour).toLong(), end, SleepSource.LOGGED)
    }

    // --- RecoveryModel ---------------------------------------------------------------------

    @Test
    fun `well slept, no recent hard work is READY`() {
        val r = RecoveryModel.evaluate(now, listOf(workout(50.0, 30)), listOf(sleep(8.0)), zone = zone)
        assertEquals(ReadinessLevel.READY, r.level)
        assertEquals(100, r.score)
    }

    @Test
    fun `short sleep plus a hard session yesterday is REST`() {
        val r = RecoveryModel.evaluate(now, listOf(workout(14.0, 45, intensity = Intensity.HARD)), listOf(sleep(4.5)), zone = zone)
        assertEquals(ReadinessLevel.REST, r.level)
        assertTrue(r.reasons.any { "4h 30m" in it })
        assertTrue(r.reasons.any { "hard run" in it })
    }

    @Test
    fun `missing sleep never costs points`() {
        val r = RecoveryModel.evaluate(now, listOf(workout(50.0, 30)), emptyList(), zone = zone)
        assertEquals(100, r.score)
        assertNull(r.lastNightSleepHours)
        assertTrue(r.reasons.any { "No sleep recorded" in it })
    }

    @Test
    fun `ACWR only applies with 14+ days of history and flags a spike`() {
        // 3 weeks ago: light; this week: a lot.
        val history = listOf(workout(24.0 * 20, 30), workout(24.0 * 16, 30)) +
            (1..5).map { workout(24.0 * it + 3, 60, intensity = Intensity.MODERATE) }
        val r = RecoveryModel.evaluate(now, history, listOf(sleep(8.0)), zone = zone)
        assertNotNull(r.acuteChronicRatio)
        assertTrue(r.acuteChronicRatio!! > 1.5)
        assertTrue(r.reasons.any { "4-week average" in it })

        val short = RecoveryModel.evaluate(now, listOf(workout(30.0, 60), workout(60.0, 60)), listOf(sleep(8.0)), zone = zone)
        assertNull(short.acuteChronicRatio)
    }

    @Test
    fun `consecutive days counts back from yesterday when nothing today`() {
        val streak = RecoveryModel.consecutiveTrainingDays(now, listOf(workout(14.0, 30), workout(38.0, 30), workout(62.0, 30)), zone)
        assertEquals(3, streak)
    }

    @Test
    fun `an antibiotic course caps readiness below MODERATE`() {
        val abx = ActivePrecaution("amoxicillin", setOf(PrecautionFlag.ACUTE_INFECTION))
        val r = RecoveryModel.evaluate(now, listOf(workout(50.0, 30)), listOf(sleep(8.0)), listOf(abx), zone)
        assertEquals(ReadinessLevel.REST, r.level)
    }

    // --- WorkoutRecommender ----------------------------------------------------------------

    @Test
    fun `REST readiness recommends a rest day with gentle movement`() {
        val plan = WorkoutRecommender.recommend(now, FitnessGoal.GENERAL_FITNESS,
            listOf(workout(14.0, 45, intensity = Intensity.HARD)), listOf(sleep(4.0)), stepsToday = 500, zone = zone)
        assertTrue(plan.isRestDay)
        assertEquals(Intensity.EASY, plan.intensity)
        assertEquals(WorkoutType.WALK, plan.type)
        assertTrue(plan.headline.startsWith("Take a rest day"))
    }

    @Test
    fun `endurance goal and full recovery suggests an interval session in the user's own sport`() {
        val history = listOf(
            workout(24.0 * 3, 40, WorkoutType.CYCLE),
            workout(24.0 * 5, 40, WorkoutType.CYCLE),
            workout(24.0 * 9, 30, WorkoutType.RUN),
        )
        val plan = WorkoutRecommender.recommend(now, FitnessGoal.ENDURANCE, history, listOf(sleep(8.0)), 3000, zone = zone)
        assertFalse(plan.isRestDay)
        assertEquals(WorkoutType.CYCLE, plan.type, "favourite cardio type from history")
        assertEquals(Intensity.HARD, plan.intensity)
        assertTrue(plan.headline.contains("interval cycle"))
    }

    @Test
    fun `strength behind target and recovered picks strength`() {
        val history = listOf(workout(30.0, 40, WorkoutType.WALK, Intensity.MODERATE), workout(54.0, 40, WorkoutType.WALK, Intensity.MODERATE))
        val plan = WorkoutRecommender.recommend(now, FitnessGoal.STRENGTH, history, listOf(sleep(8.0)), null, zone = zone)
        assertEquals(WorkoutType.STRENGTH, plan.type)
    }

    @Test
    fun `strength within 48h is skipped in favour of cardio`() {
        val history = listOf(workout(20.0, 45, WorkoutType.STRENGTH))
        val plan = WorkoutRecommender.recommend(now, FitnessGoal.STRENGTH, history, listOf(sleep(8.0)), null, zone = zone)
        assertEquals(WorkoutCategory.CARDIO, plan.type.category)
    }

    @Test
    fun `MODERATE readiness never yields HARD`() {
        val plan = WorkoutRecommender.recommend(now, FitnessGoal.ENDURANCE, listOf(workout(24.0 * 4, 30, WorkoutType.RUN)),
            listOf(sleep(5.5)), null, zone = zone)
        assertEquals(ReadinessLevel.MODERATE, plan.readiness.level)
        assertTrue(plan.intensity <= Intensity.MODERATE)
        val rested = WorkoutRecommender.recommend(now, FitnessGoal.STRENGTH, listOf(workout(24.0 * 4, 30, WorkoutType.YOGA, Intensity.EASY)),
            listOf(sleep(8.0)), null, zone = zone)
        val tired = WorkoutRecommender.recommend(now, FitnessGoal.STRENGTH, listOf(workout(24.0 * 4, 30, WorkoutType.YOGA, Intensity.EASY)),
            listOf(sleep(5.5)), null, zone = zone)
        assertTrue(tired.durationMinutes < rested.durationMinutes, "MODERATE readiness should shorten the session")
    }

    @Test
    fun `medication precautions only ever make the plan easier`() {
        val history = listOf(workout(24.0 * 3, 40, WorkoutType.RUN), workout(24.0 * 5, 40, WorkoutType.RUN))
        val baseline = WorkoutRecommender.recommend(now, FitnessGoal.ENDURANCE, history, listOf(sleep(8.0)), null, zone = zone)
        assertEquals(Intensity.HARD, baseline.intensity)
        for (flag in PrecautionFlag.entries) {
            val plan = WorkoutRecommender.recommend(now, FitnessGoal.ENDURANCE, history, listOf(sleep(8.0)), null,
                listOf(ActivePrecaution("x", setOf(flag))), zone)
            assertTrue(plan.intensity <= baseline.intensity, "$flag raised intensity")
            assertTrue(plan.intensity <= flag.intensityCap, "$flag cap not applied")
            assertFalse(plan.type in flag.excludedTypes, "$flag excluded type ${plan.type} still recommended")
            assertTrue(plan.durationMinutes <= baseline.durationMinutes || plan.intensity < baseline.intensity, "$flag made it longer at same intensity")
            assertTrue(flag.caution in plan.cautions)
        }
    }

    @Test
    fun `fluoroquinolone swaps running for a non-excluded type`() {
        val history = listOf(workout(24.0 * 3, 40, WorkoutType.RUN))
        val plan = WorkoutRecommender.recommend(now, FitnessGoal.ENDURANCE, history, listOf(sleep(8.0)), null,
            listOf(ActivePrecaution("ciprofloxacin", setOf(PrecautionFlag.ACUTE_INFECTION, PrecautionFlag.TENDON_RISK))), zone)
        assertFalse(plan.type == WorkoutType.RUN)
        assertEquals(Intensity.EASY, plan.intensity)
    }

    @Test
    fun `weekly progress counts vigorous double and easy half from Monday`() {
        val monday = LocalDate.of(2026, 11, 2).atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
        val lastSunday = monday - day
        val ws = listOf(
            WorkoutRecord(WorkoutType.RUN, Intensity.HARD, monday, monday + 20 * 60_000L),
            WorkoutRecord(WorkoutType.WALK, Intensity.EASY, monday + day, monday + day + 40 * 60_000L),
            WorkoutRecord(WorkoutType.STRENGTH, Intensity.MODERATE, monday + day, monday + day + 30 * 60_000L),
            WorkoutRecord(WorkoutType.RUN, Intensity.MODERATE, lastSunday, lastSunday + 60 * 60_000L),
        )
        val p = WorkoutRecommender.weeklyProgress(now, ws, FitnessGoal.GENERAL_FITNESS, zone)
        assertEquals(60, p.cardioMinutes) // 20*2 + 40*0.5
        assertEquals(1, p.strengthSessions)
        assertEquals(5, p.daysLeft) // Wednesday
    }

    // --- MedicationPrecautions -------------------------------------------------------------

    @Test
    fun `matches generics, brands, combination drugs and OCR typos`() {
        assertEquals("metformin", MedicationPrecautions.match("Metformin").single().entry.generic)
        assertEquals("atorvastatin", MedicationPrecautions.match("AVAS").single().entry.generic)
        assertEquals("telmisartan", MedicationPrecautions.match("Tab. Telma 40").single().entry.generic)
        val combo = MedicationPrecautions.match("Montelukast/Levocetirizine").map { it.entry.generic }
        assertEquals(listOf("montelukast", "levocetirizine"), combo)
        val typo = MedicationPrecautions.match("Atorvastatim").single()
        assertEquals("atorvastatin", typo.entry.generic)
        assertFalse(typo.exact)
        assertTrue(MedicationPrecautions.match("Pantoprazole").isEmpty())
        assertTrue(MedicationPrecautions.match("Shelcal").isEmpty())
    }

    @Test
    fun `every test-set drug that carries an exercise implication is matched`() {
        val names = listOf("Aceclofenac", "Amlodipine", "Amoxicillin", "Atorvastatin", "Azithromycin", "Cetirizine",
            "Glimepiride", "Losartan", "Metformin", "Naproxen", "Nitrofurantoin", "Paracetamol", "Telmisartan")
        for (n in names) assertTrue(MedicationPrecautions.match(n).isNotEmpty(), n)
        assertTrue(PrecautionFlag.HYPOGLYCEMIA_RISK in MedicationPrecautions.match("Glimepiride").single().entry.flags)
    }

    @Test
    fun `combine takes the strictest cap and the union of exclusions`() {
        val c = MedicationPrecautions.combine(listOf(
            ActivePrecaution("a", setOf(PrecautionFlag.STATIN)),
            ActivePrecaution("b", setOf(PrecautionFlag.BETA_BLOCKER, PrecautionFlag.BLOOD_PRESSURE)),
        ))
        assertEquals(Intensity.MODERATE, c.intensityCap)
        assertTrue(WorkoutType.HIIT in c.excludedTypes)
        assertTrue(c.heartRateUnreliable)
        assertEquals(3, c.cautions.size)
    }

    // --- SleepEstimator --------------------------------------------------------------------

    private fun at(date: LocalDate, h: Int, m: Int = 0) = date.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `estimates a night from screen-off with a brief wake-up subtracted`() {
        val wake = LocalDate.of(2026, 11, 4)
        val eve = wake.minusDays(1)
        val events = listOf(
            ScreenEvent(at(eve, 18, 0), true),
            ScreenEvent(at(eve, 23, 0), false),
            ScreenEvent(at(wake, 3, 0), true), // 3-minute check
            ScreenEvent(at(wake, 3, 3), false),
            ScreenEvent(at(wake, 6, 30), true),
        )
        val night = SleepEstimator.estimateNight(wake, events, emptyList(), zone)
        assertNotNull(night)
        assertEquals(at(eve, 23, 0), night.startMillis)
        assertEquals(at(wake, 6, 30), night.endMillis)
        assertEquals(1, night.interruptions)
        assertEquals(7.5 - 0.05, night.hours, 0.001)
    }

    @Test
    fun `steps split the night - a long walk is not sleep`() {
        val wake = LocalDate.of(2026, 11, 4)
        val eve = wake.minusDays(1)
        val events = listOf(ScreenEvent(at(eve, 22, 0), false), ScreenEvent(at(wake, 7, 0), true))
        // Walking around 01:00-01:30.
        val steps = (0 until 30).map { at(wake, 1, 0) + it * 60_000L }
        val night = SleepEstimator.estimateNight(wake, events, steps, zone)
        assertNotNull(night)
        assertEquals(at(wake, 1, 29), night.startMillis) // the longer block, after the walk
    }

    @Test
    fun `no screen data means no estimate`() {
        assertNull(SleepEstimator.estimateNight(LocalDate.of(2026, 11, 4), emptyList(), emptyList(), zone))
    }

    @Test
    fun `a block starting after 6am is not last night's sleep`() {
        val wake = LocalDate.of(2026, 11, 4)
        val events = listOf(ScreenEvent(at(wake, 7, 0), false), ScreenEvent(at(wake, 12, 0), true))
        assertNull(SleepEstimator.estimateNight(wake, events, emptyList(), zone))
    }

    @Test
    fun `a phone left idle all evening and morning is not a night's sleep`() {
        // Real 2026-11-05/06 data: untouched 18:46 → 10:17 (no steps) became "16h 38m of sleep".
        val wake = LocalDate.of(2026, 11, 6)
        val eve = wake.minusDays(1)
        val events = listOf(ScreenEvent(at(eve, 18, 46), false), ScreenEvent(at(wake, 10, 17), true))
        assertNull(SleepEstimator.estimateNight(wake, events, emptyList(), zone))
        // A long but real night (22:00 → 10:30, 12.5 h) is still believed.
        val long = listOf(ScreenEvent(at(eve, 22, 0), false), ScreenEvent(at(wake, 10, 30), true))
        assertNotNull(SleepEstimator.estimateNight(wake, long, emptyList(), zone))
    }

    // --- WorkoutAutoDetector ---------------------------------------------------------------

    private fun steps(start: Long, minutes: Int, spm: Int) = (0 until minutes * spm).map { start + it * 60_000L / spm }

    @Test
    fun `detects running, walking and a low-step session`() {
        val s = now
        val run = WorkoutAutoDetector.detect(s, s + 30 * 60_000L, steps(s, 30, 165))
        assertEquals(WorkoutType.RUN, run.type)
        assertEquals(Intensity.HARD, run.intensity)
        val walk = WorkoutAutoDetector.detect(s, s + 30 * 60_000L, steps(s, 30, 110))
        assertEquals(WorkoutType.WALK, walk.type)
        assertEquals(Intensity.MODERATE, walk.intensity)
        val gym = WorkoutAutoDetector.detect(s, s + 45 * 60_000L, steps(s, 3, 60))
        assertEquals(WorkoutType.OTHER, gym.type)
        assertFalse(gym.confident)
    }

    // --- HeartRateMeasurement --------------------------------------------------------------

    @Test
    fun `parses uint8 and uint16 heart rate with contact, energy and RR`() {
        val simple = HeartRateMeasurement.parse(byteArrayOf(0x00, 72))!!
        assertEquals(72, simple.bpm)
        assertNull(simple.skinContact)

        // flags: uint16 HR | contact supported+detected | energy | RR
        val flags = (0x01 or 0x02 or 0x04 or 0x08 or 0x10).toByte()
        val bytes = byteArrayOf(flags, 0x2C, 0x01, 0x10, 0x00, 0x00, 0x04, 0x00, 0x02)
        val full = HeartRateMeasurement.parse(bytes)!!
        assertEquals(300, full.bpm)
        assertEquals(true, full.skinContact)
        assertEquals(16, full.energyExpendedKj)
        assertEquals(listOf(1000, 500), full.rrIntervalsMs)
    }

    @Test
    fun `truncated payloads return null`() {
        assertNull(HeartRateMeasurement.parse(byteArrayOf()))
        assertNull(HeartRateMeasurement.parse(byteArrayOf(0x01, 0x2C)))
    }

    @Test
    fun `aggregate skips no-contact readings`() {
        val agg = HeartRateAggregate()
        agg.add(HeartRateMeasurement(120, true, null, emptyList()))
        agg.add(HeartRateMeasurement(200, false, null, emptyList()))
        agg.add(HeartRateMeasurement(140, null, null, emptyList()))
        assertEquals(130, agg.average)
        assertEquals(140, agg.max)
    }

    @Test
    fun `a new user with no history gets a short, at-most-moderate first session`() {
        val plan = WorkoutRecommender.recommend(now, FitnessGoal.WEIGHT_LOSS, emptyList(), listOf(sleep(8.0)), 0, zone = zone)
        assertTrue(plan.durationMinutes <= WorkoutRecommender.BEGINNER_MAX_MINUTES)
        assertTrue(plan.intensity <= Intensity.MODERATE)
    }
}
