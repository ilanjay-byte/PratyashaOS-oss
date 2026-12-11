package com.agentos.core.camera

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Camera compound demo: what a scanned page is, and so which service it goes to next.
 *  - PRESCRIPTION → the existing medicine-reminder flow (MedicineScheduleMemory SUGGEST cards)
 *  - EVENT        → an "add to calendar" SUGGEST card (calendar_write)
 *  - TEXT         → shown and kept in the gallery's Scans album
 * Rules only, over OCR text. Code-owned: nothing here is model output.
 */
enum class DocumentKind { PRESCRIPTION, EVENT, TEXT }

data class DocumentEvent(val title: String, val startMillis: Long, val endMillis: Long, val hasTime: Boolean)

data class DocumentReading(val kind: DocumentKind, val event: DocumentEvent? = null, val lineCount: Int, val preview: String)

object DocumentReader {
    /** Rx header, dosage forms and frequency shorthands seen on Indian prescriptions. */
    private val rxSignals = listOf(
        Regex("""(?i)\brx\b|℞"""),
        Regex("""(?i)\b(?:tab|tabs|tablet|cap|caps|capsule|syp|syrup|inj|ointment|drops)\b\.?"""),
        Regex("""(?i)\b\d+(?:\.\d+)?\s*(?:mg|mcg|ml|iu)\b"""),
        Regex("""(?i)\b(?:od|bd|bid|tds|tid|qid|hs|sos|1-0-1|1-1-1|0-0-1|1-0-0)\b"""),
        Regex("""(?i)\b(?:once|twice|thrice)\s+(?:a\s+)?(?:day|daily)\b|\b(?:before|after)\s+(?:food|meals?|breakfast|dinner)\b"""),
        Regex("""(?i)\b(?:dr\.?|doctor|mbbs|md|clinic|hospital|patient)\b"""),
    )

    fun read(text: String, nowMillis: Long, zone: ZoneId): DocumentReading {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val preview = lines.take(3).joinToString(" · ").take(140)
        val rxScore = rxSignals.count { it.containsMatchIn(text) }
        if (rxScore >= 3) return DocumentReading(DocumentKind.PRESCRIPTION, null, lines.size, preview)
        val event = findEvent(lines, nowMillis, zone)
        if (event != null) return DocumentReading(DocumentKind.EVENT, event, lines.size, preview)
        return DocumentReading(DocumentKind.TEXT, null, lines.size, preview)
    }

    private val months = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
    )
    private const val MONTH = """(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"""
    // 12/11/2026, 12-11-26, 12.11.2026 — day first (India).
    private val numericDate = Regex("""\b(\d{1,2})[/.\-](\d{1,2})[/.\-](\d{2}|\d{4})\b""")
    // 12 Nov 2026, 12th November, 12 Nov
    private val dayMonth = Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?$MONTH\.?,?\s*(\d{4})?\b""")
    // Nov 12, 2026 / November 12th
    private val monthDay = Regex("""(?i)\b$MONTH\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s*(\d{4})?\b""")
    // 10:30 AM, 10.30am, 4 pm, 18:00
    private val time12 = Regex("""(?i)\b(\d{1,2})(?:[:.](\d{2}))?\s*([ap])\.?\s*m\b\.?""")
    private val time24 = Regex("""\b([01]?\d|2[0-3]):([0-5]\d)\b""")

    internal fun findDate(text: String, today: LocalDate): LocalDate? {
        fun year(raw: String?, month: Int, day: Int): Int {
            val y = raw?.toIntOrNull() ?: return if (LocalDate.of(today.year, month, day.coerceAtMost(28)).isBefore(today.minusDays(1))) today.year + 1 else today.year
            return if (y < 100) 2000 + y else y
        }
        fun safe(y: Int, m: Int, d: Int) = runCatching { LocalDate.of(y, m, d) }.getOrNull()
        numericDate.find(text)?.let { m ->
            val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt()
            if (mo in 1..12) safe(year(m.groupValues[3], mo, d), mo, d)?.let { return it }
        }
        dayMonth.find(text)?.let { m ->
            val mo = months.getValue(m.groupValues[2].lowercase().take(if (m.groupValues[2].lowercase().startsWith("sept")) 4 else 3))
            val d = m.groupValues[1].toInt()
            safe(year(m.groupValues[3].ifBlank { null }, mo, d), mo, d)?.let { return it }
        }
        monthDay.find(text)?.let { m ->
            val mo = months.getValue(m.groupValues[1].lowercase().take(if (m.groupValues[1].lowercase().startsWith("sept")) 4 else 3))
            val d = m.groupValues[2].toInt()
            safe(year(m.groupValues[3].ifBlank { null }, mo, d), mo, d)?.let { return it }
        }
        return null
    }

    internal fun findTime(text: String): LocalTime? {
        time12.find(text)?.let { m ->
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifBlank { "0" }.toInt()
            if (h !in 1..12 || min > 59) return@let
            val pm = m.groupValues[3].equals("p", ignoreCase = true)
            if (pm && h < 12) h += 12
            if (!pm && h == 12) h = 0
            return LocalTime.of(h, min)
        }
        time24.find(text)?.let { m -> return LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()) }
        return null
    }

    /** A future (or today's, still to come) date on the page; its time if one is printed. */
    private fun findEvent(lines: List<String>, nowMillis: Long, zone: ZoneId): DocumentEvent? {
        val now = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)
        val text = lines.joinToString("\n")
        val date = findDate(text, now.toLocalDate()) ?: return null
        if (date.isBefore(now.toLocalDate()) || date.isAfter(now.toLocalDate().plusYears(2))) return null
        val time = findTime(text)
        val start = LocalDateTime.of(date, time ?: LocalTime.of(9, 0)).atZone(zone)
        if (time != null && start.isBefore(now)) return null
        val title = titleFrom(lines)
        val startMs = start.toInstant().toEpochMilli()
        return DocumentEvent(title, startMs, startMs + 60 * 60_000L, time != null)
    }

    /** The first line that reads like a heading: has letters, isn't a date/time/number line. */
    internal fun titleFrom(lines: List<String>): String {
        val dateish = Regex("""(?i)\d{1,2}[/.\-]\d{1,2}|\b\d{1,2}\s*[ap]\.?m\b|\d{1,2}:\d{2}|\b(?:date|time|venue|address|phone|tel|mob)\b""")
        return lines.firstOrNull { l -> l.count { it.isLetter() } >= 4 && !dateish.containsMatchIn(l) && l.length <= 60 }
            ?.trim(' ', ':', '-', '·')
            ?.let { if (it == it.uppercase()) it.lowercase().replaceFirstChar { c -> c.titlecase(Locale.getDefault()) } else it }
            ?: "Event from a scanned document"
    }

    fun describeEvent(e: DocumentEvent, zone: ZoneId): String {
        val pattern = if (e.hasTime) "EEE d MMM, h:mm a" else "EEE d MMM"
        val at = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(java.time.Instant.ofEpochMilli(e.startMillis).atZone(zone))
        return "Add \"${e.title}\" on $at to your calendar?" + if (e.hasTime) "" else " (no time on the page — I'll put it at 9 AM)"
    }
}
