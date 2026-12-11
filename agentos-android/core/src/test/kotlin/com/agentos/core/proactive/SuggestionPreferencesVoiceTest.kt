package com.agentos.core.proactive

import com.agentos.core.classify.RuleBasedIntentClassifier
import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SuggestionPreferencesVoiceTest {
    private val classifier = RuleBasedIntentClassifier()
    private val builder = RuleBasedTaskGraphBuilder()

    private suspend fun node(text: String) = builder.build(classifier.classify(text))!!.nodes.single()

    @Test
    fun `mute phrases name the right category`() = runTest {
        val cases = mapOf(
            "stop suggesting workouts" to "workout_recommendation",
            "mute parking suggestions" to "parking_spot_memory",
            "don't show me subscription alerts" to "subscription_watch",
            "turn off travel alerts" to "travel_routing",
            "no more medicine reminder suggestions" to "medicine_schedule",
            "stop sending caller briefings" to "contact_context_briefing",
            "mute calendar suggestions from scanned documents" to "document_event",
        )
        for ((text, key) in cases) {
            val n = node(text)
            assertEquals(ToolNames.MUTE_SUGGESTIONS, n.toolName, text)
            assertEquals(key, n.params["category"], text)
        }
        // An unrecognised category doesn't silently mute nothing — it lists what's muted.
        assertEquals(ToolNames.LIST_MUTED_SUGGESTIONS, node("stop suggesting things").toolName)
    }

    @Test
    fun `unmute and list phrases`() = runTest {
        assertEquals(mapOf("category" to "workout_recommendation"), node("turn workout suggestions back on").params)
        assertEquals(mapOf("category" to "parking_spot_memory"), node("let me see parking suggestions again").params)
        assertEquals(mapOf("category" to "all"), node("unmute all suggestions").params)
        assertEquals(ToolNames.UNMUTE_SUGGESTIONS, node("start suggesting workouts again").toolName)
        for (t in listOf("what suggestions have I muted", "which alerts are turned off", "show my muted suggestions")) {
            assertEquals(ToolNames.LIST_MUTED_SUGGESTIONS, node(t).toolName, t)
        }
    }

    @Test
    fun `ordinary commands are untouched`() = runTest {
        assertEquals("stop_workout", classifier.classify("stop my workout").action)
        assertEquals("stop_media", classifier.classify("stop the music").action)
        assertEquals("wifi_on", classifier.classify("turn on wifi").action)
        assertEquals("bluetooth_off", classifier.classify("turn off bluetooth").action)
        assertNotEquals("mute_suggestions", classifier.classify("mute the call").action)
        assertEquals("set_alarm", classifier.classify("set an alarm for 7 am").action)
    }

    @Test
    fun `category names read naturally`() {
        assertEquals("workout suggestions", SuggestionCategories.describe("workout_recommendation"))
        assertEquals("subscription alerts from VK-HDFCBK", SuggestionCategories.describe("subscription_watch:VK-HDFCBK"))
        assertEquals("subscription_watch", SuggestionCategories.base("subscription_watch:VK-HDFCBK"))
        assertEquals("caller briefings and workout suggestions",
            SuggestionCategories.summarize(listOf("workout_recommendation", "contact_context_briefing")))
        assertNull(SuggestionCategories.summarize(emptyList()))
    }
}
