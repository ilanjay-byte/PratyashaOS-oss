package com.agentos.core.nutrition

/** One thing eaten, as said: "2 rotis", "a katori of dal", "rice" (no amount). */
data class SpokenItem(val qty: Double?, val unit: String?, val size: String?, val phrase: String, val said: String)

data class SpokenMeal(val items: List<SpokenItem>, val mealType: String?)

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 3 — splits a spoken meal into items with amounts:
 * "I had 2 rotis, a katori of dal and rice for lunch" →
 *   (2, -, roti) (1, katori, dal) (-, -, rice), lunch.
 * Pure; amounts it doesn't hear stay null so the card asks for them.
 */
object MealParser {
    private val LEAD = Regex("""(?i)^\s*(?:(?:for|at)\s+(?:breakfast|lunch|dinner|snacks?|tiffin)\s*,?\s*)?(?:i|we)?\s*(?:just\s+|also\s+)?(?:had|ate|have\s+had|have\s+eaten|eaten|log(?:ged)?|add(?:ed)?|drank|drink)\s+""")
    private val MEAL = Regex("""(?i)\b(?:for|at|in|as)\s+(?:my\s+|an?\s+|the\s+)?(breakfast|lunch|dinner|snacks?|tiffin|evening\s+snack)\b|\b(breakfast|lunch|dinner)\s*:""")
    private val TAIL = Regex("""(?i)\s*(?:(?:for|at|in|as|to)\s+(?:my\s+|an?\s+|the\s+)?(?:breakfast|lunch|dinner|snacks?|tiffin|evening\s+snack)|today|this\s+(?:morning|afternoon|evening)|just\s+now|now)\s*[.!]?\s*$""")
    // "with" separates dishes ("idli with sambar") but not what's in a drink ("coffee with milk",
    // "tea without sugar"), and "without" never does.
    private val SPLIT = Regex("""(?i)\s*(?:,|;|\band\b|\bwith\b(?!\s+(?:milk|sugar|honey|jaggery|lemon|ghee|cream)\b)|\balong\s+with\b|&|\+|\bplus\b)\s*""")

    private val NUMBER_WORDS = mapOf(
        "a" to 1.0, "an" to 1.0, "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0, "five" to 5.0, "six" to 6.0,
        "seven" to 7.0, "eight" to 8.0, "nine" to 9.0, "ten" to 10.0, "half" to 0.5, "quarter" to 0.25, "couple" to 2.0,
        "single" to 1.0, "dozen" to 12.0,
    )
    private const val NUM = """(\d+(?:\.\d+)?|\d+/\d+|one\s+and\s+a\s+half|(?:a\s+)?couple(?:\s+of)?|half(?:\s+an?)?|a\s+quarter(?:\s+of)?|an?|one|two|three|four|five|six|seven|eight|nine|ten|single|dozen)"""
    private val ITEM = Regex(
        """(?i)^(?:$NUM\s*)?(?:(small|medium|large|big)\s+)?(?:(${HouseholdMeasures.UNITS.keys.sortedByDescending { it.length }.joinToString("|")})\b\.?\s*(?:of\s+)?)?(.+)$""",
    )

    fun parse(text: String): SpokenMeal {
        val mealType = MEAL.find(text)?.let { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).lowercase() }
            ?.let { if (it.startsWith("snack") || it == "tiffin" || it.contains("evening")) "snack" else it }
        var body = text.replace(Regex("""(?i)^\s*(breakfast|lunch|dinner)\s*:\s*"""), "")
        body = LEAD.replace(body, "")
        // "one and a half parathas" is one amount, not two items.
        body = Regex("""(?i)\b(\d+|one|two|three|four|five)\s+and\s+a\s+half\b""").replace(body) { m ->
            ((m.groupValues[1].toDoubleOrNull() ?: NUMBER_WORDS.getValue(m.groupValues[1].lowercase())) + 0.5).toString()
        }
        body = TAIL.replace(body, "")
        body = Regex("""(?i)\s*(?:for|at|in|as)\s+(?:my\s+|an?\s+|the\s+)?(?:evening\s+)?(?:breakfast|lunch|dinner|snacks?|tiffin)\s*""").replace(body, " ")
        val items = SPLIT.split(body.trim().trimEnd('.', '!')).map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull(::item)
        return SpokenMeal(items, mealType)
    }

    private fun item(raw: String): SpokenItem? {
        val m = ITEM.matchEntire(raw.trim()) ?: return null
        val qty = m.groupValues[1].takeIf { it.isNotBlank() }?.let(::number)
        val size = m.groupValues[2].lowercase().ifEmpty { null }?.let { if (it == "big") "large" else it }
        val unit = m.groupValues[3].lowercase().ifEmpty { null }?.let { HouseholdMeasures.UNITS[it] }
        val phrase = m.groupValues[4].trim().removePrefix("of ").trim()
        if (phrase.isEmpty()) return null
        // "a" alone with no unit is "one" ("a roti"); kept as qty 1.
        return SpokenItem(qty, unit, size, phrase, raw.trim())
    }

    private fun number(s: String): Double? {
        val t = s.trim().lowercase().replace(Regex("""\s+"""), " ")
        t.toDoubleOrNull()?.let { return it }
        Regex("""^(\d+)/(\d+)$""").matchEntire(t)?.let { return it.groupValues[1].toDouble() / it.groupValues[2].toDouble() }
        if (t == "one and a half") return 1.5
        if (t.startsWith("half")) return 0.5
        if (t.startsWith("a quarter")) return 0.25
        if (t.contains("couple")) return 2.0
        return NUMBER_WORDS[t]
    }
}

