package com.agentos.core.assistant

import com.agentos.core.classify.IntentClassifier
import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — the last step before "I didn't catch that": when the
 * rules and the on-device model both found no action, a request shaped like a question or a
 * request for advice ([OpenAnswers.looksLikeQuestion]) is answered instead. Everything [inner]
 * recognised passes through unchanged, so every built feature keeps priority.
 */
class OpenAnswerClassifier(private val inner: IntentClassifier) : IntentClassifier {
    override suspend fun classify(text: String): ClassifiedIntent {
        val result = inner.classify(text)
        if (result.domain == Domain.UNKNOWN && OpenAnswers.looksLikeQuestion(text)) {
            return ClassifiedIntent(Domain.ASSISTANT, "answer_question", emptyMap(), text)
        }
        // The model sometimes files a real question as a task it can't do (on the F34, "what
        // should I take for a headache" → unsupported_request, logged as a feature). A question
        // word up front means the person wants to know something; "can you …" stays a request.
        if (result.domain == Domain.ASSISTANT && result.action == "unsupported_request" && ASKING.containsMatchIn(text.trim())) {
            return ClassifiedIntent(Domain.ASSISTANT, "answer_question", emptyMap(), text)
        }
        return result
    }

    private companion object {
        val ASKING = Regex("""(?i)^(?:what|why|how|who|when|where|which|should\s+i|is\s+it|is\s+there|are\s+there|does|do\s+(?:i|you\s+think))\b""")
    }
}
