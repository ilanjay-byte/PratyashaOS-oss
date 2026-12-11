package com.agentos.core.nutrition

import kotlin.math.roundToInt

/**
 * AGENTOS_NUTRITION_PLAN.md — the nutrient set AgentOS tracks. Mirrors the mandatory rows of an
 * Indian (FSSAI 2020) nutrition panel, plus fibre/cholesterol when a label prints them. Units are
 * fixed: energy in kcal, masses in grams except [sodiumMg]/[cholesterolMg] in milligrams. A null
 * means "not known" (not printed / not read), never zero — totals skip unknowns and say so.
 */
data class Nutrients(
    val kcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val sugarG: Double? = null,
    val addedSugarG: Double? = null,
    val fatG: Double? = null,
    val satFatG: Double? = null,
    val transFatG: Double? = null,
    val fibreG: Double? = null,
    val cholesterolMg: Double? = null,
    val sodiumMg: Double? = null,
) {
    fun scaled(factor: Double): Nutrients = Nutrients(
        kcal?.times(factor), proteinG?.times(factor), carbsG?.times(factor), sugarG?.times(factor),
        addedSugarG?.times(factor), fatG?.times(factor), satFatG?.times(factor), transFatG?.times(factor),
        fibreG?.times(factor), cholesterolMg?.times(factor), sodiumMg?.times(factor),
    )

    operator fun plus(o: Nutrients): Nutrients = Nutrients(
        add(kcal, o.kcal), add(proteinG, o.proteinG), add(carbsG, o.carbsG), add(sugarG, o.sugarG),
        add(addedSugarG, o.addedSugarG), add(fatG, o.fatG), add(satFatG, o.satFatG), add(transFatG, o.transFatG),
        add(fibreG, o.fibreG), add(cholesterolMg, o.cholesterolMg), add(sodiumMg, o.sodiumMg),
    )

    /** Values present on this panel, in label order — for counting what was read. */
    fun knownCount(): Int = listOf(kcal, proteinG, carbsG, sugarG, addedSugarG, fatG, satFatG, transFatG, fibreG, cholesterolMg, sodiumMg)
        .count { it != null }

    /**
     * Atwater check: printed energy vs 4·protein + 4·carbs + 9·fat. Labels round and some count
     * fibre at 2 kcal/g, so up to [tolerance] (15%) or 15 kcal off is normal; beyond that one
     * of the numbers was probably misread. Null when the panel lacks one of the four values.
     */
    fun atwaterMismatch(tolerance: Double = 0.15): Boolean? {
        val e = kcal ?: return null
        val p = proteinG ?: return null
        val c = carbsG ?: return null
        val f = fatG ?: return null
        val computed = 4 * p + 4 * c + 9 * f
        val diff = kotlin.math.abs(computed - e)
        return diff > 15 && diff > tolerance * maxOf(e, computed)
    }

    /** "512 kcal · 7 g protein · 58 g carbs · 28 g fat" — only the values that are known. */
    fun headline(): String = buildList {
        kcal?.let { add("${it.roundToInt()} kcal") }
        proteinG?.let { add("${fmt(it)} g protein") }
        carbsG?.let { add("${fmt(it)} g carbs") }
        fatG?.let { add("${fmt(it)} g fat") }
    }.joinToString(" · ")

    companion object {
        private fun add(a: Double?, b: Double?): Double? = if (a == null && b == null) null else (a ?: 0.0) + (b ?: 0.0)

        /** Whole numbers above 10, one decimal below — "58 g", "2.4 g". */
        fun fmt(v: Double): String = if (v >= 10 || v == v.roundToInt().toDouble()) v.roundToInt().toString() else "%.1f".format(java.util.Locale.ROOT, v)
    }
}
