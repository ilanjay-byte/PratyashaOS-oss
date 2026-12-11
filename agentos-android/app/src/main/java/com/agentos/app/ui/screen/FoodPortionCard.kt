package com.agentos.app.ui.screen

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agentos.app.nutrition.PendingFoodPortion
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.core.nutrition.Nutrients

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 1 — "How much did you have?" after a food label is read. Offers
 * only portions the label can resolve (whole pack needs the net quantity, a serving needs the
 * serving size) plus typed grams. [onLog] gets either a portion phrase or grams; nothing is logged
 * until the user picks one. Renders nothing when no scan is waiting.
 */
@Composable
fun FoodPortionCard(
    pending: PendingFoodPortion.Pending?,
    onLog: (foodId: String, portion: String?, amount: Double?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (pending == null) return
    var grams by remember(pending.foodId) { mutableStateOf("") }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SummarySectionLabel("HOW MUCH DID YOU HAVE?")
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(AgentColors.Surface)
                .border(1.dp, AgentColors.CardBorder, RoundedCornerShape(12.dp))
                .padding(start = 13.dp, end = 4.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(AgentColors.Accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Restaurant, contentDescription = null, tint = AgentColors.Accent, modifier = Modifier.size(16.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(pending.name, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 14.sp)
                    Text("per 100 ${pending.unit}: ${pending.per100Headline}", color = AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 12.sp)
                    pending.sourceNote?.let { Text(it, color = AgentColors.TextMuted, fontFamily = AgentFonts.Mono, fontSize = 10.5.sp) }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Didn't eat it", tint = AgentColors.TextMuted, modifier = Modifier.size(18.dp))
                }
            }
            if (pending.warnings.isNotEmpty()) {
                Text(
                    "Check: " + pending.warnings.joinToString("; "),
                    color = AgentColors.Warning, fontFamily = AgentFonts.Body, fontSize = 12.sp,
                    modifier = Modifier.padding(end = 9.dp),
                )
            }
            val unit = pending.unit
            val chips = buildList {
                pending.netQuantity?.let {
                    add("Whole pack · ${Nutrients.fmt(it)} $unit" to "whole")
                    add("Half · ${Nutrients.fmt(it / 2)} $unit" to "half")
                }
                pending.servingSize?.let {
                    add("1 serving · ${Nutrients.fmt(it)} $unit" to "1 serving")
                    add("2 servings · ${Nutrients.fmt(it * 2)} $unit" to "2 servings")
                }
            }
            if (chips.isNotEmpty()) {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxWidth().padding(end = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    chips.forEach { (label, portion) ->
                        Text(
                            label,
                            color = AgentColors.TextPrimary,
                            fontFamily = AgentFonts.Body,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(100))
                                .background(AgentColors.Background)
                                .border(1.dp, AgentColors.Accent.copy(alpha = 0.5f), RoundedCornerShape(100))
                                .clickable { onLog(pending.foodId, portion, null) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            Row(Modifier.padding(end = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = grams,
                    onValueChange = { v -> grams = v.filter { it.isDigit() || it == '.' }.take(6) },
                    singleLine = true,
                    label = { Text(if (unit == "ml") "Millilitres" else "Grams") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                val amount = grams.toDoubleOrNull()?.takeIf { it > 0 }
                TextButton(onClick = { amount?.let { onLog(pending.foodId, null, it) } }, enabled = amount != null) {
                    Text("Log", color = if (amount != null) AgentColors.Accent else AgentColors.TextMuted)
                }
            }
        }
    }
}
