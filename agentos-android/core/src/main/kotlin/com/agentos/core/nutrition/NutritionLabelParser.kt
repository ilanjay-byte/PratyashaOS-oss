package com.agentos.core.nutrition

import kotlin.math.abs

/** One OCR text box with its position in the photo (pixels). */
data class OcrToken(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val confidence: Float = 1f,
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val height: Int get() = bottom - top
}

enum class LabelBasis { PER_100G, PER_100ML }

/**
 * A nutrition panel read off a package. [per100] is always filled when the panel is usable (from
 * the printed per-100 values, or derived from per-serving values and the serving size).
 */
data class NutritionLabel(
    val per100: Nutrients,
    val basis: LabelBasis,
    val perServing: Nutrients?,
    val servingSize: Double?,
    val netQuantity: Double?,
    /** Things the user should check before trusting the numbers. Empty = consistent panel. */
    val warnings: List<String>,
) {
    val unit: String get() = if (basis == LabelBasis.PER_100ML) "ml" else "g"

    /** Nutrients in [amount] g (or ml) of the product. */
    fun forAmount(amount: Double): Nutrients = per100.scaled(amount / 100.0)
}

sealed interface LabelParseResult {
    data class Parsed(val label: NutritionLabel) : LabelParseResult
    /** Not enough of the panel was read to log anything honestly. */
    data class Unreadable(val reason: String, val partial: Nutrients?) : LabelParseResult
}

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 1 — reads an Indian (FSSAI 2020) nutrition panel from OCR boxes.
 * Pure. Two readings are merged, the table one winning where both have a value:
 *
 * **Table** — row labels ("Protein (g)", "Omega-9 (g)", "Iron (mg)": every row, tracked or not,
 * so each consumes its own value) are matched to each column's number boxes **in order**. On a
 * curved pack the value column drifts up to a row from its labels (real F34 flax-seed captures),
 * so nearest-row matching shifts values; equal counts zip, otherwise an order-preserving alignment
 * with gaps. Columns come from header boxes ("Per 100 g", "Per serve", "%RDA"), including headers
 * OCR split into "Per" / "100g" / "Serve"; %RDA is never an amount.
 *
 * **Text** — for panels printed as a paragraph ("ENERGY (kcal) - 285, 2%; PROTEIN (g) - 0.3; …")
 * or label-and-value lines ("Protein 19.6g"): the first number after each nutrient name, %RDA
 * figures skipped, stopping at the next nutrient name.
 *
 * Nutrient names are matched fuzzily (OCR read "Prein", "Cdores (kcal)", "Total tat",
 * "Saturated 1at", "Cholesterdl", "TOTALSUGARS"). Nothing is guessed: an unread value stays null.
 * An impossible value (more than 100 g of a macro per 100 g) is repaired only when moving the
 * decimal point makes energy agree with protein/carbs/fat, and the user is told; otherwise it is
 * dropped. An inconsistent panel comes back with warnings.
 */
object NutritionLabelParser {

    /** Fewer than this many of energy/protein/carbs/fat read → unreadable. */
    private const val MIN_CORE_VALUES = 3

    private enum class Field(val label: String, val unit: Dim) {
        KCAL("energy", Dim.KCAL), PROTEIN("protein", Dim.G), CARBS("carbohydrate", Dim.G), SUGAR("sugars", Dim.G),
        ADDED_SUGAR("added sugars", Dim.G), FAT("fat", Dim.G), SAT_FAT("saturated fat", Dim.G),
        TRANS_FAT("trans fat", Dim.G), FIBRE("fibre", Dim.G), CHOLESTEROL("cholesterol", Dim.MG), SODIUM("sodium", Dim.MG),
        /** A row AgentOS doesn't track (MUFA, Omega-3, Calcium…): it still owns its value. */
        OTHER("", Dim.G),
    }

    private enum class Dim { KCAL, G, MG }

    private val PER_100 = Regex("""(?i)per\s*100\s*(?:g|gm|ml|m)\b|\b100\s*(?:g|gm|ml|m)\b""")
    private val SERVE_WORD = Regex("""(?i)^\W*(?:per\s*)?se[rv]\w{1,5}\W*$""")
    private val PER_SERVE_HEADER = Regex("""(?i)\bper\s*se[a-z]{2,6}\b""")

