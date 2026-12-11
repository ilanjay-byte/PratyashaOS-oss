package com.agentos.core.nutrition

import com.agentos.core.health.FitnessGoal
import com.agentos.core.health.Intensity
import com.agentos.core.health.WorkoutRecord
import com.agentos.core.health.WorkoutType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorkoutFuelTest {
    private val glimepiride = FoodPrecaution("Glimepiride", setOf(FoodFlag.LOW_SUGAR_RISK, FoodFlag.BLOOD_SUGAR))
    private val metformin = FoodPrecaution("Metformin", setOf(FoodFlag.BLOOD_SUGAR))
    private val hour = 3_600_000L
    private fun w(type: WorkoutType, min: Int, intensity: Intensity = type.defaultIntensity) = WorkoutRecord(type, intensity, 0L, min * 60_000L)

    @Test
    fun `pre-workout snack only with a low-sugar-risk medicine and an empty stomach`() {
        assertTrue(WorkoutFuel.before(listOf(glimepiride), null, 10 * hour).render().contains("haven't eaten in the last 2 hours"))
        assertTrue(WorkoutFuel.before(listOf(glimepiride), 7 * hour, 10 * hour).render().contains("over 2 hours since you last ate"))
        assertTrue(WorkoutFuel.before(listOf(glimepiride), 9 * hour, 10 * hour).lines.isEmpty())
        assertTrue(WorkoutFuel.before(listOf(metformin), null, 10 * hour).lines.isEmpty())
        assertTrue(WorkoutFuel.before(emptyList(), null, 10 * hour).lines.isEmpty())
        assertTrue(WorkoutFuel.before(listOf(glimepiride), null, 10 * hour).render().endsWith(PortionAdvisor.MEDICINE_DISCLAIMER))
    }

    @Test
    fun `post-workout recovery and burned energy`() {
        val run = WorkoutFuel.after(w(WorkoutType.RUN, 40), 72.0, emptyList()).render()
        assertTrue(run.contains("roughly 350 kcal"), run) // (8.3 − 1) × 72 × 40/60
        assertTrue(run.contains("protein within the hour"), run)
        assertTrue(WorkoutFuel.after(w(WorkoutType.STRENGTH, 45), null, emptyList()).render().contains("helps your muscles recover"))
        // A short easy walk: no recovery lecture, just energy when the weight is known.
        val walk = WorkoutFuel.after(w(WorkoutType.WALK, 15), 72.0, emptyList()).lines
        assertTrue(walk.none { it.text.contains("protein") })
        assertTrue(WorkoutFuel.after(w(WorkoutType.WALK, 15), null, emptyList()).lines.isEmpty())
        val med = WorkoutFuel.after(w(WorkoutType.RUN, 30), null, listOf(glimepiride))
        assertTrue(med.mentionsMedicine)
        assertTrue(med.render().contains("keep dropping for hours"))
    }

    private val treats = listOf(
        PortionAdvisor.Treat("1 piece of kaju katli", 63.0, 6.0),
        PortionAdvisor.Treat("1 piece of barfi", 114.0, 12.0),
        PortionAdvisor.Treat("an apple", 104.0, 21.0, fruit = true),
    )
    private fun target(kcal: Double) = EnergyTarget(1650.0, 165.0, 0.0, 0.0, kcal, kcal, 72.0, FitnessGoal.GENERAL_FITNESS, null, false)
    private fun meal(kcal: Double) = EatenMeal("LUNCH", 0L, listOf(EatenItem("Rice", 300.0, Nutrients(kcal = kcal))))

    @Test
    fun `dessert counts the meal on the card`() {
        val roomy = PortionAdvisor.dessert(listOf(meal(500.0)), meal(600.0), emptyList(), emptyList(), target(1800.0), treats).render()
        assertTrue(roomy.startsWith("Yes — about 700 kcal left today even with this meal; 1 piece of barfi is about 114 kcal."), roomy)
        val tight = PortionAdvisor.dessert(listOf(meal(1000.0)), meal(720.0), listOf("rice"), emptyList(), target(1800.0), treats).render()
        assertTrue(tight.contains("A small one fits — about 80 kcal left even with this meal (not counting the rice — no amount yet)"), tight)
        val over = PortionAdvisor.dessert(listOf(meal(1500.0)), meal(500.0), emptyList(), emptyList(), target(1800.0), treats).render()
        assertTrue(over.contains("about 200 kcal over today's target — fruit is the lighter choice: an apple is about 104 kcal"), over)
    }

    @Test
    fun `dessert with a diabetes medicine or with nothing set`() {
        val med = PortionAdvisor.dessert(emptyList(), meal(600.0), emptyList(), listOf(metformin), null, treats)
        assertEquals(1, med.lines.size)
        assertTrue(med.render().contains("With Metformin, keep dessert small — 1 piece of kaju katli (~63 kcal, 6 g sugar)"))
        assertTrue(med.render().endsWith(PortionAdvisor.MEDICINE_DISCLAIMER))
        val none = PortionAdvisor.dessert(emptyList(), meal(600.0), emptyList(), emptyList(), null, treats).render()
        assertTrue(none.startsWith("There's no calorie target or medicine limit set, so it's your call — 1 piece of kaju katli is about 63 kcal."), none)
    }

    @Test
    fun `dessert without a meal on the card talks about today so far`() {
        val r = PortionAdvisor.dessert(listOf(meal(600.0)), null, emptyList(), listOf(metformin), target(1800.0), treats).render()
        assertTrue(r.contains("straight after a meal rather than on its own"), r)
        assertTrue(r.contains("about 1,200 kcal left today with what you've eaten so far"), r)
        assertTrue(!r.contains("this meal"), r)
    }

    @Test
    fun `workout fuel reads in order - what it burned first, then the medicine`() {
        val text = WorkoutFuel.after(w(WorkoutType.RUN, 40), 72.0, listOf(glimepiride)).render()
        assertTrue(text.indexOf("burned roughly") < text.indexOf("With Glimepiride"), text)
    }
}

