package com.agentos.core.web

import com.agentos.core.classify.RuleBasedIntentClassifier
import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** AGENTOS_WEB_AND_ANSWERS_PLAN.md Phase A3 — summarize the page, and send it or its summary. */
class WebSummaryRoutingTest {
    private val c = RuleBasedIntentClassifier()
    private val b = RuleBasedTaskGraphBuilder()

    private suspend fun graph(text: String) = b.build(c.classify(text))!!

    @Test
    fun `summarize this page`() = runTest {
        for (t in listOf(
            "summarize this page", "Summarise the article.", "can you sum up this page",
            "give me a summary of this page", "what's the gist of this article", "what is this page about",
            "tldr this page",
        )) {
            val n = graph(t).nodes.single()
            assertEquals(ToolNames.SUMMARIZE_WEB_PAGE, n.toolName, t)
            assertNull(n.params["forMessage"], t)
        }
    }

    @Test
    fun `summarize and text it - contact first, then summary, then the SMS`() = runTest {
        val nodes = graph("summarize this page and text it to Priya").topologicalOrder()
        assertEquals(
            listOf(ToolNames.RESOLVE_CONTACT, ToolNames.SUMMARIZE_WEB_PAGE, ToolNames.SEND_SMS),
            nodes.map { it.toolName },
        )
        assertEquals("Priya", nodes[0].params["target"])
        assertEquals("true", nodes[1].params["forMessage"])
        // The message comes from the summary by context-merge, not from the request.
        assertNull(nodes[2].params["message"])
    }

    @Test
    fun `send this page`() = runTest {
        for ((t, who) in listOf(
            "send this page to Priya" to "Priya",
            "share the link with Ravi" to "Ravi",
            "text this article to mom" to "mom",
            "send Priya this page" to "Priya",
        )) {
            val nodes = graph(t).topologicalOrder()
            assertEquals(listOf(ToolNames.RESOLVE_CONTACT, ToolNames.SHARE_WEB_PAGE, ToolNames.SEND_SMS), nodes.map { it.toolName }, t)
            assertEquals(who, nodes[0].params["target"], t)
        }
    }

    @Test
    fun `two recipients - each SMS runs right after its own contact`() = runTest {
        val nodes = graph("send this page to Priya and Ravi").topologicalOrder()
        assertEquals(
            listOf("resolve_contact_0", "share_page", "send_0", "resolve_contact_1", "send_1"),
            nodes.map { it.id },
        )
    }

    @Test
    fun `built messaging phrasings are not taken`() = runTest {
        for (t in listOf("send Priya a message saying I'm late", "text mom that I'll be home soon", "send my location to Priya")) {
            val action = c.classify(t).action
            assertNotEquals("share_web_page", action, t)
            assertNotEquals("summarize_web_page", action, t)
        }
    }
}
