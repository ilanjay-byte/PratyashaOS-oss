package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FallbackIntentClassifierTest {

    private class RecordingClassifier(private val result: ClassifiedIntent) : IntentClassifier {
        var called = false
        override suspend fun classify(text: String): ClassifiedIntent {
            called = true
            return result
        }
    }

    @Test
    fun `does not call the fallback when the primary confidently classifies`() = runTest {
        val primary = RecordingClassifier(ClassifiedIntent(Domain.CLOCK, "set_alarm", mapOf("hour" to "7"), "Set an alarm for 7"))
        val fallback = RecordingClassifier(ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), ""))
        val classifier = FallbackIntentClassifier(primary, fallback)

        val intent = classifier.classify("Set an alarm for 7")

        assertEquals(Domain.CLOCK, intent.domain)
        assertTrue(primary.called)
        assertFalse(fallback.called)
    }

    @Test
    fun `calls the fallback only when the primary returns UNKNOWN`() = runTest {
        val primary = RecordingClassifier(ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), ""))
        val fallback = RecordingClassifier(ClassifiedIntent(Domain.LOCATION, "get_location", emptyMap(), "where is the nearest exit"))
        val classifier = FallbackIntentClassifier(primary, fallback)

        val intent = classifier.classify("where is the nearest exit")

        assertEquals(Domain.LOCATION, intent.domain)
        assertTrue(primary.called)
        assertTrue(fallback.called)
    }
}
