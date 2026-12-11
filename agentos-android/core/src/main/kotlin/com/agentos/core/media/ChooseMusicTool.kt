package com.agentos.core.media

import com.agentos.core.model.ClarificationOption
import com.agentos.core.model.Tool
import com.agentos.core.model.ToolCatalog
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolOutcome

/**
 * "play a song" is ambiguous — ask instead of failing (Ilan, 2026-11-06). Placed before
 * play_archive_media by the planner when the request names no genre/artist/mood; the chosen
 * option's `category` reaches the play node by context-merge. Pure, no Android.
 */
class ChooseMusicTool : Tool {
    override val name = ToolNames.CHOOSE_MUSIC
    override val spec = ToolCatalog.specs.getValue(ToolNames.CHOOSE_MUSIC)
    override fun describe(params: Map<String, String>) =
        if (params["mediaType"] == "video") "Ask what kind of video to play" else "Ask what kind of music to play"

    override suspend fun execute(params: Map<String, String>): ToolOutcome = if (params["mediaType"] == "video") {
        ToolOutcome.NeedsClarification(
            prompt = "What would you like to watch?",
            options = MusicQuery.VIDEO_CHOICES.map { (label, category, detail) ->
                ClarificationOption(id = category, label = label, detail = detail, params = mapOf("category" to category))
            },
        )
    } else {
        ToolOutcome.NeedsClarification(
            prompt = "What would you like to listen to?",
            options = MusicQuery.CHOICES.map { (label, category, detail) ->
                ClarificationOption(id = category, label = label, detail = detail, params = mapOf("category" to category))
            },
        )
    }
}
