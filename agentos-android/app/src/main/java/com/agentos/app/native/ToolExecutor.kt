package com.agentos.app.native

import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolResult

/**
 * The Android-side of the ToolSpec/ToolExecutor boundary — everything in
 * `native.model` stays free of android.* imports; everything outside it may
 * touch Android APIs. Don't move this into `native.model`.
 *
 * `context` is the AgentContext sensor snapshot, NOT an android.content.Context
 * — executors that need system services take `appContext: Context` via their
 * own constructor instead. Never confuse the two.
 */
fun interface ToolExecutor {
    suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult
}
