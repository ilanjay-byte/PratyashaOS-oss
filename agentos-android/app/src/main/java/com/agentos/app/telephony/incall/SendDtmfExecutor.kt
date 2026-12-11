package com.agentos.app.telephony.incall

import android.content.Context
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

private val VALID_DIGITS = Regex("""^[0-9#*]+$""")

/**
 * `Call.playDtmfTone()` per digit on [InCallState]'s live call — see
 * [CallControlActions.sendDtmf]'s own kdoc for the real pacing between tones. Unlike
 * [com.agentos.app.telephony.AnswerCallExecutor]'s "a beat early/late isn't a real failure"
 * tolerance, a missing or garbled `digits` parameter is a meaningful, visible failure here — a
 * malformed DTMF string sent to a live IVR (or a payment system) is not a harmless timing
 * nit.
 */
class SendDtmfExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SEND_DTMF, appContext) {
            val digits = (parameters["digits"] as? ParamValue.StringValue)?.value
            if (digits.isNullOrBlank() || !VALID_DIGITS.matches(digits)) {
                error("invalid digits: '$digits' (expected [0-9#*]+)")
            }
            if (!CallControlActions.sendDtmf(digits)) error("no active call to send tones on")
            mapOf("digits" to digits.asParam())
        }
}
