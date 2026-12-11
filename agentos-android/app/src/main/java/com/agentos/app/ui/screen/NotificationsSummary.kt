package com.agentos.app.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Message
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.agentos.app.ui.theme.AgentColors

/**
 * Home-screen "NOTIFICATIONS" section — compact missed-calls / unread-messages counts (real
 * call_log_query(filter="missed")/message_log_query(filter="unread") counts, via
 * [com.agentos.app.home.HomeSummaryLoader]). Tapping either row's chevron runs the *real*
 * classify->plan->execute pipeline for the equivalent voice command ([onExpandMissedCalls]/
 * [onExpandUnreadMessages] — the caller wires these to `controller.submitText(...)`), producing
 * a normal result card with the full detail list — reusing that pipeline entirely rather than
 * building a second, parallel detail view. Renders nothing when both counts are 0.
 *
 * Each row also gets a small "×" [onDismissMissedCalls]/[onDismissUnreadMessages] action — the
 * same purely-local "hide from this dashboard, don't touch the real data" pattern
 * [RemindersSummary]'s own alarm/event rows already use (see [isDismissed]/`suspendReminder` in
 * AgentOSScreen), not a real call-log/SMS deletion. A real, working clear action for the
 * *unread messages themselves* is MessageListCard's own "Clear all" (mark_messages_read),
 * reached via [onExpandUnreadMessages]'s result card, not this row.
 */
@Composable
fun NotificationsSummary(
    missedCallCount: Int,
    unreadMessageCount: Int,
    isDismissed: (String) -> Boolean,
    onExpandMissedCalls: () -> Unit,
    onExpandUnreadMessages: () -> Unit,
    onDismissMissedCalls: () -> Unit,
    onDismissUnreadMessages: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showMissedCalls = missedCallCount > 0 && !isDismissed("missed_calls")
    val showUnreadMessages = unreadMessageCount > 0 && !isDismissed("unread_messages")
    if (!showMissedCalls && !showUnreadMessages) return

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SummarySectionLabel("NOTIFICATIONS")

        if (showMissedCalls) {
            SummaryRow(
                icon = Icons.Filled.Call,
                title = if (missedCallCount == 1) "1 missed call" else "$missedCallCount missed calls",
                subtitle = null,
                onClick = onExpandMissedCalls,
                actions = {
                    DismissRowButton(onClick = onDismissMissedCalls)
                    ExpandChevron()
                },
            )
        }
        if (showUnreadMessages) {
            SummaryRow(
                icon = Icons.Filled.Message,
                title = if (unreadMessageCount == 1) "1 unread message" else "$unreadMessageCount unread messages",
                subtitle = null,
                onClick = onExpandUnreadMessages,
                actions = {
                    DismissRowButton(onClick = onDismissUnreadMessages)
                    ExpandChevron()
                },
            )
        }
    }
}

@Composable
private fun DismissRowButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(30.dp)) {
        Icon(Icons.Filled.Close, contentDescription = "Dismiss from dashboard", tint = AgentColors.TextMuted, modifier = Modifier.size(13.dp))
    }
}

@Composable
private fun ExpandChevron() {
    IconButton(onClick = {}, modifier = Modifier.size(30.dp), enabled = false) {
        Icon(Icons.Filled.ChevronRight, contentDescription = "Expand", tint = AgentColors.TextMuted, modifier = Modifier.size(16.dp))
    }
}
