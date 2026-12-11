package com.agentos.app.native.executors

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import com.agentos.app.alarm.AlarmRingingService
import com.agentos.app.alarm.AlarmScheduler
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Real `AlarmManager.setAlarmClock()` scheduling via [AlarmScheduler] — AgentOS's own alarm,
 * with its own real ringing UI ([com.agentos.app.alarm.AlarmRingingActivity]), not a dispatch
 * to whatever app handles `AlarmClock.ACTION_SET_ALARM` (this used to only do that; see
 * [CancelAlarmExecutor]'s kdoc for why that turned out not to be enough — this device's Clock
 * app doesn't implement `ACTION_DISMISS_ALARM`, and there was no AgentOS UI to dismiss/snooze
 * from at all). parameters: "hour" (Int), "minute" (Int), "label" (String, optional), "message"
 * (String, optional — AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 5: real spoken text played
 * back via Piper TTS when the alarm rings, see [AlarmRingingService.speakMessageIfPresent]).
 */
class SetAlarmExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.SET_ALARM, appContext) {
        val hour = (parameters["hour"] as? ParamValue.IntValue)?.value
            ?: error("missing 'hour' parameter")
        val minute = (parameters["minute"] as? ParamValue.IntValue)?.value ?: 0
        val label = (parameters["label"] as? ParamValue.StringValue)?.value ?: "AgentOS alarm"
        val message = (parameters["message"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() }

        AlarmScheduler.schedule(appContext, hour, minute, label, message)
        mapOf(
            "hour" to hour.asParam(),
            "minute" to minute.asParam(),
            "label" to label.asParam(),
            "message" to (message ?: "").asParam(),
        )
    }
}

/**
 * Three real, independent signals, all reported honestly so a caller can tell what actually
 * happened rather than assume success:
 *
 * 1. [AlarmRingingService.dismiss] — the real, definitive path now that AgentOS owns its own
 *    alarms (see [SetAlarmExecutor]): if an AgentOS-scheduled alarm is currently ringing, this
 *    genuinely cancels its AlarmManager registration and stops the ringing service.
 * 2. `AlarmClock.ACTION_DISMISS_ALARM` implicit intent — kept as a fallback for any alarm NOT
 *    owned by AgentOS (e.g. one still set through the stock Clock app from before this
 *    existed). Real, confirmed failure mode on real hardware (2026-08-21): this device's
 *    installed Clock app (org.fossify.clock) doesn't implement this action at all, so a
 *    genuinely ringing non-AgentOS alarm can't be silenced through it — the app would have had
 *    to be `am force-stop`'d by hand, which AgentOS can't do itself (`FORCE_STOP_PACKAGES` is a
 *    signature/system permission a Device-Owner-but-not-system app doesn't hold).
 * 3. Muting the ALARM audio stream directly — the same mechanism a user reaching for the
 *    volume buttons would use, and the only one of the three guaranteed to silence the actual
 *    sound regardless of whether (1)/(2) did anything. Not a permanent mute: Android already
 *    refuses to let an app's `adjustStreamVolume(..., ADJUST_MUTE, ...)` stick on this stream
 *    by policy, so this sets the volume to 0 directly instead and restores the original level
 *    after [RESTORE_DELAY_MS] — long enough to actually kill the current ring, short enough
 *    that a real future alarm isn't left silent.
 */
class CancelAlarmExecutor(private val appContext: Context) : ToolExecutor {
    private companion object {
        const val RESTORE_DELAY_MS = 60_000L
    }

    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.CANCEL_ALARM, appContext) {
        val agentAlarmDismissed = AlarmRingingService.dismiss()

        val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val dismissIntentResolved = intent.resolveActivity(appContext.packageManager) != null
        if (dismissIntentResolved) {
            appContext.startActivity(intent)
        }

        val mutedAlarmStream = muteAlarmStreamTemporarily()
        mapOf(
            "agentAlarmDismissed" to agentAlarmDismissed.asParam(),
            "dismissIntentResolved" to dismissIntentResolved.asParam(),
            "mutedAlarmStream" to mutedAlarmStream.asParam(),
        )
    }

    private fun muteAlarmStreamTemporarily(): Boolean = runCatching {
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val original = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        audioManager.setStreamVolume(AudioManager.STREAM_ALARM, 0, 0)
        Handler(Looper.getMainLooper()).postDelayed(
            { runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, original, 0) } },
            RESTORE_DELAY_MS,
        )
        true
    }.getOrDefault(false)
}

/**
 * AlarmClock.ACTION_SET_TIMER implicit intent — same dispatch-only caveat as SetAlarmExecutor
 * (can't confirm the timer was actually started, only that some app accepted the request), and
 * a distinct capability from it: a countdown duration, not a clock time. parameters: "seconds"
 * (Int, required).
 */
class SetTimerExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.SET_TIMER, appContext) {
        val seconds = (parameters["seconds"] as? ParamValue.IntValue)?.value
            ?: error("missing 'seconds' parameter")

        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(appContext.packageManager) == null) {
            error("no app can handle ACTION_SET_TIMER")
        }
        appContext.startActivity(intent)
        mapOf("seconds" to seconds.asParam())
    }
}

/**
 * AlarmManager.getNextAlarmClock() — a real system-wide read, not a dispatch-and-hope intent
 * like the three tools above: Android has no public API to list *all* alarms (they live in the
 * Clock app's own private database), but this is the aggregated next AlarmClockInfo across
 * whatever app(s) scheduled one via setAlarmClock() — which includes both alarms set through
 * this device's stock Clock app UI and ones AgentOS itself created via SET_ALARM. No permission
 * needed; this is public metadata, not sensitive like call/SMS history.
 */
class NextAlarmQueryExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.NEXT_ALARM_QUERY, appContext) {
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val info = alarmManager.nextAlarmClock
        if (info == null) {
            mapOf("hasAlarm" to false.asParam())
        } else {
            mapOf("hasAlarm" to true.asParam(), "triggerMillis" to info.triggerTime.asParam())
        }
    }
}
