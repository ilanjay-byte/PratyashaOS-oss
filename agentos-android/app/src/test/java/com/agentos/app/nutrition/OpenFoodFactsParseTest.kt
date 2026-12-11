package com.agentos.app.nutrition

import com.agentos.core.nutrition.LabelBasis
import com.agentos.core.nutrition.ProductSource
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Real Open Food Facts v2 responses saved on 2026-11-19. */
class OpenFoodFactsParseTest {
    private fun fixture(name: String) = listOf(File("src/test/resources/openfoodfacts"), File("app/src/test/resources/openfoodfacts"))
        .map { File(it, name) }.first { it.exists() }.readText()

    @Test
    fun `Hershey's Cocoa`() {
        val p = parseOpenFoodFactsProduct("8901071702102", fixture("8901071702102.json"))
        assertNotNull(p)
        p!!
        assertEquals("Hershey's Cocoa", p.displayName)
        assertEquals(409.0, p.per100.kcal!!, 0.01)
        assertEquals(19.6, p.per100.proteinG!!, 0.01)
        assertEquals(58.0, p.per100.carbsG!!, 0.01)
        assertEquals(11.0, p.per100.fatG!!, 0.01)
        assertEquals(6.5, p.per100.satFatG!!, 0.01)
        assertEquals(33.0, p.per100.fibreG!!, 0.01)
        assertEquals(4.0, p.per100.sodiumMg!!, 0.01) // 0.004 g
        assertEquals(70.0, p.netQuantity!!, 0.01)
        assertEquals(100.0, p.servingSize!!, 0.01) // community data — FoodSourceResolver doesn't trust it
        assertEquals(LabelBasis.PER_100G, p.basis)
        assertEquals(ProductSource.OPEN_FOOD_FACTS, p.source)
    }

    @Test
    fun `not found and malformed`() {
        assertNull(parseOpenFoodFactsProduct("8906164010836", fixture("8906164010836_not_found.json")))
        assertNull(parseOpenFoodFactsProduct("1", "not json"))
        assertNull(parseOpenFoodFactsProduct("1", """{"status":1,"product":{"product_name":"X","nutriments":{}}}"""))
    }

    @Test
    fun `kJ only, salt only, litres`() {
        val json = """{"status":1,"product":{"product_name":"Juice","quantity":"1 L","product_quantity":1,"product_quantity_unit":"l",
            "nutriments":{"energy_100g":184.1,"carbohydrates_100g":10,"proteins_100g":0.5,"fat_100g":0,"salt_100g":0.025}}}"""
        val p = parseOpenFoodFactsProduct("12345678", json)!!
        assertEquals(44.0, p.per100.kcal!!, 0.01)
        assertEquals(10.0, p.per100.sodiumMg!!, 0.01)
        assertEquals(1000.0, p.netQuantity!!, 0.01)
        assertEquals(LabelBasis.PER_100ML, p.basis)
    }
}
