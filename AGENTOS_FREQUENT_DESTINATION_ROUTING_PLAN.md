# AgentOS — Frequent Destination Routing Plan

**Goal:** Recommend routes to "commonly used destinations" — a new proactive backlog item
(item 11) requested directly by the user, not cited by any prior plan doc as a blocker. No
location-history component existed anywhere in the codebase before this (checked: only
`ParkingSpotMemory`/`ParkingSpotStore` existed, and that's a single most-recent-spot slot, not
a growing history).

**Reuses the existing free/open connector stack, not real Google Maps Platform APIs.**
Nominatim (geocoding), OSRM (routing), TomTom (traffic), and `open_navigation` already exist
and are real-hardware-verified from `AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md`'s items 4/5
work — Google Maps Platform would add a Google Cloud billing requirement (credit card, even on
the free tier) that contradicts this project's "open source/free COTS only, no ad hoc
third-party installs" principle, the same reasoning that chose the OSM stack over Google's
originally. Confirmed with the user before scoping this plan.

**Naming a destination happens by voice, not auto-naming from reverse geocoding.** A new
reactive tool lets the user say "save this place as the gym" while there; the proactive half
only *nudges* the user to do that once a place is visited often enough. This directly enables
"navigate to the gym" to work using personal nicknames, which no geocoding API can resolve on
its own. Confirmed with the user before scoping this plan (the alternative — auto-naming from a
reverse-geocoded street address — was rejected: it produces addresses, not usable nicknames).

**Not in scope this pass (flagged explicitly, not silently dropped):** predicting *when* the
user is about to head to a frequent destination (a time-of-day visit-pattern model, proactively
firing "leave now for the gym" the way `TravelRoutingPrompt` does for calendar events) — real
additional scope (per-place arrival-time histograms) on top of this plan's detect + name +
reactive-route MVP, worth a deliberate follow-up once this ships.

## New real data category: on-device visit history

Everything else this feature needs (routing, traffic, navigation launch) already existed before
this plan. The only new capability: **detect that the user dwells somewhere long enough for it
to count as a "place," track how often, and cluster repeat visits into destinations worth
naming.** This is a real, new, more sensitive data category than anything else in this app's
Context DB — a *growing history* of real-world locations over time, not a single momentary
reading (`ParkingSpotStore`) or a live current-position field (`AgentContextRepository`).
Treated with the same explicit, undefended honesty as this project's other privacy/health-
adjacent decisions (item 10's "no fake API" call, the workout recommendation's disclaimer):
- **90-day rolling retention** on raw visit rows — deleted automatically in the same daily
  sweep that does clustering (`PlaceVisitDao.deleteOlderThan`), not kept forever.
- **100% on-device** — visit rows are plain Room rows, never networked. The three existing
  connectors are only ever called for a label the *user* voices ("the gym"), never for the raw
  visit log itself.
- No new master on/off toggle — consistent with the fact that no other proactive feature in
  this app has one either (mute is per-category, via the existing `SuggestionPreferences`
  store) — flagged here for transparency, not silently assumed.

---

## Phase 0 — Visit detection + storage

**Why:** everything downstream (clustering, naming, proactive nudge) depends on a real record
of "the user was stationary here for a while, on this day."

1. New `PlaceVisitEntity`/`PlaceVisitDao` (`app/src/main/java/com/agentos/app/data/PlaceVisitEntity.kt`),
   mirroring `StepSampleEntity`'s exact append-only-log shape: `(id, lat, lng, timestamp)`.
   DAO: `insert()`, `all()` (clustering pass), `deleteOlderThan(cutoffMillis)` (retention
   cleanup). Registered in `AgentDatabase` (version 7 -> 8, `fallbackToDestructiveMigration()`
   unchanged — no shipped installs to preserve at this stage).
2. New dwell-detection logic in `SensorFusionService.handleVisitDetection()`, generalizing
   `handleParkingSpotTransition`'s exact debounce shape (`stationaryVisitCandidateSinceMillis`/
   `stationaryVisitCandidateLocation`/`visitLoggedForThisStop`, reset when the state leaves
   `STATIONARY`) but **not** gated on a prior `IN_VEHICLE` state — any sufficiently long stay
   counts (a walked-to café or a desk at work never passes through `IN_VEHICLE` first). New
   `VISIT_DWELL_MS = 600_000L` (10 minutes) — longer than `PARKING_DWELL_MS`'s 2 minutes on
   purpose, since "a place worth remembering" is a deliberately higher bar than "the car has
   genuinely stopped." Logs at most one row per stop, not a continuous stream while stationary
   for hours.
