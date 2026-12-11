package com.agentos.app.telephony

/**
 * The number of whatever call is currently ringing, if any — set by [IncomingCallListener] the
 * instant it sees `CALL_STATE_RINGING`, cleared on any other call state. Exists to solve the
 * same problem [ResolveContactTool] solves for `make_call`'s "target" slot: `decline_call_with_
 * message`'s classifier rule ("decline the call and text them saying...") never names a number
 * in the utterance itself — "the call" means whatever's ringing right now, resolved at
 * execution time via [ResolveRingingNumberExecutor], not parsed out of the text.
 */
object CurrentRingingCall {
    @Volatile var number: String? = null

    // Set by RejectCallExecutor/AnswerCallExecutor right before they act on whatever's currently
    // ringing, cleared by IncomingCallListener on the next ring. Lets its own RINGING->IDLE
    // missed-call detection tell "AgentOS itself explicitly handled this call" (answered, or
    // rejected — with or without decline_call_with_message's own message) apart from a call that
    // just stopped ringing on its own — MissedCallAutoResponder only fires for the latter, so a
    // bare "reject the call"/"answer the call" doesn't also get an automatic "who's calling?"
    // text layered on top of whatever the user just explicitly did.
    @Volatile var agentHandledThisRing: Boolean = false
}
