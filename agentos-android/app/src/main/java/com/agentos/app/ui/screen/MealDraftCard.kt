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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RestaurantMenu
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
import com.agentos.app.nutrition.PendingMealDraft
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts
import com.agentos.core.nutrition.Nutrients
import kotlin.math.roundToInt

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 3 — a spoken meal to check before logging. Each row shows the
 * food it was matched to and the amount; rows without an amount offer that food's own measures
 * (piece, katori, cup) or grams; rows can be removed; foods not found are shown, not dropped
 * silently. "Log meal" sends "foodId@grams|…" once every remaining row has an amount.
 */
@Composable
fun MealDraftCard(
    draft: PendingMealDraft.Draft?,
    onLog: (items: String, names: String, mealType: String?, photoPath: String?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (draft == null) return
    var grams by remember(draft.key) { mutableStateOf(draft.rows.map { it.grams }) }
    var removed by remember(draft.key) { mutableStateOf(draft.rows.map { it.foodId == null && it.options.isEmpty() }) }
    // A plain "coffee"/"tea": which kind the user picked (index into row.options), null until then.
    var picked by remember(draft.key) { mutableStateOf(draft.rows.map { null as Int? }) }
    val rows = draft.rows.mapIndexed { i, r -> resolve(r, picked[i]) }

    val kept = rows.indices.filter { !removed[it] }
    val ready = kept.isNotEmpty() && kept.all { rows[it].foodId != null && grams[it] != null }
    val totalKcal = kept.sumOf { i -> rows[i].per100?.kcal?.let { k -> grams[i]?.let { k * it / 100 } } ?: 0.0 }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SummarySectionLabel(draft.mealType?.let { "CHECK YOUR ${it.uppercase()}" } ?: "CHECK YOUR MEAL")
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
                    Icon(Icons.Filled.RestaurantMenu, contentDescription = null, tint = AgentColors.Accent, modifier = Modifier.size(16.dp))
                }
                Text(
                    if (draft.photoPath != null) "Matched in the food database (USDA + home recipes) · your photo is saved with it"
                    else "Matched in the food database (USDA + home recipes)",
                    color = AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 12.sp, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Don't log", tint = AgentColors.TextMuted, modifier = Modifier.size(18.dp))
                }
            }
            draft.photoPath?.let { path -> PhotoThumbnail(path) {} }
            rows.forEachIndexed { i, row ->
                if (removed[i] && (row.foodId != null || row.options.isNotEmpty())) return@forEachIndexed
                MealRow(
                    row = row,
                    grams = grams[i],
                    onGrams = { g -> grams = grams.toMutableList().also { it[i] = g } },
                    onRemove = { removed = removed.toMutableList().also { it[i] = true } },
                    onPick = { k ->
                        picked = picked.toMutableList().also { it[i] = k }
                        grams = grams.toMutableList().also { it[i] = draft.rows[i].options[k].grams }
                    },
                )
            }
            Row(Modifier.padding(end = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (ready) "Total ${totalKcal.roundToInt()} kcal" else "Pick a kind and an amount for each item, or remove it",
                    color = if (ready) AgentColors.TextPrimary else AgentColors.Warning, fontFamily = AgentFonts.Body, fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        onLog(
                            kept.joinToString("|") { "${rows[it].foodId}@${grams[it]}" },
                            kept.joinToString("|") { (rows[it].name ?: "").replace("|", " ") },
                            draft.mealType,
                            draft.photoPath,
                        )
                    },
                    enabled = ready,
                ) { Text("Log meal", color = if (ready) AgentColors.Accent else AgentColors.TextMuted) }
            }
        }
    }
}

/** The row as shown once a kind has been picked for a plain "coffee"/"tea". */
private fun resolve(row: PendingMealDraft.Row, pick: Int?): PendingMealDraft.Row {
    val o = pick?.let { row.options.getOrNull(it) } ?: return row
    return row.copy(
        foodId = o.foodId, name = o.label, per100 = o.per100, grams = o.grams,
        note = o.grams?.let { "${row.said} ≈ ${Nutrients.fmt(it)} g" } ?: "how much?", choices = o.choices, options = emptyList(),
    )
}

@Composable
private fun MealRow(row: PendingMealDraft.Row, grams: Double?, onGrams: (Double?) -> Unit, onRemove: () -> Unit, onPick: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (row.options.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(row.name ?: row.said, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 14.sp)
                    Text("you said \"${row.said}\" — black or with milk?", color = AgentColors.Warning, fontFamily = AgentFonts.Body, fontSize = 12.sp)
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove ${row.name}", tint = AgentColors.TextMuted, modifier = Modifier.size(16.dp))
                }
            }
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                row.options.forEachIndexed { k, o ->
                    Text(
                        o.label,
                        color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 12.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(100))
                            .background(AgentColors.Background)
                            .border(1.dp, AgentColors.Accent.copy(alpha = 0.5f), RoundedCornerShape(100))
                            .clickable { onPick(k) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (row.foodId == null) {
                    Text("\"${row.said}\" — not found, not logged", color = AgentColors.Warning, fontFamily = AgentFonts.Body, fontSize = 13.sp)
                } else {
                    Text(row.name ?: row.said, color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 14.sp)
                    val kcal = row.per100?.kcal?.let { k -> grams?.let { (k * it / 100).roundToInt() } }
                    Text(
                        when {
                            grams == null -> "you said \"${row.said}\" — how much?"
                            grams == row.grams -> "${row.note} · $kcal kcal"
                            else -> "${Nutrients.fmt(grams)} g · $kcal kcal"
                        },
                        color = if (grams == null) AgentColors.Warning else AgentColors.TextMuted, fontFamily = AgentFonts.Body, fontSize = 12.sp,
                    )
                }
            }
            if (row.foodId != null) {
                IconButton(onClick = onRemove) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove ${row.name}", tint = AgentColors.TextMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
        if (row.foodId != null && row.grams == null) {
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                row.choices.forEach { (label, g) ->
                    Text(
                        label,
                        color = AgentColors.TextPrimary, fontFamily = AgentFonts.Body, fontSize = 12.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(100))
                            .background(if (grams == g) AgentColors.Accent.copy(alpha = 0.25f) else AgentColors.Background)
                            .border(1.dp, AgentColors.Accent.copy(alpha = 0.5f), RoundedCornerShape(100))
                            .clickable { onGrams(g) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            var typed by remember(row.said) { mutableStateOf("") }
            OutlinedTextField(
                value = typed,
                onValueChange = { v -> typed = v.filter { it.isDigit() || it == '.' }.take(6); onGrams(typed.toDoubleOrNull()?.takeIf { it > 0 }) },
                singleLine = true,
                label = { Text("Grams", fontSize = 12.sp) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.width(140.dp),
            )
        }
    }
}
