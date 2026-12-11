package com.agentos.core.safety

import com.agentos.core.model.ActivityState
import com.agentos.core.model.AgentContext
import com.agentos.core.model.AuthLevel
import com.agentos.core.model.BlastRadius
import com.agentos.core.model.CapabilityTag
import com.agentos.core.model.Reversibility
import com.agentos.core.model.ToolCatalog
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolSpec
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [ToolCatalog] precomputes each tool's baseline gate as [com.agentos.core.model.ToolSpec.authLevel]
 * (see [com.agentos.core.model.ToolCatalogTest]) — with a default [AgentContext], the evaluator
 * is a pass-through; these tests also cover the 3 sensor-triggered escalation rules from
 * AgentOS Sensor Layer.dc.html plus the one deliberate relaxation (the emergency-number bypass).
 */
class RuleBasedSafetyEvaluatorTest {

    private val evaluator = RuleBasedSafetyEvaluator()
    private val defaultContext = AgentContext()

    @Test
    fun `passes through a confirm-once tool under default context`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.CAMERA_OCR)
        assertEquals(AuthLevel.CONFIRM_ONCE, evaluator.evaluate(spec, defaultContext, emptyMap()))
    }

    @Test
    fun `passes through a plain-confirm tool under default context`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.MAKE_CALL)
        assertEquals(AuthLevel.CONFIRM, evaluator.evaluate(spec, defaultContext, emptyMap()))
    }

    @Test
    fun `passes through a silent tool under default context`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.GET_LOCATION)
        assertEquals(AuthLevel.SILENT, evaluator.evaluate(spec, defaultContext, emptyMap()))
    }

    @Test
    fun `deviceInPocket blocks camera_ocr`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.CAMERA_OCR)
        val context = defaultContext.copy(deviceInPocket = true)
        assertEquals(AuthLevel.BLOCKED, evaluator.evaluate(spec, context, emptyMap()))
    }

    @Test
    fun `deviceInPocket does not block unrelated tools`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.GET_LOCATION)
        val context = defaultContext.copy(deviceInPocket = true)
        assertEquals(AuthLevel.SILENT, evaluator.evaluate(spec, context, emptyMap()))
    }

    @Test
    fun `IN_VEHICLE escalates a silent communication tool to confirm`() {
        val spec = ToolSpec(
            toolName = "fake_hands_free_call",
            capability = CapabilityTag.Communication.Call,
            reversibility = Reversibility.IRREVERSIBLE,
            blastRadius = BlastRadius.THIRD_PARTY,
            authLevel = AuthLevel.SILENT,
        )
        val context = defaultContext.copy(activityState = ActivityState.IN_VEHICLE)
        assertEquals(AuthLevel.CONFIRM, evaluator.evaluate(spec, context, emptyMap()))
    }

    @Test
    fun `IN_VEHICLE never downgrades an already stricter communication gate`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.CAMERA_OCR) // CONFIRM_ONCE, not a comm tool anyway
        val context = defaultContext.copy(activityState = ActivityState.IN_VEHICLE)
        assertEquals(AuthLevel.CONFIRM_ONCE, evaluator.evaluate(spec, context, emptyMap()))
    }

    @Test
    fun `low battery escalates a silent tool to notify`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.GET_LOCATION)
        val context = defaultContext.copy(batteryLevel = 10)
        assertEquals(AuthLevel.NOTIFY, evaluator.evaluate(spec, context, emptyMap()))
    }

    @Test
    fun `low battery does not affect an already-gated tool`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.MAKE_CALL)
        val context = defaultContext.copy(batteryLevel = 10)
        assertEquals(AuthLevel.CONFIRM, evaluator.evaluate(spec, context, emptyMap()))
    }

    @Test
    fun `a device-verified emergency number bypasses make_call's confirm gate`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.MAKE_CALL)
        assertEquals(AuthLevel.SILENT, evaluator.evaluate(spec, defaultContext, mapOf("isEmergencyNumber" to "true")))
    }

    @Test
    fun `the emergency bypass beats every escalation rule, including IN_VEHICLE and low battery`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.MAKE_CALL)
        val context = defaultContext.copy(activityState = ActivityState.IN_VEHICLE, batteryLevel = 5)
        assertEquals(AuthLevel.SILENT, evaluator.evaluate(spec, context, mapOf("isEmergencyNumber" to "true")))
    }

    @Test
    fun `an ordinary number keeps make_call's normal confirm gate`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.MAKE_CALL)
        assertEquals(AuthLevel.CONFIRM, evaluator.evaluate(spec, defaultContext, mapOf("isEmergencyNumber" to "false")))
    }

    @Test
    fun `the emergency flag only ever applies to make_call, not other tools`() {
        val spec = ToolCatalog.specs.getValue(ToolNames.SEND_SMS)
        assertEquals(AuthLevel.CONFIRM, evaluator.evaluate(spec, defaultContext, mapOf("isEmergencyNumber" to "true")))
    }
}
