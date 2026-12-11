package com.agentos.core.execution

import com.agentos.core.model.AgentContext
import com.agentos.core.model.AuthLevel
import com.agentos.core.model.ClarificationOption
import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolCallResult
import com.agentos.core.model.ToolOutcome
import com.agentos.core.safety.SafetyEvaluator
import com.agentos.core.tools.ToolRegistry

sealed class ExecutionOutcome {
    data class AwaitingConfirmation(val node: ToolCall, val gate: AuthLevel, val description: String) : ExecutionOutcome()
    data class AwaitingClarification(val node: ToolCall, val prompt: String, val options: List<ClarificationOption>) : ExecutionOutcome()
    // See ToolOutcome.NeedsPermission — the distribution-path decoupling this exists for:
    // the planner/safety-gate above never reads how (or whether) a permission was granted, this
    // is purely "the real Android permission check, done at dispatch time, came back missing."
    // Resuming (call run() again after the caller requests `permissions`) re-enters at the same
    // node without re-running its safety gate a second time — see the approvedNodeId handling
    // in run() below, deliberately left set rather than cleared on this branch.
    data class AwaitingPermission(val node: ToolCall, val permissions: List<String>, val description: String) : ExecutionOutcome()
    // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0 — AuthLevel.SUGGEST's pause. Deliberately a
    // separate case from AwaitingConfirmation, not just another `gate` value there: a caller
    // (AgentFlowController) needs to render a dismissible/approvable card with its own TTL and
    // batch-approve behavior, never a blocking modal sheet — the two need to stay visually and
    // behaviorally distinct even though both resume the same way, via approveCurrent().
    data class AwaitingSuggestion(val node: ToolCall, val description: String) : ExecutionOutcome()
    // nodes[i] is the ToolCall that produced results[i] — same append order, kept parallel rather
    // than zipped so existing single-result call sites (List<ToolCallResult>) don't need a shape
    // change. Lets a caller (AgentFlowController) filter to just the user-facing outcomes of a
    // compound plan before synthesizing a result card — see ToolCall.includeInSummary.
    data class Completed(
        val results: List<ToolCallResult>,
        val nodes: List<ToolCall> = emptyList(),
        val notices: List<String> = emptyList(),
    ) : ExecutionOutcome()
    data class Failed(val reason: String) : ExecutionOutcome()
}

/**
 * Walks a [TaskGraph] to completion in dependency order, pausing whenever a node needs a
 * safety gate or a slot-resolution clarification the UI must resolve before continuing.
 * A dependency node's [ToolCallResult.details] flow into its dependents' params automatically.
 */
class TaskGraphExecution(
    graph: TaskGraph,
    private val registry: ToolRegistry,
    private val safetyEvaluator: SafetyEvaluator,
    val domain: Domain,
    private val agentContext: AgentContext = AgentContext(),
    /** Called with a tool's human description just before it runs — the UI's "working on…" line. */
    private val onStep: (String) -> Unit = {},
) {
    private val order = graph.topologicalOrder()
    private var cursor = 0
    private val context = mutableMapOf<String, String>()
    private val results = mutableListOf<ToolCallResult>()
    // Parallel to `results` — the node that produced results[i]. Appended in both places a
    // result gets appended (the normal Success path in run(), and resolveClarification()).
    private val executedNodes = mutableListOf<ToolCall>()
    private val notices = mutableListOf<String>()
    private var approvedNodeId: String? = null
    // Guards against double-appending a NOTIFY notice when a node needs a re-entry into run()
    // for a reason other than having actually completed — currently only AwaitingPermission's
    // retry does this (approvedNodeId is deliberately not cleared for it, see below).
    private val notifiedNodeIds = mutableSetOf<String>()

    suspend fun run(): ExecutionOutcome {
        while (cursor < order.size) {
            val node = order[cursor]
            val tool = registry.requireTool(node.toolName)
            val params = context + node.params
            val gate = safetyEvaluator.evaluate(tool.spec, agentContext, params)

            if (gate == AuthLevel.BLOCKED) {
                return ExecutionOutcome.Failed("Blocked: ${tool.describe(params)}")
            }
            if (gate == AuthLevel.NOTIFY) {
                if (notifiedNodeIds.add(node.id)) {
                    notices += "${tool.describe(params)} — battery is low, ran automatically."
                }
            } else if (gate == AuthLevel.SUGGEST) {
                if (approvedNodeId != node.id) {
                    return ExecutionOutcome.AwaitingSuggestion(node, tool.describe(params))
                }
            } else if (gate != AuthLevel.SILENT && approvedNodeId != node.id) {
                return ExecutionOutcome.AwaitingConfirmation(node, gate, tool.describe(params))
            }

            onStep(tool.describe(params))
            when (val outcome = tool.execute(params)) {
                is ToolOutcome.Success -> {
                    results += outcome.result
                    executedNodes += node
                    context += outcome.result.details
                    cursor++
                    approvedNodeId = null
                }
                is ToolOutcome.NeedsClarification -> return ExecutionOutcome.AwaitingClarification(node, outcome.prompt, outcome.options)
                // Deliberately doesn't clear approvedNodeId/notifiedNodeIds or advance cursor —
                // the caller requests outcome.permissions and calls run() again, which re-enters
                // this same node. Since approvedNodeId (if this node needed CONFIRM) is still set
                // to node.id from before execute() was first reached, the gate check above is
                // skipped on retry rather than re-prompting a confirm the user already answered.
                is ToolOutcome.NeedsPermission -> return ExecutionOutcome.AwaitingPermission(node, outcome.permissions, tool.describe(params))
                is ToolOutcome.Failure -> return ExecutionOutcome.Failed(outcome.reason)
            }
        }
        return ExecutionOutcome.Completed(results.toList(), executedNodes.toList(), notices.toList())
    }

    /** Marks the node currently awaiting a confirm/auth/suggestion gate as approved so [run] executes it next. */
    fun approveCurrent() {
        order.getOrNull(cursor)?.let { approvedNodeId = it.id }
    }

    /** Resolves an ambiguous node directly from the chosen option, without re-invoking the tool. */
    fun resolveClarification(node: ToolCall, option: ClarificationOption) {
        results += ToolCallResult(summary = option.label, details = option.params)
        executedNodes += node
        context += option.params
        if (order.getOrNull(cursor)?.id == node.id) cursor++
    }
}
