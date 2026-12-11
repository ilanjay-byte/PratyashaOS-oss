package com.agentos.app.health

import android.content.Context
import android.util.Log
import com.agentos.app.data.AgentDatabase
import com.agentos.app.proactive.ScheduledIntentScheduler
import com.agentos.core.health.MedicationPrecautions
import com.agentos.core.health.PrecautionMatch
import com.agentos.core.nutrition.FoodPrecautions
import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames

/**
 * Goal 6 — once the user approves a medication schedule (so the drug name has already been
 * human-checked once), proposes one SUGGEST card per drug-class match asking whether workout
 * suggestions may account for it. Approving runs CONFIRM_HEALTH_PRECAUTION; ignoring or muting
 * the card means the precaution is never used. A fuzzy (OCR-typo) match says so on the card.
 */
object HealthPrecautionProposer {
    private const val TAG = "HealthPrecautionProposer"
    const val CATEGORY = "health_precaution"

    suspend fun proposeFor(appContext: Context, medicationName: String, durationDays: Int): Int {
        val dao = AgentDatabase.get(appContext).healthPrecautionDao()
        var proposed = 0
        for (match in MedicationPrecautions.match(medicationName)) {
            // Nothing to ask about when neither workouts nor food would use it.
            if (match.entry.flags.isEmpty() && FoodPrecautions.flagsFor(match.entry.generic, match.entry.drugClass).isEmpty()) continue
            val existing = dao.get(match.entry.generic)
            if (existing != null && existing.expiresAt > System.currentTimeMillis()) continue
            val id = ScheduledIntentScheduler.proposeNow(
                appContext = appContext,
                domain = Domain.FITNESS,
                graph = graphFor(match, durationDays),
                category = CATEGORY,
                description = describe(match),
            )
            if (id != null) proposed++
        }
        Log.i(TAG, "proposeFor(\"$medicationName\") -> $proposed card(s)")
        return proposed
    }

    internal fun graphFor(match: PrecautionMatch, durationDays: Int) = TaskGraph(
        listOf(
            ToolCall(
                id = "precaution",
                toolName = ToolNames.CONFIRM_HEALTH_PRECAUTION,
                params = mapOf(
                    "generic" to match.entry.generic,
                    "displayName" to match.extractedName,
                    "drugClass" to match.entry.drugClass,
                    "flags" to match.entry.flags.joinToString(",") { it.name },
                    "durationDays" to durationDays.toString(),
                ),
            ),
        ),
    )

    internal fun describe(match: PrecautionMatch): String = buildString {
        val name = match.extractedName
        if (match.exact) {
            append("$name is a ${match.entry.drugClass}.")
        } else {
            append("\"$name\" looks like ${match.entry.generic} (a ${match.entry.drugClass}) — only approve if that's right.")
        }
        // Phase 5: the same confirmation also lets food advice use it (FoodPrecautions).
        val food = FoodPrecautions.cardLine(FoodPrecautions.flagsFor(match.entry.generic, match.entry.drugClass))
        val workout = match.entry.flags.takeIf { it.isNotEmpty() }?.sortedBy { it.ordinal }?.joinToString(" ") { it.caution }
        when {
            workout != null && food != null -> append(" Should workout and food suggestions account for it? It can only make them more cautious: $workout $food")
            workout != null -> append(" Should workout suggestions account for it? It can only make them more cautious: $workout")
            food != null -> append(" Should food suggestions account for it? $food")
        }
        append("\n\n").append(MedicationPrecautions.DISCLAIMER)
    }
}
