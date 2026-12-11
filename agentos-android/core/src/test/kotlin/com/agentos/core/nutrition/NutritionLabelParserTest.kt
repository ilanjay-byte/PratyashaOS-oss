package com.agentos.core.nutrition

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Synthetic OCR layouts modelled on common Indian FSSAI panels (label column on the left, then
 * "Per 100 g", "Per serve", "%RDA"). Real F34 captures are added as fixtures in Phase 1 testing.
 */
class NutritionLabelParserTest {
    /** One table row at height [y]: (x-centre, text) cells, 30 px tall boxes. */
    private fun row(y: Int, vararg cells: Pair<Int, String>): List<OcrToken> =
        cells.map { (x, text) ->
            val half = maxOf(20, text.length * 6)
            OcrToken(text, x - half, y - 15, x + half, y + 15)
        }

    private fun parsed(tokens: List<OcrToken>): NutritionLabel {
        val r = NutritionLabelParser.parse(tokens)
        assertIs<LabelParseResult.Parsed>(r, "expected a parsed label, got $r")
        return r.label
    }

    private fun near(expected: Double, actual: Double?, tol: Double = 0.05) {
        assertNotNull(actual)
        assertTrue(kotlin.math.abs(expected - actual) <= tol, "expected $expected, got $actual")
    }

    /** A biscuit-style panel: three columns with %RDA. */
    private val biscuit = buildList {
        addAll(row(40, 300 to "NUTRITIONAL INFORMATION"))
        addAll(row(90, 120 to "Nutrients", 330 to "Per 100 g", 480 to "Per serve (25 g)", 620 to "%RDA per serve*"))
        addAll(row(140, 120 to "Energy (kcal)", 330 to "486", 480 to "122", 620 to "6%"))
        addAll(row(190, 120 to "Protein (g)", 330 to "7.2", 480 to "1.8"))
        addAll(row(240, 120 to "Carbohydrate (g)", 330 to "70.1", 480 to "17.5"))
        addAll(row(290, 120 to "Total Sugars (g)", 330 to "25.0", 480 to "6.3"))
        addAll(row(340, 120 to "Added Sugars (g)", 330 to "24.2", 480 to "6.1", 620 to "12%"))
        addAll(row(390, 120 to "Total Fat (g)", 330 to "19.6", 480 to "4.9", 620 to "7%"))
        addAll(row(440, 120 to "Saturated Fat (g)", 330 to "9.8", 480 to "2.5", 620 to "11%"))
        addAll(row(490, 120 to "Trans Fat (g)", 330 to "<0.1", 480 to "<0.1"))
        addAll(row(540, 120 to "Cholesterol (mg)", 330 to "0", 480 to "0"))
        addAll(row(590, 120 to "Sodium (mg)", 330 to "358", 480 to "90", 620 to "4%"))
        addAll(row(700, 200 to "Net Wt. 150 g"))
    }

    @Test
    fun `reads per-100 and per-serving columns and ignores RDA`() {
        val label = parsed(biscuit)
        val p = label.per100
        near(486.0, p.kcal)
        near(7.2, p.proteinG)
        near(70.1, p.carbsG)
        near(25.0, p.sugarG)
        near(24.2, p.addedSugarG)
        near(19.6, p.fatG)
        near(9.8, p.satFatG)
        near(0.0, p.transFatG)
        near(0.0, p.cholesterolMg)
        near(358.0, p.sodiumMg)
        // Per serving is derived from per 100 g (one basis everywhere): printed 122 / 90 are rounded.
        near(122.0, label.perServing?.kcal, 0.6)
        near(90.0, label.perServing?.sodiumMg, 0.6)
        near(25.0, label.servingSize)
        near(150.0, label.netQuantity)
        assertEquals(LabelBasis.PER_100G, label.basis)
        assertTrue(label.warnings.isEmpty(), "unexpected warnings ${label.warnings}")
    }

    @Test
    fun `scales to an amount eaten`() {
        val label = parsed(biscuit)
        near(729.0, label.forAmount(150.0).kcal, 0.5)
        near(537.0, label.forAmount(150.0).sodiumMg, 0.5)
    }

    @Test
    fun `label and value in one OCR box`() {
        val tokens = buildList {
            addAll(row(90, 330 to "Per 100g"))
            addAll(row(140, 200 to "Energy (kcal) 540"))
            addAll(row(190, 200 to "Protein (g) 6.5"))
            addAll(row(240, 200 to "Carbohydrate (g) 53.0"))
            addAll(row(290, 200 to "Total Fat (g) 33.5"))
        }
        val p = parsed(tokens).per100
        near(540.0, p.kcal)
        near(6.5, p.proteinG)
        near(53.0, p.carbsG)
        near(33.5, p.fatG)
    }

    @Test
    fun `kJ and kcal on the energy row takes kcal`() {
        val tokens = buildList {
            addAll(row(90, 330 to "Per 100 ml"))
            addAll(row(140, 120 to "Energy", 330 to "180 kJ / 43 kcal"))
            addAll(row(190, 120 to "Protein (g)", 330 to "0"))
            addAll(row(240, 120 to "Carbohydrate (g)", 330 to "10.6"))
            addAll(row(290, 120 to "Fat (g)", 330 to "0"))
        }
        val label = parsed(tokens)
        near(43.0, label.per100.kcal)
        assertEquals(LabelBasis.PER_100ML, label.basis)
        assertEquals("ml", label.unit)
    }

