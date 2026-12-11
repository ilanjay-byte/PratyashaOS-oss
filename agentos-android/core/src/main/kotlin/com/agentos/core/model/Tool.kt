package com.agentos.core.model

/**
 * Chained-execution result: a human-readable summary plus string-keyed [details] that flow
 * into a dependent [ToolCall]'s params (see [TaskGraph]/`TaskGraphExecution`). Distinct from
 * the device-level [ToolResult] a real [com.agentos.app.native.ToolExecutor] returns — that
 * one is converted into this shape at the [Tool] adapter boundary (see `ToolExecutorAdapter`).
 */
data class ToolCallResult(val summary: String, val details: Map<String, String> = emptyMap())

/** One candidate when a tool can't resolve its input unambiguously (e.g. two contacts named "Priya"). */
data class ClarificationOption(
    val id: String,
    val label: String,
    val detail: String,
    val params: Map<String, String>,
)

sealed class ToolOutcome {
    data class Success(val result: ToolCallResult) : ToolOutcome()
    data class NeedsClarification(val prompt: String, val options: List<ClarificationOption>) : ToolOutcome()
    /**
     * The one-time Android runtime permission(s) this tool needs weren't granted yet — distinct
     * from [Failure] because it's recoverable in the same turn: TaskGraphExecution surfaces this
     * as [com.agentos.core.execution.ExecutionOutcome.AwaitingPermission] rather than failing the
     * plan outright, so the UI can request the permission and retry the *same* node, the same
     * "ask once, then continue" shape [ToolExecutionSupport.executeGuarded]'s
     * `PERMISSION_DENIED:<perms>` reason already signals at the device layer (see
     * `ToolExecutorAdapter`, the one place that string is parsed into this).
     */
    data class NeedsPermission(val permissions: List<String>) : ToolOutcome()
    data class Failure(val reason: String) : ToolOutcome()
}

/**
 * A capability the orchestration engine can invoke as a task-graph node. [spec] is the real
 * [ToolSpec] from [ToolCatalog] — this used to be a separate 3-field safety model before the
 * merge with Layer 2's real executors; there is now exactly one tool-metadata shape.
 */
interface Tool {
    val name: String
    val spec: ToolSpec

    /** Human-readable description of what this call will do, shown on the confirm sheet. */
    fun describe(params: Map<String, String>): String

    suspend fun execute(params: Map<String, String>): ToolOutcome
}
