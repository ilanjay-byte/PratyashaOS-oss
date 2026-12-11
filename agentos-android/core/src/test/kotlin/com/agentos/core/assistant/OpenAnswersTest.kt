package com.agentos.core.assistant

import com.agentos.core.classify.RecoverySuggestion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAnswersTest {
    @Test
    fun `questions and advice requests are recognised`() {
        for (t in listOf(
            "why is the sky blue", "How do I make filter coffee", "tips to sleep better", "is ghee healthy",
            "explain inflation", "tell me about the Chola dynasty", "give me some ideas for dinner",
            "what's the difference between baking soda and baking powder", "monsoon in Kerala?",
            "should I stretch before running", "can you suggest a good book",
        )) assertTrue(OpenAnswers.looksLikeQuestion(t), t)
        for (t in listOf("order a pizza", "blah", "set it", "Priya", "turn the thing")) assertFalse(OpenAnswers.looksLikeQuestion(t), t)
    }

    @Test
    fun `live information is never answered from the model`() {
        assertEquals("the weather", OpenAnswers.liveTopic("will it rain today, what's the weather"))
        assertEquals("the news", OpenAnswers.liveTopic("what's in the news"))
        assertEquals("current prices", OpenAnswers.liveTopic("what is the gold rate"))
        assertEquals("live scores", OpenAnswers.liveTopic("who won the match yesterday"))
        assertNull(OpenAnswers.liveTopic("how does electric current work"))
        assertNull(OpenAnswers.liveTopic("why is the sky blue"))
    }

    @Test
    fun `health answers never carry a dose and always carry the caveat`() {
        val out = OpenAnswers.guard(
            "Paracetamol helps with fever. Adults usually take 500 mg every 6 hours. Drink plenty of water.",
            "what should I take for fever",
        )!!
        assertFalse(out.contains("500"), out)
        assertTrue(out.startsWith("Paracetamol helps with fever. Drink plenty of water."), out)
        assertTrue(out.endsWith(OpenAnswers.Sensitive.HEALTH.caveat), out)
        // Nothing left but a dose: an honest refusal, not an empty card.
        assertEquals(
            "I can't give medicine amounts. " + OpenAnswers.Sensitive.HEALTH.caveat,
            OpenAnswers.guard("Take 2 tablets twice a day.", "how many tablets of crocin should I take"),
        )
    }

    @Test
    fun `legal and money answers get their caveat, plain ones don't`() {
        assertTrue(OpenAnswers.guard("A will says who gets what.", "do I need a lawyer to write a contract")!!.endsWith(OpenAnswers.Sensitive.LEGAL.caveat))
        assertTrue(OpenAnswers.guard("Spread your money out.", "how should I invest my savings")!!.endsWith(OpenAnswers.Sensitive.MONEY.caveat))
        assertEquals("Light scatters. Blue scatters most.", OpenAnswers.guard("Answer: **Light scatters.** Blue scatters most.", "why is the sky blue"))
    }

    @Test
    fun `streaming shows only finished sentences, through the dose filter`() {
        val q = "what should I take for fever"
        assertEquals("", OpenAnswers.preview("Paracetamol helps with fe", q))
        assertEquals("Paracetamol helps with fever.", OpenAnswers.preview("Paracetamol helps with fever. Adults take 500", q))
        // The dose sentence never appears, finished or not.
        assertEquals("Paracetamol helps with fever.", OpenAnswers.preview("Paracetamol helps with fever. Adults take 500 mg. Rest", q))
        assertEquals("Rest well. Drink water.", OpenAnswers.preview("Rest well. Drink water. ", "how to recover from a cold"))
    }

    @Test
    fun `summary openers and lead-ins are removed`() {
        // From the F34, 2026-12-10 (Wikipedia, Monsoon).
        assertEquals(
            "A monsoon is a seasonal reversing wind. The term now covers seasonal changes.",
            OpenAnswers.tidySummary("The page is about monsoons. It explains that a monsoon is a seasonal reversing wind. The term now covers seasonal changes."),
        )
        assertEquals("Monsoons bring rain.", OpenAnswers.tidySummary("This article discusses the monsoon season in India. Monsoons bring rain."))
        // Still being written: the opener alone shows nothing yet.
        assertEquals("", OpenAnswers.tidySummary("The page is about monsoons. "))
        // Ordinary text is untouched.
        assertEquals("Prices rose 5% in May.", OpenAnswers.tidySummary("Prices rose 5% in May."))
    }

    @Test
    fun `lists become sentences`() {
        assertEquals(
            "You'll need: A filter. Hot water. Pour the water slowly.",
            OpenAnswers.guard("You'll need:\n1. A filter\n2. Hot water\n\n- Pour the water slowly.", "how do I make filter coffee"),
        )
    }

    @Test
    fun `a sentence cut off by the token limit is dropped`() {
        assertEquals("One. Two.", OpenAnswers.guard("One. Two. Three is cut of", "why"))
        assertNull(OpenAnswers.guard("   ", "why"))
    }

    @Test
    fun `follow-ups round-trip and the unsupported reply reads well`() {
        val items = listOf(OpenAnswers.searchFollowUp("why is the sky blue?"), RecoverySuggestion("x", "y", runnable = false))
        val decoded = FollowUps.decode(FollowUps.encode(items))
        assertEquals(listOf(RecoverySuggestion("Search the web", "search the web for why is the sky blue", true)), decoded)
        assertTrue(FollowUps.decode(null).isEmpty())
        assertEquals("I can't order food yet — I've noted it as a feature to add.", OpenAnswers.unsupportedReply("order food"))
        assertNotNull(OpenAnswers.unsupportedReply(null))
    }
}
