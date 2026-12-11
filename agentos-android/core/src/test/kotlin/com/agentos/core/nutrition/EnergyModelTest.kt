package com.agentos.core.nutrition

import com.agentos.core.health.FitnessGoal
import com.agentos.core.health.Intensity
import com.agentos.core.health.WorkoutRecord
import com.agentos.core.health.WorkoutType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EnergyModelTest {
    private val year = 2026
    private val male = BodyProfile(weightKg = 72.0, heightCm = 175.0, birthYear = 1992, sex = Sex.MALE)
    private val female = BodyProfile(weightKg = 55.0, heightCm = 160.0, birthYear = 1996, sex = Sex.FEMALE)

    private fun workout(type: WorkoutType, minutes: Int, intensity: Intensity = type.defaultIntensity, steps: Int? = null) =
        WorkoutRecord(type, intensity, 0L, minutes * 60_000L, steps = steps)

    private fun near(expected: Double, actual: Double, tol: Double = 0.5) =
        assertTrue(kotlin.math.abs(expected - actual) <= tol, "expected $expected, got $actual")

    // --- profile parsing ---------------------------------------------------------------------

    @Test
    fun `parses a full profile sentence`() {
        val p = BodyProfile.parse("I'm 34, male, 175 cm and 72 kg", year)
        assertEquals(72.0, p.weightKg)
        assertEquals(175.0, p.heightCm)
        assertEquals(1992, p.birthYear)
        assertEquals(Sex.MALE, p.sex)
        assertTrue(p.complete)
    }

    @Test
    fun `parses pounds, feet and inches, female`() {
        val p = BodyProfile.parse("I am a 29 year old woman, 5 ft 4 and I weigh 130 pounds", year)
        near(59.0, p.weightKg!!, 0.1)
        near(162.6, p.heightCm!!, 0.1)
        assertEquals(1997, p.birthYear)
        assertEquals(Sex.FEMALE, p.sex)
    }

    @Test
    fun `partial updates keep earlier fields`() {
        val merged = BodyProfile.parse("I weigh 70 kg", year).mergedWith(BodyProfile.parse("I'm 40", year))
        assertEquals(70.0, merged.weightKg)
        assertEquals(1986, merged.birthYear)
        assertEquals(listOf("height", "sex"), merged.missing())
        val updated = merged.mergedWith(BodyProfile.parse("my weight is 68 kg", year))
        assertEquals(68.0, updated.weightKg)
        assertEquals(1986, updated.birthYear)
    }

    @Test
    fun `implausible numbers are dropped`() {
        val p = BodyProfile.parse("I weigh 7 kg and I'm 300 cm", year)
        assertNull(p.weightKg)
        assertNull(p.heightCm)
    }

    @Test
    fun `I'm 72 kg is weight, not age`() {
        val p = BodyProfile.parse("I'm 72 kg", year)
        assertEquals(72.0, p.weightKg)
        assertNull(p.birthYear)
    }

    // --- energy ------------------------------------------------------------------------------

    @Test
    fun `Mifflin-St Jeor resting energy`() {
        // 10·72 + 6.25·175 − 5·34 + 5 = 1648.75
        near(1648.75, EnergyModel.restingKcal(male, year)!!)
        // 10·55 + 6.25·160 − 5·30 − 161 = 1239
        near(1239.0, EnergyModel.restingKcal(female, year)!!)
    }

    @Test
    fun `incomplete profile gives no target`() {
        assertNull(EnergyModel.target(male.copy(sex = null), FitnessGoal.GENERAL_FITNESS, 5000, emptyList(), year))
    }

    @Test
    fun `maintenance adds digestion, steps and workouts`() {
        val run = workout(WorkoutType.RUN, 30, steps = 4500)
        val t = assertNotNull(EnergyModel.target(male, FitnessGoal.GENERAL_FITNESS, 10_500, listOf(run), year))
        near(164.9, t.foodThermicKcal)
        // 6,000 steps outside the run × 0.0005 × 72
        near(216.0, t.stepKcal)
        // (8.3 − 1) × 72 × 0.5 h
        near(262.8, t.workoutKcal)
        near(1648.75 + 164.9 + 216.0 + 262.8, t.maintenanceKcal, 1.0)
        assertEquals(t.maintenanceKcal, t.targetKcal)
        near(72.0, t.proteinTargetG)
    }

    @Test
    fun `walk without its own step count isn't double counted`() {
        val walk = workout(WorkoutType.WALK, 40)
        val t = assertNotNull(EnergyModel.target(male, FitnessGoal.GENERAL_FITNESS, 4000, listOf(walk), year))
        assertEquals(0.0, t.stepKcal)
    }

    @Test
    fun `weight loss deficit is 15 percent, capped at 500`() {
        val t = assertNotNull(EnergyModel.target(male, FitnessGoal.WEIGHT_LOSS, 6000, emptyList(), year))
        near(t.maintenanceKcal * 0.85, t.targetKcal)
        val big = male.copy(weightKg = 140.0, heightCm = 190.0)
        val tb = assertNotNull(EnergyModel.target(big, FitnessGoal.WEIGHT_LOSS, 15_000, emptyList(), year))
        near(tb.maintenanceKcal - 500, tb.targetKcal)
    }

    @Test
    fun `no deficit on a hard workout day`() {
        val hiit = workout(WorkoutType.HIIT, 25, Intensity.HARD)
        val t = assertNotNull(EnergyModel.target(male, FitnessGoal.WEIGHT_LOSS, 3000, listOf(hiit), year))
        assertEquals(t.maintenanceKcal, t.targetKcal)
        assertTrue(t.adjustmentNote!!.contains("hard workout"))
    }

    @Test
    fun `floor is never crossed`() {
        val small = BodyProfile(weightKg = 42.0, heightCm = 150.0, birthYear = 1956, sex = Sex.FEMALE)
        val t = assertNotNull(EnergyModel.target(small, FitnessGoal.WEIGHT_LOSS, 0, emptyList(), year))
        assertEquals(EnergyModel.FLOOR_FEMALE_KCAL, t.targetKcal)
        assertTrue(t.floorApplied)
    }

    @Test
    fun `strength goal adds surplus and protein`() {
        val t = assertNotNull(EnergyModel.target(male, FitnessGoal.STRENGTH, 5000, emptyList(), year))
        near(t.maintenanceKcal * 1.05, t.targetKcal)
        near(115.2, t.proteinTargetG)
        assertFalse(t.floorApplied)
    }

    @Test
    fun `summary text`() {
        val t = assertNotNull(EnergyModel.target(male, FitnessGoal.GENERAL_FITNESS, 0, emptyList(), year))
        val eaten = Nutrients(kcal = 700.0, proteinG = 22.0)
        val text = NutritionSummary.today(t, eaten, 1)
        assertTrue(text.startsWith("You've had 700 of today's 1,814 kcal across 1 meal (1,114 left)"), text)
        assertTrue(text.contains("Protein 22 of 72 g"), text)
        assertTrue(NutritionSummary.today(t, Nutrients(), 0).startsWith("Nothing logged yet today."))
    }

    @Test
    fun `atwater check`() {
        assertEquals(false, Nutrients(kcal = 486.0, proteinG = 7.2, carbsG = 70.1, fatG = 19.6).atwaterMismatch())
        assertEquals(true, Nutrients(kcal = 86.0, proteinG = 7.2, carbsG = 70.1, fatG = 19.6).atwaterMismatch())
        assertNull(Nutrients(kcal = 86.0).atwaterMismatch())
    }
}
