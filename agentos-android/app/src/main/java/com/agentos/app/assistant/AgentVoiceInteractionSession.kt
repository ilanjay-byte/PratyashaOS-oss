package com.agentos.app.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.util.Log
import com.agentos.app.MainActivity

/**
 * Phase 2 (AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md) — the actual point of this
 * experiment: hand off to the existing, completely unmodified classify-route-execute pipeline
 * (MainActivity -> AgentOSScreen -> AgentFlowController -> TaskGraphExecution/ToolRegistry/
 * RuleBasedSafetyEvaluator) rather than building a second, session-hosted UI surface. No
 * orchestration/registry/safety-gate code changes accompany this — that's the whole claim
 * under test (AgentOS_ClaudeCode_Plan_DistributionPath.md Findings 1-2), proven live here
 * rather than just by code inspection.
 *
 * [setUiEnabled] false because there is deliberately no session-hosted content view
 * ([onCreateContentView] is never overridden) — without this the framework would otherwise
 * reserve a window for one, which would just be an empty flash competing with
 * [startAssistantActivity]'s own launch.
 */
class AgentVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {
    private companion object {
        const val TAG = "AgentVoiceInteraction"
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        setUiEnabled(false)
        Log.i(TAG, "onShow: assistant invoked (showFlags=$showFlags) — handing off to MainActivity")
        // startAssistantActivity adds FLAG_ACTIVITY_NEW_TASK itself; MainActivity's own
        // Device-Owner setup calls (grantIncomingEventPermissionsSilently/
        // startSensorFusionServiceIfPermitted) are already safe no-ops off Device Owner —
        // confirmed in the distribution-path audit — so this needs no special "assistant
        // mode" intent extra to launch standalone.
        startAssistantActivity(Intent(context, MainActivity::class.java))
    }
}
