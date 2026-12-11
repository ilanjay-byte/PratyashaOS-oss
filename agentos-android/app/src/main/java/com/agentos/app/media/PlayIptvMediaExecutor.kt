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
 * Real live TV/radio streaming via iptv-org's own public, DRM-free (Unlicense) catalog of
 * user-submitted stream URLs (github.com/iptv-org/iptv) — a second real playback source
 * alongside archive.org, same "curated menu, not free-text guessing" shape
 * [PlayArchiveMediaExecutor] uses for it. category/country/language are fixed, verified menus
 * (see IptvConnector.search / com.agentos.core.model.IptvCatalog); channelName is free text
 * matched within whichever of those actually drove the network fetch. At least one of
 * category/country/language must resolve, or IptvConnector#search fails cleanly —
 * channelName alone isn't enough to pick a source playlist (unlike archive.org's single
 * global Solr search, iptv-org only publishes one playlist file per facet, no catalog-wide
 * free-text endpoint — see IptvConnector's kdoc).
 */
class PlayIptvMediaExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.PLAY_IPTV_MEDIA,
        appContext = appContext,
    ) {
        val category = (parameters["category"] as? ParamValue.StringValue)?.value
        val country = (parameters["country"] as? ParamValue.StringValue)?.value
        val language = (parameters["language"] as? ParamValue.StringValue)?.value
        val channelName = (parameters["channelName"] as? ParamValue.StringValue)?.value
        val mediaType = (parameters["mediaType"] as? ParamValue.StringValue)?.value ?: "video"

        val connector = IptvConnector.get(JamendoConnector.get(appContext), PixabayConnector.get(appContext))
        val channel = connector.search(category, country, language, channelName, mediaType)
            ?: error(
                "No IPTV results for " +
                    listOfNotNull(
                        category, country?.let { "country=$it" }, language?.let { "language=$it" }, channelName?.let { "channel=$it" },
                    ).joinToString(", ").ifBlank { "your request" } +
                    ".",
            )
        connector.play(channel, mediaType)
        mapOf(
            "title" to channel.name.asParam(),
            "category" to (channel.groupTitle ?: "").asParam(),
            "mediaType" to mediaType.asParam(),
        )
    }
}
