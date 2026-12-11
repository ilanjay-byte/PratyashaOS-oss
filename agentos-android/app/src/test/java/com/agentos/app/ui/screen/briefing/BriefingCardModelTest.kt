package com.agentos.app.ui.screen.briefing

import com.agentos.app.data.ScheduledIntentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefingCardModelTest {
    private fun card(category: String, description: String, triggerParams: String = "{}") = ScheduledIntentEntity(
        id = "x", domain = "DEVICE", taskGraphJson = "{}", triggerType = "TIME", triggerParams = triggerParams,
        category = category, description = description, createdAt = 0, expiresAt = Long.MAX_VALUE, status = "FIRED",
    )

    @Test fun `leave-now card splits into kicker, event title and route body`() {
        val s = card(
            "travel_routing:296",
            "Client visit at 11:58 AM: leave by 11:12 AM — 34 min drive then via Outer Ring Road. Traffic is heavier than usual right now (48 min if you left now). Approve to set a 11:12 AM leave alarm and see the route.",
        )
        val m = briefingCardModel(s)
        assertEquals("LEAVE BY 11:12 AM", m.kicker)
        assertEquals(BriefingCardModel.Tone.URGENT, m.tone)
        assertEquals("Client visit at 11:58 AM", m.title)
        assertEquals("34 min drive then via Outer Ring Road. Traffic is heavier than usual right now (48 min if you left now).", m.body)
        assertEquals("Set leave alarm", m.primaryLabel)
        assertEquals("11:12 AM", leaveByLabel(s))
    }

    @Test fun `leave-now card with a workout offers to plan it all`() {
        val m = briefingCardModel(card(
            "travel_routing:1",
            "Gym at 6:00 PM: leave by 5:40 PM — 15 min drive. You're free at 3:30 PM for today's walk, done in time to get ready. Approve to add it to your calendar, set a 5:40 PM leave alarm and see the route.",
        ))
        assertEquals("Plan it all", m.primaryLabel)
        assertFalse(m.body!!.contains("Approve"))
    }

    @Test fun `medicine card shows the dose plainly and keeps the safety line`() {
        val m = briefingCardModel(card(
            "medicine_schedule",
            "Set daily reminders for Amoxicillin 500 MG, 3x/day for 7 days? Check this matches your prescription.",
        ))
        assertEquals("PRESCRIPTION", m.kicker)
        assertEquals("Amoxicillin 500 MG", m.title)
        assertEquals("3 times a day for 7 days. Check this matches your prescription.", m.body)
        assertEquals("Set reminders", m.primaryLabel)
    }

    @Test fun `unread frequency is answered with chips that send the full sentence`() {
        val m = briefingCardModel(card(
            "medicine_schedule",
            "Amoxicillin 500 MG for 7 days: I couldn't read how many times a day. Check the prescription, then tell me.",
            """{"askPrefill":"Remind me to take Amoxicillin 500 MG for 7 days, "}""",
        ))
        assertNull(m.primaryLabel)
        assertEquals("Amoxicillin 500 MG for 7 days", m.title)
        assertEquals(listOf("Once a day", "Twice", "3 times", "Other…"), m.answers.map { it.label })
        assertEquals("Remind me to take Amoxicillin 500 MG for 7 days, twice a day", m.answers[1].completion)
        assertTrue(m.answers[1].submit)
        assertFalse(m.answers.last().submit)
    }

    @Test fun `unread duration offers day counts`() {
        val m = briefingCardModel(card(
            "medicine_schedule",
            "Ibuprofen 400 mg twice a day: I couldn't read for how many days. Check the prescription, then tell me.",
            """{"askPrefill":"Remind me to take Ibuprofen 400 mg twice a day for "}""",
        ))
        assertEquals(listOf("5 days", "7 days", "10 days", "Other…"), m.answers.map { it.label })
        assertEquals("Remind me to take Ibuprofen 400 mg twice a day for 7 days", m.answers[1].completion)
    }

    @Test fun `when neither is read a chip fills how often and leaves how long to type`() {
        val m = briefingCardModel(card(
            "medicine_schedule",
            "Losartan 50 mg: I couldn't read how often or for how long to take it. Check the prescription, then tell me.",
            """{"askPrefill":"Remind me to take Losartan 50 mg "}""",
        ))
        assertEquals("Remind me to take Losartan 50 mg once a day for ", m.answers[0].completion)
        assertTrue(m.answers.none { it.submit })
    }

    @Test fun `cards saved before this change, with the old check-mark wording, still read cleanly`() {
        val m = briefingCardModel(card(
            "medicine_schedule",
            "Amoxicillin 500 MG for 7 days: I couldn't read how many times a day. Check the prescription, then tap ✓ to tell me.",
            """{"askPrefill":"Remind me to take Amoxicillin 500 MG for 7 days, "}""",
        ))
        assertFalse(m.body!!.contains("✓"))
    }

    @Test fun `unknown wording falls back to the whole text as a readable card`() {
        val m = briefingCardModel(card("travel_routing:9", "Something new the planner says"))
        assertEquals("Something new the planner says", m.title)
        assertEquals("Set leave alarm", m.primaryLabel)
        assertNull(leaveByLabel(card("travel_routing:9", "Something new the planner says")))
    }

    @Test fun `other suggestions take the first sentence as the title`() {
        val m = briefingCardModel(card("subscription_watch:NFLX", "Netflix has charged you ₹649 repeatedly (last on 2 Dec). Want a reminder before the next one?"))
        assertEquals("Netflix has charged you ₹649 repeatedly (last on 2 Dec).", m.title)
        assertEquals("Want a reminder before the next one?", m.body)
    }
}
