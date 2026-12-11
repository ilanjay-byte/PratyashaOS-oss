package com.agentos.app.native.executors

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.app.proactive.ScheduledIntentScheduler
import com.agentos.core.model.AgentContext
import com.agentos.core.model.Domain
import com.agentos.core.model.ParamValue
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import java.util.concurrent.TimeUnit

/**
 * AGENTOS_FEATURE_BACKLOG.md's own named compound demo — "text Priya saying I'm on my way and
 * call her in 10 minutes" — node 3 of `send_sms_and_schedule_call`'s task graph, running
 * alongside (not depending on) the real `send`. "number"/"name" arrive via the usual
 * `resolve_contact` context-merge (see [com.agentos.app.telephony.ResolveContactTool]) —
 * "name" is absent when [target] resolved to a raw number rather than a saved contact, same
 * "resolved name when one exists, the raw number otherwise" fallback
 * [com.agentos.app.proactive.ContactContextBriefing] already uses.
 *
 * Deliberately reuses [ScheduledIntentScheduler.schedule] exactly as every Phase 1/2 proactive
 * feature does, rather than inventing a second, auto-executing "deferred action" primitive — see
 * [ToolNames.SCHEDULE_DELAYED_CALL]'s own kdoc for why: the deferred call becomes a real SUGGEST
 * card at the requested time, which still needs an explicit tap (itself hitting `make_call`'s
 * own normal CONFIRM gate) before anything is actually dialed. This tool itself only ever
 * schedules — same "never executes the stored graph, only a later approve does" contract
 * [ScheduledIntentScheduler] documents for itself.
 */
class ScheduleDelayedCallExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.SCHEDULE_DELAYED_CALL, appContext) {
        val number = (parameters["number"] as? ParamValue.StringValue)?.value ?: error("missing 'number' parameter")
        val name = (parameters["name"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() } ?: number
        val delayMinutes = (parameters["delayMinutes"] as? ParamValue.IntValue)?.value ?: error("missing 'delayMinutes' parameter")

        val triggerAtMillis = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(delayMinutes.toLong())
        val graph = TaskGraph(listOf(ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, params = mapOf("number" to number))))
        ScheduledIntentScheduler.schedule(
            appContext = appContext,
            domain = Domain.TELEPHONY,
            graph = graph,
            category = "scheduled_call_reminder",
            description = "Call $name — you asked for this reminder earlier?",
            triggerAtMillis = triggerAtMillis,
        )

        mapOf(
            "name" to name.asParam(),
            "delayMinutes" to delayMinutes.asParam(),
        )
    }
}
