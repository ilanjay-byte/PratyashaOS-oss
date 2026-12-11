# AgentOS — Distribution-Path Decoupling: Plan (response to the brief)

This responds to `AgentOS_ClaudeCode_Brief_DistributionPath.md` item by item. Item 1
(code audit) is done — findings below are from reading the actual code, not
re-deriving the paper's design principles. Items 2–4 are designs/scopes only, per
the brief's explicit "design, don't build" instruction. Item 5 is folded into the
verdict below.

## Bottom-line answer to the pending question

> **Does the planner need the silent grants, or is that only the kiosk path?**

**No, the planner does not need silent grants — confirmed by code, not just by
design-principle reasoning.** `ToolRegistry`, `ToolSpec`, `RuleBasedSafetyEvaluator`,
and `TaskGraphExecution` never read Device-Owner state, and the actual runtime
permission check (`PermissionGate`/`executeGuarded`) already treats "not yet
granted" as a normal, typed outcome rather than an assumed-impossible state.

But the original answer needs one correction before it goes back to the LinkedIn
thread or the paper record: **this is a true architectural claim, not yet a
demonstrated end-to-end one.** There is a real, narrower gap found in the audit —
described in Finding 3 below — that has to be closed before "the planner doesn't
need silent grants" is something a reviewer can watch work outside kiosk mode, not
just read as a design argument.

## 1. Code audit findings (brief item 1)

**Finding 1 — the safety gate is spec+context, not permission-state.**
`RuleBasedSafetyEvaluator.evaluate()` (`core/.../safety/SafetyEvaluator.kt:31`)
computes an `AuthLevel` from `ToolSpec.authLevel` (a static reversibility × blast
radius × auth-scope classification) escalated by live `AgentContext` (in-vehicle,
pocketed, low battery). It never calls `checkSelfPermission`, never reads
`DevicePolicyManager`, never branches on `AgentDeviceAdminReceiver.isDeviceOwner()`.
`TaskGraphExecution.run()` (`core/.../execution/TaskGraphExecution.kt:56`) calls this
gate before every node dispatch and separately pauses for `AwaitingConfirmation`.
Confirms: the confirm/notify/silent UX gate is completely independent of how (or
whether) the OS-level permission was obtained.

**Finding 2 — the real permission check already assumes "not yet granted" is
normal, not exceptional.** `PermissionGate.missing()` /
`executeGuarded()` (`app/.../native/ToolExecutionSupport.kt:13-66`) is the single
choke point every native executor routes through. It calls
`ContextCompat.checkSelfPermission` fresh at dispatch time — not cached from
provisioning — and if a required permission is missing, returns
`ToolResult(success = false, errorReason = "PERMISSION_DENIED:...")` as a normal
typed outcome, the same shape as any other tool failure. Nothing upstream of this
(`ToolRegistry`, `TaskGraphExecution`) assumes `GRANTED`. This is good, direct
evidence for the paper's claim — the registry/planning layer really is decoupled
from *how* a permission arrived.

**Finding 3 — the real gap: there's only one working permission-*recovery* loop, and
it's not general.** `AgentOSScreen.kt` wires a complete one-time-permission flow for
`RECORD_AUDIO` only: `onMicTap()` checks `checkSelfPermission`, and on denial calls
`micPermissionLauncher.launch(...)` (an `ActivityResultContracts.RequestPermission`
launcher), then proceeds on grant. That pattern is proof the architecture *can* do
the "ask once, then continue" flow the brief asked about. But grepping for where
`PERMISSION_DENIED` (the string `executeGuarded` actually returns) is read anywhere
else in the app or core module turns up **zero other call sites.** Every other
`executeGuarded`-routed tool — contacts, calendar, camera OCR, call/SMS, call log,
Wi-Fi connect, location, etc. — will surface `PERMISSION_DENIED:<perm>` as an opaque
failed-result string with no code path that ever turns it into a permission
request. Outside Device-Owner (where `grantPermissionSilently` pre-empts this
entirely), the *first* invocation of any of those tools without the permission
already held some other way (e.g. granted manually in Settings) fails permanently
in that session — there's no retry-after-prompt.

