package com.agentos.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.ui.screen.cards.iconFor
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.core.model.Domain

/** One chip per real domain/action pair with a working Layer 2 executor — phrased to match
 *  [com.agentos.core.classify.RuleBasedIntentClassifier]'s regexes exactly, so every tap
 *  resolves instantly on the fast rule-based path instead of falling through to the LLM.
 *  Excludes internal resolution-only tools (resolve_contact, resolve_media_provider) and
 *  summarize_text, which has no executor yet. */
/**
 * [fill]: the chip needs the user's own details (a number, a time, a name), so tapping it puts
 * this sentence start in the input box instead of running anything. Before 2026-11-09 every chip
 * ran its example phrase — "Set an alarm" really set a 7 AM alarm, "Call" would dial 9876543210.
 */
private data class Capability(val domain: Domain, val label: String, val phrase: String, val fill: String? = null)

private val capabilities = listOf(
    Capability(Domain.FITNESS, "Health", "Open health"),
    Capability(Domain.LOCATION, "Places", "Show my places"),
    Capability(Domain.TELEPHONY, "Call", "Call 9876543210", fill = "Call "),
    Capability(Domain.MESSAGING, "Text", "Text 9876543210 saying On my way", fill = "Text "),
    Capability(Domain.CLOCK, "Set an alarm", "Set an alarm for 7 AM", fill = "Set an alarm for "),
    Capability(Domain.CLOCK, "Cancel alarm", "Cancel my alarm"),
    Capability(Domain.CONTACTS, "Find a contact", "Find Priya in my contacts", fill = "Find "),
    Capability(Domain.CONTACTS, "Save a contact", "Save 9876543210 as Priya", fill = "Save "),
    Capability(Domain.TELEPHONY, "Call & save", "Call the number 9876543210 and add to contact as Priya", fill = "Call the number "),
    Capability(Domain.TELEPHONY, "Caller ID", "Check caller id for 9876543210", fill = "Check caller id for "),
    Capability(Domain.TELEPHONY, "Block a number", "Block 9876543210", fill = "Block "),
    // Same "meaningful only when relevant state exists" precedent as "Cancel alarm" above —
    // these only do something perceptible while a call is actually ringing.
    Capability(Domain.TELEPHONY, "Answer call", "Answer the call"),
    Capability(Domain.TELEPHONY, "Hang up", "Hang up"),
    Capability(Domain.CALENDAR, "Today's calendar", "What's on my calendar"),
    Capability(Domain.CALENDAR, "Add an event", "Add Design review to my calendar", fill = "Add "),
    Capability(Domain.LOCATION, "Where am I", "Where am I"),
    Capability(Domain.NOTIFICATIONS, "Notifications", "Read my notifications"),
    Capability(Domain.CAMERA, "Scan text", "Scan this text"),
    Capability(Domain.CAMERA, "Camera modes", "What camera modes are available"),
    Capability(Domain.CAMERA, "Camera", "Open the camera"),
    Capability(Domain.CAMERA, "Macro", "Open the camera in macro mode"),
    Capability(Domain.CAMERA, "Record video", "Record a video"),
    Capability(Domain.CAMERA, "Gallery", "Open my gallery"),
    Capability(Domain.MEDIA, "Play music", "Play some jazz music"),
    Capability(Domain.MEDIA, "Play a video", "Play the video of a sunrise timelapse"),
    Capability(Domain.MEMORY, "Recall", "What did I say about the design review", fill = "What did I say about "),
    Capability(Domain.FITNESS, "Fitness insights", "How many steps have I taken today"),
    Capability(Domain.FITNESS, "Workout coach", "What workout should I do today"),
    Capability(Domain.FITNESS, "Record a workout", "Start a run", fill = "Start a "),
    Capability(Domain.FITNESS, "Log a workout", "I did 30 minutes of yoga", fill = "I did "),
    Capability(Domain.FITNESS, "Fitness progress", "How's my fitness this week"),
    Capability(Domain.DEVICE, "Device status", "What's my battery level"),
    Capability(Domain.CONNECTIVITY, "Bluetooth status", "Is Bluetooth on"),
    Capability(Domain.CONNECTIVITY, "WiFi status", "Is WiFi on"),
    Capability(Domain.CONNECTIVITY, "Connect to WiFi", "Connect to wifi HomeWiFi with password hunter2", fill = "Connect to wifi "),
)

@Composable
fun SuggestionChips(onTrigger: (String) -> Unit, modifier: Modifier = Modifier, onFill: (String) -> Unit = {}) {
    Row(
        modifier
            .horizontalScroll(rememberScrollState())
            // end padding too: without it the last chip sat flush against (and looked cut off by)
            // the screen edge when scrolled all the way (F34, 2026-12-04).
            .padding(start = 16.dp, end = 16.dp, bottom = 88.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        capabilities.forEach { capability ->
            SuggestionChip(
                icon = iconFor(capability.domain),
                label = capability.label,
            ) { capability.fill?.let(onFill) ?: onTrigger(capability.phrase) }
        }
    }
}

@Composable
private fun SuggestionChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .heightIn(min = 40.dp)
            .clip(com.agentos.app.ui.theme.AgentShapes.Pill)
            .background(AgentColors.Surface.copy(alpha = 0.9f))
            .border(0.5.dp, AgentColors.Outline, com.agentos.app.ui.theme.AgentShapes.Pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(icon, contentDescription = null, tint = AgentColors.Accent, modifier = Modifier.size(14.dp))
        Text(label, color = AgentColors.TextPrimary, style = com.agentos.app.ui.theme.AgentType.Label)
    }
}
