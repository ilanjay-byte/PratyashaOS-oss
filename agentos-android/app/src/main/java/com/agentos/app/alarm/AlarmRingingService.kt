package com.agentos.app.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import com.agentos.app.ai.PiperSpeaker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Owns everything about a real, currently-ringing AgentOS alarm — sound (looped, real
 * STREAM_ALARM playback via a plain [MediaPlayer], not [androidx.media3.exoplayer.ExoPlayer]:
 * no need for that here, this is a single looped local/system URI, not a network stream),
 * vibration, the wake lock keeping the CPU up while it rings, and posting the real full-screen
 * notification that shows [AlarmRingingActivity] even over the lock screen. Mirrors
 * [com.agentos.app.media.JamendoPlaybackService]'s proven "startForeground() synchronously
 * first in onStartCommand()" fix for the same FGS-5-second-timeout reason — see that class's
 * kdoc.
 *
 * [dismiss]/[snooze] are called directly from [AlarmRingingActivity]'s own UI thread — unlike
 * JamendoPlaybackService's companion functions, these don't need the `withLiveInstance` polling
 * dance: the Activity that calls them was itself launched BY this already-running service (see
 * [onStartCommand]), so by the time a button is tappable, [instance] is guaranteed non-null —
 * there's no `startForegroundService()`-hasn't-run-`onCreate()`-yet race to guard against here.
 */
class AlarmRingingService : Service() {
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var requestCode: Int = -1
    private var label: String = "AgentOS alarm"
    // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 5 — optional real spoken text, see
    // AlarmScheduler.ScheduledAlarm's own kdoc for how this differs from [label].
    private var message: String? = null
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val speaker by lazy { PiperSpeaker(applicationContext) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        requestCode = intent?.getIntExtra(EXTRA_REQUEST_CODE, -1) ?: -1
        label = intent?.getStringExtra(EXTRA_LABEL) ?: "AgentOS alarm"
        message = intent?.getStringExtra(EXTRA_MESSAGE)
        // Must be synchronous and first — see JamendoPlaybackService's kdoc for the real
        // ForegroundServiceDidNotStartInTimeException this pattern avoids.
        startForeground(NOTIFICATION_ID, buildNotification())
        acquireWakeLock()
        startRinging()
        startVibrating()
        speakMessageIfPresent()
        launchRingingActivity()
        instance = this
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this, requestCode,
            Intent(this, AlarmRingingActivity::class.java).apply {
                putExtra(AlarmRingingActivity.EXTRA_REQUEST_CODE, requestCode)
                putExtra(AlarmRingingActivity.EXTRA_LABEL, label)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Alarm")
            .setContentText(label)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            // true (not `setContentIntent`) is what actually elevates this to a full-screen
            // heads-up presentation over the lock screen — a plain content intent only opens
            // on tap. [launchRingingActivity] below also starts the Activity directly when the
            // app is already foreground, since full-screen-intent delivery can lag on some
            // OEMs when the app isn't backgrounded.
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "AgentOS alarms", NotificationManager.IMPORTANCE_HIGH).apply {
            // The real ringtone is played directly via MediaPlayer below (so it can loop and
            // be silenced precisely on dismiss/snooze) — the notification's own sound would
            // just be a second, uncontrollable overlapping sound.
            setSound(null, null)
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AgentOS:AlarmRingingWakeLock").apply {
            // A real safety bound, not an expected duration — dismiss()/snooze() release it
            // immediately in the normal case; this just guarantees the wake lock can never
            // pin the CPU awake forever if something goes wrong (e.g. the ringing Activity
            // never actually reaches the user).
            acquire(10 * 60 * 1000L)
        }
    }

