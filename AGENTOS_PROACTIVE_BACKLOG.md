# AgentOS — Proactive/Prescriptive Feature Backlog

**Note on provenance (2026-09-12):** `AGENTOS_PROACTIVE_LAYER_PLAN.md` cites this file
repeatedly — its own Goal section, and Phase 3's "items 4, 5, 10" — but no file by this name,
or any master-roadmap document backing the "External API Connector Layer / 16-week prototype"
claim, has ever existed anywhere in this repo (checked the full git history, not just the
working tree). Rather than leave the plan doc citing a document that doesn't exist, this file
reconstructs the backlog from the plan doc's own content: the numbering below is chosen
specifically so items 4, 5, and 10 land on the three Tier 3 items the plan already names by
number, and every item's description is drawn from what the plan doc itself already says about
it, not invented fresh. Treat this as a reconstruction, not a rediscovered original — if a real
version of this file exists somewhere outside the repo, reconcile against that instead and
update this note.

Same purpose `AGENTOS_FEATURE_BACKLOG.md` serves for reactive per-domain tool gaps: the running
stock of proactive/prescriptive feature ideas — ones AgentOS proposes on its own initiative via
the SUGGEST tier, not ones a user asks for in the moment — so nothing identified gets silently
dropped. Check items off (with the phase/commit that closed them) as they land; a closed item
still keeps its number so existing citations to it (in the plan doc or elsewhere) stay valid.

---

## Tier 1 — on-device, no new Android role

Cheapest tier: zero new permissions, reusing tools already verified on real F34 hardware. The
first five shipped in `AGENTOS_PROACTIVE_LAYER_PLAN.md` Phase 1, hardware-verified 2026-09-11.

1. [x] **Day-ahead schedule prompting** — proposes a lead-time reminder for a calendar event
   that doesn't already have one, checked on app open. **Done**, Phase 1 Task 1
   (`DayAheadSchedulePrompt`).
2. [x] **Parking-spot memory** — proposes saving the current location as "your parking spot" on
   a real IN_VEHICLE→STATIONARY transition. **Done**, Phase 1 Task 2 (`ParkingSpotMemory`,
   `save_parking_spot`).
3. [x] **Contact-context briefing** — surfaces relevant remembered context about a caller/texter
   before you pick up. **Done**, Phase 1 Task 3 (`ContactContextBriefing`).
6. [x] **Subscription / recurring-charge watch** — detects a recurring-amount pattern in SMS and
   proposes flagging it as a subscription, with per-merchant mute. **Done**, Phase 1 Task 4
   (`SubscriptionWatch`).
7. [x] **Context-aware alarm messages** — an alarm can carry a spoken message, not just a sound.
   **Done**, Phase 1 Task 5 (`AlarmScheduler`/`AlarmRingingService` message field).
