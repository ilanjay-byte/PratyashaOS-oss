package com.agentos.app.telephony.incall

import android.content.Context
import android.telecom.Call
import com.agentos.app.native.executors.ContactsLookup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** One real [Call]'s state, as [CallScreen] needs it — [name] is resolved once via
 *  [ContactsLookup.queryByNumber] at snapshot-build time, same real contact-resolution [name]
 *  every other telephony surface in this app already reuses (`IncomingCallListener`, etc.). */
data class InCallSnapshot(
    val number: String,
    val name: String?,
    val state: Int,
    val isOutgoing: Boolean,
    /** [Call.Details.getConnectTimeMillis] — real epoch millis the call connected, 0 if not yet
     *  connected. [CallScreen]'s elapsed-time display derives from this rather than tracking its
     *  own separate "when did I first see ACTIVE" timestamp — one real source, not a second
     *  approximation of it. */
    val connectTimeMillis: Long,
)

/**
 * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — the plain state-holder object [AgentOsInCallService]
 * feeds and [CallActivity]/[CallScreen] read, matching [com.agentos.app.telephony.CurrentRingingCall]'s
 * existing "plain object, not a ViewModel" shape and [com.agentos.app.media.NowPlayingRegistry]'s
 * existing `StateFlow` precedent — no new architectural pattern introduced.
 *
 * Holds up to 2 live [Call] objects (the call-waiting/merge scenario Phase 3 needs) plus a
 * primary/secondary [InCallSnapshot] pair for [CallScreen] to render. [primaryCall]/[secondaryCall]
 * are the real [Call] objects [CallControlActions] (Phase 3) and [CallActivity]'s own
 * Accept/Decline/End buttons act on directly — this object is intentionally just storage +
 * derived snapshots, no action methods of its own (see [CallControlActions]'s own kdoc for why
 * that split exists).
 */
object InCallState {
    private val calls = mutableListOf<Call>()

    private val _snapshot = MutableStateFlow<InCallSnapshot?>(null)
    val snapshot: StateFlow<InCallSnapshot?> = _snapshot

    private val _secondarySnapshot = MutableStateFlow<InCallSnapshot?>(null)
    val secondarySnapshot: StateFlow<InCallSnapshot?> = _secondarySnapshot

    val primaryCall: Call? get() = calls.firstOrNull()
    val secondaryCall: Call? get() = calls.getOrNull(1)

    fun onCallAdded(appContext: Context, call: Call) {
        calls.add(call)
        refresh(appContext)
    }

    fun onCallRemoved(appContext: Context, call: Call) {
        calls.remove(call)
        refresh(appContext)
        // Real hardware gap AlarmRingingService.onDestroy's kdoc already documents for the
        // alarm case: if the call ends through anything other than CallActivity's own
        // buttons (the other party hanging up, most commonly), the still-showing screen needs
        // a callback to close itself. Single-slot, "last one registered wins" — same pattern
        // AlarmRingingService.onStoppedListener/NowPlayingRegistry.onPlaybackEndedListener
        // already use, correct here for the same reason: only one CallActivity is ever really
        // live at a time (android:launchMode="singleTask").
        if (calls.isEmpty()) onCallEndedListener?.invoke()
    }

    @Volatile private var onCallEndedListener: (() -> Unit)? = null

    fun setOnCallEndedListener(listener: (() -> Unit)?) {
        onCallEndedListener = listener
    }

    /** Re-derives both snapshots from the live [calls] list — called on every add/remove and
     *  every [Call.Callback.onStateChanged] so a state change (e.g. RINGING -> ACTIVE) is
     *  reflected without needing its own separate update path. */
    fun refresh(appContext: Context) {
        _snapshot.update { calls.getOrNull(0)?.toSnapshot(appContext) }
        _secondarySnapshot.update { calls.getOrNull(1)?.toSnapshot(appContext) }
    }

    fun isEmpty(): Boolean = calls.isEmpty()

    private fun Call.toSnapshot(appContext: Context): InCallSnapshot {
        val number = details?.handle?.schemeSpecificPart.orEmpty()
        return InCallSnapshot(
            number = number,
            name = ContactsLookup.queryByNumber(appContext, number),
            state = state,
            isOutgoing = details?.callDirection == Call.Details.DIRECTION_OUTGOING,
            connectTimeMillis = details?.connectTimeMillis ?: 0L,
        )
    }
}
