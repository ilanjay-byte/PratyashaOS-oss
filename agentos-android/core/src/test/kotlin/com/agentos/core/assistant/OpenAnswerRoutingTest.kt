package com.agentos.core.assistant

import com.agentos.core.classify.IntentClassifier
import com.agentos.core.classify.RuleBasedIntentClassifier
import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — what reaches an answer or the feature log, and what must not. */
class OpenAnswerRoutingTest {
    private val rules = RuleBasedIntentClassifier()
    private val b = RuleBasedTaskGraphBuilder()

    @Test
    fun `things AgentOS can't do yet are logged with a short what`() = runTest {
        for ((t, what) in listOf(
            "order a pizza" to "order food", "Order biryani from Paradise" to "order food",
            "book a cab to the airport" to "book a cab", "book me a flight to Delhi" to "book a flight",
            "pay my electricity bill" to "pay bills", "send 500 rupees to Ravi" to "send money",
            "recharge my phone" to "recharge your phone", "buy a new charger" to "buy things",
        )) {
            val node = b.build(rules.classify(t))!!.nodes.single()
            assertEquals(ToolNames.UNSUPPORTED_REQUEST, node.toolName, t)
            assertEquals(what, node.params["what"], t)
            assertEquals(t, node.params["request"], t)
        }
    }

    @Test
    fun `clear answer requests skip the model, carrying the request as said`() = runTest {
        for (t in listOf(
            "explain inflation", "tell me about the Chola dynasty", "tips for better sleep", "give me some ideas for dinner",
            "what does serendipity mean", "what is the difference between a virus and bacteria", "why is the sky blue",
            // On the F34 the model sent this one to fitness_insights (2026-12-10).
            "should I stretch before running", "is it safe to eat raw eggs",
        )) {
            val i = rules.classify(t)
            val node = kotlin.test.assertNotNull(b.build(i), "$t -> ${i.domain}/${i.action}").nodes.single()
            assertEquals(ToolNames.ANSWER_QUESTION, node.toolName, t)
            assertEquals(t, node.params["question"], t)
        }
    }

    @Test
    fun `the feature log can be asked for`() = runTest {
        for (t in listOf("what have I asked for that you can't do yet", "what can't you do", "show my feature requests")) {
            assertEquals("list_feature_requests", rules.classify(t).action, t)
        }
    }

    @Test
    fun `built features keep their own phrasings`() = runTest {
        for (t in listOf(
            "how did I sleep", "what's on my calendar", "how's the traffic to the office", "what workout should I do today",
            "tell me about my day", "explain my sleep", "add a meeting tomorrow at 5 pm", "book a meeting with Ravi tomorrow at 4 pm",
            "why is my battery low", "how many calories have I had today", "who called me", "call Priya",
            "should I leave now for the office", "can I have dessert", "what workout should I do today",
        )) {
            assertNotEquals(Domain.ASSISTANT, rules.classify(t).domain, t)
        }
    }

    @Test
    fun `a question nothing understood gets an answer, anything else stays unknown`() = runTest {
        val unknown = IntentClassifier { ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), it) }
        val c = OpenAnswerClassifier(unknown)
        assertEquals("answer_question", c.classify("is ghee healthy").action)
        assertEquals("answer_question", c.classify("monsoon in Kerala?").action)
        assertEquals("unknown", c.classify("blue thing purple").action)
        // A real action from the inner classifier is never replaced.
        val known = OpenAnswerClassifier(rules)
        assertEquals("sleep_summary", known.classify("how did I sleep").action)
    }

    @Test
    fun `a question the model filed as unsupported is answered, a request stays unsupported`() = kotlinx.coroutines.runBlocking {
        val model = object : com.agentos.core.classify.IntentClassifier {
            override suspend fun classify(text: String) =
                com.agentos.core.model.ClassifiedIntent(com.agentos.core.model.Domain.ASSISTANT, "unsupported_request", emptyMap(), text)
        }
        val c = OpenAnswerClassifier(model)
        kotlin.test.assertEquals("answer_question", c.classify("what should I take for a headache").action)
        kotlin.test.assertEquals("unsupported_request", c.classify("can you order a pizza").action)
        kotlin.test.assertEquals("unsupported_request", c.classify("order a pizza").action)
    }

    @Test
    fun `switching radios with "the" or "switch" reaches the built tools`() = runTest {
        val rules = RuleBasedIntentClassifier()
        // From the out-of-scope eval (2026-10-30): now a built feature, but these fell through.
        assertEquals("bluetooth_on", rules.classify("turn on the bluetooth").action)
        assertEquals("bluetooth_on", rules.classify("switch on bluetooth").action)
        assertEquals("bluetooth_off", rules.classify("switch the bluetooth off").action)
        assertEquals("wifi_on", rules.classify("turn on the wi-fi").action)
        assertEquals("wifi_off", rules.classify("disable my wifi").action)
        assertEquals("bluetooth_status_query", rules.classify("is bluetooth on").action)
    }

    @Test
    fun `ride requests are not phone calls`() = runTest {
        val rules = RuleBasedIntentClassifier()
        // "call me a cab" still reaches make_call: the call rule runs first (open, noted in the plan).
        for (t in listOf("get me an uber", "get a taxi", "get me a ride")) {
            val r = rules.classify(t)
            assertEquals("unsupported_request", r.action, t)
            assertEquals("book a cab", r.slots["what"], t)
        }
        // A real call stays a call.
        assertEquals("make_call", rules.classify("call Priya").action)
        assertEquals("order food", rules.classify("get me a pizza").slots["what"])
    }

    @Test
    fun `food safety questions get the health caveat`() {
        assertEquals(OpenAnswers.Sensitive.HEALTH, OpenAnswers.sensitivity("is it safe to eat raw eggs"))
    }
}
