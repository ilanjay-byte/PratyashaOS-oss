package com.agentos.core.nutrition

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MealParserTest {
    private fun items(text: String) = MealParser.parse(text).items.map { Triple(it.qty, it.unit, it.phrase) }

    @Test
    fun `typical spoken meals`() {
        assertEquals(listOf(Triple(2.0, null, "rotis"), Triple(1.0, "katori", "dal"), Triple(null, null, "rice")),
            items("I had 2 rotis, a katori of dal and rice for lunch"))
        assertEquals(listOf(Triple(3.0, null, "idlis"), Triple(null, null, "sambar"), Triple(null, null, "chutney")),
            items("ate three idlis with sambar and chutney"))
        assertEquals(listOf(Triple(0.5, "cup", "rice")), items("I had half a cup of rice"))
        assertEquals(listOf(Triple(1.0, "glass", "milk")), items("I drank a glass of milk"))
        assertEquals(listOf(Triple(200.0, "g", "curd rice")), items("I ate 200 g curd rice"))
        assertEquals(listOf(Triple(1.5, null, "parathas")), items("I had one and a half parathas"))
        assertEquals(listOf(Triple(2.0, null, "boiled eggs"), Triple(1.0, "slice", "bread")), items("For breakfast I had two boiled eggs and a slice of bread"))
    }

    @Test
    fun `meal type`() {
        assertEquals("lunch", MealParser.parse("I had dal for lunch").mealType)
        assertEquals("breakfast", MealParser.parse("for breakfast I had poha").mealType)
        assertEquals("snack", MealParser.parse("I had a samosa as an evening snack").mealType)
        assertEquals("dinner", MealParser.parse("dinner: 2 rotis and paneer").mealType)
        assertNull(MealParser.parse("I had a banana").mealType)
    }

    @Test
    fun `size words`() {
        val i = MealParser.parse("I had 2 large rotis").items.single()
        assertEquals("large", i.size)
        assertEquals("rotis", i.phrase)
    }
}
