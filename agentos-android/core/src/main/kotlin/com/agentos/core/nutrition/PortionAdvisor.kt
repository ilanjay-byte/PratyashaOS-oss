package com.agentos.core.nutrition

import com.agentos.core.health.FitnessGoal
import com.agentos.core.health.Intensity
import com.agentos.core.health.WorkoutCategory
import com.agentos.core.health.WorkoutRecord
import kotlin.math.roundToInt

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 5 — what a confirmed medicine means for food. Keyed by the generic
 * name in MedicationPrecautions' table (the same user-confirmed health_precaution rows the
 * workout advice uses), so warfarin and apixaban — both "anticoagulant" — differ where it matters.
 * Code-owned, never model-generated.
 *
 * HUMAN CHECKPOINT (Ilan): this table, the thresholds below and every sentence are a first draft;
 * review before this ships past the debug harness, the same gate MedicationPrecautions went through.
 */
enum class FoodFlag(val label: String) {
    /** Sulfonylureas, insulin: a low-carb meal can drop blood sugar. */
    LOW_SUGAR_RISK("low-sugar risk"),
    /** Any glucose-lowering medicine: sugar and refined-carb portions. */
    BLOOD_SUGAR("blood sugar"),
    /** Warfarin, acenocoumarol: vitamin K (leafy greens) should stay steady, not be avoided. */
    VITAMIN_K("vitamin K"),
    /** Blood-pressure medicines and diuretics: sodium. */
    SODIUM("sodium"),
    /** ACE inhibitors, ARBs, spironolactone: large high-potassium portions. */
    POTASSIUM("potassium"),
    /** Statins: saturated fat. */
    SAT_FAT("saturated fat"),
    /** Levothyroxine: timing around breakfast, calcium and iron. */
    THYROID_TIMING("thyroid medicine timing"),
}

/** A confirmed medicine and the food rules it brings. */
data class FoodPrecaution(val drugName: String, val flags: Set<FoodFlag>)

object FoodPrecautions {
    private val SULFONYLUREA_OR_INSULIN = setOf("glimepiride", "gliclazide", "glibenclamide", "glipizide", "insulin")
    private val GLUCOSE_LOWERING = SULFONYLUREA_OR_INSULIN + setOf("metformin", "sitagliptin", "vildagliptin", "dapagliflozin", "empagliflozin")
    private val VITAMIN_K_ANTAGONISTS = setOf("warfarin", "acenocoumarol")
    private val POTASSIUM_RAISING = setOf("ramipril", "enalapril", "telmisartan", "losartan", "olmesartan", "spironolactone")
    private val STATINS = setOf("atorvastatin", "rosuvastatin", "simvastatin")
    private val BP_CLASSES = setOf("beta-blocker", "calcium-channel blocker", "angiotensin receptor blocker", "ACE inhibitor", "diuretic")

    /** Food rules for one confirmed medicine (generic + class as stored when the user approved it). */
    fun flagsFor(generic: String, drugClass: String): Set<FoodFlag> = buildSet {
        val g = generic.lowercase()
        if (g in SULFONYLUREA_OR_INSULIN) add(FoodFlag.LOW_SUGAR_RISK)
        if (g in GLUCOSE_LOWERING) add(FoodFlag.BLOOD_SUGAR)
        if (g in VITAMIN_K_ANTAGONISTS) add(FoodFlag.VITAMIN_K)
        if (drugClass in BP_CLASSES) add(FoodFlag.SODIUM)
        if (g in POTASSIUM_RAISING) add(FoodFlag.POTASSIUM)
        if (g in STATINS) add(FoodFlag.SAT_FAT)
        if (g == "levothyroxine") add(FoodFlag.THYROID_TIMING)
    }

