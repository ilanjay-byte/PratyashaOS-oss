package com.agentos.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts

/**
 * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — the real dial-pad component
 * `RoleManager.ROLE_DIALER` eligibility requires (`ACTION_DIAL`, see AndroidManifest.xml's own
 * note). A new `AnimatedVisibility` overlay inside [AgentOSScreen], same shape
 * `VideoPlayerOverlay`/`PhotoViewerScreen`/`CameraViewfinderScreen` already use — not a
 * dedicated Activity: unlike [com.agentos.app.telephony.incall.CallActivity], a dial pad never
 * needs lock-screen visibility, so there's no platform reason to break this app's
 * single-Activity architecture for it.
 */
@Composable
fun DialPadScreen(initialNumber: String = "", onCall: (String) -> Unit, onClose: () -> Unit) {
    var number by remember(initialNumber) { mutableStateOf(initialNumber) }

    Box(Modifier.fillMaxSize().background(AgentColors.Background)) {
        IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopStart).padding(16.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Close", tint = AgentColors.TextMuted)
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 72.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                number.ifEmpty { " " },
                color = AgentColors.TextPrimary,
                fontFamily = AgentFonts.Georgia,
                fontSize = 34.sp,
            )

            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("*", "0", "#"),
                )
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEach { digit ->
                            DialPadKey(digit) { number += digit }
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.height(56.dp)) // left spacer, keeps Call centered
                Button(
                    onClick = { if (number.isNotBlank()) onCall(number) },
                    modifier = Modifier.height(56.dp).aspectRatio(1f),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = AgentColors.Accent, contentColor = AgentColors.Background),
                    enabled = number.isNotBlank(),
                ) {
                    Icon(Icons.Filled.Call, contentDescription = "Call")
                }
                IconButton(
                    onClick = { if (number.isNotEmpty()) number = number.dropLast(1) },
                    modifier = Modifier.height(56.dp),
                ) {
                    Icon(Icons.Filled.Backspace, contentDescription = "Backspace", tint = AgentColors.TextMuted)
                }
            }
        }
    }
}

@Composable
private fun DialPadKey(digit: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(72.dp).aspectRatio(1f)
            .background(AgentColors.Surface, RoundedCornerShape(36.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(digit, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Georgia, fontSize = 26.sp)
    }
}
