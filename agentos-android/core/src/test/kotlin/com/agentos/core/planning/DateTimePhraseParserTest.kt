package com.agentos.core.planning

import java.util.Calendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DateTimePhraseParserTest {

    // A fixed, known "now": Wednesday 2026-08-19, 10:00:00 local time.
    private val now: Calendar = Calendar.getInstance().apply {
        set(2026, Calendar.AUGUST, 19, 10, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }
    private val nowMillis = now.timeInMillis

    private fun resultCalendar(millis: Long): Calendar = Calendar.getInstance().apply { timeInMillis = millis }

    @Test
    fun `returns null when the text has no recognizable date or time`() {
        assertNull(DateTimePhraseParser.parse("dentist appointment", nowMillis))
    }

    @Test
    fun `parses 'tomorrow at 3pm'`() {
        val result = DateTimePhraseParser.parse("tomorrow at 3pm", nowMillis)
        requireNotNull(result)
        val cal = resultCalendar(result.startMillis)
        assertEquals(20, cal.get(Calendar.DAY_OF_MONTH)) // 19th + 1
        assertEquals(15, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))
        assertEquals(result.startMillis + 60 * 60 * 1000, result.endMillis)
        assertEquals("", result.remainingText)
    }

    @Test
    fun `parses 'today' with no time, defaulting to 9am`() {
        val result = DateTimePhraseParser.parse("today", nowMillis)
        requireNotNull(result)
        val cal = resultCalendar(result.startMillis)
        assertEquals(19, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(9, cal.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun `parses a bare time with no date word, defaulting to today`() {
        val result = DateTimePhraseParser.parse("at 5pm", nowMillis)
        requireNotNull(result)
        val cal = resultCalendar(result.startMillis)
        assertEquals(19, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(17, cal.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun `12-hour meridiem edge cases normalize the same way set_alarm's own rule does`() {
        assertEquals(12, resultCalendar(DateTimePhraseParser.parse("at 12pm", nowMillis)!!.startMillis).get(Calendar.HOUR_OF_DAY))
        assertEquals(0, resultCalendar(DateTimePhraseParser.parse("at 12am", nowMillis)!!.startMillis).get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun `a bare day name that IS today means today, not a week from now`() {
        // 2026-08-19 is a Wednesday.
        val result = DateTimePhraseParser.parse("Wednesday at 2pm", nowMillis)
        requireNotNull(result)
        assertEquals(19, resultCalendar(result.startMillis).get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun `'next' on today's own day name skips a full week, unlike the bare day name`() {
        val result = DateTimePhraseParser.parse("next Wednesday at 2pm", nowMillis)
        requireNotNull(result)
        assertEquals(26, resultCalendar(result.startMillis).get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun `a future day name this week resolves the same whether or not 'next' is said`() {
        // Friday is 2 days after Wednesday 2026-08-19 — both phrasings mean the same day.
        val plain = DateTimePhraseParser.parse("Friday at 9am", nowMillis)!!
        val withNext = DateTimePhraseParser.parse("next Friday at 9am", nowMillis)!!
        assertEquals(21, resultCalendar(plain.startMillis).get(Calendar.DAY_OF_MONTH))
        assertEquals(21, resultCalendar(withNext.startMillis).get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun `strips the matched date-time words out of the remaining text, leaving just the title`() {
        val result = DateTimePhraseParser.parse("dentist appointment tomorrow at 3pm", nowMillis)
        requireNotNull(result)
        assertEquals("dentist appointment", result.remainingText)
    }
}
