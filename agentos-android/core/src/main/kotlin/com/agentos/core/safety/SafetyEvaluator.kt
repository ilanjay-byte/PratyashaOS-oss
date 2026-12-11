package com.agentos.core.safety

import com.agentos.core.model.ActivityState
import com.agentos.core.model.AgentContext
import com.agentos.core.model.AuthLevel
import com.agentos.core.model.CapabilityTag
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolSpec

fun interface SafetyEvaluator {
    /** `params` is the node's fully merged param map (dependsOn context-merge included, same
     *  value TaskGraphExecution is about to pass to the tool itself) — lets a rule react to the
     *  actual resolved target, not just static spec/sensor context. See
     *  RuleBasedSafetyEvaluator's emergency-number check for why that's needed. */
    fun evaluate(spec: ToolSpec, context: AgentContext, params: Map<String, String>): AuthLevel
}

/**
 * [ToolCatalog][com.agentos.core.model.ToolCatalog] precomputes each tool's baseline gate as
 * [ToolSpec.authLevel] (reversibility × blast radius × auth scope — see
 * AgentOS Tool Registry.dc.html); this layers the sensor-triggered escalation rules from
 * AgentOS Sensor Layer.dc.html on top, using live [AgentContext] from the Sensor layer.
 * Rules only ever escalate (or hard-block), never relax, a tool's baseline gate — with one
 * deliberate exception, the emergency-number bypass below.
 */
class RuleBasedSafetyEvaluator : SafetyEvaluator {
    private companion object {
        const val LOW_BATTERY_THRESHOLD = 15
    }

    override fun evaluate(spec: ToolSpec, context: AgentContext, params: Map<String, String>): AuthLevel {
        // The one deliberate relaxation this evaluator makes: a CONFIRM sheet is itself a
        // safety defect on a real emergency call — every second it costs matters. Only ever
        // fires for a number the *device itself* has verified as a real emergency number
        // (TelephonyManager.isEmergencyNumber/PhoneNumberUtils — see ResolveContactTool /
        // EmergencyNumbers — never inferred from how the utterance was phrased), so this can't
        // be tricked into skipping the gate for an ordinary call just by wording a request a
        // certain way.
        if (spec.toolName == ToolNames.MAKE_CALL && params["isEmergencyNumber"] == "true") {
            return AuthLevel.SILENT
        }
        if (context.deviceInPocket && spec.capability == CapabilityTag.Device.CameraOcr) {
            return AuthLevel.BLOCKED
        }
        if (context.activityState == ActivityState.IN_VEHICLE &&
            (spec.capability == CapabilityTag.Communication.Call || spec.capability == CapabilityTag.Communication.Sms) &&
            spec.authLevel < AuthLevel.CONFIRM
        ) {
            return AuthLevel.CONFIRM
        }
        // Deliberately NOT escalated here: AnswerCall/RejectCall are the hands-free alternative
        // to fumbling with the phone while driving — forcing a CONFIRM tap on them in a vehicle
        // would defeat the safety reason MAKE_CALL/SEND_SMS get escalated above.
        if (context.batteryLevel < LOW_BATTERY_THRESHOLD && spec.authLevel == AuthLevel.SILENT) {
            return AuthLevel.NOTIFY
        }
        return spec.authLevel
    }
}
