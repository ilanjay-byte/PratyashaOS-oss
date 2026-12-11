package com.agentos.app.native.executors

import android.content.Context
import android.os.SystemClock
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.StepSampleEntity
import com.agentos.app.native.ToolExecutor
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import java.time.LocalDate
import java.time.ZoneId

/**
 * Combines two real, already-built signals into one insight: `context.activityState`
 * (live, from AgentContextRepository — same pattern as GetLocationExecutor) and
 * steps-today (a Room aggregate, same pattern as MemorySearchExecutor). No
 * executeGuarded permission list — ACTIVITY_RECOGNITION is checked once at sensor
 * *registration* time in SensorFusionService, not per-query here.
 */
class FitnessInsightsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult {
        val start = SystemClock.elapsedRealtime()
        // Phone step counter, or the fitness watch's last-synced total when higher (HealthRepository).
        val steps = com.agentos.app.health.HealthRepository(appContext).stepsToday(System.currentTimeMillis())
        return ToolResult(
            toolName = ToolNames.FITNESS_INSIGHTS,
            success = true,
            output = mapOf(
                "steps" to steps.asParam(),
                "activity" to context.activityState.name.asParam(),
            ),
            latencyMs = SystemClock.elapsedRealtime() - start,
        )
    }
}

/**
 * `samples` must already be ascending by timestamp (the DAO query guarantees this). Reboot-aware
 * via [com.agentos.app.health.StepTimeline]: TYPE_STEP_COUNTER is cumulative-since-last-reboot, so
 * a mid-day reboot used to clamp the whole day to 0 — steps after the reboot now count.
 */
fun stepsToday(samples: List<StepSampleEntity>): Int = com.agentos.app.health.StepTimeline.totalSteps(samples)