11. [x] **Frequent destination routing** — detects places visited often enough to be worth a
    quick route (via a real on-device dwell/visit log, not any maps API), nudges the user to
    name one by voice ("save this place as the gym"), then lets "navigate to the gym" resolve
    the nickname directly. **Built and fully real-hardware-verified 2026-09-16** — see
    `AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md`. Reuses the item 4/5 connector stack
    (Nominatim/OSRM/`open_navigation`) entirely as-is; the only new component is the
    visit-detection/clustering logic. Phase 2 (clustering + the proactive naming nudge) was
    real-hardware-verified from the start; Phase 1 (`save_named_place`/`navigate to X`
    round-trip) passed with real coordinates. Phases 0/1 were initially recorded as blocked
    by the same GPS/fused-location gap items 4/5 first reported — that diagnosis was wrong
    for all three items (see item 4's own entry above). A second, genuinely new bug then
    surfaced in Phase 0: `SensorFusionService` could leave a stale, frozen location fix with
    a spurious `speedKmh` artifact after GMS's own stationary throttling kicked in, which
    `ActivityClassifier` misread as `IN_VEHICLE` on a motionless device, permanently
    blocking the dwell-detection candidate. Fixed by no longer trusting speed for activity
    classification once a fix is older than 60s. After the fix, a real 10-minute stationary
    dwell produced a genuine row in `place_visit` — confirmed via direct on-device database
    inspection, not assumed.

---

## Tier 2 — new on-device component, health/inference stakes

Introduces either a new data source or a new inference step with real correctness/liability
stakes. Both built in `AGENTOS_PROACTIVE_LAYER_PLAN.md` Phase 2; both still gated on Ilan's own
HUMAN CHECKPOINT sign-off (a content review, not a hardware pass) before shipping past the debug
harness — see that doc's own current status.

8. [x] **Medicine schedule from a photographed prescription** — **2026-12-04: dosing asks, never guesses.** In the production replay, silently wrong frequency/duration fell from 9 to 0; 11 cards now ask instead, and approving one pre-fills "Remind me to take …" for the user to finish. The drug-name lexicon was dropped: there was no measurable gap left for it to close. See `AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md` Phase 8. **Open:** Ilan's re-review on `AGENTOS_PRESCRIPTION_SIGNOFF.md` of what ships now. The feature is already live in the normal app (the original copy checkpoint passed 2026-09-11; there is no debug gate). Earlier history follows.

   Original entry — few-shot Gemma extraction of a
   photographed prescription into structured drug/dose/frequency/duration, proposing a recurring
   reminder per medication. **Built**, Phase 2 Task 1 (`PrescriptionParser`,
   `MedicineScheduleMemory`) — real-hardware-verified against an actual prescription photo,
   including two real bugs found and fixed (an unenforced grammar, and confident fabrication on
   unreadable OCR — see the plan doc). **OCR quality improved 2026-09-18** (tessdata_best +
   Sauvola adaptive thresholding, real-hardware-verified; a real asset-refresh bug found and
   fixed along the way — see the plan doc).

   **First genuine real-photo end-to-end run, 2026-09-18/22**: real camera capture (after
   finding/fixing two real capture-quality bugs — no flash mode set, and a real preview-vs-
   capture exposure mismatch — see the plan doc) through to a real approved medication, a real
   recurring `AlarmManager` alarm, and a real `MedicationScheduleEntity` row, all independently
   confirmed via `dumpsys`/direct database inspection, then cleanly torn down via the real
   `delete_medication_schedule` CONFIRM flow. This is the calibration gap partially closing —
   but it surfaced a more significant, still-open gap: **Gemma fabricated two non-existent
   medications from the same real, mostly-correctly-OCR'd photo** (one from a tablet-form
   abbreviation misread as a second drug, one from pure noise), and misread the real drug's
   90-day duration as 10 days. Both fabrications were correctly not approved, but the gate that
   stopped them was a human reading the SUGGEST cards carefully, not the app itself — the
   confidence threshold alone doesn't catch this, since OCR confidence here was high enough to
   pass.

   **Fixed and real-hardware-verified 2026-09-22** — a prompt fix (explicit dosage-form-
   abbreviation guidance, an anti-invention instruction, a fourth few-shot example built from
   this real prescription) plus the real backstop: `dropFabricatedMedications`/
   `looksLikePhoneNumberOrId` in `PrescriptionParser.kt`, unit-tested, dropping any medication
   whose name has no basis in the OCR text or whose dose is a bare 7+-digit run (a phone
   number/ID, never a real dose). Verified across three escalating real captures of the same
   prescription: attempt 1 (pre-fix) had 2 fabrications + a wrong duration; attempt 2 (prompt fix
   only) correctly fixed the duration and dropped the TB/FHAVAGRS fabrications, but surfaced a
   *new* one the prompt alone didn't catch (the patient's own name+phone number, both genuinely
   present in the OCR text); attempt 3 (with the dose-shape filter) came back fully correct —
   one medication, zero fabrications. See the plan doc for the full three-attempt writeup.
   Item 8 is now fully closed for this device — the only remaining, lower-priority gap is the
   still-uncalibrated OCR-confidence threshold (0.55, a reasoned guess), which needs a range of
   real photos of varying legibility to calibrate properly, not just the one real prescription
   used throughout this session.
