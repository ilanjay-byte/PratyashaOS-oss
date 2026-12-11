package com.agentos.core.media

import com.agentos.core.execution.ExecutionOutcome
import com.agentos.core.execution.TaskGraphExecution
import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import com.agentos.core.model.Tool
import com.agentos.core.model.ToolCallResult
import com.agentos.core.model.ToolCatalog
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolOutcome
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import com.agentos.core.safety.RuleBasedSafetyEvaluator
import com.agentos.core.tools.ToolRegistry
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChooseMusicTest {
    private val builder = RuleBasedTaskGraphBuilder()
    private fun intent(category: String?) =
        ClassifiedIntent(Domain.MEDIA, "play_archive_media", buildMap { category?.let { put("category", it) }; put("mediaType", "music") }, rawText = "")

    @Test
    fun `vague requests are recognised, specific ones are not`() {
        for (t in listOf("song", "songs", "a song", "some music", "something", "something nice", null)) assertTrue(MusicQuery.isGeneric(t), "$t")
        for (t in listOf("melody", "jazz", "Michael Jackson", "hip hop")) assertFalse(MusicQuery.isGeneric(t), t)
    }

    @Test
    fun `play a song asks first, then plays the chosen kind`() = runTest {
        val graph = builder.build(intent("song"))!!
        assertEquals(listOf(ToolNames.CHOOSE_MUSIC, ToolNames.PLAY_ARCHIVE_MEDIA), graph.nodes.map { it.toolName })
        var playedWith: Map<String, String>? = null
        val play = object : Tool {
            override val name = ToolNames.PLAY_ARCHIVE_MEDIA
            override val spec = ToolCatalog.specs.getValue(name)
            override fun describe(params: Map<String, String>) = "play"
            override suspend fun execute(params: Map<String, String>): ToolOutcome { playedWith = params; return ToolOutcome.Success(ToolCallResult("ok")) }
        }
        val registry = ToolRegistry().apply { register(ChooseMusicTool()); register(play) }
        val exec = TaskGraphExecution(graph, registry, RuleBasedSafetyEvaluator(), Domain.MEDIA)
        val ask = assertIs<ExecutionOutcome.AwaitingClarification>(exec.run())
        assertEquals("What would you like to listen to?", ask.prompt)
        val pop = ask.options.first { it.label == "Pop" }
        exec.resolveClarification(ask.node, pop)
        assertIs<ExecutionOutcome.Completed>(exec.run())
        assertEquals("pop", playedWith!!["category"])
        assertEquals("music", playedWith!!["mediaType"])
    }

    @Test
    fun `specific requests still play directly`() {
        assertEquals(listOf(ToolNames.PLAY_ARCHIVE_MEDIA), builder.build(intent("melody"))!!.nodes.map { it.toolName })
        assertEquals(listOf(ToolNames.PLAY_ARCHIVE_MEDIA), builder.build(intent("jazz"))!!.nodes.map { it.toolName })
    }
}
