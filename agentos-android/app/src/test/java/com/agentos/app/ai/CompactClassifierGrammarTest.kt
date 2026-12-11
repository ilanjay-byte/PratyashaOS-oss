package com.agentos.app.ai

import com.agentos.core.model.Domain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CompactClassifierGrammarTest {
    private val base = File("src/main/assets/grammars/classify.gbnf").readText()

    @Test
    fun `compact grammar has action and slots only, every real action, and keeps the slot rules`() {
        val g = Qwen2VlIntentClassifier.compactGrammar(base)
        println(g.lines().take(2).joinToString("\n").take(400))
        assertTrue(g.startsWith("root ::= \"{\" ws \"\\\"action\\\"\" ws \":\" ws action \",\" ws \"\\\"slots\\\"\" ws \":\" ws slots ws \"}\" ws"))
        assertTrue("\"\\\"heart_rate_query\\\"\"" in g)
        assertTrue("\"\\\"unknown\\\"\"" in g)
        assertTrue(g.lines().any { it.startsWith("slots") } && g.lines().any { it.startsWith("string") } && g.lines().any { it.startsWith("ws") })
        assertFalse(g.lines().any { it.trimStart().startsWith("domain ") || it.trimStart().startsWith("confidence ") })
    }

    @Test
    fun `domain comes from the action`() {
        assertEquals(Domain.FITNESS, Qwen2VlIntentClassifier.DOMAIN_OF["heart_rate_query"])
        assertEquals(Domain.MEDIA, Qwen2VlIntentClassifier.DOMAIN_OF["play_archive_media"])
        assertEquals(113, Qwen2VlIntentClassifier.DOMAIN_OF.size)
        assertEquals(Domain.FITNESS, Qwen2VlIntentClassifier.DOMAIN_OF["scan_food"])
        assertEquals(Domain.FITNESS, Qwen2VlIntentClassifier.DOMAIN_OF["sleep_summary"])
    }
}