    fun parse(tokens: List<OcrToken>): LabelParseResult {
        val clean = tokens.filter { it.text.isNotBlank() }.map { it.copy(text = normalize(it.text)) }
        val rows = groupRows(clean)
        val allText = fixDigits(rows.joinToString("\n") { r -> r.joinToString(" ") { it.text } })
        val basis = if (Regex("""(?i)100\s*ml\b|100\s*m\b""").containsMatchIn(allText)) LabelBasis.PER_100ML else LabelBasis.PER_100G

        val table = tableExtract(clean)
        val textIsPerServe = when {
            table.columns.any { it.column == Column.PER_100 } -> false
            table.columns.any { it.column == Column.PER_SERVE } -> true
            Regex("""(?i)per\s*100""").containsMatchIn(allText) -> false
            else -> Regex("""(?i)per\s*serv""").containsMatchIn(allText)
        }
        val text = textExtract(allText)
        val per100 = table.per100.toMutableMap()
        val perServe = table.perServe.toMutableMap()
        for ((f, v) in text) (if (textIsPerServe) perServe else per100).putIfAbsent(f, v)

        val servingSize = servingSize(allText)
        val servingsPerPack = servingsPerPack(allText)
        val netQuantity = netQuantity(allText)
            ?: if (servingSize != null && servingsPerPack != null && servingsPerPack > 0) servingSize * servingsPerPack else null

        val warnings = mutableListOf<String>()
        val printed100 = per100.toNutrients()
        val fromServe = servingSize?.takeIf { it > 0 }?.let { s -> perServe.toNutrients().scaled(100.0 / s) }
        var resolved = when {
            coreCount(printed100) >= MIN_CORE_VALUES -> fromServe?.let { fillGaps(printed100, it) } ?: printed100
            fromServe != null && coreCount(fromServe) >= MIN_CORE_VALUES -> {
                warnings += "Worked out per 100 ${if (basis == LabelBasis.PER_100ML) "ml" else "g"} from the per-serving values"
                fillGaps(fromServe, printed100)
            }
            else -> printed100
        }
        resolved = repair(resolved, warnings)
        if (coreCount(resolved) < MIN_CORE_VALUES) {
            val reason = when {
                clean.isEmpty() -> "No text found in the photo"
                resolved.knownCount() == 0 -> "Couldn't find nutrition values in the photo"
                perServe.isNotEmpty() && servingSize == null -> "Read only per-serving values and couldn't find the serving size"
                else -> "Read only part of the nutrition values"
            }
            return LabelParseResult.Unreadable(reason, resolved.takeIf { it.knownCount() > 0 })
        }

        if (resolved.atwaterMismatch() == true) {
            warnings += "Energy doesn't match protein, carbs and fat, so one number may be misread"
        }
        val macroSum = (resolved.proteinG ?: 0.0) + (resolved.carbsG ?: 0.0) + (resolved.fatG ?: 0.0)
        if (basis == LabelBasis.PER_100G && macroSum > 102) warnings += "Protein, carbs and fat add up to more than 100 g per 100 g"
        listOf(Triple(resolved.sugarG, resolved.carbsG, "sugars than carbohydrate"), Triple(resolved.satFatG, resolved.fatG, "saturated fat than total fat"))
            .forEach { (part, whole, what) -> if (part != null && whole != null && part > whole + 0.5) warnings += "More $what" }
        return LabelParseResult.Parsed(
            NutritionLabel(
                per100 = resolved,
                basis = basis,
                perServing = servingSize?.let { resolved.scaled(it / 100.0) },
                servingSize = servingSize,
                netQuantity = netQuantity,
                warnings = warnings,
            ),
        )
    }

    private fun coreCount(n: Nutrients) = listOf(n.kcal, n.proteinG, n.carbsG, n.fatG).count { it != null }

    private fun fillGaps(primary: Nutrients, extra: Nutrients) = Nutrients(
        primary.kcal ?: extra.kcal, primary.proteinG ?: extra.proteinG, primary.carbsG ?: extra.carbsG, primary.sugarG ?: extra.sugarG,
        primary.addedSugarG ?: extra.addedSugarG, primary.fatG ?: extra.fatG, primary.satFatG ?: extra.satFatG,
        primary.transFatG ?: extra.transFatG, primary.fibreG ?: extra.fibreG, primary.cholesterolMg ?: extra.cholesterolMg,
        primary.sodiumMg ?: extra.sodiumMg,
    )

    // --- impossible values ----------------------------------------------------------------------

