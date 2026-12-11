package com.agentos.app.telephony.incall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.telecom.Call
import android.telecom.InCallService
import android.util.Log
import androidx.core.app.NotificationCompat
import com.agentos.app.native.executors.ContactsLookup
import com.agentos.app.proactive.ContactContextBriefing
import com.agentos.app.telephony.CurrentRingingCall
import com.agentos.app.telephony.IncomingEvent
import com.agentos.app.telephony.IncomingEventBus
import com.agentos.app.telephony.MissedCallAutoResponder
import com.agentos.app.telephony.SpamListStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — the real `InCallService` implementation
 * `RoleManager.ROLE_DIALER` eligibility requires (see AndroidManifest.xml's own note on why
 * `IN_CALL_SERVICE_UI=true` is declared there). Phase 0 proved (real F34 hardware, 2026-09-15)
 * that Android/Samsung genuinely binds this service and delivers real `onCallAdded`/
 * `onCallRemoved`/`Call.Callback.onStateChanged` callbacks once the role is held, and that with
 * no UI launch at all, Samsung shows nothing of its own — confirming [CallActivity] (Phase 1)
 * is both necessary and unblocked.
 *
 * `onCallAdded` launches/updates [CallActivity] the same way
 * [com.agentos.app.alarm.AlarmRingingService.launchRingingActivity] does: a
 * `setFullScreenIntent(..., true)` notification *and* a redundant direct `startActivity`
 * (`AlarmRingingActivity`'s own kdoc already documents full-screen-intent delivery lag on some
 * OEMs). There is no `onStartCommand`/manual `startForegroundService()` the way
 * `AlarmRingingService` has — Telecom itself binds this service once AgentOS holds the role,
 * and `onCallAdded` (not a `Service` lifecycle method) is the first real signal "a call now
 * exists," so `startForeground()` is called from there instead, synchronously first, same
 * `ForegroundServiceDidNotStartInTimeException`-avoidance reasoning
 * [com.agentos.app.media.JamendoPlaybackService]/`AlarmRingingService` already document.
 */
class AgentOsInCallService : InCallService() {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        Log.i(
            TAG,
            "onCallAdded: number=${call.details?.handle?.schemeSpecificPart} " +
                "state=${stateName(call.state)} direction=${call.details?.callDirection}",
        )
        // Real hardware confirmed (2026-09-15/16) this fires for every real call once the role
        // is held — see this class's own kdoc.
        val callback = object : Call.Callback() {
            override fun onStateChanged(c: Call, state: Int) {
                Log.i(TAG, "onStateChanged: number=${c.details?.handle?.schemeSpecificPart} state=${stateName(state)}")
                InCallState.refresh(applicationContext)
                handleRingLifecycle(c, state)
            }
        }
        call.registerCallback(callback)
        InCallState.onCallAdded(applicationContext, call)
        handleRingLifecycle(call, call.state)
        // Must be synchronous and first — see JamendoPlaybackService's kdoc for the real
        // ForegroundServiceDidNotStartInTimeException this pattern avoids.
        startForeground(NOTIFICATION_ID, buildNotification())
        launchCallActivity()
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        Log.i(TAG, "onCallRemoved: number=${call.details?.handle?.schemeSpecificPart}")
        InCallState.onCallRemoved(applicationContext, call)
        if (InCallState.isEmpty()) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
        }
    }

    /**
     * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — the authoritative source for
     * [CurrentRingingCall]/[IncomingEventBus]/[MissedCallAutoResponder] once the Dialer role is
     * held, replacing [com.agentos.app.telephony.IncomingCallListener]'s equivalent
     * `PhoneStateListener`-based logic (see that class's own gating). Keyed off
     * [CurrentRingingCall]'s existing shared fields — same data model, just written from a
     * different, richer real source — so every existing reader (`resolve_ringing_number`,
     * `decline_call_with_message`) keeps working unmodified regardless of which source produced
     * the event.
     */
    private fun handleRingLifecycle(call: Call, state: Int) {
        val number = call.details?.handle?.schemeSpecificPart ?: return
        val isIncoming = call.details?.callDirection == Call.Details.DIRECTION_INCOMING
        when (state) {
            Call.STATE_RINGING -> {
                if (!isIncoming) return
                CurrentRingingCall.number = number
                CurrentRingingCall.agentHandledThisRing = false
                scope.launch {
                    val name = runCatching { ContactsLookup.queryByNumber(applicationContext, number) }.getOrNull() ?: number
                    val isSpam = runCatching { SpamListStore.isBlocked(applicationContext, number) }.getOrDefault(false)
                    val displayName = if (isSpam) "⚠ Possible spam: $name" else name
                    Log.i(TAG, "Incoming call from $displayName ($number)")
                    IncomingEventBus.emit(IncomingEvent.Call(displayName, number))
                    if (!isSpam) ContactContextBriefing.onIncomingCall(applicationContext, name, number)
                }
            }
            Call.STATE_ACTIVE -> {
                if (CurrentRingingCall.number == number) CurrentRingingCall.number = null
            }
            Call.STATE_DISCONNECTED -> {
                val wasRinging = CurrentRingingCall.number == number
                val handledByAgent = CurrentRingingCall.agentHandledThisRing
                if (CurrentRingingCall.number == number) CurrentRingingCall.number = null
                // Same "a tracked ring that ended without AgentOS's own reject_call/answer_call
                // having acted on it is a genuine miss" reasoning IncomingCallListener's own kdoc
                // documents — see MissedCallAutoResponder/CurrentRingingCall for why an explicit
                // reject_call is deliberately excluded here.
                if (isIncoming && wasRinging && !handledByAgent) {
                    MissedCallAutoResponder.onMissedCall(applicationContext, number)
                }
            }
        }
    }

    private fun buildNotification(): Notification {
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, CallActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AgentOS")
            .setContentText("Call in progress")
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            // true (not `setContentIntent`) is what actually elevates this to a full-screen
            // heads-up presentation over the lock screen — see launchCallActivity's kdoc for
            // why this is backed up with a redundant direct launch too.
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setOngoing(true)
            .build()
    }

    /** Directly starts [CallActivity] in addition to the full-screen-intent notification above
     *  — full-screen-intent delivery can lag on some OEMs when the app isn't backgrounded, same
     *  reasoning [com.agentos.app.alarm.AlarmRingingService.launchRingingActivity] documents for
     *  itself. `singleTask` means a second real call (call waiting) reaches the already-showing
     *  [CallActivity] via `onNewIntent`, not a stacked second instance. */
    private fun launchCallActivity() {
        startActivity(Intent(this, CallActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL_ID, "AgentOS calls", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    private fun stateName(state: Int): String = when (state) {
        Call.STATE_NEW -> "NEW"
        Call.STATE_RINGING -> "RINGING"
        Call.STATE_DIALING -> "DIALING"
        Call.STATE_ACTIVE -> "ACTIVE"
        Call.STATE_HOLDING -> "HOLDING"
        Call.STATE_DISCONNECTED -> "DISCONNECTED"
        Call.STATE_CONNECTING -> "CONNECTING"
        Call.STATE_DISCONNECTING -> "DISCONNECTING"
        Call.STATE_SELECT_PHONE_ACCOUNT -> "SELECT_PHONE_ACCOUNT"
        else -> "UNKNOWN($state)"
    }

    companion object {
        private const val TAG = "AgentOsInCallService"
        private const val CHANNEL_ID = "agentos_in_call"
        private const val NOTIFICATION_ID = 831
    }
}
