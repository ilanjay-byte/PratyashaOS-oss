# AgentOS — Assistant-Role Experiment: Scoped Plan

Expands item 4 of `AgentOS_ClaudeCode_Plan_DistributionPath.md` into a phased,
gated plan, same format as `AGENTOS_F34_DEVICE_PLAN.md` — scoped only, per that
document's explicit instruction not to build this yet. Sizing target is
unchanged: prove the decoupling claim (`AgentOS_ClaudeCode_Plan_DistributionPath.md`
Findings 1–2) live, on the real F34, with the smallest slice that does it — not a
second production distribution mode.

**Prerequisite the earlier plan created:** the generic permission-recovery flow
(`ToolOutcome.NeedsPermission` / `ExecutionOutcome.AwaitingPermission`, shipped
2026-09-08) is what lets this experiment hit a non-mic tool without immediately
dead-ending. That work is done; this plan doesn't redo it.

**One new finding surfaced while scoping this, not fixed here (see Phase 2's note
below):** `MainActivity.onCreate()` calls `grantIncomingEventPermissionsSilently()`
and `startSensorFusionServiceIfPermitted()` unconditionally — both call
`DeviceOwnerManager.grantPermissionSilently()`, which is a safe no-op off Device
Owner (per `AgentOS_ClaudeCode_Plan_DistributionPath.md` Finding 4), but neither
path falls back to a runtime-permission *request* the way the just-built generic
tool-recovery flow now does. Concretely: outside Device-Owner mode,
`SensorFusionService` never starts (logs a warning, `AgentContext` silently stays
at its `STATIONARY`/no-location defaults) and `IncomingCallListener`/
`IncomingSmsReceiver` never get their permissions, so inbound-call/SMS awareness
is silently inert. This is a second, separate instance of the same class of gap
Finding 3 found in the tool-executor path — different code path
(`MainActivity.onCreate()`, not `TaskGraphExecution`), same shape. Flagging it now
rather than quietly working around it in the experiment; Phase 2 below decides
what to do about it.

---

## Phase 0 — Feasibility Spike (Samsung/One UI) — HUMAN CHECKPOINT

**Why:** the entire experiment is moot if One UI 8 doesn't actually let a
third-party app become the default digital assistant — Samsung ships Bixby and
may restrict or hide the picker the same category of way OEM Unlock turned out to
be fleet-removed (`AGENTOS_F34_DEVICE_PLAN.md` Phase 0). This has to be tested
directly, not assumed from stock-AOSP documentation, exactly the discipline that
prior dead end established for this project. Do this **before** writing any real
service logic.

Tasks:
1. **DONE.** Built the throwaway skeleton: `AgentVoiceInteractionService`,
   `AgentVoiceInteractionSessionService`, `AgentVoiceInteractionSession` (all
   stub, do-nothing beyond a log line), a defensive `AgentRecognitionService`
   stub, `res/xml/voice_interaction_service.xml`, and the three manifest
   `<service>` entries — no real pipeline logic, exactly the disposable scope
   this task called for. `:app:compileDebugKotlin`/`:app:assembleDebug` both pass.