9. [x] **Vitals-aware workout recommendation** — **Superseded 2026-11-04** by
   AGENTOS_HEALTH_FITNESS_PLAN.md: rebuilt without Health Connect (removed) on AgentOS's own health
   store — phone-estimated or logged sleep, recovery model, goals, medication precautions; approving
   the card now starts the workout. History below kept for the record.
   Original: — a Health Connect sleep read feeding a rule-based
   (not LLM-decided) rest-vs-workout suggestion. **Built**, Phase 2 Task 2
   (`HealthConnectSleepReader`, `WorkoutRecommendation`) — blocked on real-hardware verification.
   **HUMAN CHECKPOINT passed 2026-09-16**: `SLEEP_THRESHOLD_HOURS`/`DISCLAIMER` copy reviewed
   and approved as-is, alongside two real on-device Gemma-generated examples (not the
   fixed-template fallback) captured directly from the real device — 5.5h → "Rest and enjoy
   your day!"; 8.0h → "Aim for a moderate workout today to boost your energy and feel better."
   Real-hardware verification of the sleep *read* itself remains blocked, independent of this
   sign-off — see below.
   **Corrected 2026-09-15** (see the plan doc): the original 2026-09-12 diagnosis (a Health
   Connect version skew, fixable by a compileSdk/AGP bump) was wrong. The compileSdk 37/AGP 9.1.1
   bump was pursued for real and did not fix it — full unfiltered logcat traced the real cause to
   a genuine defect in *this specific pre-release OS build's* system `PermissionController`
   component: it does launch the real permission dialog for the Health group, but renders it at
   1068×90 pixels (no icon/text/buttons) before it disappears ~240ms later. Not a library/AGP/
   compileSdk mismatch, not an app-code bug — `HealthConnectSleepReader`/`WorkoutRecommendation`
   degrade correctly and honestly when the read can't complete. Real sleep-data integration
   cannot be hardware-verified on *this specific device* at all, regardless of further app-side
   or toolchain changes — only a different device (Health Connect on a public, non-bleeding-edge
   Android build) can close this out. HUMAN CHECKPOINT sign-off on the sleep threshold/disclaimer
   copy also still open.

---

## Tier 3 — the External API Connector Layer

**Scoped 2026-09-16**: `AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md` — no prior scoping
of this layer ever existed anywhere in the repo (checked git history, not assumed); this
is the first real one. Items 4/5 are scoped and ready to build (three new connectors —
Nominatim geocoding, OSRM routing, TomTom live traffic — plus one new `open_navigation`
tool and one new proactive feature covering both). Item 10 is a considered no-go, not a
"still blocked" placeholder — see that plan doc's own header for why no legitimate free
API exists for generic merchant-offer data today.

4. [x] **Travel routing** — proactively suggest a route/departure adjustment for an upcoming
   calendar event with a location, using a real maps/routing API. **Built and fully
   real-hardware-verified 2026-09-16** — `GeocodingConnector`/`RoutingConnector`
   (Nominatim/OSRM, no key), `open_navigation`/`resolve_place` (including a real Android
   11+ package-visibility manifest bug found and fixed — a `<queries>` entry was missing
   for `geo:` intents), and `TravelRoutingPrompt`'s full happy path (real SUGGEST card:
   *"Leave by 6:48 pm to make it to AgentOS travel routing test on time (18 min drive)"*),
   piggybacking on `ScheduledIntentSweepWorker`'s existing 15-minute cadence. Two real bugs
   found and fixed along the way: `RoutingConnector` got an `HTTP 403` from OSRM's public
   server without a descriptive `User-Agent` header (same courtesy `GeocodingConnector`
   already used for Nominatim, just missing here); and an initial "no GPS fix obtainable"
   diagnosis turned out to be wrong — `SensorFusionService` (the only source of
   `AgentContext.location`) was simply never running because testing was done entirely via
   `adb shell am broadcast`, which never launches `MainActivity` (the only place that
   service is started). See `AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md`'s Phase 2 status
   note for the full correction.
5. [x] **Leave-now alerts** — **Closed 2026-12-04: heavy-traffic wording verified live on the F34** during the Bangalore morning rush (Kalyan Nagar → Marathahalli Bridge, 48 min against a usual 40). The same session fixed four gaps:
   - Geocoding is biased to the phone's area. A bare "Manyata" had resolved to Tanzania, and TomTom returned HTTP 400.
   - Leave-by is computed to the minute between the 15-min samples (it was up to 15 min early).
   - The card says which drive time is the forecast for leave-by and which is now ("34 min drive then … heavier than usual right now (48 min if you left now)"). The old wording read as a contradiction.
   - A card made hours ahead is re-planned once, about 1 h before leave-by, and updated in place. Verified on the F34 via the real 15-min worker: 11:14 → 11:12.
   - The home screen also reloads when the cards showing change.

   **Live traffic verified 2026-11-06.** The TomTom key is configured. A real bug was fixed: the flow API's travel times are for the road segment at the origin, not the trip, so the route's OSRM time is now scaled by that segment's slowdown, clamped 1–3×. The real F34 card was "Leave by 10:37 am … (15 min drive)" with normal origin traffic. Heavy-traffic wording is still unseen live. Original entry: a time-sensitive nudge ("leave now to make it on time") combining
   travel routing above with live traffic conditions. **Built 2026-09-16** together with
   item 4 — per the plan doc's own Decisions log, this is the *same* `TravelRoutingPrompt`
   feature as item 4 (a traffic-aware ETA, not a second proposal generator), not a separate
   build. `TrafficConnector` (TomTom) is code-complete and unit-tested against documented
   response shapes, but **`MAPS_TRAFFIC_API_KEY` is still not configured in
   `local.properties`** — the user has not yet registered a free TomTom developer account,
   so the traffic-aware "heavier than usual" framing specifically remains unverified against
   the real live API (it degrades gracefully to the static OSRM estimate in the meantime,
   same as every other unconfigured keyed connector in this app — confirmed live, the real
   SUGGEST card above correctly omitted any traffic note).
