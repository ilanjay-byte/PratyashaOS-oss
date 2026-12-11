package com.agentos.app.telephony.incall

import android.content.Context
import android.media.AudioManager
import android.telecom.Call
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.telephony.IncomingEvent
import com.agentos.app.telephony.IncomingEventBus
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Same default TaskGraphBuilder's own decline_call_with_message case falls back to when no
// spoken message was given — kept identical so the quick-reply button and the voice command
// produce the same real text, not two different defaults.
private const val DEFAULT_DECLINE_MESSAGE = "Can't talk right now, I'll call you back."

/**
 * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — full ringing/active-call UI. Mute/speakerphone
 * (Phase 2) read and write the real [AudioManager] state directly (same "control the real
 * stream, not a specific role" reasoning [MuteCallExecutor]/[SpeakerphoneOnExecutor] already
 * document for themselves — there's no richer per-[Call] concept to route through instead, so
 * these don't need [CallControlActions]). Hold/DTMF/merge (Phase 3) do route through
 * [CallControlActions] — the same object the corresponding executors call, so a tap and a voice
 * command reach identical real behavior.
 */
@Composable
fun CallScreen() {
    val snapshot by InCallState.snapshot.collectAsState()
    val secondarySnapshot by InCallState.secondarySnapshot.collectAsState()
    val appContext = LocalContext.current
    val scope = rememberCoroutineScope()

    Box(
        Modifier.fillMaxSize().background(AgentColors.Background),
        contentAlignment = Alignment.Center,
    ) {
        val call = snapshot
        if (call == null) {
            Text("Call ended", color = AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 16.sp)
            return@Box
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                call.name ?: call.number,
                color = AgentColors.TextPrimary,
                fontFamily = AgentFonts.Georgia,
                fontSize = 32.sp,
                fontWeight = FontWeight.Normal,
            )
            if (call.name != null) {
                Text(call.number, color = AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 16.sp)
            }
            if (call.state == Call.STATE_ACTIVE && call.connectTimeMillis > 0) {
                ElapsedTime(call.connectTimeMillis)
            } else {
                Text(
                    stateLabel(call.state, call.isOutgoing),
                    color = AgentColors.Accent,
                    fontFamily = AgentFonts.Mono,
                    fontSize = 13.sp,
                    letterSpacing = 1.5.sp,
                )
            }

            when (call.state) {
                Call.STATE_RINGING -> RingingControls(
                    onAccept = { InCallState.primaryCall?.answer(0) },
                    onDecline = { InCallState.primaryCall?.reject(false, null) },
                    onDeclineWithMessage = {
                        InCallState.primaryCall?.reject(false, null)
                        IncomingEventBus.emit(IncomingEvent.DeclineCallWithMessageRequested(DEFAULT_DECLINE_MESSAGE))
                    },
                )
                else -> ActiveControls(
                    appContext = appContext,
                    scope = scope,
                    isHeld = call.state == Call.STATE_HOLDING,
                    hasSecondaryCall = secondarySnapshot != null,
                    onEnd = { InCallState.primaryCall?.disconnect() },
                    onHoldToggle = {
                        if (call.state == Call.STATE_HOLDING) CallControlActions.resumeCall() else CallControlActions.holdCall()
                    },
                    onMerge = { CallControlActions.mergeCalls() },
                )
            }
        }
    }
}

@Composable
private fun ElapsedTime(connectTimeMillis: Long) {
    var elapsedSeconds by remember(connectTimeMillis) {
        mutableLongStateOf((System.currentTimeMillis() - connectTimeMillis) / 1000)
    }
    LaunchedEffect(connectTimeMillis) {
        while (true) {
            elapsedSeconds = (System.currentTimeMillis() - connectTimeMillis) / 1000
            delay(1000)
        }
    }
    val minutes = elapsedSeconds / 60
    val seconds = elapsedSeconds % 60
    Text(
        "%d:%02d".format(minutes, seconds),
        color = AgentColors.Accent,
        fontFamily = AgentFonts.Mono,
        fontSize = 13.sp,
        letterSpacing = 1.5.sp,
    )
}

