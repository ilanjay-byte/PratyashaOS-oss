package com.agentos.app.ui.screen.cards

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts

/**
 * Shown at the top of the feed while a request is in flight — typed or spoken, from classifying
 * through every tool step — so a slow on-device classification never looks like nothing
 * happened. [step] is AgentFlowController's live progress ("Understanding your request…", then
 * each tool's description); [onCancel] stops the request.
 */
@Composable
fun ProcessingCard(request: String, step: String, onCancel: () -> Unit, liveText: String? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AgentColors.Accent.copy(alpha = 0.08f))
            .border(1.dp, AgentColors.Accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
    ) {
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().height(3.dp),
            color = AgentColors.Accent,
            trackColor = AgentColors.Accent.copy(alpha = 0.12f),
            strokeCap = StrokeCap.Butt,
        )
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), color = AgentColors.Accent, strokeWidth = 2.5.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("WORKING ON IT", color = AgentColors.Accent, fontFamily = AgentFonts.Mono, fontSize = 9.5.sp, letterSpacing = 1.5.sp)
                AnimatedContent(targetState = step.ifBlank { "Working on it…" }, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "step") { s ->
                    Text(s, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (request.isNotBlank()) {
                    Text("“$request”", color = AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
            TextButton(onClick = onCancel) { Text("Cancel", color = AgentColors.TextMuted) }
        }
        // Part B2: an answer appears sentence by sentence while the on-device model writes it.
        if (!liveText.isNullOrBlank()) {
            Text(
                liveText,
                color = AgentColors.TextPrimary,
                fontFamily = AgentFonts.Georgia,
                fontSize = 17.sp,
                modifier = Modifier.padding(start = 52.dp, end = 16.dp, bottom = 14.dp),
            )
        }
    }
}
