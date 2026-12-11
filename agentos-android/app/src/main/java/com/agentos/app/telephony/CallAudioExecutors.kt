package com.agentos.app.telephony

import android.content.Context
import android.media.AudioManager
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Real mute/speakerphone control for an active call — Telephony Tier 1 (2026-09-01, see
 * AGENTOS_FEATURE_BACKLOG.md). AudioManager.setMicrophoneMute()/setSpeakerphoneOn() apply to
 * whatever's actually in MODE_IN_CALL right now, the same "control the real stream, not a
 * specific role" pattern SetMediaVolumeExecutor/CancelAlarmExecutor already use for
 * STREAM_MUSIC/STREAM_ALARM — no default-Dialer/InCallService role needed (unlike hold/DTMF/
 * live call-screening, Tier 2). No permission check beyond the manifest's normal-level
 * MODIFY_AUDIO_SETTINGS declaration (auto-granted, no runtime prompt) — same "no permission
 * check" shape SetMediaVolumeExecutor documents for itself. `setSpeakerphoneOn`/
 * `isSpeakerphoneOn` are deprecated in favor of `AudioManager.setCommunicationDevice` (API 31+,
 * which needs enumerating `availableCommunicationDevices` rather than a plain boolean) — kept
 * here anyway, same "deprecated but still present and functional, not scheduled for removal"
 * precedent `IncomingCallListener`'s own `PhoneStateListener` already documents for itself; this
 * app's minSdk (26) predates 31 regardless. Neither call reports whether a call
 * is actually active; like AnswerCallExecutor's acceptRingingCall() no-op case, "mute the call"
 * said a beat early/late isn't treated as a real failure.
 */
class MuteCallExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.MUTE_CALL, appContext) {
            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.isMicrophoneMute = true
            mapOf("muted" to true.asParam())
        }
}

class UnmuteCallExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.UNMUTE_CALL, appContext) {
            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.isMicrophoneMute = false
            mapOf("muted" to false.asParam())
        }
}

class SpeakerphoneOnExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SPEAKERPHONE_ON, appContext) {
            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.isSpeakerphoneOn = true
            mapOf("speakerphoneOn" to true.asParam())
        }
}

class SpeakerphoneOffExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SPEAKERPHONE_OFF, appContext) {
            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.isSpeakerphoneOn = false
            mapOf("speakerphoneOn" to false.asParam())
        }
}