This is the actual, narrow thing to fix — not a planner/registry coupling to silent
grants (there isn't one), but a **missing generic permission-recovery step between
`TaskGraphExecution`'s `Failed`/`ToolResult` outcome and the UI**, mirrored off the
mic's existing pattern.

**Finding 4 — the silent-grant/kiosk machinery is already isolated and fails safe.**
`DeviceOwnerManager` (`app/.../deviceowner/DeviceOwnerManager.kt`) — the only place
`setPermissionGrantState`, `addPersistentPreferredActivity`, and
`setLockTaskPackages` are called — guards every method with
`AgentDeviceAdminReceiver.isDeviceOwner(context)` and no-ops (log + `false`) off
Device Owner. `MainActivity`'s `startLockTaskOnCurrentInstance()` wraps
`activity.startLockTask()` in a try/catch that logs and returns `false` on failure
rather than crashing (lines 48-63) — i.e., even the kiosk-lock call site itself
degrades gracefully today if the whitelist isn't set. Nothing reads Device-Owner
state from outside the `deviceowner` package. This confirms the *isolation* half of
the paper's characterization is real and already built, independent of the
recovery-flow gap in Finding 3.

**Finding 5 — a terminology precision worth an erratum note, separate from the
gap above.** The brief's §4.2 reference, `confidence(tool, context) ≥ τ(tool)`,
doesn't exist verbatim in code under that name. The only `confidence`-typed gate in
the codebase is `ConfidenceFallbackIntentClassifier`
(`core/.../classify/ConfidenceFallbackIntentClassifier.kt`), which gates *intent
classification* (did the NLU parse resolve to the right domain/tool at all), not
*tool dispatch*. Tool dispatch is gated by the `AuthLevel` enum comparison described
in Finding 1, a different mechanism with no continuous "confidence score" — it's a
five-value ordinal (`SILENT < NOTIFY < CONFIRM < CONFIRM_ONCE < CONFIRM_BIOMETRIC`,
plus `BLOCKED`), not a threshold on a float. Recommend the correction/erratum
explicitly distinguish "classification confidence" from "dispatch auth level" so an
SME reader doesn't reasonably read them as the same mechanism, which is an easy
misread of the paper text as currently summarized in the brief.

## 2. Distribution-mode config design (brief item 2)

Model this as a **runtime-detected state**, not a static hardware fact — this is
the key way it differs from the `device_profile.json` pattern it's asked to mirror.
`DeviceProfileRepository` caches forever because `Build.MODEL` cannot change at
runtime; provisioning mode *can* — Device-Owner can be unprovisioned
(`dpm remove-active-admin`), and a user can switch the default assistant at any
time in Settings. A `ProvisioningModeRepository` should re-check at each cold start
at minimum, not cache indefinitely the way `DeviceProfileRepository.get()` does.

Candidate shape:

```kotlin
enum class ProvisioningMode {
    DEVICE_OWNER_KIOSK,     // verified today: DeviceOwnerManager + MainActivity lock-task
    ASSISTANT_ROLE,         // scoped in §4 below — not yet implemented
    ACCESSIBILITY_SERVICE,  // explicitly future/not-planned — placeholder only, see note
    STANDARD,               // plain installed app, no role — what every non-DO dev
                             // build has actually been running as all along; naming
                             // it is itself part of "make constraints legible"
}

data class ProvisioningCapabilities(
    val silentGrants: Boolean,
    val launcherTakeover: Boolean,
    val silentKioskLock: Boolean,
)
```

Capability matrix (T/F sourced from what's demonstrated today vs. assumed):

| mode                  | silentGrants | launcherTakeover | silentKioskLock | source |
|---|---|---|---|---|
| `DEVICE_OWNER_KIOSK`   | true  | true  | true  | verified on F34 (`docs/ARCHITECTURE.md` §5) |
| `ASSISTANT_ROLE`       | false | false | false | assumed from AOSP docs — **unverified**, see §4 |
| `ACCESSIBILITY_SERVICE`| false | false | false | assumed — not planned to build, see note below |
| `STANDARD`             | false | false | false | trivially true — no special role at all |

Note on `ACCESSIBILITY_SERVICE`: keep it in the enum as a documented "we considered
and rejected this" marker (per the original LinkedIn critique's own framing — same
API surface as tap-simulation GUI-automation agents), not as a real near-term
target. Don't build an executor path for it in this pass.

Where it plugs in: nothing in the planner needs to consume this per Finding 1-2 —
that's the point being proven. Consumers are UI/UX only: gate kiosk-specific
affordances (e.g. any "exit kiosk" debug entry point) on
`mode == DEVICE_OWNER_KIOSK`, and — this is the piece that actually matters — the
generic permission-recovery flow from Finding 3 should branch on
`capabilities.silentGrants` to decide whether it needs to prompt at all before
first dispatch, vs. trust the silent grant already happened.

## 3. Scan: what actually assumes kiosk containment (brief item 3)

| call site | assumes kiosk? | degrades how, today |
|---|---|---|
| `DeviceOwnerManager.{setSelfAsHomeApp, setLockTaskWhitelisted, grantPermissionSilently}` | reads DO state directly | no-op, logs, returns `false` — already safe |
| `MainActivity.startLockTaskOnCurrentInstance()` | calls `startLockTask()` unconditionally | try/catch logs failure, returns `false` — already safe |
| `AgentOSScreen.onMicTap()` (RECORD_AUDIO) | no — has full request-permission loop | works standalone today, no change needed |
| every other `executeGuarded`-routed executor (contacts, calendar, camera OCR, call/SMS, call log, Wi-Fi connect, location, …) | no code-level assumption, but no recovery either | **permanent** `PERMISSION_DENIED` failure on first miss outside DO — this is Finding 3, the one real gap |
| `IncomingSmsReceiver` / call-state receivers | requires `RECEIVE_SMS`/`READ_PHONE_STATE` held | not a code bug — Android simply never delivers the broadcast without the permission; feature is silently inactive, not crashing |

Net: **zero rewrites needed for kiosk-mechanism isolation** (already correct); **one
gap to build** (generic permission-recovery, Finding 3) before any non-kiosk mode
is usable beyond the mic.

## 4. Scoped Assistant-role experiment (brief item 4)

Minimum viable slice, sized to prove the decoupling claim on hardware, not to ship
a second distribution mode:

1. Add a bare `VoiceInteractionSessionService` + `VoiceInteractionSession` pair
   (manifest `<service>` with `android.voice_interaction` meta-data), pointed at
   the **existing, unmodified** classify-route-execute pipeline
   (`AgentFlowController` → `TaskGraphExecution` → `ToolRegistry`/
   `RuleBasedSafetyEvaluator`). Zero orchestration/registry/safety code changes —
   that's the experiment's actual point, exercising Finding 1's decoupling live
   rather than by inspection alone.
2. User path to install: Settings → Apps → Default apps → Digital assistant app →
   AgentOS. One toggle, no ADB, no factory reset, no ABDMDM channel — matches the
   brief's "same profile as Device-Owner-free" framing.
3. Explicitly out of scope for this first slice: hotword/always-on invocation,
   multi-turn `VoiceInteractionSession` lifecycle beyond one request/response,
   removing or replacing the existing in-app mic-tap entry point (additive, not a
   replacement).
4. Forcing function this experiment creates on purpose: an assistant-role session
   will immediately hit tools needing permissions the mic-only flow never touched
   (contacts, calendar, etc.) — so this experiment is also the natural, minimal
   scope in which to build Finding 3's fix (generalize the mic's
   check→request→proceed pattern), rather than doing all 44 tools' worth of
   recovery wiring speculatively up front.
