package com.agentos.core.planning

import java.util.Calendar
import java.util.TimeZone

/** [startMillis]/[endMillis] are a 1-hour event starting at the parsed time. [remainingText] is
 *  the input with the matched date/time words stripped out — what's left is the actual title. */
data class ParsedEventTime(val startMillis: Long, val endMillis: Long, val remainingText: String)

/**
 * Rule-based date/time phrase extraction for calendar_write — deliberately narrow, same
 * regex-first philosophy as [com.agentos.core.classify.RuleBasedIntentClassifier], not a
 * general NLU date parser. Recognizes "today"/"tomorrow", a day-of-week name (optionally
 * prefixed "next"), and a time clause "at H[:MM][am|pm]" (same hour/meridiem normalization
 * RuleBasedIntentClassifier's own set_alarm rule already does). [parse] returns null when the
 * text contains neither — calendar_write's task-graph case falls back to "starting now" only in
 * that genuinely-unspecified case, not as a silent default that overrides an explicit date/time
 * the user actually said (the bug this exists to fix — see AGENTOS_FEATURE_BACKLOG.md).
 *
 * Day-of-week convention, since it's genuinely ambiguous even among real assistants and needs
 * *a* documented answer: a bare day name ("Friday") means its next occurrence, today included
 * if today is that day; "next Friday" always skips today even when today is Friday, landing a
 * full week later.
 */
object DateTimePhraseParser {
    private val dayNames = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
    private val dateWordRegex = Regex("""(?i)\b(today|tomorrow|(?:next\s+)?(?:sunday|monday|tuesday|wednesday|thursday|friday|saturday))\b""")
    private val timeRegex = Regex("""(?i)\bat\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""")

    // Time-of-day used when a date word was found but no explicit time was — e.g. "add dentist
    // tomorrow to my calendar" with no "at ...". Not used when neither is found at all (see
    // parse's early return).
    private const val DEFAULT_HOUR = 9

    fun parse(text: String, nowMillis: Long, zone: TimeZone = TimeZone.getDefault()): ParsedEventTime? {
        val dateMatch = dateWordRegex.find(text)
        val timeMatch = timeRegex.find(text)
        if (dateMatch == null && timeMatch == null) return null

        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }

        dateMatch?.let { m ->
            val word = m.groupValues[1].lowercase()
            when (word) {
                "today" -> {}
                "tomorrow" -> cal.add(Calendar.DAY_OF_YEAR, 1)
                else -> {
                    val isNext = word.startsWith("next")
                    val dayName = word.removePrefix("next").trim()
                    val targetDow = dayNames.indexOf(dayName) + 1 // Calendar.SUNDAY == 1
                    var daysAhead = (targetDow - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7
                    if (isNext && daysAhead == 0) daysAhead = 7
                    cal.add(Calendar.DAY_OF_YEAR, daysAhead)
                }
            }
        }

        var hour = DEFAULT_HOUR
        var minute = 0
        timeMatch?.let { m ->
            hour = m.groupValues[1].toInt()
            minute = m.groupValues[2].ifBlank { "0" }.toInt()
            val meridiem = m.groupValues[3].lowercase()
            if (meridiem == "pm" && hour < 12) hour += 12
            if (meridiem == "am" && hour == 12) hour = 0
        }
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        val start = cal.timeInMillis
        val end = start + 60 * 60 * 1000
        val remaining = text.replace(dateWordRegex, "").replace(timeRegex, "").replace(Regex("""\s+"""), " ").trim()
        return ParsedEventTime(start, end, remaining)
    }
}
