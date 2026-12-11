package com.agentos.app.nutrition

import org.junit.Assert.assertEquals
import org.junit.Test

class PlateReaderParseTest {
    @Test
    fun `model answers become dish names`() {
        assertEquals(listOf("roti", "dal", "rice", "sambar"), parseDishList("1. Roti\n- Dal\n* Rice and sambar"))
        assertEquals(listOf("idli", "coconut chutney"), parseDishList("Idli, coconut chutney (white)."))
        assertEquals(listOf("curd"), parseDishList("• curd\n\n• Curd"))
    }
}
