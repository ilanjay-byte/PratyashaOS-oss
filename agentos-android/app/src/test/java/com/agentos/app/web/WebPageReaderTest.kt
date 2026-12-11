package com.agentos.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPageReaderTest {
    @Test
    fun `sentences are grouped into short spoken chunks`() {
        val text = "First sentence. Second one! A third?\nA heading\n" + "Long ".repeat(60).trim() + "."
        val chunks = WebPageReader.chunks(text, max = 60)
        assertEquals("First sentence. Second one! A third? A heading", chunks[0])
        assertTrue(chunks[1].startsWith("Long Long"))
        assertEquals(2, chunks.size)
    }

    @Test
    fun `citations and pronunciation guides are not read out`() {
        assertEquals(
            "A monsoon is traditionally a seasonal reversing wind, but the term is now used.",
            WebPageReader.speakable("A monsoon (/mɒnˈsuːn/) is traditionally a seasonal reversing wind[1], but the term[citation needed] is now used."),
        )
    }

    @Test
    fun `blank text has nothing to read`() {
        assertTrue(WebPageReader.chunks("  \n ").isEmpty())
    }
}
