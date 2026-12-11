package com.agentos.app.proactive

import com.agentos.app.ai.ParsedMedication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MedicineAskTest {
    @Test
    fun `everything read - the usual card, no ask`() {
        assertNull(medicineAsk(ParsedMedication("Pantoprazole", "40mg", 1, 14)))
    }

    @Test
    fun `frequency unread - asks how many times a day, keeps the read duration`() {
        val ask = medicineAsk(ParsedMedication("Amoxicillin", "500 MG", 1, 7, timesPerDayRead = false))!!
        assertEquals("Amoxicillin 500 MG for 7 days: I couldn't read how many times a day. Check the prescription, then tell me.", ask.card)
        assertEquals("Remind me to take Amoxicillin 500 MG for 7 days, ", ask.prefill)
    }

    @Test
    fun `duration unread - asks for the days, keeps the read frequency`() {
        val ask = medicineAsk(ParsedMedication("SHELCAL", "500mg", 1, 7, durationRead = false))!!
        assertEquals("Remind me to take SHELCAL 500mg once a day for ", ask.prefill)
        assertEquals("Remind me to take Metformin 500mg twice a day for ", medicineAsk(ParsedMedication("Metformin", "500mg", 2, 7, durationRead = false))!!.prefill)
    }

    @Test
    fun `both unread - asks for both`() {
        val ask = medicineAsk(ParsedMedication("Losartan", "50 mg", 1, 7, timesPerDayRead = false, durationRead = false))!!
        assertEquals("Remind me to take Losartan 50 mg ", ask.prefill)
        assertEquals("Losartan 50 mg: I couldn't read how often or for how long to take it. Check the prescription, then tell me.", ask.card)
    }

    @Test
    fun `approve finds the pre-fill only on ask cards`() {
        assertEquals("Remind me to take X ", ScheduledIntentScheduler.askPrefill("""{"askPrefill":"Remind me to take X "}"""))
        assertNull(ScheduledIntentScheduler.askPrefill("{}"))
        assertNull(ScheduledIntentScheduler.askPrefill("""{"originLat":13.0,"replanned":true}"""))
        assertNull(ScheduledIntentScheduler.askPrefill("not json"))
    }
}
