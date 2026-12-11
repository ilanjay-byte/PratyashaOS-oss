package com.agentos.core.model

/** One tool invocation in a plan. [dependsOn] lists node ids whose results feed this node's params.
 *  [includeInSummary] is false for internal resolution/hand-off nodes (resolve_contact,
 *  resolve_media_provider) whose own result is plumbing, not something to show the user — true
 *  (the default) for every node whose outcome is itself part of what the user asked for. A
 *  compound plan (e.g. "call X and save it as Y") has more than one includeInSummary=true node;
 *  see ResultSynthesizer for how those get combined into one card. */
data class ToolCall(
    val id: String,
    val toolName: String,
    val params: Map<String, String> = emptyMap(),
    val dependsOn: List<String> = emptyList(),
    val includeInSummary: Boolean = true,
)

data class TaskGraph(val nodes: List<ToolCall>) {

    /** Dependency-respecting execution order (depth-first topological sort). */
    fun topologicalOrder(): List<ToolCall> {
        val byId = nodes.associateBy { it.id }
        val visited = mutableSetOf<String>()
        val order = mutableListOf<ToolCall>()

        fun visit(node: ToolCall) {
            if (!visited.add(node.id)) return
            node.dependsOn.forEach { depId -> byId[depId]?.let(::visit) }
            order += node
        }

        nodes.forEach(::visit)
        return order
    }
}
