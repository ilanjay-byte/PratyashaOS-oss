# AgentOS — Feature Backlog

AgentOS isn't a full-blown OS yet — this file is the running stock of what's known to
be missing, per mobile service, so nothing identified in a review gets silently
dropped just because we moved on to build something else. Update it whenever a gap
review turns up items not built immediately, and check items off (with the commit
that closed them) as they land.

**The strategic priority is the top section, not service-by-service depth.** The
whole point of AgentOS is to *be* the agent layer across services, not to rebuild
each stock app one at a time — a phone with 10 competent single-service tools isn't
a demonstration of an agentic OS, a phone that reliably chains 3 of them from one
sentence is. Every gap review below should end by asking "what compound instruction
does this unlock," not just "is this tool now industry-standard."

---

## Cross-service / compound agentic demonstrations — THE priority

**Already shipped**, proof the pattern works:
- `make_call_and_save_contact` — telephony + contacts (one sentence, 3-node graph)
- `decline_call_with_message` — telephony (reject) + messaging (send_sms), racing a
  live ringing window
- `callback_last_call` — telephony read (call log) → telephony write (make_call)
- `call_log_query` — read-only cross-check example (contacts name resolution folded
  into a telephony read)
- `reply_to_last_message` — messaging read (SMS inbox) → messaging write (send_sms),
  same shape as `callback_last_call` one domain over
- `read_message_and_call_back` — "read my last message from X and call them back":
  messaging read (`message_log_query`, filtered to a resolve_contact-supplied
  number) → telephony write (`make_call`), 3-node graph. **Done 2026-08-21.**
- `who_called_and_texted` — "who called me and did they text too?": telephony read
  (`call_log_query`) → messaging read (`message_log_query`, reusing call_log's own
  resolved number, no separate resolve node needed) — both SILENT, no CONFIRM gate
  on either half. **Done 2026-08-21.** First 2-read (no write) compound; proved
  `MessageLogQueryExecutor`/`SmsLogLookup` can filter to one specific resolved
  number (`PhoneNumberUtils.compare`, not string equality — a contact's stored
  number and an SMS provider address routinely differ in formatting), which is
  what unblocked `read_message_and_call_back` above too.