    @Test
    fun `kJ only is converted`() {
        val tokens = buildList {
            addAll(row(90, 330 to "Per 100 g"))
            addAll(row(140, 120 to "Energy (kJ)", 330 to "2092"))
            addAll(row(190, 120 to "Protein (g)", 330 to "10"))
            addAll(row(240, 120 to "Carbohydrate (g)", 330 to "60"))
            addAll(row(290, 120 to "Fat (g)", 330 to "29"))
        }
        near(500.0, parsed(tokens).per100.kcal, 0.5)
    }

    @Test
    fun `only per-serving printed is derived with the serving size`() {
        val tokens = buildList {
            addAll(row(60, 200 to "Serving size: 30 g"))
            addAll(row(90, 330 to "Per serving"))
            addAll(row(140, 120 to "Energy (kcal)", 330 to "150"))
            addAll(row(190, 120 to "Protein (g)", 330 to "3"))
            addAll(row(240, 120 to "Carbohydrate (g)", 330 to "18"))
            addAll(row(290, 120 to "Fat (g)", 330 to "7.5"))
        }
        val label = parsed(tokens)
        near(500.0, label.per100.kcal, 0.5)
        near(10.0, label.per100.proteinG)
        assertTrue(label.warnings.any { it.contains("per-serving") })
    }

    @Test
    fun `OCR letter-for-digit slips are fixed`() {
        assertEquals("10.5", NutritionLabelParser.fixDigits("1O.5"))
        assertEquals("0.1 g", NutritionLabelParser.fixDigits("0.l g"))
        assertEquals("Protein", NutritionLabelParser.fixDigits("Protein"))
        assertEquals("Cholesterol", NutritionLabelParser.fixDigits("Cholesterol"))
    }

    @Test
    fun `misread energy is flagged, not silently logged`() {
        // 4·7.2 + 4·70.1 + 9·19.6 ≈ 486; "86" is a dropped digit.
        val tokens = biscuit.map { if (it.text == "486") it.copy(text = "86") else it }
        val label = parsed(tokens)
        assertTrue(label.warnings.any { it.contains("Energy doesn't match") }, "warnings: ${label.warnings}")
    }

    @Test
    fun `dropped decimal point is flagged`() {
        val tokens = biscuit.map { if (it.text == "70.1") it.copy(text = "701") else it }
        val label = parsed(tokens)
        assertTrue(label.warnings.isNotEmpty())
    }

    @Test
    fun `a photo that isn't a nutrition table is unreadable`() {
        val tokens = row(100, 200 to "MASALA MUNCH", 400 to "Spicy & Tangy") + row(200, 200 to "Best before 6 months")
        val r = NutritionLabelParser.parse(tokens)
        assertIs<LabelParseResult.Unreadable>(r)
    }

    @Test
    fun `partial table is unreadable with what was read`() {
        val tokens = row(90, 330 to "Per 100 g") + row(140, 120 to "Energy (kcal)", 330 to "486")
        val r = NutritionLabelParser.parse(tokens)
        assertIs<LabelParseResult.Unreadable>(r)
        near(486.0, r.partial?.kcal)
    }

    @Test
    fun `no header assumes the first number is per 100`() {
        val tokens = buildList {
            addAll(row(140, 120 to "Energy (kcal)", 330 to "380", 480 to "95"))
            addAll(row(190, 120 to "Protein (g)", 330 to "12", 480 to "3"))
            addAll(row(240, 120 to "Carbohydrate (g)", 330 to "75", 480 to "19"))
            addAll(row(290, 120 to "Fat (g)", 330 to "3", 480 to "0.8"))
        }
        val p = parsed(tokens).per100
        near(380.0, p.kcal)
        near(12.0, p.proteinG)
    }

    @Test
    fun `sodium printed in grams becomes mg and MUFA rows are not total fat`() {
        val tokens = buildList {
            addAll(row(90, 330 to "Per 100 g"))
            addAll(row(140, 120 to "Energy (kcal)", 330 to "520"))
            addAll(row(190, 120 to "Protein (g)", 330 to "8"))
            addAll(row(240, 120 to "Carbohydrate (g)", 330 to "52"))
            addAll(row(290, 120 to "Total Fat (g)", 330 to "31"))
            addAll(row(310, 120 to "MUFA (g)", 330 to "12"))
            addAll(row(360, 120 to "Monounsaturated Fat (g)", 330 to "12"))
            addAll(row(410, 120 to "Sodium (g)", 330 to "0.65"))
        }
        val p = parsed(tokens).per100
        near(31.0, p.fatG)
        near(650.0, p.sodiumMg)
    }

    @Test
    fun `net quantity in kg`() {
        val tokens = biscuit.filterNot { it.text.startsWith("Net") } + row(700, 200 to "Net Quantity: 1 kg")
        near(1000.0, parsed(tokens).netQuantity)
    }

    @Test
    fun `missing serving size leaves per-serving null when only per-100 printed`() {
        val tokens = buildList {
            addAll(row(90, 330 to "Per 100 g"))
            addAll(row(140, 120 to "Energy (kcal)", 330 to "520"))
            addAll(row(190, 120 to "Protein (g)", 330 to "8"))
            addAll(row(240, 120 to "Carbohydrate (g)", 330 to "52"))
            addAll(row(290, 120 to "Total Fat (g)", 330 to "31"))
        }
        val label = parsed(tokens)
        assertNull(label.perServing)
        assertNull(label.servingSize)
    }
}
