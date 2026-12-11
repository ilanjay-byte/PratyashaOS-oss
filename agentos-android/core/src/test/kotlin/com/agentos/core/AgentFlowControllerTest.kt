@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.agentos.core

import com.agentos.core.classify.IntentClassifier
import com.agentos.core.context.ConversationLog
import com.agentos.core.model.AgentContext
import com.agentos.core.model.AuthLevel
import com.agentos.core.model.BlastRadius
import com.agentos.core.model.CapabilityTag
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
import com.agentos.core.planning.TaskGraphBuilder
import com.agentos.core.tools.ToolRegistry
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fakes stand in for real Layer 2 executors (Android-only, can't run on the JVM) — they
 * exercise [AgentFlowController]'s state machine against the real catalog gates.
 */
private class FakeTool(
    override val name: String,
    override val spec: ToolSpec = ToolCatalog.specs.getValue(name),
    private val onExecute: suspend (Map<String, String>) -> ToolOutcome,
) : Tool {
    override fun describe(params: Map<String, String>): String = "$name(${params.values.joinToString()})"
    override suspend fun execute(params: Map<String, String>): ToolOutcome = onExecute(params)
}

private fun realRegistry(): ToolRegistry = ToolRegistry().apply {
    register(FakeTool(ToolNames.SET_ALARM) { params -> ToolOutcome.Success(ToolCallResult(summary = "Alarm set for ${params["hour"]} AM")) })
    register(FakeTool(ToolNames.SET_TIMER) { params -> ToolOutcome.Success(ToolCallResult(summary = "Timer set for ${params["seconds"]}s")) })
    // Stands in for ResolveContactTool: a raw number passes straight through (mirrors
    // looksLikePhoneNumber's fast path), since these tests only submit numeric "Call" text.
    register(FakeTool(ToolNames.RESOLVE_CONTACT) { params -> ToolOutcome.Success(ToolCallResult(summary = params["target"].orEmpty(), details = mapOf("number" to params["target"].orEmpty()))) })
    register(FakeTool(ToolNames.MAKE_CALL) { params -> ToolOutcome.Success(ToolCallResult(summary = "Calling ${params["number"]}")) })
    register(FakeTool(ToolNames.SEND_SMS) { params -> ToolOutcome.Success(ToolCallResult(summary = "Message sent to ${params["number"]}")) })
    register(FakeTool(ToolNames.GET_LOCATION) { ToolOutcome.Success(ToolCallResult(summary = "Location retrieved")) })
    register(FakeTool(ToolNames.CAMERA_OCR) { ToolOutcome.Success(ToolCallResult(summary = "Scanned")) })
}

class AgentFlowControllerTest {

    @Test
    fun `starts idle`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        val state = controller.state.value
        assertTrue(state.idle)
        assertNull(state.result)
        assertNull(state.sheet)
    }

    @Test
    fun `submitting text immediately flips to thinking`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitText("Set an alarm for 7 AM")
        val state = controller.state.value
        assertTrue(state.thinking)
        assertTrue(!state.idle)
    }

    @Test
    fun `an unambiguous silent tool auto-executes straight to a result`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitText("Set an alarm for 7 AM")
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.sheet)
        assertEquals(Domain.CLOCK, state.result?.domain)
        assertEquals("Alarm set for 7 AM", state.result?.title)
    }

    @Test
    fun `set_timer auto-executes straight to a result, same as set_alarm`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitText("Set a timer for 5 minutes")
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.sheet)
        assertEquals(Domain.CLOCK, state.result?.domain)
        assertEquals("Timer set for 300s", state.result?.title)
    }

    @Test
    fun `a confirm-gated tool pauses for a plain confirm, no auth`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitText("Call 9876543210")
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(SheetKind.CONFIRM, state.sheet)
        assertTrue(!state.confirmRequiresAuth)
        assertEquals("make_call(9876543210)", state.confirmDescription)
    }

    @Test
    fun `approving a confirm-gated tool produces a live result`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitText("Call 9876543210")
        advanceUntilIdle()

        controller.approve()
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.sheet)
        assertEquals("Calling 9876543210", state.result?.title)
    }

    @Test
    fun `submitDirectAction skips classify-plan, running the given tool call straight through the same CONFIRM pipeline`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitDirectAction(
            Domain.TELEPHONY,
            ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, params = mapOf("number" to "9876543210")),
        )
        advanceUntilIdle()

        // Identical CONFIRM gate to the classify->plan path above — same tool, same gate,
        // just skipping straight to execution with the caller's own params.
        val paused = controller.state.value
        assertEquals(SheetKind.CONFIRM, paused.sheet)
        assertEquals("make_call(9876543210)", paused.confirmDescription)

        controller.approve()
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.sheet)
        assertEquals(Domain.TELEPHONY, state.result?.domain)
        assertEquals("Calling 9876543210", state.result?.title)
    }

    @Test
    fun `a biometric-gated tool authenticates before producing a result`() = runTest {
        val biometricSpec = ToolSpec(
            toolName = "fake_biometric_tool",
            capability = CapabilityTag.Device.Location,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.FINANCIAL,
            authLevel = AuthLevel.CONFIRM_BIOMETRIC,
        )
        val registry = ToolRegistry().apply {
            register(FakeTool("fake_biometric_tool", biometricSpec) { ToolOutcome.Success(ToolCallResult(summary = "Paid")) })
        }
        val classifier = IntentClassifier { text -> ClassifiedIntent(Domain.TELEPHONY, "pay", emptyMap(), text) }
        val planner = TaskGraphBuilder { intent ->
            if (intent.action == "pay") TaskGraph(listOf(ToolCall(id = "pay", toolName = "fake_biometric_tool"))) else null
        }
        val controller = AgentFlowController(this, registry, classifier, planner)

        controller.submitText("Pay Rahul")
        advanceUntilIdle()
        assertTrue(controller.state.value.confirmRequiresAuth)

        controller.approve()
        assertTrue(controller.state.value.authing)
        assertEquals(SheetKind.CONFIRM, controller.state.value.sheet)

        advanceUntilIdle()
        val state = controller.state.value
        assertTrue(!state.authing)
        assertNull(state.sheet)
        assertEquals("Paid", state.result?.title)
    }

    @Test
    fun `cancelling mid-authentication aborts the pending result`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitText("Call 9876543210")
        advanceUntilIdle()
        controller.approve()

        controller.cancelSheet()
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.sheet)
        assertTrue(!state.authing)
        assertNull(state.result)
    }

    @Test
    fun `speech-recognition silence markers never reach the classifier`() = runTest {
        var classified = false
        val classifier = IntentClassifier { text -> classified = true; ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), text) }
        val controller = AgentFlowController(this, realRegistry(), classifier = classifier)
        controller.submitText("[BLANK_AUDIO]")
        advanceUntilIdle()
        assertEquals("I didn't catch that — try again.", controller.state.value.error)
        assertTrue(!classified)
    }

    @Test
    fun `unsupported requests are refused instead of guessed`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitText("How stressed am I right now?")
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.result)
        assertEquals("I don't have a way to do that yet.", state.error)
    }

    @Test
    fun `requests for domains dropped in the merge are also refused`() = runTest {
        // A fake classifier, not a real utterance guess — decouples this test from whatever
        // RuleBasedIntentClassifier actually recognizes today. That's not hypothetical: this
        // test used to submit "Set a timer for 5 minutes" on the assumption nothing built it,
        // until set_timer became a real, wired capability (2026-08-21) and this same phrase
        // started reaching a real TaskGraphBuilder case instead — see
        // AGENTOS_FEATURE_BACKLOG.md. This exercises TaskGraphBuilder returning null for a
        // domain/action pair it has no `when` branch for at all, distinct from the plain-UNKNOWN
        // path the test above covers (a classified, not just an unrecognized, intent).
        val classifier = IntentClassifier { text -> ClassifiedIntent(Domain.CLOCK, "not_a_real_action", emptyMap(), text) }
        val controller = AgentFlowController(this, realRegistry(), classifier = classifier)
        controller.submitText("Set a timer for 5 minutes")
        advanceUntilIdle()

        // An invented action now gets the closest real ones (IntentRecovery), not a dead end.
        val state = controller.state.value
        assertTrue(state.error!!.startsWith("I'm not sure how to do that exactly. Did you mean"), state.error)
        assertTrue(state.suggestions.any { it.label == "Set a timer" })
    }

    @Test
    fun `startListening enters real listening state with no scripted transcript`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.startListening()

        val state = controller.state.value
        assertTrue(state.listening)
        assertTrue(!state.thinking)
        assertEquals("", state.transcript)
        assertNull(state.sheet)
    }

    @Test
    fun `startListening clears a previous result before capturing again`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitText("Set an alarm for 7 AM")
        advanceUntilIdle()
        assertEquals(Domain.CLOCK, controller.state.value.result?.domain)

        controller.startListening()
        assertNull(controller.state.value.result)
    }

    @Test
    fun `every submitted turn is recorded to the Context DB, including unresolved ones`() = runTest {
        val recorded = mutableListOf<Triple<String, Domain?, String?>>()
        val log = ConversationLog { utterance, domain, action -> recorded += Triple(utterance, domain, action) }
        val controller = AgentFlowController(this, realRegistry(), conversationLog = log)

        controller.submitText("Set an alarm for 7 AM")
        advanceUntilIdle()
        controller.submitText("How stressed am I right now?")
        advanceUntilIdle()

        assertEquals(2, recorded.size)
        assertEquals(Triple("Set an alarm for 7 AM", Domain.CLOCK, "set_alarm"), recorded[0])
        assertEquals(Triple("How stressed am I right now?", null, null), recorded[1])
    }

    @Test
    fun `stop mid-listen resets the capture state immediately without waiting`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.triggerDemo("Where am I")
        advanceTimeBy(200) // partway through typing

        controller.stop()
        val state = controller.state.value
        assertTrue(!state.listening)
        assertTrue(!state.thinking)
        assertEquals("", state.transcript)
        assertNull(state.sheet)
    }

    @Test
    fun `dismiss clears a live result card`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.submitText("Set an alarm for 7 AM")
        advanceUntilIdle()
        assertEquals(Domain.CLOCK, controller.state.value.result?.domain)

        controller.dismiss()
        assertNull(controller.state.value.result)
    }

    @Test
    fun `low battery sensor context adds a notice to an auto-executed result`() = runTest {
        val controller = AgentFlowController(this, realRegistry(), contextProvider = { AgentContext(batteryLevel = 10) })
        controller.submitText("Where am I")
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals("Location retrieved", state.result?.title)
        assertTrue(state.notice != null)
    }

    @Test
    fun `deviceInPocket sensor context blocks camera_ocr instead of confirming`() = runTest {
        val controller = AgentFlowController(this, realRegistry(), contextProvider = { AgentContext(deviceInPocket = true) })
        controller.submitText("Scan this text")
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.sheet)
        assertNull(state.result)
        assertTrue(state.error?.startsWith("Blocked:") == true)
    }

    @Test
    fun `AwaitingPermission surfaces as a one-shot permissionRequest, then resumes on grant`() = runTest {
        // Stands in for a real PERMISSION_DENIED -> NeedsPermission (ToolExecutorAdapter) the
        // first time GET_LOCATION runs without ACCESS_FINE_LOCATION granted yet; the second call
        // (after the UI's system dialog reports back) is what a real grant looks like.
        var attempt = 0
        val registry = ToolRegistry().apply {
            register(
                FakeTool(ToolNames.GET_LOCATION) {
                    attempt++
                    if (attempt == 1) ToolOutcome.NeedsPermission(listOf("android.permission.ACCESS_FINE_LOCATION"))
                    else ToolOutcome.Success(ToolCallResult(summary = "Location retrieved"))
                },
            )
        }
        val controller = AgentFlowController(this, registry)
        controller.submitText("Where am I")
        advanceUntilIdle()

        val awaiting = controller.state.value
        assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), awaiting.permissionRequest)
        assertTrue(!awaiting.idle)

        controller.onPermissionResult(true)
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.permissionRequest)
        assertEquals("Location retrieved", state.result?.title)
    }

    @Test
    fun `denying the system permission dialog ends the plan as a clean typed failure, not a re-prompt loop`() = runTest {
        val registry = ToolRegistry().apply {
            register(FakeTool(ToolNames.GET_LOCATION) { ToolOutcome.NeedsPermission(listOf("android.permission.ACCESS_FINE_LOCATION")) })
        }
        val controller = AgentFlowController(this, registry)
        controller.submitText("Where am I")
        advanceUntilIdle()
        assertEquals(listOf("android.permission.ACCESS_FINE_LOCATION"), controller.state.value.permissionRequest)

        controller.onPermissionResult(false)
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.permissionRequest)
        assertNull(state.result)
        assertTrue(state.error != null)
    }

    @Test
    fun `a proactively-submitted SUGGEST-gated graph renders as a dismissible card, not a modal, then executes on approve`() = runTest {
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0 — the real entry point a scheduled/proactive
        // proposal uses (submitDirectAction's TaskGraph overload), not classify/plan at all.
        val suggestSpec = ToolSpec(
            toolName = "fake_suggested_tool",
            capability = CapabilityTag.Device.StatusQuery,
            reversibility = Reversibility.REVERSIBLE,
            blastRadius = BlastRadius.SELF_ONLY,
            authLevel = AuthLevel.SUGGEST,
        )
        val registry = ToolRegistry().apply {
            register(FakeTool("fake_suggested_tool", suggestSpec) { ToolOutcome.Success(ToolCallResult(summary = "Reminder added")) })
        }
        val controller = AgentFlowController(this, registry)

        controller.submitDirectAction(Domain.CALENDAR, TaskGraph(listOf(ToolCall(id = "suggest", toolName = "fake_suggested_tool"))))
        advanceUntilIdle()

        val awaiting = controller.state.value
        assertEquals(SheetKind.SUGGEST, awaiting.sheet)
        assertEquals("fake_suggested_tool()", awaiting.suggestionDescription)
        assertTrue(!awaiting.idle)

        controller.approve()
        advanceUntilIdle()

        val state = controller.state.value
        assertNull(state.sheet)
        assertEquals("Reminder added", state.result?.title)
    }

    @Test
    fun `receiving an inbound call surfaces a result directly`() = runTest {
        val controller = AgentFlowController(this, realRegistry())
        controller.receiveCall("Priya Sharma", "+91 98765 43210")

        val state = controller.state.value
        assertEquals(Domain.TELEPHONY, state.result?.domain)
        assertEquals("Incoming call: Priya Sharma", state.result?.title)
    }
}
