package com.agentos.core.health

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Spoken medication schedules ("I take Montec LC every 3 days for my allergy, set an alarm at
 * 5 pm starting today") and the dose-alarm arithmetic behind them. Rules only; the alarm itself
 * is AgentOS's own (AlarmScheduler), re-armed after each dose by [nextDoseMillis].
 */
data class SpokenMedication(
    val name: String,
    val intervalDays: Int,
    val timesPerDay: Int,
    val hour: Int?,
    val minute: Int?,
    val startTomorrow: Boolean,
    val durationDays: Int,
    /** True when no duration was said and [durationDays] is the default. */
    val defaultDuration: Boolean,
    val dose: String?,
    val reason: String?,
)

object MedicationTiming {
    const val DEFAULT_DURATION_DAYS = 30

    private const val NUM = """(\d+|one|two|three|four|five|six|seven|ten|fourteen|thirty)"""
    private val words = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "ten" to 10, "fourteen" to 14, "thirty" to 30)
    private fun n(s: String) = s.toIntOrNull() ?: words[s.lowercase()]

    private val takeName = Regex("""(?i)\b(?:i\s+(?:have\s+to\s+|need\s+to\s+|must\s+)?take|remind\s+me\s+to\s+take|i'?m\s+(?:taking|on))\s+(?:my\s+|a\s+|an\s+|the\s+)?(.+?)(?=\s+(?:every|each|daily|once|twice|thrice|\d+\s*times|on\s+alternate|alternate|weekly|at\s+\d|for\s+(?:my|the|a|\d)|starting|from|tablet|tab\b|capsule|pill|\d+\s*(?:mg|ml|mcg))|[.,;!?]|$)""")
    private val everyN = Regex("""(?i)\bevery\s+$NUM\s+days?\b""")
    private val alternate = Regex("""(?i)\bevery\s+other\s+day\b|\b(?:on\s+)?alternate\s+days\b""")
    private val weekly = Regex("""(?i)\bweekly\b|\bonce\s+a\s+week\b|\bevery\s+week\b""")
    private val daily = Regex("""(?i)\bdaily\b|\bevery\s+day\b|\bonce\s+a\s+day\b|\beach\s+day\b""")
    private val perDay = Regex("""(?i)\b(once|twice|thrice|$NUM\s+times)\s+(?:a|per|each)\s+day\b""")
    private val time = Regex("""(?i)\bat\s+(\d{1,2})(?::(\d{2}))?\s*([ap])\.?\s*m\b|\bat\s+(\d{1,2}):(\d{2})\b""")
    private val duration = Regex("""(?i)\bfor\s+(?:the\s+next\s+)?$NUM\s+(days?|weeks?|months?)\b|\bfor\s+a\s+(week|month)\b""")
    private val doseRx = Regex("""(?i)\b(\d+(?:\.\d+)?\s*(?:mg|ml|mcg|iu))\b|\b(one|two|half|1|2)\s+(tablets?|tabs?|capsules?|pills?|drops?|puffs?)\b""")
    private val reasonRx = Regex("""(?i)\bfor\s+my\s+([a-z][a-z\s-]{2,30}?)(?=[.,;!?]|\s+(?:set|and|remind|at|every|starting)|$)""")
    private val tomorrow = Regex("""(?i)\b(?:starting|from|beginning)\s+tomorrow\b""")

    /** Null unless the text names a medicine *and* how often or when to take it. */
    fun parse(text: String): SpokenMedication? {
        val name = takeName.find(text)?.groupValues?.get(1)?.trim()?.trimEnd('.', ',')?.takeIf { it.isNotBlank() && it.length <= 40 } ?: return null
        val interval = everyN.find(text)?.let { n(it.groupValues[1]) }
            ?: if (alternate.containsMatchIn(text)) 2 else if (weekly.containsMatchIn(text)) 7 else if (daily.containsMatchIn(text)) 1 else null
        val times = perDay.find(text)?.groupValues?.get(1)?.lowercase()?.let {
            when { it == "once" -> 1; it == "twice" -> 2; it == "thrice" -> 3; else -> n(it.substringBefore(' ').trim()) }
        }
        val t = time.find(text)
        if (interval == null && times == null && t == null) return null
        var hour: Int? = null
        var minute: Int? = null
        if (t != null) {
            if (t.groupValues[1].isNotBlank()) {
                var h = t.groupValues[1].toInt()
                val pm = t.groupValues[3].equals("p", true)
                if (pm && h < 12) h += 12
                if (!pm && h == 12) h = 0
                hour = h; minute = t.groupValues[2].ifBlank { "0" }.toInt()
            } else { hour = t.groupValues[4].toInt(); minute = t.groupValues[5].toInt() }
            if (hour !in 0..23 || minute !in 0..59) { hour = null; minute = null }
        }
        val d = duration.find(text)
        val days = d?.let { m ->
            if (m.groupValues[3].isNotBlank()) (if (m.groupValues[3].lowercase() == "week") 7 else 30)
            else (n(m.groupValues[1]) ?: 1) * when (m.groupValues[2].lowercase().trimEnd('s')) { "week" -> 7; "month" -> 30; else -> 1 }
        }
        val dose = doseRx.find(text)?.value
        return SpokenMedication(
            name = name.split(' ').joinToString(" ") { w -> if (w.length <= 3 && w.all { it.isLetter() }) w.uppercase() else w.replaceFirstChar { it.uppercase() } },
            intervalDays = (interval ?: 1).coerceIn(1, 31),
            timesPerDay = (if (hour != null) 1 else times ?: 1).coerceIn(1, 4),
            hour = hour, minute = minute,
            startTomorrow = tomorrow.containsMatchIn(text),
            durationDays = (days ?: DEFAULT_DURATION_DAYS).coerceIn(1, 365),
            defaultDuration = days == null,
            dose = dose,
            reason = reasonRx.find(text)?.groupValues?.get(1)?.trim(),
        )
    }

    /** First dose: today at [hour]:[minute] if that's still ahead (and not [startTomorrow]), else tomorrow. */
    fun firstDoseMillis(nowMillis: Long, hour: Int, minute: Int, startTomorrow: Boolean, zone: ZoneId): Long {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        var day = now.toLocalDate().plusDays(if (startTomorrow) 1 else 0)
        var at = day.atTime(LocalTime.of(hour, minute)).atZone(zone)
        if (!at.isAfter(now)) { day = day.plusDays(1); at = day.atTime(LocalTime.of(hour, minute)).atZone(zone) }
        return at.toInstant().toEpochMilli()
    }

    /**
     * After a dose alarm ends (dismissed — possibly after snoozes that moved its time): the next
     * dose is [intervalDays] after the day of [lastDueMillis], at the dose's own [hour]:[minute],
     * skipping any that are already past.
     */
    fun nextDoseMillis(lastDueMillis: Long, hour: Int, minute: Int, intervalDays: Int, nowMillis: Long, zone: ZoneId): Long {
        var day: LocalDate = Instant.ofEpochMilli(lastDueMillis).atZone(zone).toLocalDate()
        val step = intervalDays.coerceAtLeast(1).toLong()
        while (true) {
            day = day.plusDays(step)
            val at = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
            if (at > nowMillis) return at
        }
    }

    fun describeInterval(intervalDays: Int, timesPerDay: Int): String = when {
        intervalDays == 1 && timesPerDay == 1 -> "every day"
        intervalDays == 1 -> "$timesPerDay times a day"
        intervalDays == 2 -> "every other day"
        intervalDays == 7 -> "once a week"
        else -> "every $intervalDays days"
    }
}
