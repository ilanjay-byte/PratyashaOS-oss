package com.agentos.app.telephony

import android.Manifest
import android.content.Context
import com.agentos.app.native.PermissionGate
import com.agentos.app.native.executors.ContactsLookup
import com.agentos.core.model.ClarificationOption
import com.agentos.core.model.Tool
import com.agentos.core.model.ToolCallResult
import com.agentos.core.model.ToolCatalog
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Node 1 of the `make_call` graph — mirrors ResolveMediaProviderTool: implements
 * `Tool` directly (not via ToolExecutorAdapter, which flattens any ListValue result
 * down to a bare count) since it needs ToolOutcome.NeedsClarification when multiple
 * contacts match. MakeCallExecutor (node 2) is untouched — same CONFIRM gate as
 * before, it just now receives its `number` via the context-merge from this node
 * instead of directly from the classified intent's slot.
 *
 * Also flags a real emergency number ("isEmergencyNumber", via EmergencyNumbers) in its
 * result — RuleBasedSafetyEvaluator reads that flag off the same context-merge to bypass
 * make_call's CONFIRM gate for it. Checked on the two paths a real phone number can reach here
 * from (the raw-number path below, and a single resolved-contact match); not on the
 * disambiguation branch further down — that's a fuzzy name match against saved contacts, not a
 * number the user spoke or dialed directly, so it isn't the case this bypass exists for.
 *
 * Also flows "contactId" (the real ContactsContract.RawContacts row id) through both
 * contact-match paths — not the raw-number path, which never resolved to an actual saved
 * contact row — for delete_contact/update_contact's task graphs, which depend on this same
 * node exactly like make_call/send_sms do.
 */
class ResolveContactTool(private val appContext: Context) : Tool {
    override val name: String = ToolNames.RESOLVE_CONTACT
    override val spec = ToolCatalog.specs.getValue(ToolNames.RESOLVE_CONTACT)

    override fun describe(params: Map<String, String>): String = "Find \"${params["target"]}\""

    override suspend fun execute(params: Map<String, String>): ToolOutcome {
        val target = params["target"] ?: return ToolOutcome.Failure("No name or number given.")

        if (looksLikePhoneNumber(target)) {
            val details = mapOf("number" to target, "isEmergencyNumber" to EmergencyNumbers.isEmergency(appContext, target).toString())
            return ToolOutcome.Success(ToolCallResult(summary = target, details = details))
        }

        if (PermissionGate.missing(appContext, listOf(Manifest.permission.READ_CONTACTS)).isNotEmpty()) {
            return ToolOutcome.Failure("Contacts permission isn't granted.")
        }

        val matches = withContext(Dispatchers.IO) { ContactsLookup.query(appContext, target) }
        if (matches.isEmpty()) {
            // Speech recognition often mishears names ("Ellen J Raman" for "Ilan Jayaraman"):
            // offer sound-alike contacts to pick from — never call or text one on a guess.
            val everyone = withContext(Dispatchers.IO) { ContactsLookup.query(appContext, "") }
            val near = com.agentos.core.contacts.NameMatcher.closest(target, everyone.map { it.name })
            val options = everyone.filter { it.name in near }.sortedBy { near.indexOf(it.name) }.take(5)
            if (options.isNotEmpty()) {
                return ToolOutcome.NeedsClarification(
                    prompt = "I couldn't find \"$target\". Did you mean…",
                    options = options.map { match ->
                        ClarificationOption(
                            id = match.number, label = match.name, detail = maskNumber(match.number),
                            params = mapOf("number" to match.number, "name" to match.name, "contactId" to match.id.toString()),
                        )
                    },
                )
            }
        }
        return when {
            matches.isEmpty() -> ToolOutcome.Failure("No contact found for \"$target\".")
            matches.size == 1 -> {
                val only = matches.single()
                val details = mapOf(
                    "number" to only.number,
                    "name" to only.name,
                    "contactId" to only.id.toString(),
                    "isEmergencyNumber" to EmergencyNumbers.isEmergency(appContext, only.number).toString(),
                )
                ToolOutcome.Success(ToolCallResult(summary = only.name, details = details))
            }
            else -> ToolOutcome.NeedsClarification(
                prompt = "Which $target?",
                options = matches.map { match ->
                    ClarificationOption(
                        id = match.number,
                        label = match.name,
                        detail = maskNumber(match.number),
                        params = mapOf("number" to match.number, "name" to match.name, "contactId" to match.id.toString()),
                    )
                },
            )
        }
    }
}

/** Digits/+/-/()/space/. punctuation only, at least 3 digits — matches the
 *  rule-based, regex-first style already used throughout classify/plan; no ML
 *  needed to tell "9876543210" apart from "Priya Menon". */
fun looksLikePhoneNumber(text: String): Boolean {
    val stripped = text.filterNot { it.isWhitespace() || it in "+-()." }
    return stripped.isNotEmpty() && stripped.length >= 3 && stripped.all { it.isDigit() }
}

private fun maskNumber(number: String): String =
    if (number.length > 4) "•".repeat(number.length - 4) + number.takeLast(4) else number