10. [x] **Service-provider discount recommendation** — **Closed as won't build, 2026-11-06 (Ilan's decision).** Reopen only for a specific real merchant integration. Original entry: surface a relevant discount/offer tied to
    an upcoming or recurring real-world purchase. **Recommended not to build**: real-world
    research (`AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md` header) found no legitimate
    free/generic API for this — only paid affiliate aggregators or scrapers, inconsistent
    with this project's own open-source/free-COTS principle and with the real-API
    standard every other connector here holds itself to. The `PaymentProfile`/`OfferCache`
    Context DB projection and "Handoff" `TaskGraph` terminal state this would have needed
    are therefore also not being built. Revisit only given a specific real merchant/
    affiliate relationship to integrate directly — a narrower, different task than
    "generic offers."

---

## Cross-cutting infrastructure gaps (not tied to one item's number)

12. [x] **Unmute/preference-management surface** — **Done 2026-11-05 (voice-first).**
    - Three SILENT tools, `mute_suggestions`, `unmute_suggestions` (a category or "all") and `list_muted_suggestions`, routed by the rule classifier.
    - Phrases: "stop suggesting workouts", "mute parking suggestions", "turn workout suggestions back on", "unmute all suggestions", "what suggestions have I muted".
    - Friendly names and keywords come from core `proactive/SuggestionCategories`.
    - A spoken mute names the whole feature. `SuggestionPreferences.isMuted` now matches the base too, so "mute subscription alerts" covers every `subscription_watch:<merchant>`, and unmuting a feature clears its per-item mutes.
    - An auto-mute after 3 dismissals now shows a toast that names what stopped and how to undo it.
    - Verified on the F34 through the real pipeline (list → mute ×2 → list → unmute all → list, ending with nothing muted).
    - Not built: a visual settings screen.

    Original note: `SuggestionPreferences.unmute` exists (and, as
    of 2026-09-18, so does auto-mute after repeated dismissals — see
    `AGENTOS_PROACTIVE_LAYER_PLAN.md` Phase 0 Task 5) but has no real production entry point at
    all, only `ProactiveLayerDebugReceiver`. A real user who gets a category auto-muted, or who
    muted one by mistake, has no way to ever see or reverse that today. Needs either a settings
    surface (this app has none yet — would be a first) or a voice command through the real
    classifier ("let me hear parking suggestions again" / "what have I muted") — the latter fits
    this product's voice-first identity better but touches the classifier/grammar, so it wants its
    own scoped plan rather than a same-pass bolt-on. Not started.

## Decisions log

- **Numbering is fixed by citation, not by tier grouping.** Items 4/5/10 are Tier 3 specifically
  because `AGENTOS_PROACTIVE_LAYER_PLAN.md` Phase 3 already cites them by those numbers — the
  numbering here exists to keep that citation (and any other future one) valid, not to group
  same-tier items adjacently.
- **A shipped item keeps its number.** Renumbering after Tier 1/2 items ship would silently
  break Phase 3's own "items 4, 5, 10" citation the next time this file is edited — exactly the
  kind of drift this note exists to prevent.
- **Item 11 is a genuinely new item, not cited by any prior plan.** Unlike 4/5/10 (inherited
  from `AGENTOS_PROACTIVE_LAYER_PLAN.md` Phase 3's own citation), item 11 (frequent destination
  routing) was requested directly by the user with no pre-existing citation to preserve — its
  number just continues the sequence rather than encoding anything about tier order.
