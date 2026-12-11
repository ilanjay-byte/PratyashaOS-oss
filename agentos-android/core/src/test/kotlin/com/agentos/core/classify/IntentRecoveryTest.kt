package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IntentRecoveryTest {
    private val classifier = RuleBasedIntentClassifier()
    private val builder = RuleBasedTaskGraphBuilder()

    @Test
    fun `every catalog example really routes to its own action`() = runTest {
        for (e in IntentRecovery.CATALOG) {
            val intent = classifier.classify(e.example)
            assertEquals(e.domain to e.action, intent.domain to intent.action, "\"${e.example}\"")
            assertTrue(builder.build(intent) != null, "\"${e.example}\" plans")
            assertTrue(builder.knows(e.domain, e.action), "${e.action} is a known action")
        }
    }

    @Test
    fun `an invented action gets the closest real ones`() {
        // The real 2026-11-05 case.
        val r = IntentRecovery.recover("check my heart rate", ClassifiedIntent(Domain.FITNESS, "check_fitness_tracker", emptyMap(), rawText = ""), known = false)
        assertTrue(r.message.startsWith("I'm not sure how to do that exactly. Did you mean"), r.message)
        assertEquals("heart_rate_query", IntentRecovery.closest("check my heart rate", Domain.FITNESS, "check_fitness_tracker").first().action)
        assertTrue(r.suggestions.any { it.phrase == "Check my heart rate" && it.runnable })
        assertTrue(r.suggestions.any { it.phrase == "Sync my watch" })
        assertTrue(!builder.knows(Domain.FITNESS, "check_fitness_tracker"))
    }

    @Test
    fun `a real action missing a detail says what to add, and placeholders are never tappable`() {
        val r = IntentRecovery.recover("set an alarm", ClassifiedIntent(Domain.CLOCK, "set_alarm", emptyMap(), rawText = ""), known = true)
        assertEquals("I need a bit more detail for that — for example, “Set an alarm for 7 AM”.", r.message)
        assertTrue(r.suggestions.none { it.label == "Set an alarm" }) // "7 AM" is a placeholder — a hint, not a chip
        // Real 2026-11-06 case: "how did I sleep last night" was read as log_sleep with no hours.
        val sleep = IntentRecovery.recover("how did i sleep last night", ClassifiedIntent(Domain.FITNESS, "log_sleep", emptyMap(), rawText = ""), known = true)
        assertTrue(sleep.message.contains("I slept 7 hours"))
        assertTrue(sleep.suggestions.any { it.label == "Fitness progress" }, "${sleep.suggestions}")
        val call = IntentRecovery.recover("ring my brother", ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), rawText = ""), known = false)
        assertTrue(call.suggestions.filter { it.label == "Call someone" }.none { it.runnable })
    }

    @Test
    fun `unrelated requests stay an honest no`() {
        val r = IntentRecovery.recover("order me a pizza", ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), rawText = ""), known = false)
        assertEquals("I don't have a way to do that yet.", r.message)
        assertTrue(r.suggestions.isEmpty())
        val trends = IntentRecovery.recover("what is my fitness trends", ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), rawText = ""), known = false)
        assertEquals("open_health", IntentRecovery.closest("what is my fitness trends", null, null).first().action) // the Trends tab
        assertTrue(trends.message.startsWith("I didn't quite catch that"))
    }

    @Test
    fun `tool failures read as plain sentences`() {
        assertEquals("No free slot today", IntentRecovery.humanizeFailure("EXCEPTION:IllegalStateException:No free slot today"))
        assertEquals("Something went wrong there — please try again", IntentRecovery.humanizeFailure("EXCEPTION:NullPointerException:null"))
        assertEquals("Blocked: x", IntentRecovery.humanizeFailure("Blocked: x"))
    }
}