    private fun startRinging() {
        // Real device ringtone selection, same 3-layer fallback RingtoneManager itself
        // documents (actual default -> generic default alarm URI -> notification default) —
        // no bundled audio asset needed, and this always resolves to something real on an
        // actual device rather than a fabricated/simulated tone.
        val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        runCatching {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                setDataSource(this@AlarmRingingService, uri!!)
                isLooping = true
                prepare()
                start()
            }
        }
    }

    private fun startVibrating() {
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        val pattern = longArrayOf(0, 800, 500)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(pattern, 0)
        }
    }

    /** Real Piper TTS playback, once, when the alarm starts ringing — the tone/vibration above
     *  keep running regardless (the actual "wakes you up" mechanism; a spoken message alone,
     *  especially at conversational volume, isn't a reliable substitute for that), this is
     *  purely additive. Runs on [serviceScope] (IO), not blocking [onStartCommand] — Piper's own
     *  model load is lazy and real synthesis takes real time, neither of which should delay
     *  `startForeground()`/ringing actually starting. */
    private fun speakMessageIfPresent() {
        val text = message?.takeIf { it.isNotBlank() } ?: return
        serviceScope.launch { runCatching { speaker.speak(text) } }
    }

    private fun launchRingingActivity() {
        startActivity(
            Intent(this, AlarmRingingActivity::class.java).apply {
                putExtra(AlarmRingingActivity.EXTRA_REQUEST_CODE, requestCode)
                putExtra(AlarmRingingActivity.EXTRA_LABEL, label)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    override fun onDestroy() {
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        vibrator?.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        serviceScope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (instance === this) instance = null
        // Real hardware gap found 2026-08-24 verifying dismiss/snooze end-to-end: calling
        // dismiss()/snooze() through anything OTHER than AlarmRingingActivity's own buttons
        // (a voice/text "cancel the alarm", or this debug harness's own direct calls) genuinely
        // stops the alarm for real — sound/vibration/AlarmManager registration all torn down —
        // but the ringing screen, if still up, had no way to know and just sat there showing
        // stale Dismiss/Snooze buttons. Same "whoever's controlling this needs a callback to
        // update the UI" shape JamendoPlaybackService's onPlaybackEndedListener already solves
        // for the mini player.
        onStoppedListener?.invoke()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_REQUEST_CODE = "request_code"
        const val EXTRA_LABEL = "label"
        const val EXTRA_MESSAGE = "message"
        private const val CHANNEL_ID = "agentos_alarm_ringing"
        private const val NOTIFICATION_ID = 731
        const val DEFAULT_SNOOZE_MINUTES = 9

        @Volatile private var instance: AlarmRingingService? = null

        /** [AlarmRingingActivity] registers this in onCreate()/clears it in onDestroy() so it
         *  can finish() itself when the alarm stops through any path other than its own
         *  buttons — see [onDestroy]'s kdoc. Single-slot, "last one registered wins" — same
         *  pattern JamendoPlaybackService.onPlaybackEndedListener already uses, correct here
         *  for the same reason: only one ringing session (and one ringing Activity) is ever
         *  really live at a time. */
        @Volatile private var onStoppedListener: (() -> Unit)? = null

        fun setOnStoppedListener(listener: (() -> Unit)?) {
            onStoppedListener = listener
        }

        fun isRinging(): Boolean = instance != null
        fun currentRequestCode(): Int? = instance?.requestCode.takeIf { instance != null }

        /** Real, definitive dismiss: cancels the underlying AlarmManager registration (so it
         *  never rings again), stops the service (sound/vibration/wake lock/notification all
         *  torn down via [onDestroy]). False only if nothing is actually ringing right now. */
        fun dismiss(): Boolean {
            val service = instance ?: return false
            // A medicine dose re-arms for its next dose; any other alarm is done for good.
            if (!AlarmScheduler.finishDose(service, service.requestCode)) AlarmScheduler.cancel(service, service.requestCode)
            service.stopSelf()
            return true
        }

        /** Re-schedules [minutes] from now via the same real [AlarmScheduler] path a fresh
         *  set_alarm uses, then stops this ringing session — same false-only-if-nothing-
         *  ringing contract as [dismiss]. */
        fun snooze(minutes: Int = DEFAULT_SNOOZE_MINUTES): Boolean {
            val service = instance ?: return false
            AlarmScheduler.snooze(service, service.requestCode, service.label, minutes, service.message)
            service.stopSelf()
            return true
        }
    }
}
