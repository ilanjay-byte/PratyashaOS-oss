package com.agentos.core.media

import com.agentos.core.classify.RuleBasedIntentClassifier
import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** play_local_music: the user's own songs on the phone (2026-12-04). */
class LocalMusicRoutingTest {
    private val c = RuleBasedIntentClassifier()
    private val b = RuleBasedTaskGraphBuilder()

    @Test
    fun `whole-library phrasings play local music with no query`() = runTest {
        for (t in listOf(
            "play my songs", "Play my music", "play all my songs", "shuffle my music", "play local music",
            "play my downloaded songs", "play songs on my phone", "play the music on my phone", "play my flac",
        )) {
            val i = c.classify(t)
            assertEquals("play_local_music", i.action, t)
            val node = b.build(i)!!.nodes.single()
            assertEquals(ToolNames.PLAY_LOCAL_MUSIC, node.toolName, t)
            assertNull(node.params["query"], t)
        }
    }

    @Test
    fun `a named song from my phone carries the query`() = runTest {
        for ((t, q) in listOf(
            "play Oru Kana from my phone" to "Oru Kana",
            "play Vera Level Sago from my songs" to "Vera Level Sago",
            "play Chinmayi songs from my music" to "Chinmayi songs",
        )) {
            val i = c.classify(t)
            assertEquals("play_local_music", i.action, t)
            assertEquals(q, b.build(i)!!.nodes.single().params["query"], t)
        }
    }

    @Test
    fun `bare play X still goes to play_archive_media, which checks local songs first`() = runTest {
        assertEquals("play_archive_media", c.classify("play Oru Kana").action)
        assertEquals("play_archive_media", c.classify("play some jazz music").action)
        assertEquals("play_archive_media", c.classify("play jazz from the archive").action)
    }
}