    /**
     * A macro over 100 g per 100 g (or energy over 900 kcal) can't be real: OCR dropped a decimal
     * point ("705" for 70.5). Moving the point is accepted only when it makes energy agree with
     * protein/carbs/fat; otherwise the value is dropped, never kept.
     */
    private fun repair(n: Nutrients, warnings: MutableList<String>): Nutrients {
        var cur = n
        fun grams(get: (Nutrients) -> Double?, set: (Nutrients, Double?) -> Nutrients, name: String) {
            val v = get(cur) ?: return
            if (v <= 100.5) return
            val fixed = listOf(v / 10, v / 100).firstOrNull { c -> c <= 100 && set(cur, c).atwaterMismatch() == false }
            cur = set(cur, fixed)
            warnings += if (fixed != null) "Read $name as ${Nutrients.fmt(fixed)} g (the photo showed ${Nutrients.fmt(v)})"
            else "Couldn't read $name (the photo showed an impossible ${Nutrients.fmt(v)} g per 100 g)"
        }
        grams({ it.proteinG }, { x, v -> x.copy(proteinG = v) }, "protein")
        grams({ it.carbsG }, { x, v -> x.copy(carbsG = v) }, "carbohydrate")
        grams({ it.fatG }, { x, v -> x.copy(fatG = v) }, "fat")
        listOf<Pair<(Nutrients) -> Double?, (Nutrients) -> Nutrients>>(
            { x: Nutrients -> x.sugarG } to { x: Nutrients -> x.copy(sugarG = null) },
            { x: Nutrients -> x.addedSugarG } to { x: Nutrients -> x.copy(addedSugarG = null) },
            { x: Nutrients -> x.satFatG } to { x: Nutrients -> x.copy(satFatG = null) },
            { x: Nutrients -> x.transFatG } to { x: Nutrients -> x.copy(transFatG = null) },
            { x: Nutrients -> x.fibreG } to { x: Nutrients -> x.copy(fibreG = null) },
        ).forEach { (get, clear) -> if ((get(cur) ?: 0.0) > 100.5) cur = clear(cur) }
        cur.kcal?.let { k ->
            if (k > 905) {
                val fixed = listOf(k / 10, k / 100).firstOrNull { c -> cur.copy(kcal = c).atwaterMismatch() == false }
                cur = cur.copy(kcal = fixed)
                warnings += if (fixed != null) "Read energy as ${Nutrients.fmt(fixed)} kcal (the photo showed ${Nutrients.fmt(k)})"
                else "Couldn't read energy (the photo showed an impossible ${Nutrients.fmt(k)} kcal per 100 g)"
            }
        }
        return cur
    }

    // --- nutrient names -------------------------------------------------------------------------

    private data class Hit(val field: Field, val start: Int, val end: Int)

    private val WORD = Regex("""[A-Za-z0-9]+""")
    private val OTHER_PREFIXES = listOf(
        "mono", "poly", "unsat", "mufa", "pufa", "omega", "calcium", "iron", "potass", "magnes", "vitamin", "chlorid",
        "fructose", "zinc", "phosph", "lactose", "starch", "polyol", "salt",
    )

    private fun lev(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }

    private fun near(w: String, target: String, edits: Int) = abs(w.length - target.length) <= edits && lev(w, target) <= edits

    private enum class Kind { ENERGY, KCAL_UNIT, PROTEIN, CARBS, SUGAR, FIBRE, CHOL, SODIUM, FAT, TOTAL, ADDED, SAT, TRANS, DIETARY, OTHER }

    /** What one word (OCR digits inside letters already mapped back: "1at" → "lat") names. */
    private fun kindOf(w: String): Kind? {
        if (w.length < 2) return null
        return when {
            OTHER_PREFIXES.any { w.startsWith(it) } || w == "unsaturated" -> Kind.OTHER
            near(w, "energy", 2) || near(w, "calories", 2) || near(w, "calorie", 2) -> Kind.ENERGY
            w.length in 3..4 && (near(w, "kcal", 1) || w == "hcal") -> Kind.KCAL_UNIT
            w.length >= 5 && near(w, "protein", 2) -> Kind.PROTEIN
            w.contains("hydrat") || w.startsWith("carb") || near(w, "carbohydrate", 3) || near(w, "carbohydrates", 3) -> Kind.CARBS
            w.length >= 4 && (near(w, "sugar", 1) || near(w, "sugars", 1)) -> Kind.SUGAR
            near(w, "fibre", 1) || near(w, "fiber", 1) -> Kind.FIBRE
            w.startsWith("chol") || near(w, "cholesterol", 3) -> Kind.CHOL
            w.length >= 4 && near(w, "sodium", 2) -> Kind.SODIUM
            Regex("""^f[a4]t?s?$|^[tl][a4]ts?$""").matches(w) -> Kind.FAT
            w.length >= 4 && near(w, "total", 1) -> Kind.TOTAL
            w.length >= 4 && near(w, "added", 2) -> Kind.ADDED
            near(w, "saturated", 3) || w == "sat" -> Kind.SAT
            near(w, "trans", 1) -> Kind.TRANS
            near(w, "dietary", 2) -> Kind.DIETARY
            else -> null
        }
    }

    /** Glued words ("TOTALSUGARS", "SATURATEDFAT", "TOTALFATg") split into kinds. */
    private fun kindsOf(raw: String): List<Kind> {
        val w = raw.lowercase().let { s -> if (s.any { it.isLetter() }) s.map { c -> when (c) { '1' -> 'l'; '0' -> 'o'; '5' -> 's'; else -> c } }.joinToString("") else s }
        if (w.none { it.isLetter() }) return emptyList()
        val modifiers = setOf(Kind.TOTAL, Kind.ADDED, Kind.SAT, Kind.TRANS, Kind.DIETARY)
        val whole = kindOf(w)
        if (whole != null && whole !in modifiers) return listOf(whole)
        val trimmed = w.removeSuffix("mg").removeSuffix("g")
        if (trimmed != w) kindOf(trimmed)?.takeIf { it !in modifiers }?.let { return listOf(it) }
        // Split before accepting a lone modifier: "SATURATEDFAT" is also near "saturated".
        for (cut in 3..(trimmed.length - 2)) {
            val a = kindOf(trimmed.substring(0, cut))?.takeIf { it in modifiers } ?: continue
            val rest = trimmed.substring(cut)
            // "TransFatnot": the name may run into the next word.
            val b = (rest.length downTo 2).firstNotNullOfOrNull { k -> kindOf(rest.take(k))?.takeIf { it !in modifiers } }
            if (b != null) return listOf(a, b)
        }
        return listOfNotNull(whole)
    }

