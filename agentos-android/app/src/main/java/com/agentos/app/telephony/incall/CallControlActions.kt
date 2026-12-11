package com.agentos.app.telephony.incall

import android.telecom.Call
import kotlinx.coroutines.delay

/**
 * AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 3 — the single real code path both
 * [CallScreen]'s own button taps and the new `HoldCallExecutor`/`ResumeCallExecutor`/
 * `MergeCallsExecutor`/`SendDtmfExecutor` delegate to, so there's exactly one real
 * implementation of each action regardless of whether it was triggered by a tap or a voice
 * command — avoiding logic duplicated between UI and executor. A plain object, not tied to
 * Compose or an Activity, operating on [InCallState]'s live [Call] reference(s) — same
 * state-object-vs-action-object separation [com.agentos.app.alarm.AlarmRingingService]'s
 * companion functions (`dismiss`/`snooze`) keep from `AlarmRingingActivity`'s pure display role.
 *
 * Each function returns `false` only when there was no real live call to act on (same "found
 * something real to act on" success signal [AnswerCallExecutor]/[RejectCallExecutor]'s own
 * [InCallState]-first branch already uses) — `Call.hold()`/`unhold()`/`conference()`/
 * `playDtmfTone()` are themselves fire-and-forget with no boolean return of their own.
 */
object CallControlActions {

    fun holdCall(): Boolean {
        val call = InCallState.primaryCall ?: return false
        call.hold()
        return true
    }

    fun resumeCall(): Boolean {
        val call = InCallState.primaryCall ?: return false
        call.unhold()
        return true
    }

    /** Merges [InCallState.primaryCall] with [InCallState.secondaryCall] into a conference —
     *  only meaningful with two real live calls (the call-waiting scenario); `false` if a second
     *  call isn't currently present, a real, honest failure rather than a silent no-op, since
     *  "merge" said with only one call in progress is a genuine misunderstanding worth
     *  surfacing, not a beat-early/late timing issue. */
    fun mergeCalls(): Boolean {
        val primary = InCallState.primaryCall ?: return false
        val secondary = InCallState.secondaryCall ?: return false
        primary.conference(secondary)
        return true
    }

    /** Swaps which of two live calls is active vs. held — the real "switch calls" affordance a
     *  call-waiting scenario needs alongside merge. Same two-call precondition as [mergeCalls]. */
    fun swapCalls(): Boolean {
        val primary = InCallState.primaryCall ?: return false
        val secondary = InCallState.secondaryCall ?: return false
        if (primary.state == Call.STATE_ACTIVE) {
            primary.hold()
            secondary.unhold()
        } else {
            secondary.hold()
            primary.unhold()
        }
        return true
    }

    /** Sends each digit in [digits] as a real DTMF tone via [Call.playDtmfTone], paced with a
     *  short real delay between digits — the same pacing a physical dial pad's own debounce
     *  gives a live IVR system time to register each tone, rather than firing them
     *  instantaneously back-to-back. [digits] is assumed pre-validated (`[0-9#*]+`) by
     *  `SendDtmfExecutor`; this function itself just plays whatever characters it's given. */
    suspend fun sendDtmf(digits: String): Boolean {
        val call = InCallState.primaryCall ?: return false
        for (digit in digits) {
            call.playDtmfTone(digit)
            delay(DTMF_TONE_DURATION_MS)
            call.stopDtmfTone()
            delay(DTMF_GAP_MS)
        }
        return true
    }

    private const val DTMF_TONE_DURATION_MS = 150L
    private const val DTMF_GAP_MS = 100L
}
