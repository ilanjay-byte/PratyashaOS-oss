package com.agentos.app.telephony

import com.agentos.app.telephony.MissedCallAutoResponder.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class MissedCallAutoResponderTest {
    private val today = LocalDate.of(2026, 12, 4)

    private fun decide(
        number: String = "+91 98765 43210",
        enabled: Boolean = true,
        isContact: Boolean = false,
        isBlocked: Boolean = false,
        history: Map<String, LocalDate> = emptyMap(),
    ) = MissedCallAutoResponder.decide(enabled, number, isContact, isBlocked, history, today)

    @Test fun `off by default means nothing is sent`() = assertEquals(Decision.OFF, decide(enabled = false))

    @Test fun `an unknown Indian mobile caller gets one text`() = assertEquals(Decision.SEND, decide())

    @Test fun `saved contacts and blocked numbers are never texted`() {
        assertEquals(Decision.CONTACT, decide(isContact = true))
        assertEquals(Decision.BLOCKED, decide(isBlocked = true))
    }

    @Test fun `the same number is texted at most once, whatever its format`() {
        val history = mapOf("9876543210" to today.minusDays(40))
        for (n in listOf("+919876543210", "919876543210", "09876543210", "98765-43210")) {
            assertEquals(n, Decision.ALREADY_TEXTED, decide(number = n, history = history))
        }
    }

    @Test fun `no more than three texts a day`() {
        val history = mapOf("9000000001" to today, "9000000002" to today, "9000000003" to today)
        assertEquals(Decision.DAILY_CAP_REACHED, decide(history = history))
        assertEquals(Decision.SEND, decide(history = history.mapValues { today.minusDays(1) }))
    }

    @Test fun `short codes, service numbers, landlines, foreign and withheld numbers are never texted`() {
        for (n in listOf(
            "56767", "121", "198", // short codes
            "18001234567", "1900123456", // toll-free / premium
            // Delhi landline. (Bangalore's 080 landlines look like 80xx mobiles and can't be
            // told apart by digits; texting one just fails, which is harmless.)
            "01123456789", "+911123456789",
            "+14155552671", "+447911123456", "+9198765432", // foreign, too short
            "", "Unknown", "PRIVATE", "AD-HDFCBK", // withheld / alphanumeric senders
        )) {
            assertEquals(n, Decision.NOT_ELIGIBLE, decide(number = n))
        }
    }

    @Test fun `normalises every Indian mobile format to the same 10 digits`() {
        for (n in listOf("+91 98765 43210", "919876543210", "09876543210", "9876543210")) {
            assertEquals("9876543210", normalizeIndianMobile(n))
        }
        assertNull(normalizeIndianMobile("5876543210"))
    }
}
