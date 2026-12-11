package com.agentos.app.telephony

import org.junit.Assert.assertEquals
import org.junit.Test

class SpamListStoreTest {

    @Test
    fun `strips spaces, dashes, and parens but keeps digits and a leading plus`() {
        assertEquals("+919876543210", normalize("+91 98765 43210"))
        assertEquals("+14155551234", normalize("+1 (415) 555-1234"))
        assertEquals("9876543210", normalize("98765-43210"))
    }

    @Test
    fun `is idempotent on an already-normalized number`() {
        assertEquals("+919876543210", normalize("+919876543210"))
    }

    @Test
    fun `a plus in the middle of the string is dropped, only a leading plus survives`() {
        // Not a real phone number shape, but confirms this isn't a blanket char-whitelist filter
        // that would let a stray '+' through anywhere.
        assertEquals("12345", normalize("1+2345"))
    }

    @Test
    fun `blocking and looking up the same number in different formats match`() {
        assertEquals(normalize("+91 98765 43210"), normalize("+919876543210"))
    }
}