**Backlog of compound demos still blocked on a missing component tool:**
- [x] "Text Priya saying I'm on my way and call her in 10 minutes" — messaging +
  clock/reminder. Was blocked on "some form of scheduled/deferred action, which
  doesn't exist as a concept anywhere yet" — unblocked once
  AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0 built exactly that primitive
  (`ScheduledIntentEntity`/`ScheduledIntentScheduler`) for the proactive layer.
  **Done 2026-09-12.** New `send_sms_and_schedule_call` — a 3-node graph
  (`resolve_contact` → `send`/`schedule_call`, both independent dependents of the
  one resolve, same shape `who_called_and_texted` uses): the immediate half
  (`send_sms`) runs now through the normal pipeline, unchanged CONFIRM gate and
  all; the deferred half is a new `schedule_delayed_call` tool (SILENT,
  `ScheduleDelayedCallExecutor`) that reuses `ScheduledIntentScheduler.schedule()`
  exactly as every Phase 1/2 proactive feature already does — a real
  `make_call` graph surfaces as a real SUGGEST card at the requested time, which
  still needs an explicit tap (itself hitting `make_call`'s own normal CONFIRM
  gate) before anything is actually dialed. Deliberate design choice, not an
  oversight: no new auto-executing "deferred action" concept was invented —
  "none of them execute without a tap" holds even for a user-authorized deferred
  call, not just an AgentOS-initiated proposal. New classifier rules (both
  `text/message X saying Y and call them in N minutes/hours` and `send a message
  to X saying Y and call...` phrasings, minutes/hours normalized to one
  `delayMinutes` slot) — found and fixed a real pre-existing latent ambiguity
  along the way: the classifier picks the first *rule* in list order that
  matches anywhere in the text, not the rule whose match starts earliest, so
  the two new rules needed the more specific "send...to..." variant listed
  first (the same latent ordering risk exists between the two original plain
  `send_sms` rules, untested there, not fixed here since it's pre-existing
  behavior this change doesn't otherwise touch). `ToolCatalog` now 61 tools.
  New debug harness action `ACTION_TEST_SEND_AND_SCHEDULE_CALL`
  (`HardwareAuditDebugReceiver`) confirms the immediate half through a real
  classify->plan->execute run; the deferred half's own real SUGGEST card is
  confirmable via `ProactiveLayerDebugReceiver`'s existing `LIST` action ~10
  minutes later. `:core:test`/`:app:testDebugUnitTest`/`:app:assembleDebug` all
  pass.

  **Real F34 hardware verification, 2026-09-12, full loop confirmed end to end**:
  `ACTION_TEST_SEND_AND_SCHEDULE_CALL` — real classify->plan->execute run resolved
  the real test contact, hit the real `send_sms` CONFIRM gate, and genuinely sent
  the SMS (`"Message sent to +919876501234"`); `schedule_call` genuinely persisted
  a real `PENDING` `ScheduledIntentEntity` row, trigger-time math confirmed correct
  to the millisecond. The real `AlarmManager` registration fired **exactly on
  time** (10:00 minutes after scheduling, to the second — confirmed via
  `ScheduledIntentFireReceiver`'s own broadcast timestamp against the schedule
  call's), transitioning the row to `FIRED`. The real production entry point
  (not just the debug LIST) was also confirmed: once a state refresh occurred,
  the home screen's real SUGGESTIONS card rendered the exact coded description
  ("Call Ilan Jio Number — you asked for this reminder earlier?"), and tapping
  Approve correctly re-entered `submitDirectAction`, correctly surfacing
  `make_call`'s own pre-existing CONFIRM sheet ("AgentOS wants to: Call
  +919876501234") — full proof "none of them execute without a tap" holds all
  the way through a user-authorized deferred action, not just an
  AgentOS-initiated one.

  Two real, honest findings surfaced along the way: (1) the home screen's
  SUGGESTIONS card does not refresh automatically when a background alarm fires
  while the app is already idle — it only reloads on an idle-state *transition*
  (`LaunchedEffect(uiState.idle)`), confirmed by needing to submit an unrelated
  trivial command before the real, already-`FIRED` card appeared. Pre-existing
  behavior shared by every SUGGEST-tier feature since Phase 1, not something
  this change introduced — surfaced here because this is the first one tested
  after a long real idle wait. (2) `am force-stop`/`am kill` still don't
  actually restart this app's process (same Device-Owner-persistent-Home-app
  behavior AGENTOS_PROACTIVE_LAYER_PLAN.md's workout-recommendation testing
  already found) — relaunching via `am start` reuses the existing Activity
  instance rather than triggering a fresh `onCreate()`, confirmed again here
  independently. Neither finding blocks or weakens this feature; both are
  pre-existing platform/architecture facts this session's testing happened to
  exercise for the first time in this exact way.

  The very last click (confirming the actual outgoing call, past `make_call`'s
  own already-independently-verified CONFIRM gate) missed its target due to a
  screenshot-coordinate-scaling mistake in this session's own test tooling, not
  a product issue — no call was placed, and none was needed to prove this
  feature's own new scope, which ends at "correctly surfaces `make_call`'s
  normal CONFIRM gate with the right number." `make_call`'s CONFIRM->dial path
  itself has its own extensive prior real-call verification elsewhere in this
  file (dual-SIM testing, etc.), not re-litigated here.
- [x] "Block this number and delete our message thread" — telephony (`block_number`,
  done) + messaging. Was blocked on the default-SMS-app role (messaging Tier 2,
  below) for the delete half — unblocked once the user explicitly authorized
  AgentOS taking over that real system role (asked via `AskUserQuestion` first,
  since nearly everything left in this backlog needed a real, hard-to-reverse
  system-role change on the user's real daily-use phone — "a decision only they
  can make," not one to default into). **Software complete 2026-09-15.** New
  `block_and_delete_thread` compound (`Domain.TELEPHONY`): one `resolve_contact`
  with two independent dependents (`block_number` + the new
  `delete_message_thread`), same fan-out shape `send_sms_and_schedule_call` and
  `who_called_and_texted` already established. `block_number` keeps its existing
  CONFIRM gate unchanged; `delete_message_thread` is CONFIRM too (see Tier 2
  below — it's a real, irreversible `ContentResolver.delete`).

  New debug harness action `ACTION_TEST_BLOCK_AND_DELETE_THREAD` deliberately
  does **not** reuse this file's shared `AUDIT_TEST_CONTACT_NAME`/
  `AUDIT_TEST_PHONE_NUMBER` (the real number every other telephony/messaging
  audit in `HardwareAuditDebugReceiver` depends on) — `block_number` is
  `IRREVERSIBLE` (no `unblock_number` tool exists), so blocking that shared
  number for real would permanently break every other audit in the file. Uses
  its own disposable `BLOCK_TEST_CONTACT_NAME`/`BLOCK_TEST_PHONE_NUMBER`
  instead, created inline by the test itself. `:core:test`/
  `:app:testDebugUnitTest`/`:app:assembleDebug` all pass.

  **Real F34 hardware verification, 2026-09-15**: `ACTION_TEST_BLOCK_AND_DELETE_THREAD`
  ran the real compound end to end — classified, planned as the 3-node graph, both
  CONFIRM gates fired and were approved, `block_number` genuinely persisted
  `+15551230199` into the real `spam_number` Room table (confirmed by pulling
  `agentos.db`/`-wal`/`-shm` off-device and reading the row directly — Room's WAL
  mode meant the checked-out main `.db` file alone looked empty even though the
  write had committed, a real gotcha worth remembering for any future on-device
  DB verification, not a bug). `delete_message_thread` correctly reported
  `deletedCount=0` ("Nothing to delete") for this disposable contact, which never
  had a real message thread — the honest, correct result, not a failure; deletion
  itself was independently proven for real against a different, populated thread
  (see Tier 2 below).
- [x] "If it's a missed call from an unknown number, text asking who's calling" —
  telephony read + messaging write, spam-adjacent. Needs: caller-unknown detection
  (already have `caller_id_lookup`) chained into `send_sms` with contact resolution.
  **Done 2026-09-01.** Not a spoken command — a reactive background trigger, same
  "acts automatically, no CONFIRM sheet" shape `AgentOsCallScreeningService`
  already set for spam. `IncomingCallListener` now distinguishes RINGING->OFFHOOK
  (answered) from RINGING->IDLE (never answered — a genuine miss, was previously
  collapsed into one "not RINGING" branch); a miss triggers the new
  `MissedCallAutoResponder`, which skips saved contacts and already-spam-flagged
  numbers, dedupes per number for the process lifetime, and otherwise sends "Sorry
  I missed your call — who's this?" directly via `SendSmsExecutor`. A new
  `CurrentRingingCall.agentHandledThisRing` flag (set by `RejectCallExecutor`/
  `AnswerCallExecutor` before they act) stops a bare `reject_call` or
  `decline_call_with_message`'s own text from also getting a redundant auto-text
  layered on top. Compiles clean, `:core:test` passes; verified via the new
  `ACTION_TEST_MISSED_CALL_AUTO_TEXT` debug hook up to (not through) real hardware
  — a live ringing/unanswered call and the real IncomingCallListener detection
  path itself still need the F34 on USB, pending.
  **Changed 2026-12-04 (security pass, PR #50):** off by default, with a switch in
  Your profile → Missed calls. When on, it only texts Indian mobile numbers (never
  short codes, 1800/1900, foreign, withheld or alphanumeric callers), each number at
  most once (persisted across restarts), at most 3 a day. `caller_id_lookup` is
  on-device now (saved contact + block list); Numverify was removed. See "Security
  pass" at the end of this file.

---

## Telephony — remaining backlog (gap review 2026-08-21)

Shipped this review: `decline_call_with_message`, `call_log_query`,
`callback_last_call`, emergency-number CONFIRM bypass.

**Tier 1 — cheap, no new Android role:**
- [x] Silence unknown callers / filter non-contacts — extends the
  `AgentOsCallScreeningService` role already held, one more policy alongside the
  spam-list check it already does. **Done 2026-09-01** as a persisted
  `UnknownCallerPolicy` toggle (thin SharedPreferences wrapper, same shape
  `DismissedReminders` already uses — off by default), read by
  `AgentOsCallScreeningService.onScreenCall` right after its existing spam check.
  `silence_unknown_callers` (CONFIRM — a real, ongoing change that could hide a
  genuinely important unrecognized call) / `stop_silencing_unknown_callers`
  (SILENT, reverting to the open default). New `IncomingEvent.UnknownCallSilenced`
  trace, distinct from `CallBlocked` so the user can tell "no contact match" apart
  from "flagged spam."
  **Corrected 2026-09-16** (found during a live-call-screening feasibility spike,
  see below): the "no gentler primitive exists" claim above was wrong.
  `CallResponse.Builder.setSilenceCall` (API 31+) genuinely does let the call keep
  ringing/appear normally while suppressing the audible/vibration alert, instead of
  the hard `disallowCall`+`rejectCall` this feature originally used. Fixed —
  `AgentOsCallScreeningService` now silences (not rejects) an unknown, non-spam
  caller when the toggle is on, falling back to the old hard-reject only on
  API < 31 (this app's `minSdk` is 26). Known spam numbers are still genuinely
  rejected, unchanged. Toggle logic re-verified on the real F34 after the fix
  (`TEST_SILENCE_UNKNOWN_CALLERS`); the live `setSilenceCall` behavior itself
  (does the phone really keep ringing silently rather than dropping the call)
  still needs a real incoming call from a second device to verify end to end —
  same class of already-accepted real-hardware-only gap this project's own
  `merge_calls` entry documents for itself, not achievable opportunistically.
- [x] Dual-SIM awareness in `make_call` (the F34 is dual-SIM) —
  `SubscriptionManager` + `PhoneAccountHandle`. **Done 2026-09-01.** An optional
  trailing "on/using/via/from (my) SIM 1/2" clause (digit or word form) is
  stripped from the classified target and normalized to "1"/"2"; `MakeCallExecutor`
  resolves it to a real `PhoneAccountHandle` via `SubscriptionManager`'s active
  subscription list (matched by slot index) + `TelephonyManager.getSubscriptionId
  (PhoneAccountHandle)` (API 30+, confirmed via the real SDK's api-versions.xml —
  guarded, this app's minSdk is 26) against `TelecomManager.
  getCallCapablePhoneAccounts()` — never assumes that list is already in slot
  order. Resolution failing for any reason degrades gracefully (places the call on
  the system default anyway, `simResolved=false` in the result) rather than
  blocking the call, same shape `PlayArchiveMediaExecutor`'s own `formatFallback`
  already uses.
- [x] Mute / speakerphone during an active call — `AudioManager.setMicrophoneMute()`/
  `setSpeakerphoneOn()`, no default-Dialer role needed (unlike hold/DTMF below).
  **Done 2026-09-01** as 4 discrete no-param tools (`mute_call`/`unmute_call`/
  `speakerphone_on`/`speakerphone_off`, same shape `PAUSE_MEDIA`/`RESUME_MEDIA`
  already use), all SILENT — same "live moment, no CONFIRM" reasoning
  `ANSWER_CALL`/`REJECT_CALL` document. `mute_call`'s own classifier rule requires
  "the call"/"myself"/"my mic" so it doesn't swallow bare "mute" (already
  `set_media_volume`'s own rule, level=0) — placed before that MEDIA rule in list
  order, same "specific before generic catch-all" convention every compound rule
  in this file already follows; a regression test confirms bare "mute" still
  routes to `set_media_volume`, not `mute_call`.

All three: compiles clean, `:core:test` passes (`ToolCatalog` now has 48 tools),
`:app:assembleDebug` succeeds. **Real hardware verification 2026-09-02**, F34
back on wireless debugging: `ACTION_TEST_CALL_AUDIO_CONTROLS` — all 4 mute/
unmute/speakerphone executors succeeded with correct `AudioManager` state
changes. `ACTION_TEST_SILENCE_UNKNOWN_CALLERS` — toggle persists correctly via
real `SharedPreferences`, decision flips REJECTED/allowed exactly with it.
`ACTION_TEST_DUAL_SIM_CALL` — SIM 1 (the only currently-active subscription,
confirmed via `dumpsys telephony.registry`: phoneId=1 shows no active
subscription right now) resolved a real `PhoneAccountHandle`
(`simResolved=true`); SIM 2 correctly reported `simResolved=false` and fell back
to the default account rather than failing the call — exactly the designed
graceful-degradation path, not a bug, confirmed by the same `dumpsys` output
showing phoneId=1 genuinely has nothing to resolve to right now. 2 real test
calls placed and received. **Still pending**: the *audible* mute/speaker/
silence-unknown-callers confirmation, which needs a live 2-party call and/or a
second phone to call in from — not available this session.

**Tier 2 — needs the app to become (or act as) the default Dialer/InCallService,
a deliberate architecture decision, not a quick add:**

Underway 2026-09-15/16 (plan: `~/.claude/plans/serialized-meandering-reef.md`) — user
explicitly authorized "build it in full" after being told the real Android requirement:
`RoleManager.ROLE_DIALER` needs a fully-implemented `InCallService` with a real
incoming-call UI and ongoing-call UI, so AgentOS's own screens genuinely replace the
stock Phone app's UI for every real call, not just a backend capability layered
underneath it.

- **Phase 0 (role eligibility) — done, real-hardware-verified.** New
  `AgentOsInCallService` (`BIND_INCALL_SERVICE`, `IN_CALL_SERVICE_UI=true`),
  `MainActivity.requestDefaultDialerRoleOnCurrentInstance()` mirroring the SMS role's
  own `RoleManager.createRequestRoleIntent`/legacy-fallback shape. Real F34: the actual
  system consent dialog fired and was accepted (`dumpsys role` confirms
  `holders=com.agentos.app`, survives reinstall); a real outbound call drove
  `onCallAdded`/`onStateChanged` through the full CONNECTING→DIALING→ACTIVE→
  DISCONNECTED→`onCallRemoved` lifecycle; confirmed Samsung shows zero fallback UI of
  its own with no `CallActivity` yet, proving Phase 1 was necessary.
- **Phase 1 (minimal real `CallActivity`) — done, real-hardware-verified.** New
  `telephony/incall/` package: `CallActivity` (mirrors `AlarmRingingActivity`'s exact
  lock-screen template), `InCallState` (plain `StateFlow` state-holder, no ViewModel,
  matching `CurrentRingingCall`/`NowPlayingRegistry`'s existing shapes), bare-bones
  `CallScreen`. Real F34: renders correctly over the **locked** screen, waking the
  device from Dozing automatically; correct real caller name/number; the real "End
  Call" button genuinely calls `Call.disconnect()` (clean DISCONNECTING→DISCONNECTED→
  `onCallRemoved` log sequence immediately on tap); screen closes itself via a
  single-slot `onCallEndedListener` (same pattern `AlarmRingingService.
  onStoppedListener` uses) and the device correctly falls back to its prior locked
  state afterward.
- **Phase 2 (full UI polish + existing-logic migration) — done, real-hardware-verified.**
  `IncomingCallListener` now gates its `PhoneStateListener`-based ring bookkeeping off
  once `RoleManager.isRoleHeld(ROLE_DIALER)` — `AgentOsInCallService`'s own
  `Call.Callback` becomes the authoritative source for `CurrentRingingCall`/
  `IncomingEventBus`/`MissedCallAutoResponder` in that case, avoiding double-firing;
  the old listener remains the only signal when the role isn't held. `AnswerCallExecutor`/
  `RejectCallExecutor` now prefer `InCallState`'s live `Call` object (`call.answer()`/
  `call.reject()`/`call.disconnect()`) when present, falling back to the original blind
  `TelecomManager` calls otherwise — needed for correctness once a second (waiting) call
  can exist. `MuteCallExecutor`/`SpeakerphoneOnExecutor` etc. deliberately left
  unchanged (no richer per-`Call` concept to migrate to). `CallScreen` now has full
  ringing (Accept/Decline/"Decline with message", the last routing through the real
  `decline_call_with_message` task graph via a new `IncomingEvent.
  DeclineCallWithMessageRequested`) and active-call modes (live elapsed-time
  chronometer from `Call.Details.connectTimeMillis`, real Mute/Speaker toggles reading
  and writing actual `AudioManager` state). New `DialPadScreen` — an `AnimatedVisibility`
  overlay inside `AgentOSScreen` (not a separate Activity, unlike `CallActivity` — a
  dial pad never needs lock-screen visibility), reachable via a new
  `MainActivity.handleDialIntent` (`ACTION_DIAL`/`ACTION_VIEW(tel:)`, mirroring
  `handleComposeIntent`'s existing shape) and a new `IncomingEvent.DialRequested`.

  **Real bug found and fixed along the way**: `MainActivity` had no `launchMode`
  declared, so every external `tel:`/`sms:` intent stacked a **new** Activity instance
  on top of the existing one instead of reusing it (confirmed via `dumpsys` — 4 stacked
  instances from 2 test intents) — this silently broke the dial pad (each fresh
  instance's `onCreate` raced its own not-yet-subscribed `IncomingEventBus` collector)
  and was a latent, previously-unverified risk for the existing SMS compose flow too.
  Fixed with `android:launchMode="singleTop"` on `MainActivity` — confirmed via
  `dumpsys` afterward that repeated `tel:` intents now correctly reach the single
  existing instance's `onNewIntent` (`"intent has been delivered to currently running
  top-most instance"`).

  Real F34 end-to-end verification: a real `tel:` intent surfaced AgentOS in Android's
  own app chooser alongside Samsung's Phone app (proving real `ACTION_DIAL`/`tel:`
  eligibility); the dial pad opened pre-filled with the real number; tapping its Call
  button correctly hit the existing `make_call` CONFIRM gate ("AgentOS wants to: Call
  +919876501234"); confirming placed a real call that connected, showed the real
  contact name, a genuinely-ticking elapsed timer, and Mute/Speaker toggles that
  visibly changed real device state (the status bar's own mic-muted icon appeared on
  tap); End Call cleanly disconnected. `:core:test`/`:app:testDebugUnitTest`/
  `:app:assembleDebug` all pass throughout.
- [x] **Phase 3 (hold/merge/DTMF tools) — done, real-hardware-verified (2026-09-16),
  merge itself excepted.** New `hold_call`/`resume_call`/`merge_calls`/`send_dtmf`
  tools (`ToolCatalog` now 67), backed by a new `CallControlActions` object — the
  single real code path both `CallScreen`'s own Hold/Keypad/Merge buttons and the new
  executors call through, so a tap and a voice command reach identical behavior.
  `CallScreen`'s active-call mode gained Hold/Resume and an in-call DTMF keypad
  (distinct from `DialPadScreen` — that one dials a new number before any call
  exists; this one sends real tones on the call already in progress), plus a Merge
  button shown only when `InCallState` reports a second live call.

  **Two real bugs found and fixed via failing unit tests, not assumed correct:**
  (1) the `send_dtmf` classifier regex's trailing `\b` after `[\d#*]+` silently
  dropped a trailing `#`/`*` from the captured digits (`\b` doesn't match between a
  digit and end-of-string when the last character is a non-word symbol) — removed
  the trailing `\b`. (2) the new `hold_call`/`resume_call`/`merge_calls`/`send_dtmf`
  rules were originally placed after `answer_call`'s rule in list order; "take the
  call off hold" was being swallowed by `answer_call`'s own `\btake\s+(?:the\s+)?
  call\b` pattern first. Moved the whole block before `answer_call`'s rule — same
  "specific compound before generic catch-all" ordering discipline every compound
  rule in this file already documents for itself, caught here by a failing test
  before it ever reached real hardware.

  **Real F34 hardware verification**: a real outbound call was placed and answered;
  `ACTION_TEST_HOLD_RESUME_CALL` genuinely transitioned the real call through
  ACTIVE→HOLDING→ACTIVE (confirmed via `AgentOsInCallService`'s own state logs), and
  `CallScreen`'s real UI correctly showed "ON HOLD" with the Resume button active
  during the hold; the real DTMF keypad opened, a real digit tap invoked
  `Call.playDtmfTone()`/`stopDtmfTone()` without incident, and
  `ACTION_TEST_SEND_DTMF` with digits `"159#"` genuinely succeeded end to end
  (confirming the trailing-`#` regex fix); `ACTION_TEST_MERGE_CALLS` correctly
  logged an honest "skipped — only one (or zero) real calls active" rather than a
  false pass, exactly as designed. `merge_calls` itself remains **unverified against
  two genuinely simultaneous real calls** — needs deliberately scheduled testing (a
  second phone calling in while a first call from a third phone is already active),
  the hardest real-hardware precondition anywhere in this plan; not attempted this
  session. `:core:test`/`:app:testDebugUnitTest`/`:app:assembleDebug` all pass.
- [x] Live call-screening with on-device transcript (Pixel Call Screen equivalent) —
  the single most differentiated calling feature still missing, and it plays
  directly to the on-device Whisper/Piper/Gemma stack already built here. **Confirmed
  a permanent dead end 2026-09-16**, not just deferred — the feasibility spike this
  entry itself called for. Checked every public, non-signature-level Android API as
  of 2024-2026, not just `InCallService`: `CallScreeningService` (this app already
  holds the role) exposes only pre-ring `Call.Details` metadata, no audio at all;
  `MediaRecorder.AudioSource.VOICE_CALL` needs the signature-level
  `CAPTURE_AUDIO_OUTPUT` permission and is additionally SEAndroid/vendor-blocked on
  most OEMs including Samsung; `AudioPlaybackCaptureConfiguration` explicitly
  excludes `USAGE_VOICE_COMMUNICATION`/call-audio streams by design, specifically to
  prevent third-party call recording; accessibility services have no audio-capture
  surface at all. Google's own Pixel Call Screen isn't a counterexample — it ships
  system-signed with platform-key privileges no third-party app can obtain. This is
  a real platform policy wall, not a missing permission or an unexplored API —
  revisit only if Android's own audio policy changes, not by finding a cleverer
  workaround. See "Silence unknown callers" above for the real, narrower
  `CallScreeningService` improvement this same spike did surface and build.

**Out of scope / carrier-dependent:** voicemail (no stable public API, varies by
Indian carrier), video calling (needs RCS/carrier or a cloud service — conflicts
with the on-device/no-cloud principle), crowd-sourced spam DB à la Truecaller (needs
a server AgentOS deliberately doesn't have).

---

## Messaging — gap review 2026-08-21

Current state is thin: `send_sms` is the only tool, and — unlike `make_call` — it
has **no contact-name resolution at all**. `RuleBasedTaskGraphBuilder`'s
`send_sms` case passes the classifier's raw "number" slot straight to
`SendSmsExecutor`; "text Priya saying I'm running late" sends "Priya" itself to
`SmsManager.sendTextMessage()` as the destination address and fails. This is a
correctness bug more than a gap — it's the first thing to fix here, not an
optional Tier-1 item alongside the others.
`IncomingSmsReceiver` exists but is notify-only (title/subtitle + TTS card via
`IncomingEventBus`), same as `IncomingCallListener` was before `call_log_query`
gave it a read-side counterpart.

**Tier 0 — fix first, this is broken today:**
- [x] `send_sms` contact-name resolution — reuse `ResolveContactTool` exactly as
  `make_call` does (2-node graph, `resolve_contact` → `send_sms` via the same
  `dependsOn` context-merge). No new Android permission needed. **Done 2026-08-21.**

**Tier 1 — cheap, no new Android role:**
- [x] `message_log_query` ("read my messages", "any new texts", "who texted me") —
  real `content://sms` (inbox) query via a new `SmsLogLookup`, filter slot
  unread/last/all mirroring `call_log_query`'s shape. `READ_SMS` added to the
  manifest and the silent-grant list. **Done 2026-08-21.**
- [x] `reply_to_last_message` ("reply saying...") — same `resolve_last_caller`
  pattern from telephony (`resolve_last_message_sender`), reading the most recent
  inbound SMS's sender instead of the call log, chained into `send_sms` via the
  usual `dependsOn` context-merge. **Done 2026-08-21.**
- [x] Group / multi-recipient send ("text Priya and Rahul saying..."). **Done
  2026-09-01.** No classifier change needed — the existing `send_sms` rules already
  captured the whole recipient phrase into one "target" slot unmodified. New
  `parseRecipients` (core/planning, same role `DateTimePhraseParser` plays for
  `calendar_write`'s "when" slot) splits "Priya and Rahul" / "Priya, Rahul and
  Karan" / the Oxford-comma form into individual names/numbers.
  `RuleBasedTaskGraphBuilder`'s `send_sms` case now branches: 1 recipient keeps
  the exact original 2-node graph; 2+ gets one resolve/send pair per recipient,
  laid out **interleaved** (`[resolve_0, send_0, resolve_1, send_1, ...]`), not
  all-resolves-then-all-sends — load-bearing, not stylistic:
  `TaskGraphExecution`'s `context` is one flat, cumulative map across the whole
  plan, so resolve_1's "number" would silently overwrite resolve_0's before
  send_0 ever read it otherwise. Each `send_i` keeps its own normal CONFIRM gate
  unchanged — a group send taps through one confirm sheet per recipient in order,
  same gate every other `send_sms` already has, just walked N times. Verified two
  ways: `RecipientListParserTest` (8 cases: bare/Oxford/non-Oxford lists, mixed
  name+number, substring-safety for a name like "Chandra") and, more
  importantly, a new `TaskGraphExecutionTest` case that builds the graph via the
  real classifier+planner and runs it through the real execution engine with 2
  genuinely distinct fake numbers, proving send_0/send_1 each get their own
  recipient's resolved number, never the other's. `:core:test` all green (61
  classifier / 49 builder / 8 parser / 10 execution / 15 catalog tests, 0
  failures), `:app:assembleDebug` succeeds. **Real hardware verification
  2026-09-02**, F34 back on wireless debugging, via the new
  `ACTION_TEST_GROUP_SEND` debug hook: "Ilan Jio Number and +919876501234"
  classified/planned/executed correctly — 2 real CONFIRM gates fired in
  sequence (contact-name resolution for recipient 1, raw-number passthrough for
  recipient 2), both texts sent and delivery-confirmed by the carrier, both
  received on-device. Fully verified end to end.

**Tier 2 — needs the app to become (or act as) the default SMS app:**
- [x] Mark-as-read — already had honest degradation before this role even existed
  (`mark_messages_read`, Notifications gap review item 3 above: the real
  `ContentResolver.update` throws `SecurityException` without the role, but a
  local `SeenMessageEntity` fallback makes "Clear all" work from the user's point
  of view regardless). Now that the role can actually be held, the real provider
  write will also succeed once granted — no code change needed, same executor.
- [x] Delete a message/thread — Android restricts writes to the SMS provider
  (beyond `SmsManager.sendTextMessage()`, which any app can call) to the default
  SMS app. **Software complete 2026-09-15.** User explicitly authorized AgentOS
  taking over the real default-SMS-app role (see the compound demo above for why
  this was asked rather than assumed) — the actual real-world consequence stated
  up front: **AgentOS becomes the default SMS app; the stock Messages app stops
  receiving texts directly.**

  Built the full role-eligibility surface Android requires before it will even
  offer AgentOS as a role candidate — 4 manifest components:
  - `SmsDeliverReceiver` (`SMS_DELIVER_ACTION`, `BROADCAST_SMS` permission) —
    persists real inbound SMS via `ContentResolver.insert` into
    `Telephony.Sms.Inbox.CONTENT_URI` with a real `Telephony.Threads.
    getOrCreateThreadId()` thread. Deliberately kept separate from the existing
    `IncomingSmsReceiver` (`SMS_RECEIVED_ACTION`, informational, fires for every
    app holding `READ_SMS`) rather than merged — once AgentOS holds the role,
    both fire for the same real message, and `IncomingSmsReceiver`'s
    notify/TTS/`ContactContextBriefing`/`SubscriptionWatch` side effects must
    not double-fire just because persistence duty moved.
  - `MmsWapPushDeliverReceiver` (`WAP_PUSH_DELIVER_ACTION`, `BROADCAST_WAP_PUSH`,
    MIME `application/vnd.wap.mms-message`) — an honest stub, logs but doesn't
    parse/store real MMS content, consistent with this file's existing
    "MMS/attachments... out of scope" line above.
  - A `MainActivity` `ACTION_SENDTO` intent-filter (schemes `sms`/`smsto`/`mms`/
    `mmsto`) — routes an external "compose SMS" launch (e.g. tapping a phone
    number elsewhere on the device) into a real `resolve_contact` → `send_sms`
    graph via the existing `IncomingEventBus`/`ComposeMessageRequested` event,
    reusing the live Compose collection `AgentOSScreen` already has for every
    other reactive entry point.
  - `RespondViaMessageService` (`RESPOND_VIA_MESSAGE`, `SEND_RESPOND_VIA_MESSAGE`
    permission) — the "quick decline with text" action Android's in-call UI can
    invoke on the current default SMS app; extracts the target from the intent
    URI and body from `EXTRA_TEXT`, fire-and-forget `SmsManager.
    sendTextMessage()`.

  Real role-request mechanism: `MainActivity.
  requestDefaultSmsRoleOnCurrentInstance()` — `RoleManager.
  createRequestRoleIntent(ROLE_SMS)` on API 29+, legacy `Telephony.Sms.Intents.
  ACTION_CHANGE_DEFAULT` + `EXTRA_PACKAGE_NAME` below that (this app's
  minSdk=26). No `DevicePolicyManager` silent-grant path exists for Roles the
  way it does for dangerous permissions — even as Device Owner, AgentOS cannot
  silently become the default SMS app; the real system consent screen fires
  every time. New debug hook `ACTION_REQUEST_DEFAULT_SMS_ROLE` triggers it
  directly (needs `MainActivity` in the foreground).

  New tools: `delete_message_thread` (real `ContentResolver.delete` per matched
  row via a new `SmsLogLookup.rowIdsForAddress`, `PhoneNumberUtils.compare`
  fuzzy address matching same as `recent()`/`conversation()`; IRREVERSIBLE,
  CONFIRM-gated, degrades to `deletedCount=0` rather than crashing when the role
  isn't held, same honest pattern `mark_messages_read` already set) and
  `conversation_query` (below). `ToolCatalog` now 63 tools. 3 new classifier
  rules (`conversation_query`, `delete_message_thread`,
  `block_and_delete_thread`), each ordered before its more-generic sibling per
  this file's usual rule-ordering discipline. `:core:test`/
  `:app:testDebugUnitTest`/`:app:assembleDebug` all pass.

  **Real F34 hardware verification, 2026-09-15**: the actual `RoleManager`
  system consent dialog ("Set AgentOS as your default SMS app?") fired for
  real via `ACTION_REQUEST_DEFAULT_SMS_ROLE`, was genuinely accepted on-device
  (screen-captured before and after selecting AgentOS and tapping "Set as
  default"), and `dumpsys role`/`settings get secure sms_default_application`
  both confirmed `holders=com.agentos.app` afterward — a real, durable system
  role change, not a simulated one. `delete_message_thread` then genuinely
  deleted a real, populated thread: `ACTION_TEST_DELETE_MESSAGE_THREAD` against
  the existing 13-message "Ilan Jio Number" history (all this project's own
  prior test artifacts) returned `deletedCount=13`, and a direct
  `content://sms` query for that address afterward returned zero rows —
  independently confirmed against the real provider, not just the tool's own
  self-report.

  `SmsDeliverReceiver` itself (real inbound persistence) could not be
  independently verified in that same session — a self-addressed test SMS to
  the device's own number never looped back through the carrier (Jio) within
  several minutes of waiting, and simulating the `SMS_DELIVER_ACTION`
  broadcast directly via `adb shell am broadcast` was correctly rejected
  (`SecurityException: not allowed to send broadcast ... from uid=2000`) —
  confirming the receiver's `BROADCAST_SMS` permission guard is genuinely
  enforced (shell holds no such permission), but also meaning nothing short of
  a real inbound SMS from another number could exercise this path.

  **Closed 2026-09-15, later same day**: a real SMS ("This is a test SMS")
  sent from another phone to this device's real Jio number was caught live —
  `SmsDeliverReceiver` logged `persisted inbound SMS from +919876501234: ok
  (content://sms/28)`, and a direct `content://sms` query independently
  confirmed the real row (`_id=28, type=1 [inbox], thread_id=20` via
  `Telephony.Threads.getOrCreateThreadId()`, `creator=com.agentos.app`). The
  existing `IncomingSmsReceiver` fired for the same message immediately after
  (`SMS from Ilan Jio Number (+919876501234), 18 chars`), confirming the two
  receivers' deliberate separation of duties holds for real once AgentOS
  actually holds the role: `SmsDeliverReceiver` persists, `IncomingSmsReceiver`
  notifies, and neither double-fires the other's job. No crashes. Messaging
  Tier 2 is now fully real-hardware-verified end to end.
- [x] Full conversation/thread browsing beyond single-message reads.
  **Software complete 2026-09-15.** New `conversation_query` tool/executor
  reuses `MessageListCard`'s existing `messageEntries` encoding wholesale — no
  new UI — by setting the display name to "You" for outbound messages and the
  resolved contact name for inbound ones, both directions, chronological (as
  opposed to `message_log_query`'s inbox-only, most-recent-first shape). New
  `SmsLogLookup.conversation()` queries `Telephony.Sms.CONTENT_URI` DESC then
  re-sorts ascending, capped at 50 entries. One known imperfection, documented
  rather than fixed: `MessageListCard`'s existing "Clear all" button still
  triggers `mark_messages_read` regardless of context — harmless on a
  conversation card, just not perfectly labeled for one. New debug hook
  `ACTION_TEST_CONVERSATION_QUERY`.

  **Real F34 hardware verification, 2026-09-15**: ran against the real,
  populated "Ilan Jio Number" thread (13 messages) — correctly returned both
  directions, chronological, with "You" and the resolved contact name
  attributed correctly on the right entries, matching the real
  `content://sms` rows independently queried for comparison.

**Out of scope / carrier-dependent:** MMS/attachments (photos in texts), RCS read
receipts and typing indicators (no stable public API for a non-default app).

---

## Calendar / Clock / Contacts / Location / Media / Notifications — gap review 2026-08-21

Fast pass across the remaining domains, comparing against native Calendar/Clock/
Contacts/Media apps and standard assistant conventions.

**Tier 0 — fixed, this was broken today:**
- [x] `calendar_write` ignored date/time entirely — always scheduled a 1-hour event
  starting *right now* no matter what the utterance said ("add dentist tomorrow at
  3pm to my calendar" silently created it for right now instead). Worse than the
  `send_sms` bug: that one failed loudly, this one succeeded at the wrong time with
  no error. New `DateTimePhraseParser` (deliberately narrow rule-based extraction,
  not general NLU — today/tomorrow/day-of-week + "at H[:MM][am|pm]") now parses an
  explicit date/time from either natural phrasing ("...calendar tomorrow at 3pm" or
  "add dentist tomorrow at 3pm to..."); falls back to the old "starting now"
  behavior only when the utterance truly specifies nothing. **Done 2026-08-21.**

**Tier 1 — cheap, no new Android role:**
- [x] Clock: "set a timer for N minutes" (`AlarmClock.ACTION_SET_TIMER`) — distinct
  capability from alarms, same executor shape as `SetAlarmExecutor`. 3 unit rules
  (hours/minutes/seconds), deliberately no combined-duration parsing ("5 min 30
  sec"). **Done 2026-08-21** — hardware-verified via the live "N timers are
  running" notification, not just a dispatched-intent assumption.
- [x] Clock: "what alarms do I have" — real scope turned out narrower than the
  literal ask: Android has no public API to list *all* alarms (they live in the
  Clock app's own private DB), only `AlarmManager.getNextAlarmClock()`, the
  system-wide *next* one. Built as `next_alarm_query` on that real API instead of
  a full list. **Done 2026-08-21.**
- [x] `cancel_alarm` hardening — a real incident, not a speculative gap: testing
  `next_alarm_query` left a genuine alarm ringing on the F34, and it turned out
  this device's installed Clock app (`org.fossify.clock`) doesn't implement
  `ACTION_DISMISS_ALARM` at all, so `cancel_alarm` couldn't stop it — the app had
  to be `am force-stop`'d by hand. `CancelAlarmExecutor` now always falls back to
  muting the `STREAM_ALARM` audio stream directly (the one thing achievable
  without the `FORCE_STOP_PACKAGES` privilege a non-system Device-Owner app
  doesn't hold), restoring the original volume after 60s so it's not a lasting
  "my alarms are silent now" footgun. Reports both signals
  (`dismissIntentResolved`, `mutedAlarmStream`) rather than pretending success.
  **Done 2026-08-21** — verified against the real system audio log: mute and the
  automatic 60s-later restore both fired exactly as coded, not just inferred from
  the code not throwing.
- [x] Contacts: `delete_contact`/`update_contact` — same `resolve_contact` ->
  action 2-node graph make_call/send_sms already use, extended with a
  "contactId" (real `RawContacts` row id) output alongside the existing
  "number"/"name". `delete_contact` removes the raw contact (cascades to its
  Data rows via the Contacts Provider's own FK relationship); `update_contact`
  takes `newNumber`/`newName` (either or both) and writes the matching Data
  rows in place. **Done 2026-08-21.**
- [x] Contacts: bare "list my contacts" — turned out to need zero executor
  changes: `ContactsLookup.query` already returns every contact, unfiltered,
  when its own query string is blank — just needed a classifier rule routing
  "list/show my contacts" to `read_contacts` with `query=""`. **Done
  2026-08-21.**
- [x] Media: pause/stop/skip/volume control once playback has started, plus a
  new archive.org (Internet Archive) source browsable by curated category —
  free, DRM-free, no API key/OAuth. Built a real, callable control surface
  for each of the 3 previously-uncontrollable playback paths first
  (`NativeMediaControl` interface + `NowPlayingRegistry` singleton):
  `JamendoPlaybackService` gained a companion pause/resume/stop delegating to
  its own `ExoPlayer`; video playback's `ExoPlayer` moved from
  `VideoPlayerOverlay` into `PixabayConnector` so it's controllable from
  outside the UI layer; `SpotifyConnector` gained pause/resume/skip via its
  already-held App Remote `playerApi`. `skip()` on each native connector
  replays the next candidate from that connector's own last search (no real
  playlist concept anywhere here); Spotify's skip is real App Remote
  `skipNext()`. New `set_media_volume` is universal —
  `AudioManager.setStreamVolume(STREAM_MUSIC, ...)` controls whatever's
  actually making sound, same pattern `cancel_alarm` proved for
  `STREAM_ALARM`. `ArchiveOrgConnector` (new) maps a fixed, curated
  menu — Live Music/Classical/Jazz/Rock/Electronic/Old Time Radio for music,
  Movies/Documentaries/Classic Cartoons/Nature/Educational for video — to
  real, verified `collection:`/`subject:` queries against
  `advancedsearch.php`, resolves a playable file via `metadata/<id>`, and
  plays through the exact same native paths (`JamendoPlaybackService` for
  audio, `PixabayConnector`'s player for video) — no third playback
  mechanism. 6 new tools total (`play_archive_media`, `pause_media`,
  `resume_media`, `stop_media`, `skip_media`, `set_media_volume`), all
  SILENT/SELF_ONLY.
  Real hardware verification on the F34 (2026-08-21) caught 3 genuine bugs
  no unit test would have: (1) `JamendoPlaybackService`'s pause/resume/stop
  touched its `ExoPlayer` from a background coroutine dispatcher —
  `IllegalStateException: Player is accessed on the wrong thread`, since
  ExoPlayer enforces single-thread access from whichever thread built it —
  fixed with `withContext(Dispatchers.Main)`. (2) `skip()`'s replay called
  `startForegroundService()` again on an already-foreground
  `JamendoPlaybackService`, starting a second 5-second "must call
  `startForeground()`" timer that `MediaSessionService`'s internal
  notification machinery didn't satisfy a second time —
  `ForegroundServiceDidNotStartInTimeException` — fixed by using a plain
  `startService()` once the service is already running. (3) The exact same
  wrong-thread `ExoPlayer` bug existed in `PixabayConnector` too — a
  pre-existing latent bug the video path here was the first thing to
  actually exercise from a background dispatcher (its original UI-button
  call sites happened to always run on the main thread) — fixed the same
  way. Also caught: the archive.org category map only had `"movies"` and
  `"live music"` as keys, but the classifier's own capture groups produce
  `"movie"` (singular, from "watch a movie from the archive") and `"live"`
  (from "play live music from the archive" — the rule's optional "music"
  swallow eats the second word) — added both as aliases. And: the first
  archive.org search took ~113s (5 metadata lookups run in series) —
  parallelized with `async`/`awaitAll`, down to ~12s. Verified for real:
  archive.org jazz (music, Jamendo path) and a movie (video, Pixabay path)
  both played, then pause/resume/set_media_volume/skip/stop all confirmed
  against the *same* 5 tools for both — proving the shared control surface
  is genuinely shared, not per-provider-duplicated; volume level
  independently confirmed via `dumpsys audio` (`streamVolume:7`, `Max: 15`,
  matching what the tool reported). **Done 2026-08-21.**
- [x] Media follow-up: faceted archive.org search — language, composer, and
  audio-format preference, plus a genre-listing query ("Play tamil music
  composed by Ilaiyaraja in FLAC format", "Play Tamil music composed by A R
  Rahman", "Tell me what genre of the music is available in Tamil"). New
  pure `ArchiveFacetParser` (core, JVM-testable) peels language/composer/
  format off the raw phrase the existing archive rules already capture —
  order-dependent (format must strip before composer, or composer's own
  greedy capture would swallow a trailing format clause). New shared
  `ARCHIVE_LANGUAGES` constant (core) so the classifier and
  `ArchiveOrgConnector` agree on the same language vocabulary — each
  verified live before inclusion (tamil=4312, hindi=5505, telugu=1964,
  malayalam=1393, kannada=1132, english=263459 real hits).
  `ArchiveOrgConnector.search()` now composes `mediatype:` + category +
  `subject:<Language>` + `creator:(<composer>)` fragments (previously
  category-only); composer matching is real but literal-token, not
  fuzzy — verified live that the user's own spelling ("Ilayaraja") matches
  real items with no forced exact phrase, but a spelling no real item
  uses (tried "Ilaiyaraja" first) returns zero, not a fuzzy nearest match.
  Format preference is honored best-effort across the top 5 candidates;
  when none has the requested format, falls back honestly ("couldn't find
  a FLAC version — playing MP3 instead") rather than silently ignoring or
  failing the request. New `archive_genre_query` tool: archive.org's own
  faceting is broken (`facet.field=subject` and every naming variant tried
  returned `UNSUPPORTED_VALUE` from `advancedsearch.php`, verified live) —
  works around it via the real `services/search/v1/scrape` endpoint,
  sampling 100 real items' actual `subject` tags and tallying client-side
  (`aggregateGenreTags`, a pure function), presented honestly as "commonly
  tagged as... not an exhaustive list," not a real taxonomy.
  Real hardware verification on the F34 (2026-08-21) caught and fixed a
  second, distinct foreground-service bug beyond the one already fixed for
  `skip()`: `JamendoPlaybackService` relied on `MediaSessionService`'s own
  internal, playback-state-driven notification to call `startForeground()`,
  which missed Android's 5-second window when a requested archive.org
  audio URL took longer than that to start buffering — real archive.org
  network latency, not a repeat-call collision — crashing with
  `ForegroundServiceDidNotStartInTimeException` again. Fixed by calling
  `startForeground()` explicitly and synchronously in `onStartCommand()`
  with a placeholder notification (same real pattern already used by
  `SensorFusionService`), before any network-dependent work, so the
  deadline is satisfied regardless of buffering time; `MediaSessionService`'s
  own richer notification still takes over once playback actually starts.
  Verified for real: Tamil + composer "Ilayaraja" played a real, correctly
  identified FLAC track; jazz + requested FLAC format found no FLAC among
  the top 5 real candidates and honestly fell back to MP3; the Tamil genre
  query returned a real, live-sampled tag list — which honestly turned out
  to skew toward Arabic-language devotional/religious content rather than
  film music, a genuine reflection of what's actually tagged "Tamil" in
  the sampled corpus, not a bug in the aggregation; pause/resume/skip/stop/
  volume re-verified working against results from all these new query
  shapes with no regressions. **Done 2026-08-21.**
- [x] Media follow-up: mini now-playing player (UI) — real user feedback after
  trying the faceted archive.org search: no on-screen control existed for
  audio playback at all (only Pixabay video had one, via
  `VideoPlayerOverlay`'s close button); pausing required typing/saying
  "Pause" again. `NowPlayingRegistry` gained a real `StateFlow<NowPlayingState?>`
  (title/subtitle/mediaType/isPlaying) alongside its existing control
  reference; all 4 real `setActive` call sites (Jamendo/Pixabay/archive.org/
  Spotify) now pass real display metadata, not just a provider label. New
  `NowPlayingBar` composable (play/pause, skip, stop) renders in
  `AgentOSScreen`'s bottom slot, taking precedence over `SuggestionChips`
  whenever audio is active — reachable across every app state, not just
  idle, since playback continues in the background regardless. Also fixed
  in the same pass: `parseArchiveOrgMetadata` picked whichever file
  archive.org's own metadata happened to list first (not a quality
  signal — confirmed a real item lists a large FLAC before a small MP3),
  which is what caused FLAC to play with no format requested; now defaults
  to MP3 unless a format is explicitly asked for. Real hardware
  verification on the F34: a real layout bug found and fixed (the bar
  first shipped overlapping the text-input bar instead of sitting above
  it — it had copied `IntentBar`'s own self-padding instead of
  `SuggestionChips`' "clear the bar below" padding); confirmed the FLAC
  fix live (the same Tamil/Ilaiyaraja track that previously played FLAC
  now reports `format=mp3`); confirmed real taps (not just voice/text)
  genuinely pause, resume, skip, and stop playback — icon state verified
  via screenshots at each step, stop additionally cross-checked against
  `dumpsys audio` showing the real `AudioTrack` actually torn down, not
  just a UI change. **Done 2026-08-21.**
- [x] Media follow-up gap closed: neither `JamendoPlaybackService` nor
  `PixabayConnector` used to notice when a track/video ends *naturally*
  (`Player.STATE_ENDED` stopped playback but never called
  `NowPlayingRegistry.clearIfActive`) — a pre-existing staleness gap in
  both paths the mini player made newly *visible* (a bar that lingers
  showing a finished track, with buttons that silently no-op). Both now
  invoke a per-play `onPlaybackEndedListener` on `STATE_ENDED`:
  `JamendoPlaybackService` gained a companion listener slot (mirroring
  its existing `pauseActive`/`resumeActive`/`stopActive` shape);
  `PixabayConnector` gained an instance one plus its own cleanup (release
  the player, clear `_nowPlaying`) since it never had a `STATE_ENDED`
  listener at all before this. Whichever connector most recently called
  `setActive` — the plain provider itself, or `ArchiveOrgConnector`
  delegating to it — re-registers the listener to clear *itself*, the
  same "last one to register wins, and that's correct" rule the
  pause/resume/skip/stop routing already relies on.
  Real hardware testing (2026-08-21) surfaced a second, genuinely
  separate bug while verifying this: `JamendoPlaybackService`'s
  `pauseActive`/`resumeActive`/`stopActive` read the companion `instance`
  reference on the *caller's* thread before hopping to the main thread —
  `startForegroundService()`/`startService()` only *enqueue* the
  service's `onCreate()` on the main Looper, they don't run it
  synchronously, so a caller on a background dispatcher checking
  `instance` immediately after `play()` returns (no other real-world
  delay in between) could genuinely observe it still null. Real voice/
  text usage always has a later, separate user turn between play and
  pause, so this never bit real usage, but it's now fixed properly (hops
  to Main first, then briefly polls for `instance`) rather than left
  latent.
  Verified for real: video confirmed 3 independent times — played an
  archive.org "classic cartoons" item at 8x speed (accelerated playback,
  not a seek: a seek to a huge future position was tried first and found
  to hang in `STATE_BUFFERING` forever on these streams, since they never
  report a real duration/Content-Length for ExoPlayer to clamp the seek
  to — real playback reaches the genuine end regardless), and each time
  `NowPlayingRegistry.nowPlaying` correctly went from a live state to
  `null` with no explicit stop. Audio uses the identical registration/
  listener code (code-reviewed, compiles, passes the existing
  `NowPlayingRegistryTest` suite) but didn't independently reach a real
  natural end within the test window across several attempts — not from
  any error (real, steadily-advancing playback position was confirmed
  live each time via `dumpsys`/logcat, never stuck) but because the
  archive.org items landed on (an "old time radio" multi-episode
  compilation, a "Chillout Mix" DJ set) both ran well past 16-28 real
  minutes of content even at 8x. `JAMENDO_CLIENT_ID` isn't configured on
  this test device, so the cleaner, shorter, duration-reporting Jamendo
  CDN path couldn't be tried as an alternative. New debug harness action
  `ACTION_TEST_NATURAL_PLAYBACK_END` covers both legs and stays in the
  repo for re-verification whenever a shorter/faster piece of content is
  available. **Done 2026-08-21.**
- [x] Notifications: dismiss/clear — shipped as `clear_notifications` in the
  2026-08-24 native-alarm/notification-clearing session below, not tracked
  back up to this entry until now (doc-accuracy fix only, no code change).

**Compound-demo opportunity, not a gap in the tool itself:**
- [x] "Text Priya my location" — `get_location` → `send_sms` (contact resolution
  already exists via `send_sms`'s own fix). Pairs `LOCATION` with `MESSAGING` the
  same way this session's telephony/messaging compounds do. **Done 2026-09-01** as
  `send_location` — 3-node graph (`resolve_contact` + `get_location`, both
  plumbing, into `send_sms`); `GetLocationExecutor` now also emits a "message"
  field (a Maps-link sentence) that flows into `send_sms`'s own "message" param
  via the usual context-merge, so no separate formatting tool was needed. Real
  classify->plan->execute run verified on the F34 via the new
  `ACTION_TEST_SEND_LOCATION` debug hook: classification, contact resolution, and
  graph shape/ordering all confirmed correct; the run then failed cleanly at
  `get_location` with `LOCATION_UNAVAILABLE` — this device's pre-existing,
  already-documented GMS network-location gap (no Google account/Play Store on
  this kiosk unit, see the 2026-08-21 hardware audit further down this file), not
  a bug in this change. Full send happy-path (a real SMS with a real coordinate)
  is blocked on that same environment gap, unrelated to this feature.
  **Re-investigated 2026-09-02**: the "no Google account" premise is now stale —
  a real account (the owner's Google account) is signed in on this device, yet
  `location=null` persists. Confirmed via `dumpsys`: the app's own location
  request genuinely reaches AppOps (`MONITOR_LOCATION: allow, running` for
  several minutes straight) — not a permission or app-code problem — but never
  once appears in `LocationManagerService`'s own registered-provider list, i.e.
  the break is inside Google Play Services itself, between
  `FusedLocationProviderClient.requestLocationUpdates()` and the OS.
  `wifi_scan_always_enabled`/`ble_scan_always_enabled` were both off (network
  location's only fallback source indoors with no GPS lock) — fixed via
  `settings put global`, a real improvement kept regardless — but location still
  never resolved after several more minutes with a confirmed-live request. No
  UserManager/Device-Owner restriction visibly blocks it either. Couldn't force a
  clean app restart to retest fresh: this device can't be `am force-stop`'d
  (consistent with kiosk/lock-task pinning), and a full reinstall over the
  wireless link timed out (~1.6GB debug APK against a connection that resets
  roughly every 60s, see the session's earlier wireless-debugging investigation).
  Conclusion at the time (2026-09-02): a real device/GMS/kiosk-provisioning
  environment gap, not fixable from application code.

  **Diagnosis was wrong, corrected 2026-09-18** (the same misdiagnosis
  `AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md`'s Phase 2 status note already
  corrected for the travel-routing/frequent-destination-routing proactive
  features, never previously re-checked here): `SensorFusionService` — the only
  source of `AgentContext.location` — was simply never running, because every
  test session up to and including this entry's own 2026-09-02 re-investigation
  drove the debug harness via `adb shell am broadcast` directly, which never
  launches `MainActivity` (the only place that service starts). Re-tested for
  real 2026-09-18 with `MainActivity` genuinely launched first via `am start`:
  `ACTION_TEST_SEND_LOCATION` succeeded 3 consecutive times, real coordinates
  each time (`lat=13.030815, lng=77.6625997` — the same physical test spot as
  every other location-based feature this project has verified), and a real SMS
  genuinely sent via `SmsManager` ("Message sent to +919876501234"). The full
  happy path this entry called blocked is not blocked — it was untested under
  the right condition, not broken. No code change was needed.

**Not a gap:** `memory_search`/`fitness_insights` are read-only by design — memory
logs passively from conversation history (`RoomConversationLog`), there's no
explicit "remember X" write path to be missing.

---

## Home-screen reminders + notifications dashboard — shipped 2026-08-21

New persistent section between the greeting and the suggestion chips: **REMINDERS**
(next alarm + upcoming calendar events, read-only display via `next_alarm_query`/
`calendar_read`, real "suspend" = hide from this summary only via a local
`DismissedReminders` SharedPreferences store, real CONFIRM-gated "delete" for
calendar events via a new `delete_calendar_event` tool) and **NOTIFICATIONS**
(missed-call / unread-message counts, tap to expand — reuses the real
`controller.submitText("Any missed calls")`/`"Any new texts"` pipeline, zero new
detail-view code).

Confirmed constraint (same wall as `next_alarm_query`/`cancel_alarm`): no public
API lists all alarms or deletes/suspends a specific one, so the alarm reminder is
read-only display + tap-to-open-the-real-Clock-app (`AlarmClockInfo.showIntent`),
not a fake in-app action. A `delete_call_log_entry` tool was also built (same
CONFIRM-gated pattern) for symmetry/a future notifications-delete affordance, but
this pass's UI only wires the "expand" action the ask actually named.

New `AgentFlowController.submitDirectAction(domain, toolCall)` — runs a
UI-supplied `ToolCall` straight through the same safety-gate/CONFIRM/execute
machinery `submitText` uses, skipping the classifier/planner (the UI already has
the exact `eventId`, routing it through NL would be wrong). General-purpose
infrastructure, not specific to this feature — the next UI-triggered mutation
reuses it for free.

**Surfaced and fixed along the way, not silently patched over:**
- `MainActivity` had no `android:screenOrientation` lock despite the entire design
  system committing to a fixed 390×844 portrait spec — the F34 was actually
  rendering in landscape (confirmed via `dumpsys window displays`:
  `mDisplayRotation=ROTATION_90`), which is what caused the new dashboard content
  to visually overlap the bottom-floating `IntentBar`. Locked to portrait; root
  cause fixed, not the symptom.
- The dashboard was initially a fixed-height `Column` sitting outside the
  scrollable `LazyColumn` — moved inside it (as regular items) so it respects the
  same bottom `contentPadding` every other item already uses, rather than
  reserving its own.

Verified for real on F34 hardware: real alarm/calendar/missed-call/unread-message
data rendered correctly; delete on a real calendar event showed the CONFIRM sheet
with the correct human-readable title, and the row was confirmed actually gone
from `content://com.android.calendar/events` afterward; expand on missed calls
produced a real result card via the real pipeline; suspend hid its row immediately
and the underlying SharedPreferences file was confirmed written to disk. Alarm
tap-through (`PendingIntent.send()`) was **not** live-tested — verified by code
correctness instead (a direct, standard use of the OS-provided
`AlarmClockInfo.showIntent`, not novel/uncertain behavior like the dismiss-intent
gap was) — deliberately avoided creating another live ringing alarm this session
after the earlier disruption.

---

## Native AgentOS alarm, real notification/message clearing, archive.org-only
## playback, persistent player UI — shipped 2026-08-24

Five real-usage gaps fixed in one pass:

**1. AgentOS now owns its own alarms, not the Clock app.** `SetAlarmExecutor` used
to only dispatch `AlarmClock.ACTION_SET_ALARM` to whatever app handled it — no
AgentOS UI existed to dismiss/snooze a ringing alarm at all, and this device's
Clock app (`org.fossify.clock`) doesn't implement `ACTION_DISMISS_ALARM`, so the
only real recourse was muting `STREAM_ALARM` for 60s. New `app/alarm/` package:
`AlarmScheduler` (real `AlarmManager.setAlarmClock()` — exempt from
`SCHEDULE_EXACT_ALARM` by design, and what `NextAlarmQueryExecutor` already reads,
so nothing downstream changed) + `AlarmStore` (SharedPreferences persistence,
survives process death, not Room — needs to be readable before Room is necessarily
up after a reboot) + `AlarmRingReceiver` (starts the ringing service) +
`AlarmRingingService` (real looped `MediaPlayer` alarm sound + vibration + wake
lock + a `setFullScreenIntent` notification, `startForeground()` synchronously
first in `onStartCommand()` — same fix `JamendoPlaybackService` already proved out
for the identical 5s-timeout failure mode) + `AlarmRingingActivity` (the real
Dismiss/Snooze UI, `setShowWhenLocked`/`setTurnScreenOn` over the lock screen) +
`BootRescheduleReceiver` (`AlarmManager` forgets everything across a reboot,
this re-arms every still-pending alarm). `SetAlarmExecutor` now schedules through
this; `CancelAlarmExecutor` tries the new real `AlarmRingingService.dismiss()`
first, falling back to the old dismiss-intent+mute combo for any alarm not owned
by AgentOS (e.g. one already set through the stock Clock app).

**Power button, honestly scoped**: no app — Device Owner included — can intercept
the physical power key on stock Android. `AlarmRingingActivity` instead treats a
power-button-triggered `ACTION_SCREEN_OFF` while it's showing as a proxy signal
(the same technique AOSP's own alarm UI uses), and snoozes rather than silently
dismissing — that signal can't distinguish "user pressed power to silence" from
someone else turning the screen off, so silently losing the alarm entirely would
be the wrong failure mode.

**Explicitly out of scope this pass**: a voice "snooze the alarm" command (the
Dismiss/Snooze buttons cover the actual ask; easy to add later the same way
`pause_media` was) and editing/listing multiple alarms (still no public API for
that, unchanged limitation `next_alarm_query` already documents).

**2. Real "clear notifications", two places.** `AgentNotificationListenerService`
gained `cancelAllActive()` (wraps the real
`NotificationListenerService.cancelAllNotifications()`), a new `clear_notifications`
tool/executor, a classifier rule, and a "Clear all" action on the
`read_notifications` result card (`GenericResultCard`, shown only when a real
non-zero count was just reported). Separately, the home-screen NOTIFICATIONS
widget's missed-calls/unread-messages rows each gained a small "×" — the exact
same purely-local "hide from this dashboard" mechanism `RemindersSummary`'s own
alarm/event rows already use, not a real call-log/SMS deletion (that's what
`delete_call_log_entry`/`mark_messages_read` are for).

**3. Unread messages are now a real list, not a collapsed count.** Tapping the
unread-messages row still runs the same real `message_log_query(filter="unread")`
pipeline — only the *card* it produces changed: `SynthesizedResult` gained
`messageEntries`/`count` (same "|`-encode a real list into `ToolCallResult`'s
flat `Map<String,String>`" pattern `imagePaths`/`filePaths` already established
for `view_photos`, using real ASCII control chars U+001E/U+001F as separators
since a real message body can contain "|"). New `MessageListCard` renders each
real sender + full body, with its own "Clear all" wired to a new
`mark_messages_read` tool. That tool is honest about a real Android restriction:
`ContentResolver.update(content://sms, READ=1, ...)` is restricted to whichever
app holds the default-SMS-app role, which AgentOS doesn't, so every row's real
write is expected to throw `SecurityException` on this device — reported as
`realUpdateCount` — but a new local `SeenMessageEntity` Room table unconditionally
records every cleared message regardless, which is what actually makes "Clear
all" work from the user's point of view (`message_log_query`'s unread filter
excludes anything in that table).

**4. Archive.org is now the only reachable playback option.** `play_media`
(Spotify/Jamendo via a `resolve_media_provider` clarification picker) and
`play_video` (Pixabay direct search) — along with their `ToolNames`/`ToolCatalog`/
`CapabilityTag`/classifier-rule/task-graph-builder/registry wiring — were removed
entirely; only `play_archive_media` (audio and video, since archive.org itself
serves both) remains reachable from any request. `JamendoConnector`/
`PixabayConnector`/`SpotifyConnector` themselves were deliberately left in place —
`ArchiveOrgConnector` still routes real audio/video playback through the first
two, so deleting them would break archive.org playback, not just remove a menu
option. A bare "play some music"/"watch a video" with no "archive" wording now
classifies to `UNKNOWN` instead of opening the old provider picker — intended,
not a regression: naming "the archive"/"archive.org" was already required for the
archive.org rule before this change.

**5. The mini player / video overlay now stay up until the user closes them.**
Root cause: natural `Player.STATE_ENDED` used to fully clear
`NowPlayingRegistry`/`PixabayConnector`'s state, so the UI vanished on its own —
defeating the entire point of a persistent player, and something the user hit
directly ("play from the archive" finishing left no way back to it). New
`NowPlayingRegistry.markEndedIfActive` flips `isPlaying=false, ended=true` via a
`.copy()` *without* nulling the registered control — so the mini player's
existing close (✕) button still identity-matches and fully clears later, whether
the track already ended or not. `PixabayConnector`'s `STATE_ENDED` handler no
longer releases the player/nulls its own `nowPlaying` state either — `stop()`
(the overlay's close button) is now the only real teardown path, live or ended;
`pause()/resume()/skip()` are guarded to honestly report `false` once
`playbackState == STATE_ENDED` rather than let the UI claim a dead player resumed.
Both `NowPlayingBar`/`VideoPlayerOverlay` show a plain "Finished" state once
ended, with only Close still active.

**Verification**: `:core:test` (updated: classifier/task-graph-builder tests for
the play_media/play_video removal, `ToolCatalog` count now 41,
`ResultSynthesizerTest`'s new `messageEntries`/`count` decode cases) and
`:app:testDebugUnitTest` (new `AlarmSchedulerTest` for the pure Calendar-math
`nextTriggerMillis` — everything else in the alarm package needs a real
`AlarmManager`/`Service`/`Activity`, no Robolectric in this project, so it's
real-hardware-only; updated `NowPlayingRegistryTest` for `markEndedIfActive`)
both pass, `:app:assembleDebug` clean.

**Real F34 hardware verification (2026-08-24, on-device)**, via the new
`ACTION_TEST_ALARM_RING_DISMISS_SNOOZE` debug-harness action (schedules a real
~70s-out alarm, waits for it to actually ring, snoozes it for a real short
1-minute window, confirms it rings again for real after that, then dismisses it
and confirms both the ringing session and the underlying `AlarmManager`
registration are gone) — found and fixed two real bugs along the way, neither
catchable without an actual device:

1. **`AlarmManager.setAlarmClock()` threw a real `SecurityException`** —
   `Caller com.agentos.app needs to hold android.permission.SCHEDULE_EXACT_ALARM
   or android.permission.USE_EXACT_ALARM` — contradicting this feature's original
   (incorrect) assumption, written before ever running on a device, that
   `setAlarmClock()` was exempt from the exact-alarm permission gate entirely.
   Fixed by declaring `USE_EXACT_ALARM` (normal protection level, auto-granted at
   install, no user step — a genuinely honest declaration given AgentOS's alarm
   feature really is "the app's core function is alarms") with
   `SCHEDULE_EXACT_ALARM` alongside as a fallback. Confirmed fixed:
   `set_alarm result: success=true` after the rebuild.
2. **The ringing screen didn't close itself when dismissed/snoozed through
   anything other than its own buttons** — calling `AlarmRingingService.dismiss()`/
   `snooze()` via the debug harness (standing in for a real voice/text "cancel the
   alarm") genuinely stopped the alarm for real (sound, vibration, the
   `AlarmManager` registration) but left `AlarmRingingActivity` sitting on screen
   showing stale Dismiss/Snooze buttons — found via a real screenshot taken after
   an automated dismiss(). Fixed with a new `AlarmRingingService.setOnStoppedListener`
   (same single-slot "last-registered-wins" shape `JamendoPlaybackService.
   onPlaybackEndedListener` already established for the identical "external control
   needs to update the UI" problem), which `AlarmRingingActivity` uses to `finish()`
   itself.

Both fixes confirmed on real hardware afterward: a clean, fully automated
ring→snooze→re-ring→dismiss cycle (nothing touched the phone) showed real
`isRinging()`/`allPending()` transitions at every step, and screenshots taken
right after the harness's own `snooze()`/`dismiss()` calls confirmed the ringing
screen genuinely closed itself back to the normal AgentOS home screen both times
— not just that the underlying alarm state was correct. Separately, an earlier
run was interrupted by a real physical tap on the on-screen Dismiss button
(confirmed with the user) mid-test, which incidentally also confirmed the
button's real touch path works end-to-end. A leftover test alarm from an
interim diagnostic call was cleaned up via a new `ACTION_DEBUG_CANCEL_ALARM_BY_
REQUEST_CODE` debug action before wrapping up. Power-button-as-snooze and the
boot-reschedule path were not separately exercised this session (the former
needs a real screen-off event mid-ring, the latter needs an actual device
reboot) — both are straightforward code-review-verifiable, same tier the
original alarm tap-through was held to in the reminders-dashboard entry above.

---

## Fix: bare "play X"/"watch X" hallucinating CAMERA/camera_ocr — 2026-08-24

Real hardware regression, found the same day archive.org became the only
playback provider: "Play ilayaraja songs" opened the camera instead of playing
anything. Root cause was two real, separate bugs stacked on top of each other:

1. **`GemmaIntentClassifier`/`Qwen3IntentClassifier`'s system prompt still
   taught the model that `MEDIA/play_media`/`MEDIA/play_video` existed** —
   removed from the product (and the rule table) earlier the same day, but
   nobody updated the LLM fallback's own prompt to match, breaking the
   documented "LLM coverage mirrors the rule table" invariant for real. Cut
   loose from its own now-dead anchor, the model (Gemma 3 270M, heavily
   quantized) hallucinated `CAMERA/camera_ocr` instead. Confirmed via the
   `ACTION_TEST_GEMMA` debug action in isolation (no camera side effect):
   `{"domain": "CAMERA", "action": "camera_ocr", "slots": {"query": "play",
   "title": "play"}, ...}`. Fixed by replacing the two dead entries with the
   real `play_archive_media`/`archive_genre_query` ones (their real slots:
   category/language/composer/format/mediaType) in both classifiers' prompts,
   plus a matching few-shot example. Confirmed fixed for the exact reported
   phrase — but a second, different bare phrase ("Watch some classic
   cartoons") *still* hallucinated `camera_ocr` afterward, with slot values
   that read like the model echoing text from the prompt's own
   `archive_genre_query` description rather than reasoning about the input.
   Real, inherent limitation of this size of on-device model, not something a
   prompt patch can fully close — each specific bad case can be patched, but
   the underlying unreliability on genuinely novel phrasing remains.

2. **The real, structural fix**: the rule-based classifier still required the
   literal word "archive"/"archive.org" to route "play X"/"watch X" — a
   restriction that made sense when there were multiple providers
   (Spotify/Jamendo/Pixabay) to disambiguate between, but became vestigial
   the moment archive.org became the only one. Relaxed
   `RuleBasedIntentClassifier` to route bare "play X"/"watch X"/"play X video"
   straight to `play_archive_media` (video default for "watch"/"...video",
   music otherwise) via the same real `archiveFacetSlots`/`ArchiveFacetParser`
   pipeline the "...from the archive" rules already used — so this whole
   category of request now resolves deterministically via the fast rule path
   and never reaches the unreliable LLM fallback at all, not just the one
   phrase that got tested. The "...from the archive" wording still works too
   (matches its own, more specific rule first — harmless, first-match-wins).

**Verification**: `:core:test` — updated the stale
`a bare play request with no archive wording no longer classifies to
anything` test (that was 2026-08-24's *own* earlier, now-superseded design
decision) plus two new tests for the bare watch/play-video-as-video cases,
all pass. Real F34 hardware, both fixes together: "Play ilayaraja songs"
typed into the real text UI now resolves instantly (no LLM latency at all)
to `play_archive_media`, producing an honest "No archive.org results for
ilayaraja" error (composer name landed in the `category` slot, not
`composer`, since the phrase never says "by ilayaraja" — a separate, minor,
pre-existing facet-parsing precision gap, not a routing bug, not chased
further this session). "Watch some classic cartoons" resolved the same way
and genuinely played a real archive.org video ("countonme" by Blizzypawz,
confirmed via a real result card and the native video overlay actually
rendering it) — full parity with the debug harness's own earlier finding of
the same video for the same category.

---

## IPTV live TV/radio — second media source alongside archive.org — 2026-08-31

Added `play_iptv_media` (42nd tool), a second real playback source against
iptv-org's own public, DRM-free (Unlicense) catalog of user-submitted live
TV/radio stream URLs (`github.com/iptv-org/iptv`) — additive, not a
replacement: `play_archive_media` is still the bare "play X"/"watch X"
default (see the fix above); IPTV only activates when the utterance
explicitly says "iptv"/"live tv" ("watch news on IPTV", "listen to the news
on IPTV"). Same architecture as archive.org end to end: `IptvConnector`
implements `NativeMediaControl` and routes audio through the existing
`JamendoPlaybackService` and video through the existing `PixabayConnector`
player — no third playback mechanism. New: `IPTV_CATEGORIES`/
`IPTV_COUNTRIES`/`IPTV_LANGUAGES` (core, `IptvCatalog.kt`, `IPTV_LANGUAGES`
deliberately reuses `ARCHIVE_LANGUAGES`' own words), `IptvFacetParser`
(category/country/language/channelName, category validated inline unlike
`ArchiveFacets`' so an unrecognized word falls through to `channelName`
instead of being dropped), 3 new `RuleBasedIntentClassifier` rules (must
precede the bare play/watch catch-alls or "watch news on iptv" would already
match those first), a `play_iptv_media` `TaskGraphBuilder` case, and matching
entries in both `GemmaIntentClassifier`/`Qwen3IntentClassifier` prompts
(placed *before* `play_archive_media`'s own entry, with an explicit "unless
it says IPTV" carve-out on that entry, so the LLM fallback doesn't misroute
either).

**Real, load-bearing differences from archive.org, not just a copy-paste**:
iptv-org has no single free-text-composable search endpoint like archive.org's
Solr `advancedsearch.php` — only one pre-filtered `.m3u` playlist file per
facet (`categories/<id>.m3u`, `countries/<code>.m3u`, `languages/<code>.m3u`).
`IptvConnector.search` fetches exactly one (priority: category, then
country, then language) and applies any other given facets as local filters
over the parsed result (`group-title` for category, a `tvg-id`
`.<cc>@<quality>` suffix — the only real per-line country signal that
exists, confirmed live — for country); `channelName` is always a local
filter, never a fetch driver. mediaType is a pure *rendering* choice here
(watch = video overlay, listen = audio-only through the mini player), not a
search facet like archive.org's separate music/video catalogs — the same
stream plays either way.

**Two real engineering gaps this surfaced that archive.org's direct-file
URLs never did, both fixed, neither hardware-verified (no F34 attached this
session)**:
1. iptv-org streams are predominantly HLS (`.m3u8`); `DefaultMediaSourceFactory`
   resolves `HlsMediaSource` via reflection and throws if the module isn't on
   the classpath. Added `media3-exoplayer-hls:1.10.1`.
2. A real, non-trivial fraction of iptv-org's own catalog needs a specific
   `Referer`/`User-Agent` to be accepted by the origin server at all
   (`#EXTVLCOPT:http-referrer=`/`http-user-agent=` lines or the equivalent
   inline `#EXTINF` attributes — confirmed live against real files this
   session). Neither `JamendoPlaybackService` nor `PixabayConnector` had any
   way to set request headers before this — both gained a shared
   `DefaultHttpDataSource.Factory` wired into a custom `DefaultMediaSourceFactory`,
   reconfigured (`setUserAgent`/`setDefaultRequestProperties`) right before
   each `setMediaItem`+`prepare()` rather than only at construction, since the
   factory reads its current fields lazily per real connection. `JamendoTrack`/
   `PixabayVideo` both gained optional `referrer`/`userAgent` fields (null for
   every existing archive.org/Jamendo/Pixabay call site, unchanged behavior
   there).

**Follow-up fix, same day**: asked to verify the mini-player/video overlay
persistence contract (`markEndedIfActive` — stays up showing "Finished"
until the user taps Close, never auto-hides). The mechanism itself was
confirmed correct and IPTV correctly reuses it, but checking it surfaced a
real, separate gap: neither `JamendoPlaybackService` nor `PixabayConnector`
implemented `Player.Listener.onPlayerError` — only `onPlaybackStateChanged`.
Live streams rarely reach a graceful `STATE_ENDED` at all; a dead link,
geo-block, or dropped connection raises `onPlayerError` instead (dropping
to `STATE_IDLE`), which nothing listened for — the mini-player/overlay
would keep reporting `isPlaying=true` on a stream that had actually died,
instead of showing an honest error. Fixed: `NowPlayingState` gained a
distinct `errored: Boolean` field (not reusing `ended` — the UI says
something different for the two) and `NowPlayingRegistry.markErroredIfActive`,
mirroring `markEndedIfActive` exactly (stays visible, only `stop()` clears
it). Both playback services gained an `onPlaybackErrorListener` slot
(mirroring `onPlaybackEndedListener`) wired to `stopSelf()`/log the error,
and every connector that registers the ended listener (`JamendoConnector`,
`ArchiveOrgConnector` both branches, `IptvConnector` both branches) now
registers the error listener alongside it. `PixabayConnector` also gained
an `errored` StateFlow (parallel to its existing `ended` one, used directly
by `VideoPlayerOverlay`) and its `pause()`/`resume()` guards were extended
to treat an errored player the same honest-no-op way they already treated
an ended one. UI: `NowPlayingBar` shows "Couldn't play — stream error" (in
the error color) instead of "Finished", hides transport buttons the same
way it already does for `ended`; `VideoPlayerOverlay` shows the same
distinct message over the frozen frame. `skip()` was deliberately left
unguarded against `errored` (unlike `pause`/`resume`) — after an IPTV
channel dies, skipping to the next candidate is a reasonable recovery path,
not something to block. **Verification**: `NowPlayingRegistryTest` gained 2
new tests (`markErroredIfActive` flips `errored`/leaves state up until
`stop()`; identity-safety mirror of `markEndedIfActive`'s own test) — all
pass (`:core:test`, `:app:testDebugUnitTest`, `:app:assembleDebug`).

**Real F34 hardware verification, same day, once wireless debugging was
reconnected**: added 2 new debug-only harness actions
(`ACTION_TEST_IPTV_MEDIA_AND_CONTROLS`, `ACTION_TEST_IPTV_PLAYBACK_ERROR` —
`HardwareAuditDebugReceiver`/`app/src/debug/AndroidManifest.xml`, same
adb-broadcast pattern as `ACTION_TEST_ARCHIVE_MEDIA_AND_CONTROLS`). "watch
news on iptv" classified to `play_iptv_media` (category=news, mediaType=
video) and genuinely played a real channel ("2GB Sydney (1080p)") through
the real classify->plan->execute pipeline; pause/skip/stop all worked
(skip genuinely advanced to "3AW Melbourne (1080p)"). **Unplanned bonus
finding**: mid-run, the real live stream organically hit a genuine
`HttpDataSource$InvalidResponseCodeException: Response code: 404` on a
manifest reload while paused (a real, live-stream-specific failure mode —
pausing a live HLS stream can outrun its manifest's validity window) —
exactly the class of failure the same-day `onPlayerError` fix above exists
for, and it fired correctly: `NowPlayingRegistry` flipped to
`isPlaying=false, errored=true` (not stuck silently on `isPlaying=true`),
and the follow-up `resume` correctly, honestly failed ("There's nothing
paused to resume") instead of lying that it worked. The separate
deterministic forced-error test (a real 404 URL played directly, bypassing
search) confirmed both the video and audio paths independently: both flip
to `errored=true`, `pause()` becomes an honest no-op, and `stop()` cleanly
clears `NowPlayingRegistry` back to null on both. (One asymmetry, not a
bug: `JamendoPlaybackService.stop()`'s own boolean came back `false` for
the audio-path case, because its `onPlayerError` handler — like its
`STATE_ENDED` one — already calls `stopSelf()`, so by the time the harness
called `stop()` ~10s later the service had already self-torn-down; the
video path's `PixabayConnector` doesn't release its player on error, only
on explicit `stop()`, so its own boolean came back `true`. `NowPlayingRegistry`
correctly cleared to null either way — this pre-existing Jamendo-vs-Pixabay
difference already applied to the `STATE_ENDED` path before today, not
something this fix introduced.)

**Deliberate scope decision, made with the user rather than assumed** (the
`apilayer.net` exception mentioned here was removed with Numverify on 2026-12-04, PR #50;
there's no cleartext exception left and IPTV still filters to `https://`): real
iptv-org stream URLs are a mix of `https://` and plain `http://`. The app
blocks cleartext traffic everywhere except one deliberately-scoped exception
(`apilayer.net`, commented in `network_security_config.xml`) — IPTV stream
hosts are arbitrary and unbounded (a different CDN per channel), so they
can't be allowlisted by domain the same way. Chose to keep the app-wide
cleartext block as-is and have `IptvConnector.search` silently filter
candidates to `https://` only (same "honest partial catalog" pattern
archive.org's `formatFallback` already uses), over loosening
`network_security_config.xml` broadly.

**Verification**: `:core:test`/`:app:testDebugUnitTest`/`:app:assembleDebug`
all pass (`IptvFacetParserTest`, `IptvConnectorTest`'s pure `parseIptvPlaylist`
parser tests against real-shaped fixtures, `ToolCatalogTest` updated to 42).
Category/country/language ids and the playlist file-naming convention were
confirmed this session against iptv-org's own published `categories.json`/
`countries.json`/`languages.json` and `PLAYLISTS.md`, and several real
playlist files were fetched and inspected live (`categories/music.m3u`,
`categories/news.m3u`, `languages/tam.m3u`, `languages/mal.m3u`,
`countries/in.m3u`) to confirm the M3U shape the parser handles. Real
playback on the F34 is confirmed too — see "Real F34 hardware verification"
above, done later the same day once wireless debugging was reconnected;
this paragraph predates that run and originally flagged it as unverified.

---

## Connectivity & Sensors — gap review 2026-09-02

Prompted by a direct question: does AgentOS cover hardware sensor/connectivity
integration (Bluetooth, WiFi, gyroscope, etc.)? Answer, confirmed by searching
the codebase, was **no** — this is a genuinely untouched domain, distinct from
telephony/messaging/media which are now fairly deep. What exists today:
`SensorFusionService` reads accel/gyro/proximity/light/barometer(where
present)/GPS/battery at 1Hz, but purely as *passive ambient ingestion* into
`AgentContext` (and step counts into Room) for a not-yet-built
`SafetyEvaluator` — none of it is agent-invocable, and `NetworkState` is a
bare `ONLINE`/`OFFLINE` enum with no SSID/signal/Bluetooth data at all. Zero
`BluetoothAdapter`/`BluetoothManager`/`WifiManager`/`NfcAdapter` references
anywhere in the app. User picked all 4 sub-items below to shortlist.

- [x] **Bluetooth control** — status query + on + off shipped; "connect/
  disconnect to a specific device" turned out to be a real, confirmed platform
  wall, not a missing tool — see below. Added `bluetooth_status_query`,
  `bluetooth_on`, `bluetooth_off` (49th-51st tools, 51 total committed —
  52 once `play_iptv_media`, still uncommitted elsewhere, lands too): new
  `BluetoothExecutors.kt` (`com.agentos.app.connectivity`, new package —
  `bluetoothManager.adapter`, null-checked, not every device has a Bluetooth
  radio), `Domain.CONNECTIVITY` (distinct from `DEVICE`'s passive
  `AgentContext` reads — these are live `BluetoothAdapter` calls),
  `CapabilityTag.Connectivity`, 3 SILENT/REVERSIBLE/SELF_ONLY catalog
  entries, classifier rules ("turn on/off bluetooth", "enable/disable
  bluetooth", "is bluetooth on", "bluetooth status/devices", "what's
  paired/connected" — on/off ordered before status so neither collides),
  3 single-node `TaskGraphBuilder` cases, `describe()`/`successSummary()`
  entries, a suggestion chip, the `Domain.CONNECTIVITY` icon
  (`Icons.Filled.Bluetooth`) in `iconFor()`'s exhaustive when-block, and
  `ACTION_TEST_BLUETOOTH_CONTROLS` debug hook (status->on->off->status
  sequence).

  Real platform research, not assumption, on the 3 verbs actually
  reachable from a non-privileged app on a modern (targetSdk 34)
  device: `BluetoothAdapter.enable()`/`disable()` have required
  `BLUETOOTH_PRIVILEGED` (a signature permission) since API 31 —
  Device Owner's silent-grant (`DeviceOwnerManager.grantPermissionSilently`
  → `DevicePolicyManager.setPermissionGrantState`) only reaches dangerous
  *runtime* permissions, not signature ones, so it can't bypass this the
  way it bypassed the location/SMS/call permissions elsewhere in this app.
  `bluetooth_on` uses the one channel that *is* public for a regular app —
  `ACTION_REQUEST_ENABLE`, a real system consent dialog, same "fire the
  system UI, don't wait for a result" shape `SetTimerExecutor` already uses
  for `ACTION_SET_TIMER` — genuinely turns Bluetooth on if the user taps
  Allow. `bluetooth_off` has no such sanctioned path at all (Android
  deliberately gives no "request disable" intent to third-party apps); it
  calls `disable()` directly and reports honestly via `executeGuarded`'s
  existing catch-all — expected to throw `SecurityException` on this
  device, a real finding pending hardware confirmation, not a guess coded
  around. Profile-level "connect to my earbuds" is a harder wall than
  either: Android has no public API at all for a third-party app to
  programmatically connect a *paired* device to an audio profile (A2DP/
  HFP) — `BluetoothDevice` only exposes `createBond()` publicly; profile
  `connect()` calls exist only on hidden `BluetoothA2dp`/`BluetoothHeadset`
  classes reachable by reflection and gated by `BLUETOOTH_PRIVILEGED` the
  same way `disable()` is. Not attempted — reflection around a signature
  permission isn't a real capability, it's a fragile OEM-version-dependent
  hack, and this app already has an honest, no-workaround convention for
  platform walls like this (see the location gap above). Deliberately
  *not* built, not silently dropped: this is the one sub-item of this
  review that stays a genuine, confirmed gap rather than becoming a done
  or attempted tool.

  Compiles clean, `:core:test`/`:app:testDebugUnitTest` pass.

  **Real hardware verification 2026-09-02** (F34 reconnected over wireless
  debugging): `ACTION_TEST_BLUETOOTH_CONTROLS` — `bluetooth_status_query`
  correctly reported real live state both ways ("on, nothing paired" /
  "off, nothing paired"). `bluetooth_on` correctly detected the radio was
  off and dispatched `ACTION_REQUEST_ENABLE`, and Bluetooth was
  confirmed genuinely on afterward (`settings get global bluetooth_on` →
  `1`). **A real, useful correction to the assumption documented above**:
  `bluetooth_off`'s direct `disable()` call did *not* throw
  `SecurityException` as expected from `BLUETOOTH_PRIVILEGED` gating —
  it returned `true`, and the radio genuinely dropped
  (`settings get global bluetooth_on` → `0`, `dumpsys bluetooth_manager`
  state `BLE_ON`). Whatever the exact mechanism (Device Owner status
  reaching further than assumed, a Samsung/Knox-specific carve-out, or
  the `BLUETOOTH_PRIVILEGED` restriction simply not applying the way
  understood), both `bluetooth_on` and `bluetooth_off` work end-to-end on
  this real device — better than documented, not worse. Comments in
  `BluetoothOffExecutor`/`ToolNames.BLUETOOTH_OFF` describing an expected
  failure were stale and have been corrected.
- [x] **WiFi status + toggle** — status query + on + off shipped;
  connect-to-a-specific-known-network deliberately not attempted this round
  (see below). Added `wifi_status_query`, `wifi_on`, `wifi_off` (52nd-54th
  tools, 54 total committed — 55 once `play_iptv_media`, still uncommitted
  elsewhere, lands too): new `WifiExecutors.kt` (`com.agentos.app.connectivity`,
  alongside `BluetoothExecutors.kt`), reusing `Domain.CONNECTIVITY` and
  `CapabilityTag.Connectivity` from the Bluetooth item above (3 more SILENT/
  REVERSIBLE/SELF_ONLY catalog entries), classifier rules ("turn on/off
  wifi", "enable/disable wifi", "is wifi on", "wifi status/signal", "am I
  on/connected to wifi", "what wifi/network am I on/connected to"), 3
  single-node `TaskGraphBuilder` cases, `describe()`/`successSummary()`
  entries ("WiFi is on, connected to HomeNet (-52 dBm)"), a suggestion
  chip, `ACCESS_WIFI_STATE`/`CHANGE_WIFI_STATE` manifest permissions (both
  normal/install-time), and `ACTION_TEST_WIFI_CONTROLS` debug hook
  (status->off->status->on->status sequence).

  Real research, not the "hasn't been tested" placeholder this entry
  carried before: `WifiManager.setWifiEnabled()`'s API-29+ "regular apps
  get a no-op" restriction has a *documented* Device Owner/Profile Owner
  exception — unlike Bluetooth's `enable()`/`disable()`, which is gated by
  `BLUETOOTH_PRIVILEGED` (a signature permission with no such carve-out).
  AgentOS being Device Owner on the F34 means `wifi_on`/`wifi_off` are
  expected to actually succeed, not just fail honestly like
  `bluetooth_off` — a genuinely different outcome from the Bluetooth item
  right above, not copy-pasted reasoning. Status query reuses the same
  `AgentContext.NetworkState` transport-check idea `SensorFusionService`
  already established (`ConnectivityManager`/`NetworkCapabilities.
  TRANSPORT_WIFI`) to distinguish "WiFi radio on" from "actually connected
  via WiFi" — two different real facts — plus `WifiManager#connectionInfo`
  for SSID/signal, gracefully degrading to a masked SSID if
  `ACCESS_FINE_LOCATION` isn't granted at query time rather than failing
  the whole tool (same `formatFallback`-style honesty pattern used
  elsewhere).

  A real classifier collision was caught and fixed while building this,
  not left as a known gap: `device_status_query`'s own "am I online/
  connected" phrasing is a genuine ambiguity risk against "am I connected
  to wifi"/"what wifi am I connected to" (word order varies — "wifi" can
  land before *or* after "connected", which a lookahead on "connected"
  alone can't cover both directions of). Fixed by reordering the rule list
  — Bluetooth/WiFi's own on/off/status rules now come *before*
  `device_status_query`, so anything naming "wifi"/"bluetooth" claims the
  more specific rule first, and a bare "am I connected" (naming neither)
  still falls through correctly. A regression test locks in both
  directions.

  Connect-to-a-specific-known-network was scoped out deliberately, not
  silently dropped: the modern public APIs for it (`WifiNetworkSuggestion`/
  `WifiNetworkSpecifier`) are substantially bigger than a toggle — they
  involve either a suggestion the user must separately approve or a
  transient, app-scoped connection via a system picker UI, not "the system
  actually joins this network the way Settings does" — a different shape
  of capability than status/toggle, better scoped as its own backlog item
  if wanted later rather than folded in here.

  Compiles clean, `:core:test`/`:app:testDebugUnitTest` pass.

  **Real hardware verification 2026-09-02**: `ACTION_TEST_WIFI_CONTROLS` —
  the Device Owner exception hypothesis confirmed correct. `wifi_status_query`
  reported real live SSID/signal ("Ilanlakshanya-5g", -44 dBm) while
  connected. `wifi_off`'s `setWifiEnabled(false)` genuinely worked —
  confirmed the hard way: it dropped the F34's wireless-debugging ADB
  connection immediately (own WiFi radio powering off mid-session), which
  then required manually reconnecting via `adb connect` to a *new* mDNS
  port once WiFi came back — the wireless-debugging TLS listener doesn't
  survive a real radio power-cycle at the same port. `wifi_on`'s
  `setWifiEnabled(true)` genuinely worked too — the device reconnected to
  the same network afterward, confirmed by `adb`'s own reconnection
  succeeding. Unlike Bluetooth, no assumption needed correcting here — the
  Device Owner exception behaved exactly as documented.

  **Follow-up, same day**: connect-to-a-specific-network, scoped out above,
  built after all. Added `wifi_connect` (56th tool) — `WifiConnectExecutor`
  uses `WifiManager#addNetworkPrivileged` (API 30+), a real API Android's
  own docs say is restricted to Device Owner/Profile Owner/system/carrier
  apps — genuinely the documented mechanism this time, not an undocumented
  carve-out like `bluetooth_off` turned out to rely on. Optional password
  slot (absent means open network); below API 30 reports an honest failure
  rather than falling back to the legacy, also-privilege-gated
  `WifiManager#addNetwork`. CONFIRM-gated (unlike the SILENT toggles above)
  — same tier as `SAVE_CONTACT`/`CALENDAR_WRITE`: this persists a new
  `WifiConfiguration` (with real credentials, when given) and actively
  switches the active network, more consequential than a bare radio
  toggle. Classifier rule captures SSID + optional "with/using password
  ..." clause with the same lazy-group-then-optional-clause shape
  `make_call`'s SIM clause already uses. `ACTION_TEST_WIFI_CONNECT` debug
  hook requires a real `--es text` utterance naming an actual nearby
  SSID — no hardcoded default could possibly be correct across
  environments, unlike every other debug hook in this file. Compiles
  clean, `:core:test`/`:app:testDebugUnitTest` pass.

  **Real F34 hardware verification (2026-09-02, later session)**:
  "connect to wifi ilanlakshanya with password &lt;redacted&gt;" classified
  correctly (`CONNECTIVITY/wifi_connect`, slots `ssid`/`password` both
  captured), hit the CONFIRM gate as designed, and
  `addNetworkPrivileged`+`enableNetwork` genuinely connected the device to
  a real network it had never saved before — independently confirmed via
  `dumpsys wifi` showing `mWifiInfo SSID: "ilanlakshanya"` with the right
  BSSID, not just a trusted executor report. As expected, switching to a
  different SSID (a different band/BSSID of the same router) dropped the
  ADB session and changed the device's IP; this time Wireless debugging
  also happened to be toggled off on the phone mid-transition, needing a
  manual re-enable before mDNS discovery found the new port. Also surfaced
  a real bug in the *test harness*, not the product: `adb shell am
  broadcast --es text "multi word value"` silently truncates to the first
  word, because `adb shell` re-joins argv with spaces before executing
  remotely and the local quoting doesn't survive that hop — fixed by
  wrapping the whole command in one string with single quotes around the
  value instead (`adb shell "am broadcast ... --es text 'multi word
  value'"`), worth remembering for any future `--es text` invocation with
  spaces.
- [x] **Sensor query tools** — expose data `SensorFusionService` already
  collects as agent queries instead of only silent ingestion. Turned out
  step count + motion/activity state was *already* fully wired end-to-end
  as `fitness_insights` (found while scoping this, not previously known to
  be complete) — so the real remaining gap was just the other 3 passively-
  collected `AgentContext` fields: battery, network online/offline, and
  deviceInPocket (proximity). Added `device_status_query` (48th tool —
  the pre-existing "48 tools" count above this session was itself off by
  one at HEAD, a stale test independently corrected as part of this change) —
  new `DeviceStatusQueryExecutor`, a pure read of the live `AgentContext`
  snapshot already passed into every executor (no Room, no permissions, no
  new sensor registrations — same "just wasn't exposed" shape as the
  fitness case). New `Domain.DEVICE` (distinct from `FITNESS`'s
  steps/activity), `CapabilityTag.Device.StatusQuery`, SILENT/REVERSIBLE/
  SELF_ONLY catalog entry, a classifier rule covering "battery level"/
  "how much battery"/"is my phone in my pocket"/"am I online"/"network
  status"/"phone status" phrasings, a 1-node `TaskGraphBuilder` case, a
  `describe()`/`successSummary()` pair in `ToolExecutorAdapter` ("73%
  battery, online, in your pocket"), a suggestion chip, a `Domain.DEVICE`
  icon (`PhoneAndroid`) in the exhaustive `iconFor()` when-block (compiler
  caught the missing branch), and the `ACTION_TEST_DEVICE_STATUS_QUERY`
  debug hook (same classify->plan->execute pattern as
  `ACTION_TEST_NEXT_ALARM_QUERY`). **Done 2026-09-02.** `:core:test` and
  `:app:testDebugUnitTest` both pass; `:app:compileDebugKotlin` clean.

  **Real hardware verification 2026-09-02**: `ACTION_TEST_DEVICE_STATUS_QUERY`
  — real classify->plan->execute run returned live values (44% battery,
  ONLINE, deviceInPocket=false), confirmed against actual device state.
- [x] **SafetyEvaluator wiring** — turned out to already be fully built,
  not a gap at all: this bullet was written straight from `AgentContext.kt`'s
  own kdoc claim ("belongs to SafetyEvaluator, not built here") without
  actually checking whether `SafetyEvaluator` existed — it does, and has
  for a while (`git log` shows it landing across 3 commits well before this
  review, `4878134`/`d522d2e`/`d3c6fa2`). `RuleBasedSafetyEvaluator`
  (`agentos-android/core/.../safety/SafetyEvaluator.kt`) already implements
  all 3 named rules exactly: `context.deviceInPocket &&
  capability == CameraOcr -> BLOCKED`; `activityState == IN_VEHICLE` +
  `Communication.Call`/`Sms` below CONFIRM -> escalated to CONFIRM (answer/
  reject deliberately excluded — they're the hands-free alternative, escalating
  them would defeat the point); `batteryLevel < 15` on a SILENT tool ->
  NOTIFY. Plus a bonus 4th rule not in this bullet's own description: a
  device-verified emergency number bypasses `make_call`'s CONFIRM gate,
  beating every other escalation. Already wired into
  `TaskGraphExecution.run()`'s real per-node gate check (`BLOCKED` refuses,
  `NOTIFY` proceeds-with-notice, anything above `SILENT` pauses for
  confirmation) — not dead code sitting unused. 13 passing unit tests in
  `RuleBasedSafetyEvaluatorTest` already cover every rule and the pass-through
  default case. The only real gap found: `AgentContext.kt`'s own kdoc was
  stale (written when this genuinely wasn't built, never updated after it
  landed) — fixed as part of this correction, 2026-09-02. No new code
  needed or written; this closes the Connectivity & Sensors review's last
  open item by correcting the record, not by building anything.

  **Real hardware verification 2026-09-02**: added a new
  `ACTION_TEST_CAMERA_OCR_SAFETY_GATE` debug hook (unlike the existing
  `ACTION_TEST_CAMERA_OCR`, which calls `CameraOcrExecutor` directly with
  a hardcoded default `AgentContext()` and never touches the safety gate)
  — runs "scan text" through the real classify->plan->execute pipeline
  with `AgentContextRepository`'s *live* sensor snapshot. Baseline (device
  in hand): confirmed `gate=CONFIRM_ONCE`, `deviceInPocket=false` — proves
  `RuleBasedSafetyEvaluator` is genuinely reading live sensor state through
  the real execution path, not a stub. The `deviceInPocket`-blocks rule's
  actual *trigger* could not be verified live: 3 real attempts (app
  relaunch, palm covering the sensor area, phone fully in a pocket for
  several seconds) all left the raw proximity sensor
  (`dumpsys sensorservice`'s "Ear Hover Proximity Sensor (ProToS)")
  reporting an unchanged `5.00` (far) — genuinely never updating,
  independent of physical state, screen stayed `Awake` throughout. A real,
  separate finding, not a flaw in this session's testing: Samsung's Hover
  Proximity implementation on this device may only actively poll during
  an actual phone call rather than continuously, or may need a trigger
  this session's manual tests didn't reproduce. The rule's *logic* is not
  in question — 13 passing unit tests already cover it directly, and this
  session confirmed the live wiring feeds it real (not synthetic) sensor
  data. What's unverified is specifically whether *this device's*
  proximity sensor reports "near" the way `SensorFusionService` expects,
  in the one condition (phone in a pocket while the screen is on) tested.
  Worth a dedicated follow-up (e.g. verify during a real call, when the
  sensor's OEM-intended use case is unambiguous) rather than further blind
  attempts.

---

## Distribution path / Assistant-role experiment — gap review 2026-09-08

Prompted by external LinkedIn feedback on the white paper questioning whether
Device-Owner silent grants are architecturally load-bearing, or only a kiosk
deployment convenience — see `AgentOS_ClaudeCode_Brief_DistributionPath.md`,
`AgentOS_ClaudeCode_Plan_DistributionPath.md`, and
`AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md` for the full audit, the
generic permission-recovery flow it produced, and the phased Assistant-role
experiment (Phases 0–3 all run on the real F34). Two items surfaced there
that are genuinely deferred, not resolved, and belong here too, not only in
those files:

- [x] **MainActivity's `grantIncomingEventPermissionsSilently()`/
  `startSensorFusionServiceIfPermitted()` have no runtime-prompt fallback.**
  **Fixed 2026-09-16.** Both were safe no-ops off Device Owner (confirmed), but
  unlike every `executeGuarded`-routed tool (which has the generic
  `NeedsPermission`/`AwaitingPermission` recovery flow), these two app-startup
  calls previously just silently left `SensorFusionService` unstarted and
  inbound call/SMS listening inert if their permissions were never granted
  some other way — no pause, no prompt, no user-visible signal at all.
  Explicitly accepted as a known gap for the Assistant-role experiment's
  first pass (`AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md` Phase 2
  Task 3) rather than fixed then, since that pass's demo scenario needed
  neither live sensor context nor inbound-event handling.

  The generic mid-`TaskGraph`-execution `NeedsPermission`/`AwaitingPermission`
  flow turned out not to be directly reusable here — it assumes a live
  `ToolCall`/`AgentFlowController` in scope to pause and resume, which
  `MainActivity.onCreate()`'s plain startup code doesn't have. Instead
  followed the closer existing precedent, `MainActivity`'s own
  `healthConnectPermissionLauncher`: two new `registerForActivityResult
  (ActivityResultContracts.RequestMultiplePermissions())` fields
  (`incomingEventPermissionsLauncher`, `locationPermissionLauncher`), fired
  only for whatever's still missing after the silent-grant attempt.
  `grantIncomingEventPermissionsSilently()` now tracks per-permission which
  ones remain ungranted after trying `DeviceOwnerManager.
  grantPermissionSilently()` and requests exactly those for real if any
  remain; its launcher's callback re-invokes `IncomingCallListener.start()`
  (already idempotent and safe to call again — see its own kdoc) and needs no
  callback at all for `IncomingSmsReceiver` (OS-driven once `RECEIVE_SMS` is
  granted, whenever that happens). `startSensorFusionServiceIfPermitted()`
  got the same fallback for location; deliberately split a new
  `startSensorFusionServiceNow()` out of it so the launcher's own callback
  never re-runs the "still missing → launch the prompt" branch on a denial —
  re-calling the parent function from inside its own launcher's result
  callback would have been a real request-loop risk, caught during design,
  not by trial and error.

  New debug hooks `ACTION_RETRY_INCOMING_EVENT_PERMISSIONS`/
  `ACTION_RETRY_SENSOR_FUSION_PERMISSION` (real production re-invocations,
  not a bypass) and a read-only `ACTION_STATUS_PERMISSION_RECOVERY`.
  `:core:test`/`:app:testDebugUnitTest`/`:app:assembleDebug` all pass.

  **Real F34 hardware verification**: `adb shell pm revoke` against
  `READ_CALL_LOG`, then `ACCESS_FINE_LOCATION`, then both location
  permissions together, followed by the new retry debug actions each time —
  the real, unmodified production functions correctly re-attempted
  `DeviceOwnerManager.grantPermissionSilently()` and healed every case for
  real (confirmed via the status action before/after, not assumed), with no
  crash. One genuine platform behavior observed along the way, not a bug:
  granting `ACCESS_FINE_LOCATION` via `setPermissionGrantState` also grants
  `ACCESS_COARSE_LOCATION` (same permission group) even though the app only
  ever explicitly silently-grants the fine one.

  **Known, explicit verification gap**: this device is Device Owner, so
  every silent-grant attempt during testing succeeded and the real
  `RequestMultiplePermissions` prompt branch itself was never actually
  triggered this session — the same constraint the earlier generic
  tool-permission-recovery flow's own non-Device-Owner verification
  documents hitting (see `AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md`
  Phase 5, which needed Device Owner deliberately cleared to reach that
  branch for real). Not attempted here — clearing Device Owner on the user's
  real daily-use phone is a separate, deliberate, disruptive decision this
  session didn't take unilaterally. `RequestMultiplePermissions` itself is
  the same, already-proven-on-this-exact-app mechanism `AgentOSScreen`'s own
  `toolPermissionLauncher` and the SMS/Dialer role flows already use for
  real, so the marginal untested surface is narrow — the fallback branch
  simply wasn't reached on this specific device configuration.
- [x] **The permission-recovery flow's grant/resume half is unit-tested but
  not hardware-demonstrated on the F34 bring-up unit** — closed
  2026-09-08, `AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md` Phase 5.
  Turned out the fix wasn't the `PERMISSION_GRANT_STATE_DEFAULT` debug hook
  this bullet originally proposed: clearing Device Owner entirely (needed
  anyway for the non-Device-Owner install test below) already strips
  `POLICY_FIXED` from every permission it had silently granted. With that
  gone, revoking `READ_CALENDAR` and resubmitting "Whats on my calendar"
  through Assistant-role invocation produced a real, successful
  `calendar_read` (`"Found 0 event(s)"`, confirmed via `uiautomator dump`,
  not a screenshot guess) — the pause, live `GrantPermissionsActivity`
  launch, grant, resume, and execution all real, without Device Owner.
  Honest caveat kept in the record: the dialog resolved to granted on its
  own, faster than any interactive tap could be made — not a claim of having
  manually exercised "tap Allow."

---

## Media — free-text music requests (2026-11-06)

- [x] **"play Michael Jackson songs" / "play melody songs" failed with "No archive.org results"** (real report from Ilan, 2026-11-05).
  - The on-device model routes "play X songs" to `play_archive_media` with X as the category, but only the curated genres are searchable.
  - **Fix:** a non-genre music request now falls back to Jamendo free-text search (`JamendoConnector.searchText`). A track plays only if every requested word is in its name, artist, album or tags (core `media/MusicQuery`). Jamendo's loose search answers "michael jackson" with Michael *Ellis*.
  - When nothing matches, the reply says plainly that archive.org and Jamendo carry Creative Commons music, not commercial releases, and suggests a genre.
  - **Genre quality fix:**
    - jazz / rock / electronic now search `collection:netlabels` (CC label releases), and classical searches Musopen / opensource_audio.
    - Broadcast titles are excluded, and results are sorted by downloads.
    - A bare `subject:jazz` had played a public-radio hour; `subject:rock` / `subject:classical` had played a commercial game soundtrack.
  - Multi-creator metadata (a JSON array) now displays as names.
  - Verified on the F34:
    - melody → "Grand daddy" (Jamendo); hip hop → "Lofi Chillout Hip Hop Beat"
    - Michael Jackson → honest message
    - classical / rock / electronic → real releases

## Misrouted requests from real use (2026-11-06)

- [x] **"check my heart rate" → a non-existent `check_fitness_tracker` action** (on-device model).
  - **Fix:** a rule routes heart-rate questions to the new `heart_rate_query` tool. It syncs the watch if the last sync is over 10 min old and gives the latest reading with its time, plus today's resting/low/high. It says when the reading is over 30 min old (watch probably off the wrist).
  - Falls back to a paired 0x180D strap's live reading.
  - Verified on the F34: "76 bpm at 6:10 am from your watch. Today: low 54, high 98 bpm".
- [x] **"I take Montec LC every 3 days for my allergy. set an alarm at 5:00pm starting today" → `calendar_write`.**
  - **Fix:** a rule (needing "I take / remind me to take", a medicine signal, and a frequency or time) plus core `MedicationTiming.parse` → `set_medication_schedule`.
  - That tool now takes optional `intervalDays`, `hour`/`minute` and `startTomorrow`; prescription cards keep the fixed daily times.
  - Duration defaults to 30 days, and the reply says so.
- [x] **Found while fixing it: medication alarms were one-shot.**
  - Dismissing cancelled them for good, so every "daily" medicine reminder rang once.
  - `AlarmScheduler.finishDose` now re-arms a medication alarm for its next dose. That's `AlarmStore.intervalDays` after the day it rang, at its own time (snoozes don't drift it). Boot rescheduling follows the same every-N-days rhythm, and `MedicationScheduleSweep` still ends the schedule at expiry.
  - Verified on the F34 with a dummy schedule: rang → dismissed → re-armed for Mon 9 Nov 17:00 (every 3 days). The dummy was then deleted.
- **Noise watch observation, open:** the watch's own record for 5 Nov now has no heart-rate samples, though samples existed that afternoon. It probably reset after the clock corrections. 6 Nov has samples 05:05–06:10 only. Battery is 38% and all-day HR is still on, so probably not worn after 06:10.

## Voice robustness fallback (2026-11-06)

- [x] **No more dead ends when a request can't be planned.** Core `classify/IntentRecovery`, used by `AgentFlowController.submitText`:
  - **Invented action** (the model named something AgentOS doesn't have; `TaskGraphBuilder.knows()` tells): "I'm not sure how to do that exactly. Did you mean "Check my heart rate" or "Sync my watch"?"
  - **Real action, missing detail:** "I need a bit more detail — for example, "I slept 7 hours"", plus the closest other actions.
  - **No match:** the closest actions if any are near; otherwise the honest "I don't have a way to do that yet."
  - Suggestions come from a 37-entry catalog. Each example is unit-tested to route through the rule classifier to its own action, so tapping one always works.
  - Examples with placeholder details (a contact, a time) are spoken hints only, never tappable chips.
  - The error card shows chips (header "NOT SURE WHAT YOU MEANT"); the message is spoken as before.
- [x] Tool failures no longer show `EXCEPTION:IllegalStateException:…`; the message itself is shown (`IntentRecovery.humanizeFailure`).
- [x] **Found while testing: "averaging 16h 38m of sleep".** `SleepEstimator` took a phone left untouched for 15–21 h (no steps) as a night. A block over 13 h now yields no estimate. Verified on the F34: the progress summary no longer shows it.
- Verified on the F34 through the real screen: "how did I sleep last night" (read by the model as `log_sleep` with no hours) → detail message + chips.
- ~~**Open:** a real "how did I sleep" answer~~ — built 2026-11-09 (`sleep_summary`, see "Sleep summary and resting heart rate").

## Health section and maps — Material 3 screens (2026-11-06)

Ilan asked for "a proper mobile UI with the latest standards" for health and map recommendations. Built in Jetpack Compose + Material 3 (dark, AgentOS palette).

- **Health** (`ui/health`; voice "open health", or the home "Health" chip):
  - Top app bar plus Today / Trends / Workouts tabs over a swipeable pager, with pull-to-refresh.
  - **Today:** readiness ring, today's workout with its reason, Start / Plan a slot / With music; steps, heart-rate, sleep and weekly tiles; goal bars; watch card with Sync; tapping the sleep tile opens a log-sleep bottom sheet.
  - **Trends:** 7-day Canvas charts (steps against the goal line, heart-rate daily range, sleep against 7 h).
  - **Workouts:** quick-start chips, a live session card with a ticking timer, and **Stop & save behind a confirmation dialog**; 30-day history.
  - Every action goes through the normal agent pipeline (same gates and spoken results); the outcome comes back as a snackbar and the data reloads.
  - Data: `HealthDashboardLoader`.
- **Maps** (`ui/map`; osmdroid 6.1.20, Apache-2.0, OpenStreetMap tiles, no proprietary SDK/key):
  - **Trip preview:** full-screen map with the OSRM route (`RoutingConnector.route`, `overview=full`), plus a bottom sheet with drive time × live TomTom slowdown, distance, traffic chip, leave-by (from a leave-now card's event), and **Start navigation** (geo: hand-off only on that tap).
  - `open_navigation` ("navigate to …", leave-now cards) now opens this preview instead of jumping straight to another app.
  - **Places** (voice "show my places" / "open the map", or the home "Places" chip): saved places, parking spot and frequent unnamed spots (≥2 days), with distances. The map frames you and places within 100 km; tapping a pin or the car button opens the trip preview.
  - Tiles are greyscale-inverted and navy-tinted to match the theme (a plain invert made land brown).
- Material 3 colour scheme completed: containers, outline and surface roles in AgentOS colours. Tonal buttons, chips and sheets had fallen back to baseline purple.
- New tools: `open_health`, `open_places` (93 total).
- **Verified on the F34:** all three Health tabs; Places framing on Bengaluru with the dark map; trip preview "17 min drive · 12.8 km · Traffic normal" with the route drawn.
- **Start point fix (Ilan: "the current location is not being considered"):**
  - `SensorFusionService` requests `PRIORITY_BALANCED_POWER_ACCURACY` (Wi-Fi/cell only, no GPS); the phone's last GPS fix was ~2 days old.
  - Places and the trip preview now take a fresh `PRIORITY_HIGH_ACCURACY` fix on open (`PlacesData.freshFix`, 12 s, falling back to the service's fix) and show its quality: "You: GPS ±19 m" on the F34, or a warning-coloured "approximate (Wi-Fi/cell ±…)".
  - Places has a My-location button to re-fix.
  - The "you" pin has a halo and draws on top (it had been hidden under a saved place 38 m away).
  - The map is clipped to its bounds (osmdroid drew over the accuracy line).
  - The background service keeps balanced power.
- Test data removed (debug-only `PlacesDebugReceiver` + `NamedPlaceDao.deleteByLabel` / `ParkingSpotStore.clear`): saved place "AgentOSTestSpot2" (2026-09-16) and a parking spot in London (51.5074, -0.1278; 2026-09-11 test).
- **Incident while testing (owned):** a scripted swipe on the Workouts tab hit Stop & save on a walk recording running since 10:17, which saved a 72-min walk. That's why Stop & save now asks first.

## "Is my request being processed?" + naming frequent places (2026-11-06)

- [x] **Processing indicator** (Ilan: "As an user, I have no clue if my request is getting processed").
  - The old "Thinking…" lived only inside the voice overlay, so typed requests (and spoken ones after transcription) showed nothing for the whole classify + run.
  - Now `ProcessingCard` sits at the top of the feed while `thinking`: an indeterminate bar, a spinner, the request in quotes, and a live step. `AgentUiState.progress` reads "Understanding your request…", then each tool's description via the new `TaskGraphExecution.onStep`.
  - The card has Cancel (`controller.stop()`), and the feed scrolls to it.
  - The send button becomes a spinner, and sending closes the keyboard (left open, it pushed the card off-screen).
- [x] **Cold-start lag behind it.**
  - The first request needing the LLM after app start took ~2 min on the F34: Qwen2-VL-2B load plus the ~1,150-token CLASSIFY prompt on CPU.
  - `Qwen2VlIntentClassifier.warmUp()` now runs 3 s after start-up in the background (91 s on the F34), so that cost lands before the user asks.
  - Warm, "how is my heart doing" classified in **9 s**.
- [x] **Name frequent spots in Places.**
  - Tapping a row opens a bottom sheet with the area from Nominatim reverse geocoding (`GeocodingConnector.areaName`, e.g. "Horamavu, Bengaluru"), quick chips (Home / Office / Gym / School / College), a custom name field, and Save.
  - A saved place can be renamed or removed; the parking spot can be forgotten.
  - Saved names work by voice right away ("navigate to home").
  - Verified on the F34: the sheet opened with the real area name (closed without saving — naming is the user's call).

## Speed: voice-request latency (2026-11-06)

Measured on the F34 with the 50-request LLM eval (`phase_d/vlm_eval/llm_tasks/classify_eval.tsv`, `EVAL_LLM_CLASSIFY [--ez compact false]`) and the engine's own `prompt/reused/generated/load/generate` log.

- **Root cause of the long lag:**
  - `Qwen2VlEngine` unloaded the model after **3 min** idle.
  - The next request re-loaded it (~5–7 s) and re-decoded the ~1,680-token CLASSIFY instructions (~68 s), so most real requests took **~75 s**.
  - The start-up warm-up only helped for those first 3 minutes.
- **Fix 1, prompt state on disk:**
  - New JNI `nativeSaveSequence` / `nativeLoadSequence` (llama.cpp `llama_state_seq_save_file` / `_load_file`; KV + token list).
  - After any decode of more than 256 new tokens the sequence is saved (48 MB for CLASSIFY). Every model load restores it.
  - Stale files are harmless, since `generateCached` reuses only the matching prefix.
  - After an idle unload: **74 s → 10.8 s** (load 6.8 s + answer 3.2 s; 1,671 of 1,682 tokens reused).
- **Fix 2, shorter answers:**
  - Compact output `{"action", "slots"}`, with the action constrained to the 89 real actions (no invented ones) and the domain looked up from it. `confidence` was unused.
  - Eval results:

    | Format | Correct | Median warm | Tokens |
    |---|---|---|---|
    | Old 4-field | 36/50 | 5.8 s | 32 |
    | domain + action + slots | 36/50 | 4.7 s | 24 |
    | **action + slots** | **38/50** | **2.9 s** | **12.5** |

  - Its misses are mostly "unknown", which `IntentRecovery` turns into suggestions.
- **Fix 3, idle window 3 → 10 min:** `MainActivity.onTrimMemory(≥ RUNNING_LOW)` releases the model under memory pressure. A reload is now cheap.
- **Fix 4, instant rules for real phrasings that went to the LLM** (replayed from the phone's conversation log; 16 of 50 unique utterances):
  - "scan a / another / the prescription", "capture prescription"
  - "I am going for a walk"
  - "end work up" (Whisper's "end workout")
  - "how is my heart doing / pulse looking"
  - "… fitness trends" (Health → Trends tab)
  - "how did I sleep" (Health)
  - `[BLANK_AUDIO]` and other Whisper non-speech markers are dropped before classification ("I didn't catch that").
- **Remaining:**
  - Model load itself (~6–7 s mmap page-in) when unloaded.
  - Whisper mishearings (e.g. "Clay Man Learning Music" for "play Michael Jackson songs") aren't fixable by rules.

## Camera

### Panorama — parked 2026-11-04 (Ilan: "park panoramic photo issue to backlog")

Removed as a camera mode for now; "take a panorama" says it isn't available yet (same as Night).
**Kept:** the pure, unit-tested engine in `:core`:
- `PanoramaStitcher`: cylindrical warp, alignment, gain matching, tilt correction, optimal seam
- `PhaseCorrelation` (FFT)
- `ImageOps.rotateSmall`

The app-side sweep session is parked as `docs/parked/panorama/PanoramaSession.kt.txt`, with
restore notes.

**What 7 real F34 sweeps established** (all indoors, one room, hand-held):

| Problem found | Fix | Result |
|---|---|---|
| Gyro mispredicted frame shift by ~30% (155 vs 203+ px) | Phase-correlation alignment + learned px/rad | Fixed |
| Seams / exposure steps | Fixed manual sweep exposure (fast shutter, AWB lock) + per-channel gain matching | Fixed |
| Dropped frames (1 s/frame stitch) | Queued capture on a 10° grid | Fixed |
| Confident phase match discarded → doubled poster | Best-of-both candidates at full res | Fixed |
| Small hand roll → text doubled at frame top/bottom | Measured roll from top/bottom band shift | Fixed in tests; ~0.4° residual removed |
| Grainy ISO 3200 frames biased tilt detection | Noise-fair (4×4 block-averaged) scoring | Fixed |
| Gradual pitch drift clamped late frames | Margin ±96 → ±240 px | Fixed, untested on device |
| **Parallax:** the phone swings around the body, ~5 cm per 10°, so a 0.8 m laptop and a 1.5 m wall shift ~27 px apart | Optimal DP seam around objects | **Built, never tested on a real sweep. This is the open problem.** |

**To revisit, in order:**
1. Test the existing optimal-seam build on a real sweep.
2. Narrow strips from the frame centre at smaller steps (5°). Parallax per seam scales with the
   lens's movement between frames; this is how phone panorama modes do it.
3. Guide the user to pivot around the phone (on-screen "elbows in"), maybe detecting body swing
   from accelerometer translation.
4. Outdoor/distant scenes first: parallax vanishes beyond a few metres.

## Sleep summary and resting heart rate (2026-11-09)

The watch recorded its first night on Sat 7 Nov: 00:14–04:17, 182 min light, 61 min deep, no REM or awake time, score 40. It never fills its own resting-HR field.

- [x] **`sleep_summary` tool** (FITNESS, silent). The rule catches:
  - "how did I sleep", "how was my sleep"
  - "sleep score / report / quality"
  - "how long did I sleep", "did I sleep well"
  - The answer is code-owned wording (`SleepSummary.describe`). It covers duration and times with the source, deep/light/REM/awake time, the watch's score, and resting HR against the user's usual. It flags anything under the 7 h target.
  - It syncs the watch first when the last sync is over 30 min old.
  - When last night has no record, it says so and gives the last recorded night with its date.
  - Verified on the F34: "how did I sleep last night" and "what was my sleep score" both route to `sleep_summary` and answer: "…Your last recorded sleep was on Sat 7 Nov: you slept 4h 3m, 12:14 AM–4:17 AM (from your watch). 1h 1m deep, 3h 2m light. Sleep score 40/100. Resting heart rate 56 bpm…"
- [x] **Sleep stages stored.** Room v11 (`MIGRATION_10_11`) adds light/deep/REM/awake minutes and the score to `sleep_log`; the sync fills them. The Health → Today sleep tile shows the score and deep time.
- [x] **Resting HR derived** (`RestingHeartRate.fromSamples`): the mean of the lowest 20% of 5-minute samples during the tracked night (else 00:00–06:00), needing ≥6 readings. It's written to `tracker_day.restingHeartRate` on sync, so the heart tile's "rest N" and the `heart_rate_query` answer pick it up.
- [x] **Resting HR in readiness** (`RecoveryModel`):
  - The baseline is the median of the previous ≤7 days, from at least 3 days.
  - +8 bpm or more costs 20 points; +5 bpm costs 10.
  - Without a baseline it's a reason line only.
  - The cut-offs are first drafts (human checkpoint).
- **Open:**
  - The baseline needs 3+ worn nights before readiness uses it.
  - The REM figure is always 0 on this firmware so far. It's unclear whether this watch measures REM at all.

## Traffic insights, best time to leave, faster routes, Google Maps hand-off (2026-11-09)

Ilan asked for traffic insights, the live map handed to Google Maps, the best time to leave, and a faster route.

- **TomTom Routing API** (`TomTomRoutingConnector`, same `MAPS_TRAFFIC_API_KEY`; verified HTTP 200 on 2026-11-09):
  - Live traffic-aware routes with up to 2 alternatives.
  - Per route: the live, free-flow and *usual-for-this-time* drive times, plus the jams on it (TRAFFIC sections, with the road from the turn instructions).
  - A "via" road per route: its longest named road, kept distinct between routes, e.g. "via Outer Ring Road".
  - Predicted drive time for later starts (`departAt`). In a real check, Horamavu → MG Road varied 31 min (2 PM) to 44 min (9:30 AM next day).
  - About 9 requests per insight (1 live + 8 predictions), on demand only, against the 2,500/day free tier.
  - With no key or no reply, it falls back to OSRM + the flow-segment slowdown, as before.
- **`traffic_insights` tool** (LOCATION, silent; `resolve_place` → `traffic_insights`). The rules catch:
  - "how's the traffic to X" (this used to only open navigation)
  - "best time to leave for X", "when should I leave for X"
  - "fastest/quicker route to X", "how long will it take to get to X"
  - "… to reach by 6:30 pm", which becomes a `by` slot
  - The spoken summary (`TripInsights.describe`, code-owned wording) gives:
    - the drive time, distance and via road
    - traffic against usual, and the biggest hold-up
    - the fastest of N routes, and how much longer the next one is
    - when to leave: a later start only if it saves ≥5 min; otherwise "now is best", plus a warning if it gets ≥10 min slower later
    - with a deadline, the latest start that still arrives 10 min early
  - Then it opens the trip preview.
- **Trip preview redesigned:**
  - Every route on the map, the chosen one in teal and the others grey.
  - Traffic chips: vs usual, the biggest hold-up, leave-by.
  - Selectable route cards: drive time, via road, distance, traffic delay, Fastest / +N min.
  - A "When to leave" bar chart of predicted minutes for each start time, best start highlighted; starts that would arrive late show in red.
- **Google Maps hand-off** (`GoogleMapsHandoff`; plain intents, no SDK or key; `<queries>` entry for the package):
  - "Navigate in Google Maps" starts driving navigation. For an alternative route, it adds a waypoint on that route (the point furthest from the fastest route) so Google Maps follows the route you picked.
  - "Live traffic map" opens Google Maps' traffic layer framed on the trip.
  - Without Google Maps: a `geo:` chooser and the browser.
- **Found on the F34:** sending all 9 TomTom requests at once got **HTTP 429** (the free tier caps requests per second), and the answer fell back to OSRM ("15 min" for a 41-min trip). Now the live request goes alone, then predictions go 2 at a time, retrying a 429 up to twice with a short wait. A full insight takes about 6–10 s.
- **Verified on the F34** (rules path, real TomTom data):
  - "how's the traffic to MG Road" → 41 min via Chikka Banaswadi Road, lighter than usual, fastest of 3 (Hennur Bagalur Road +1, Outer Ring Road +3).
    - Predicted starts showed 37–41 min over 2 h. A 4-min saving is under the 5-min bar, so it now says "waiting won't help much — at most 4 min" rather than "now is quickest".
  - "when should I leave for Kempegowda International Airport to reach by 2 pm" → 51 min via Airport Road, "leave by 12:55 PM". Late starts showed red in the chart.
  - "is there a faster route to Indiranagar" → via Outer Ring Road, with "the biggest hold-up is 2 min on Swami Vivekananda Road".
  - "Live traffic map" opened Google Maps with the traffic layer.
  - Both navigation intents (`google.navigation:` and the waypoint `dir_action=navigate` URL) resolve to Google Maps. They weren't tapped, so no turn-by-turn session was started on Ilan's phone.
- Leave-by times use 15-min steps, so "leave by" can be up to ~15 min earlier than strictly needed. It's on the safe side.
- **Open:**
  - The leave-now proactive card still computes its time from OSRM × the slowdown at the origin. It could use TomTom's predicted time for the event's start.
  - The waypoint steering is a best effort. Google Maps may re-route after the waypoint.

## Compound demo: calendar event → leave-now + workout (2026-11-09)

One card for a located calendar event that plans the trip and fits today's workout around it. Built on `TravelRoutingPrompt` (proactive item 5).

- **Leave-by from TomTom predicted traffic** (via `TripPlanner`). It's the latest start that still arrives 10 min early, using the drive time TomTom predicts for *that* start. Before, it was OSRM × the slowdown at the origin right now. That old path remains as the no-key fallback.
- **Look-ahead 3 h → 6 h**, so there's still time to fit a workout before leaving. Predicted traffic keeps the leave-by meaningful hours ahead.
- **Workout fit** (`core/travel/LeaveNowWorkout`):
  - Today's recommended workout (`HealthRepository.recommend`) goes in the earliest free slot today.
  - It avoids calendar events (10-min buffers) and the trip itself: from 20 min "get ready" before leave-by until the drive home after the event ends.
  - It never schedules into tomorrow.
  - It's skipped with a stated reason on a rest day, if a workout is already recorded today, or if there's no gap. It also respects a muted workout card.
- **Card**, e.g.: "Dentist at 6:00 PM: leave by 5:05 PM — 45 min drive via Outer Ring Road, traffic heavier than usual right now. You're free at 3:30 PM for today's 30-min easy walk, done in time to get ready. Approve to add it to your calendar, set a 5:05 PM leave alarm and see the route."
- **Approve runs three services:** `calendar_write` (the workout block), `set_alarm` at leave-by ("Leave for …" with a spoken message), and `open_navigation` (the trip preview with leave-by, then the Google Maps hand-off). The card expires at leave-by.
- **Verified on the F34** with a temporary test event ("AgentOS travel routing test", 3:34 PM at Indiranagar):
  - The card read "leave by 2:44 PM — 32 min drive via Bayappanahalli Main Road".
  - The workout half correctly said "You've already worked out today", because the 103-min walk was saved that morning.
  - The graph held `set_alarm` 14:44 and `open_navigation` with arriveBy.
  - The workout-in-calendar half is covered by unit tests (`LeaveNowWorkoutTest`); on the phone, it shows on a day with no recorded workout yet.
  - **Approve verified** (second test event; Ilan asked me to approve it and clean up):
    - The card's ✓ set AgentOS alarm #48 at 14:48 ("Leave for AgentOS travel routing test", with its message).
    - It opened the trip preview with "Leave by 2:48 PM", all routes, and "Lighter than usual".
    - Cleaned up afterwards: alarm cancelled (no pending alarm clock), both test events (291, 292) deleted, first card dismissed.
    - The first attempt hadn't registered an approval at all; no alarm was set.
- **Open items closed 2026-12-04** (proactive item 5):
  - The card is re-planned from the current location about 1 h before leave-by.
  - Leave-by is computed to the minute.
  - The home screen reloads when the cards showing change.
  - Not seen on screen: the idle home screen picking up a card live, because the phone was locked during the test.

## Nutrition: packaged-food labels and daily target (2026-11-19)

- [x] **Phase 0 + 1 of AGENTOS_NUTRITION_PLAN.md** — body profile and daily energy target,
  packaged-food label scan → "how much did you have?" card → meal log, `delete_meal`. Verified on
  the F34 (details and the 14-capture label results in the plan).
- **Open:**
  - `read_prescription` / `camera_ocr` decode camera JPEGs without applying EXIF rotation, so
    portrait shots reach OCR sideways (found via nutrition labels; fixed there with
    `UprightBitmap`). Changing the prescription path needs a re-run of its frozen-replay study.
  - Labels OCR can't fully read (slanted paragraph print, glare, blur) are refused, not guessed.
    A vision-model transcript fallback was tried and dropped (slow, swapped a nutrient row).
  - HUMAN CHECKPOINT: energy-target constants in `EnergyModel`.
  - All six phases built (Phase 6: 2026-12-03). Remaining: Ilan's reviews (recipes, energy and advice
    thresholds, wording), and real use.
- [x] **Phase 6 — compound demos + Food tab** (2026-12-03, branch `nutrition-phase-6-compound`):
  meal → "can I have dessert?" (2-node graph), workout ↔ food (start/stop/log workout, leave-now
  card), Food tab in Health. Verified on the F34 through the real screen.
- [x] **Phase 5 — portion advice** (2026-12-03, branch `nutrition-phase-5-advice`): food rules from the
  same user-confirmed medicines as workout advice, plus energy/protein/workout suggestions, after
  logging and via "what should I eat for dinner". Verified on the F34 with temporary test medicines.
  **Open:** Ilan's review of the table, thresholds and wording.
- [x] **Phase 4 — plate photos** (2026-12-03): dish recognition measured on 7 real meal photos and
  dropped (~4/15 right, invented dishes, 36–119 s); the meal photo is kept with the logged meal
  instead, plus 8 recipes for foods the photos exposed. Branch `nutrition-phase-4-meal-photo`.
- **Confusing notice (found 2026-12-03, safety layer, pre-existing):** below 15% battery every SILENT
  tool becomes NOTIFY and shows "<action> — battery is low, ran automatically", even when the user
  just tapped the button (seen after tapping "Log meal"). Wording should not say "automatically"
  for a user-initiated action, or NOTIFY should skip direct UI actions.
- [x] **Phase 3 — food database + spoken meals** (2026-11-20, branch `nutrition-phase-3-food-db`):
  USDA FNDDS + 16 home recipes + 182 aliases on the phone; "I had 2 rotis and a katori of dal" →
  draft card → log. Verified on the F34 through the real screen. **Open:** Ilan's review of the
  recipes/aliases/measures (plan's HUMAN CHECKPOINT list), USDA paneer values.
- [x] **Misroute (found 2026-11-20, telephony, pre-existing):** "I had a call with Priya" classified
  as `make_call` with target "with Priya". Fixed 2026-11-20 (branch `fix-call-misroute`): the
  generic call rule only fires on "call" as a command — no article/possessive before it ("a call",
  "my call", "video call") and no preposition starting the target ("with", "from", "about").
  Noun sentences now fall through to the LLM/recovery path. Rule-level tests only; the on-device
  LLM fallback for those sentences isn't checked on the F34.
  - [x] **Same rule, pre-existing:** "call Priya and tell her I'm late" took the whole tail as the
    target ("Priya and tell her I'm late"). Fixed 2026-11-20 (branch `fix-call-target`): the target
    stops at the first linking word ("and", "to", "so", "because", "saying", ","), a SIM choice before
    it is kept, filler endings ("now", "please") dropped. What comes after ("tell her I'm late") isn't
    acted on — the call is the action; saying it is up to the user.
- [x] **Phase 2 — barcode backup** (2026-11-19, branch `nutrition-phase-2-barcode`): barcode read on
  the phone, saved foods then Open Food Facts, manual-entry card. Verified on the F34 except the
  manual card's on-screen layout.
  - **Open:** ZXing can misread a curved/tilted barcode consistently (real chilli-jar crop); the card
    naming the matched product is the only guard.
- [x] **CI (found 2026-11-19, not nutrition), fixed 2026-11-20 (PR #34):** the `android` job fails at
  `:llama:configureCMakeRelWithDebInfo[arm64-v8a]` — `CMake '3.31.6' was not found in SDK, PATH,
  or by cmake.dir property`. The workflow needs to install that CMake version (e.g.
  `sdkmanager "cmake;3.31.6"`). Firebase Test Lab runs still pass.

## Home screen look and feel (2026-12-04, PR #48)

- [x] Direction A "Briefing" home: today tiles, a "Needs you · N" section of cards with named
  buttons ("Set leave alarm", "Set reminders", "Not now"), and a 2×2 Today grid plus "You could
  ask" examples when nothing is pending. Cards are built from the stored description and category
  (`BriefingCardModel`), so existing cards needed no migration.
- [x] Tap-to-answer chips on medicine cards that couldn't read the dosing (Once a day / Twice /
  3 times / Other…, or 5 / 7 / 10 days).
- [x] Home backgrounds: plain, five CC0/public-domain photos (`assets/backgrounds/CREDITS.md`), or
  the user's own photo through Android's photo picker.
- [x] One type scale (`AgentType`) and radii (`AgentShapes`); dark system bars on home and sheets;
  Places map zoom capped at 19 so tiles load; no off-palette colours.
- **Open:** on the F34, tapping "Set reminders" or a chip that sends straight away (both create real
  medicine alarms, so they were skipped).

## Security pass (2026-12-04, PR #50)

From the 2026-12-04 security review of `agentos-android`.
- [x] **Critical:** the 11 debug-build receivers were exported with no permission, so any app could
  send real SMS/calls through hooks that approve the confirm gate themselves, or drive device-owner
  actions. They now require `android.permission.DUMP` (the adb shell has it). The real-side-effect
  test number moved to `local.properties` (`AUDIT_TEST_PHONE_NUMBER` → `BuildConfig`); tests use
  the dummy `9876501234`.
- [x] **High:** missed-call auto-text is off by default with a switch in Your profile; when on, Indian
  mobiles only, once per number, ≤ 3 a day (pure `decide()`, `MissedCallAutoResponderTest`).
- [x] **Medium:** `allowBackup=false` plus backup/data-extraction rules excluding everything.
  Numverify (plain HTTP only on its free tier) removed with `network_security_config.xml`;
  `caller_id_lookup` is on-device.
- **Open:**
  - A broadcast from a separate third-party app hasn't been tried (only the adb path was checked).
  - The Profile switch hasn't been viewed on the phone.
  - The old test number is still in git history.
  - `assembleRelease` fails lint: `InvalidFragmentVersionForActivityResult` in `MainActivity.kt`.
  - Low findings: API keys compiled into the APK, the debuggable build, CI `permissions:`, pinning
    actions to exact commits.

## Media — play the user's own music (2026-12-04, PR #51)

- [x] **`play_local_music`** (SILENT, on-device; tool 108): plays songs stored on the phone in any
  format Android indexes as music (FLAC, MP3, M4A…).
  - `LocalMusicLibrary` reads MediaStore audio with `IS_MUSIC != 0` (`READ_MEDIA_AUDIO`, granted
    silently as Device Owner).
  - `LocalMusicMatcher` ranks exact title > title prefix > title contains > artist/album > all
    words; ignores case, punctuation and file extensions; `cleanTitle` strips download-site
    watermarks ("Oru Kana :: isaiwave.com" → "Oru Kana").
  - `LocalMusicPlayer` queues the matches, then the rest of the library, through
    `JamendoPlaybackService` (now takes a `content://` playlist, reports track changes, skip-to-next).
  - Routing: "play my songs" / "shuffle my music" / "play songs on my phone" → whole library
    shuffled; "play X from my phone/songs/music" → `{query}`. A bare "play X" stays on
    `play_archive_media`, whose free-text path now tries a local song before Jamendo.
  - Verified on the F34: "play Oru Kana from my phone" → `c2.sec.flac.decoder`, MediaSession
    PLAYING, 15 more queued.
- **Open:** the title clean-up hasn't been seen on the phone (unit-tested only).
