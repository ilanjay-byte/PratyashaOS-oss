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
 * "What genre of music is available in Tamil" — a real, live-sampled answer
 * (ArchiveOrgConnector#queryGenres), not a fabricated taxonomy; see its kdoc for why
 * archive.org's own faceting isn't usable here. Read-only, single tool call, same
 * plain-ToolExecutor shape as CallLogQueryExecutor/MessageLogQueryExecutor.
 */
class MediaGenreQueryExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.ARCHIVE_GENRE_QUERY,
        appContext = appContext,
    ) {
        val language = (parameters["language"] as? ParamValue.StringValue)?.value
            ?: error("missing 'language' parameter")

        val connector = ArchiveOrgConnector.get(JamendoConnector.get(appContext), PixabayConnector.get(appContext))
        val tags = connector.queryGenres(language) ?: error("\"$language\" isn't a language AgentOS's archive.org browsing recognizes yet.")
        mapOf(
            "tags" to ParamValue.ListValue(tags.map { it.asParam() }),
            "count" to tags.size.asParam(),
        )
    }
}