3. New `PlaceVisitLog` object (`app/src/main/java/com/agentos/app/proactive/PlaceVisitLog.kt`)
   wrapping the DAO insert — kept out of `SensorFusionService` for testability, same
   "extract the non-Android part" reasoning `ActivityClassifier`/`computeLeaveByPlan` already
   follow elsewhere.

**Gate:** real F34 hardware — stay stationary somewhere real (10+ minutes) and confirm a real
row lands in `place_visit` (pulled via `adb exec-out run-as com.agentos.app cat
databases/agentos.db[-wal/-shm]` + local `sqlite3`-via-Python, the same technique already used
for the workout-recommendation copy review).

**Status (2026-09-16): PASSED — real bugs found and fixed along the way, not just a
false alarm.** This note originally recorded the gate as blocked by "a pre-existing
environmental gap" — no GPS/fused location fix obtainable on the device, matching what
the item 4/5 travel-routing work had also concluded. **That diagnosis was wrong**, found
and fixed later the same session: `SensorFusionService` (the only thing that populates
`AgentContextRepository`'s `location`) is started exclusively from
`MainActivity.onCreate()`, and this session's real-hardware testing was driven entirely
via `adb shell am broadcast` at debug receivers, which never launches `MainActivity` — so
the service was simply never running, confirmed via `adb shell dumpsys activity services
com.agentos.app` (no `SensorFusionService` entry at all) before any location-specific fix
was attempted. See `AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md`'s own Phase 2 status
note for the full correction and the "confirm SensorFusionService is running first"
lesson for future real-hardware testing.

Once `MainActivity` was launched for real, a **second, genuinely new bug** surfaced:
`AgentContext.location` doesn't refresh once GMS's own "stationary throttling" kicks in
(it deliberately stops delivering location updates once it thinks the device isn't
moving, to save battery) — but the stale, frozen fix it leaves behind can carry a
spurious non-zero `speedKmh` artifact from network-location noise during initial
acquisition. `ActivityClassifier` trusts speed over accelerometer stillness for
`IN_VEHICLE` (by design — a smooth-riding car has low accelerometer variance), so a
genuinely motionless device got permanently misclassified as `IN_VEHICLE`, which blocked
`handleVisitDetection`'s dwell candidate from ever starting (it only accumulates during
`STATIONARY`). Confirmed via three repeated `LOAD_AGENT_CONTEXT` snapshots ~30s apart
showing bit-for-bit identical `lat`/`lng`/`speedKmh` — proof the location truly wasn't
updating, not just noisy. **Fixed** in `SensorFusionService`: a new
`latestLocationUpdateAtMillis` timestamp is set on every real location callback, and
`tick()` now only passes `speedKmh` into `ActivityClassifier.classify()` when the fix is
fresher than `LOCATION_STALE_THRESHOLD_MS` (2× `LOCATION_INTERVAL_MS` = 60s) — a stale
fix's position is still used for `AgentContext.location` (routing/geocoding don't need
sub-minute freshness), just not trusted for activity classification.

After the fix, real F34 hardware: device sat physically stationary for the real
`VISIT_DWELL_MS` (10 minutes), `activityState` correctly read `STATIONARY` throughout,
and a genuine row landed in `place_visit` — `lat=13.0308533, lng=77.6626368`, timestamp
`2026-09-16 18:58:26`, ~10.6 minutes after the stationary streak began — pulled directly
from the on-device database and confirmed, not assumed.

---

## Phase 1 — `save_named_place` tool + `resolve_place` lookup

**Why:** gives the user a way to name a place by voice, and lets `open_navigation`'s existing
`resolve_place` node use that name instead of only ever geocoding via Nominatim.

1. New `NamedPlaceEntity`/`NamedPlaceDao` (`app/src/main/java/com/agentos/app/data/NamedPlaceEntity.kt`):
   `(label PRIMARY KEY, lat, lng, createdAt)`. `upsert()` (REPLACE-on-conflict by label, so
   re-saving a name updates it), `findByLabel(label)` via `WHERE label = :label COLLATE
   NOCASE` (case-insensitive — "the Gym" and "the gym" are the same place).
