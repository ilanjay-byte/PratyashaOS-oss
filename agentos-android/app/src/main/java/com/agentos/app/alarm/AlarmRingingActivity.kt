package com.agentos.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.app.ui.theme.AgentOSTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The real, on-screen "Alarm UI" the product ask was missing entirely — until this, an AgentOS
 * alarm had no dismiss/snooze surface at all (see AGENTOS_FEATURE_BACKLOG.md 2026-08-24).
 * [setShowWhenLocked]/[setTurnScreenOn] (API 27+; API 26 falls back to the deprecated window
 * flags below) show this directly over the lock screen and wake the display, the same real
 * mechanism every stock alarm-clock app uses — no special permission needed beyond
 * `USE_FULL_SCREEN_INTENT` (declared in the manifest; if a user has revoked it in Settings on
 * API 34+, the notification degrades to a normal heads-up instead of launching this directly,
 * a graceful platform-level fallback, not a crash).
 *
 * Stays up until [AlarmRingingService.dismiss]/[snooze] is actually called — by the Dismiss/
 * Snooze buttons, or by [screenOffReceiver] below, which is the real, honest answer to "can
 * AgentOS make the power button silence the alarm": Android gives no app, Device Owner
 * included, a way to intercept the physical power key directly, so this instead treats a
 * power-button-triggered ACTION_SCREEN_OFF while this screen is showing as a proxy signal —
 * the same technique AOSP's own alarm UI uses. Registered for this Activity's whole lifetime
 * (onCreate/onDestroy, not onResume/onPause) so it can't race a transient pause.
 */
class AlarmRingingActivity : ComponentActivity() {
    private var requestCode: Int = -1

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // Treated as "snooze", not a silent full dismiss — this signal can't distinguish
            // a deliberate power-button press from someone else turning the screen off, so
            // the safer default is to ring again shortly rather than risk silently losing the
            // alarm entirely.
            AlarmRingingService.snooze()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreenAndWake()

        requestCode = intent.getIntExtra(EXTRA_REQUEST_CODE, -1)
        val label = intent.getStringExtra(EXTRA_LABEL) ?: "AgentOS alarm"
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        // Closes this screen for real when the alarm is stopped through anything other than
        // its own Dismiss/Snooze buttons below (a voice/text "cancel the alarm", most notably)
        // — real hardware gap found 2026-08-24, see AlarmRingingService.onDestroy's kdoc.
        // finish() here is safe to call even when THIS screen's own button already triggered
        // it — a harmless no-op on an already-finishing Activity.
        AlarmRingingService.setOnStoppedListener { finish() }

        setContent {
            AgentOSTheme {
                AlarmRingingScreen(
                    label = label,
                    onDismiss = {
                        AlarmRingingService.dismiss()
                        finish()
                    },
                    onSnooze = {
                        AlarmRingingService.snooze()
                        finish()
                    },
                )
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
        runCatching { unregisterReceiver(screenOffReceiver) }
        // Safe to unconditionally clear (not identity-checked like NowPlayingRegistry's
        // control slot) — android:launchMode="singleTask" guarantees at most one
        // AlarmRingingActivity instance is ever alive, so there's no other, newer registration
        // this could clobber.
        AlarmRingingService.setOnStoppedListener(null)
        super.onDestroy()
    }

    // A new alarm ringing while this screen is already up (rare, but real if two alarms fire
    // close together) replaces the extras rather than stacking a second instance — this
    // Activity is launched with FLAG_ACTIVITY_NEW_TASK but no multi-instance intent, so a
    // second launch reaches the existing one here, not a fresh onCreate.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestCode = intent.getIntExtra(EXTRA_REQUEST_CODE, -1)
    }

    companion object {
        const val EXTRA_REQUEST_CODE = "request_code"
        const val EXTRA_LABEL = "label"
    }
}

@Composable
private fun AlarmRingingScreen(label: String, onDismiss: () -> Unit, onSnooze: () -> Unit) {
    val timeLabel = remember { SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()) }
    Box(
        Modifier.fillMaxSize().background(AgentColors.Background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Icon(Icons.Filled.Alarm, contentDescription = null, tint = AgentColors.Accent, modifier = Modifier.height(56.dp))
            Text(timeLabel, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Georgia, fontSize = 44.sp, fontWeight = FontWeight.Normal)
            Text(label, color = AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 16.sp)

            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AgentColors.Accent, contentColor = AgentColors.Background),
                ) {
                    Text("Dismiss", fontFamily = AgentFonts.Body, fontSize = 17.sp)
                }
                OutlinedButton(
                    onClick = onSnooze,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Filled.Snooze, contentDescription = null, tint = AgentColors.TextPrimary, modifier = Modifier.height(18.dp))
                    Text(
                        "  Snooze (${AlarmRingingService.DEFAULT_SNOOZE_MINUTES} min)",
                        color = AgentColors.TextPrimary,
                        fontFamily = AgentFonts.Body,
                        fontSize = 17.sp,
                    )
                }
            }
        }
    }
}
