package com.agentos.app.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Medication
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.agentos.app.proactive.PrescriptionReading

/**
 * Home-screen progress row while a captured prescription is being read on the phone (~1 minute,
 * [PrescriptionReading]). Asks the user to keep AgentOS open: the reading pauses whenever it is
 * off screen. Shown above the dashboard and above a result card, since a capture leaves its OCR
 * result card on screen. Renders nothing when no reading is running.
 */
@Composable
fun PrescriptionReadingSummary(status: PrescriptionReading.Status?, modifier: Modifier = Modifier) {
    if (status == null) return

    val detail = when (status.phase) {
        PrescriptionReading.Phase.READING ->
            if (status.linesTotal > 0) "line ${status.linesDone + 1} of ${status.linesTotal} · keep AgentOS open" else "keep AgentOS open"
        PrescriptionReading.Phase.EXTRACTING -> "finding the medicines · keep AgentOS open"
        PrescriptionReading.Phase.PAUSED -> "paused while AgentOS was closed"
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SummarySectionLabel("PRESCRIPTION")
        SummaryRow(
            icon = Icons.Filled.Medication,
            title = "Reading your prescription…",
            subtitle = detail,
            onClick = null,
            actions = {},
        )
    }
}
