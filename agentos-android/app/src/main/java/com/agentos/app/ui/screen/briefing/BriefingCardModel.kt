package com.agentos.app.ui.screen.briefing

import com.agentos.app.data.ScheduledIntentEntity
import com.agentos.app.proactive.ScheduledIntentScheduler

/**
 * How a pending suggestion reads as a "Needs you" card (2026-12-04 look-and-feel pass, direction
 * A "Briefing"): a coloured kicker, a serif title, the rest as body text, and named buttons in
 * place of the old ✓ / ✕ icons.
 *
 * Built from the stored [ScheduledIntentEntity.description] and category, so cards already in
 * the database render the new way with no migration. If a description doesn't match the
 * expected shape, the whole text becomes the title: the card stays readable, just plainer.
 */
data class BriefingCardModel(
    val kicker: String,
    val tone: Tone,
    val title: String,
    val body: String?,
    /** Label of the approve button. Null when the card is answered with [answers] instead. */
    val primaryLabel: String?,
    val answers: List<Answer> = emptyList(),
) {
    enum class Tone { URGENT, HEALTH, NEUTRAL }

    /**
     * A tap-to-answer chip (from direction B). [completion] is appended to the card's pre-fill
     * sentence. [submit] sends the finished sentence; false puts it in the input bar so the user
     * can finish it ("Other…", or when a second detail is still missing).
     */
    data class Answer(val label: String, val completion: String, val submit: Boolean)
}

private val LEAVE_BY = Regex("""^(.*?): leave by (\d{1,2}:\d{2}\s?[AP]M)\s*[—-]\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
private val APPROVE_SENTENCE = Regex("""\s*Approve to [^.]*\.\s*""")
private val MED_CARD = Regex("""^Set daily reminders for (.+?), (\d+)x/day for (\d+) days\?\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
private const val ASK_TAIL = "Check the prescription, then tell me."

fun briefingCardModel(s: ScheduledIntentEntity): BriefingCardModel {
    val text = s.description.trim()
    val category = s.category.substringBefore(':')
    return when (category) {
        "travel_routing" -> travelCard(text)
        "medicine_schedule" -> medicineCard(text, ScheduledIntentScheduler.askPrefill(s.triggerParams))
        "day_ahead_schedule" -> BriefingCardModel("TODAY'S CALENDAR", BriefingCardModel.Tone.NEUTRAL, text, null, "Set reminder")
        "parking_spot_memory" -> BriefingCardModel("PARKING", BriefingCardModel.Tone.NEUTRAL, text, null, "Save spot")
        "frequent_destination" -> split("PLACES", BriefingCardModel.Tone.NEUTRAL, text, "Yes")
        "subscription_watch" -> split("SUBSCRIPTION", BriefingCardModel.Tone.NEUTRAL, text, "Yes")
        "contact_context_briefing" -> split("BEFORE YOU TALK", BriefingCardModel.Tone.NEUTRAL, text, "OK")
        "workout_recommendation" -> split("TODAY'S WORKOUT", BriefingCardModel.Tone.HEALTH, text, "Plan it")
        else -> split("SUGGESTION", BriefingCardModel.Tone.NEUTRAL, text, "Yes")
    }
}

private fun travelCard(text: String): BriefingCardModel {
    val m = LEAVE_BY.find(text) ?: return split("LEAVE SOON", BriefingCardModel.Tone.URGENT, text, "Set leave alarm")
    val (event, leaveBy, rest) = m.destructured
    val withWorkout = rest.contains("add it to your calendar")
    val body = rest.replace(APPROVE_SENTENCE, " ").trim()
    return BriefingCardModel(
        kicker = "LEAVE BY ${leaveBy.uppercase()}",
        tone = BriefingCardModel.Tone.URGENT,
        title = event.trim(),
        body = body.replaceFirstChar { it.uppercase() }.ifBlank { null },
        primaryLabel = if (withWorkout) "Plan it all" else "Set leave alarm",
    )
}

private fun medicineCard(text: String, prefill: String?): BriefingCardModel {
    if (prefill != null) {
        // "Amoxicillin 500 MG for 7 days: I couldn't read how many times a day. Check the prescription, then tell me."
        val what = text.substringBefore(':').trim()
        val problem = text.substringAfter(':', "").replace(ASK_TAIL, "").replace("Check the prescription, then tap ✓ to tell me.", "").trim()
        val prefix = prefill.trimEnd()
        val answers = when {
            prefix.endsWith(" for") -> listOf(5, 7, 10).map { BriefingCardModel.Answer("$it days", "$prefix $it days", true) } +
                BriefingCardModel.Answer("Other…", "$prefix ", false)
            prefix.endsWith(",") -> frequencies.map { (label, phrase) -> BriefingCardModel.Answer(label, "$prefix $phrase", true) } +
                BriefingCardModel.Answer("Other…", "$prefix ", false)
            // Neither read: the chip fills how often, and the user still types how long.
            else -> frequencies.map { (label, phrase) -> BriefingCardModel.Answer(label, "$prefix $phrase for ", false) } +
                BriefingCardModel.Answer("Other…", "$prefix ", false)
        }
        return BriefingCardModel(
            kicker = "PRESCRIPTION · CHECK",
            tone = BriefingCardModel.Tone.HEALTH,
            title = what,
            body = listOf(problem, "Check the prescription, then pick:").filter { it.isNotBlank() }.joinToString(" "),
            primaryLabel = null,
            answers = answers,
        )
    }
    val m = MED_CARD.find(text) ?: return split("PRESCRIPTION", BriefingCardModel.Tone.HEALTH, text, "Set reminders")
    val (what, times, days, tail) = m.destructured
    val often = when (times) { "1" -> "Once a day"; "2" -> "Twice a day"; else -> "$times times a day" }
    return BriefingCardModel(
        kicker = "PRESCRIPTION",
        tone = BriefingCardModel.Tone.HEALTH,
        title = what.trim(),
        body = "$often for $days days. ${tail.trim()}".trim(),
        primaryLabel = "Set reminders",
    )
}

private val frequencies = listOf("Once a day" to "once a day", "Twice" to "twice a day", "3 times" to "3 times a day")

/** First sentence as the title, the rest as body. */
private fun split(kicker: String, tone: BriefingCardModel.Tone, text: String, primary: String): BriefingCardModel {
    val cut = Regex("""(?<=[.?!])\s+|\n+""").find(text)
    val title = cut?.let { text.substring(0, it.range.first) } ?: text
    val body = cut?.let { text.substring(it.range.last + 1).trim() }?.ifBlank { null }
    return BriefingCardModel(kicker, tone, title.trim(), body, primary)
}

/** "11:12 AM" from a leave-now card, for the today strip. */
fun leaveByLabel(s: ScheduledIntentEntity): String? =
    if (s.category.startsWith("travel_routing")) LEAVE_BY.find(s.description)?.groupValues?.get(2) else null
