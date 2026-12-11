package com.agentos.app.proactive

import android.content.Context
import android.util.Log
import com.agentos.app.health.HealthRepository
import com.agentos.app.health.healthDisclaimer
import com.agentos.core.health.WorkoutPlan
import com.agentos.core.health.WorkoutRecommender
import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import java.time.LocalTime
import java.time.ZoneId

/**
 * AGENTOS_HEALTH_FITNESS_PLAN.md — the daily "next workout" SUGGEST card. Rebuilt on AgentOS's own
 * health store (no Health Connect): readiness from recorded/logged workouts and estimated or
 * logged sleep, the user's goal and history, and confirmed medication precautions — all decided
 * in com.agentos.core.health, never by the LLM. The card's disclaimer is fixed, code-owned text.
 *
 * Unlike the old card's DEVICE_STATUS_QUERY placeholder, approving now does something real: a
 * workout plan's card starts recording that workout (START_WORKOUT); a rest-day card opens the
 * full recommendation with its reasons.
 */
object WorkoutRecommendation {
    private const val TAG = "WorkoutRecommendation"
    const val CATEGORY = "workout_recommendation"
    private const val PREFS_NAME = "workout_recommendation"
    private const val KEY_LAST_RUN_DATE = "last_run_date"
    /** Not before this local time — the card should land after the night's sleep is over. */
    private val EARLIEST = LocalTime.of(6, 0)

    /**
     * Idempotent once per day. Called from MainActivity.onCreate and from the 15-minute
     * ScheduledIntentSweepWorker — onCreate alone almost never re-runs on a Device-Owner home app
     * (am force-stop doesn't restart the process), which is why the old card rarely fired.
     */
    suspend fun runIfNewDay(appContext: Context, zone: ZoneId = ZoneId.systemDefault()) {
        val now = java.time.ZonedDateTime.now(zone)
        if (now.toLocalTime().isBefore(EARLIEST)) return
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = now.toLocalDate().toString()
        if (prefs.getString(KEY_LAST_RUN_DATE, null) == today) return
        prefs.edit().putString(KEY_LAST_RUN_DATE, today).apply()
        runCatching { propose(appContext) }.onFailure { Log.w(TAG, "propose failed, will retry tomorrow", it) }
    }

    suspend fun propose(appContext: Context, nowMillis: Long = System.currentTimeMillis()): String? {
        if (SuggestionPreferences.isMuted(appContext, CATEGORY)) return null
        val plan = HealthRepository(appContext).recommend(nowMillis)
        val (description, graph) = cardFor(plan)
        return ScheduledIntentScheduler.proposeNow(appContext, Domain.FITNESS, graph, CATEGORY, description)
    }

    /** The pure half: card text + approve action for a plan. */
    fun cardFor(plan: WorkoutPlan): Pair<String, TaskGraph> {
        val description = WorkoutRecommender.describe(plan) + "\n\n" + healthDisclaimer(plan.cautions.isNotEmpty())
        val node = if (plan.isRestDay) {
            ToolCall(id = "recommend", toolName = ToolNames.WORKOUT_RECOMMENDATION)
        } else {
            ToolCall(id = "workout", toolName = ToolNames.START_WORKOUT, params = mapOf("type" to plan.type.name))
        }
        return description to TaskGraph(listOf(node))
    }
}
