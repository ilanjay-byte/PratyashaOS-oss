package com.agentos.app.native.executors

import android.content.Context
import android.media.AudioManager
import com.agentos.app.media.NowPlayingRegistry
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Real transport controls for whatever's actually playing right now, routed through
 * [NowPlayingRegistry] rather than any specific connector — Spotify hand-off, Jamendo native
 * audio, Pixabay native video, and archive.org (via either of the latter two) are all reached
 * the same way here; see NowPlayingRegistry.kt. Each executor's "false" result (nothing was
 * playing, or the active connector had nothing to do) surfaces as a real failure, not a
 * silently-swallowed no-op — grouped together the way AlarmExecutors.kt groups SET_ALARM/
 * CANCEL_ALARM/SET_TIMER/NEXT_ALARM_QUERY.
 */
class PauseMediaExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.PAUSE_MEDIA, appContext) {
            val paused = NowPlayingRegistry.pause()
            if (!paused) error("Nothing is playing right now.")
            mapOf("paused" to true.asParam())
        }
}

class ResumeMediaExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.RESUME_MEDIA, appContext) {
            val resumed = NowPlayingRegistry.resume()
            if (!resumed) error("There's nothing paused to resume.")
            mapOf("resumed" to true.asParam())
        }
}

class StopMediaExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.STOP_MEDIA, appContext) {
            val stopped = NowPlayingRegistry.stop()
            if (!stopped) error("Nothing is playing right now.")
            mapOf("stopped" to true.asParam())
        }
}

class SkipMediaExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SKIP_MEDIA, appContext) {
            val skipped = NowPlayingRegistry.skip()
            if (!skipped) error("Nothing left to skip to.")
            mapOf("skipped" to true.asParam())
        }
}

/**
 * Universal by design, unlike the 4 above: AudioManager.STREAM_MUSIC is whatever app is
 * actually making sound (Spotify, Jamendo, Pixabay, archive.org, or anything else entirely) —
 * same "control the real stream, not a specific app" pattern CancelAlarmExecutor already
 * proved out for STREAM_ALARM. Params: either "level" (0-10, mapped onto the device's real
 * max stream volume) or "direction" ("up"/"down", one step each).
 */
class SetMediaVolumeExecutor(private val appContext: Context) : ToolExecutor {
    private companion object {
        const val LEVEL_SCALE = 10
    }

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SET_MEDIA_VOLUME, appContext) {
            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)

            val level = (parameters["level"] as? ParamValue.StringValue)?.value?.toIntOrNull()
            val direction = (parameters["direction"] as? ParamValue.StringValue)?.value

            val target = when {
                level != null -> (level.coerceIn(0, LEVEL_SCALE) * maxVolume) / LEVEL_SCALE
                direction == "up" -> (current + 1).coerceAtMost(maxVolume)
                direction == "down" -> (current - 1).coerceAtLeast(0)
                else -> error("No volume level or direction given.")
            }
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            mapOf("volume" to target.asParam(), "maxVolume" to maxVolume.asParam())
        }
}
