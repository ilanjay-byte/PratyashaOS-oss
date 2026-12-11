package com.agentos.app.ui.screen.cards

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.ui.screen.PhotoThumbnailRow
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.core.model.Domain
import com.agentos.core.model.SynthesizedResult

/** A brief teal ring that pulses out and fades on first composition — mirrors the prototype's `freshGlow`. */
@Composable
private fun rememberFreshGlowAlpha(): Float {
    var target by remember { mutableStateOf(0.55f) }
    val alpha by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 1400, easing = LinearEasing),
        label = "freshGlow",
    )
    LaunchedEffect(Unit) { target = 0f }
    return alpha
}

/** Shared domain -> icon mapping, reused by [com.agentos.app.ui.screen.SuggestionChips] so a
 *  capability's chip and its eventual result card show the same icon. */
fun iconFor(domain: Domain): ImageVector = when (domain) {
    Domain.TELEPHONY -> Icons.Filled.Call
    Domain.MESSAGING -> Icons.Filled.Message
    Domain.CLOCK -> Icons.Filled.Alarm
    Domain.CONTACTS -> Icons.Filled.Contacts
    Domain.CALENDAR -> Icons.Filled.Event
    Domain.LOCATION -> Icons.Filled.LocationOn
    Domain.NOTIFICATIONS -> Icons.Filled.Notifications
    Domain.CAMERA -> Icons.Filled.CameraAlt
    Domain.MEDIA -> Icons.Filled.MusicNote
    Domain.MEMORY -> Icons.Filled.History
    Domain.FITNESS -> Icons.Filled.DirectionsWalk
    Domain.DEVICE -> Icons.Filled.PhoneAndroid
    Domain.CONNECTIVITY -> Icons.Filled.Bluetooth
    Domain.WEB -> Icons.Filled.Language
    Domain.ASSISTANT -> Icons.Filled.AutoAwesome
    Domain.UNKNOWN -> Icons.Filled.Settings
}

/** Renders the result of any completed task graph — one card shape across all six domains.
 *  [onOpenPhoto] fires with (result.imagePaths, tapped index) — only ever non-empty for
 *  view_photos results; every other domain's card just never calls it. [onClearNotifications]
 *  is the real tray's own "Clear all" action (see ClearNotificationsExecutor) — only rendered
 *  when [result] is a NOTIFICATIONS-domain result reporting a real non-zero count, so it never
 *  shows for a query that already found nothing (or right after a clear already ran). */
@Composable
fun GenericResultCard(
    result: SynthesizedResult,
    onDismiss: () -> Unit,
    onOpenPhoto: (List<String>, Int) -> Unit = { _, _ -> },
    onClearNotifications: () -> Unit = {},
) {
    val glow = rememberFreshGlowAlpha()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AgentColors.Accent.copy(alpha = 0.11f))
            .border(1.dp, AgentColors.Accent.copy(alpha = 0.4f + glow * 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(AgentColors.AccentBright),
            contentAlignment = Alignment.Center,
        ) {
            Icon(iconFor(result.domain), contentDescription = null, tint = AgentColors.Background, modifier = Modifier.size(18.dp))
        }

        Column(Modifier.weight(1f)) {
            Text(
                "JUST NOW",
                color = AgentColors.Accent,
                fontFamily = AgentFonts.Mono,
                fontSize = 9.5.sp,
                letterSpacing = 1.5.sp,
            )
            Text(result.title, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Georgia, fontSize = 17.sp, modifier = Modifier.padding(top = 2.dp))
            if (result.subtitle.isNotEmpty()) {
                Text(result.subtitle, color = AgentColors.TextMuted, fontFamily = AgentFonts.Mono, fontSize = 11.5.sp, modifier = Modifier.padding(top = 1.dp))
            }
            if (result.imagePaths.isNotEmpty()) {
                PhotoThumbnailRow(result.imagePaths) { index -> onOpenPhoto(result.imagePaths, index) }
            }
            if (result.domain == Domain.NOTIFICATIONS && result.count > 0) {
                Text(
                    "Clear all",
                    color = AgentColors.Accent,
                    fontFamily = AgentFonts.Mono,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clickable(onClick = onClearNotifications),
                )
            }
        }

        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = AgentColors.TextMuted, modifier = Modifier.size(13.dp))
        }
    }
}

/**
 * message_log_query(filter="unread") gets its own card, not the generic one-line
 * [GenericResultCard]: the whole point of the ask ("I don't see the option to read the actual
 * messages") is seeing each real sender/body, not a collapsed "$count unread message(s)"
 * summary — see [SynthesizedResult.messageEntries] / MessageLogQueryExecutor. [onClearAll]
 * calls mark_messages_read (see MarkMessagesReadExecutor) — real content://sms READ=1 update
 * where possible, always a local "seen" record either way, so a repeat query stops listing
 * these even if the real write was denied (AgentOS isn't the default SMS app).
 */
