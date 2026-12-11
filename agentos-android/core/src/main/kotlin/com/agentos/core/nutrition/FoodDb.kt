package com.agentos.core.nutrition

/** One food in AgentOS's on-device database (values per 100 g). */
data class Food(val id: String, val source: String, val name: String, val per100: Nutrients) {
    /** A short card label: "Bread, chappatti or roti" → "Chappatti or roti", "Cheese, paneer" →
     *  "Paneer", "Rice, white, cooked, no added fat" → "Rice, white, cooked". */
    val label: String
        get() {
            val parts = name.split(", ")
            if (parts.size > 1 && parts[0] in setOf("Bread", "Cheese")) return parts[1].replaceFirstChar { it.uppercase() }
            return parts.filterIndexed { i, p -> i == 0 || !Regex("""(?i)^(no added fat|NFS|NS as to|made with|from |fat added)""").containsMatchIn(p) }
                .take(3).joinToString(", ")
        }
}

data class FoodPortion(val description: String, val grams: Double)

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 3 — the on-device food database: USDA FNDDS foods as eaten,
 * AgentOS recipes for Indian dishes FNDDS lacks (tools/food_db/indian_recipes.tsv), their portion
 * weights, and what people call them (tools/food_db/aliases.tsv). Built by
 * tools/food_db/build_food_db.py into app assets; pure here so it's tested on the real data.
 */
class FoodDb private constructor(
    val foods: Map<String, Food>,
    val portions: Map<String, List<FoodPortion>>,
    val aliases: Map<String, String>,
) {
    /** Description words → foods, for the fallback search. */
    private val index: Map<String, List<Food>> = buildMap<String, MutableList<Food>> {
        for (f in foods.values) for (w in words(f.name).toSet()) getOrPut(w) { mutableListOf() }.add(f)
    }

    fun food(id: String): Food? = foods[id]

    fun portionsOf(id: String): List<FoodPortion> = portions[id].orEmpty()

    /**
     * The food a spoken phrase means: an alias (the longest one contained in the phrase wins:
     * "masala dosa" over "dosa"), else the USDA food whose description contains every word, the
     * simplest such description first. Null when nothing matches every word — never a guess.
     */
    fun match(phrase: String): FoodMatch? {
        val norm = normalizePhrase(phrase)
        if (norm.isEmpty()) return null
        aliases[norm]?.let { id -> foods[id]?.let { return FoodMatch(it, MatchKind.ALIAS, norm) } }
        val padded = " $norm "
        aliases.entries.filter { (alias, _) -> padded.contains(" $alias ") }
            .maxByOrNull { it.key.length }
            ?.let { (alias, id) -> foods[id]?.let { return FoodMatch(it, MatchKind.ALIAS, alias) } }
        val tokens = words(norm).filter { it !in STOP }
        if (tokens.isEmpty()) return null
        val candidates = tokens.map { index[it].orEmpty().toSet() }.reduce { a, b -> a intersect b }
        val best = candidates.minWithOrNull(
            compareBy<Food>(
                // The phrase's first word should be the description's first word ("Banana, raw").
                { if (words(it.name).firstOrNull() == tokens.first()) 0 else 1 },
                { if (Regex("""\bNFS\b|no added fat|, raw\b|NS as to""").containsMatchIn(it.name)) 0 else 1 },
                { it.name.length },
            ),
        ) ?: return null
        return FoodMatch(best, MatchKind.SEARCH)
    }

    companion object {
        private val STOP = setOf("of", "a", "an", "the", "some", "with", "and", "my", "plain", "fresh", "homemade", "home", "made", "piece", "pieces")

        fun parse(foodsTsv: String, portionsTsv: String, aliasesTsv: String): FoodDb {
            val foods = LinkedHashMap<String, Food>()
            foodsTsv.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("id\t") }.forEach { line ->
                val c = line.split('\t')
                fun d(i: Int) = c.getOrNull(i)?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
                foods[c[0]] = Food(c[0], c[1], c[2], Nutrients(d(3), d(4), d(5), d(6), null, d(7), d(8), d(9), d(10), d(11), d(12)))
            }
            val portions = HashMap<String, MutableList<FoodPortion>>()
            portionsTsv.lineSequence().filter { it.isNotBlank() && !it.startsWith("id\t") }.forEach { line ->
                val c = line.split('\t')
                c.getOrNull(2)?.toDoubleOrNull()?.let { g -> portions.getOrPut(c[0]) { mutableListOf() }.add(FoodPortion(c[1], g)) }
            }
            // Keys normalised exactly like spoken phrases (singular words), so "oats" and "chaas" match.
            val aliases = aliasesTsv.lineSequence().filter { it.isNotBlank() && !it.startsWith("alias\t") }
                .associate { l -> normalizePhrase(l.substringBefore('\t')) to l.substringAfter('\t') }
            return FoodDb(foods, portions, aliases)
        }

        /** Lowercase words, simple plurals made singular ("rotis" → "roti", "idlies" → "idli"). */
        fun words(text: String): List<String> = Regex("""[a-z]+""").findAll(text.lowercase()).map { singular(it.value) }.toList()

        fun normalizePhrase(text: String): String = words(text).joinToString(" ")

        internal fun singular(w: String): String = when {
            w.length <= 3 -> w
            w.endsWith("ies") && w.length > 4 -> w.dropLast(3) + "i" // idlies → idli
            w.endsWith("oes") -> w.dropLast(2) // tomatoes → tomato
            w.endsWith("ss") || w.endsWith("us") -> w // glass, hummus
            w.endsWith("s") -> w.dropLast(1)
            else -> w
        }
    }
}

