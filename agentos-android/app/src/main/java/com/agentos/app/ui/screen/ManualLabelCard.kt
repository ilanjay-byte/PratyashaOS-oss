package com.agentos.app.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material3.FilterChip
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
import com.agentos.app.nutrition.PendingManualLabel
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.core.nutrition.Nutrients
import kotlin.math.roundToInt

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 2 — when a scan gives no usable values (label unreadable,
 * barcode missing or not found), the user types the panel's per-100 values. Anything a partial
 * OCR reading did get is pre-filled, visibly, for the user to check. [onSave] gets the field
 * values as strings keyed like enter_food_label's params; the executor validates them.
 */
@Composable
fun ManualLabelCard(
    pending: PendingManualLabel.Pending?,
    onSave: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (pending == null) return
    val key = pending.barcode ?: pending.reason
    val partial = pending.partial
    fun pre(v: Double?) = v?.let { Nutrients.fmt(it) } ?: ""
    var name by remember(key) { mutableStateOf("") }
    var kcal by remember(key) { mutableStateOf(pre(partial?.kcal)) }
    var protein by remember(key) { mutableStateOf(pre(partial?.proteinG)) }
    var carbs by remember(key) { mutableStateOf(pre(partial?.carbsG)) }
    var fat by remember(key) { mutableStateOf(pre(partial?.fatG)) }
    var sugar by remember(key) { mutableStateOf(pre(partial?.sugarG)) }
    var sodium by remember(key) { mutableStateOf(partial?.sodiumMg?.roundToInt()?.toString() ?: "") }
    var pack by remember(key) { mutableStateOf("") }
    var ml by remember(key) { mutableStateOf(false) }
    val unit = if (ml) "ml" else "g"

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SummarySectionLabel("TYPE THE VALUES FROM THE PACK")
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(AgentColors.Surface)
                .border(1.dp, AgentColors.CardBorder, RoundedCornerShape(12.dp))
                .padding(start = 13.dp, end = 4.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(AgentColors.Accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.EditNote, contentDescription = null, tint = AgentColors.Accent, modifier = Modifier.size(16.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("Per 100 $unit, as printed", color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 14.sp)
                    Text(
                        pending.barcode?.let { "Saved for barcode $it, so it's recognised next time" } ?: "Saved to your foods",
                        color = AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 12.sp,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = AgentColors.TextMuted, modifier = Modifier.size(18.dp))
                }
            }
            if (partial != null && partial.knownCount() > 0) {
                Text("Filled in what the photo showed — check it.", color = AgentColors.Warning, fontFamily = AgentFonts.Body, fontSize = 12.sp)
            }
            Row(Modifier.padding(end = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !ml, onClick = { ml = false }, label = { Text("per 100 g") })
                FilterChip(selected = ml, onClick = { ml = true }, label = { Text("per 100 ml") })
            }
            Field("Product name (optional)", name, text = true) { name = it.take(40) }
            Row(Modifier.padding(end = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Energy kcal *", kcal, Modifier.weight(1f)) { kcal = it }
                Field("Protein g", protein, Modifier.weight(1f)) { protein = it }
            }
            Row(Modifier.padding(end = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Carbs g", carbs, Modifier.weight(1f)) { carbs = it }
                Field("Fat g", fat, Modifier.weight(1f)) { fat = it }
            }
            Row(Modifier.padding(end = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Sugar g", sugar, Modifier.weight(1f)) { sugar = it }
                Field("Sodium mg", sodium, Modifier.weight(1f)) { sodium = it }
            }
            Row(Modifier.padding(end = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Pack size $unit", pack, Modifier.weight(1f)) { pack = it }
                val canSave = kcal.toDoubleOrNull() != null
                TextButton(
                    onClick = {
                        onSave(
                            buildMap {
                                put("kcal", kcal); put("protein", protein); put("carbs", carbs); put("fat", fat)
                                put("sugar", sugar); put("sodium", sodium); put("netQuantity", pack); put("unit", unit)
                                if (name.isNotBlank()) put("name", name.trim())
                                pending.barcode?.let { put("barcode", it) }
                            }.filterValues { it.isNotBlank() },
                        )
                    },
                    enabled = canSave,
                ) { Text("Save", color = if (canSave) AgentColors.Accent else AgentColors.TextMuted) }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth().padding(end = 9.dp), text: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(if (text) v else v.filter { it.isDigit() || it == '.' }.take(7)) },
        singleLine = true,
        label = { Text(label, fontSize = 12.sp) },
        keyboardOptions = KeyboardOptions(keyboardType = if (text) KeyboardType.Text else KeyboardType.Decimal),
        modifier = modifier,
    )
}