@Composable
private fun RingingControls(onAccept: () -> Unit, onDecline: () -> Unit, onDeclineWithMessage: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = onDecline,
                modifier = Modifier.fillMaxWidth().height(56.dp).weight(1f),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AgentColors.Error),
            ) {
                Text("Decline", fontFamily = AgentFonts.Body, fontSize = 17.sp)
            }
            Button(
                onClick = onAccept,
                modifier = Modifier.fillMaxWidth().height(56.dp).weight(1f),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AgentColors.Accent, contentColor = AgentColors.Background),
            ) {
                Text("Accept", fontFamily = AgentFonts.Body, fontSize = 17.sp)
            }
        }
        OutlinedButton(
            onClick = onDeclineWithMessage,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text("Decline with message", color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 15.sp)
        }
    }
}

@Composable
private fun ActiveControls(
    appContext: Context,
    scope: CoroutineScope,
    isHeld: Boolean,
    hasSecondaryCall: Boolean,
    onEnd: () -> Unit,
    onHoldToggle: () -> Unit,
    onMerge: () -> Unit,
) {
    val audioManager = remember { appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var muted by remember { mutableStateOf(audioManager.isMicrophoneMute) }
    var speakerOn by remember { mutableStateOf(audioManager.isSpeakerphoneOn) }
    var showKeypad by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ToggleControl(
                label = if (muted) "Unmute" else "Mute",
                active = muted,
                modifier = Modifier.weight(1f),
                onClick = {
                    muted = !muted
                    audioManager.isMicrophoneMute = muted
                },
            )
            ToggleControl(
                label = "Speaker",
                active = speakerOn,
                modifier = Modifier.weight(1f),
                onClick = {
                    speakerOn = !speakerOn
                    audioManager.isSpeakerphoneOn = speakerOn
                },
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ToggleControl(
                label = if (isHeld) "Resume" else "Hold",
                active = isHeld,
                modifier = Modifier.weight(1f),
                onClick = onHoldToggle,
            )
            ToggleControl(
                label = "Keypad",
                active = showKeypad,
                modifier = Modifier.weight(1f),
                onClick = { showKeypad = !showKeypad },
            )
        }
        if (hasSecondaryCall) {
            OutlinedButton(
                onClick = onMerge,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("Merge calls", color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 15.sp)
            }
        }
        if (showKeypad) {
            DtmfKeypad(onDigit = { digit -> scope.launch { CallControlActions.sendDtmf(digit.toString()) } })
        }
        Button(
            onClick = onEnd,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AgentColors.Error, contentColor = AgentColors.Background),
        ) {
            Text("End Call", fontFamily = AgentFonts.Body, fontSize = 17.sp)
        }
    }
}

/** AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 3 — a compact in-call DTMF pad, distinct
 *  from [com.agentos.app.ui.screen.DialPadScreen] (that one dials a new number before any call
 *  exists; this one sends real tones on the call already in progress). Each tap sends exactly
 *  one digit via [CallControlActions.sendDtmf] — real IVR navigation is inherently one tap at a
 *  time, unlike the dial pad's own type-then-call flow. */
@Composable
private fun DtmfKeypad(onDigit: (Char) -> Unit) {
    val rows = listOf(
        listOf('1', '2', '3'),
        listOf('4', '5', '6'),
        listOf('7', '8', '9'),
        listOf('*', '0', '#'),
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { digit ->
                    Box(
                        Modifier
                            .weight(1f).aspectRatio(1.6f)
                            .background(AgentColors.Surface, RoundedCornerShape(12.dp))
                            .clickable { onDigit(digit) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(digit.toString(), color = AgentColors.TextPrimary, fontFamily = AgentFonts.Georgia, fontSize = 20.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleControl(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (active) {
        Button(
            onClick = onClick,
            modifier = modifier.height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AgentColors.Accent, contentColor = AgentColors.Background),
        ) {
            Text(label, fontFamily = AgentFonts.Body, fontSize = 15.sp)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier.height(48.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(label, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 15.sp)
        }
    }
}

private fun stateLabel(state: Int, isOutgoing: Boolean): String = when (state) {
    Call.STATE_RINGING -> "INCOMING CALL"
    Call.STATE_DIALING, Call.STATE_CONNECTING -> "CALLING"
    Call.STATE_ACTIVE -> "ACTIVE"
    Call.STATE_HOLDING -> "ON HOLD"
    Call.STATE_DISCONNECTING -> "ENDING"
    Call.STATE_DISCONNECTED -> "CALL ENDED"
    else -> if (isOutgoing) "CALLING" else "CALL"
}
