package com.agentos.app.media

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * archive.org content is DRM-free like Jamendo/Pixabay, and category/language are fixed,
 * curated menus (see ArchiveOrgConnector.CATEGORIES / com.agentos.core.model.ARCHIVE_LANGUAGES)
 * rather than free text — so unlike play_media, there's no provider clarification step needed:
 * a plain ToolExecutor is enough, same reasoning PlayVideoExecutor documents for Pixabay.
 * category/language/composer/format are all optional — ArchiveFacetParser may produce any
 * combination from a single utterance (see RuleBasedIntentClassifier); at least one of
 * category/language/composer must resolve, or ArchiveOrgConnector#search fails cleanly.
 */
class PlayArchiveMediaExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.PLAY_ARCHIVE_MEDIA,
        appContext = appContext,
    ) {
        val category = (parameters["category"] as? ParamValue.StringValue)?.value
        val language = (parameters["language"] as? ParamValue.StringValue)?.value
        val composer = (parameters["composer"] as? ParamValue.StringValue)?.value
        val format = (parameters["format"] as? ParamValue.StringValue)?.value
        val mediaType = (parameters["mediaType"] as? ParamValue.StringValue)?.value ?: "music"

        val jamendo = JamendoConnector.get(appContext)
        val connector = ArchiveOrgConnector.get(jamendo, PixabayConnector.get(appContext))
        // Free-text music ("Michael Jackson", "melody") that isn't one of archive.org's curated
        // genres: the on-device model routes "play X songs" here with X in `category`, which used
        // to fail outright ("No archive.org results for Michael Jackson"). Try Jamendo's catalog;
        // if no track really matches, say plainly what the free catalogs can't play.
        val freeText = mediaType == "music" && category != null && language == null && composer == null &&
            ArchiveOrgConnector.CATEGORIES.getValue("music")[category.lowercase()] == null
        if (freeText) {
            // A song the user has on the phone wins over the online catalogs: "play Oru Kana"
            // plays their FLAC, not a Jamendo near-miss. No match (or no permission) falls through.
            runCatching { LocalMusicExecutor.playLocal(appContext, category!!) }.getOrNull()?.let { return@executeGuarded it }
            val query = com.agentos.core.media.MusicQuery.clean(category!!)
            val track = jamendo.searchText(query)
            if (track != null) {
                jamendo.play(track)
                return@executeGuarded mapOf(
                    "title" to track.name.asParam(), "creator" to track.artistName.asParam(),
                    "mediaType" to "music".asParam(), "format" to "mp3".asParam(), "formatFallback" to false.asParam(),
                    "source" to "Jamendo".asParam(),
                )
            }
            error(
                "\"$category\" isn't in the free music catalogs AgentOS plays from (archive.org and Jamendo carry " +
                    "Creative Commons music, not commercial releases). Try a genre — jazz, rock, classical, electronic, pop — or a mood",
            )
        }
        val item = connector.search(category, language, composer, format, mediaType)
            ?: error(
                "No archive.org results for " +
                    listOfNotNull(category, language?.let { "language=$it" }, composer?.let { "composer=$it" }).joinToString(", ").ifBlank { "your request" } +
                    ".",
            )
        connector.play(item, mediaType)
        mapOf(
            "title" to item.title.asParam(),
            "creator" to item.creator.asParam(),
            "mediaType" to mediaType.asParam(),
            "format" to item.format.asParam(),
            "formatFallback" to item.formatFallback.asParam(),
        )
    }
}
