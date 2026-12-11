package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import com.agentos.core.planning.cleanEventTitle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** "add a meeting tomorrow at 5 pm" was saved as "add a meeting" (2026-12-03). */
class CalendarTitleTest {
    private val classifier = RuleBasedIntentClassifier()
    private val builder = RuleBasedTaskGraphBuilder()

    private suspend fun title(text: String): String {
        val i = classifier.classify(text)
        assertEquals("calendar_write", i.action, text)
        return builder.build(i)!!.nodes.single().params.getValue("title")
    }

    @Test
    fun `events without the word calendar get a clean title`() = runTest {
        assertEquals("Meeting", title("add a meeting tomorrow at 5 pm"))
        assertEquals("Meeting with Priya", title("schedule a meeting with Priya tomorrow at 5 pm"))
        assertEquals("Dentist appointment", title("add dentist appointment on Monday at 10 am"))
        assertEquals("Call with Ravi", title("set up a call with Ravi at 4 pm today"))
    }

    @Test
    fun `existing calendar phrasings keep working, without the article`() = runTest {
        assertEquals("Meeting", title("add a meeting to my calendar tomorrow at 5 pm"))
        assertEquals("Dentist", title("add dentist tomorrow at 3pm to my calendar"))
    }

    @Test
    fun `a title from the on-device model is cleaned too`() {
        // The model's own slots for the original sentence: the command was left in the title.
        val graph = RuleBasedTaskGraphBuilder().build(ClassifiedIntent(Domain.CALENDAR, "calendar_write", mapOf("title" to "add a meeting", "when" to "tomorrow at 5 pm"), "add a meeting tomorrow at 5 pm"))
        assertEquals("Meeting", graph!!.nodes.single().params.getValue("title"))
        assertEquals("Event", cleanEventTitle("add a"))
        assertEquals("Team sync", cleanEventTitle("team sync"))
    }

    @Test
    fun `other requests are not calendar events`() = runTest {
        for (text in listOf("call Priya at 5 pm", "set an alarm for 5 pm tomorrow", "add 2 rotis and dal for dinner", "remind me to call Priya at 5 pm", "add milk to my shopping list")) {
            assertNotEquals("calendar_write", classifier.classify(text).action, text)
        }
    }
}
