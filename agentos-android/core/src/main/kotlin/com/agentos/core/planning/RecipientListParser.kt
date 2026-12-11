package com.agentos.core.planning

// Tries the longer, more specific "comma + and" combo first — Java/Kotlin regex alternation is
// ordered, first-match-wins per position, not longest-match — so this must come before the bare
// comma alternative or an Oxford-comma list ("Priya, Rahul, and Karan") would split the comma
// and "and " apart, leaving a stray "and " prefix stuck to the final name. `\s+and\s+` (not
// `\band\b`) requires whitespace on both sides specifically so a name that merely contains "and"
// as a substring (e.g. "Chandra") is never split mid-word.
private val RECIPIENT_SEPARATOR = Regex("""(?i)\s*,\s*and\s+|\s*,\s*|\s+and\s+""")

/**
 * Splits a free-text recipient phrase — "Priya and Rahul", "Priya, Rahul and Karan", "Priya,
 * Rahul, and Karan" (Oxford comma), or a bare "Priya" / raw number — into individual names/
 * numbers, each handed to its own [com.agentos.core.model.ToolNames.RESOLVE_CONTACT] node the
 * same way a single-recipient `send_sms`/`make_call` target already is. See
 * RuleBasedTaskGraphBuilder's `send_sms` case (group send, 2026-09-01) for why this lives here
 * rather than in the classifier: the existing send_sms rules already capture the whole recipient
 * phrase into one "target" slot unmodified (nothing about them needed to change) — this is a
 * planning-time parse of that phrase, same role [DateTimePhraseParser] plays for `calendar_write`'s
 * "when" slot, not a classify-time one like [com.agentos.core.classify.ArchiveFacetParser].
 */
fun parseRecipients(raw: String): List<String> =
    raw.split(RECIPIENT_SEPARATOR).map { it.trim() }.filter { it.isNotBlank() }
