package com.agentos.core.nutrition

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoodSourceResolverTest {
    private val hershey = Nutrients(kcal = 409.0, proteinG = 19.6, carbsG = 58.0, sugarG = 1.8, fatG = 11.0, satFatG = 6.5, fibreG = 33.0, sodiumMg = 4.0)
    private val labelRead = LabelParseResult.Parsed(NutritionLabel(hershey, LabelBasis.PER_100G, null, 15.0, null, emptyList()))
    private val unreadable = LabelParseResult.Unreadable("Couldn't find nutrition values in the photo", null)

    // The real Open Food Facts record for 8901071702102 (2026-11-19): label-matching per 100 g,
    // but a 100 g "serving" and a 70 g quantity where the pack prints 15 g servings × 5.
    private val off = ProductRecord("8901071702102", "Hershey's Cocoa", "Hershey's", hershey, LabelBasis.PER_100G, 70.0, 100.0, ProductSource.OPEN_FOOD_FACTS)

    @Test
    fun `label wins and the barcode names the product`() {
        val r = assertIs<FoodResolution.FromLabel>(FoodSourceResolver.resolve(labelRead, "8901071702102", off))
        assertEquals("Hershey's Cocoa", r.name) // brand already in the name
        assertEquals(15.0, r.label.servingSize) // the pack's, not the community record's 100 g
        assertEquals(70.0, r.label.netQuantity) // label had none: filled from the product
        assertTrue(r.label.warnings.isEmpty())
    }

    @Test
    fun `label and product disagreeing on energy is flagged`() {
        val other = off.copy(per100 = hershey.copy(kcal = 520.0))
        val r = assertIs<FoodResolution.FromLabel>(FoodSourceResolver.resolve(labelRead, "8901071702102", other))
        assertTrue(r.label.warnings.single().startsWith("Open Food Facts lists 520 kcal"))
    }

    @Test
    fun `unreadable label falls back to the product, community serving size dropped`() {
        val r = assertIs<FoodResolution.FromProduct>(FoodSourceResolver.resolve(unreadable, "8901071702102", off))
        assertEquals(409.0, r.label.per100.kcal)
        assertNull(r.label.servingSize)
        assertEquals(70.0, r.label.netQuantity)
        assertTrue(r.label.warnings.single().contains("Open Food Facts (community data) for barcode 8901071702102"))
    }

    @Test
    fun `a typed entry keeps its serving size`() {
        val saved = off.copy(source = ProductSource.TYPED, servingSize = 15.0, savedId = "x")
        val r = assertIs<FoodResolution.FromProduct>(FoodSourceResolver.resolve(unreadable, "8901071702102", saved))
        assertEquals(15.0, r.label.servingSize)
        assertEquals(15.0 * 4.09, r.label.perServing!!.kcal!!, 0.01)
        assertTrue(r.label.warnings.single().startsWith("From the values you typed"))
    }

    @Test
    fun `a saved Open Food Facts copy still says it's community data`() {
        val cached = off.copy(savedId = "x")
        val r = assertIs<FoodResolution.FromProduct>(FoodSourceResolver.resolve(unreadable, "8901071702102", cached))
        assertTrue(r.label.warnings.single().contains("Open Food Facts (community data, saved on this phone)"))
        assertNull(r.label.servingSize)
    }

    @Test
    fun `nothing usable asks for manual entry with the reason`() {
        val notListed = assertIs<FoodResolution.NeedsManualEntry>(FoodSourceResolver.resolve(unreadable, "8906164010836", null))
        assertEquals("8906164010836", notListed.barcode)
        assertTrue(notListed.reason.contains("isn't in Open Food Facts"))
        val noBarcode = assertIs<FoodResolution.NeedsManualEntry>(FoodSourceResolver.resolve(unreadable, null, null))
        assertTrue(noBarcode.reason.contains("no readable barcode"))
        val thin = off.copy(per100 = Nutrients(kcal = 409.0))
        assertIs<FoodResolution.NeedsManualEntry>(FoodSourceResolver.resolve(unreadable, "8901071702102", thin))
    }

    @Test
    fun `display name`() {
        assertEquals("Cocoa Powder (Hershey's)", off.copy(name = "Cocoa Powder", brand = "Hershey's,Hershey").displayName)
        assertEquals("Hershey's", off.copy(name = " ").displayName)
        assertNull(off.copy(name = null, brand = null).displayName)
    }

    @Test
    fun `manual entry is checked`() {
        val ok = assertIs<ManualLabel.Result.Ok>(ManualLabel.build(Nutrients(kcal = 243.0, proteinG = 3.11, carbsG = 38.3, fatG = 8.12), LabelBasis.PER_100G, 200.0, null))
        assertTrue(ok.label.warnings.isEmpty())
        assertEquals(200.0, ok.label.netQuantity)
        val inconsistent = assertIs<ManualLabel.Result.Ok>(ManualLabel.build(Nutrients(kcal = 50.0, proteinG = 3.0, carbsG = 38.0, fatG = 8.0), LabelBasis.PER_100G, null, null))
        assertTrue(inconsistent.label.warnings.single().startsWith("Energy doesn't match"))
        assertIs<ManualLabel.Result.Rejected>(ManualLabel.build(Nutrients(proteinG = 3.0), LabelBasis.PER_100G, null, null))
        assertIs<ManualLabel.Result.Rejected>(ManualLabel.build(Nutrients(kcal = 2430.0), LabelBasis.PER_100G, null, null))
        assertIs<ManualLabel.Result.Rejected>(ManualLabel.build(Nutrients(kcal = 243.0, carbsG = 383.0), LabelBasis.PER_100G, null, null))
    }
}
