package com.agentos.core.nutrition

import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 1 — PP-OCR boxes from real F34 label captures (upright decode,
 * nutrition-label OCR settings), replayed through the parser. Expected values are typed from the
 * printed panel (the photo), never from what the parser returned. All results are in-sample.
 *
 * Two rules per capture:
 *  - **never wrong**: every value the parser returns must match the printed one;
 *  - **must read**: the fields listed in `required` must be present (what the OCR boxes actually
 *    contain). Captures whose boxes don't hold enough (blur, glare) must come back Unreadable.
 *
 * Writes build/nutrition_fixture_report.txt with every capture's result.
 */
class RealLabelFixturesTest {
    private data class Expect(
        val printed: Map<String, Double>,
        val required: Set<String>,
        val serving: Double? = null,
        val net: Double? = null,
        val unreadable: Boolean = false,
        /** Values the parser may legitimately differ on, with why (e.g. a decimal OCR dropped). */
        val tolerated: Map<String, String> = emptyMap(),
    )

    private val all = setOf("kcal", "protein", "carbs", "sugar", "added", "fat", "sat", "trans", "fibre", "chol", "sodium")

    private val fixtures: Map<String, Expect> = mapOf(
        "f34_ketchup_sachet" to Expect(
            printed = mapOf("kcal" to 163.11, "fat" to 0.0, "trans" to 0.0, "sat" to 0.0, "chol" to 0.0, "carbs" to 40.10,
                "sugar" to 29.50, "added" to 27.85, "protein" to 0.70, "sodium" to 1068.60),
            // Sugar rows: OCR read one box spanning both rows as "22" "56" — dropped, not guessed.
            required = setOf("kcal", "fat", "carbs", "protein", "sodium"), serving = 8.0, net = 8.0,
        ),
        "f34_ketchup_sachet_glare" to Expect(printed = emptyMap(), required = emptySet(), unreadable = true),
        "f34_ketchup_blurry" to Expect(printed = emptyMap(), required = emptySet(), unreadable = true),
        "f34_flax_seeds" to Expect(
            printed = FLAX, required = setOf("kcal", "protein", "carbs", "sugar", "added", "fibre", "fat", "sat", "trans", "sodium", "chol"),
            serving = 28.0, net = 224.0,
        ),
        "f34_flax_seeds_angle" to Expect(
            printed = FLAX, required = setOf("kcal", "protein", "carbs", "sugar", "added", "fibre", "fat", "sat", "trans", "sodium", "chol"),
            serving = 28.0, net = 224.0,
        ),
        "f34_munch" to Expect(
            printed = mapOf("kcal" to 469.0, "protein" to 5.5, "carbs" to 59.3, "sugar" to 39.3, "added" to 35.6, "fat" to 23.4,
                "sat" to 23.1, "trans" to 0.05, "sodium" to 84.8),
            required = setOf("kcal", "protein", "carbs", "sugar", "added", "fat", "trans", "sodium"), serving = 9.9,
        ),
        "f34_hershey_spread" to Expect(
            printed = mapOf("kcal" to 409.0, "protein" to 19.6, "carbs" to 58.0, "sugar" to 1.8, "added" to 0.0, "fibre" to 33.0,
                "fat" to 11.0, "sat" to 6.5, "trans" to 0.0, "chol" to 0.0, "sodium" to 4.0),
            required = setOf("kcal", "protein", "carbs", "sugar", "added", "fibre", "fat", "sat", "trans", "chol", "sodium"),
            serving = 15.0, net = 75.0,
        ),
        "f34_cheese_slices" to Expect(
            printed = mapOf("kcal" to 373.0, "protein" to 25.5, "carbs" to 0.5, "sugar" to 0.5, "added" to 0.0, "fat" to 29.9,
                "sat" to 21.27, "trans" to 0.17, "chol" to 67.9, "sodium" to 348.0),
            required = setOf("kcal", "protein", "carbs", "sugar", "added", "fat", "sat", "trans", "chol", "sodium"),
            serving = 100.0, net = 100.0,
        ),
        "f34_pop_kombucha" to Expect(
            printed = mapOf("kcal" to 12.38, "protein" to 0.23, "carbs" to 5.4, "sugar" to 2.02, "added" to 1.78, "fibre" to 0.7,
                "fat" to 0.0, "sodium" to 21.66),
            required = setOf("kcal", "protein", "carbs", "sugar", "added", "fibre"), serving = 200.0, net = 200.0,
        ),
        "f34_jam_sachet_paragraph" to Expect(
            printed = mapOf("kcal" to 285.0, "protein" to 0.3, "carbs" to 70.5, "sugar" to 68.1, "added" to 62.6, "fibre" to 0.8,
                "fat" to 0.1, "sat" to 0.0, "trans" to 0.0, "chol" to 0.0, "sodium" to 51.0),
            required = setOf("kcal", "protein", "carbs", "sugar", "added", "fibre", "sat", "trans", "chol", "sodium"),
            serving = 11.0, net = 11.0,
            tolerated = mapOf("fat" to "OCR read \"0.1\" as \"1\" (\"TOTALFATg 1<1%\")"),
        ),
        "f34_chilli_sauce_paragraph" to Expect(
            printed = mapOf("kcal" to 243.0, "carbs" to 38.30, "protein" to 3.11, "fat" to 8.12, "fibre" to 8.12, "added" to 6.21, "sugar" to 9.54),
            required = emptySet(), net = 200.0,
        ),
        "f34_electrolyte_tablet" to Expect(
            // Per tablet (4.1 g): 12.91 kcal, 0.05 g protein, 3.18 g carbs, 0.72 g sugar, 0.64 g added, 0 fat; 180 mg sodium.
            printed = mapOf("kcal" to 12.91 / 4.1 * 100, "protein" to 0.05 / 4.1 * 100, "carbs" to 3.18 / 4.1 * 100,
                "sugar" to 0.72 / 4.1 * 100, "added" to 0.64 / 4.1 * 100, "fat" to 0.0, "sodium" to 180 / 4.1 * 100),
            required = emptySet(),
        ),
        "f34_soya_sauce" to Expect(
            printed = mapOf("kcal" to 74.0, "protein" to 2.9, "carbs" to 15.2, "sugar" to 13.2, "added" to 11.8, "fat" to 0.2,
                "sat" to 0.0, "trans" to 0.01, "chol" to 0.01, "sodium" to 4507.9),
            required = emptySet(),
        ),
        "f34_masterchow_sauce" to Expect(
            printed = mapOf("kcal" to 124.0, "protein" to 2.3, "carbs" to 15.7, "sugar" to 8.7, "added" to 8.4, "fat" to 5.8,
                "sat" to 1.1, "trans" to 0.1, "chol" to 0.0, "sodium" to 4485.6),
            required = emptySet(),
        ),
    )