    /** One line for the confirmation card: what food advice will do with this medicine. */
    fun cardLine(flags: Set<FoodFlag>): String? = flags.takeIf { it.isNotEmpty() }?.sortedBy { it.ordinal }?.joinToString(" ") {
        when (it) {
            FoodFlag.LOW_SUGAR_RISK -> "Food: I'll point out meals too low in carbs, especially on workout days."
            FoodFlag.BLOOD_SUGAR -> "Food: I'll flag high-sugar and very carb-heavy meals."
            FoodFlag.VITAMIN_K -> "Food: I'll remind you to keep leafy greens steady from day to day."
            FoodFlag.SODIUM -> "Food: I'll track salt (sodium) against 2,000 mg a day."
            FoodFlag.POTASSIUM -> "Food: I'll mention large portions of high-potassium foods."
            FoodFlag.SAT_FAT -> "Food: I'll track saturated fat."
            FoodFlag.THYROID_TIMING -> "Food: I'll remind you about timing it around breakfast, milk and iron."
        }
    }
}

/** One logged item, as the advisor sees it. */
data class EatenItem(val name: String, val grams: Double, val nutrients: Nutrients)

data class EatenMeal(val mealType: String, val eatenAt: Long, val items: List<EatenItem>) {
    val total: Nutrients get() = items.fold(Nutrients()) { a, b -> a + b.nutrients }
}

enum class AdviceKind { MEDICINE, ENERGY, PROTEIN, WORKOUT }

data class Advice(val kind: AdviceKind, val text: String)

data class AdviceResult(val lines: List<Advice>) {
    val mentionsMedicine: Boolean get() = lines.any { it.kind == AdviceKind.MEDICINE }

    /** The lines in the order they were written (each rule puts the most important first), then the
     *  right fixed disclaimer — always the medicine one if any shown line used a medicine. */
    fun render(limit: Int = lines.size): String {
        if (lines.isEmpty()) return ""
        val shown = lines.take(limit)
        val disclaimer = if (shown.any { it.kind == AdviceKind.MEDICINE }) PortionAdvisor.MEDICINE_DISCLAIMER else PortionAdvisor.GENERAL_DISCLAIMER
        return shown.joinToString(" ") { it.text } + " " + disclaimer
    }
}

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 5 — portion suggestions from confirmed medicines, today's energy
 * target and today's workouts. Pure. Three rules hold everywhere (same as the exercise precautions):
 *  1. **Suggest only.** It never says to skip, change or time a medicine dose (except the
 *     standard levothyroxine "empty stomach" reminder), and never suggests eating below the
 *     energy floor — no "eat less" line when today's target is already at its floor.
 *  2. **User-confirmed medicines only** (the caller passes confirmed rows).
 *  3. **Disclaimed:** any line based on a medicine carries [MEDICINE_DISCLAIMER].
 *
 * HUMAN CHECKPOINT (Ilan): thresholds and wording are a first draft.
 */
object PortionAdvisor {
    const val MEDICINE_DISCLAIMER = "Not medical advice — check with your doctor before changing your diet around your medicines."
    const val GENERAL_DISCLAIMER = "General guidance, not medical advice."

    const val SODIUM_DAY_MG = 2000.0
    const val SODIUM_MEAL_MG = 800.0
    const val LOW_CARB_MEAL_G = 30.0
    const val LOW_CARB_WORKOUT_MEAL_G = 45.0
    const val HIGH_SUGAR_MEAL_G = 25.0
    const val HEAVY_CARB_MEAL_G = 90.0
    const val SAT_FAT_DAY_G = 20.0
    const val PROTEIN_MEAL_G = 15.0
    const val POTASSIUM_PORTION_G = 150.0
    const val OVER_TARGET_FRACTION = 0.10

    private val LEAFY = Regex("""(?i)palak|spinach|methi|fenugreek|saag|sarson|greens|thepla|amaranth|keerai|soppu""")
    private val HIGH_POTASSIUM = Regex("""(?i)banana|coconut water|potato|aloo|orange juice|tomato|sweet potato""")
    private val CARB_STAPLE = Regex("""(?i)rice|roti|chapat|phulka|paratha|puri|naan|bread|dosa|idli|poha|upma|biryani|pulao|khichdi|noodle""")

