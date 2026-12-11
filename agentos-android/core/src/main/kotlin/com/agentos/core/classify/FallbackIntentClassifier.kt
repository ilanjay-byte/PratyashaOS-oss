package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain

/**
 * Tries [primary] first; only calls [fallback] when [primary] can't classify the text
 * (returns [Domain.UNKNOWN]). This is the Layer 3 hand-off point: pairing
 * [RuleBasedIntentClassifier] with an LLM classifier preserves the "65% resolve
 * instantly, no LLM" fast path described on [RuleBasedIntentClassifier] — the LLM
 * only ever runs on the remainder.
 */
class FallbackIntentClassifier(
    private val primary: IntentClassifier,
    private val fallback: IntentClassifier,
) : IntentClassifier {
    override suspend fun classify(text: String): ClassifiedIntent {
        val primaryResult = primary.classify(text)
        return if (primaryResult.domain == Domain.UNKNOWN) fallback.classify(text) else primaryResult
    }
}
