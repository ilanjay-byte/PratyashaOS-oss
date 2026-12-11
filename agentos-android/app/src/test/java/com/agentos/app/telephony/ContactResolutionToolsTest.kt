package com.agentos.app.telephony

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactResolutionToolsTest {

    @Test
    fun `recognizes a bare digit string as a phone number`() {
        assertTrue(looksLikePhoneNumber("9876543210"))
    }

    @Test
    fun `recognizes a punctuated, spaced number as a phone number`() {
        assertTrue(looksLikePhoneNumber("+91 98765 43210"))
        assertTrue(looksLikePhoneNumber("(987) 654-3210"))
    }

    @Test
    fun `does not treat a plain contact name as a phone number`() {
        assertFalse(looksLikePhoneNumber("Priya Menon"))
        assertFalse(looksLikePhoneNumber("Mom"))
    }

    @Test
    fun `does not treat a too-short digit fragment as a phone number`() {
        assertFalse(looksLikePhoneNumber("91"))
    }

    @Test
    fun `does not treat a mixed name-and-digit string as a phone number`() {
        assertFalse(looksLikePhoneNumber("Priya 2"))
    }
}