/** A meal ready for the card: each item matched to a food, with grams when the amount was said. */
data class MealDraft(val items: List<DraftItem>, val mealType: String?) {
    val complete: Boolean get() = items.isNotEmpty() && items.all { it.food != null && it.grams != null }
    val total: Nutrients get() = items.mapNotNull { it.nutrients }.fold(Nutrients()) { a, b -> a + b }
}

data class DraftItem(
    val said: String,
    val food: Food?,
    /** The everyday name ("Roti") when an alias matched, else the food's short label. */
    val displayName: String?,
    val grams: Double?,
    /** How the amount was worked out ("2 × medium (40 g)") or why it's missing. */
    val amountNote: String,
    /** For a plain "coffee"/"tea": the kinds to choose between (food is null until the user picks). */
    val options: List<DraftOption> = emptyList(),
) {
    val nutrients: Nutrients? get() = if (food != null && grams != null) food.per100.scaled(grams / 100.0) else null
}

/** One kind of an ambiguous drink, with grams for the amount that was said (null if none was). */
data class DraftOption(val label: String, val food: Food, val grams: Double?)

/**
 * A plain "coffee" or "tea" doesn't say whether there's milk, and the difference is ~2 vs ~90 kcal
 * a cup. Rather than default either way, the card asks. "Chai", "kaapi", "black coffee", "milk
 * tea"… are specific and match directly.
 */
object AmbiguousDrinks {
    val KINDS: Map<String, List<Pair<String, String>>> = mapOf(
        "coffee" to listOf("Black coffee" to "fndds:2710375", "Coffee with milk" to "recipe:filter_coffee"),
        "tea" to listOf("Black tea" to "fndds:2710488", "Tea with milk" to "recipe:chai"),
    )
    private val FILLER = setOf("a", "an", "some", "my", "hot", "cup", "small", "large", "strong", "fresh")

    /** The bare drink word when [phrase] says nothing more than "coffee"/"tea" ("a hot coffee"). */
    fun bare(phrase: String): String? = FoodDb.words(phrase).filter { it !in FILLER }.singleOrNull()?.takeIf { it in KINDS }
}

object MealDrafter {
    fun draft(db: FoodDb, meal: SpokenMeal): MealDraft = MealDraft(
        meal.items.map { item ->
            AmbiguousDrinks.bare(item.phrase)?.let { drink ->
                val options = AmbiguousDrinks.KINDS.getValue(drink).mapNotNull { (label, id) ->
                    val food = db.food(id) ?: return@mapNotNull null
                    val grams = if (item.qty == null && item.unit == null) null
                    else HouseholdMeasures.grams(item.qty ?: 1.0, item.unit, item.size, db.portionsOf(id))
                    DraftOption(label, food, grams)
                }
                return@map DraftItem(item.said, null, drink.replaceFirstChar { it.uppercase() }, null, "black or with milk?", options)
            }
            val match = db.match(item.phrase)
            val food = match?.food
            if (food == null) {
                DraftItem(item.said, null, null, null, "not found")
            } else {
                val portions = db.portionsOf(food.id)
                val grams = when {
                    item.qty == null && item.unit == null -> null
                    else -> HouseholdMeasures.grams(item.qty ?: 1.0, item.unit, item.size, portions)
                }
                val note = when {
                    grams == null && item.qty == null && item.unit == null -> "how much?"
                    grams == null -> "couldn't convert \"${item.said}\" — how much?"
                    item.unit == "g" || item.unit == "ml" -> "${Nutrients.fmt(grams)} ${item.unit}"
                    else -> "${item.said.trim()} ≈ ${Nutrients.fmt(grams)} g"
                }
                DraftItem(item.said, food, match.displayName, grams, note)
            }
        },
        meal.mealType,
    )
}
