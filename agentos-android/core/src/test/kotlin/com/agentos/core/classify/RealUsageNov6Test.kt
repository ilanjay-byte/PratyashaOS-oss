package com.agentos.core.classify

import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Ilan's real requests from the evening of 2026-11-06 that failed or fell through to the slow LLM. */
class RealUsageNov6Test {
    private val c = RuleBasedIntentClassifier()
    private val b = RuleBasedTaskGraphBuilder()
    private suspend fun plan(t: String) = b.build(c.classify(t))!!.nodes

    @Test
    fun `save contact keeps only the number`() = runTest {
        val i = c.classify("save 9876501234 in contact as Ilan Jayaraman")
        assertEquals("9876501234", i.slots["number"])
        assertEquals("Ilan Jayaraman", i.slots["name"])
        assertEquals("9876501234", c.classify("add 9876501234 to my contacts as Ilan").slots["number"])
    }

    @Test
    fun `texting a number without saying`() = runTest {
        val i = c.classify("text 9876501234 I will be late")
        assertEquals("send_sms", i.action)
        assertEquals("9876501234", i.slots["target"]); assertEquals("I will be late", i.slots["message"])
        assertEquals("send_sms", c.classify("text Priya saying I'm late").action) // names still need "saying"
    }

    @Test
    fun `trip phrasings open the trip preview`() = runTest {
        for (t in listOf(
            "I want to ride to Krishna raja puram railway station",
            "take me to MG Road",
        )) {
            val nodes = plan(t)
            assertEquals(listOf(ToolNames.RESOLVE_PLACE, ToolNames.OPEN_NAVIGATION), nodes.map { it.toolName }, t)
        }
        // Since 2026-11-09 a traffic question gets traffic insights (which open the same preview).
        val traffic = c.classify("how is the traffic towards Krishna raja puram railway station")
        assertEquals("traffic_insights", traffic.action)
        assertEquals("Krishna raja puram railway station", traffic.slots["target"])
    }

    @Test
    fun `articles are not genres`() = runTest {
        val tamil = c.classify("play a Tamil songs")
        assertEquals("tamil", tamil.slots["language"]); assertNull(tamil.slots["category"])
        assertEquals(listOf(ToolNames.PLAY_ARCHIVE_MEDIA), plan("play a Tamil songs").map { it.toolName })
        // "play a video" asks what to watch.
        val video = plan("play a video")
        assertEquals(listOf(ToolNames.CHOOSE_MUSIC, ToolNames.PLAY_ARCHIVE_MEDIA), video.map { it.toolName })
        assertEquals("video", video.first().params["mediaType"])
    }
}
