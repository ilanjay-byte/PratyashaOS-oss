package com.agentos.app.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.agentos.app.data.MedicationScheduleEntity
import com.agentos.app.ui.theme.AgentColors

/**
 * Home-screen "MEDICATIONS" section (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1) — active
 * reminder courses [com.agentos.app.native.executors.SetMedicationScheduleExecutor] created,
 * with the plan's required explicit on-device delete control as this card's one action. Same
 * [SummaryRow]/[SummarySectionLabel] shell every other dashboard section uses; renders nothing
 * when there's nothing active, same as every other conditional section.
 */
@Composable
fun MedicationScheduleSummary(
    schedules: List<MedicationScheduleEntity>,
    onDelete: (MedicationScheduleEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (schedules.isEmpty()) return

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SummarySectionLabel("MEDICATIONS")

        schedules.forEach { schedule ->
            SummaryRow(
                icon = Icons.Filled.Medication,
                title = "${schedule.name} ${schedule.dose}",
                subtitle = "${schedule.timesPerDay}x/day for ${schedule.durationDays} days",
                onClick = null,
                actions = {
                    IconButton(onClick = { onDelete(schedule) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete this reminder schedule", tint = AgentColors.Error, modifier = Modifier.size(15.dp))
                    }
                },
            )
        }
    }
}
