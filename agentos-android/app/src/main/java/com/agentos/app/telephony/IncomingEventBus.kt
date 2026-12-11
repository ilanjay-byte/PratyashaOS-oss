package com.agentos.app.telephony

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** A real inbound event AgentOS itself didn't cause — an SMS arrived, a call started ringing.
 *  Mirrors [com.agentos.core.AgentFlowController]'s existing `receiveCall`/`receiveMessage`
 *  shape (domain, name, number/text) — those two methods already existed as the UI-facing half
 *  of this (surface as a result, speak it via TTS) but had no real event source wired to them
 *  until [IncomingSmsReceiver]/[IncomingCallListener]. */
sealed class IncomingEvent {
    data class Call(val name: String, val number: String) : IncomingEvent()
    data class Message(val name: String, val text: String) : IncomingEvent()
    // Emitted by AgentOsCallScreeningService when it actually rejects a known-spam call —
    // distinct from Call because the call never rings (IncomingCallListener never sees it),
    // so this is the only signal the user gets that something happened at all.
    data class CallBlocked(val name: String, val number: String) : IncomingEvent()
    // Emitted by MissedCallAutoResponder after it actually sends the "who's calling?" auto-text
    // — the passive counterpart to CallBlocked: that one fires when AgentOS acted on a spam call
    // before it rang, this one fires after an unknown, non-spam call rang and went unanswered.
    // "name" is always the raw number — by definition this only fires for numbers with no
    // contact match, see MissedCallAutoResponder.
    data class MissedCallAutoTexted(val number: String) : IncomingEvent()
    // Emitted by AgentOsCallScreeningService when UnknownCallerPolicy is on and it rejects a
    // call purely for having no contact match — distinct from CallBlocked (which fires for a
    // number already flagged spam) so the user can tell the two reasons apart. Same "name is
    // always the raw number" shape MissedCallAutoTexted already documents for itself.
    data class UnknownCallSilenced(val number: String) : IncomingEvent()
    // AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — emitted by MainActivity when an external
    // app hands AgentOS a real ACTION_SENDTO sms/smsto/mms/mmsto intent (e.g. tapping "Message"
    // on a contact elsewhere on the OS) — one of the 4 real components Android requires before
    // ever offering AgentOS as a default-SMS-app candidate (see AndroidManifest.xml's own note).
    // "body" is the OS-supplied "sms_body" extra when present; often absent (a bare "message
    // this contact" tap carries no text), in which case there's nothing to send yet.
    data class ComposeMessageRequested(val target: String, val body: String?) : IncomingEvent()
    // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — emitted by CallActivity's ringing-mode
    // "decline with message" button. CallActivity is its own separate Activity/Compose tree (it
    // must render over the lock screen even when MainActivity isn't foreground — see its own
    // kdoc), so it has no direct AgentFlowController reference; this reaches AgentOSScreen's
    // existing collector the same way ComposeMessageRequested already does. No target/number
    // needed — same "at most one call this can mean" reasoning REJECT_CALL/ANSWER_CALL already
    // rely on; the real decline_call_with_message task graph resolves the ringing number itself
    // via ResolveRingingNumberExecutor.
    data class DeclineCallWithMessageRequested(val message: String) : IncomingEvent()
    // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — emitted by MainActivity.handleDialIntent for
    // a real ACTION_DIAL/ACTION_VIEW(tel:) intent (e.g. tapping a phone number elsewhere on the
    // OS) — the real dial-pad entry point RoleManager.ROLE_DIALER eligibility requires. "number"
    // is null for a bare ACTION_DIAL with no data (open the pad blank); non-null pre-fills it,
    // same "extract the real target, hand it to the existing UI" shape ComposeMessageRequested
    // already established for SENDTO.
    data class DialRequested(val number: String?) : IncomingEvent()
}

/**
 * Decouples the two real event sources (a manifest [android.content.BroadcastReceiver] for SMS,
 * a plain [android.telephony.TelephonyCallback]/`PhoneStateListener` for calls — neither has an
 * Activity or the live [com.agentos.core.AgentFlowController] instance to call directly) from
 * `AgentOSScreen`, which collects this and forwards into `controller.receiveCall`/
 * `receiveMessage`. Same singleton-object-with-a-flow shape as
 * [com.agentos.app.native.sensor.AgentContextRepository]/`PixabayConnector.nowPlaying` elsewhere
 * in this codebase — not a new pattern.
 */
object IncomingEventBus {
    // Buffered, not conflated: a call arriving right after an SMS shouldn't drop either —
    // these are discrete events, not a continuously-updating snapshot like AgentContext.
    private val _events = MutableSharedFlow<IncomingEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<IncomingEvent> = _events.asSharedFlow()

    fun emit(event: IncomingEvent) {
        _events.tryEmit(event)
    }
}
