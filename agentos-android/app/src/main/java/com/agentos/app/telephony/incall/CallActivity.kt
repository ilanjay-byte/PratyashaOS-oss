package com.agentos.app.telephony.incall

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.agentos.app.ui.theme.AgentOSTheme

/**
 * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — the real incoming/ongoing-call UI
 * `RoleManager.ROLE_DIALER` eligibility requires (see AndroidManifest.xml's own note); Phase 1
 * of the plan. Mirrors [com.agentos.app.alarm.AlarmRingingActivity]'s exact lock-screen template
 * — same `setShowWhenLocked`/`setTurnScreenOn` mechanism, same `singleTask`/`excludeFromRecents`
 * manifest shape — since a real incoming call is the same class of "must interrupt the lock
 * screen for a real-time event" problem an alarm already solves in this app.
 *
 * Unlike `AlarmRingingActivity` (which reads its state from Intent extras because
 * `AlarmScheduler` has no live in-memory registry), this Activity reads all its state from
 * [InCallState]'s `StateFlow` — [AgentOsInCallService]'s bound [android.telecom.Call] objects
 * are themselves the live registry, so a second call arriving while this screen is already up
 * (call waiting) just needs [onNewIntent] to exist (so a second launch reaches this instance
 * rather than stacking a new one) with no extras to re-read.
 */
class CallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreenAndWake()

        // Real hardware gap AlarmRingingService.onDestroy's kdoc already documents for the
        // alarm case applies here too: if the call ends through anything other than this
        // screen's own buttons (the other party hanging up, most commonly), this screen needs
        // a callback to close itself rather than sitting there showing a stale UI.
        InCallState.setOnCallEndedListener { finish() }

        setContent {
            AgentOSTheme {
                CallScreen()
            }
        }
    }

    private fun showOverLockScreenAndWake() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onDestroy() {
        InCallState.setOnCallEndedListener(null)
        super.onDestroy()
    }

    // android:launchMode="singleTask" guarantees at most one CallActivity instance is ever
    // alive — a second real call arriving (call waiting) or a re-launch from
    // AgentOsInCallService reaches here, not a fresh onCreate. No extras to read: InCallState's
    // own StateFlow is what CallScreen recomposes from.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}