2. `ToolNames.SAVE_NAMED_PLACE = "save_named_place"` (param: `label` only — lat/lng come from
   `AgentContext.location` directly, same live-read pattern `GetLocationExecutor` already
   uses, not `SaveParkingSpotExecutor`'s "coordinates arrive pre-resolved" pattern, since this
   is voice-triggered live). New `SaveNamedPlaceExecutor`
   (`app/src/main/java/com/agentos/app/travel/SaveNamedPlaceExecutor.kt`): reads
   `context.location`, errors `"LOCATION_UNAVAILABLE"` if null (matching `GetLocationExecutor`'s
   own error reason), else upserts. `ToolCatalog` entry: `Reversibility.REVERSIBLE`,
   `BlastRadius.SELF_ONLY`, `AuthLevel.SILENT` — same tier as `SAVE_PARKING_SPOT`, **not**
   `SAVE_CONTACT`'s `IRREVERSIBLE/CONFIRM` tier, because this is a private local Room row
   (easily re-saved/overwritten), not a write to a shared system provider like the real
   Contacts DB.
3. New classifier rule in `RuleBasedIntentClassifier.kt`: **"save this place as X"** /
   **"name this place X"** / **"call this place X"**, requiring the literal word
   "place"/"location"/"spot" to disambiguate from two real collision risks already in that
   file — the generic `\b(?:save|add)\s+(.+?)\s+as\s+...` contact-save rule and the catch-all
   `\b(?:call|dial|ring)\s+(.+?)...` make_call rule. Placed **first in the rule list**, before
   both (same "specific rule before the generic one it would otherwise be shadowed by"
   ordering this file's own `make_call_and_save_contact` rule already establishes for an
   identical reason — the classifier returns the first rule in list order that matches
   anywhere in the text). New `TaskGraphBuilder` case: `Domain.LOCATION to
   "save_named_place"`, one-node graph, `null` if the label slot is blank.
4. `ResolvePlaceExecutor` — checks `NamedPlaceDao.findByLabel(target)` first, before ever
   calling `GeocodingConnector.geocode(target)`; uses the named-place coordinates directly if
   found (skips the network call entirely), falls back to the existing Nominatim path
   unchanged otherwise.
5. Registered `SaveNamedPlaceExecutor` in `NativeToolExecutors.kt`; `successSummary()` entry
   (`"Saved as \"$label\""`) in `ToolExecutorAdapter.kt`. New debug hook
   `TEST_SAVE_AND_NAVIGATE_NAMED_PLACE` in `HardwareAuditDebugReceiver.kt` (+ debug manifest) —
   real classify->plan->execute of "save this place as X" then "navigate to X" back to back.

**Gate:** real F34 hardware — say "save this place as [test name]" at a real location, then
"navigate to [test name]" and confirm real navigation opens at the originally-saved
coordinates (not a fresh geocode).

**Status (2026-09-16): PASSED — corrected from an earlier, wrong diagnosis the same day.**
This note originally recorded `TEST_SAVE_AND_NAVIGATE_NAMED_PLACE` failing with
`LOCATION_UNAVAILABLE` on the save step as a device-level location-fix gap — see Phase 0's
own status note for the real root cause (`SensorFusionService` wasn't running because
`MainActivity` had never been launched during broadcast-driven testing) and its fix. Once
`MainActivity` was launched for real, the same test was rerun end to end on the real F34:
"save this place as AgentOSTestSpot2" succeeded with real coordinates
(`lat=13.0309964, lng=77.6623108`), then "navigate to AgentOSTestSpot2" correctly resolved
via `NamedPlaceDao` (not a fresh Nominatim geocode — confirmed by the identical
coordinates in the result) and launched real navigation. Classifier/task-graph-builder
unit tests (including the "call Priya"/"save this number as Priya" collision-avoidance
regression) remain passing as before.

---

## Phase 2 — Frequent-destination clustering + proactive naming nudge

**Why:** the actual "recommend a route to a commonly used destination" behavior — surfacing
*which* places are worth naming, not just enabling the mechanics once named.

1. New `FrequentDestinationDetector` (`app/src/main/java/com/agentos/app/proactive/FrequentDestinationDetector.kt`),
   `runIfNewDay(appContext)` called from `MainActivity.onCreate()` alongside
   `DayAheadSchedulePrompt`/`WorkoutRecommendation`'s own `runIfNewDay` calls — a daily cadence
   fits a long-run pattern check, unlike `TravelRoutingPrompt`'s 15-minute piggyback.
