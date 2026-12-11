package com.agentos.app.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class Utf8Test {
    @Test
    fun `a character cut across tokens is held back until complete`() {
        val rupee = "₹".toByteArray(Charsets.UTF_8) // 3 bytes
        assertEquals("Cost: ", Utf8.completePrefix("Cost: ".toByteArray() + rupee.copyOfRange(0, 2)))
        assertEquals("Cost: ₹", Utf8.completePrefix("Cost: ".toByteArray() + rupee))
        assertEquals("café", Utf8.completePrefix("café".toByteArray(Charsets.UTF_8)))
        assertEquals("", Utf8.completePrefix(ByteArray(0)))
    }
}