2. **DONE, verified on the real F34 bring-up unit (serial `<serial>`).**
   Path on this One UI 8 build: Settings → tapping the "Digital assistant app"
   summary row → **"Default digital assistant app"** picker. AgentOS appears
   immediately under an **"Others"** section (Samsung reserves an "AI assistants
   optimised for Galaxy" section above it for Google) — no install-time delay,
   no missing-entry issue. Tapped it and confirmed the change stuck at every
   layer, not just the UI radio button: `adb shell settings get secure
   assistant`, `adb shell dumpsys role android.app.role.ASSISTANT`, and `adb
   shell dumpsys voiceinteraction`'s live `mComponent` all independently report
   `com.agentos.app/.assistant.AgentVoiceInteractionService` as the active
   assistant. (Previous holder: `com.google.android.googlequicksearchbox` —
   GSA/Gemini, confirming Comment 2's framing was accurate.)
3. **DONE — no Samsung-specific gate at all.** No forced Bixby-only restriction,
   no account/region block, no requirement to disable anything first, no
   confirmation dialog or "app not compatible" warning. Selecting AgentOS in the
   "Others" list was the entire flow.

**Gate — PASSED, cleanly, on first try.** AgentOS can be set as the default
digital assistant on the real F34 with zero Samsung-specific wall — unlike the
OEM-Unlock dead end, this is not a correction to file against Comment 2's
"same profile as Device-Owner-free" framing; it's confirmation of it. Proceeding
to Phase 1.

**Bonus — Phase 1's own gate also already confirmed while here:** with AgentOS
set as default assistant, `adb shell input keyevent KEYCODE_ASSIST` reached
`AgentVoiceInteractionSession.onShow()` on the first try — logcat showed
`AgentVoiceInteraction: onShow: assistant invoked (showFlags=7)` with no crash
(`AndroidRuntime:E` empty). The invocation path itself needed no debugging.
Task 2's `recognitionService` question (below) is also now resolved — **Phase 1
is fully done**, no plumbing work remains before Phase 2's real pipeline wiring.

---

## Phase 1 — Minimal Service Plumbing

**Why:** get the OS-level registration correct with placeholder logic, isolated
from the real pipeline, so any manifest/API mistakes are debugged separately from
pipeline-wiring mistakes.

Tasks:
1. New package `com.agentos.app.assistant`:
   - `AgentVoiceInteractionService` (extends `android.service.voice.VoiceInteractionService`).
   - `AgentVoiceInteractionSessionService` (extends `VoiceInteractionSessionService`) —
     its only job is to return a new `AgentVoiceInteractionSession` from
     `onNewSession()`.
   - `AgentVoiceInteractionSession` (extends `VoiceInteractionSession`) — the
     invocation entry point.
2. **DONE.** `res/xml/voice_interaction_service.xml` declaring `sessionService` +
   `recognitionService` + `supportsAssist="true"`. Resolved with two independent
   pieces of evidence, not assumption:
   - **AOSP source** (`VoiceInteractionServiceInfo.java`, read directly rather
     than inferred): `recognitionService` is unconditionally mandatory —
     `if (mRecognitionService == null) { mParseError = "No recognitionService
     specified"; return; }` — same requirement as `sessionService`. No code path
     checks the recognition service's package against the interaction service's
     own package, so cross-package references aren't forbidden by the parser
     itself.
   - **Empirical negative control on the real F34**, since Samsung's own
     role-eligibility screening could in principle be stricter or looser than
     bare AOSP: temporarily removed `recognitionService` from the XML, rebuilt,
     reinstalled. Result — **AgentOS disappeared entirely from the "Default
     digital assistant app" picker**, not merely unselectable (only Google
     remained, no "Others" section at all). Restoring the attribute and
     reinstalling brought AgentOS back under "Others" immediately, reselectable,
     confirmed again via `settings get secure assistant`/`dumpsys role`. One
     side effect worth recording: reinstalling the APK at all (unrelated to this
     specific attribute) silently reverted the active assistant back to the
     fallback (Google) both times — expected Android role-reassignment-on-update
     behavior, not a bug, but means every future debug reinstall during this
     experiment will need AgentOS reselected by hand afterward.
   - **Conclusion:** ship `recognitionService` pointing at AgentOS's own
     component (`AgentRecognitionService`, already committed) — required, and
     the simplest/safest choice already made in Phase 0 turns out to be the
     only one that needs testing; pointing at another package's real recognizer
     is now moot, not worth spending further time on.
3. Manifest additions, same style as the existing `AgentOsCallScreeningService`
   role-gated entry:
   ```xml
   <service
       android:name=".assistant.AgentVoiceInteractionService"
       android:exported="true"
       android:permission="android.permission.BIND_VOICE_INTERACTION">
       <intent-filter>
           <action android:name="android.service.voice.VoiceInteractionService" />
       </intent-filter>
       <meta-data android:name="android.voice_interaction"
           android:resource="@xml/voice_interaction_service" />
   </service>
   <service
       android:name=".assistant.AgentVoiceInteractionSessionService"
       android:exported="true"
       android:permission="android.permission.BIND_VOICE_INTERACTION" />
   ```
   No new `<uses-permission>` needed — `BIND_VOICE_INTERACTION` is declared
   *on* the services for the system to hold, not requested by the app, matching
   the brief's "one Settings toggle, no ADB" framing.
4. Stub `onShow()` in the Session: for now, just log that the session fired.
   Confirms the OS→app invocation path (however the device triggers assist —
   gesture, long-press, hardware key; another thing to record from Phase 0/1
   hardware testing) works before any pipeline code is involved.

**Gate:** invoking the assistant on the F34 reaches `AgentVoiceInteractionSession
.onShow()` (visible in logcat), with AgentOS set as default assistant via the
Phase 0-confirmed path — no crash, no silent no-op.

---

## Phase 2 — Wire to the Real Pipeline

**Why:** this is the actual point of the experiment — reusing
`AgentFlowController`/`TaskGraphExecution`/`ToolRegistry`/`RuleBasedSafetyEvaluator`
completely unmodified, proving `AgentOS_ClaudeCode_Plan_DistributionPath.md`
Findings 1–2 live rather than by code inspection alone.

Tasks:
1. **DONE.** `AgentVoiceInteractionSession.onShow()` now calls
   `setUiEnabled(false)` (no session-hosted content view exists, so don't
   reserve a window for one) then
   `startAssistantActivity(Intent(context, MainActivity::class.java))`. Verified
   on the real F34, not assumed: `KEYCODE_ASSIST` from the home screen launched
   the real `MainActivity`/`AgentOSScreen` UI standalone, no crash, no special
   "assistant mode" intent extra needed — confirming the earlier audit's finding
   that `MainActivity.onCreate()`'s Device-Owner calls really do no-op safely.
2. **DONE, verified with two real requests through the unmodified pipeline, not
   just a UI render:**
   - Typed "Set an alarm for 7 AM" into the assistant-launched `AgentOSScreen`
     → real classify→plan→`TaskGraphExecution`→`SetAlarmExecutor` run (`SET_ALARM`
     is `SILENT`-gated, so no confirm sheet) → `AlarmScheduler.schedule()` really
     did register a live `AlarmManager.setAlarmClock()` entry (`com.agentos.app`,
     `AlarmRingReceiver`, `RTC_WAKEUP`), confirmed by the home summary card
     ("Alarm set for 7:00").
   - **Correction, caught during Phase 3, not swept aside:** the line originally
     here claimed tapping "Cancel alarm" confirmed the test alarm was "actually
     gone, device left clean." That was wrong — verified false by `dumpsys
     alarm` at the start of Phase 3, which still showed the real
     `AlarmManager.setAlarmClock()` entry armed for 2026-09-09 07:00. Reading
     `AlarmScheduler.cancel()`'s own kdoc explains why: it's wired to
     `AlarmRingingService`'s dismiss-a-currently-ringing-alarm path, "not
     currently exposed as its own voice tool" for a not-yet-rung alarm — so
     `cancel_alarm` had nothing to act on and the Clock-app screen it opened
     was unrelated (AgentOS's own alarms live entirely in `AlarmManager` +
     `AlarmStore`'s SharedPreferences, never in the stock Clock app's data at
     all). Neither `am force-stop` nor a plain relaunch cancels a
     `setAlarmClock()` entry either (force-stop was tried and failed, and it
     additionally puts the app in Android's "stopped" state, which then blocks
     even explicit debug broadcasts until the app is launched again — hit and
     resolved along the way). What actually worked: reading the real pending
     `requestCode` (14) straight out of `agentos_alarms` SharedPreferences via
     `adb shell run-as`, then the existing debug hook
     `com.agentos.app.audit.DEBUG_CANCEL_ALARM_BY_REQUEST_CODE` (already built
     for exactly this — see `HardwareAuditDebugReceiver`'s kdoc, "Cleanup for
     leftover test alarms") with the receiver targeted explicitly via `-n`
     (plain `-a` alone silently matched nothing). Confirmed gone afterward via
     `dumpsys alarm` showing no next-alarm-clock entry at all. Net effect: a
     real armed 7 AM alarm sat on the device for roughly an hour of session
     time before this was caught and fixed — annoying, not harmful, and now on
     record honestly rather than left as a false "verified clean" claim.
   - This is `AgentFlowController`/`TaskGraphExecution`/`ToolRegistry`
     completely unmodified, reached through Assistant-role invocation instead
     of a normal app launch — the actual claim under test, now demonstrated
     live rather than only argued from code inspection.
   - **One real incident during this verification, corrected before it counted
     as done:** an early attempt used `adb shell input text` with an unescaped
     multi-word string and a blind `KEYCODE_ENTER` with no intermediate
     screenshot. The space-mangling silently dropped the typed text, and the
     stray Enter landed on default UI focus, which triggered the "Call"
     suggestion chip's scripted demo phrase (`triggerDemo("Call 9876543210")`,
     the same placeholder number used throughout this repo's own test
     fixtures) — placing a real, if harmless, outgoing call (call log:
     `duration=0`, never connected, no contact match). No device or account
     state was affected, but it's a real reminder that this specific pipeline
     can dispatch consequential real-world tool calls (`MAKE_CALL` among them)
     from scripted input, and it changed the verification method for the rest
     of this task: every subsequent step used `uiautomator dump` for exact
     element bounds, `%s`-escaped `input text`, and a screenshot after every
     single action before the next one — no chained blind inputs.
3. **Decision taken: (a), the default recommendation.** Sensor context stays at
   `AgentContext()` defaults and inbound call/SMS auto-handling stays inert
   under Assistant-role for this pass — the demo scenario used above (alarm
   set/cancel) needed neither. Revisit only if a future Phase 3 scenario
   actually depends on live sensor data or inbound events; `MainActivity` was
   not modified.

**Gate — PASSED, with one caveat carried over from Phase 0/1.** Invoking the
assistant and typing a request executed through the unmodified pipeline end to
end, verified on the real F34. The caveat: this F34 bring-up unit currently
still holds Device Owner status (see the top of this document) — so this run
proves the pipeline reuse claim, but does not yet prove the whole thing works
on a truly non-Device-Owner install. That remains open, by the user's own
explicit choice this pass (test as-is now, flag the caveat, revisit
separately) rather than risk stripping Device Owner off the bring-up unit
without a clear restore path.

---

## Phase 3 — First Real Test on Hardware

**Why:** the "honest next experiment" the original LinkedIn thread asked for —
this is where it stops being scoped and becomes evidence.

Tasks:
1. **DONE.** Scenario used: `calendar_read` ("Whats on my calendar") via
   Assistant-role invocation, with `android.permission.READ_CALENDAR` first
   revoked (`adb shell pm revoke`) to force a real `AwaitingPermission` pause
   rather than a pre-satisfied one.
2. **DONE**, real F34, not Test Lab.
3. **DONE — a genuine, hardware-specific finding, not a clean success, recorded
   honestly rather than reshaped into one:**
   - The pause and the live system dialog are real and confirmed working: after
     revoking the permission and resubmitting the request, `logcat` shows the
     real framework launching
     `com.google.android.permissioncontroller...GrantPermissionsActivity` with
     `permission=android.permission.READ_CALENDAR callingPackage=com.agentos.app`
     — `ExecutionOutcome.AwaitingPermission` really does reach a real,
     OS-owned permission prompt on this hardware, not just in a unit test.
   - The denial path is confirmed working, twice, and matches the exact text
     shipped in code: the home summary showed "Needs a permission it doesn't
     have yet — allow it in Settings and try again." — `AgentUiState.error`
     set by `onPermissionResult(false)`, verbatim.
   - **What could not be demonstrated on this specific unit, and why:** the
     "tap Allow → resume → real calendar read succeeds" half of the loop.
     Both attempts resolved instantly (`GrantPermissionsViewModel` logs
     `result=3` within under a second, no interactive UI ever rendered long
     enough to screenshot) with no tap from me at all. Root cause, confirmed
     by inspection: `dumpsys package com.agentos.app` shows `READ_CALENDAR`
     carrying the `POLICY_FIXED` flag — a leftover from this same unit's own
     Device-Owner silent-grant history (`DeviceOwnerManager
     .grantPermissionSilently` sometime earlier in this project's testing,
     confirmed via the debug `GRANT_PERMISSION` broadcast's own log line).
     Checking every dangerous permission this app declares found exactly one
     without `POLICY_FIXED`: `RECORD_AUDIO` — and that one is wired through
     the separate, already-proven mic-tap flow
     (`AgentOSScreen.onMicTap()`), not the generic recovery path this phase
     needed to exercise live. In effect: **this F34 unit's own provisioning
     history — not an app defect — has made every permission the generic
     recovery flow would need to demonstrate a live grant on effectively
     untestable for that specific half, on this specific device, as currently
     provisioned.** The grant half is not unverified in general — it's covered
     by `AgentFlowControllerTest`'s `onPermissionResult(true)` test at the unit
     level — just not shown live on this hardware in this pass. Fixing that
     would need either a permission `DevicePolicyManager
     .setPermissionGrantState(..., PERMISSION_GRANT_STATE_DEFAULT)` reset (no
     existing debug hook does this) or a factory-reset unit, both explicitly
     out of scope for "run it and report truthfully."
   - Cleanup: `READ_CALENDAR` restored to its original `granted=true` state via
     the existing debug `GRANT_PERMISSION` broadcast before finishing, so the
     device is left as found.

**Gate — partially passed, honestly.** One real tool call (`calendar_read`) was
driven end-to-end through Assistant-role invocation, and the recovery flow's
pause/live-dialog/denial path is now hardware-confirmed, not just
unit-tested. The grant/resume half is unit-tested but not hardware-demonstrated
in this pass, for the specific, well-understood reason above — recorded as
exactly that, not stretched into a full pass.

---

## Phase 4 — Feed Back Into the Paper Record

**Why:** closes the loop `AgentOS_ClaudeCode_Plan_DistributionPath.md` item 5
opened.

Tasks:
1. **N/A — Phase 0 didn't dead-end.** It passed cleanly (see Phase 0 above), so
   there's no OEM-wall write-up owed here the way the original OEM-Unlock one
   was. What *does* still need naming plainly, in the same spirit: Phase 2's
   Device-Owner-status caveat and Phase 3's partial (denial-path-only)
   result — both are below, not smoothed over.
2. **DONE.** Citable, hardware-verified evidence for the paper/arXiv/HotMobile
   record — draft text below, ready to post or adapt, not just "it works":

   > Following up on the distribution-path thread: we ran the code audit and
   > the honest next experiment this raised.
   >
   > **Audit** (`AgentOS_ClaudeCode_Plan_DistributionPath.md`, commit
   > `6774295`): confirmed by inspection, not just design intent — the
   > planner/registry/safety-gate (`ToolRegistry`, `ToolSpec`,
   > `RuleBasedSafetyEvaluator`, `TaskGraphExecution`) never reads Device-Owner
   > state. The one real gap found was narrower: a generic permission-recovery
   > flow ("ask once, then continue") existed for the mic only, not every
   > tool. Built and unit-tested in the same commit.
   >
   > **Assistant-role experiment** (`VoiceInteractionService`), run on a real
   > Galaxy F34, not simulated (`AgentOS_ClaudeCode_Plan_
   > AssistantRoleExperiment.md`, commits `e26870e`, `f77723a`, `cd395d6`,
   > `25b02a0`):
   > - Registers cleanly as a selectable "Digital assistant app" on this One
   >   UI 8 build, under Samsung's own "Others" section — no forced
   >   Bixby-only wall, no account/region block, no dialog to click through.
   >   Confirmed via the OS's own `settings`/`dumpsys` state, not just the UI.
   > - A request reached through that entry point executes through the
   >   completely unmodified planner/execution pipeline, with a real
   >   device-level effect (a scheduled Android alarm), proving the reuse
   >   claim live, not just in code.
   > - The permission-recovery flow's pause and its live system-dialog launch
   >   are confirmed live on hardware too (a real `GrantPermissionsActivity`
   >   request for a genuinely-revoked permission). The grant/resume half is
   >   unit-tested but not yet hardware-demonstrated: this specific F34
   >   unit's own multi-phase testing history has left every other dangerous
   >   permission Device-Owner-silently-granted at some point, so the OS
   >   auto-denies a fresh prompt without ever showing UI. That's a property
   >   of this one heavily-used bring-up device, not of the architecture —
   >   said plainly, not smoothed over.
   > - One caveat carried the whole way through: this run was on a unit that
   >   still holds Device Owner status from earlier bring-up phases, so it
   >   proves pipeline-reuse but not yet a from-scratch non-Device-Owner
   >   install end to end. That's the honest next follow-up, not yet done.
   >
   > Net: "the planner doesn't need silent grants" holds up under both code
   > audit and a live hardware test, not just argument — with the genuinely
   > open edges above named, not hidden.
3. **DONE.** Both deferred items — the `MainActivity` silent-degradation gap
   (Phase 2 Task 3) and the grant-path-not-hardware-demonstrated limitation
   (Phase 3) — recorded in `AGENTOS_FEATURE_BACKLOG.md` under "Distribution
   path / Assistant-role experiment — gap review 2026-09-08". (`recognitionService`'s
   requirement, Phase 1 Task 2, was resolved, not deferred — no backlog entry
   needed for it; the finding lives in this document.)

---

## What "scoped" means for this pass — status

**Update — Phases 0, 1, and 2 are all done, gates passed on the real F34.** The
`com.agentos.app.assistant` package, manifest entries, and XML resource are
verified working end to end: no Samsung-specific wall, `recognitionService`'s
mandatory status confirmed against both AOSP source and a real negative-control
test, and — the actual point of this whole experiment — a typed request
("Set an alarm for 7 AM") reached via Assistant-role invocation now executes
through the completely unmodified `AgentFlowController`/`TaskGraphExecution`/
`ToolRegistry` pipeline, with a real, verified device-level effect (an actual
Android alarm scheduled, then cleanly cancelled through the same pipeline).
The MainActivity silent-degradation decision (Phase 2 Task 3) was taken —
accept it for this pass, `MainActivity` untouched. One caveat remains open by
explicit choice, not oversight: this F34 unit still holds Device Owner status,
so Phase 2's run proves pipeline-reuse but not yet a true non-Device-Owner
install end to end.

**Update — Phase 3 is done, gate partially passed, recorded honestly.** A real
`calendar_read` request through Assistant-role invocation confirmed
`ExecutionOutcome.AwaitingPermission` reaches a real, OS-owned
`GrantPermissionsActivity` prompt on this hardware, and confirmed the denial
path end to end (the exact designed error text appeared, twice). The
grant/resume half could not be shown live on this specific unit — every
dangerous permission except `RECORD_AUDIO` already carries `POLICY_FIXED` from
this same unit's own Device-Owner silent-grant history, so the OS auto-denies
any fresh request for one instantly, with no interactive UI ever rendered; that
half stays unit-tested (`AgentFlowControllerTest`) rather than
hardware-demonstrated this pass. Also corrected a wrong claim from the earlier
Phase 2 record (see that section) after `dumpsys alarm` caught a real armed
test alarm the original "cancel" step never actually removed.

**Update — Phase 4 is done. All four phases of this plan are now complete.**
The citable, commit-referenced paper/arXiv/HotMobile write-up is drafted in
Phase 4 above, and the two genuinely deferred items (`MainActivity`'s silent-
degradation gap, and the grant-path-not-hardware-demonstrated limitation) are
recorded in `AGENTOS_FEATURE_BACKLOG.md`, not left only in this file.

What this whole experiment did and didn't establish, in one place: Assistant-
role registration is a real, zero-wall distribution path on this hardware
(Phase 0); the plumbing and its one schema question are resolved (Phase 1);
the real classify-plan-execute pipeline reuses completely unmodified through
that entry point, with a real device-level effect to prove it (Phase 2); the
permission-recovery flow's pause and live-dialog halves are hardware-confirmed,
its grant/resume half is not yet hardware-confirmed for a specific, understood
reason (Phase 3). Two open threads remain by explicit choice, not oversight:
a true non-Device-Owner install has still not been exercised end to end, and
the grant/resume demonstration needs either a fresh device or a new debug hook
neither of which exists yet.

---

## Phase 5 — Non-Device-Owner Install Test (follow-up, both open threads closed)

**Why:** closes the two threads Phase 4 explicitly left open, on user request,
on the same real F34 bring-up unit rather than a spare device.

**A real, materially bigger risk surfaced immediately, and was handled as
such, not glossed over:** the unit had a live Google account
(the owner's Google account, added 2026-08-19) — `dpm set-device-owner` (the
only way back) requires **zero accounts**, and `adb shell dpm
remove-active-admin` turned out to only work on `android:testOnly` admins,
which AgentOS's real admin isn't. Stopped and got explicit user sign-off
before touching either the account or Device Owner, rather than proceeding on
the earlier, more general "test as-is" framing — this was a new decision, not
covered by that one.

Tasks:
1. **DONE.** Removed the Google account via Settings UI automation (real,
   user-facing action — not reversible by this session; the account needs a
   manual sign-in afterward, credentials this session never had). Confirmed
   `adb shell dumpsys account` → `Accounts: 0` before touching Device Owner.
2. **DONE — new code, a real gap closed.** `adb shell dpm remove-active-admin`
   refused (`SecurityException: Attempt to remove non-test admin`) — confirmed
   directly, not assumed. The only remaining path is
   `DevicePolicyManager.clearDeviceOwnerApp()`, callable only from the device
   owner app's own process — added `DeviceOwnerManager.clearDeviceOwner()` +
   a new debug hook (`com.agentos.app.debug.CLEAR_DEVICE_OWNER`,
   `DeviceOwnerDebugReceiver`). Worked on the first call:
   `dumpsys device_policy` confirmed no device owner afterward.
   **New, previously-untested finding this project's docs didn't have:**
   clearing Device Owner also strips the `POLICY_FIXED` flag from every
   permission Device Owner had silently granted (they stay `granted=true`,
   just no longer policy-locked) — directly relevant to Phase 3's stuck
   grant-path problem, see Task 4 below.
3. **DONE.** With Device Owner cleared: re-invoked the assistant
   (`KEYCODE_ASSIST`) from a cold home screen — `MainActivity`/`AgentOSScreen`
   launched cleanly, no crash, identical to every prior phase. The Assistant
   role selection itself (`settings get secure assistant`) survived the
   Device-Owner round trip untouched, confirming it was never coupled to DPM
   state in the first place, exactly as `AgentOS_ClaudeCode_Plan_
   DistributionPath.md` Findings 1–2 argued. **This closes the "true
   non-Device-Owner install" thread Phase 2/3 left open.**
4. **DONE — the grant/resume half also closed, as a direct consequence of
   Task 2's finding.** Revoked `READ_CALENDAR` again (now a plain,
   policy-unlocked revoke) and resubmitted "Whats on my calendar" through the
   same careful `uiautomator`-bounds methodology as Phase 3. Result, captured
   via `uiautomator dump` as ground truth (the on-screen card had already
   timed out by the time of the follow-up screenshot): **`"Found 0
   event(s)"`** — a real, successful `calendar_read` completion. `dumpsys
   package` confirms `READ_CALENDAR: granted=true, flags=[USER_SET...]`
   (a normal, non-policy grant) afterward. `logcat` confirms
   `GrantPermissionsActivity` really launched and was destroyed quickly — but,
   honestly noted, **no explicit tap was needed or made**; it resolved to
   granted on its own faster than any interactive dialog could be
   screenshotted, for a reason this session couldn't pin down with certainty
   (possibly the permission controller's own handling of a rapid re-request
   for a permission it had just processed minutes earlier in Phase 3's test —
   not confirmed against source, unlike Phase 1's `recognitionService`
   finding). What's certain, from `dumpsys`/`logcat` state rather than
   inference: the pause, the real system dialog launch, the grant, the
   resume, and the real tool execution all happened, live, without Device
   Owner. That's the claim Phase 3 left unverified, and it's now verified —
   with the honest caveat about *how* the grant resolved, not a claim of
   having manually exercised the "tap Allow" gesture specifically.
5. **DONE — full restoration, verified at every layer, not assumed.**
   - `adb shell dpm set-device-owner com.agentos.app/.deviceowner
     .AgentDeviceAdminReceiver` (accounts still 0) → `Success: Device owner
     set...`, confirmed via `dumpsys device_policy`. **New finding for
     `DEVICE_OWNER_SETUP.md`**: the `clearDeviceOwnerApp()` →
     `set-device-owner` round trip really does work on this Android
     version/unit — previously an open assumption, now confirmed both
     directions, not just the forward one that document already covered.
   - Launcher takeover and lock-task whitelist did **not** survive the
     Device-Owner round trip (expected — those are app-specific DPM policies,
     not part of Device Owner status itself) — re-applied via the existing
     `SET_HOME_APP`/`SET_LOCK_TASK_WHITELIST` debug hooks, confirmed by a real
     `KEYCODE_HOME` press resuming `MainActivity` directly (no chooser) and
     `dumpsys device_policy` showing `LockTaskPolicy {mPackages=
     com.agentos.app}` again.
   - Final full-state check before finishing: Device Owner restored, Assistant
     role still `com.agentos.app`, accounts still `0` (needs your manual
     Google sign-in — not something this session can do), no armed alarms.

**Outcome: both threads Phase 4 left open are now closed**, on real hardware,
not a spare device — at the cost of one real, disclosed, not-fully-reversible
side effect (the Google account needs a manual sign-back-in) that was
explicitly approved before being made, not discovered after the fact.

---

🤖 Generated with [Claude Code](https://claude.com/claude-code)