5. Verify on the real F34, not from AOSP docs alone — Samsung's OEM assistant
   defaults (Bixby/Gemini) may behave differently under One UI 8 than stock AOSP;
   this project's own precedent (`aiDelegateId` — "measured, not assumed") applies
   here too.

Success criterion for calling this experiment done: from a clean, non-Device-Owner
F34 install, set AgentOS as default assistant via Settings, invoke it, and get one
real tool call (e.g. a calendar read) to execute through the unmodified planning
pipeline, including a live one-time permission prompt if not already granted.

## 5. Correction owed to the paper/Zenodo record (brief item 5)

Two separate, honest corrections — not one — should go back to the LinkedIn thread
and be tracked for the pending arXiv/HotMobile text:

1. **Confirmed, upgrade to "verified by code inspection":** capability
   registration and dispatch gating (`ToolRegistry`/`ToolSpec`/
   `RuleBasedSafetyEvaluator`/`TaskGraphExecution`) have no dependency on
   Device-Owner-obtained permissions. This was previously stated from design
   principles only; it now has a citable code audit behind it (this document).
2. **New, must-disclose:** end-to-end operation outside Device-Owner kiosk mode
   has **not** been exercised on real hardware, and a specific gap (Finding 3 —
   permission-recovery is wired for one permission, not generalized) would block
   it today for any tool beyond the mic. The Assistant-role experiment (§4) is the
   pending validation step, not yet attempted — say so plainly, the same way the
   commenter's own framing already called this "the honest next experiment."
3. **Precision fix, not a retraction:** clarify that §4.2's confidence gate and the
   tool-dispatch auth gate are two different mechanisms (Finding 5), so a technical
   reader doesn't conflate a classification-confidence threshold with the
   permission/authorization story this whole thread is about.

## What "addressed" looks like for this pass — status

- ✅ Verified against real code, not design-principle reasoning (item 1 — done, findings above).
- ✅ Distribution-mode config designed, not built (item 2 — schema above, no code changes made).
- ✅ Scan of assumption sites produced as a list, not a rewrite (item 3 — table above).
- ✅ Assistant-role experiment scoped to a minimum slice, not implemented (item 4 — above).
- ✅ Corrections flagged explicitly rather than silently patched (item 5 — above).

**Update — Finding 3's gap is now closed.** The generic permission-recovery flow
was built: `ToolOutcome.NeedsPermission` / `ExecutionOutcome.AwaitingPermission`
generalize the mic's check→request→proceed pattern to every `executeGuarded`-routed
tool, parsed once at the `ToolExecutorAdapter` boundary from the existing
`PERMISSION_DENIED:<perms>` convention — no planner/registry/safety-gate code
touched, confirming Finding 1-2's decoupling in the implementation, not just the
audit. `TaskGraphExecution` re-enters the same node on retry without re-running an
already-answered CONFIRM gate; a denial ends the plan as a normal typed failure,
deliberately not an app-driven re-prompt loop. Covered by new unit tests in
`TaskGraphExecutionTest` and `AgentFlowControllerTest`; `:core:test`,
`:app:testDebugUnitTest`, and `:app:compileDebugKotlin` all pass.

No `ProvisioningMode` enum and no `VoiceInteractionService` registration exist in
the codebase yet — item 2's config design and item 4's experiment scaffold are
still just designed/scoped, not built. The Assistant-role experiment (§4) is the
natural next step now that it won't immediately hit the permission-recovery gap it
would otherwise have forced.

---

🤖 Generated with [Claude Code](https://claude.com/claude-code)
