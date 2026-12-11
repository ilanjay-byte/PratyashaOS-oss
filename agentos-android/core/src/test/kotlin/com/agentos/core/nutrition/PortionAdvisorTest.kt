package com.agentos.core.nutrition

import com.agentos.core.health.FitnessGoal
import com.agentos.core.health.Intensity
import com.agentos.core.health.MedicationPrecautions
import com.agentos.core.health.WorkoutRecord
import com.agentos.core.health.WorkoutType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortionAdvisorTest {
    private fun item(name: String, grams: Double, kcal: Double = 100.0, carbs: Double? = 10.0, sugar: Double? = null, protein: Double? = 3.0,
                     sodium: Double? = 100.0, satFat: Double? = 1.0) =
        EatenItem(name, grams, Nutrients(kcal = kcal, proteinG = protein, carbsG = carbs, sugarG = sugar, satFatG = satFat, sodiumMg = sodium))

    private fun meal(vararg items: EatenItem, type: String = "LUNCH") = EatenMeal(type, 0L, items.toList())
    private fun rx(drug: String): FoodPrecaution {
        val e = MedicationPrecautions.match(drug).first().entry
        return FoodPrecaution(drug, FoodPrecautions.flagsFor(e.generic, e.drugClass))
    }
    private fun advise(m: EatenMeal?, vararg p: FoodPrecaution, today: List<EatenMeal> = listOfNotNull(m), target: EnergyTarget? = null, workouts: List<WorkoutRecord> = emptyList()) =
        PortionAdvisor.advise(m, today, p.toList(), target, workouts)
    private val run = WorkoutRecord(WorkoutType.RUN, Intensity.MODERATE, 0L, 40 * 60_000L)

    @Test
    fun `drug classes map to food rules`() {
        assertEquals(setOf(FoodFlag.LOW_SUGAR_RISK, FoodFlag.BLOOD_SUGAR), rx("Glimepiride").flags)
        assertEquals(setOf(FoodFlag.BLOOD_SUGAR), rx("Metformin").flags)
        assertEquals(setOf(FoodFlag.VITAMIN_K), rx("Warfarin").flags)
        assertEquals(emptySet(), rx("Apixaban").flags) // a newer blood thinner: no vitamin K rule
        assertEquals(setOf(FoodFlag.SODIUM), rx("Amlodipine").flags)
        assertEquals(setOf(FoodFlag.SODIUM, FoodFlag.POTASSIUM), rx("Telmisartan").flags)
        assertEquals(setOf(FoodFlag.SAT_FAT), rx("Atorvastatin").flags)
        assertEquals(setOf(FoodFlag.THYROID_TIMING), rx("Thyronorm").flags)
        assertEquals(emptySet(), rx("Paracetamol").flags)
    }

    @Test
    fun `low-sugar risk - low-carb meal, stricter on a workout day`() {
        val egg = meal(item("Egg", 100.0, carbs = 1.0))
        assertTrue(advise(egg, rx("Glimepiride")).lines.single { it.kind == AdviceKind.MEDICINE }.text.contains("can let your blood sugar drop"))
        val mid = meal(item("Upma", 200.0, carbs = 38.0))
        assertTrue(advise(mid, rx("Glimepiride")).lines.none { it.text.contains("blood sugar drop") })
        assertTrue(advise(mid, rx("Glimepiride"), workouts = listOf(run)).lines.any { it.text.contains("on a workout day") })
        assertTrue(advise(egg, rx("Metformin")).lines.none { it.text.contains("drop") }) // metformin alone: no low-sugar warning
    }

    @Test
    fun `blood sugar - sugary or carb-heavy meal names the staple`() {
        val sweet = meal(item("Kaju katli", 60.0, carbs = 32.0, sugar = 28.0))
        assertTrue(advise(sweet, rx("Metformin")).lines.single().text.contains("28 g of sugar"))
        val heavy = meal(item("Rice", 300.0, carbs = 84.0), item("Dal", 150.0, carbs = 29.0))
        assertTrue(advise(heavy, rx("Metformin")).lines.single().text.contains("mostly rice"))
        assertTrue(advise(heavy).lines.isEmpty()) // no medicine, no medicine line
    }

    @Test
    fun `sodium - meal over 800 mg names the main source and the day total`() {
        val m = meal(item("Papad", 20.0, sodium = 700.0), item("Dal", 150.0, sodium = 460.0))
        val line = advise(m, rx("Amlodipine")).lines.single().text
        assertTrue(line.contains("1,160 mg of sodium, mostly from the papad"), line)
        assertTrue(line.contains("you're at 1,160"), line)
        assertTrue(advise(meal(item("Dal", 150.0, sodium = 460.0)), rx("Amlodipine")).lines.isEmpty())
    }

    @Test
    fun `potassium, vitamin K, thyroid timing`() {
        assertTrue(advise(meal(item("Banana", 240.0)), rx("Telmisartan")).lines.any { it.text.startsWith("Banana is high in potassium") })
        assertTrue(advise(meal(item("Banana", 120.0)), rx("Telmisartan")).lines.none { it.text.contains("potassium") })
        val greens = advise(meal(item("Palak paneer", 200.0)), rx("Warfarin")).lines.single().text
        assertTrue(greens.contains("keep how much greens you eat about the same"), greens)
        assertFalse(greens.contains("avoid", ignoreCase = true))
        assertTrue(advise(meal(item("Idli", 76.0), type = "BREAKFAST"), rx("Thyronorm")).lines.single().text.contains("empty stomach"))
        assertTrue(advise(meal(item("Rice", 158.0)), rx("Thyronorm")).lines.isEmpty())
    }

    @Test
    fun `saturated fat fires once, when the day crosses 20 g`() {
        val first = meal(item("Paneer butter masala", 240.0, satFat = 14.0))
        val second = meal(item("Kaju katli", 60.0, satFat = 7.0))
        assertTrue(advise(second, rx("Atorvastatin"), today = listOf(first, second)).lines.single().text.contains("21 g today"))
        val third = meal(item("Ghee rice", 100.0, satFat = 3.0))
        assertTrue(advise(third, rx("Atorvastatin"), today = listOf(first, second, third)).lines.isEmpty())
    }

    @Test
    fun `every medicine line gets the medicine disclaimer`() {
        val r = advise(meal(item("Egg", 100.0, carbs = 1.0)), rx("Glimepiride"))
        assertTrue(r.render().endsWith(PortionAdvisor.MEDICINE_DISCLAIMER))
        val plain = PortionAdvisor.advise(null, emptyList(), emptyList(), target(FitnessGoal.GENERAL_FITNESS), emptyList())
        assertTrue(plain.render().endsWith(PortionAdvisor.GENERAL_DISCLAIMER))
        assertFalse(plain.mentionsMedicine)
    }

    private fun target(goal: FitnessGoal, floor: Boolean = false) = EnergyTarget(1650.0, 165.0, 0.0, 0.0, 1815.0, if (floor) 1500.0 else 1815.0, 72.0, goal, null, floor)

    @Test
    fun `energy - over target only nudges on weight loss, never below the floor`() {
        val big = meal(item("Biryani", 600.0, kcal = 2100.0))
        assertTrue(advise(big, target = target(FitnessGoal.WEIGHT_LOSS)).lines.any { it.text.contains("over today's") })
        assertTrue(advise(big, target = target(FitnessGoal.GENERAL_FITNESS)).lines.none { it.kind == AdviceKind.ENERGY })
        assertTrue(advise(big, target = target(FitnessGoal.WEIGHT_LOSS, floor = true)).lines.none { it.kind == AdviceKind.ENERGY })
    }

    @Test
    fun `protein on strength days and refuelling after a hard workout`() {
        val light = meal(item("Poha", 200.0, protein = 8.0, carbs = 30.0))
        val gym = WorkoutRecord(WorkoutType.STRENGTH, Intensity.MODERATE, 0L, 45 * 60_000L)
        assertTrue(advise(light, workouts = listOf(gym)).lines.any { it.kind == AdviceKind.PROTEIN })
        val hiit = WorkoutRecord(WorkoutType.HIIT, Intensity.HARD, 0L, 25 * 60_000L)
        assertTrue(advise(light, workouts = listOf(hiit)).lines.any { it.kind == AdviceKind.WORKOUT })
        // With a low-sugar-risk medicine the medicine line covers it; no duplicate workout line.
        assertTrue(advise(light, rx("Glimepiride"), workouts = listOf(hiit)).lines.none { it.kind == AdviceKind.WORKOUT })
    }

    @Test
    fun `whole-day view - what's left and what to keep an eye on`() {
        val lunch = meal(item("Rice", 300.0, kcal = 390.0, protein = 8.0, sodium = 1500.0))
        val r = advise(null, rx("Amlodipine"), rx("Glimepiride"), today = listOf(lunch), target = target(FitnessGoal.GENERAL_FITNESS))
        val text = r.render()
        assertTrue(text.contains("keep the rest of today under about 500 mg"), text)
        assertTrue(text.contains("don't skip carbs at dinner"), text)
        assertTrue(text.contains("1,425 kcal left"), text)
        assertTrue(text.contains("64 g still to go"), text)
    }
}
