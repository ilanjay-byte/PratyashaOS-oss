package com.agentos.core.nutrition

import com.agentos.core.health.FitnessGoal
import com.agentos.core.health.Intensity
import com.agentos.core.health.WorkoutRecord
import com.agentos.core.health.WorkoutType
import kotlin.math.roundToInt

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 0 — today's energy target from the body profile, today's steps
 * and today's workouts, adjusted for the fitness goal. Pure; every constant is here so it can be
 * reviewed in one place.
 *
 *   maintenance = resting (Mifflin–St Jeor) × 1.1 (digesting food)
 *               + steps not already inside a workout × net kcal/step
 *               + Σ workouts (MET − 1) × kg × hours        (net of resting, which is counted once)
 *   target      = maintenance adjusted for the goal, never below the floor
 *
 * Activity is "so far today": the target grows as the user moves, and the card says so.
 *
 * HUMAN CHECKPOINT: the goal adjustments, floors and protein targets are a first draft and need
 * Ilan's review before this ships past the debug harness (same gate as MedicationPrecautions).
 */
object EnergyModel {
    /** Thermic effect of food: ~10% of intake goes into digesting it. */
    const val FOOD_THERMIC_FACTOR = 1.1

    /** Net walking cost ≈ 0.5 kcal per kg per 1,000 steps (≈ 35 kcal/1,000 steps at 70 kg). */
    const val NET_KCAL_PER_STEP_PER_KG = 0.0005

    /** Weight loss: 15% under maintenance, but never more than 500 kcal. */
    const val WEIGHT_LOSS_FRACTION = 0.15
    const val MAX_DEFICIT_KCAL = 500.0
    const val STRENGTH_SURPLUS_FRACTION = 0.05

    /** Never advise eating below these (common clinical minimums without supervision). */
    const val FLOOR_MALE_KCAL = 1500.0
    const val FLOOR_FEMALE_KCAL = 1200.0

    /** Compendium of Physical Activities (2011) METs at the type's moderate effort. */
    fun met(type: WorkoutType, intensity: Intensity): Double {
        val base = when (type) {
            WorkoutType.WALK -> 3.5
            WorkoutType.RUN -> 8.3
            WorkoutType.CYCLE -> 7.0
            WorkoutType.SWIM -> 6.0
            WorkoutType.HIIT -> 8.0
            WorkoutType.STRENGTH -> 5.0
            WorkoutType.YOGA -> 2.5
            WorkoutType.OTHER -> 5.0
        }
        val scale = when (intensity) {
            Intensity.EASY -> 0.8
            Intensity.MODERATE -> 1.0
            Intensity.HARD -> 1.25
        }
        return base * scale
    }

    /** Protein g per kg body weight per day, by goal. */
    fun proteinPerKg(goal: FitnessGoal): Double = when (goal) {
        FitnessGoal.STRENGTH -> 1.6
        FitnessGoal.ENDURANCE, FitnessGoal.WEIGHT_LOSS -> 1.2
        FitnessGoal.GENERAL_FITNESS -> 1.0
    }

    fun restingKcal(profile: BodyProfile, year: Int): Double? {
        val w = profile.weightKg ?: return null
        val h = profile.heightCm ?: return null
        val age = profile.ageIn(year) ?: return null
        val sex = profile.sex ?: return null
        return 10 * w + 6.25 * h - 5 * age + if (sex == Sex.MALE) 5 else -161
    }

    /** Steps a walk/run workout already accounts for, when the workout didn't record its own count. */
    private fun assumedWorkoutSteps(w: WorkoutRecord): Int = w.steps ?: when (w.type) {
        WorkoutType.WALK -> w.durationMinutes * 100
        WorkoutType.RUN -> w.durationMinutes * 150
        else -> 0
    }

    fun workoutKcal(w: WorkoutRecord, weightKg: Double): Double =
        (met(w.type, w.intensity) - 1).coerceAtLeast(0.0) * weightKg * (w.durationMinutes / 60.0)