    /** Every nutrient name in [text], with its span. Units ("409 kcal", "2000kcal") aren't names. */
    private fun findHits(text: String): List<Hit> {
        val words = WORD.findAll(text).toList()
        val hits = mutableListOf<Hit>()
        var modifier: Kind? = null
        var modStart = -1
        for (m in words) {
            val kinds = kindsOf(m.value)
            if (kinds.isEmpty()) { if (m.value.any { it.isLetter() }) modifier = null; continue }
            for (k in kinds) {
                val start = if (modifier != null) modStart else m.range.first
                val end = m.range.last + 1
                val field = when (k) {
                    Kind.TOTAL, Kind.ADDED, Kind.SAT, Kind.TRANS, Kind.DIETARY -> { modifier = k; modStart = m.range.first; null }
                    Kind.ENERGY -> Field.KCAL
                    Kind.KCAL_UNIT -> {
                        // "409 kcal" / "(2000kcal diet)": a unit after a number, not a row name.
                        val before = text.substring(0, m.range.first).trimEnd()
                        if (before.lastOrNull()?.isDigit() == true || m.value.first().isDigit()) null else Field.KCAL
                    }
                    Kind.PROTEIN -> Field.PROTEIN
                    Kind.CARBS -> Field.CARBS
                    Kind.SUGAR -> if (modifier == Kind.ADDED) Field.ADDED_SUGAR else Field.SUGAR
                    Kind.FIBRE -> Field.FIBRE
                    Kind.CHOL -> Field.CHOLESTEROL
                    Kind.SODIUM -> Field.SODIUM
                    Kind.FAT -> when (modifier) { Kind.SAT -> Field.SAT_FAT; Kind.TRANS -> Field.TRANS_FAT; else -> Field.FAT }
                    Kind.OTHER -> Field.OTHER
                }
                if (field != null) {
                    val prev = hits.lastOrNull()
                    // "Energy (kcal)", "Saturated Fat": one name, not two.
                    if (prev != null && prev.field == field && start - prev.end <= 3) hits[hits.lastIndex] = prev.copy(end = end)
                    else hits += Hit(field, start, end)
                    modifier = null
                }
            }
        }
        // A bare "Saturated"/"Trans" row (fat word lost) still names its row.
        return hits
    }

    private fun fieldOf(text: String): Field? = findHits(text).firstOrNull()?.field

    // --- text reading ---------------------------------------------------------------------------

    private val UNIT_PAREN = Regex("""(?i)\(\s*(?:k\s*c?\s*a\s*[l1i]|kal|hcal|kj|mg|mcg|gm|g|gl|ml)\s*[)\]]?""")
    private val TEXT_VALUE = Regex("""(?i)\b(trace|nil)\b|(nmt|not\s*more\s*than|less\s*than|<)?\s*(\d+(?:\.\d+)?)\s*(%)?""")

    /**
     * First value after each nutrient name, up to the next name, within the nutrition section only
     * (from "Nutrition…" to "Ingredients"/"Allergen"/maker's address), so a "Sugar" in the
     * ingredient list never picks up a number.
     */
    private fun textExtract(fullText: String): Map<Field, Double> {
        val start = Regex("""(?i)nutri""").find(fullText)?.range?.first ?: 0
        val end = Regex("""(?i)ingredient|allergen|manufactur|mfd\.?\s*by|mk?td\.?\s*by|lic\.?\s*no|customer\s*care|best\s*before""")
            .findAll(fullText).firstOrNull { it.range.first > start + 20 }?.range?.first ?: fullText.length
        val text = fullText.substring(start, end)
        val hits = findHits(text)
        val out = mutableMapOf<Field, Double>()
        for ((i, h) in hits.withIndex()) {
            if (h.field == Field.OTHER || h.field in out) continue
            val stop = minOf(hits.getOrNull(i + 1)?.start ?: text.length, h.end + 40)
            if (stop <= h.end) continue
            val window = text.substring(h.end, stop).replace(UNIT_PAREN, " ")
            for (m in TEXT_VALUE.findAll(window)) {
                if (m.groupValues[1].isNotEmpty()) { out[h.field] = 0.0; break }
                if (m.groupValues[4].isNotEmpty()) continue // %RDA
                val v = m.groupValues[3].toDoubleOrNull() ?: continue
                val unitAfter = window.substring(m.range.last + 1).trimStart().lowercase()
                out[h.field] = when {
                    m.groupValues[2].trim() == "<" -> 0.0
                    h.field == Field.KCAL && unitAfter.startsWith("kj") -> v / 4.184
                    h.field.unit == Dim.G && unitAfter.startsWith("mg") -> v / 1000
                    h.field.unit == Dim.MG && unitAfter.startsWith("g") && !unitAfter.startsWith("gm") -> v * 1000
                    else -> v
                }
                break
            }
        }
        return out
    }

