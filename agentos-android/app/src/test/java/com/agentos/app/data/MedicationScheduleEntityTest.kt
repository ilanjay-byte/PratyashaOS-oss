package com.agentos.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicationScheduleEntityTest {

    private fun entityWith(alarmRequestCodes: String) = MedicationScheduleEntity(
        id = "test-id",
        name = "Amoxicillin",
        dose = "500mg",
        timesPerDay = 3,
        durationDays = 10,
        startedAtMillis = 1_000L,
        expiresAtMillis = 2_000L,
        alarmRequestCodes = alarmRequestCodes,
        createdAt = 1_000L,
    )

    @Test
    fun `round-trips a multi-code list through encode and decode`() {
        val codes = listOf(1, 2, 3)
        val encoded = MedicationScheduleEntity.encodeRequestCodes(codes)
        assertEquals(codes, entityWith(encoded).requestCodes())
    }

    @Test
    fun `round-trips a single code`() {
        val encoded = MedicationScheduleEntity.encodeRequestCodes(listOf(42))
        assertEquals(listOf(42), entityWith(encoded).requestCodes())
    }

    @Test
    fun `an empty code list round-trips to an empty list, not a list with one blank entry`() {
        val encoded = MedicationScheduleEntity.encodeRequestCodes(emptyList())
        assertTrue(entityWith(encoded).requestCodes().isEmpty())
    }

    @Test
    fun `tolerates stray whitespace around codes`() {
        assertEquals(listOf(1, 2, 3), entityWith(" 1, 2 ,3 ").requestCodes())
    }

    @Test
    fun `drops a non-numeric stray entry rather than crashing`() {
        assertEquals(listOf(1, 3), entityWith("1,oops,3").requestCodes())
    }
}
