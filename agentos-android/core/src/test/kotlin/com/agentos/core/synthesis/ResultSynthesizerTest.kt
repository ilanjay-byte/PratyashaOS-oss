package com.agentos.core.synthesis

import com.agentos.core.model.Domain
import com.agentos.core.model.ToolCallResult
import kotlin.test.Test
import kotlin.test.assertEquals

class ResultSynthesizerTest {

    @Test
    fun `single result becomes the title unchanged`() {
        val result = ResultSynthesizer.synthesize(
            Domain.TELEPHONY,
            listOf(ToolCallResult(summary = "Calling 9876501234", details = mapOf("number" to "9876501234"))),
        )
        assertEquals("Calling 9876501234", result.title)
        assertEquals("9876501234", result.subtitle)
    }

    @Test
    fun `empty results fall back to Done`() {
        val result = ResultSynthesizer.synthesize(Domain.TELEPHONY, emptyList())
        assertEquals("Done", result.title)
    }

    @Test
    fun `compound plan joins every user-facing result into the title`() {
        // Caller (AgentFlowController) has already filtered out internal resolution nodes
        // (resolve_contact) before this ever sees the list — both of these are real,
        // user-facing outcomes from a "call X and save as Y" compound plan.
        val result = ResultSynthesizer.synthesize(
            Domain.TELEPHONY,
            listOf(
                ToolCallResult(summary = "Calling 9876501234", details = mapOf("number" to "9876501234")),
                ToolCallResult(summary = "Saved \"Ilan Jio Number\" to your contacts", details = mapOf("name" to "Ilan Jio Number")),
            ),
        )
        assertEquals("Calling 9876501234 · Saved \"Ilan Jio Number\" to your contacts", result.title)
    }

    @Test
    fun `filePaths never leaks into the subtitle`() {
        val result = ResultSynthesizer.synthesize(
            Domain.CAMERA,
            listOf(
                ToolCallResult(
                    summary = "Found 1 photo(s)",
                    details = mapOf("filePaths" to "/data/user/0/com.agentos.app/files/photos/1.jpg", "count" to "1"),
                ),
            ),
        )
        assertEquals("1", result.subtitle)
        assertEquals(listOf("/data/user/0/com.agentos.app/files/photos/1.jpg"), result.imagePaths)
    }

    @Test
    fun `messageEntries decodes real sender-body pairs and never leaks into the subtitle`() {
        val entrySeparator = '\u001E'
        val fieldSeparator = '\u001F'
        val encoded = "Priya${fieldSeparator}Running late$entrySeparator" +
            "Mom${fieldSeparator}Call me when free"
        val result = ResultSynthesizer.synthesize(
            Domain.MESSAGING,
            listOf(
                ToolCallResult(
                    summary = "2 unread message(s) — most recent from Mom",
                    details = mapOf("messageEntries" to encoded, "count" to "2"),
                ),
            ),
        )
        assertEquals("2", result.subtitle)
        assertEquals(2, result.count)
        assertEquals(
            listOf(
                com.agentos.core.model.MessageEntrySummary("Priya", "Running late"),
                com.agentos.core.model.MessageEntrySummary("Mom", "Call me when free"),
            ),
            result.messageEntries,
        )
    }

    @Test
    fun `count is real when the tool reported one and zero otherwise`() {
        val withCount = ResultSynthesizer.synthesize(
            Domain.NOTIFICATIONS,
            listOf(ToolCallResult(summary = "Found 3 notification(s)", details = mapOf("count" to "3"))),
        )
        assertEquals(3, withCount.count)

        val withoutCount = ResultSynthesizer.synthesize(
            Domain.NOTIFICATIONS,
            listOf(ToolCallResult(summary = "Cleared 3 notification(s)", details = mapOf("clearedCount" to "3"))),
        )
        assertEquals(0, withoutCount.count)
    }
}