    // --- table reading --------------------------------------------------------------------------

    private enum class Column { PER_100, PER_SERVE, RDA, IGNORED }

    private data class ColumnPos(val column: Column, val x: Int)

    private class TableResult(val per100: Map<Field, Double>, val perServe: Map<Field, Double>, val columns: List<ColumnPos>)

    private data class Value(val text: String, val x: Int, val y: Int, val left: Int, val right: Int, val height: Int)

    private fun tableExtract(tokens: List<OcrToken>): TableResult {
        val labels = tokens.filter(::isLabel).sortedBy { it.centerY }
        val headerColumns = columnsOf(tokens)
        if (labels.isEmpty()) return TableResult(emptyMap(), emptyMap(), headerColumns)
        val rowH = labels.map { it.height }.sorted()[labels.size / 2].coerceAtLeast(1)
        // Labels carrying their own value ("Protein 19.6g") are read by the text pass instead.
        val rowLabels = labels.filter { !hasInlineValue(it.text) }
        if (rowLabels.isEmpty()) return TableResult(emptyMap(), emptyMap(), headerColumns)
        val values = valueTokens(tokens, rowLabels, rowH)
        var columns = headerColumns
        // No per-100 header but numbers left of the per-serve column: FSSAI prints per 100 first.
        val serveX = columns.firstOrNull { it.column == Column.PER_SERVE }?.x
        if (columns.none { it.column == Column.PER_100 } && serveX != null) {
            values.filter { it.x < serveX - rowH * 1.5 }.map { it.x }.sorted().let { xs ->
                if (xs.size >= 3) columns = columns + ColumnPos(Column.PER_100, xs[xs.size / 2])
            }
        }
        if (columns.none { it.column != Column.RDA }) {
            // No usable header: the leftmost column of numbers is per 100; others aren't guessed at.
            val xs = values.map { it.x }.sorted()
            if (xs.isNotEmpty()) {
                val first = xs.first()
                columns = columns + ColumnPos(Column.PER_100, first) + xs.filter { it - first > rowH * 2 }.take(1).map { ColumnPos(Column.IGNORED, it) }
            }
        }
        val per100 = mutableMapOf<Field, Double>()
        val perServe = mutableMapOf<Field, Double>()
        val byColumn = columnChains(values, rowH).groupBy { chain -> columns.minBy { abs(it.x - chain.first().x) } }
            .mapValues { (_, chains) -> chains.flatten() }
        for ((col, colValues) in byColumn) {
            if (col.column == Column.RDA || col.column == Column.IGNORED) continue
            val target = if (col.column == Column.PER_SERVE) perServe else per100
            // Two numbers on one row in one column (an unheaded %RDA next to it): keep the nearer.
            val deduped = groupValueRows(colValues).map { r -> r.minBy { abs(it.x - col.x) } }.sortedBy { it.y }
            align(rowLabels, deduped, rowH).forEach { (label, value) ->
                val field = fieldOf(label.text) ?: return@forEach
                if (field == Field.OTHER) return@forEach
                convert(field, value, label.text)?.let { target.putIfAbsent(field, it) }
            }
        }
        return TableResult(per100, perServe, columns)
    }

    /** "Protein 19.6g" carries its value; "Omega-3 (ALA) (g)" doesn't (a single bare digit). */
    private fun hasInlineValue(text: String): Boolean {
        val last = findHits(text).lastOrNull() ?: return false
        val rest = fixDigits(text.substring(last.end)).replace(UNIT_PAREN, " ")
        return Regex("""(?i)\d+(?:\.\d+)?\s*(?:g|gm|mg|kcal|kj)\b|\d+\.\d+|\d{2,}|\btrace\b|\bnil\b""").containsMatchIn(rest)
    }

    private fun isLabel(t: OcrToken): Boolean {
        if (PER_100.containsMatchIn(t.text) || Regex("""(?i)serv(?:e|ing)|ingredient|per\s*pack|allowance|diet\b""").containsMatchIn(t.text)) return false
        if (t.text.count { it.isLetter() } < 3 || t.text.length > 48 || valueText(t.text) != null) return false
        return findHits(t.text).isNotEmpty() ||
            Regex("""(?i)[a-z]{2,}.*\(\s*(?:k?cal|kj|g|gm|mg|mcg|µg|ug)\s*\)""").containsMatchIn(t.text)
    }

    /** Full-width brackets/percent from the OCR dictionary → ASCII. */
    private fun normalize(text: String): String =
        text.replace('（', '(').replace('）', ')').replace('％', '%').replace('：', ':').replace('，', ',').trim()

    /** Groups boxes whose vertical centres fall inside each other's span, top to bottom. */
    internal fun groupRows(tokens: List<OcrToken>): List<List<OcrToken>> {
        val rows = mutableListOf<MutableList<OcrToken>>()
        for (t in tokens.sortedBy { it.centerY }) {
            val row = rows.lastOrNull { r -> r.any { o -> t.centerY in o.top..o.bottom || o.centerY in t.top..t.bottom } }
            if (row != null) row.add(t) else rows.add(mutableListOf(t))
        }
        return rows.map { r -> r.sortedBy { it.left } }
    }

