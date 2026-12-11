package com.agentos.core.web

import com.agentos.core.classify.RuleBasedIntentClassifier
import com.agentos.core.model.Domain
import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — what reaches the browser, and what must not. */
class WebRoutingTest {
    private val c = RuleBasedIntentClassifier()
    private val b = RuleBasedTaskGraphBuilder()

    private suspend fun node(text: String) = b.build(c.classify(text))!!.nodes.single()

    @Test
    fun `open a website by domain, name or site phrase`() = runTest {
        for ((t, address) in listOf(
            "open bbc.com" to "bbc.com",
            "go to amazon dot in" to "amazon dot in",
            "visit news.ycombinator.com" to "news.ycombinator.com",
            "Open https://example.org/a." to "https://example.org/a",
            "take me to irctc.co.in" to "irctc.co.in",
            "open the IRCTC website" to "IRCTC",
            "go to the times of india site" to "times of india",
            "open youtube" to "youtube",
            "open wikipedia" to "wikipedia",
            "visit flipkart" to "flipkart",
        )) {
            val n = node(t)
            assertEquals(ToolNames.OPEN_WEBSITE, n.toolName, t)
            assertEquals(address, n.params["address"], t)
        }
        assertNull(node("open the browser").params["address"])
    }

    @Test
    fun `web searches carry the query`() = runTest {
        for ((t, q) in listOf(
            "search the web for monsoon forecast" to "monsoon forecast",
            "google best biryani near me" to "best biryani near me",
            "search online for cheap flights to Delhi" to "cheap flights to Delhi",
            "look up python decorators on the web" to "python decorators",
            "search for train timings online" to "train timings",
        )) {
            val n = node(t)
            assertEquals(ToolNames.WEB_SEARCH, n.toolName, t)
            assertEquals(q, n.params["query"], t)
        }
    }

    @Test
    fun `browser commands`() = runTest {
        for ((t, a) in listOf(
            "go back" to "back", "Go forward." to "forward", "reload" to "reload", "refresh the page" to "reload",
            "scroll down" to "scroll_down", "scroll up a bit" to "scroll_up", "new tab" to "new_tab",
            "open a new tab" to "new_tab", "close this tab" to "close_tab", "close the browser" to "close",
        )) {
            val n = node(t)
            assertEquals(ToolNames.BROWSER_CONTROL, n.toolName, t)
            assertEquals(a, n.params["action"], t)
        }
    }

    @Test
    fun `read, stop, find and clear`() = runTest {
        assertEquals(ToolNames.READ_WEB_PAGE, node("read this page aloud").toolName)
        assertEquals(ToolNames.READ_WEB_PAGE, node("read the article").toolName)
        assertEquals("stop", node("stop reading").params["action"])
        node("find refund policy on this page").let {
            assertEquals(ToolNames.FIND_IN_PAGE, it.toolName)
            assertEquals("refund policy", it.params["text"])
        }
        assertEquals(ToolNames.CLEAR_BROWSING_DATA, node("clear my browsing data").toolName)
        assertEquals(ToolNames.CLEAR_BROWSING_DATA, node("delete browser history").toolName)
    }

    @Test
    fun `built features keep their own phrasings`() = runTest {
        for (t in listOf(
            "open camera", "open the camera", "open health", "open my profile", "open the map", "open places",
            "open gallery", "open my scans", "call them back", "find Priya in my contacts", "scan this document",
            "read this text", "play my songs", "take me home", "navigate to MG Road", "open settings",
            "what did I say about the dentist", "sync my watch",
        )) {
            assertNotEquals(Domain.WEB, c.classify(t).domain, t)
        }
    }
}
