package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent

/**
 * Tries [primary] first; only calls [fallback] when [primary] reports a real confidence
 * below [threshold] (a null confidence — e.g. the rule-based path — always passes
 * through unchanged, since "not applicable" isn't "low"). This is the Gemma -> Qwen
 * swap-load escalation from AgentOS AI Runtime Pipeline.dc.html ("confidence < 0.6 ->
 * ModelManager swaps in Qwen") — [fallback]'s own implementation
 * ([com.agentos.app.ai.Qwen3IntentClassifier], swapped in for the original Qwen 2.5 0.5B
 * after AGENTOS_F34_DEVICE_PLAN.md Phase 2's real-hardware model comparison) is
 * responsible for evicting itself immediately after use, not this class; this class
 * only decides *whether* to escalate.
 */
class ConfidenceFallbackIntentClassifier(
    private val primary: IntentClassifier,
    private val fallback: IntentClassifier,
    private val threshold: Float = 0.6f,
) : IntentClassifier {
    override suspend fun classify(text: String): ClassifiedIntent {
        val primaryResult = primary.classify(text)
        val confidence = primaryResult.confidence ?: return primaryResult
        return if (confidence < threshold) fallback.classify(text) else primaryResult
    }
}
