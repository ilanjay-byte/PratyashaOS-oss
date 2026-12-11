package com.agentos.core.nutrition

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PortionTest {
    private fun grams(text: String, serving: Double? = 25.0, net: Double? = 150.0) = Portion.parse(text)?.resolve(serving, net)

    @Test
    fun `phrases resolve against serving size and net quantity`() {
        assertEquals(150.0, grams("I ate the whole pack"))
        assertEquals(150.0, grams("whole"))
        assertEquals(75.0, grams("I had half the packet"))
        assertEquals(37.5, grams("a quarter of the pack"))
        assertEquals(50.0, grams("I had 2 servings"))
        assertEquals(25.0, grams("one serving"))
        assertEquals(25.0, grams("serving"))
        assertEquals(37.5, grams("one and a half servings"))
        assertEquals(40.0, grams("I ate 40 g"))
        assertEquals(330.0, grams("330 ml"))
        assertEquals(60.0, grams("40%"))
        assertEquals(30.0, grams("30"))
    }

    @Test
    fun `missing label numbers give null, never a guess`() {
        assertNull(grams("one serving", serving = null))
        assertNull(grams("half the pack", net = null))
        assertNull(Portion.parse("some of it"))
    }

    @Test
    fun `describe`() {
        assertEquals("half the pack (75 g)", Portion.FractionOfPack(0.5).describe(75.0, "g"))
        assertEquals("2 servings (50 g)", Portion.Servings(2.0).describe(50.0, "g"))
        assertEquals("1 serving (25 g)", Portion.Servings(1.0).describe(25.0, "g"))
    }
}
