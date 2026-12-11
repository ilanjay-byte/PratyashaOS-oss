package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent

fun interface IntentClassifier {
    // suspend: the LLM fallback classifier (GemmaIntentClassifier) blocks on native
    // inference for real, multi-second work — this must never run on a UI thread.
    suspend fun classify(text: String): ClassifiedIntent
}
