# AgentOS — Proactive Layer Implementation Plan

**Goal:** Implement the SUGGEST-first proactive/prescriptive backlog
(`AGENTOS_PROACTIVE_BACKLOG.md` — reconstructed 2026-09-12 from this plan's own content; see
that file's own provenance note, no earlier version of it was ever found in this repo) on top of
the existing six-layer architecture, without weakening any locked principle — fail-closed,
on-device reasoning, uniform classify→route→execute pipeline. Every feature in this plan
proposes; none of them execute without a tap.

**Not in scope:** Tier 3 backlog items (travel routing, leave-now alerts, service-provider
discount recommendation) — all three are blocked on the External API Connector Layer, which is
master-roadmap Phase 2 (the 16-week prototype), not something to half-build here. Phase 3 below
exists only to record that dependency, not to start work against it.

**In scope:** the two foundational primitives every other item depends on, plus every Tier 1
and Tier 2 backlog item.

Each phase has a **gate**, same discipline as `AGENTOS_F34_DEVICE_PLAN.md`: don't start the next
phase until the current gate passes on real F34 hardware, not just compiling clean. Phases
touching new data categories or real health/financial stakes are marked `HUMAN CHECKPOINT` —
stop and get Ilan's sign-off before proceeding past that gate.

---

## Phase 0 — Foundational Primitives — HUMAN CHECKPOINT

**Why:** six of the ten backlog items depend on infrastructure that doesn't exist today — every
TaskGraph currently runs synchronously in response to an utterance. Building the deferred-action
primitive and the SUGGEST tier once, as shared infra, avoids five separate ad hoc scheduling
hacks across Phase 1/2.

Tasks:
1. **`ScheduledIntent` schema + Room DAO** — new Context DB Tier-2 table: `id`, serialized
   `TaskGraph`/`ToolCall` payload, `triggerType` (`TIME` | `GEOFENCE` | `CONTEXT_STATE`),
   trigger params, `createdAt`, `status` (`PENDING`/`FIRED`/`CANCELLED`/`EXPIRED`).
2. **Scheduler** — a `WorkManager` periodic worker sweeps due `TIME`-trigger intents;
   `AlarmManager.setExactAndAllowWhileIdle` for intents needing precise firing. Re-enters the
   pipeline through the already-existing `AgentFlowController.submitDirectAction` (built for the
   Aug-21 reminders dashboard) — do not build a second entry point.
3. **Reboot survival** — verify `ScheduledIntent` rows and their registered alarms survive a
   reboot without re-provisioning, using the same verification discipline Phase 1 of the F34
   bring-up applied to Device Owner status (don't just assume Room persistence is enough — check
   `AlarmManager` re-registration on `BOOT_COMPLETED` actually fires).
4. **SUGGEST tier** — add to `SafetyEvaluator`'s tier enum alongside SILENT/NOTIFY/CONFIRM/
   CONFIRM_BIOMETRIC/BLOCK. Renders a dismissible/approvable card; never auto-executes; expires
   after a configurable TTL (default 24h) if untouched; supports batch-approve for multi-item
   proposals (e.g. Phase 1's day-plan reminders).
5. **`SuggestionPreferences`** — per-category mute/frequency store, `SharedPreferences`-backed
   (same pattern as the existing `DismissedReminders` store). One category per Phase 1/2 feature
   below. Ships in this phase, not bolted on after the first user complaint.

   **Real gap found and closed 2026-09-18, applies to every capability in this plan:** auditing
   the backlog for whether proactive recommendations actually maintain user-preference context
   found that only the "mute" half of "mute/frequency" ever shipped, and that `mute`/`unmute` were
   only ever called from `ProactiveLayerDebugReceiver` — no real production path (UI or voice)
   let an actual user express "stop suggesting this," and repeatedly dismissing the same
   category's card taught the app nothing; it kept proposing exactly as eagerly as it had the
   first time. Fixed at the one shared choke point every capability already goes through
   (`ScheduledIntentScheduler.dismiss`/`approve`, not per-feature): `SuggestionPreferences` now
   tracks a per-category consecutive-dismissal streak (`recordDismissal`) and auto-mutes once it
   reaches `AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS` (3, a reasoned first draft, not yet
   empirically calibrated — same honesty standard `OCR_CONFIDENCE_THRESHOLD` holds itself to); an
   approval resets the streak (`resetDismissStreak`), since an approved suggestion means the
   category is still wanted. Because every current capability (day-ahead prompting, parking-spot
   memory, contact-context briefing, subscription watch, medicine schedule, workout
   recommendation, travel routing/leave-now alerts, frequent destination routing) already
   dismisses/approves through this one shared method, all of them inherit this for free — no
   per-feature change needed, the same centralization discipline the mute *check* itself already
   used.

   **Real-hardware-verified 2026-09-18, both ways this plan's own discipline asks for.**
   Debug harness first: the new `TEST_AUTO_MUTE` action (`ProactiveLayerDebugReceiver`) drove
   three synthetic dismissals against a real device's `SharedPreferences` and confirmed
   `muted=true` after the third. Then the real production entry point: three genuine taps of the
   real `Dismiss` icon on a live `SuggestionsSummary` card (driven via `adb shell input tap` at
   coordinates read from a real `uiautomator dump`, not guessed from a screenshot — a first blind
   coordinate guess actually mis-tapped into the OS's own "Software update" screen, caught and
   backed out of before anything installed) — logcat confirmed
   `dismiss: category="debug_test_category" auto-muted after 3 consecutive dismissals` on the
   third tap, and a fourth real `SCHEDULE_TEST` immediately after logged
   `schedule: category="debug_test_category" is muted, not scheduling` (`id=null`) — the real
   proposal was genuinely never created, not just hidden in the UI. Test state cleaned up
   (unmuted, all test rows deleted) afterward.
   **Still open, deliberately not built in this pass:** there is still no real production surface
   for a user to *reverse* an auto-mute (or a manual one) — `unmute` remains debug-only. Recording
   this rather than letting it drop: a real fix needs either a settings surface (this app has none
   today) or a voice command routed through the classifier (e.g. "let me hear parking suggestions
   again"), which touches the classifier/grammar and warrants its own scoped plan, not a
   same-pass addition to infrastructure hardening.

**Gate (HUMAN CHECKPOINT):** a synthetic `ScheduledIntent` (a dummy NOTIFY-tier reminder) survives
creation → app kill → reboot → fires at the correct time → is mutable via
`SuggestionPreferences`. Confirm with Ilan that the SUGGEST-tier UX (card shape, expiry behavior,
batch-approve) matches intent before any real feature builds on top of it — this is the layer
every other phase inherits, cheapest to correct now.

---

## Phase 1 — Tier 1 Features (on-device, no new Android role)

**Why:** five backlog items need zero new permissions and reuse tools already verified on real
F34 hardware — front-load these for fast, low-risk wins before touching health data or external
APIs.

Tasks:
1. **DONE — day-ahead schedule prompting.** Real deviation from the literal plan text, flagged
   in `DayAheadSchedulePrompt`'s own kdoc: uses `AlarmScheduler.allPending()`, not
   `next_alarm_query` — that tool wraps `AlarmManager.getNextAlarmClock()`, the single
   system-wide *next* alarm, which can't answer "does *this* event already have a reminder" for
   more than one event a day. Checked on app open (date-guarded, not scheduled), gap-analysis
   over `calendar_read` + the real per-alarm list.
2. **DONE — parking-spot memory.** Narrower trigger than the plan's literal "moving→stationary":
   only IN_VEHICLE → STATIONARY counts (WALKING → STATIONARY happens every time the user sits
   down), with a 2-minute dwell debounce against a red-light momentarily reading as stationary.
   New `save_parking_spot` tool + `ParkingSpotStore`; a voice "where's my car" retrieval query is
   a deliberate, undone follow-up.
3. **DONE — contact-context briefing.** Hooks `IncomingCallListener`/`IncomingSmsReceiver`, real
   `memory_search` calls filtered by a similarity threshold so a call with nothing relevant on
   record doesn't produce noise.
4. **DONE — subscription watch.** Real-time (on every incoming SMS, not polled) rather than
   periodic — the only thing that can change the answer is a new message existing at all.
   Per-merchant category (`subscription_watch:<sender>`) makes "per-merchant mute" literal, and
   also naturally dedupes: a merchant with any row already (any status) is never re-proposed.
5. **DONE — context-aware alarm messages.** `AlarmScheduler`/`AlarmStore`/`AlarmRingingService`
   extended end to end (message field, real Piper TTS on ring), plus a new classifier rule
   ("...saying ..."/"...with the message ...").

Real gap surfaced building this, not deferred silently: neither task 3 nor 4 names a real
"approve" action anywhere in the plan text — `device_status_query` (SILENT, harmless) is used as
a placeholder payload for both; the actual value of those two cards is informational, plus the
mute the plan does name explicitly. Also surfaced: Phase 0 had deferred the real SUGGEST card UI
to "whenever the first real feature needs it" — that's now built (`SuggestionsSummary`, wired
into the home screen with live Approve/Dismiss), since without it none of these five features
could be verified through the real production entry point at all.

**Gate — passed, on real F34 hardware, both ways the plan asked for (debug-harness, then the real
production entry point):**
- Day-ahead and parking-spot: full loop confirmed live — real proposal → real card rendered on
  the home screen → Approve tapped → real tool executed (`SET_ALARM`/`SAVE_PARKING_SPOT`) →
  confirmed via the result card and, independently, `dumpsys alarm`/the persisted
  `SharedPreferences` file.
- Context-aware alarm messages: confirmed directly in logs —
  `PiperSpeaker: Generated 33024 samples @ 16000Hz for: "This is a test alarm message"` — real
  TTS spoke the exact custom message on ring.
- Contact-context briefing and subscription watch: both run cleanly with no errors on real
  hardware, but produced no card in this pass — honestly, not a code gap: both depend on this
  specific device's real conversation/SMS history containing a genuine match, which this session
  had no way to manufacture. The code path itself is exercised and confirmed error-free.
- `SuggestionPreferences` mutability and no-new-manifest-permission both hold — confirmed in
  Phase 0's own hardware pass, unchanged by anything built here.
- Two bugs found and fixed along the way, both in test tooling, not product code: the debug
  alarm-message test's naive "+N seconds" math could land on an hour:minute whose `:00` second
  had already passed, silently rolling the alarm to *tomorrow* (hit once for real, fixed by
  rounding up to the next minute boundary); and the same `adb shell` quoting footgun
  `AGENTOS_FEATURE_BACKLOG.md` already documents bit again inserting a test calendar event.

---

## Phase 2 — Tier 2 Features (new on-device component) — HUMAN CHECKPOINT

**Why:** both items introduce either a new data source or a new inference step with real
correctness/liability stakes — a different risk class than Phase 1's pure reuse.

**Status: built, compiles clean, logic simulated end-to-end on the JVM — awaiting the HUMAN
CHECKPOINT sign-off below before either feature is hardware-verified or ships past the debug
harness.** Unlike Phase 0/1, this phase's own gate is a *content* review, not a
hardware-verification pass — that review has not happened yet, so nothing here should be read as
"done" the way Phase 0/1's entries are.

Simulated (not real-hardware) verification done this pass, since real Gemma inference needs the
native llama.cpp `.so` this JVM test process doesn't have (see `parsePrescriptionMedications`'s
own kdoc): `PrescriptionParserTest` feeds the parser realistic Gemma-shaped JSON — including both
literal few-shot examples from its own system prompt — and checks parsing/defaulting/clamping;
`SetMedicationScheduleExecutorTest` checks the dose-time table directly;
`MedicationScheduleEntityTest` round-trips the alarm-request-code encoding;
`MedicineScheduleSimulationTest` chains a simulated model response through to the exact SUGGEST
card text and dose-time/expiry math a real approval would produce; `WorkoutRecommendationTest`
checks the sleep-threshold decision. 25 new tests, all passing, on top of the existing 364-test
suite (119 app + 245 core) staying green. This proves the logic is internally consistent — it is
not a substitute for either half of the HUMAN CHECKPOINT below.

Tasks:
1. **BUILT, gate pending — medicine schedule from a photographed prescription.** New
   `PrescriptionParser` (few-shot Gemma extraction, same pattern as `GemmaIntentClassifier`)
   downstream of a new `read_prescription` tool (distinct from `camera_ocr` — same capture
   pipeline, routed to extraction instead of a plain text dump), turning noisy OCR text into
   structured drug/dose/timesPerDay/durationDays. Real deviation from the plan's literal
   wording, flagged: output creates real recurring `AlarmManager` alarms directly
   (`SetMedicationScheduleExecutor`, evenly-spaced fixed dose times per day), not a
   `ScheduledIntent`-backed recurring trigger — Phase 0's `ScheduledIntent` primitive is still
   used for the one-shot SUGGEST *proposal* itself (one card per medication, same
   `ScheduledIntentScheduler.proposeNow` pattern every Phase 1 feature uses), it just isn't the
   thing that fires the daily reminders once approved. A new `MedicationScheduleEntity` row
   tracks every alarm's request code so `DeleteMedicationScheduleExecutor` (the plan's required
   explicit on-device delete control, CONFIRM-gated like `delete_calendar_event`) and a new
   periodic `MedicationScheduleSweep` (piggybacked on the existing 15-minute sweep worker) can
   both cancel them — by explicit user action or automatic expiry once `durationDays` elapses,
   respectively. Debug harness (`TEST_READ_PRESCRIPTION`/`TEST_READ_PRESCRIPTION_LOW_CONFIDENCE`)
   bypasses the real camera and feeds canned OCR-shaped text straight to `PrescriptionParser`.

   **Two real bugs found on real F34 hardware against an actual photographed prescription, both
   fixed:**
   - **Grammar silently unenforced.** `prescription.gbnf`'s `medication` rule split its flat
     sequence across multiple lines with no enclosing parens — llama.cpp's GBNF parser
     (`llama-grammar.cpp`) only treats a newline as insignificant whitespace *inside* a
     parenthesized group, so the bare top-level newline silently truncated the rule and
     corrupted the rest of the parse. `llama_sampler_init_grammar` returned null,
     `llama_jni.cpp`'s own null check fell back to *unconstrained* generation, and Gemma wrapped
     its JSON in a markdown code fence — something the grammar makes structurally impossible
     when actually enforced. Fixed by collapsing the rule to one line, same convention
     `classify.gbnf`'s own `root` rule already uses.
   - **Confident fabrication on unreadable input — the more serious finding.** With the grammar
     fixed, a second real test against the same prescription (openly garbled handwriting) fed
     Gemma real OCR text that was pure noise (`"2 a at potatoe a2e s 244 #2 ... nbs 3 — pe eee
     Basie B= Soe rf ..."`, nothing resembling a drug name anywhere). Gemma did not decline or
     return an empty array — it fabricated two plausible-looking, schema-valid medications
     ("Metformin 500 mg once daily", "Paracetamol 650 mg twice daily") with no basis in the
     source text at all. This is exactly the failure mode this phase's own HUMAN CHECKPOINT
     exists to catch. **Fixed** with a new OCR-confidence gate
     (`MedicineScheduleMemory.OCR_CONFIDENCE_THRESHOLD = 0.55f`,
     `passesOcrConfidenceGate`): `ReadPrescriptionExecutor`'s already-computed Tesseract
     confidence is checked before `PrescriptionParser` is ever invoked — below threshold,
     nothing is proposed (saving the inference cost too) and the result card says so honestly
     ("Couldn't read that clearly enough...") instead of silently succeeding either way. The
     0.55 cutoff is a reasoned first draft, not yet empirically calibrated against a range of
     real photos — still open, see the gate note below.

   Both the grammar fix and the confidence gate are now confirmed on real F34 hardware — a third
   real test against the same photo produced clean, unfenced JSON again (grammar fix holds), and
   the debug harness confirmed both branches: `TEST_READ_PRESCRIPTION_LOW_CONFIDENCE` logs
   `OCR confidence 0.2 below threshold 0.55, not attempting extraction` and proposes nothing;
   `TEST_READ_PRESCRIPTION` still extracts and proposes normally above threshold. What's real
   verification and what's still simulated, kept distinct: the *code paths* (grammar enforcement,
   confidence gate, parsing/scheduling logic) are now hardware-verified; a real *low-confidence*
   photo (as opposed to the debug harness's synthetic 0.2 value) hasn't been tried, and the 0.55
   cutoff itself is still uncalibrated — both remain open per the gate note below.

   **OCR quality improved 2026-09-18, independent of the still-open calibration gap above.**
   `TesseractOcrEngine` (shared by `read_prescription` and the plain `camera_ocr` tool) was
   auditing on the engine's own defaults, not tuned defaults: bundled `eng.traineddata` was the
   `tessdata_fast` variant (~4MB, speed-optimized) rather than the same project's own
   `tessdata_best` (~15MB, accuracy-optimized) release, and no thresholding/binarization method
   was ever explicitly chosen, leaving Tesseract's legacy global Otsu default in place. Swapped
   to `tessdata_best` (OCR here already runs as a background executor, not blocking real-time
   UI, so trading some speed for accuracy is the right call on a medical-dosing feature) and set
   `thresholding_method=2` (Sauvola's local/adaptive binarization, a real Tesseract 5.x engine
   parameter — `ThresholdMethod::Sauvola`, `src/ccmain/thresholder.h` — not custom bitmap code),
   which handles the uneven lighting a phone-camera photo of a page routinely has (a shadow from
   the hand holding it, glare on one corner) far better than a single global threshold across the
   whole image. The underlying engine itself (Tesseract 5.5.1 via `tesseract4android` 4.9.0) was
   already current and not the problem — this was a configuration gap, not an engine-choice one.

   **Real bug found and fixed on real F34 hardware in the same pass**: the asset-refresh logic
   added alongside the model swap (re-copy the bundled `eng.traineddata` to internal storage
   whenever its size changes, not just once — without this, the already-provisioned F34 would
   have silently kept serving the stale cached *fast* model forever) originally used
   `assets.openFd(...).length` to read the bundled size, which threw `FileNotFoundException:
   ...it is probably compressed` — AAPT compresses `.traineddata` like most asset types by
   default, and `openFd()` only works on assets stored uncompressed in the APK. Confirmed via a
   real `ACTION_TEST_CAMERA_OCR` run: first attempt failed exactly this way (`success=false`,
   the exception above); fixed by reading the size via `assets.open(...).available()` instead
   (works regardless of compression); re-tested and confirmed `success=true`, `latencyMs=5758` —
   comparable to the project's prior ~6-8s baseline with the old fast model, so the larger model
   plus Sauvola thresholding didn't meaningfully cost speed. Real accuracy improvement itself is
   not yet measurable without a real prescription photo — that's the same still-open calibration
   gap above, not a new one.

   **Real photo test, 2026-09-18/22 — the calibration gap above is now partially closed, and a
   new, more important finding surfaced.** A real, clearly-printed hospital prescription (real
   patient name, real drug, real dosing instructions) was photographed live through the actual
   `read_prescription` voice/text command and `CameraViewfinderScreen`, not the debug harness's
   canned text. Two real, distinct capture-quality bugs were found and fixed before a usable
   photo was obtained:
   - **`CameraViewfinderSession` never set a flash mode**, silently defaulting to
     `FLASH_MODE_OFF` regardless of ambient light. Fixed: `FLASH_MODE_AUTO` (not forced-on —
     forcing flash this close to a printed page risks a glare hotspot on glossy paper, a
     different failure mode, not strictly better).
   - **A real preview-vs-capture exposure mismatch**, independent of the flash gap: an early
     capture attempt showed a sharp, well-lit, legible document in the live `PreviewView` right
     up to the shutter tap, but the actual saved JPEG (pulled and inspected directly off the
     device, not inferred from the confidence score) came back almost entirely black. This
     contradicts this class's own kdoc assumption that "a live preview naturally shows a
     properly exposed frame before the user ever taps the shutter" — Preview and ImageCapture
     are separate concurrent streams, and convergence on one does not guarantee convergence on
     the other. Not fully root-caused to a single mechanism (a genuinely dim room vs. a
     first-capture 3A-convergence gap on this Exynos camera HAL were both live candidates); the
     `FLASH_MODE_AUTO` fix addresses it pragmatically regardless of exact cause. A **separate,
     transient real camera HAL error** was also observed on one capture attempt (`Camera3-
     OutputStream: A frame is dropped for stream 0, due to buffer error`, `CameraDeviceClient:
     notifyError errorCode=3`, camera state transitioning to `CLOSED`) — the underlying Gradle
     build/OCR pipeline was unaffected by this once a later attempt succeeded, but it's a real,
     observed HAL-level flake on this device worth knowing about, not assumed benign.

   **Once a real, sharp, well-exposed capture was obtained, the full pipeline ran genuinely
   end to end for the first time**: real camera capture -> real Tesseract OCR (recovered the
   large majority of a dense, real, multi-section prescription correctly: diagnosis, vitals,
   the actual medication line, follow-up notes) -> real Gemma extraction -> real SUGGEST cards
   -> real user approval -> a real recurring `AlarmManager` registration (confirmed via
   `dumpsys alarm`, not just the UI's own success message) and a real `MedicationScheduleEntity`
   row (confirmed via direct on-device database inspection). `SetMedicationScheduleExecutor`'s
   real behavior was also confirmed correct while investigating this: it creates one recurring
   alarm per dose-time-per-day (here, one 9am daily alarm for a 1x/day schedule), not one alarm
   per day of the full duration — `durationDays` exists purely for `MedicationScheduleSweep`'s
   later auto-expiry, not for upfront alarm-count multiplication. Not a bug; confirmed by reading
   `SetMedicationScheduleExecutor.kt` directly rather than assumed from the `dumpsys` output.

   **The more important finding: even with OCR confidence past the 0.55 gate, Gemma extraction
   itself fabricated two non-existent medications from the same real photo.** Alongside the one
   real, correct medication (the prescription's actual drug), Gemma also proposed "TB 10mg" (the
   real prescription's own "TB" is the tablet-form abbreviation attached to the real drug's own
   line, not a second medication) and "FHAVAGRS 10MG" (not a real word anywhere on the
   prescription — invented from noise). It also misread the real drug's actual 90-day duration
   as 10 days. This is a materially different failure mode than the one the confidence gate
   already catches (declining on genuinely unreadable OCR) — this is confident fabrication
   *on top of* mostly-correct OCR text, the same class of risk the Phase 2 HUMAN CHECKPOINT was
   introduced to catch for the unreadable case, now shown to also apply to the readable case.
   The two fabricated suggestions were correctly not approved (dismissed, confirmed
   `CANCELLED` in `scheduled_intent` via direct database inspection) and never reached real
   `AlarmManager`/`MedicationScheduleEntity` state; only the one real, approved medication did
   (and was cleanly torn down afterward via the real `delete_medication_schedule` CONFIRM flow,
   independently confirmed via `dumpsys alarm` and the database showing zero remaining rows).
   **Fixed and real-hardware-verified, 2026-09-22, across three escalating real captures of the
   same prescription.** Two layers, since prompt wording alone was already known not to be
   trusted for a model this size (same conclusion this codebase reached for a different
   hallucination — see `AGENTOS_FEATURE_BACKLOG.md`'s camera_ocr/play_media entry):
   - **Prompt fix** (`PrescriptionParser`'s `SYSTEM_PROMPT`): added dosage-FORM abbreviations
     (TB/TAB/CAP/SYP) as an explicit category distinct from frequency abbreviations, an explicit
     "never invent a medication" instruction, and a fourth few-shot example built directly from
     this real prescription's own structure (a dosage-form abbreviation next to the real drug,
     plus hospital/follow-up text to ignore).
   - **Deterministic backstop, the real fix** (`dropFabricatedMedications`/
     `looksLikePhoneNumberOrId` in `PrescriptionParser.kt`, unit-tested in
     `PrescriptionParserTest.kt`): drops any extracted medication whose name has no basis at all
     in the OCR text (case/whitespace-normalized substring check — catches noise-invented names
     like "FHAVAGRS"), and separately drops any medication whose *dose* is a bare 7+-digit run
     with no unit (catches a patient's own printed phone number/ID mislabeled as a dose — a real
     pharmaceutical dose always carries a unit or a dosing pattern, never a bare long digit run).

   **Verification, three real captures of the same real prescription, each an improvement over
   the last:**
   1. *Before the fix* (documented above): 3 medications proposed — 1 correct but wrong duration
      (10 vs. real 90 days), 2 fabricated (TB 10mg, FHAVAGRS 10MG).
   2. *After the prompt fix, before the phone-number filter*: 2 medications — the real drug now
      **correctly** extracted at 90 days (the TB/FHAVAGRS fabrications gone), but a **new**
      fabrication surfaced that the prompt fix alone didn't catch: the patient's own printed name
      and phone number extracted as `{"name": "JAYARAMAN", "dose": "9876501234", ...}` — both
      genuinely present in the OCR text (real patient-identification fields), so the name-only
      substring filter correctly can't distinguish them from real content on its own. This is
      exactly why the dose-shape filter was added, not a failure of the first fix — the first fix
      demonstrably worked for the two failure modes it targeted.
   3. *After the phone-number filter*: **1 medication, fully correct, zero fabrications**: AVAS,
      10mg, 1x/day, 90 days — nothing for either filter to even drop.

   Both real approvals during this verification (attempt 1's original AVAS/10-day approval, and
   attempt 3's correct AVAS/90-day approval) created real `AlarmManager` registrations and real
   `MedicationScheduleEntity` rows, each independently confirmed via `dumpsys alarm`/direct
   database inspection, then cleanly torn down afterward via the real `delete_medication_schedule`
   CONFIRM flow — the device was left in a clean state, not littered with test artifacts.
   `:core:test`/`:app:testDebugUnitTest`/`:app:assembleDebug` all pass throughout.
2. **BUILT, gate pending — vitals-aware workout recommendation.** Real deviation from the plan's
   "every card" framing, flagged rather than silently narrowed: built as a pure proactive
   feature only (one SUGGEST card/day via a new `WorkoutRecommendation` object, same
   `runIfNewDay` date-guard shape as `DayAheadSchedulePrompt`) — no reactive voice query this
   pass, since a Health Connect permission is not a standard Android runtime permission and
   can't go through the existing generic `executeGuarded`/`ToolOutcome.NeedsPermission` recovery
   flow (`ActivityResultContracts.RequestMultiplePermissions()` doesn't recognize it); a real,
   separate `PermissionController.createRequestPermissionResultContract()` launcher was added to
   `MainActivity` instead, fired at most once ever (never a repeated nag) the first day Health
   Connect is available but ungranted. New `HealthConnectSleepReader` (real
   `androidx.health.connect:connect-client:1.1.0`) reads last night's total sleep; decision logic
   is a plain Kotlin threshold (`SLEEP_THRESHOLD_HOURS = 7.0`, general CDC/NHS adult guideline,
   extracted as `WorkoutRecommendation.recommendsRest` — pure, unit-tested); a new
   `WorkoutPhrasing` (free-text Gemma generation, no grammar) turns the already-made decision
   into one sentence, with a fixed, code-owned `DISCLAIMER` string always appended after
   whatever the LLM produces — never itself LLM-generated, so the disclaimer holds regardless of
   model output. Debug harness (`TEST_WORKOUT_RECOMMENDATION`) bypasses the real Health Connect
   read with a synthetic sleep-hours value; `TEST_WORKOUT_RECOMMENDATION_REAL` exercises the real
   read/permission path (added because `am force-stop`/`am kill` don't actually restart this
   app's process while it's the Device-Owner-provisioned persistent Home app — confirmed over
   both wireless and USB adb — so a fresh `onCreate()` can't be forced by relaunching the way
   `TEST_DAY_AHEAD` does for its own simpler feature; needed a `MainActivity.
   requestHealthConnectPermissionOnCurrentInstance()` live-instance hook instead).

   **Real F34 finding, blocking, now fully root-caused — a genuine OS bug, not a code or
   toolchain defect:** Health Connect *is* present on this device (as the
   `com.google.android.healthconnect.controller` system module — Samsung Health is also
   installed, a promising real sleep-data source if this worked), so the "may not even be
   installed" concern above turned out moot. Every real permission request
   (`PermissionController.createRequestPermissionResultContract().launch(...)`) returned an
   empty grant set in under a second, with no consent screen ever shown to Ilan — confirmed by
   screenshotting the actual attempt, not inferred.

   First diagnosis (2026-09-12) was wrong and has been corrected: it looked like a version skew
   (this device's Health Connect module reports `targetSdk=37`, a platform build ahead of any
   public Android release, while `androidx.health.connect:connect-client:1.1.0` was the current
   *stable* release) — plausible, since `1.2.0-alpha06`'s AAR metadata does gate on compileSdk
   37 + AGP 9.1.0+. **Pursued for real, 2026-09-15**: bumped the whole project — AGP 8.13.2 ->
   9.1.1, Gradle 8.13 -> 9.3.1 (AGP's own hard minimum), Kotlin 2.1.20 -> 2.3.21 (AGP 9.x's
   built-in Kotlin support collides with older Kotlin Android Gradle Plugin versions; KSP then
   turned out not to support that built-in-Kotlin mode at all, so `android.builtInKotlin=false`
   + `android.newDsl=false` were added to keep the classic plugin working — both real, explicit
   errors worked through in sequence, not guessed), compileSdk 36 -> 37 (a real
   `platforms;android-37.0` SDK package installed for it), connect-client 1.1.0 -> 1.2.0-alpha06.
   Full project — native llama.cpp CMake build included — compiles clean, 371 unit tests pass,
   `assembleDebug` succeeds. This bump is real, deliberate, and being kept regardless of the
   result below: it's correct, current ecosystem alignment, not scaffolding for one feature.

   **The bump did not fix the empty permission grant — because the original diagnosis was
   incomplete.** Re-ran the exact same real permission request on-device afterward: still an
   empty grant, still no visible dialog. Full unfiltered logcat around the exact request (not
   just the app's own log lines) shows what actually happens: Health Connect's own
   `PermissionsActivity` *does* launch correctly, and correctly hands off to Android's own system
   `com.google.android.permissioncontroller...GrantPermissionsActivity` — the same standard
   runtime-permission dialog every other permission in this app already uses successfully. But
   that system window's own `WindowManager` relayout log shows it rendering at **1068×90
   pixels** — no icon, no permission text, no Allow/Deny buttons, nothing a real dialog would
   show — before disappearing entirely ~240ms later. This is a real, measured defect in *this
   specific pre-release OS build's* system PermissionController component's handling of the
   Health permission group specifically — not a library/AGP/compileSdk version mismatch (already
   ruled out by the bump above), not an app-code bug (the request is built and launched exactly
   per the documented API, confirmed by the very fact it correctly reaches the real system
   dialog activity), and not something reflection or a workaround belongs anywhere near — same
   "a real device/OS environment gap, not fixable from application code" conclusion
   `AGENTOS_FEATURE_BACKLOG.md`'s own GMS-location entry already reached for a different,
   unrelated gap. `HealthConnectSleepReader`/`WorkoutRecommendation` still degrade correctly and
   honestly (no crash, no fabricated data) when the real read can't complete. Real sleep-data
   integration cannot be hardware-verified on *this specific device* at all, regardless of any
   further app-side or toolchain change — only a different device (Health Connect on a public,
   non-bleeding-edge Android build whose PermissionController actually renders the Health
   permission group) can close this out.

**Gate (HUMAN CHECKPOINT) — prescription copy PASSED 2026-09-11, workout copy PASSED
2026-09-16:** Ilan reviews real prescription-parsing output against an actual prescription
photo — done once, on a garbled/handwritten one, and it surfaced the fabrication bug above
rather than passing quietly; a second real photo (ideally clearly-printed, to see the
extraction-succeeds path and get a real confidence number to calibrate
`OCR_CONFIDENCE_THRESHOLD` against) is still worth doing, but is a calibration refinement, not
a blocker for the sign-off itself. **`SLEEP_THRESHOLD_HOURS`/`DISCLAIMER` reviewed and
approved as-is 2026-09-16**, alongside two real on-device Gemma-generated examples pulled
directly from the real `scheduled_intent` table (not the fixed-template fallback) via
`TEST_WORKOUT_RECOMMENDATION`: `sleepHours=5.5` → *"Rest and enjoy your day!"*;
`sleepHours=8.0` → *"Aim for a moderate workout today to boost your energy and feel better."*
Noted, not a blocker: neither real Gemma output mentions the actual sleep-hours number the
way the fixed-template fallback would — reviewed and accepted as-is, not tightened. This phase
is the first place the "zero cloud, fail-closed, no unverified inference in production"
discipline this codebase has held throughout Phases 0-5 of the device bring-up was under real
pressure from health-adjacent data; that review happened, not skipped under schedule pressure.

With sign-off passed for both features, the remaining work is real F34 hardware verification
(debug-harness first, then the real production entry point) — same two-step discipline Phase 1
used. Done for the medicine-schedule feature; blocked for the workout recommendation by the
real OS PermissionController defect above, independent of the sign-off itself and now
confirmed independent of the project's own toolchain too (the compileSdk 37/AGP 9.1.1 bump was
pursued in full and didn't change the outcome) — that one needs a different real device (Health
Connect on a public, non-bleeding-edge Android build whose system PermissionController actually
renders the Health permission group) before a real sleep-data read can be verified at all.

---

## Phase 3 — Tier 3 Features — External API Connector Layer scoped and items 4/5 built

**Why:** travel routing, leave-now alerts, and the service-provider discount recommendation
(`AGENTOS_PROACTIVE_BACKLOG.md` items 4, 5, 10) all required the External API Connector Layer,
which this plan's own Decisions log below once cited as "master-roadmap Phase 2 (the 16-week
prototype)" — a document that, on checking, has never actually existed anywhere in this repo
or its git history (same provenance gap `AGENTOS_PROACTIVE_BACKLOG.md`'s own header already
documents for itself). That citation was wrong; there was no separate master roadmap to wait
on.

**Scoped for real 2026-09-16**: see `AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md` — items 4/5
are scoped and ready to build (three new connectors, one new tool, one new proactive feature,
no core-engine changes needed); item 10 is a considered no-go given no legitimate free API
exists for generic merchant-offer data today, not a "still blocked" placeholder.

**Items 4/5 built and fully real-hardware-verified 2026-09-16**, same day: that plan doc's own
Phase 0 (connectors) and Phase 1 (`open_navigation`) passed first; Phase 2 (`TravelRoutingPrompt`)
was initially recorded as blocked by "no GPS fix obtainable on the F34 this session" — **that
diagnosis was wrong, corrected same day**: `SensorFusionService` was simply never running because
testing was driven entirely via `adb shell am broadcast`, which never launches `MainActivity` (the
only place that service starts). Once launched for real, Phase 2's full happy-path SUGGEST card
passed too. One dependency remains genuinely open: `MAPS_TRAFFIC_API_KEY` is still not
configured, so the traffic-aware framing is unverified against the live API (degrades gracefully
to the static OSRM estimate meanwhile) — see that plan doc's own Phase 2 Status note for the full
detail.

---

## Decisions log

- **Foundational-primitives-first, not per-feature scheduling hacks:** the deferred-action
  primitive and SUGGEST tier are built once in Phase 0 specifically because six backlog items
  need them — building them inside the first feature that needs one would bias the design
  toward that feature's shape.
- **Tier ordering front-loads zero-new-permission wins:** Phase 1 is sequenced before Phase 2
  deliberately, so the SUGGEST-tier UX gets real hardware validation on low-stakes features
  before it's trusted with health-adjacent ones.
- **Phase 2 gets a stricter gate than Phase 1:** the health-data stakes in items 2/3 warrant
  human review of actual output quality, not just a passing compile/build — a heavier bar than
  Phase 1's hardware-verification gate.
- **Phase 3 was deliberately left as a placeholder until scoped for real:** recording the
  External-API blocker explicitly avoided the alternative failure mode of quietly starting
  partial work against a connector layer that didn't exist yet, the same discipline the F34
  plan applied when it closed off the bootloader-unlock path rather than leaving it
  half-attempted. Once actually scoped (`AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md`,
  2026-09-16), the citation to an unfound "master-roadmap Phase 2" document was also corrected
  rather than carried forward silently.
