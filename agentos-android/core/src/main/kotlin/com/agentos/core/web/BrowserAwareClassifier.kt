package com.agentos.core.web

import com.agentos.core.classify.IntentClassifier
import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — "read this page" means the web page while the browser
 * is open, and a paper page (scan_document) otherwise. The rules can't see what's on screen, so
 * this checks [browserOpen] first and lets everything else through to [inner] unchanged. Found on
 * the F34 2026-12-10: with Wikipedia open, "read this page" started a camera document scan.
 */
class BrowserAwareClassifier(
    private val inner: IntentClassifier,
    private val browserOpen: () -> Boolean,
) : IntentClassifier {
    override suspend fun classify(text: String): ClassifiedIntent {
        if (browserOpen() && READ_ON_SCREEN.matches(text.trim())) {
            return ClassifiedIntent(Domain.WEB, "read_web_page", emptyMap(), text)
        }
        return inner.classify(text)
    }

    companion object {
        private val READ_ON_SCREEN = Regex(
            """(?i)^(?:please\s+|can\s+you\s+|could\s+you\s+)?(?:read|speak)\s+(?:out\s+)?(?:(?:this|the|that)\s+(?:page|article|story|text|post|site|website)|it|this|that)(?:\s+(?:aloud|out\s+loud|to\s+me|for\s+me))?(?:\s+please)?\s*[.!?]*$""",
        )
    }
}
