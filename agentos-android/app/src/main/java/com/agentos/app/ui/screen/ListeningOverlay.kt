package com.agentos.app.ui.screen

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.core.AgentUiState

@Composable
fun ListeningOverlay(uiState: AgentUiState, onCancel: () -> Unit, onFinishListening: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF0E1B2E), AgentColors.Background),
                )
            )
            // Opaque-looking isn't opaque-to-touch by default in Compose — without this,
            // taps land on whatever's beneath (e.g. IntentBar's mic button), which can
            // re-enter AudioCapture.start() while already recording. See AudioCapture.kt.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .padding(start = 24.dp, end = 24.dp, top = 26.dp, bottom = 22.dp)
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = AgentColors.TextMuted, modifier = Modifier.size(15.dp))
                }
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                StatusRow(uiState)
                Spacer(Modifier.height(34.dp))
                Waveform()
                Spacer(Modifier.height(34.dp))
                Transcript(uiState.transcript)
                Text(
                    "On-device · Whisper Tiny · <200ms",
                    color = AgentColors.TextMuted,
                    fontFamily = AgentFonts.Mono,
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(top = 18.dp),
                )
            }

            if (uiState.thinking) {
                ThinkingControl(uiState.processingLabel)
            } else {
                MicControl(onFinishListening)
            }
        }
    }
}

@Composable
private fun StatusRow(uiState: AgentUiState) {
    val infinite = rememberInfiniteTransition(label = "statusDot")
    val dotAlpha by infinite.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "dotAlpha",
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(AgentColors.Accent.copy(alpha = dotAlpha)))
        Text(
            uiState.statusLabel,
            color = AgentColors.Accent,
            fontFamily = AgentFonts.Mono,
            fontSize = 12.sp,
            letterSpacing = 2.16.sp,
        )
    }
}

@Composable
private fun Waveform() {
    val infinite = rememberInfiniteTransition(label = "waveform")
    val t by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "wavePhase",
    )
    Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(32) { i ->
            val phase = t * (0.65f + (i % 6) * 0.11f) * 6.28318f + i * 0.4f
            val raw = (kotlin.math.sin(phase.toDouble()).toFloat() + 1f) / 2f
            val scale = 0.22f + raw * 0.78f
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .graphicsLayer { scaleY = scale }
                    .clip(RoundedCornerShape(2.dp))
                    .background(AgentColors.Accent.copy(alpha = 0.85f))
            )
        }
    }
}

@Composable
private fun Transcript(transcript: String) {
    val infinite = rememberInfiniteTransition(label = "caret")
    val caretAlpha by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = 1000
                1f at 0
                1f at 490
                0f at 500
                0f at 990
            }
        ),
        label = "caretAlpha",
    )
    val annotated = buildAnnotatedString {
        append(transcript)
        appendInlineContent("caret", "|")
    }
    Text(
        text = annotated,
        color = AgentColors.TextPrimary,
        fontFamily = AgentFonts.Georgia,
        fontSize = 27.sp,
        lineHeight = 35.sp,
        modifier = Modifier.fillMaxWidth().height(72.dp),
        inlineContent = mapOf(
            "caret" to InlineTextContent(
                Placeholder(width = 4.sp, height = 27.sp, placeholderVerticalAlign = PlaceholderVerticalAlign.Center)
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(start = 2.dp)
                        .background(AgentColors.Accent.copy(alpha = caretAlpha))
                )
            }
        ),
    )
}

@Composable
private fun MicControl(onStop: () -> Unit) {
    val infinite = rememberInfiniteTransition(label = "mic")
    val pulse by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(1000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "micPulse",
    )
    val ring1 by infinite.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing)),
        label = "ring1",
    )
    val ring2 by infinite.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), initialStartOffset = StartOffset(1000)),
        label = "ring2",
    )

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
            PulseRing(ring1)
            PulseRing(ring2)
            IconButton(
                onClick = onStop,
                modifier = Modifier
                    .size(76.dp)
                    .graphicsLayer { scaleX = pulse; scaleY = pulse }
                    .clip(CircleShape)
                    .background(AgentColors.Accent),
            ) {
                Icon(Icons.Filled.Mic, contentDescription = "Stop", tint = AgentColors.Background, modifier = Modifier.size(26.dp))
            }
        }
        Text(
            "Tap to stop",
            color = AgentColors.TextMuted,
            fontFamily = AgentFonts.Body,
            fontSize = 13.5.sp,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
}

@Composable
private fun PulseRing(progress: Float) {
    val scale = 0.7f + progress * 1.4f
    val alpha = (1f - progress).coerceIn(0f, 1f) * 0.7f
    Box(
        Modifier
            .size(76.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .border(2.dp, AgentColors.Accent.copy(alpha = alpha), CircleShape)
    )
}

@Composable
private fun ThinkingControl(label: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(
            color = AgentColors.Accent,
            trackColor = AgentColors.Accent.copy(alpha = 0.2f),
            strokeWidth = 3.dp,
            modifier = Modifier.size(52.dp),
        )
        Text(
            label,
            color = AgentColors.TextMuted,
            fontFamily = AgentFonts.Body,
            fontSize = 13.5.sp,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
}
