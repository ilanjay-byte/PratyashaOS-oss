package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConfidenceFallbackIntentClassifierTest {

    private class RecordingClassifier(private val result: ClassifiedIntent) : IntentClassifier {
        var called = false
        override suspend fun classify(text: String): ClassifiedIntent {
            called = true
            return result
        }
    }

    @Test
    fun `does not escalate when confidence is at or above the threshold`() = runTest {
        val primary = RecordingClassifier(ClassifiedIntent(Domain.CLOCK, "set_alarm", mapOf("hour" to "7"), "Set an alarm for 7", confidence = 0.6f))
        val fallback = RecordingClassifier(ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), ""))
        val classifier = ConfidenceFallbackIntentClassifier(primary, fallback)

        val intent = classifier.classify("Set an alarm for 7")

        assertEquals(Domain.CLOCK, intent.domain)
        assertTrue(primary.called)
        assertFalse(fallback.called)
    }

    @Test
    fun `escalates when confidence is below the threshold`() = runTest {
        val primary = RecordingClassifier(ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), "", confidence = 0.4f))
        val fallback = RecordingClassifier(ClassifiedIntent(Domain.LOCATION, "get_location", emptyMap(), "where am i even"))
        val classifier = ConfidenceFallbackIntentClassifier(primary, fallback)

        val intent = classifier.classify("where am i even")

        assertEquals(Domain.LOCATION, intent.domain)
        assertTrue(primary.called)
        assertTrue(fallback.called)
    }

    @Test
    fun `a null confidence passes through without escalating`() = runTest {
        val primary = RecordingClassifier(ClassifiedIntent(Domain.CONTACTS, "read_contacts", mapOf("query" to "Priya"), "Find Priya"))
        val fallback = RecordingClassifier(ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), ""))
        val classifier = ConfidenceFallbackIntentClassifier(primary, fallback)

        val intent = classifier.classify("Find Priya")

        assertEquals(Domain.CONTACTS, intent.domain)
        assertFalse(fallback.called)
    }

    @Test
    fun `a custom threshold is respected`() = runTest {
        val primary = RecordingClassifier(ClassifiedIntent(Domain.MEDIA, "play_media", emptyMap(), "play something", confidence = 0.75f))
        val fallback = RecordingClassifier(ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), ""))
        val classifier = ConfidenceFallbackIntentClassifier(primary, fallback, threshold = 0.8f)

        classifier.classify("play something")

        assertTrue(fallback.called)
    }
}