    /**
     * Suggestions after [meal] was logged (null: a whole-day look, e.g. "what should I eat for
     * dinner?"). [today] includes [meal]. [target] is null until the body profile is complete.
     */
    fun advise(
        meal: EatenMeal?,
        today: List<EatenMeal>,
        precautions: List<FoodPrecaution>,
        target: EnergyTarget?,
        workoutsToday: List<WorkoutRecord>,
    ): AdviceResult {
        val lines = mutableListOf<Advice>()
        val day = today.fold(Nutrients()) { a, m -> a + m.total }
        fun drug(flag: FoodFlag) = precautions.firstOrNull { flag in it.flags }?.drugName
        val worked = workoutsToday.any { it.intensity != Intensity.EASY && it.durationMinutes >= 20 }
        val hardDay = workoutsToday.any { it.intensity == Intensity.HARD }
        val strengthDay = workoutsToday.any { it.type.category == WorkoutCategory.STRENGTH }

        // --- medicine-based --------------------------------------------------------------------
        if (meal != null) {
            val m = meal.total
            val carbs = m.carbsG
            drug(FoodFlag.LOW_SUGAR_RISK)?.let { d ->
                if (carbs != null && carbs < (if (worked) LOW_CARB_WORKOUT_MEAL_G else LOW_CARB_MEAL_G)) {
                    lines += Advice(AdviceKind.MEDICINE, "With $d, a meal this low in carbs (${carbs.roundToInt()} g)" +
                        (if (worked) " on a workout day" else "") + " can let your blood sugar drop — add a roti or a small katori of rice.")
                }
            }
            drug(FoodFlag.BLOOD_SUGAR)?.let { d ->
                val sugar = m.addedSugarG?.takeIf { it > 0 } ?: m.sugarG
                if (sugar != null && sugar >= HIGH_SUGAR_MEAL_G) {
                    lines += Advice(AdviceKind.MEDICINE, "This meal has about ${sugar.roundToInt()} g of sugar; with $d, a smaller sweet portion next time keeps your sugar steadier.")
                } else if (carbs != null && carbs >= HEAVY_CARB_MEAL_G) {
                    val staple = meal.items.filter { CARB_STAPLE.containsMatchIn(it.name) }.maxByOrNull { it.nutrients.carbsG ?: 0.0 }?.name
                    lines += Advice(AdviceKind.MEDICINE, "This meal is carb-heavy (${carbs.roundToInt()} g)" + (staple?.let { ", mostly ${it.lowercase()}" } ?: "") +
                        "; with $d, swapping part of it for dal, sabzi or curd keeps you as full with a slower sugar rise.")
                }
            }
            drug(FoodFlag.SODIUM)?.let { d ->
                val na = m.sodiumMg
                if (na != null && na >= SODIUM_MEAL_MG) {
                    val top = meal.items.maxByOrNull { it.nutrients.sodiumMg ?: 0.0 }?.name?.lowercase()
                    lines += Advice(AdviceKind.MEDICINE, "This meal has %,d mg of sodium".format(na.roundToInt()) + (top?.let { ", mostly from the $it" } ?: "") +
                        "; with $d, aim for under %,d mg a day (you're at %,d).".format(SODIUM_DAY_MG.roundToInt(), (day.sodiumMg ?: na).roundToInt()))
                }
            }
            drug(FoodFlag.POTASSIUM)?.let { d ->
                meal.items.firstOrNull { HIGH_POTASSIUM.containsMatchIn(it.name) && it.grams >= POTASSIUM_PORTION_G }?.let { item ->
                    lines += Advice(AdviceKind.MEDICINE, "${item.name} is high in potassium; with $d, keep large portions occasional unless your doctor has said otherwise.")
                }
            }
            drug(FoodFlag.VITAMIN_K)?.let { d ->
                meal.items.firstOrNull { LEAFY.containsMatchIn(it.name) }?.let { item ->
                    lines += Advice(AdviceKind.MEDICINE, "${item.name} has leafy greens — fine with $d; just keep how much greens you eat about the same from day to day.")
                }
            }
            drug(FoodFlag.THYROID_TIMING)?.let { d ->
                if (meal.mealType.equals("BREAKFAST", true)) {
                    lines += Advice(AdviceKind.MEDICINE, "Reminder: $d works best on an empty stomach 30–60 minutes before breakfast, with milk, calcium or iron at least 4 hours apart.")
                }
            }
        } else {
            drug(FoodFlag.SODIUM)?.let { d ->
                day.sodiumMg?.let { na ->
                    val left = SODIUM_DAY_MG - na
                    lines += Advice(AdviceKind.MEDICINE, if (left > 0) "Sodium so far %,d mg — with $d, keep the rest of today under about %,d mg (go easy on pickle, papad and packaged snacks).".format(na.roundToInt(), left.roundToInt())
                    else "Sodium is already %,d mg today, over the 2,000 mg aim with $d — keep the rest of today low-salt.".format(na.roundToInt()))
                }
            }
            drug(FoodFlag.LOW_SUGAR_RISK)?.let { d ->
                lines += Advice(AdviceKind.MEDICINE, "With $d, don't skip carbs at dinner — a roti or a small katori of rice" + (if (worked) ", especially after today's workout." else "."))
            }
            drug(FoodFlag.SAT_FAT)?.let { d ->
                day.satFatG?.takeIf { it >= SAT_FAT_DAY_G * 0.75 }?.let { sf ->
                    lines += Advice(AdviceKind.MEDICINE, "Saturated fat is ${sf.roundToInt()} g today; with $d, keep dinner light on ghee, butter and cream.")
                }
            }
        }
        if (meal != null) drug(FoodFlag.SAT_FAT)?.let { d ->
            val sf = day.satFatG
            val before = sf?.minus(meal.total.satFatG ?: 0.0)
            if (sf != null && before != null && sf >= SAT_FAT_DAY_G && before < SAT_FAT_DAY_G) {
                lines += Advice(AdviceKind.MEDICINE, "Saturated fat is ${sf.roundToInt()} g today, past ${SAT_FAT_DAY_G.roundToInt()} g; with $d, go lighter on ghee, butter and cream for the rest of the day.")
            }
        }

        // --- energy, protein, workouts -----------------------------------------------------------
        if (target != null) {
            val eaten = day.kcal ?: 0.0
            val goal = target.targetKcal
            val left = goal - eaten
            if (eaten > goal * (1 + OVER_TARGET_FRACTION) && !target.floorApplied && target.goal == FitnessGoal.WEIGHT_LOSS) {
                lines += Advice(AdviceKind.ENERGY, "You're %,d kcal over today's %,d kcal target — a lighter next meal (one roti fewer, more sabzi) evens it out.".format((eaten - goal).roundToInt(), goal.roundToInt()))
            } else if (meal == null && left > 0) {
                lines += Advice(AdviceKind.ENERGY, "About %,d kcal left of today's %,d kcal target.".format(left.roundToInt(), goal.roundToInt()))
            } else if (meal == null && left <= 0) {
                lines += Advice(AdviceKind.ENERGY, "You've reached today's %,d kcal target — if you're hungry, choose dal, sabzi, curd or fruit.".format(goal.roundToInt()))
            }
            val proteinLeft = target.proteinTargetG - (day.proteinG ?: 0.0)
            if (meal == null && proteinLeft >= 15) {
                lines += Advice(AdviceKind.PROTEIN, "Protein: ${proteinLeft.roundToInt()} g still to go today — a katori of dal (~13 g) or curd (~6 g) helps.")
            }
        }
        if (meal != null && (strengthDay || target?.goal == FitnessGoal.STRENGTH) && (meal.total.proteinG ?: 0.0) < PROTEIN_MEAL_G) {
            lines += Advice(AdviceKind.PROTEIN, "Only ${(meal.total.proteinG ?: 0.0).roundToInt()} g protein in this meal on a strength day — add a katori of dal, curd, paneer or an egg.")
        }
        if (meal != null && hardDay && (meal.total.carbsG ?: 0.0) < LOW_CARB_WORKOUT_MEAL_G && drug(FoodFlag.LOW_SUGAR_RISK) == null) {
            lines += Advice(AdviceKind.WORKOUT, "After today's hard workout, a carb portion (rice, roti or fruit) with this meal helps recovery.")
        }
        return AdviceResult(lines)
    }

