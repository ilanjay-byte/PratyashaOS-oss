package com.agentos.core

import com.agentos.core.model.Reversibility
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolCatalog
import com.agentos.core.model.ToolNames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The confirm sheet follows each tool's real reversibility. */
class PlainConfirmationTest {
    private fun call(tool: String, params: Map<String, String> = emptyMap()) = ToolCall(id = "n", toolName = tool, params = params)

    @Test
    fun `one medicine is plain, forgetting all is not`() {
        assertTrue(isPlainConfirmation(call(ToolNames.CLEAR_HEALTH_PRECAUTIONS, mapOf("generic" to "glimepiride"))))
        assertFalse(isPlainConfirmation(call(ToolNames.CLEAR_HEALTH_PRECAUTIONS)))
    }

    @Test
    fun `things that can be undone are plain`() {
        for (t in listOf(ToolNames.SAVE_CONTACT, ToolNames.CALENDAR_WRITE, ToolNames.WIFI_CONNECT, ToolNames.SILENCE_UNKNOWN_CALLERS)) {
            assertTrue(isPlainConfirmation(call(t)), t)
        }
    }

    @Test
    fun `things that can't be undone stay high-risk`() {
        for (t in listOf(ToolNames.MAKE_CALL, ToolNames.SEND_SMS, ToolNames.DELETE_CONTACT, ToolNames.UPDATE_CONTACT, ToolNames.BLOCK_NUMBER,
            ToolNames.DELETE_CALENDAR_EVENT, ToolNames.DELETE_MESSAGE_THREAD, ToolNames.DELETE_MEAL, ToolNames.DELETE_MEDICATION_SCHEDULE, "not_a_tool")) {
            assertFalse(isPlainConfirmation(call(t)), t)
        }
    }

    @Test
    fun `each undoable confirm tool has its undo`() {
        // Marking a tool REVERSIBLE is a promise the user can take it back.
        assertEquals(Reversibility.REVERSIBLE, ToolCatalog.specs.getValue(ToolNames.SAVE_CONTACT).reversibility)
        assertTrue(ToolNames.DELETE_CONTACT in ToolCatalog.specs)
        assertEquals(Reversibility.REVERSIBLE, ToolCatalog.specs.getValue(ToolNames.CALENDAR_WRITE).reversibility)
        assertTrue(ToolNames.DELETE_CALENDAR_EVENT in ToolCatalog.specs)
    }
}
