package com.agentos.core.nutrition

import com.agentos.core.health.Intensity
import com.agentos.core.health.WorkoutCategory
import com.agentos.core.health.WorkoutRecord
import kotlin.math.roundToInt

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 6 — fitness → nutrition: what to eat around a workout. Pure;
 * same three rules as [PortionAdvisor] (suggest only, confirmed medicines only, disclaimed).
 *
 * HUMAN CHECKPOINT (Ilan): thresholds and wording are a first draft.
 */
object WorkoutFuel {
    /** No snack nudge if the user ate within this long before starting. */
    const val FED_WINDOW_MS = 2 * 3_600_000L
    /** A workout this long at moderate effort or harder earns a recovery note. */
    const val RECOVERY_MIN_MINUTES = 20

    /**
     * Before a workout starts: with a low-sugar-risk medicine, a small carb snack unless the user
     * ate in the last 2 hours. [lastMealMillis] null = nothing logged today.
     */
    fun before(precautions: List<FoodPrecaution>, lastMealMillis: Long?, startMillis: Long): AdviceResult {
        val drug = precautions.firstOrNull { FoodFlag.LOW_SUGAR_RISK in it.flags }?.drugName ?: return AdviceResult(emptyList())
        if (lastMealMillis != null && startMillis - lastMealMillis < FED_WINDOW_MS) return AdviceResult(emptyList())
        val why = if (lastMealMillis == null) "if you haven't eaten in the last 2 hours" else "it's been over 2 hours since you last ate"
        return AdviceResult(listOf(Advice(AdviceKind.MEDICINE, "With $drug, have a small carb snack first (a banana or 2 biscuits) — $why, and exercise can drop your blood sugar.")))
    }

    /**
     * After a workout is saved: roughly what it burned (when [weightKg] is known), a protein
     * portion within the hour for a real session, and — with a low-sugar-risk medicine — carbs.
     */
    fun after(workout: WorkoutRecord, weightKg: Double?, precautions: List<FoodPrecaution>): AdviceResult {
        val lines = mutableListOf<Advice>()
        val real = workout.durationMinutes >= RECOVERY_MIN_MINUTES && workout.intensity != Intensity.EASY
        val kcal = weightKg?.let { EnergyModel.workoutKcal(workout, it) }?.takeIf { it >= 30 }
        if (real) {
            val burned = kcal?.let { "That burned roughly ${it.roundToInt()} kcal on top of your resting energy. " } ?: ""
            val what = if (workout.type.category == WorkoutCategory.STRENGTH) "a protein portion within the hour helps your muscles recover — a katori of dal or curd, 2 eggs or some paneer."
            else "a meal or snack with some protein within the hour helps recovery — a katori of dal or curd, or 2 eggs."
            lines += Advice(AdviceKind.WORKOUT, burned + what.replaceFirstChar { it.uppercase() })
        } else if (kcal != null) {
            lines += Advice(AdviceKind.WORKOUT, "That burned roughly ${kcal.roundToInt()} kcal on top of your resting energy.")
        }
        precautions.firstOrNull { FoodFlag.LOW_SUGAR_RISK in it.flags }?.let { p ->
            if (workout.durationMinutes >= 15) {
                lines += Advice(AdviceKind.MEDICINE, "With ${p.drugName}, eat something with carbs within the hour — blood sugar can keep dropping for hours after exercise.")
            }
        }
        return AdviceResult(lines)
    }
}
