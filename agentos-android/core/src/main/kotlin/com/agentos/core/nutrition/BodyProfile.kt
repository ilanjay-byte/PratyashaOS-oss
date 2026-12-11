package com.agentos.core.nutrition

import java.time.Year

enum class Sex { MALE, FEMALE }

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 0 — what the energy target needs about the user. Asked once,
 * stored in AgentOS's own health store (no Health Connect). Any field can be missing while the
 * user fills it in over several sentences ("I weigh 72 kg", then "I'm 34").
 */
data class BodyProfile(
    val weightKg: Double? = null,
    val heightCm: Double? = null,
    val birthYear: Int? = null,
    val sex: Sex? = null,
) {
    val complete: Boolean get() = weightKg != null && heightCm != null && birthYear != null && sex != null

    fun ageIn(year: Int): Int? = birthYear?.let { year - it }

    /** Fields still needed, as words for the "tell me…" prompt. */
    fun missing(): List<String> = buildList {
        if (weightKg == null) add("weight")
        if (heightCm == null) add("height")
        if (birthYear == null) add("age")
        if (sex == null) add("sex")
    }

    /** New values win; fields the update doesn't mention are kept. */
    fun mergedWith(update: BodyProfile): BodyProfile = BodyProfile(
        weightKg = update.weightKg ?: weightKg,
        heightCm = update.heightCm ?: heightCm,
        birthYear = update.birthYear ?: birthYear,
        sex = update.sex ?: sex,
    )

    companion object {
        // Plausibility bounds: anything outside is a misheard number, not a person.
        val WEIGHT_RANGE = 25.0..250.0
        val HEIGHT_RANGE = 120.0..230.0
        val AGE_RANGE = 13..100

        private val KG = Regex("""(?i)\b(\d{2,3}(?:\.\d)?)\s*(?:kg|kgs|kilo(?:gram)?s?)\b""")
        private val WEIGH = Regex("""(?i)\bweigh(?:t\s+is|s)?\s+(\d{2,3}(?:\.\d)?)\b""")
        private val LB = Regex("""(?i)\b(\d{2,3}(?:\.\d)?)\s*(?:lb|lbs|pounds?)\b""")
        private val CM = Regex("""(?i)\b(\d{3}(?:\.\d)?)\s*(?:cm|centimet(?:er|re)s?)\b""")
        private val FEET = Regex("""(?i)\b([4-7])\s*(?:'|ft|feet|foot)\s*(?:(\d{1,2})\s*(?:"|''|in|inch(?:es)?)?)?""")
        private val AGE = Regex("""(?i)\b(\d{2})\s*(?:years?|yrs?)(?:\s*old)?\b|\bage\s*(?:is\s*)?(\d{2})\b|\bi(?:'m|\s+am)\s+(\d{2})\b(?!\s*(?:kg|cm|lb|kilo|pound|%))""")
        private val BORN = Regex("""(?i)\bborn\s+(?:in\s+)?(19\d{2}|20[01]\d)\b""")
        private val MALE = Regex("""(?i)\b(?:male|man|guy|boy)\b""")
        private val FEMALE = Regex("""(?i)\b(?:female|woman|lady|girl)\b""")

        /**
         * Pulls whatever profile facts a sentence states — "I'm 34, male, 175 cm and 72 kg",
         * "I weigh 160 pounds", "5 ft 9". Out-of-range numbers are dropped, not clamped.
         */
        fun parse(text: String, currentYear: Int = Year.now().value): BodyProfile {
            val weight = KG.find(text)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: LB.find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.let { it * 0.453592 }
                ?: WEIGH.find(text)?.groupValues?.get(1)?.toDoubleOrNull()
            val height = CM.find(text)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: FEET.find(text)?.let { m ->
                    val ft = m.groupValues[1].toInt()
                    val inch = m.groupValues[2].toIntOrNull() ?: 0
                    (ft * 12 + inch) * 2.54
                }
            val birthYear = BORN.find(text)?.groupValues?.get(1)?.toIntOrNull()
                ?: AGE.find(text)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
                    ?.takeIf { it in AGE_RANGE }?.let { currentYear - it }
            // "female" contains "male": check female first.
            val sex = when {
                FEMALE.containsMatchIn(text) -> Sex.FEMALE
                MALE.containsMatchIn(text) -> Sex.MALE
                else -> null
            }
            return BodyProfile(
                weightKg = weight?.takeIf { it in WEIGHT_RANGE }?.let { Math.round(it * 10) / 10.0 },
                heightCm = height?.takeIf { it in HEIGHT_RANGE }?.let { Math.round(it * 10) / 10.0 },
                birthYear = birthYear?.takeIf { (currentYear - it) in AGE_RANGE },
                sex = sex,
            )
        }
    }
}