    /** A sweet or fruit to suggest, with its size and energy: "1 piece of kaju katli" ~63 kcal. */
    data class Treat(val portion: String, val kcal: Double, val sugarG: Double?, val fruit: Boolean = false)

    /**
     * Phase 6: "I had …, can I have dessert?" — counts [planned] (the meal on the card, not yet
     * logged) as eaten, names any items it couldn't count ([uncounted]: said without an amount),
     * and answers with real portions from the food database ([treats]). Never says "no" outright:
     * it's a portion suggestion, and the user decides.
     */
    fun dessert(
        today: List<EatenMeal>,
        planned: EatenMeal?,
        uncounted: List<String>,
        precautions: List<FoodPrecaution>,
        target: EnergyTarget?,
        treats: List<Treat>,
    ): AdviceResult {
        val lines = mutableListOf<Advice>()
        val sweets = treats.filter { !it.fruit }.sortedBy { it.kcal }
        val smallest = sweets.firstOrNull()
        val biggest = sweets.lastOrNull()
        val fruit = treats.firstOrNull { it.fruit }
        fun t(x: Treat) = "${x.portion} is about ${x.kcal.roundToInt()} kcal"
        val note = uncounted.takeIf { it.isNotEmpty() }?.let { " (not counting the ${it.joinToString(" and ")} — no amount yet)" } ?: ""

        // "this meal" only when there is one on the card; otherwise it's today so far.
        val withMeal = if (planned != null) "even with this meal" else "with what you've eaten so far"
        precautions.firstOrNull { FoodFlag.BLOOD_SUGAR in it.flags }?.drugName?.let { d ->
            lines += Advice(AdviceKind.MEDICINE, "With $d, keep dessert small" + (smallest?.let { " — ${it.portion} (~${it.kcal.roundToInt()} kcal${it.sugarG?.let { s -> ", ${s.roundToInt()} g sugar" } ?: ""})" } ?: "") +
                (if (planned != null) ", right after this meal rather than on its own." else ", straight after a meal rather than on its own."))
        }
        if (target != null) {
            val eaten = (today.fold(Nutrients()) { a, m -> a + m.total }.kcal ?: 0.0) + (planned?.total?.kcal ?: 0.0)
            val left = target.targetKcal - eaten
            lines += Advice(
                AdviceKind.ENERGY,
                when {
                    biggest != null && left >= biggest.kcal -> "Yes — about %,d kcal left today $withMeal$note; ${t(biggest)}.".format(left.roundToInt())
                    smallest != null && left >= smallest.kcal -> "A small one fits — about %,d kcal left $withMeal$note; ${t(smallest)}.".format(left.roundToInt())
                    else -> ((if (planned != null) "With this meal you'd be" else "You're") + " about %,d kcal over today's target$note — ${fruit?.let { "fruit is the lighter choice: ${t(it)}" } ?: "a small portion keeps it close"}.").format((-left).roundToInt().coerceAtLeast(0))
                },
            )
        } else if (lines.isEmpty()) {
            lines += Advice(AdviceKind.ENERGY, "There's no calorie target or medicine limit set, so it's your call" + (smallest?.let { " — ${t(it)}" } ?: "") + ".")
        }
        return AdviceResult(lines)
    }
}

