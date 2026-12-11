package com.agentos.app.assistant

import android.service.voice.VoiceInteractionService

/**
 * Phase 0 skeleton (AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md) — deliberately
 * disposable scaffolding whose only job right now is answering one question: does One UI 8
 * let AgentOS even appear as a selectable "Digital assistant app" at all? No real logic
 * belongs here yet — that's Phase 1+, gated on this phase's answer. The framework binds to
 * this class the moment the user picks AgentOS as their assistant; it never needs to be
 * started directly.
 */
class AgentVoiceInteractionService : VoiceInteractionService()