    /** Null when the profile is incomplete — the caller asks for the missing fields instead. */
    fun target(
        profile: BodyProfile,
        goal: FitnessGoal,
        stepsToday: Int,
        workoutsToday: List<WorkoutRecord>,
        year: Int,
    ): EnergyTarget? {
        val resting = restingKcal(profile, year) ?: return null
        val kg = profile.weightKg!!
        val thermic = resting * (FOOD_THERMIC_FACTOR - 1)
        val freeSteps = (stepsToday - workoutsToday.sumOf(::assumedWorkoutSteps)).coerceAtLeast(0)
        val stepKcal = freeSteps * NET_KCAL_PER_STEP_PER_KG * kg
        val workoutKcal = workoutsToday.sumOf { workoutKcal(it, kg) }
        val maintenance = resting + thermic + stepKcal + workoutKcal
        val hardDay = workoutsToday.any { it.intensity == Intensity.HARD }

        val floor = if (profile.sex == Sex.FEMALE) FLOOR_FEMALE_KCAL else FLOOR_MALE_KCAL
        var note: String? = null
        val adjusted = when (goal) {
            FitnessGoal.WEIGHT_LOSS -> if (hardDay) {
                note = "no deficit today: you did a hard workout, so eat to recover"
                maintenance
            } else {
                val deficit = (maintenance * WEIGHT_LOSS_FRACTION).coerceAtMost(MAX_DEFICIT_KCAL)
                note = "${deficit.roundToInt()} kcal under maintenance for weight loss"
                maintenance - deficit
            }
            FitnessGoal.STRENGTH -> {
                val surplus = maintenance * STRENGTH_SURPLUS_FRACTION
                note = "${surplus.roundToInt()} kcal over maintenance to build strength"
                maintenance + surplus
            }
            else -> maintenance
        }
        val floorApplied = adjusted < floor
        if (floorApplied) note = "kept at the ${floor.roundToInt()} kcal minimum"
        return EnergyTarget(
            restingKcal = resting,
            foodThermicKcal = thermic,
            stepKcal = stepKcal,
            workoutKcal = workoutKcal,
            maintenanceKcal = maintenance,
            targetKcal = maxOf(adjusted, floor),
            proteinTargetG = kg * proteinPerKg(goal),
            goal = goal,
            adjustmentNote = note,
            floorApplied = floorApplied,
        )
    }
}

data class EnergyTarget(
    val restingKcal: Double,
    val foodThermicKcal: Double,
    val stepKcal: Double,
    val workoutKcal: Double,
    val maintenanceKcal: Double,
    val targetKcal: Double,
    val proteinTargetG: Double,
    val goal: FitnessGoal,
    val adjustmentNote: String?,
    val floorApplied: Boolean,
) {
    /** "resting 1,650 + digestion 165 + steps 210 + workouts 380" */
    fun breakdown(): String = buildList {
        add("resting %,d".format(restingKcal.roundToInt()))
        add("digestion %,d".format(foodThermicKcal.roundToInt()))
        if (stepKcal >= 1) add("steps %,d".format(stepKcal.roundToInt()))
        if (workoutKcal >= 1) add("workouts %,d".format(workoutKcal.roundToInt()))
    }.joinToString(" + ")
}

/** Today's intake against the target — the text nutrition_today shows. */
object NutritionSummary {
    fun today(target: EnergyTarget, eaten: Nutrients, mealCount: Int): String = buildString {
        val goalKcal = target.targetKcal.roundToInt()
        val eatenKcal = (eaten.kcal ?: 0.0).roundToInt()
        if (mealCount == 0) {
            append("Nothing logged yet today. ")
        } else {
            append("You've had %,d of today's %,d kcal".format(eatenKcal, goalKcal))
            append(" across $mealCount meal${if (mealCount == 1) "" else "s"}")
            val left = goalKcal - eatenKcal
            append(if (left >= 0) " (%,d left). ".format(left) else " (%,d over). ".format(-left))
        }
        append("Today's target is %,d kcal (%s".format(goalKcal, target.breakdown()))
        target.adjustmentNote?.let { append("; $it") }
        append("). ")
        val protein = eaten.proteinG ?: 0.0
        append("Protein ${protein.roundToInt()} of ${target.proteinTargetG.roundToInt()} g.")
        if (target.stepKcal + target.workoutKcal >= 1) append(" Activity counts what you've done so far, so the target grows as you move.")
    }
}
