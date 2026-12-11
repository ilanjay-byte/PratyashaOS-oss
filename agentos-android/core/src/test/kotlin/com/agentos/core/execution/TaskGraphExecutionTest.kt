package com.agentos.core.execution

import com.agentos.core.model.AgentContext
import com.agentos.core.model.AuthLevel
import com.agentos.core.model.BlastRadius
import com.agentos.core.model.CapabilityTag
import com.agentos.core.model.ClarificationOption
import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import com.agentos.core.model.Reversibility
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.Tool
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolCallResult
import com.agentos.core.model.ToolCatalog
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolOutcome
import com.agentos.core.model.ToolSpec
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import com.agentos.core.safety.RuleBasedSafetyEvaluator
import com.agentos.core.tools.ToolRegistry
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * These fakes stand in for real Layer 2 executors (which need Android and can't run on the
 * JVM) — they exist purely to exercise [TaskGraphExecution]'s pause/resume mechanics against
 * the real [ToolCatalog] gates, not to simulate product behavior.
 */
private class FakeTool(
    override val name: String,
    private val onExecute: suspend (Map<String, String>) -> ToolOutcome,
) : Tool {
    override val spec = ToolCatalog.specs.getValue(name)
    override fun describe(params: Map<String, String>): String = "$name(${params.values.joinToString()})"
    override suspend fun execute(params: Map<String, String>): ToolOutcome = onExecute(params)
}

/** Same shape as [FakeTool], but with an explicit [spec] — for AuthLevel.SUGGEST, which no real
 *  [ToolCatalog] entry uses yet (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0 adds the tier before any
 *  Phase 1 feature actually sets a tool's baseline to it). */
private class FakeToolWithSpec(
    override val name: String,
    override val spec: ToolSpec,
    private val onExecute: suspend (Map<String, String>) -> ToolOutcome,
) : Tool {
    override fun describe(params: Map<String, String>): String = "$name(${params.values.joinToString()})"
    override suspend fun execute(params: Map<String, String>): ToolOutcome = onExecute(params)
}

class TaskGraphExecutionTest {

    private val safety = RuleBasedSafetyEvaluator()

    private fun registryOf(vararg tools: Tool): ToolRegistry = ToolRegistry().apply { tools.forEach(::register) }

    @Test
    fun `low-risk single node auto-executes to completion`() = runTest {
        val alarmTool = FakeTool(ToolNames.SET_ALARM) { ToolOutcome.Success(ToolCallResult(summary = "Alarm set for 7:00")) }
        val graph = TaskGraph(listOf(ToolCall(id = "alarm", toolName = ToolNames.SET_ALARM, params = mapOf("hour" to "7", "minute" to "0"))))
        val execution = TaskGraphExecution(graph, registryOf(alarmTool), safety, Domain.CLOCK)

        val outcome = execution.run()
        val completed = assertIs<ExecutionOutcome.Completed>(outcome)
        assertEquals("Alarm set for 7:00", completed.results.single().summary)
    }

    @Test
    fun `each step is reported before it runs`() = runTest {
        val steps = mutableListOf<String>()
        val alarm = FakeTool(ToolNames.SET_ALARM) { steps += "ran"; ToolOutcome.Success(ToolCallResult(summary = "ok")) }
        val timer = FakeTool(ToolNames.SET_TIMER) { steps += "ran"; ToolOutcome.Success(ToolCallResult(summary = "ok")) }
        val graph = TaskGraph(listOf(
            ToolCall(id = "a", toolName = ToolNames.SET_ALARM, params = mapOf("hour" to "7")),
            ToolCall(id = "t", toolName = ToolNames.SET_TIMER, params = mapOf("seconds" to "60"), dependsOn = listOf("a")),
        ))
        TaskGraphExecution(graph, registryOf(alarm, timer), safety, Domain.CLOCK, onStep = { steps += it }).run()
        assertEquals(listOf("set_alarm(7)", "ran", "set_timer(60)", "ran"), steps)
    }

