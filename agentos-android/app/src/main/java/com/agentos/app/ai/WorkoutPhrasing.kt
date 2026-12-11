package com.agentos.app.ai

import android.content.Context
import android.util.Log

private const val TAG = "WorkoutPhrasing"

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 2 — "the LLM is used only to phrase the
 * explanation, never to make the call" per the plan's own text: [com.agentos.app.proactive.
 * WorkoutRecommendation] decides rest-vs-workout with a plain rule-based threshold *before* this
 * class ever runs; this only turns that already-made decision plus the real sleep-hours number
 * into one natural-language sentence. No grammar (free-text generation, unlike
 * Qwen2VlIntentClassifier/PrescriptionParser's structured JSON) — a phrasing task has no fixed
 * shape to constrain output to. Runs on [Qwen2VlEngine]'s PHRASE sequence (formerly Gemma 3 270M).
 *
 * Fails closed to a fixed template, not a retry or a guess: if generation fails, comes back
 * blank, or the model wanders off-topic, [WorkoutRecommendation] still has a correct, honest
 * sentence to show — the LLM only ever makes the copy *nicer*, never load-bearing for
 * correctness. This matters more here than in Qwen2VlIntentClassifier/PrescriptionParser, whose
 * own failures already degrade to "propose nothing" — a phrasing failure must not silently drop
 * a recommendation the rule-based logic already decided was worth surfacing.
 */
class WorkoutPhrasing(private val appContext: Context) {
    suspend fun phrase(sleepHours: Double, recommendRest: Boolean, fallback: String): String {
        return try {
            val raw = Qwen2VlEngine.generate(
                appContext, Qwen2VlEngine.Task.PHRASE, buildPrompt(sleepHours, recommendRest), grammar = "", maxTokens = 64,
            )
            firstSentenceLine(raw) ?: fallback
        } catch (e: Exception) {
            Log.w(TAG, "phrase failed, using fixed template", e)
            fallback
        }
    }

    private fun buildPrompt(sleepHours: Double, recommendRest: Boolean): String {
        val hoursLabel = String.format("%.1f", sleepHours)
        val instruction = if (recommendRest) {
            "The user slept only $hoursLabel hours last night, below the recommended amount. " +
                "Write one short, encouraging sentence suggesting they rest or keep today's activity light."
        } else {
            "The user slept $hoursLabel hours last night, a healthy amount. " +
                "Write one short, encouraging sentence suggesting a normal or moderate workout today."
        }
        return Qwen2VlEngine.chatPrompt(null, "$instruction Output only that one sentence, nothing else.")
    }
}

/** The first non-blank line, without the quote marks Qwen2-VL tends to wrap a one-sentence answer
 *  in (seen on the F34: `"Today, try to ... fatigue."`), capped at 220 chars; null when blank. */
internal fun firstSentenceLine(raw: String): String? =
    raw.trim().lineSequence().firstOrNull { it.isNotBlank() }
        ?.trim()?.removeSurrounding("\"")?.removeSurrounding("“", "”")?.trim()
        ?.take(220)?.takeIf { it.isNotBlank() }
