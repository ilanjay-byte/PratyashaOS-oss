package com.agentos.app.assistant

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/**
 * Phase 0 skeleton — see AgentVoiceInteractionService's kdoc. Instantiates a fresh
 * [AgentVoiceInteractionSession] each time the assistant is invoked; real per-invocation
 * behavior (Phase 2: handing off to AgentFlowController via startAssistantActivity) doesn't
 * exist yet.
 */
class AgentVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AgentVoiceInteractionSession(this)
}