    /** Column x-positions from header boxes. "Per 100 g" beats a bare "100g"; "Serve" next to %RDA is part of it. */
    private fun columnsOf(tokens: List<OcrToken>): List<ColumnPos> {
        val rda = tokens.filter { Regex("""(?i)rda|%\s*dv|daily\s*value""").containsMatchIn(it.text) && it.text.length <= 24 }
        val cols = rda.take(1).map { ColumnPos(Column.RDA, it.centerX) }.toMutableList()
        val per100 = tokens.filter { PER_100.containsMatchIn(it.text) && it.text.length <= 24 && it !in rda && !Regex("""(?i)serv""").containsMatchIn(it.text) }
            .sortedByDescending { Regex("""(?i)per\s*100""").containsMatchIn(it.text) }
        per100.firstOrNull()?.let { cols += ColumnPos(Column.PER_100, it.centerX) }
        val serve = tokens.filter { t ->
            t !in rda && t.text.length <= 24 && (PER_SERVE_HEADER.containsMatchIn(t.text) || SERVE_WORD.matches(t.text)) &&
                !Regex("""(?i)size|pack|servings""").containsMatchIn(t.text) &&
                rda.none { r -> abs(r.centerX - t.centerX) < (r.right - r.left) && t.centerY - r.centerY in 0..(3 * (r.bottom - r.top)) }
        }
        serve.firstOrNull()?.let { cols += ColumnPos(Column.PER_SERVE, it.centerX) }
        return cols.sortedBy { it.x }
    }

    /**
     * Number-only boxes inside the table (right of the labels, between the first label and just
     * past the last), with decimal-point splits joined and row-merging tall boxes dropped.
     */
    private fun valueTokens(tokens: List<OcrToken>, labels: List<OcrToken>, rowH: Int): List<Value> {
        val labelLeft = labels.map { it.left }.sorted()[labels.size / 2]
        val labelRight = labels.map { it.right }.sorted()[labels.size / 2]
        val top = labels.minOf { it.top } - rowH
        val bottom = labels.maxOf { it.bottom } + rowH
        val raw = tokens
            .mapNotNull { t -> valueText(t.text)?.let { Value(it, t.centerX, t.centerY, t.left, t.right, t.height) } }
            .filter { it.y in top..bottom && it.x > (labelLeft + labelRight) / 2 }
        val merged = mergeFragments(raw)
        // A box well over a row tall spans two rows: OCR read neither value reliably.
        val medianH = merged.map { it.height }.sorted().getOrNull(merged.size / 2) ?: rowH
        return merged.filter { it.height <= maxOf(medianH, rowH) * 1.6 }
    }

    /** The box's text as a value ("NMT 0.01*" → "0.01", "TRACE" → "0", "-0.1" → "<0.1"), or null. */
    private fun valueText(raw: String): String? {
        if (PER_100.containsMatchIn(raw)) return null
        val t = fixDigits(raw).replace(Regex("""(?i)\bnmt\b|not\s*more\s*than|approx\.?"""), "").trim()
        if (Regex("""(?i)^\W*(trace|nil)\W*$""").matches(t)) return "0"
        val v = t.replace(Regex("""^[-~]\s*(?=\d)"""), "<")
        return v.takeIf { Regex("""(?i)^[\s<>*/.,%0-9]*\d[\s<>*/.,%0-9]*(?:\s*(?:kcal|kj|mg|mcg|gm|g|ml)[\s/*.,0-9%<]*)*$""").matches(it) }
    }

    /**
     * Value columns traced top to bottom: each value joins the column whose last value is
     * horizontally closest (within a row height), so a column that drifts sideways down a curved
     * or tilted pack stays one column. The flax-seed capture's per-100 column drifted 200 px right,
     * nearer the %RDA header than its own by the bottom rows.
     */
    private fun columnChains(values: List<Value>, rowH: Int): List<List<Value>> {
        val chains = mutableListOf<MutableList<Value>>()
        for (v in values.sortedBy { it.y }) {
            val best = chains.filter { c -> c.last().y < v.y - rowH / 4 || abs(c.last().y - v.y) > rowH / 2 }
                .minByOrNull { abs(it.last().x - v.x) }
                ?.takeIf { abs(it.last().x - v.x) < rowH * 0.9 }
            if (best != null) best.add(v) else chains.add(mutableListOf(v))
        }
        return chains
    }

    private fun groupValueRows(values: List<Value>): List<List<Value>> {
        val rows = mutableListOf<MutableList<Value>>()
        for (v in values.sortedBy { it.y }) {
            val row = rows.lastOrNull { r -> r.any { abs(it.y - v.y) < minOf(it.height, v.height) / 2 } }
            if (row != null) row.add(v) else rows.add(mutableListOf(v))
        }
        return rows
    }