2. Logic: reads all `PlaceVisitEntity` rows; runs a plain greedy proximity clustering (a point
   joins the first existing cluster within 150m of that cluster's running centroid, else
   starts a new one — simple, not fabricated precision, same spirit `SubscriptionWatch`'s own
   heuristic thresholds already use, extracted as a package-visible pure `clusterVisits()`
   function for direct unit testing); counts *distinct calendar days* per cluster (not raw
   visit count, so one long stay doesn't look like three visits); skips any cluster already
   matching an existing `NamedPlaceEntity` within the same 150m radius; for clusters at or
   above `MIN_DISTINCT_DAYS = 3`, proposes a SUGGEST card: *"You've visited a nearby location
   3+ times — say 'save this place as [name]' to set up a quick route there."* Same "no
   natural approve action, the description is the value, mute is the only real action" shape
   `WorkoutRecommendation`/`ContactContextBriefing` already use.
3. Dedup: `category = "frequent_destination:<rounded centroid lat>_<rounded centroid lng>"`,
   checked via `dao.allWithCategory(category).isNotEmpty()` — same per-natural-key pattern
   `SubscriptionWatch`/`TravelRoutingPrompt` already establish.
4. Retention cleanup: the same daily run calls `PlaceVisitDao.deleteOlderThan(now - 90 days)`.
5. New debug hook `TEST_FREQUENT_DESTINATION_DETECTOR` in `ProactiveLayerDebugReceiver.kt` (+
   debug manifest) — seeds 3 synthetic `PlaceVisitEntity` rows at a fixed coordinate across 3
   distinct calendar days (36h spacing, safely crosses a day boundary in any timezone), clears
   the date-guard, and runs the real detector — same "skip the real-world time investment,
   exercise the real downstream code" convention `TEST_WORKOUT_RECOMMENDATION` already uses.

**Gate:** debug-harness verified on the real F34 — synthetic visit rows produce a real SUGGEST
card with the expected description.

**Status (2026-09-16): PASSED, real-hardware-verified.** `TEST_FREQUENT_DESTINATION_DETECTOR`
on the real F34: 3 synthetic rows inserted, clustered into one place with `distinctDayCount=3`,
correctly not matched against any existing named place (none existed), produced a real
`scheduled_intent` row — `category=frequent_destination:12.972_77.595`,
`status=FIRED`, description exactly *"You've visited a nearby location 3+ times — say 'save
this place as [name]' to set up a quick route there."* — pulled directly from the on-device
database and confirmed verbatim. Test artifacts (the SUGGEST card and the 3 synthetic
`place_visit` rows) were cleaned up afterward via the existing `DELETE_ALL` debug action; the
synthetic `place_visit` rows themselves will also age out via the real 90-day retention sweep
regardless. This phase does not depend on the Phase 0/1 location-fix gap at all — it operates
purely on whatever rows already exist in `place_visit`, which is exactly why it could be fully
verified this session while Phase 0/1's live-location gates could not.

---

## Docs

New `AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md` (this file). Added item 11 to
`AGENTOS_PROACTIVE_BACKLOG.md`'s Tier 1. Updated `AGENTOS_BACKLOG_OVERVIEW.md`'s index to match.

## Verification

- Unit tests: `:core:test :app:testDebugUnitTest` — all pass, including new
  `RuleBasedIntentClassifierTest`/`RuleBasedTaskGraphBuilderTest`/`ToolCatalogTest` cases and a
  new `FrequentDestinationDetectorTest` covering the clustering + distinct-day-count logic
  (nearby visits cluster, distant visits separate, same-day repeats count once, custom radius
  respected, empty input produces no clusters).
- `:app:assembleDebug` clean, installed on the real F34.
- All three phases PASSED, real-hardware-verified, same day (2026-09-16). Phase 0/1's
  live-location gates were initially recorded as blocked by a device-level GPS/location
  environmental gap — that diagnosis was wrong, corrected once `MainActivity` was
  actually launched (see `AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md`'s matching
  correction). A second, real bug then surfaced and was fixed in
  `SensorFusionService` (stale-location speed no longer trusted for activity
  classification — see Phase 0's own status note). Real dwell detection, real
  save+navigate, and the proactive naming nudge are all now confirmed working end to end
  on real hardware, not just unit-tested.
