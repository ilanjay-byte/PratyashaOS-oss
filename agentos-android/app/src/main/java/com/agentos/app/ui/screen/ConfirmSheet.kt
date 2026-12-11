package com.agentos.app.ui.screen

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts

private val sheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 44.dp, bottomEnd = 44.dp)

@Composable
fun ConfirmSheet(
    description: String,
    requiresAuth: Boolean,
    authing: Boolean,
    /** Something that can be undone: no high-risk warning, "Reversible: Yes". */
    plain: Boolean = false,
    onAllow: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.7f)
            .clip(sheetShape)
            .background(AgentColors.Surface)
            .border(1.dp, (if (plain) AgentColors.Accent else AgentColors.Warning).copy(alpha = 0.28f), sheetShape)
            .padding(horizontal = 24.dp, vertical = 14.dp)
            .padding(bottom = 12.dp)
    ) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .padding(bottom = 22.dp)
                .size(width = 40.dp, height = 4.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.White.copy(alpha = 0.18f))
        )

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!plain) Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = AgentColors.Warning, modifier = Modifier.size(15.dp))
            Text(
                if (plain) "PLEASE CONFIRM" else "HIGH-RISK ACTION",
                color = if (plain) AgentColors.Accent else AgentColors.Warning,
                fontFamily = AgentFonts.Mono,
                fontSize = 11.sp,
                letterSpacing = 1.76.sp,
            )
        }

        Text(
            "Confirm action",
            color = AgentColors.TextPrimary,
            fontFamily = AgentFonts.Georgia,
            fontSize = 26.sp,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            "AgentOS wants to:",
            color = AgentColors.TextMuted,
            fontFamily = AgentFonts.Body,
            fontSize = 14.5.sp,
            modifier = Modifier.padding(top = 6.dp),
        )

        // The message and details scroll; Confirm and Cancel stay pinned at the bottom. Found on the
        // F34 (2026-12-10): a summary sent by SMS made the text tall enough to push Cancel off-screen.
        Column(Modifier.weight(1f).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 18.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.03f))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                .padding(18.dp)
        ) {
            Text(
                text = description,
                color = AgentColors.TextPrimary,
                fontFamily = AgentFonts.Georgia,
                fontSize = 19.sp,
                lineHeight = 27.sp,
            )
        }

        Column(Modifier.padding(top = 16.dp)) {
            DetailRow(label = "FROM", value = "Your phone", showDivider = true)
            DetailRow(
                label = "REVERSIBLE", value = if (plain) "Yes" else "No",
                valueColor = if (plain) AgentColors.Accent else AgentColors.Warning, valueBold = true, showDivider = false,
            )
        }

        }

        if (authing) {
            AuthenticatingControl()
        } else {
            AllowControl(requiresAuth = requiresAuth, onAllow = onAllow, onCancel = onCancel)
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, valueColor: Color = AgentColors.TextPrimary, valueBold: Boolean = false, showDivider: Boolean) {
    val dividerColor = Color.White.copy(alpha = 0.07f)
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                if (showDivider) {
                    drawLine(
                        color = dividerColor,
                        start = Offset(0f, size.height),
                        end = Offset(size.width, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
            .padding(vertical = 12.dp, horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = AgentColors.TextMuted, fontFamily = AgentFonts.Mono, fontSize = 12.sp, letterSpacing = 0.72.sp)
        Text(
            value,
            color = valueColor,
            fontFamily = AgentFonts.Body,
            fontSize = 14.5.sp,
            fontWeight = if (valueBold) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun AllowControl(requiresAuth: Boolean, onAllow: () -> Unit, onCancel: () -> Unit) {
    Column {
        Button(
            onClick = onAllow,
            colors = ButtonDefaults.buttonColors(containerColor = AgentColors.AccentBright, contentColor = AgentColors.Background),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            if (requiresAuth) {
                Icon(Icons.Filled.Fingerprint, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.size(11.dp))
            }
            Text(
                if (requiresAuth) "Allow with fingerprint" else "Confirm",
                fontFamily = AgentFonts.Body,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        OutlinedButton(
            onClick = onCancel,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 12.dp),
        ) {
            Text("Cancel", color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 15.5.sp)
        }
    }
}

@Composable
private fun AuthenticatingControl() {
    val infinite = rememberInfiniteTransition(label = "fingerprint")
    val ring by infinite.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing)),
        label = "fpRing",
    )
    val glow by infinite.animateFloat(
        initialValue = 0.5f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "fpGlow",
    )
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(66.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(66.dp)
                    .graphicsLayer { val s = 0.8f + ring * 0.7f; scaleX = s; scaleY = s }
                    .clip(CircleShape)
                    .border(2.dp, AgentColors.AccentBright.copy(alpha = (0.6f * (1f - ring)).coerceIn(0f, 1f)), CircleShape)
            )
            Box(
                Modifier
                    .size(66.dp)
                    .clip(CircleShape)
                    .background(AgentColors.AccentBright.copy(alpha = 0.12f))
                    .border(2.dp, AgentColors.AccentBright, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Fingerprint,
                    contentDescription = null,
                    tint = AgentColors.AccentBright.copy(alpha = glow),
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        Text(
            "Authenticating…",
            color = AgentColors.TextMuted,
            fontFamily = AgentFonts.Body,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
}