    /** "40" + "10" → "40.10", "0" + ".00" → "0.00": OCR splits a number at its decimal point. */
    private fun mergeFragments(values: List<Value>): List<Value> {
        val out = mutableListOf<Value>()
        // Rows first, then left to right: two halves of one number can have centres a pixel
        // apart in either order ("00" at y 2647 before "0" at 2648 on the real ketchup capture).
        for (v in groupValueRows(values).flatMap { r -> r.sortedBy { it.left } }) {
            val prev = out.lastOrNull()
            val sameRow = prev != null && abs(prev.y - v.y) < minOf(prev.height, v.height) / 2
            val gap = if (prev != null) v.left - prev.right else Int.MAX_VALUE
            val close = prev != null && gap < maxOf(prev.height, v.height) * 0.6 && v.left > prev.left
            val joined = if (sameRow && close) joinNumber(prev!!.text, v.text) else null
            if (joined != null) {
                out[out.lastIndex] = Value(joined, (prev!!.left + v.right) / 2, (prev.y + v.y) / 2, prev.left, v.right, maxOf(prev.height, v.height))
            } else {
                out += v
            }
        }
        return out
    }

    private fun joinNumber(a: String, b: String): String? {
        val left = a.trim()
        val right = b.trim()
        if (!Regex("""^<?\d+\.?$""").matches(left)) return null
        return when {
            left.endsWith(".") && right.startsWith(".") -> left + right.drop(1)
            left.endsWith(".") || right.startsWith(".") -> left + right
            Regex("""^\d{1,2}$""").matches(right) && !left.contains('.') -> "$left.$right"
            else -> null
        }?.takeIf { Regex("""^<?\d+\.\d+$""").matches(it) }
    }

    /**
     * Labels ↔ one column's values, in order. Equal counts with a smooth drift zip directly (the
     * curved-pack case). Otherwise Needleman–Wunsch: a match costs its vertical distance in rows,
     * skipping a label or value costs [GAP], so a genuinely missing value (a dropped row-merging
     * box) leaves its label empty instead of shifting the rest.
     */
    private fun align(labels: List<OcrToken>, values: List<Value>, rowH: Int): List<Pair<OcrToken, Value>> {
        val n = labels.size
        val m = values.size
        if (n == 0 || m == 0) return emptyList()
        if (n == m) {
            val dys = labels.indices.map { (values[it].y - labels[it].centerY).toDouble() / rowH }
            val smooth = dys.zipWithNext().all { (a, b) -> abs(b - a) < 0.6 }
            if (smooth && dys.all { abs(it) < ZIP_MAX_ROWS }) return labels.zip(values)
        }
        fun cost(i: Int, j: Int): Double {
            val d = abs(labels[i].centerY - values[j].y).toDouble() / rowH
            return if (d > MAX_MATCH_ROWS) Double.POSITIVE_INFINITY else d
        }
        val dp = Array(n + 1) { DoubleArray(m + 1) }
        val move = Array(n + 1) { IntArray(m + 1) } // 0 match, 1 skip label, 2 skip value
        for (i in 1..n) { dp[i][0] = i * GAP; move[i][0] = 1 }
        for (j in 1..m) { dp[0][j] = j * GAP; move[0][j] = 2 }
        for (i in 1..n) for (j in 1..m) {
            val match = dp[i - 1][j - 1] + cost(i - 1, j - 1)
            val skipL = dp[i - 1][j] + GAP
            val skipV = dp[i][j - 1] + GAP
            when {
                match <= skipL && match <= skipV -> { dp[i][j] = match; move[i][j] = 0 }
                skipL <= skipV -> { dp[i][j] = skipL; move[i][j] = 1 }
                else -> { dp[i][j] = skipV; move[i][j] = 2 }
            }
        }
        val pairs = mutableListOf<Pair<OcrToken, Value>>()
        var i = n
        var j = m
        while (i > 0 && j > 0) {
            when (move[i][j]) {
                0 -> { pairs += labels[i - 1] to values[j - 1]; i--; j-- }
                1 -> i--
                else -> j--
            }
        }
        return pairs.reversed()
    }

    private const val GAP = 1.3
    private const val MAX_MATCH_ROWS = 1.5
    private const val ZIP_MAX_ROWS = 1.9

    /** One value box → the field's unit (kcal, g, or mg). Null when it holds no number. */
    private fun convert(field: Field, value: Value, labelText: String): Double? {
        val labelUnit = Regex("""(?i)\(\s*(kcal|kj|mg|mcg|gm|g)\s*\)""").find(labelText)?.groupValues?.get(1)?.lowercase()
        val numbers = Regex("""(?i)(<\s*)?(\d+(?:[.,]\d+)?)\s*(%|kcal|kj|mg|mcg|gm|g|ml)?""").findAll(value.text).mapNotNull { m ->
            val unit = m.groupValues[3].lowercase().ifEmpty { null }
            if (unit == "%") return@mapNotNull null
            val v = if (m.groupValues[1].isNotEmpty()) 0.0 else num(m.groupValues[2]) ?: return@mapNotNull null
            v to unit
        }.toList()
        if (numbers.isEmpty()) return null
        return when (field.unit) {
            Dim.KCAL -> numbers.firstOrNull { it.second == "kcal" }?.first
                ?: numbers.firstOrNull { it.second == "kj" }?.first?.div(4.184)
                ?: numbers.first().first.let { if (labelUnit == "kj") it / 4.184 else it }
            Dim.MG -> numbers.first().let { (v, u) -> if ((u ?: labelUnit) == "g" || (u ?: labelUnit) == "gm") v * 1000 else v }
            Dim.G -> numbers.first().let { (v, u) -> if ((u ?: labelUnit) == "mg") v / 1000 else v }
        }
    }

