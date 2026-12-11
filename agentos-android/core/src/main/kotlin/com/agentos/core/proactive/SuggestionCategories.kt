package com.agentos.core.proactive

/**
 * AGENTOS_PROACTIVE_BACKLOG.md item 12 — the user-facing names of the proactive SUGGEST
 * categories, so "stop suggesting workouts" / "what have I muted" can work by voice. Category
 * strings are each feature's own (app layer); several are per-item — `"<base>:<key>"` per
 * merchant, place or event — and a spoken mute names the whole feature (the base).
 */
data class SuggestionCategory(
    /** The feature's category string, or the prefix of its per-item categories. */
    val key: String,
    /** How the user hears it: "workout suggestions". */
    val label: String,
    /** Words that pick this category out of a sentence. */
    val keywords: Regex,
    /** Per-item categories ("<key>:<item>") exist for this feature. */
    val perItem: Boolean = false,
)

object SuggestionCategories {
    val ALL: List<SuggestionCategory> = listOf(
        SuggestionCategory("workout_recommendation", "workout suggestions", Regex("""(?i)\b(?:workouts?|exercis\w*|fitness|training)\b""")),
        SuggestionCategory("health_precaution", "medication precaution cards", Regex("""(?i)\bprecautions?\b""")),
        SuggestionCategory("medicine_schedule", "medicine reminder suggestions", Regex("""(?i)\b(?:medicines?|medications?|prescriptions?|pills?|tablets?|doses?)\b""")),
        SuggestionCategory("document_event", "calendar suggestions from scanned documents", Regex("""(?i)\b(?:documents?|scans?|scanned|letters?|invitations?)\b""")),
        SuggestionCategory("day_ahead_schedule", "calendar event reminders", Regex("""(?i)\b(?:calendar|schedule|events?|meetings?|day[\s-]ahead)\b""")),
        SuggestionCategory("parking_spot_memory", "parking spot suggestions", Regex("""(?i)\bpark(?:ing|ed)?\b""")),
        SuggestionCategory("contact_context_briefing", "caller briefings", Regex("""(?i)\b(?:callers?|briefings?|contacts?)\b""")),
        SuggestionCategory("subscription_watch", "subscription alerts", Regex("""(?i)\b(?:subscriptions?|recurring|charges?|payments?|bills?)\b"""), perItem = true),
        SuggestionCategory("travel_routing", "leave-now and travel alerts", Regex("""(?i)\b(?:travel|traffic|leave[\s-]now|leaving|routes?|routing|commute|drive)\b"""), perItem = true),
        SuggestionCategory("frequent_destination", "place-naming suggestions", Regex("""(?i)\b(?:places?|destinations?|locations?)\b"""), perItem = true),
    )

    /** The feature part of a category string ("subscription_watch:VK-HDFC" → "subscription_watch"). */
    fun base(category: String): String = category.substringBefore(':')

    fun byKey(category: String): SuggestionCategory? = ALL.firstOrNull { it.key == base(category) }

    /** First category whose keywords appear in [phrase]. More specific ones are listed first in [ALL]. */
    fun match(phrase: String?): SuggestionCategory? = phrase?.let { p -> ALL.firstOrNull { it.keywords.containsMatchIn(p) } }

    /** Spoken name for a stored category, including the item for a per-item one. */
    fun describe(category: String): String {
        val c = byKey(category) ?: return category.replace('_', ' ')
        val item = category.substringAfter(':', "").takeIf { it.isNotBlank() } ?: return c.label
        return when (c.key) {
            "subscription_watch" -> "subscription alerts from $item"
            "frequent_destination" -> "the place-naming suggestion near ${item.replace('_', ',')}"
            "travel_routing" -> "a travel alert for one event"
            else -> "${c.label} ($item)"
        }
    }

    /** "workout suggestions and caller briefings" — or null when nothing is muted. */
    fun summarize(muted: Collection<String>): String? {
        val names = muted.sorted().map(::describe).distinct()
        return when (names.size) {
            0 -> null
            1 -> names[0]
            else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
        }
    }
}
