package com.agentos.app.native.executors

import android.Manifest
import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** ContactsContract query — see AgentOS Tool Registry.dc.html. A blank "query" (the bare
 *  "list"/"show my contacts" phrasing, as opposed to "find X in my contacts") isn't a special
 *  case here — ContactsLookup.query already returns every contact, unfiltered, when its own
 *  query string is blank. */
class ReadContactsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.READ_CONTACTS,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.READ_CONTACTS),
    ) {
        val query = (parameters["query"] as? ParamValue.StringValue)?.value.orEmpty()
        val matches = withContext(Dispatchers.IO) { ContactsLookup.query(appContext, query) }
        mapOf(
            "matches" to ParamValue.ListValue(
                matches.map {
                    ParamValue.StructValue(
                        mapOf("id" to it.id.asParam(), "name" to it.name.asParam(), "number" to it.number.asParam()),
                    )
                },
            ),
            "count" to matches.size.asParam(),
        )
    }
}
