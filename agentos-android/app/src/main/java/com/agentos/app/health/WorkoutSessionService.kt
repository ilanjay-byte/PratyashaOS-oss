package com.agentos.app.health

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps an active [WorkoutSession] visible (ongoing notification with a running clock) and, when
 * a heart-rate monitor is remembered, streams it into the session. Foreground type "health"
 * (Android 14+: needs FOREGROUND_SERVICE_HEALTH + ACTIVITY_RECOGNITION). Steps/cadence don't
 * need this service — they come from the step-counter rows SensorFusionService persists.
 */
class WorkoutSessionService : Service() {
    companion object {
        private const val TAG = "WorkoutSessionService"
        private const val CHANNEL_ID = "agentos_workout"
        private const val NOTIFICATION_ID = 4210
        private const val RECONNECT_DELAY_MS = 10_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var hrJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = WorkoutSession.active(this) ?: run { stopSelf(); return START_NOT_STICKY }
        createChannel()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(session, null), type)
        startHeartRate(session)
        return START_STICKY
    }

    private fun startHeartRate(session: WorkoutSession.Active) {
        if (hrJob?.isActive == true) return
        val monitor = FitnessProfileStore.heartRateMonitor(this) ?: return
        val canConnect = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (!canConnect) return
        val client = HeartRateMonitorClient(applicationContext)
        hrJob = scope.launch {
            // Straps drop out (sweat, moving out of range); keep reconnecting for the whole session.
            while (WorkoutSession.active(applicationContext) != null) {
                runCatching {
                    client.stream(monitor.address).collect { m ->
                        WorkoutSession.onHeartRate(m)
                        notificationManager().notify(NOTIFICATION_ID, notification(session, m.bpm))
                    }
                }.onFailure { Log.w(TAG, "heart-rate stream ended", it) }
                delay(RECONNECT_DELAY_MS)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notificationManager() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun createChannel() {
        notificationManager().createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Workout recording", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun notification(session: WorkoutSession.Active, bpm: Int?): Notification {
        val what = session.type?.label ?: "workout"
        val text = buildString {
            append("Say \"stop my workout\" when you're done")
            bpm?.let { append(" · $it bpm") }
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            android.app.PendingIntent.getActivity(this, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Recording your $what")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setWhen(session.startMillis)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }
}
