package com.agentos.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.home.ReminderAlarm
import com.agentos.app.home.ReminderEvent
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Home-screen "REMINDERS" section — next alarm (read-only display; Android has no public API
 * to list *all* alarms or delete/suspend a specific one by id, see AGENTOS_FEATURE_BACKLOG.md,
 * so tapping it opens the real Clock app's own edit screen via [ReminderAlarm.showIntent]
 * instead of a fake in-app action) + upcoming calendar events (real "suspend" = hide from this
 * summary only, via [onSuspendAlarm]/[onSuspendEvent]; real "delete" only for calendar events,
 * via [onDeleteEvent] — a genuine CalendarContract.Events removal, CONFIRM-gated by the caller).
 * Renders nothing when there's nothing to show, same as every other conditional section here.
 */
@Composable
fun RemindersSummary(
    nextAlarm: ReminderAlarm?,
    events: List<ReminderEvent>,
    isDismissed: (String) -> Boolean,
    onOpenAlarm: (ReminderAlarm) -> Unit,
    onSuspendAlarm: (ReminderAlarm) -> Unit,
    onSuspendEvent: (ReminderEvent) -> Unit,
    onDeleteEvent: (ReminderEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visibleAlarm = nextAlarm?.takeIf { !isDismissed("alarm:${it.triggerMillis}") }
    val visibleEvents = remember(events) { events }.filterNot { isDismissed("event:${it.eventId}") }
    if (visibleAlarm == null && visibleEvents.isEmpty()) return

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SummarySectionLabel("REMINDERS")

        visibleAlarm?.let { alarm ->
            SummaryRow(
                icon = Icons.Filled.Alarm,
                title = "Next alarm: ${formatClockTime(alarm.triggerMillis)}",
                subtitle = null,
                onClick = { onOpenAlarm(alarm) },
                actions = {
                    IconButton(onClick = { onSuspendAlarm(alarm) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Snooze, contentDescription = "Suspend this reminder", tint = AgentColors.TextMuted, modifier = Modifier.size(15.dp))
                    }
                },
            )
        }

        visibleEvents.forEach { event ->
            SummaryRow(
                icon = Icons.Filled.Event,
                title = event.title.ifBlank { "Untitled event" },
                subtitle = formatClockTime(event.startMillis),
                onClick = null,
                actions = {
                    IconButton(onClick = { onSuspendEvent(event) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Snooze, contentDescription = "Suspend this reminder", tint = AgentColors.TextMuted, modifier = Modifier.size(15.dp))
                    }
                    IconButton(onClick = { onDeleteEvent(event) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete this event", tint = AgentColors.Error, modifier = Modifier.size(15.dp))
                    }
                },
            )
        }
    }
}

/** Shared row shell for both the reminders and notifications summaries — same rounded-card
 *  language [com.agentos.app.ui.screen.cards.GenericResultCard] uses, just more compact
 *  (dashboard density, not a full result card). */
@Composable
internal fun SummaryRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: (() -> Unit)?,
    actions: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AgentColors.Surface)
            .border(1.dp, AgentColors.CardBorder, RoundedCornerShape(12.dp))
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(AgentColors.Accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = AgentColors.Accent, modifier = Modifier.size(14.dp))
        }

        Column(Modifier.weight(1f)) {
            Text(title, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 14.sp)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = AgentColors.TextMuted, fontFamily = AgentFonts.Mono, fontSize = 10.5.sp, modifier = Modifier.padding(top = 1.dp))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { actions() }
    }
}

@Composable
internal fun SummarySectionLabel(text: String) {
    Text(
        text,
        color = AgentColors.Accent,
        fontFamily = AgentFonts.Mono,
        fontSize = 9.5.sp,
        letterSpacing = 1.5.sp,
        modifier = Modifier.padding(start = 2.dp),
    )
}

private fun formatClockTime(millis: Long): String =
    SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(millis))
