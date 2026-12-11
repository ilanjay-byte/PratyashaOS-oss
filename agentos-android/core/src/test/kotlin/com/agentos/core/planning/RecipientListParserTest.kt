package com.agentos.core.planning

import kotlin.test.Test
import kotlin.test.assertEquals

class RecipientListParserTest {

    @Test
    fun `a bare single recipient stays a single-element list`() {
        assertEquals(listOf("Priya"), parseRecipients("Priya"))
        assertEquals(listOf("9876543210"), parseRecipients("9876543210"))
    }

    @Test
    fun `splits two recipients joined only by 'and'`() {
        assertEquals(listOf("Priya", "Rahul"), parseRecipients("Priya and Rahul"))
    }

    @Test
    fun `splits three-plus recipients, comma-separated with a final 'and', no Oxford comma`() {
        assertEquals(listOf("Priya", "Rahul", "Karan"), parseRecipients("Priya, Rahul and Karan"))
    }

    @Test
    fun `splits three-plus recipients with an Oxford comma before the final 'and'`() {
        assertEquals(listOf("Priya", "Rahul", "Karan"), parseRecipients("Priya, Rahul, and Karan"))
    }

    @Test
    fun `handles a raw number mixed with a contact name`() {
        assertEquals(listOf("9876543210", "Priya"), parseRecipients("9876543210 and Priya"))
    }

    @Test
    fun `a name merely containing 'and' as a substring is never split mid-word`() {
        assertEquals(listOf("Chandra"), parseRecipients("Chandra"))
        assertEquals(listOf("Chandra", "Priya"), parseRecipients("Chandra and Priya"))
    }

    @Test
    fun `tolerates extra whitespace around separators`() {
        assertEquals(listOf("Priya", "Rahul", "Karan"), parseRecipients("Priya ,  Rahul   and    Karan"))
    }

    @Test
    fun `blank input produces an empty list, not a list with one blank element`() {
        assertEquals(emptyList(), parseRecipients(""))
        assertEquals(emptyList(), parseRecipients("   "))
    }
}
