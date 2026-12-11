package com.agentos.core.nutrition

/**
 * How much of a scanned package the user ate — "the whole pack", "half", "2 servings", "40 g".
 * Resolves to grams (or ml) against the label's net quantity and serving size; null when the
 * phrase needs a number the label didn't print (e.g. "one serving" with no serving size).
 */
sealed interface Portion {
    data class Amount(val value: Double) : Portion
    data class Servings(val count: Double) : Portion
    data class FractionOfPack(val fraction: Double) : Portion

    fun resolve(servingSize: Double?, netQuantity: Double?): Double? = when (this) {
        is Amount -> value
        is Servings -> servingSize?.let { it * count }
        is FractionOfPack -> netQuantity?.let { it * fraction }
    }

    /** "half the pack (75 g)" style description of what was resolved. */
    fun describe(amount: Double, unit: String): String {
        val qty = "${Nutrients.fmt(amount)} $unit"
        return when (this) {
            is Amount -> qty
            is Servings -> "${Nutrients.fmt(count)} serving${if (count == 1.0) "" else "s"} ($qty)"
            is FractionOfPack -> when (fraction) {
                1.0 -> "the whole pack ($qty)"
                0.5 -> "half the pack ($qty)"
                0.25 -> "a quarter of the pack ($qty)"
                else -> "${Nutrients.fmt(fraction * 100)}% of the pack ($qty)"
            }
        }
    }

    companion object {
        private val WORD_NUMBERS = mapOf(
            "a" to 1.0, "an" to 1.0, "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0, "five" to 5.0,
            "half" to 0.5, "half a" to 0.5, "one and a half" to 1.5,
        )
        private const val NUM = """(\d+(?:\.\d+)?|one\s+and\s+a\s+half|half\s+a|an?|one|two|three|four|five|half)"""
        private val GRAMS = Regex("""(?i)\b(\d+(?:\.\d+)?)\s*(?:g|gm|gms|grams?|ml|millilit(?:er|re)s?)\b""")
        private val SERVINGS = Regex("""(?i)\b$NUM\s+(?:servings?|serves?|portions?)\b""")
        private val WHOLE = Regex("""(?i)\b(?:whole|entire|full|all\s+of\s+the|all\s+the|the\s+(?:pack|packet|bag|box|bottle|can))\b|\ball\s+of\s+it\b|\bfinished\s+it\b""")
        private val HALF = Regex("""(?i)\bhalf\b""")
        private val QUARTER = Regex("""(?i)\b(?:a\s+)?quarter\b""")
        private val THIRD = Regex("""(?i)\b(?:a\s+)?third\b""")
        private val PERCENT = Regex("""(?i)\b(\d{1,3})\s*(?:%|percent)""")

        fun parse(text: String): Portion? {
            val t = text.trim()
            GRAMS.find(t)?.let { return it.groupValues[1].toDoubleOrNull()?.takeIf { v -> v > 0 }?.let(::Amount) }
            SERVINGS.find(t)?.let { m -> return number(m.groupValues[1])?.let(::Servings) }
            if (Regex("""(?i)^\s*serving\s*$""").matches(t)) return Servings(1.0)
            PERCENT.find(t)?.let { m -> return m.groupValues[1].toDoubleOrNull()?.takeIf { it in 1.0..100.0 }?.let { FractionOfPack(it / 100) } }
            if (QUARTER.containsMatchIn(t)) return FractionOfPack(0.25)
            if (THIRD.containsMatchIn(t)) return FractionOfPack(1.0 / 3)
            if (HALF.containsMatchIn(t)) return FractionOfPack(0.5)
            if (WHOLE.containsMatchIn(t) || Regex("""(?i)^\s*whole\s*$""").matches(t)) return FractionOfPack(1.0)
            t.toDoubleOrNull()?.takeIf { it > 0 }?.let { return Amount(it) }
            return null
        }

        private fun number(s: String): Double? = s.toDoubleOrNull() ?: WORD_NUMBERS[s.lowercase().replace(Regex("""\s+"""), " ")]
    }
}