@Composable
fun MessageListCard(result: SynthesizedResult, onDismiss: () -> Unit, onClearAll: () -> Unit) {
    val glow = rememberFreshGlowAlpha()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AgentColors.Accent.copy(alpha = 0.11f))
            .border(1.dp, AgentColors.Accent.copy(alpha = 0.4f + glow * 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(AgentColors.AccentBright),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Message, contentDescription = null, tint = AgentColors.Background, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "JUST NOW",
                    color = AgentColors.Accent,
                    fontFamily = AgentFonts.Mono,
                    fontSize = 9.5.sp,
                    letterSpacing = 1.5.sp,
                )
                Text(
                    result.title,
                    color = AgentColors.TextPrimary,
                    fontFamily = AgentFonts.Georgia,
                    fontSize = 17.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = AgentColors.TextMuted, modifier = Modifier.size(13.dp))
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            result.messageEntries.forEach { entry ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(AgentColors.Surface)
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                ) {
                    Text(entry.name, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 13.sp)
                    Text(
                        entry.body,
                        color = AgentColors.TextMuted,
                        fontFamily = AgentFonts.Body,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        Text(
            "Clear all",
            color = AgentColors.Accent,
            fontFamily = AgentFonts.Mono,
            fontSize = 11.5.sp,
            modifier = Modifier.clickable(onClick = onClearAll),
        )
    }
}

/**
 * Renders a non-blocking sensor-context notice (e.g. a silent tool that ran anyway under
 * low battery) — same shape as [GenericResultCard]/[ErrorCard], purely informational, no
 * action button since there's nothing to undo.
 */
@Composable
fun NoticeCard(message: String, onDismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AgentColors.AccentBright.copy(alpha = 0.09f))
            .border(1.dp, AgentColors.AccentBright.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(AgentColors.AccentBright),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Notifications, contentDescription = null, tint = AgentColors.Background, modifier = Modifier.size(18.dp))
        }

        Column(Modifier.weight(1f)) {
            Text(
                "HEADS UP",
                color = AgentColors.Accent,
                fontFamily = AgentFonts.Mono,
                fontSize = 9.5.sp,
                letterSpacing = 1.5.sp,
            )
            Text(message, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Georgia, fontSize = 17.sp, modifier = Modifier.padding(top = 2.dp))
        }

        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = AgentColors.TextMuted, modifier = Modifier.size(13.dp))
        }
    }
}

/** Renders a request that failed or couldn't be understood — same shape as [GenericResultCard], error-tinted. */
@Composable
fun ErrorCard(
    message: String,
    onDismiss: () -> Unit,
    /** IntentRecovery's closest real actions; runnable ones are tappable chips. */
    suggestions: List<com.agentos.core.classify.RecoverySuggestion> = emptyList(),
    onSuggestion: (String) -> Unit = {},
) {
  Column(
      Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(AgentColors.Error.copy(alpha = 0.11f))
          .border(1.dp, AgentColors.Error.copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
  ) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(AgentColors.Error),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.PriorityHigh, contentDescription = null, tint = AgentColors.Background, modifier = Modifier.size(18.dp))
        }

        Column(Modifier.weight(1f)) {
            Text(
                if (suggestions.isNotEmpty()) "NOT SURE WHAT YOU MEANT" else "COULDN'T COMPLETE THAT",
                color = AgentColors.Error,
                fontFamily = AgentFonts.Mono,
                fontSize = 9.5.sp,
                letterSpacing = 1.5.sp,
            )
            Text(message, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Georgia, fontSize = 17.sp, modifier = Modifier.padding(top = 2.dp))
        }

        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = AgentColors.TextMuted, modifier = Modifier.size(13.dp))
        }
    }
    FollowUpChips(suggestions, onSuggestion, Modifier.padding(start = 66.dp, end = 15.dp, bottom = 14.dp))
  }
}

/** Tappable follow-ups (runnable ones only): under an error card (IntentRecovery's closest real
 *  actions) or under a result card ("Search the web" after an answer, AGENTOS_WEB_AND_ANSWERS_PLAN.md). */
@Composable
fun FollowUpChips(
    suggestions: List<com.agentos.core.classify.RecoverySuggestion>,
    onSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chips = suggestions.filter { it.runnable }
    if (chips.isEmpty()) return
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips.forEach { s ->
            Text(
                s.label,
                color = AgentColors.TextPrimary,
                fontFamily = AgentFonts.Body,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(100))
                    .background(AgentColors.Surface)
                    .border(1.dp, AgentColors.Accent.copy(alpha = 0.5f), RoundedCornerShape(100))
                    .clickable { onSuggestion(s.phrase) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}
