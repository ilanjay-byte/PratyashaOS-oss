package com.agentos.core.classify

import com.agentos.core.model.Domain
import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** "Your profile" — the phone owner's details, at the user level. */
class ProfileIntentClassifierTest {
    private val classifier = RuleBasedIntentClassifier()
    private val builder = RuleBasedTaskGraphBuilder()

    @Test
    fun `profile requests open Your profile`() = runTest {
        for (text in listOf("open my profile", "show my profile", "update my profile", "edit my details", "profile", "what's in my profile")) {
            val i = classifier.classify(text)
            assertEquals(Domain.DEVICE, i.domain, text)
            assertEquals("open_profile", i.action, text)
            assertEquals(ToolNames.OPEN_PROFILE, builder.build(i)!!.nodes.single().toolName, text)
        }
    }

    @Test
    fun `saying details still saves them`() = runTest {
        for (text in listOf("my name is Ilan", "I weigh 72 kg", "I'm 34, male, 175 cm and 72 kg", "update my weight")) {
            assertEquals("set_body_profile", classifier.classify(text).action, text)
        }
    }

    @Test
    fun `other profiles and details are not ours`() = runTest {
        for (text in listOf("show me Priya's profile", "open the meeting details")) {
            assertNotEquals("open_profile", classifier.classify(text).action, text)
        }
    }
}
