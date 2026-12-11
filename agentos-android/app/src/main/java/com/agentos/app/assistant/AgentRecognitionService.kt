package com.agentos.app.assistant

import android.content.Intent
import android.speech.RecognitionService

/**
 * Phase 0 skeleton, included defensively — AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md
 * Phase 1 Task 2 flags `recognitionService` as an unverified requirement of the
 * `<voice-interaction-service>` XML schema: unclear whether it's still mandatory on this API
 * level, or whether omitting it is safe. Shipping this empty stub is the safe default either
 * way — real speech-to-text stays on-device Whisper (WhisperTranscriber), which never goes
 * through this API surface, so nothing here needs to actually recognize anything for the
 * Phase 0 question ("does AgentOS even appear as a selectable assistant") to get answered.
 */
class AgentRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        // Deliberately not implemented — see kdoc above.
    }

    override fun onCancel(listener: Callback?) {
        // Deliberately not implemented — see kdoc above.
    }

    override fun onStopListening(listener: Callback?) {
        // Deliberately not implemented — see kdoc above.
    }
}
