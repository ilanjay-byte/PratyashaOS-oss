package com.agentos.app.orchestration

import android.content.Context
import com.agentos.app.native.NativeToolExecutors
import com.agentos.app.telephony.ResolveContactTool
import com.agentos.core.model.ToolCatalog
import com.agentos.core.tools.ToolRegistry

/**
 * Builds the orchestration engine's [ToolRegistry] from the real Layer 2 executors
 * ([NativeToolExecutors]), wrapping each in a [ToolExecutorAdapter]. This is the whole
 * point of the merge: the classifier/planner/safety-evaluator/executor in `:core` were built
 * against simulated tools; this registry is the one place that gets swapped for real ones.
 *
 * ResolveContactTool is registered directly (not via NativeToolExecutors) since it
 * implements `Tool` itself — see ToolNames.kt. (ResolveMediaProviderTool/PlayMediaExecutor used
 * to be registered the same way here — removed 2026-08-24 along with play_media/play_video, see
 * AGENTOS_FEATURE_BACKLOG.md: only play_archive_media is a reachable playback option now.)
 */
object NativeToolRegistry {
    fun build(appContext: Context): ToolRegistry = ToolRegistry().apply {
        NativeToolExecutors.create(appContext).forEach { (toolName, executor) ->
            val spec = ToolCatalog.specs.getValue(toolName)
            register(ToolExecutorAdapter(name = toolName, spec = spec, executor = executor))
        }
        register(ResolveContactTool(appContext))
        register(com.agentos.core.media.ChooseMusicTool())
    }
}
