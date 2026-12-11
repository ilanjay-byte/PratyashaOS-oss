package com.agentos.core.web

import com.agentos.core.classify.RuleBasedIntentClassifier
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BrowserAwareClassifierTest {
    private var open = true
    private val c = BrowserAwareClassifier(RuleBasedIntentClassifier()) { open }

    @Test
    fun `with the browser open, reading means the web page`() = runTest {
        open = true
        for (t in listOf("read this page", "Read the article", "read it", "read this to me", "can you read this page aloud please", "read that")) {
            assertEquals("read_web_page", c.classify(t).action, t)
        }
        // Other requests are untouched.
        assertEquals("scan_document", c.classify("scan this document").action)
        assertEquals("open_website", c.classify("open bbc.com").action)
    }

    @Test
    fun `with the browser closed, the existing routes are unchanged`() = runTest {
        open = false
        val rules = RuleBasedIntentClassifier()
        for (t in listOf("read this page", "read this", "read the article")) {
            assertEquals(rules.classify(t).action, c.classify(t).action, t)
        }
    }
}