    private fun load(name: String): List<OcrToken> {
        val stream = assertNotNull(javaClass.getResourceAsStream("/nutrition_labels/$name.tsv"), name)
        return stream.bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val p = line.split('\t', limit = 6)
            OcrToken(p.getOrElse(5) { "" }, p[0].toInt(), p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toFloat())
        }
    }

    private fun Nutrients.get(key: String): Double? = when (key) {
        "kcal" -> kcal; "protein" -> proteinG; "carbs" -> carbsG; "sugar" -> sugarG; "added" -> addedSugarG; "fat" -> fatG
        "sat" -> satFatG; "trans" -> transFatG; "fibre" -> fibreG; "chol" -> cholesterolMg; "sodium" -> sodiumMg
        else -> error(key)
    }

    /** Printed values are rounded; "<0.1"/"NMT 0.01" may be read as 0. */
    private fun matches(expected: Double, actual: Double): Boolean =
        kotlin.math.abs(expected - actual) <= maxOf(0.011, expected * 0.006) || (expected <= 0.1 && actual <= 0.1)

    @Test
    fun `real captures - never wrong, and read what the boxes hold`() {
        val report = StringBuilder()
        val problems = mutableListOf<String>()
        for ((name, exp) in fixtures) {
            val result = NutritionLabelParser.parse(load(name))
            report.appendLine("== $name")
            when (result) {
                is LabelParseResult.Unreadable -> {
                    report.appendLine("  UNREADABLE: ${result.reason}; partial=${result.partial}")
                    if (!exp.unreadable && exp.required.isNotEmpty()) problems += "$name: unreadable (${result.reason})"
                    result.partial?.let { p ->
                        for (k in all) {
                            val v = p.get(k) ?: continue
                            val want = exp.printed[k] ?: continue
                            if (!matches(want, v) && k !in exp.tolerated) problems += "$name: partial $k=$v, printed $want"
                        }
                    }
                }
                is LabelParseResult.Parsed -> {
                    val l = result.label
                    report.appendLine("  per100=${l.per100}")
                    report.appendLine("  serving=${l.servingSize} net=${l.netQuantity} basis=${l.basis} warnings=${l.warnings}")
                    if (exp.unreadable) problems += "$name: expected unreadable, parsed ${l.per100}"
                    for (k in all) {
                        val v = l.per100.get(k)
                        val want = exp.printed[k]
                        if (v != null && want != null && !matches(want, v) && k !in exp.tolerated) problems += "$name: $k=$v, printed $want"
                        if (v != null && want == null) problems += "$name: $k=$v but the panel doesn't print it"
                        if (v == null && k in exp.required) problems += "$name: $k missing"
                    }
                    exp.serving?.let { if (l.servingSize == null || !matches(it, l.servingSize!!)) problems += "$name: serving ${l.servingSize}, printed $it" }
                    exp.net?.let { if (l.netQuantity == null || !matches(it, l.netQuantity!!)) problems += "$name: net ${l.netQuantity}, printed $it" }
                }
            }
        }
        report.appendLine().appendLine("PROBLEMS (${problems.size}):").apply { problems.forEach { appendLine("  $it") } }
        File("build").mkdirs()
        File("build/nutrition_fixture_report.txt").writeText(report.toString())
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
        assertTrue(true)
    }

    private companion object {
        val FLAX = mapOf(
            "kcal" to 616.89, "protein" to 17.60, "carbs" to 36.55, "sugar" to 0.90, "added" to 0.0, "fibre" to 26.20,
            "fat" to 38.67, "sat" to 8.45, "trans" to 0.0, "sodium" to 0.57, "chol" to 0.0,
        )
    }
}
