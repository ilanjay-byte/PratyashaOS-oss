package com.agentos.core.contacts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NameMatcherTest {
    private val book = listOf("Ilan", "Ilan Jayaraman", "Ilan Jio Number", "Priya Menon", "Ravi Kumar", "Mom")

    @Test
    fun `whisper's real mishearings find the right people`() {
        assertEquals("Ilan Jayaraman", NameMatcher.closest("Ellen J Raman", book).first())
        assertTrue("Ilan" in NameMatcher.closest("Ellen", book))
        assertEquals("Priya Menon", NameMatcher.closest("Pria", book).first())
    }

    @Test
    fun `unrelated names don't match`() {
        assertTrue(NameMatcher.closest("Suresh", book).isEmpty())
        assertTrue(NameMatcher.closest("Bob", book).isEmpty())
        assertTrue(NameMatcher.closest("", book).isEmpty())
    }
}
