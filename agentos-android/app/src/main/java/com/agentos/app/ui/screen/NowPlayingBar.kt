package com.agentos.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.media.NowPlayingState
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts

/**
 * The real, on-screen control surface [com.agentos.app.media.NowPlayingRegistry] existed
 * without until now — pause/skip/stop were only reachable by typing/saying them again (found
 * during real use, not a hypothetical). Sits in the same bottom-aligned slot [SuggestionChips]
 * uses, taking precedence over it whenever audio is actually playing (see AgentOSScreen) —
 * video is excluded, [VideoPlayerOverlay] already owns that surface. Every button calls
 * straight into [com.agentos.app.media.NowPlayingRegistry] (via the lambdas AgentOSScreen
 * wires up), same "no extra ViewModel layer" simplicity [VideoPlayerOverlay]'s own close
 * button already uses for `pixabay.stop()`.
 */
@Composable
fun NowPlayingBar(
    state: NowPlayingState,
    onPlayPause: () -> Unit,
    onSkip: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        // bottom = 88.dp, not IntentBar's own vertical=22.dp — this bar sits in
        // SuggestionChips' slot, above IntentBar, not on top of it; matches
        // SuggestionChips' own "clear IntentBar's ~56dp+padding footprint" spacing exactly
        // (confirmed the two overlapped on real hardware before this fix).
        modifier
            .padding(start = 16.dp, end = 16.dp, bottom = 88.dp)
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xDB112240))
            .border(1.dp, AgentColors.Accent.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                state.title,
                color = AgentColors.TextPrimary,
                fontFamily = AgentFonts.Body,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Once ended (or errored), playback controls stop being meaningful (see
            // NowPlayingRegistry#markEndedIfActive/#markErroredIfActive) — say so plainly
            // instead of just hiding the buttons with no explanation. Distinct text for the
            // two: "Finished" is a graceful end, "Couldn't play" is a real failure (most
            // relevant to IPTV — a dead/geo-blocked live channel rarely reaches a graceful
            // end at all, see AGENTOS_FEATURE_BACKLOG.md).
            if (state.ended || state.errored || state.subtitle.isNotBlank()) {
                Text(
                    when {
                        state.errored -> "Couldn't play — stream error"
                        state.ended -> "Finished"
                        else -> state.subtitle
                    },
                    color = if (state.errored) AgentColors.Error else AgentColors.TextMuted,
                    fontFamily = AgentFonts.Body,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!state.ended && !state.errored) {
            PlayerIconButton(
                icon = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (state.isPlaying) "Pause" else "Resume",
                onClick = onPlayPause,
            )
            PlayerIconButton(icon = Icons.Filled.SkipNext, contentDescription = "Skip", onClick = onSkip)
        }
        PlayerIconButton(icon = Icons.Filled.Close, contentDescription = "Close", onClick = onStop)
    }
}

@Composable
private fun PlayerIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, contentDescription: String, onClick: () -> Unit) {
    Box(
        Modifier
            .padding(start = 4.dp)
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AgentColors.TextMuted.copy(alpha = 0.12f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = AgentColors.Accent, modifier = Modifier.size(18.dp))
    }
}
