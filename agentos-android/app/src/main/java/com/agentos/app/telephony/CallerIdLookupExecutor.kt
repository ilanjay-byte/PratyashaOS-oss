package com.agentos.app.telephony

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Caller ID from what's on the phone: whether the number is a saved contact, and whether it's on
 * the user's own block list (SpamListStore). No network.
 *
 * Until 2026-12-04 this also asked Numverify for carrier/line type/location. Numverify's free
 * tier is plain HTTP only, so the API key and the number being looked up crossed the network in
 * the clear and the reply could be spoofed. It was removed in the security pass, along with the
 * app's only cleartext-traffic exception. (The key was never configured on the F34, so nothing
 * that ran there changed.)
 */
class CallerIdLookupExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.CALLER_ID_LOOKUP, appContext) {
        val number = (parameters["number"] as? ParamValue.StringValue)?.value
            ?: error("missing 'number' parameter")

        val contactName = runCatching { com.agentos.app.native.executors.ContactsLookup.queryByNumber(appContext, number) }.getOrNull()
        val isKnownSpam = SpamListStore.isBlocked(appContext, number)

        buildMap {
            put("number", number.asParam())
            put("isKnownSpam", isKnownSpam.asParam())
            contactName?.let { put("contactName", it.asParam()) }
        }
    }
}
