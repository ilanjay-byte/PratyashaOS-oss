package com.agentos.app.proactive

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.agentos.app.ai.Qwen2VlEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "PrescriptionReading"
private const val NOTIFICATION_CHANNEL_ID = "prescription_reading"
private const val NOTIFICATION_ID = 4107

// A pause shorter than this keeps the model loaded (a glance at another app); a longer one frees
// its ~2 GB so the backgrounded app is not the low-memory killer's first target.
private const val RELEASE_AFTER_PAUSE_MS = 20_000L
private const val FOREGROUND_POLL_MS = 1_000L

private const val PREFS_NAME = "prescription_reading"
private const val KEY_PENDING = "pending"

// A reading resumed this many times without finishing is dropped: the reading itself may be what
// gets the app killed (memory), and it must not do so on every launch.
private const val MAX_RESUMES = 2

/**
 * Runs a captured prescription's slow on-device steps — Qwen2-VL re-reading the Rx lines and
 * extracting the medications, ~1 minute on the F34 — while AgentOS is on screen, and pauses them
 * when it is not.
 *
 * Measured on the F34 (phase_d/qwen2vl_integration/M2_RESULTS.md): with the screen locked the app
 * is moved to the `cpu:/background` cgroup and each line's re-read took 55-217 s instead of 8-13 s,
 * even inside an Android 14 `shortService` foreground service (which the system also stops after
 * 3 minutes). So instead of running on in the background, the work waits at [checkpoint] between
 * steps until the app is back in front, posting a notification that says so, and frees the model
 * if the pause lasts.
 *
 * [status] drives the home screen's "reading your prescription" row. Jobs run one at a time on a
 * process-level scope, so leaving the confirm screen does not cancel them.
 *
 * A job started with a photo is recorded as pending until it finishes, so a reading cut short by
 * Android killing the app (likely while it is paused in the background holding ~2 GB) is not lost:
 * [resumePending] runs it again from the saved photo the next time AgentOS is opened.
 */
object PrescriptionReading {

    enum class Phase { READING, EXTRACTING, PAUSED }

    data class Status(val phase: Phase, val linesDone: Int, val linesTotal: Int)

    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val serial = Mutex()

    // Photos with a job queued or running in this process, so a resume never doubles one.
    private val active = ConcurrentHashMap.newKeySet<String>()

    /** Queues [job]; with a [photoPath] it is recorded as pending until it finishes or fails. */
    fun run(context: Context, photoPath: String?, job: suspend (Context) -> Unit) {
        val appContext = context.applicationContext
        if (photoPath != null) {
            if (!active.add(photoPath)) return
            PendingStore.add(appContext, photoPath)
        }
        scope.launch {
            serial.withLock {
                _status.value = Status(Phase.READING, 0, 0)
                try {
                    job(appContext)
                } catch (e: Exception) {
                    Log.w(TAG, "job failed", e)
                } finally {
                    _status.value = null
                    cancelNotification(appContext)
                    if (photoPath != null) {
                        PendingStore.remove(appContext, photoPath)
                        active.remove(photoPath)
                    }
                }
            }
        }
    }

    /**
     * Re-runs every reading still recorded as pending — one whose process was killed before it
     * finished — through [rerun] with its saved photo. Call when AgentOS comes to the screen.
     */
    fun resumePending(context: Context, rerun: suspend (Context, File) -> Unit) {
        val appContext = context.applicationContext
        for ((photoPath, attempts) in PendingStore.all(appContext)) {
            if (photoPath in active) continue
            val photo = File(photoPath)
            if (!photo.exists() || attempts >= MAX_RESUMES) {
                Log.w(TAG, "dropping pending reading of ${photo.name}: ${if (photo.exists()) "$attempts resumes" else "photo gone"}")
                PendingStore.remove(appContext, photoPath)
                continue
            }
            PendingStore.setAttempts(appContext, photoPath, attempts + 1)
            Log.i(TAG, "resuming the reading of ${photo.name} (resume ${attempts + 1} of $MAX_RESUMES)")
            run(appContext, photoPath) { ctx -> rerun(ctx, photo) }
        }
    }

    /**
     * Called between steps: records progress, and if AgentOS is not in front, waits until it is.
     */
    suspend fun checkpoint(appContext: Context, phase: Phase, linesDone: Int = 0, linesTotal: Int = 0) {
        val current = Status(phase, linesDone, linesTotal)
        _status.value = current
        if (isInFront()) return

        Log.i(TAG, "AgentOS left the screen at $current, pausing")
        _status.value = current.copy(phase = Phase.PAUSED)
        postPausedNotification(appContext)
        var pausedMs = 0L
        var released = false
        while (!isInFront()) {
            delay(FOREGROUND_POLL_MS)
            pausedMs += FOREGROUND_POLL_MS
            if (!released && pausedMs >= RELEASE_AFTER_PAUSE_MS) {
                Qwen2VlEngine.release()
                released = true
            }
        }
        Log.i(TAG, "AgentOS back in front after ${pausedMs}ms, resuming${if (released) " (reloading the model)" else ""}")
        cancelNotification(appContext)
        _status.value = current
    }

    // IMPORTANCE_FOREGROUND only while an activity of ours is visible and the screen is on; locked
    // (TOP_SLEEPING), behind another app, or only a foreground service running all report higher.
    private fun isInFront(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun postPausedNotification(appContext: Context) {
        val manager = NotificationManagerCompat.from(appContext)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel(NOTIFICATION_CHANNEL_ID, "Prescription reading", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)?.let {
            PendingIntent.getActivity(appContext, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val notification = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setContentTitle("Prescription reading paused")
            .setContentText("Open AgentOS to finish reading your prescription.")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "could not post the paused notification", e)
        }
    }

    private fun cancelNotification(appContext: Context) {
        NotificationManagerCompat.from(appContext).cancel(NOTIFICATION_ID)
    }

    /** Pending readings (photo path -> resume count) in SharedPreferences, as one JSON object. */
    private object PendingStore {
        @Synchronized
        fun all(appContext: Context): List<Pair<String, Int>> {
            val json = read(appContext)
            return json.keys().asSequence().map { it to json.getInt(it) }.toList()
        }

        @Synchronized
        fun add(appContext: Context, photoPath: String) {
            val json = read(appContext)
            if (!json.has(photoPath)) write(appContext, json.put(photoPath, 0))
        }

        @Synchronized
        fun setAttempts(appContext: Context, photoPath: String, attempts: Int) = write(appContext, read(appContext).put(photoPath, attempts))

        @Synchronized
        fun remove(appContext: Context, photoPath: String) {
            val json = read(appContext)
            json.remove(photoPath)
            write(appContext, json)
        }

        private fun read(appContext: Context): JSONObject =
            runCatching { JSONObject(prefs(appContext).getString(KEY_PENDING, "{}") ?: "{}") }.getOrDefault(JSONObject())

        // commit(), not apply(): the record must be on disk before the process can be killed.
        private fun write(appContext: Context, json: JSONObject) {
            prefs(appContext).edit().putString(KEY_PENDING, json.toString()).commit()
        }

        private fun prefs(appContext: Context) = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
}
