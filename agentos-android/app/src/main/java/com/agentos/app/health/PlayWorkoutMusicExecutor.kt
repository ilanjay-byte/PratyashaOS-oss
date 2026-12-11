package com.agentos.app.health

import android.content.Context
import android.util.Log
import com.agentos.app.media.ArchiveOrgConnector
import com.agentos.app.media.JamendoConnector
import com.agentos.app.media.PixabayConnector
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.health.WorkoutMusic
import com.agentos.core.health.WorkoutType
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Health → media compound demo: music for the workout start_workout just began (its "type"
 * output arrives here by context-merge). Jamendo mood + tempo search when a client_id is
 * configured; otherwise — or if Jamendo finds nothing — archive.org netlabel music by genre.
 */
class PlayWorkoutMusicExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.PLAY_WORKOUT_MUSIC, appContext) {
            val type = WorkoutType.parse((parameters["type"] as? ParamValue.StringValue)?.value)
            val jamendo = JamendoConnector.get(appContext)
            val mood = WorkoutMusic.jamendoFor(type)
            val track = if (jamendo.isConfigured) runCatching { jamendo.searchByMood(mood.tags, mood.speeds) }
                .onFailure { Log.w("PlayWorkoutMusic", "Jamendo search failed", it) }.getOrNull() else null
            if (track != null) {
                jamendo.play(track)
                return@executeGuarded mapOf(
                    "title" to track.name.asParam(), "creator" to track.artistName.asParam(),
                    "source" to "Jamendo".asParam(), "mood" to mood.label.asParam(),
                )
            }
            val archive = ArchiveOrgConnector.get(jamendo, PixabayConnector.get(appContext))
            val category = WorkoutMusic.categoryFor(type)
            val item = archive.search(category, null, null, null, "music") ?: error("Couldn't find any workout music right now")
            archive.play(item, "music")
            mapOf(
                "title" to item.title.asParam(), "creator" to item.creator.asParam(),
                "source" to "archive.org".asParam(), "mood" to category.removeSuffix(" workout").asParam(),
            )
        }
}