    // --- serving size, pack size ----------------------------------------------------------------

    private val SERVING_SIZE = listOf(
        Regex("""(?i)\bse[a-z]{1,6}\s*s[il1]ze\s*(?:is)?\s*[:.=\-]?\s*\(?\s*(?:\d+(?:\.\d+)?\s*[a-z]+\s*\(\s*)?(\d+(?:\.\d+)?)\s*(?:g|gm|ml)\b"""),
        Regex("""(?i)if\s*a\s*serve\s*(?:size\s*)?is\s*\d*\s*[a-z]*\s*\(\s*(\d+(?:\.\d+)?)\s*(?:g|gm|ml)"""),
        Regex("""(?i)per\s*serve\s*[:\-(]?\s*(\d+(?:\.\d+)?)\s*(?:g|gm|ml)\b"""),
        // "100g Per Serving" (cheese slices) — but not the "Per 100 g | Per serve" header.
        Regex("""(?i)(?<!per)(?<!per\s)\b(\d+(?:\.\d+)?)\s*(?:g|gm|ml)\s*per\s*serv"""),
    )
    private val SERVINGS_PER_PACK = listOf(
        Regex("""(?i)(\d+(?:\.\d+)?)\s*servings?\s*per\s*pa\w*"""),
        Regex("""(?i)se\w{2,6}\s*(?:/|per)\s*pa\w*?\s*[:\-]?\s*(?:approx\.?\s*)?(\d+(?:\.\d+)?)"""),
        Regex("""(?i)pack\s*contains\s*(\d+(?:\.\d+)?)"""),
        Regex("""(?i)(?:number|no\.?)\s*of\s*servings?\s*[:\-]?\s*(\d+(?:\.\d+)?)"""),
        Regex("""(?i)single\s*serve\s*pack()"""),
    )
    private val NET_QTY = Regex("""(?i)net\s*(?:wt|weight|quantity|qty|content|contents|vol(?:ume)?)\.?\s*[:\-]?\s*(\d+(?:[.,]\d+)?)\s*(kg|g|gm|gms|ml|l|ltr)\b""")
    private val NET_GMS = Regex("""(?i)\b(\d{2,4})\s*gms\b""")

    private fun servingSize(text: String): Double? = SERVING_SIZE.firstNotNullOfOrNull { it.find(text)?.groupValues?.get(1)?.let(::num) }?.takeIf { it > 0 }

    private fun servingsPerPack(text: String): Double? = SERVINGS_PER_PACK.firstNotNullOfOrNull { re ->
        re.find(text)?.groupValues?.get(1)?.let { if (it.isEmpty()) 1.0 else num(it) }
    }?.takeIf { it in 1.0..200.0 }

    private fun netQuantity(text: String): Double? =
        NET_QTY.find(text)?.let { m ->
            val v = num(m.groupValues[1]) ?: return@let null
            when (m.groupValues[2].lowercase()) { "kg", "l", "ltr" -> v * 1000; else -> v }
        } ?: NET_GMS.find(text)?.groupValues?.get(1)?.let(::num)

    // --- numbers ---------------------------------------------------------------------------------

    /** OCR confuses O/o with 0, l/I with 1 and S with 5 inside numbers ("0.l g", "1O.5", "28S"). */
    internal fun fixDigits(text: String): String =
        text.replace(Regex("""(?<=\d|\.)[Oo]|[Oo](?=[.,]?\d)"""), "0")
            .replace(Regex("""(?<=\d[.,]?)[lI|](?![A-Za-z])|[lI|](?=[.,]\d)"""), "1")
            .replace(Regex("""(?<=\d)S(?![A-Za-z])"""), "5")

    private fun num(s: String): Double? = s.replace(',', '.').toDoubleOrNull()

    private fun Map<Field, Double>.toNutrients() = Nutrients(
        kcal = this[Field.KCAL], proteinG = this[Field.PROTEIN], carbsG = this[Field.CARBS], sugarG = this[Field.SUGAR],
        addedSugarG = this[Field.ADDED_SUGAR], fatG = this[Field.FAT], satFatG = this[Field.SAT_FAT], transFatG = this[Field.TRANS_FAT],
        fibreG = this[Field.FIBRE], cholesterolMg = this[Field.CHOLESTEROL], sodiumMg = this[Field.SODIUM],
    )
}