    @Test
    fun `confirm-gated tool pauses then completes on approval`() = runTest {
        val callTool = FakeTool(ToolNames.MAKE_CALL) { params ->
            ToolOutcome.Success(ToolCallResult(summary = "Calling ${params["number"]}"))
        }
        val graph = TaskGraph(listOf(ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, params = mapOf("number" to "9876543210"))))
        val execution = TaskGraphExecution(graph, registryOf(callTool), safety, Domain.TELEPHONY)

        val paused = assertIs<ExecutionOutcome.AwaitingConfirmation>(execution.run())
        assertEquals("call", paused.node.id)

        execution.approveCurrent()
        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        assertEquals("Calling 9876543210", completed.results.last().summary)
    }

    @Test
    fun `ambiguous contact resolution pauses for clarification, then the downstream confirm-gated call still gates`() = runTest {
        val resolveContactTool = FakeTool(ToolNames.RESOLVE_CONTACT) {
            ToolOutcome.NeedsClarification(
                prompt = "Did you mean Priya Iyer or Priya Sharma?",
                options = listOf(
                    ClarificationOption("iyer", "Priya Iyer", "+91 90042 11987", mapOf("number" to "+91 90042 11987")),
                    ClarificationOption("sharma", "Priya Sharma", "+91 98765 43210", mapOf("number" to "+91 98765 43210")),
                ),
            )
        }
        val callTool = FakeTool(ToolNames.MAKE_CALL) { params ->
            ToolOutcome.Success(ToolCallResult(summary = "Calling ${params["number"]}"))
        }
        val graph = TaskGraph(
            listOf(
                ToolCall(id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT, params = mapOf("target" to "Priya")),
                ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, dependsOn = listOf("resolve_contact")),
            ),
        )
        val execution = TaskGraphExecution(graph, registryOf(resolveContactTool, callTool), safety, Domain.TELEPHONY)

        val clarification = assertIs<ExecutionOutcome.AwaitingClarification>(execution.run())
        assertEquals(2, clarification.options.size)
        val chosen = clarification.options.first { it.label == "Priya Iyer" }

        execution.resolveClarification(clarification.node, chosen)
        val paused = assertIs<ExecutionOutcome.AwaitingConfirmation>(execution.run())
        assertEquals("call", paused.node.id)

        execution.approveCurrent()
        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        assertEquals("Calling +91 90042 11987", completed.results.last().summary)
    }

    @Test
    fun `a single unambiguous contact match flows straight through to the confirm-gated call, no clarification needed`() = runTest {
        val resolveContactTool = FakeTool(ToolNames.RESOLVE_CONTACT) {
            ToolOutcome.Success(ToolCallResult(summary = "Priya Menon", details = mapOf("number" to "9876543210", "name" to "Priya Menon")))
        }
        val callTool = FakeTool(ToolNames.MAKE_CALL) { params ->
            ToolOutcome.Success(ToolCallResult(summary = "Calling ${params["number"]}"))
        }
        val graph = TaskGraph(
            listOf(
                ToolCall(id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT, params = mapOf("target" to "Priya Menon")),
                ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, dependsOn = listOf("resolve_contact")),
            ),
        )
        val execution = TaskGraphExecution(graph, registryOf(resolveContactTool, callTool), safety, Domain.TELEPHONY)

        val paused = assertIs<ExecutionOutcome.AwaitingConfirmation>(execution.run())
        assertEquals("call", paused.node.id)

        execution.approveCurrent()
        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        // Proves the resolved number really did flow from resolve_contact's result
        // into call's params via the context-merge, not from any param call declared itself.
        assertEquals("Calling 9876543210", completed.results.last().summary)
    }

    @Test
    fun `who_called_and_texted runs both silent reads straight through, second reusing the first's own number`() = runTest {
        val callLogTool = FakeTool(ToolNames.CALL_LOG_QUERY) {
            ToolOutcome.Success(ToolCallResult(summary = "Last call: Priya Menon", details = mapOf("number" to "9876543210", "name" to "Priya Menon")))
        }
        val messageLogTool = FakeTool(ToolNames.MESSAGE_LOG_QUERY) { params ->
            ToolOutcome.Success(ToolCallResult(summary = "Yes, from ${params["number"]}: \"On my way\""))
        }
        val graph = TaskGraph(
            listOf(
                ToolCall(id = "call_log", toolName = ToolNames.CALL_LOG_QUERY, params = mapOf("filter" to "last")),
                ToolCall(id = "message_log", toolName = ToolNames.MESSAGE_LOG_QUERY, dependsOn = listOf("call_log")),
            ),
        )
        val execution = TaskGraphExecution(graph, registryOf(callLogTool, messageLogTool), safety, Domain.TELEPHONY)

        // Both CALL_LOG_QUERY and MESSAGE_LOG_QUERY are SILENT — no AwaitingConfirmation pause,
        // straight to completion, both results present (not just the last, unlike a plumbing
        // node marked includeInSummary=false).
        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        assertEquals(2, completed.results.size)
        assertEquals("Last call: Priya Menon", completed.results[0].summary)
        // Proves message_log really did receive call_log's own "number", not a separate
        // resolve node's — the same result a single-node call_log_query already returns to
        // the user doubles as the next node's input.
        assertEquals("Yes, from 9876543210: \"On my way\"", completed.results[1].summary)
    }

    @Test
    fun `resolve_contact flagging a real emergency number bypasses make_call's confirm gate`() = runTest {
        val resolveContactTool = FakeTool(ToolNames.RESOLVE_CONTACT) {
            ToolOutcome.Success(
                ToolCallResult(summary = "112", details = mapOf("number" to "112", "isEmergencyNumber" to "true")),
            )
        }
        val callTool = FakeTool(ToolNames.MAKE_CALL) { params ->
            ToolOutcome.Success(ToolCallResult(summary = "Calling ${params["number"]}"))
        }
        val graph = TaskGraph(
            listOf(
                ToolCall(id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT, params = mapOf("target" to "112")),
                ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, dependsOn = listOf("resolve_contact")),
            ),
        )
        val execution = TaskGraphExecution(graph, registryOf(resolveContactTool, callTool), safety, Domain.TELEPHONY)

        // No AwaitingConfirmation in between — runs straight through to completion.
        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        assertEquals("Calling 112", completed.results.last().summary)
    }

    @Test
    fun `group send interleaving keeps each recipient's own resolved number, no cross-recipient clobbering`() = runTest {
        // Keyed by "target" — a real per-recipient resolver, not a fixed canned response, so a
        // clobbering bug (resolve_contact_1 overwriting resolve_contact_0's "number" in the
        // shared context before send_0 ever reads it) would show up as send_0 getting Rahul's
        // number instead of Priya's, or vice versa.
        val numbersByTarget = mapOf("Priya" to "9876543210", "Rahul" to "1112223333")
        val resolveContactTool = FakeTool(ToolNames.RESOLVE_CONTACT) { params ->
            val number = numbersByTarget.getValue(params.getValue("target"))
            ToolOutcome.Success(ToolCallResult(summary = number, details = mapOf("number" to number)))
        }
        val sendSmsTool = FakeTool(ToolNames.SEND_SMS) { params ->
            ToolOutcome.Success(ToolCallResult(summary = "Message sent to ${params["number"]}"))
        }
        // Built via the real classifier + real planner, not a hand-assembled TaskGraph — proves
        // the production send_sms case's interleaved shape, not just a shape this test assumes.
        val intent = ClassifiedIntent(Domain.MESSAGING, "send_sms", mapOf("target" to "Priya and Rahul", "message" to "Running late"), "")
        val graph = requireNotNull(RuleBasedTaskGraphBuilder().build(intent))
        val execution = TaskGraphExecution(graph, registryOf(resolveContactTool, sendSmsTool), safety, Domain.MESSAGING)

        // resolve_contact_0 (SILENT) runs immediately; send_0 (CONFIRM) pauses first.
        val firstPause = assertIs<ExecutionOutcome.AwaitingConfirmation>(execution.run())
        assertEquals("send_0", firstPause.node.id)
        execution.approveCurrent()

        // resolve_contact_1 (SILENT) now runs — this is the moment a clobbering bug would
        // overwrite "number" in the shared context before send_0's own result is read back.
        val secondPause = assertIs<ExecutionOutcome.AwaitingConfirmation>(execution.run())
        assertEquals("send_1", secondPause.node.id)
        execution.approveCurrent()

        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        // results/nodes are parallel and contain every executed node, not just includeInSummary
        // ones (that filtering happens one layer up, in AgentFlowController) — so this is all 4:
        // resolve_contact_0, send_0, resolve_contact_1, send_1.
        assertEquals(4, completed.results.size)
        fun summaryFor(nodeId: String) = completed.results[completed.nodes.indexOfFirst { it.id == nodeId }].summary
        assertEquals("Message sent to 9876543210", summaryFor("send_0")) // Priya, unclobbered
        assertEquals("Message sent to 1112223333", summaryFor("send_1")) // Rahul, unclobbered
    }

    @Test
    fun `a failing node fails the whole execution cleanly`() = runTest {
        val resolveContactTool = FakeTool(ToolNames.RESOLVE_CONTACT) { ToolOutcome.Failure("No contact found for \"Nobody\".") }
        val graph = TaskGraph(listOf(ToolCall(id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT, params = mapOf("target" to "Nobody"))))
        val execution = TaskGraphExecution(graph, registryOf(resolveContactTool), safety, Domain.TELEPHONY)

        val failed = assertIs<ExecutionOutcome.Failed>(execution.run())
        assertEquals("No contact found for \"Nobody\".", failed.reason)
    }

    @Test
    fun `deviceInPocket blocks camera_ocr before the tool ever executes`() = runTest {
        var executed = false
        val ocrTool = FakeTool(ToolNames.CAMERA_OCR) { executed = true; ToolOutcome.Success(ToolCallResult(summary = "Scanned")) }
        val graph = TaskGraph(listOf(ToolCall(id = "ocr", toolName = ToolNames.CAMERA_OCR)))
        val context = AgentContext(deviceInPocket = true)
        val execution = TaskGraphExecution(graph, registryOf(ocrTool), safety, Domain.CAMERA, context)

        val failed = assertIs<ExecutionOutcome.Failed>(execution.run())
        assertTrue(failed.reason.startsWith("Blocked:"))
        assertFalse(executed)
    }

    @Test
    fun `a tool missing a runtime permission pauses for AwaitingPermission, then resumes on retry`() = runTest {
        // Stands in for ToolExecutorAdapter's real PERMISSION_DENIED -> NeedsPermission parsing:
        // the first execute() call reports the permission missing, exactly as a real
        // PermissionGate check would before the user has granted it; the second (after the
        // caller "requests" it) reports success — same Tool instance, same node, no plan rewrite.
        var attempt = 0
        val calendarTool = FakeTool(ToolNames.CALENDAR_READ) {
            attempt++
            if (attempt == 1) {
                ToolOutcome.NeedsPermission(listOf("android.permission.READ_CALENDAR"))
            } else {
                ToolOutcome.Success(ToolCallResult(summary = "Found 2 event(s)"))
            }
        }
        val graph = TaskGraph(listOf(ToolCall(id = "read", toolName = ToolNames.CALENDAR_READ)))
        val execution = TaskGraphExecution(graph, registryOf(calendarTool), safety, Domain.CALENDAR)

        val awaiting = assertIs<ExecutionOutcome.AwaitingPermission>(execution.run())
        assertEquals("read", awaiting.node.id)
        assertEquals(listOf("android.permission.READ_CALENDAR"), awaiting.permissions)

        // Re-running (as the UI does once the system permission dialog returns) re-enters the
        // very same node rather than restarting the plan or re-asking any confirm gate.
        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        assertEquals("Found 2 event(s)", completed.results.single().summary)
        assertEquals(2, attempt)
    }

    @Test
    fun `a confirm-gated tool missing a permission doesn't re-prompt the confirm sheet on permission retry`() = runTest {
        // MAKE_CALL is CONFIRM-gated (see ToolCatalog) — proves approvedNodeId survives an
        // AwaitingPermission round-trip, so granting the permission doesn't surface a second,
        // redundant confirm the user already answered.
        var attempt = 0
        val callTool = FakeTool(ToolNames.MAKE_CALL) { params ->
            attempt++
            if (attempt == 1) {
                ToolOutcome.NeedsPermission(listOf("android.permission.CALL_PHONE"))
            } else {
                ToolOutcome.Success(ToolCallResult(summary = "Calling ${params["number"]}"))
            }
        }
        val graph = TaskGraph(listOf(ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, params = mapOf("number" to "9876543210"))))
        val execution = TaskGraphExecution(graph, registryOf(callTool), safety, Domain.TELEPHONY)

        val paused = assertIs<ExecutionOutcome.AwaitingConfirmation>(execution.run())
        execution.approveCurrent()

        val awaitingPermission = assertIs<ExecutionOutcome.AwaitingPermission>(execution.run())
        assertEquals(paused.node.id, awaitingPermission.node.id)

        // No second AwaitingConfirmation here — straight to Completed.
        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        assertEquals("Calling 9876543210", completed.results.single().summary)
    }

    @Test
    fun `a SUGGEST-gated tool pauses for AwaitingSuggestion, never auto-executing, then resumes on approve`() = runTest {
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0 — proves the new tier's pause/resume mechanics
        // mirror CONFIRM's (approveCurrent() + a second run() call completes it) while producing a
        // distinct outcome type a caller can render as a dismissible card instead of a modal sheet.
        val suggestSpec = ToolSpec(
            toolName = "fake_suggested_tool",
            capability = CapabilityTag.Device.StatusQuery,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SUGGEST,
        )
        var executed = false
        val suggestedTool = FakeToolWithSpec("fake_suggested_tool", suggestSpec) {
            executed = true
            ToolOutcome.Success(ToolCallResult(summary = "Reminder added"))
        }
        val graph = TaskGraph(listOf(ToolCall(id = "suggest", toolName = "fake_suggested_tool")))
        val execution = TaskGraphExecution(graph, registryOf(suggestedTool), safety, Domain.CALENDAR)

        val awaiting = assertIs<ExecutionOutcome.AwaitingSuggestion>(execution.run())
        assertEquals("suggest", awaiting.node.id)
        assertFalse(executed) // never auto-executes, even though the underlying rule engine never escalates it

        execution.approveCurrent()
        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        assertEquals("Reminder added", completed.results.single().summary)
        assertTrue(executed)
    }

    @Test
    fun `low battery lets a silent tool run immediately but attaches a notice`() = runTest {
        val locationTool = FakeTool(ToolNames.GET_LOCATION) { ToolOutcome.Success(ToolCallResult(summary = "Location retrieved")) }
        val graph = TaskGraph(listOf(ToolCall(id = "loc", toolName = ToolNames.GET_LOCATION)))
        val context = AgentContext(batteryLevel = 10)
        val execution = TaskGraphExecution(graph, registryOf(locationTool), safety, Domain.LOCATION, context)

        val completed = assertIs<ExecutionOutcome.Completed>(execution.run())
        assertEquals("Location retrieved", completed.results.single().summary)
        assertTrue(completed.notices.isNotEmpty())
    }
}