enum class MatchKind { ALIAS, SEARCH }

/** [alias] is the everyday name that matched ("roti"), shown instead of USDA's ("Bread, chappatti or roti"). */
data class FoodMatch(val food: Food, val kind: MatchKind, val alias: String? = null) {
    val displayName: String get() = alias?.replaceFirstChar { it.uppercase() } ?: food.label
}

/**
 * Household measures → grams for a given food. Uses the food's own USDA portion weights where they
 * exist (1 cup of cooked rice = 158 g, a medium roti = 40 g), and fixed volumes otherwise:
 * katori 150 ml, bowl 250 ml, glass 250 ml, cup 240 ml, tablespoon 15 ml, teaspoon 5 ml —
 * converted with the food's own cup weight. Null when the food has nothing to convert with (a
 * "katori of roti", "2 dals"): the card then asks, never guesses.
 *
 * HUMAN CHECKPOINT (Ilan): the katori/bowl/glass volumes are first drafts.
 */
object HouseholdMeasures {
    const val KATORI_ML = 150.0
    const val BOWL_ML = 250.0
    const val GLASS_ML = 250.0
    const val CUP_ML = 240.0

    /** Units a sentence can name, normalised. */
    val UNITS = mapOf(
        "g" to "g", "gm" to "g", "gms" to "g", "gram" to "g", "grams" to "g", "kg" to "kg",
        "ml" to "ml", "l" to "l", "litre" to "l", "liter" to "l",
        "katori" to "katori", "katoris" to "katori", "katoori" to "katori", "vati" to "katori",
        "bowl" to "bowl", "bowls" to "bowl", "cup" to "cup", "cups" to "cup", "glass" to "glass", "glasses" to "glass",
        "tumbler" to "glass", "tumblers" to "glass", "plate" to "plate", "plates" to "plate",
        "tablespoon" to "tbsp", "tablespoons" to "tbsp", "tbsp" to "tbsp", "spoon" to "tbsp", "spoons" to "tbsp",
        "teaspoon" to "tsp", "teaspoons" to "tsp", "tsp" to "tsp",
        "slice" to "slice", "slices" to "slice", "piece" to "piece", "pieces" to "piece", "pc" to "piece", "pcs" to "piece",
    )

    private val NOT_A_PIECE = Regex("""(?i)^1 (cup|tablespoon|teaspoon|oz|fl oz|surface inch|linear inch|cubic inch|container|package|individual|single serving|guideline|serving|slice|pat|stick)""")

    fun cupGrams(portions: List<FoodPortion>): Double? =
        (portions.firstOrNull { it.description.equals("1 cup", true) }
            ?: portions.firstOrNull { Regex("""(?i)^1 cup, (cooked|prepared|NFS)""").containsMatchIn(it.description) }
            ?: portions.firstOrNull { Regex("""(?i)^1 cup\b""").containsMatchIn(it.description) && !Regex("""(?i)mashed|chopped|diced|sliced|pieces|shredded|cubed""").containsMatchIn(it.description) })
            ?.grams

    /** Grams for [qty] × [unit] of a food with [portions]; [size] is small/medium/large when said. */
    fun grams(qty: Double, unit: String?, size: String?, portions: List<FoodPortion>): Double? {
        val cup = cupGrams(portions)
        fun byVolume(ml: Double) = cup?.let { it * ml / CUP_ML }
        fun named(word: String) = portions.firstOrNull { Regex("""(?i)^1 $word\b""").containsMatchIn(it.description) }?.grams
        val one = when (unit) {
            "g" -> 1.0
            "kg" -> 1000.0
            "ml" -> cup?.let { it / CUP_ML } ?: 1.0
            "l" -> (cup?.let { it / CUP_ML } ?: 1.0) * 1000
            "cup" -> named("cup") ?: cup
            "katori" -> named("katori") ?: byVolume(KATORI_ML)
            "bowl" -> named("bowl") ?: byVolume(BOWL_ML)
            "glass" -> named("glass") ?: named("tumbler") ?: byVolume(GLASS_ML)
            "plate" -> named("plate")
            "tbsp" -> named("tablespoon") ?: byVolume(15.0)
            "tsp" -> named("teaspoon") ?: byVolume(5.0)
            "slice" -> portions.filter { Regex("""(?i)^1 .*slice""").containsMatchIn(it.description) }.let { slices ->
                (size?.let { s -> slices.firstOrNull { it.description.contains(s, true) } }
                    ?: slices.firstOrNull { Regex("""(?i)medium|regular""").containsMatchIn(it.description) } ?: slices.firstOrNull())?.grams
            }
            null, "piece" -> piece(size, portions)
            else -> null
        } ?: return null
        return qty * one
    }

    /** One countable item: the size asked for, else medium/regular, else "1 item"/"1 <name>". */
    fun piece(size: String?, portions: List<FoodPortion>): Double? {
        val pieces = portions.filter { it.description.startsWith("1 ") && !NOT_A_PIECE.containsMatchIn(it.description) }
        if (pieces.isEmpty()) return null
        size?.let { s -> pieces.firstOrNull { it.description.contains(s, true) }?.let { return it.grams } }
        return (pieces.firstOrNull { Regex("""(?i)\bmedium\b""").containsMatchIn(it.description) }
            ?: pieces.firstOrNull { Regex("""(?i)\bregular\b|\bitem\b""").containsMatchIn(it.description) }
            ?: pieces.firstOrNull { !Regex("""(?i)\b(small|large|extra)\b""").containsMatchIn(it.description) }
            ?: pieces.first()).grams
    }
}
