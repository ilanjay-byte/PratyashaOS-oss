# AgentOS — External API Connector Layer Plan

**Goal:** Scope and implement the real external-API integrations
`AGENTOS_PROACTIVE_BACKLOG.md` items 4 (travel routing) and 5 (leave-now alerts) need —
the "External API Connector Layer" `AGENTOS_PROACTIVE_LAYER_PLAN.md` Phase 3 cited as a
blocker without ever scoping it. Checked first: no prior scoping of this layer exists
anywhere in this repo or its git history, and no "master-roadmap Phase 2 / 16-week
prototype" document backing that citation has ever existed either (same provenance gap
`AGENTOS_PROACTIVE_BACKLOG.md`'s own header already documents for itself) — this file is
the first real scoping of it, not a continuation of some earlier plan.

> **Update (2026-12-04, security pass PR #50):** `CallerIdConnector`/Numverify has been
> removed. Its free tier is plain HTTP only, which exposed the API key and the looked-up
> number. `network_security_config.xml` went with it, so the "cleartext exception scoped to
> Numverify" mentioned below no longer exists and the app allows no cleartext traffic at all.
> `caller_id_lookup` is now on-device (saved contact + block list). References to Numverify
> below are kept as history.

**Not in scope: item 10 (service-provider discount recommendation).** Every existing
connector in this codebase (`ArchiveOrgConnector`, `JamendoConnector`, `PixabayConnector`,
`SpotifyConnector`, `CallerIdConnector`/Numverify, `IptvConnector`) wraps a real, named,
registrable API with a legitimate free tier. Real-world research for this plan found no
equivalent for "a relevant discount/offer tied to an upcoming or recurring real-world
purchase" — only paid-subscription affiliate aggregators (e.g. couponapi.org) or
third-party scrapers of retailer sites (Apify-hosted scrapers of CouponFollow/Groupon/
etc.), neither consistent with this project's "open source/free COTS only, no ad hoc
third-party installs" principle or with the honest-real-API bar every connector here
already holds itself to. Recommendation, not a deferral-for-later: **don't build item 10
against a fake or scraped data source.** Revisit only if a specific real merchant/
affiliate relationship becomes available to integrate directly — a materially different,
narrower task than "generic offers," and out of this plan's scope. Its
`PaymentProfile`/`OfferCache` Context DB projections and "Handoff" `TaskGraph` terminal
state are therefore also out of scope here — see Decisions log for why items 4/5 don't
need a Handoff state either.

**In scope:** three new external connectors (geocoding, routing, live traffic), one new
tool (`open_navigation`, reachable both as a direct voice command and as a SUGGEST-card
action), and one new proactive feature (`TravelRoutingPrompt`) that satisfies items 4 and
5 together — see Decisions log for why they collapse into one feature, not two.

Same phase-gate discipline as `AGENTOS_PROACTIVE_LAYER_PLAN.md`/`AGENTOS_F34_DEVICE_PLAN.md`:
don't start the next phase until the current one is real-hardware-verified, not just
compiling clean.

---

## Phase 0 — Connector primitives

**Why:** `open_navigation` and `TravelRoutingPrompt` both depend on the same three raw
API calls; building them once, independently testable, avoids duplicating HTTP/parsing
logic across the tool and the proactive feature.

Tasks:
1. New package `agentos-android/app/src/main/java/com/agentos/app/travel/`, following
   the exact convention every existing connector in this codebase already uses (raw
   `HttpURLConnection` + `org.json.JSONObject`, suspend functions wrapped in
   `withContext(Dispatchers.IO)`, a pure top-level `parseXxx(json: String)` kept outside
   the class body for JVM-testability without Android/network deps, degrade to
   `null`/`emptyList()` on any failure — never throw to the caller, same shape
   `ArchiveOrgConnector`/`CallerIdConnector` already establish).
2. `LatLng.kt` — trivial shared `data class LatLng(val lat: Double, val lng: Double)`.
3. `GeocodingConnector.kt` — `suspend fun geocode(query: String): LatLng?` against
   `nominatim.openstreetmap.org`. Free, **no API key**. The public instance's own usage
   policy caps requests at 1/sec and *requires* a real, descriptive `User-Agent` header
   identifying the app (not a bare HTTP-library default) — set this explicitly on every
   request, it's a policy requirement, not an optional nicety. Trivially respected at
   this app's real personal-use volume (checking a handful of calendar events, not bulk
   geocoding).
4. `RoutingConnector.kt` — `suspend fun estimateRoute(origin: LatLng, destination: LatLng): RouteEstimate?`
   (`RouteEstimate(durationSeconds: Int, distanceMeters: Int)`) against the public OSRM
   router at `routing.openstreetmap.de/routed-car`. Free, **no API key**. Same
   respectful-personal-use-volume reasoning as geocoding (same OSM ecosystem, same kind
   of public demo-server courtesy).
5. `TrafficConnector.kt` — `suspend fun currentConditions(point: LatLng): TrafficConditions?`
   (`TrafficConditions(currentTravelTimeSeconds: Int, freeFlowTravelTimeSeconds: Int, currentSpeed: Int, freeFlowSpeed: Int)`)
   against TomTom's real Flow Segment Data API. Free tier (2,500 req/day, no credit
   card), but **does need a real registered API key** — same `BuildConfig` key-management
   convention as `JAMENDO_CLIENT_ID`/`PIXABAY_API_KEY`/`NUMVERIFY_API_KEY`/
   `SPOTIFY_CLIENT_ID` (`agentos-android/app/build.gradle.kts`: read from gitignored
   `local.properties`, default `""`, every call site blank-guarded before firing — a
   blank key means this connector silently returns `null`, exactly like Jamendo/Pixabay/
   Numverify already do when unconfigured). New `MAPS_TRAFFIC_API_KEY` property.
6. No manifest or `network_security_config.xml` changes — all three are plain HTTPS
   (`INTERNET` is already unconditionally granted app-wide; the existing cleartext
   exception is scoped only to Numverify's HTTP-only endpoint and stays untouched).

**Gate:** each connector's real HTTP call verified against the live public API from a
throwaway JVM/adb test (a real geocode of a real address, a real route between two real
coordinates, a real traffic read for a real point) before wiring either consumer below —
same "prove the raw connector works before building on it" discipline
`ArchiveOrgConnector`'s own real-hardware verification history already sets. **Requires
the user to register a free TomTom developer account and supply `MAPS_TRAFFIC_API_KEY`
in `local.properties` first** — the one prerequisite this whole plan has outside pure
coding, same one-time step every other keyed connector here already required.

**Status (2026-09-16): Gate passed for Nominatim and OSRM** — both verified directly
against the live public APIs via `curl`, real JSON shapes matched `parseGeocodeResult`/
`parseRouteEstimate` exactly. **`TrafficConnector` gate not yet passed** — the user has
not yet registered a TomTom developer account, so `MAPS_TRAFFIC_API_KEY` is still blank
in `local.properties` and `TrafficConnectorTest` verifies only against a documented,
not a live-captured, response shape. The connector degrades to `null` in this state, same
as every other unconfigured keyed connector in this app — Phases 1/2 proceeded anyway
since nothing downstream requires traffic data to be present.

---

## Phase 1 — `open_navigation` tool

**Why:** gives both `TravelRoutingPrompt`'s SUGGEST card and a direct voice command
("navigate to the gym") a real action to hand off to — and needs no new core-engine
concept to do it (see Decisions log on why no "Handoff" terminal state is needed).

Tasks:
1. `OpenNavigationExecutor.kt` (in `travel/`) — resolves+launches a `geo:`/
   `google.navigation:` `ACTION_VIEW` intent with the target lat/lng (and an optional
   label), letting Android's own chooser pick whatever maps app is installed — same
   "let the OS resolve it" precedent the Dialer-role work's `tel:`/`ACTION_DIAL` intents
   already established, not a hardcoded Google Maps package dependency. Follows the
   exact existing prior-art shape for "launch an external Activity as the tool's real
   action" that `SetTimerExecutor`/`CancelAlarmExecutor`/`BluetoothOnExecutor` already
   use: `resolveActivity()`-guard, `startActivity()`, report `ToolOutcome.Success` once
   the intent resolves and launches — honest about not confirming what happens *after*
   handoff, same honesty limit every one of those existing tools already documents for
   itself.
2. `ToolNames.OPEN_NAVIGATION` = `"open_navigation"` (params: `lat`, `lng`, `label`).
   `ToolCatalog` entry: `Reversibility.REVERSIBLE`, `BlastRadius.SELF_ONLY`,
   `AuthLevel.SILENT`. Reasoning: opening an app is low-stakes and fully reversible
   (closing it undoes everything, nothing was sent/said/dialed); when reached via a
   SUGGEST card the user's own Approve tap already is the real confirmation, same
   reasoning `ParkingSpotMemory`'s `save_parking_spot` SILENT tier already documents for
   itself; when reached by direct voice command, opening a map for directions is no
   more consequential than any other SILENT read/navigation-adjacent tool already in
   the catalog.
3. New classifier rule ("navigate to X" / "directions to X" / "how do I get to X") in
   `RuleBasedIntentClassifier.kt` and a matching `TaskGraphBuilder` case — resolves the
   spoken place name via `GeocodingConnector` (a new `resolve_place`-shaped internal
   node, mirroring how `resolve_contact` resolves a spoken name before `make_call`)
   before handing coordinates to `open_navigation`.
4. Register in `NativeToolExecutors.kt`; `describe()`/`successSummary()` entries in
   `ToolExecutorAdapter.kt`.
5. New debug hook in `HardwareAuditDebugReceiver.kt` (+ debug manifest) running a real
   classify→plan→execute pass for "navigate to a real, nearby address" — same pattern
   every other voice-command feature's own debug hook already follows.

**Gate:** a real voice/text "navigate to X" command genuinely opens a real maps app on
the real F34 with the correct destination, verified on-device, not just compiling clean.

**Status (2026-09-16): Gate passed.** Verified on the real F34 for multiple real
addresses (Eiffel Tower, Statue of Liberty, Connaught Place Delhi), each opening Google
Maps at the correct coordinates with the correct place label. Found and fixed a real
Android 11+ package-visibility bug along the way: `Intent.resolveActivity()` from
AgentOS's own process couldn't see Maps as a `geo:` handler without an explicit
`<queries>` declaration in the main manifest, even though Maps genuinely supports it
(independently confirmed via `adb shell cmd package query-activities`, which bypasses
this restriction) — fixed by adding a `<queries>` entry, mirroring the existing
`SET_ALARM`/`DISMISS_ALARM`/Health Connect entries already there. (One first-launch
artifact, not a bug: the very first real Maps launch showed its own first-run
permission dialog and lost the deep-link target, falling back to Explore — confirmed
transient by retesting once Maps already had permission.)

---

## Phase 2 — `TravelRoutingPrompt` (items 4 + 5 together)

**Why:** the actual proactive feature the whole layer exists to unblock. Reads
calendar → geocodes the location → estimates a traffic-aware route → proposes a
"leave by" SUGGEST card whose Approve action is `open_navigation`.

Tasks:
1. New `agentos-android/app/src/main/java/com/agentos/app/proactive/TravelRoutingPrompt.kt`,
   following the exact `ParkingSpotMemory`/`DayAheadSchedulePrompt` shape: build a real
   `TaskGraph`, hand it to `ScheduledIntentScheduler.proposeNow(...)` with a `Domain`, a
   `category` (for the existing per-category mute store), and a human-readable
   `description` — this is the **entire integration surface** with the existing
   proactive/SUGGEST infrastructure. The Room table (`ScheduledIntentEntity`), the sweep
   worker, the `SuggestionsSummary` card, and the Approve/Dismiss wiring in
   `AgentOSScreen.kt` are all already-shared infra — zero new UI code needed, the same
   conclusion tracing `ParkingSpotMemory` end to end already confirmed for every
   SUGGEST-tier feature in this app.
2. Logic: read upcoming events via the existing `CalendarReadExecutor` (its `location`
   field is **already queried and returned today** —
   `CalendarContract.Instances.EVENT_LOCATION` — zero changes needed to that executor)
   for events with a non-blank location inside a lookahead window (e.g. next ~3 hours).
   For each such event without an already-pending suggestion (dedup key: `category` +
   the event's own id, mirroring how `ParkingSpotMemory` avoids re-proposing), geocode
   the location (`GeocodingConnector`), read the device's current position (reusing
   `GetLocationExecutor`/`SensorFusionService`'s existing `LocationContext` — no new
   location capability needed), get a static route estimate (`RoutingConnector`) and
   current traffic conditions for it (`TrafficConnector`), and — only if the event is
   soon enough that departure timing actually matters — propose a card like *"Leave by
   3:40pm to make it to Dentist appointment on time (15 min drive, heavier traffic than
   usual)"*, `TaskGraph` = one `open_navigation` node with the geocoded coordinates.
3. **Trigger cadence — a real, new decision, not reused as-is from any existing
   feature:** `DayAheadSchedulePrompt`'s once-per-day-at-first-unlock check is too
   coarse — "leave now" is time-sensitive throughout the day, not just at first unlock.
   Register a new periodic check the same way `ScheduledIntentSweepWorker` already
   registers its own periodic `WorkManager` job (same package, same pattern), firing
   every ~15-20 minutes. Real request volume stays low regardless (a handful of
   upcoming located events at any given time, not continuous polling).
4. New debug hook to directly trigger `TravelRoutingPrompt`'s own check on demand
   (same "direct trigger, don't wait for the real periodic timer" convenience every
   other proactive feature's own debug hook already provides), plus a debug action to
   create a real test calendar event with a real, nearby address for repeatable
   real-hardware verification.

**Gate (HUMAN CHECKPOINT):** real F34 hardware — a real calendar event with a real,
geocodable address, close enough in time to trigger the check; confirm the real SUGGEST
card appears with a plausible leave-by time and traffic-aware framing, and that tapping
Approve genuinely opens real turn-by-turn navigation to the right place. Marked HUMAN
CHECKPOINT (not just a hardware pass) because the *quality* of the "leave by" framing —
is the lead time sensible, is the traffic language honest about what "heavier than
usual" actually means — needs a human read the same way the prescription/workout
proactive features already required one for their own output-quality gates.

**Status (2026-09-16): PASSED — full happy path real-hardware-verified.**
`TravelRoutingPrompt` is built and wired into `ScheduledIntentSweepWorker`'s existing
15-minute cadence (a deliberate improvement over this plan's original "register a new
periodic WorkManager job" — mirrors `MedicationScheduleSweep`'s own documented reasoning
for piggybacking instead of adding a second periodic job). The leave-by/traffic-note
decision logic is extracted into a pure `computeLeaveByPlan()` function and covered by
`TravelRoutingPromptTest` (no-traffic fallback, normal traffic, >15%-over-free-flow
"heavier than usual" threshold, custom arrival buffer).

**Correction to an earlier diagnosis in this same doc:** this status note originally
recorded "no GPS/fused location fix obtainable on the device this session" as an
unfixable device/OS-level environmental gap, after extensive troubleshooting (toggling
location mode, restarting Play Services, multiple background polls). **That diagnosis was
wrong, found and corrected the same day (2026-09-16, later session).** The real cause:
`SensorFusionService` — the only thing that ever populates `AgentContextRepository`'s
`location` field — is started exclusively from `MainActivity.onCreate()`
(`app/src/main/java/com/agentos/app/MainActivity.kt:428`). All real-hardware testing that
session was driven purely via `adb shell am broadcast` directly at debug
`BroadcastReceiver`s, which never launches `MainActivity` — so `SensorFusionService` was
never actually running, and `AgentContextRepository.current().location` was always `null`
for a structural reason, not a hardware/OS one. Confirmed via `adb shell dumpsys activity
services com.agentos.app` (no `SensorFusionService` entry) and `adb shell dumpsys
location` (no `com.agentos.app` listener registered on any provider) *before* any fix was
attempted. Once `MainActivity` was launched for real
(`adb shell monkey -p com.agentos.app -c android.intent.category.LAUNCHER 1`),
`SensorFusionService` started, a real fused-location fix arrived within seconds, and every
previously-"blocked" real-hardware gate in this doc that depended on it passed
immediately on retest. **Lesson for future real-hardware verification of any
location-dependent feature: confirm `SensorFusionService` is actually running first**
(`adb shell dumpsys activity services com.agentos.app | grep SensorFusionService`), or
simply launch the app once before broadcast-testing — don't assume a debug broadcast
receiver implies the rest of the app's runtime is alive.

A second, real, independent bug was found and fixed during this retest:
**`RoutingConnector` got a real `HTTP 403` from `routing.openstreetmap.de`** with
Android's own default `HttpURLConnection` User-Agent, while the identical URL succeeded
from a desktop `curl` (default UA `curl/x.x.x`). Fixed by adding the same descriptive
`User-Agent` header `GeocodingConnector` already sends for Nominatim
(`"AgentOS/${appContext.packageName} (on-device personal agent)"`) — the same
public-instance identification courtesy turned out to matter for OSRM too, not just
Nominatim. `RoutingConnector` now takes `appContext` again (removed as "unused" earlier
in Phase 0, before this was known).

With both fixed, `TEST_TRAVEL_ROUTING_PROMPT` produced a real SUGGEST card end to end:
*"Leave by 6:48 pm to make it to AgentOS travel routing test on time (18 min drive)"* for
a real geocoded destination (Lalbagh Botanical Garden, Bangalore), with correct
coordinates. `MAPS_TRAFFIC_API_KEY` is still not configured, so the traffic-aware
"heavier than usual" framing itself remains unverified against the live API (it degrades
to the static OSRM estimate, exactly as designed) — that one dependency is still real and
still open, unrelated to either bug above.

---

## Decisions log

- **Item 10 excluded, not deferred-with-no-reason:** see the header section above — this
  is a considered no-go given the real state of available APIs today, not a "still
  blocked, revisit later" placeholder. Re-litigate only if a real, specific merchant
  integration becomes available.
- **Items 4 and 5 are one feature, not two:** "leave-now alerts" is item 4's own
  proposal computed with a traffic-aware ETA instead of a static one. Since the traffic
  API is being integrated regardless (it's needed for a *good* leave-by estimate
  either way), building two separate proposal generators would be pure duplication.
- **No new "Handoff" `TaskGraph`/`ExecutionOutcome` terminal state:** item 10's own
  bullet named this as a requirement, but that requirement came from needing to hand off
  a real *purchase transaction* — out of scope now that item 10 itself is. What items
  4/5 need (launch an external app as the plan's final real action) already has direct
  prior art at the `ToolExecutor` level (`SetTimerExecutor`/`CancelAlarmExecutor`/
  `BluetoothOnExecutor`, and the dead-but-precedented `SpotifyConnector.playQuery`) —
  extending that existing, proven shape for `open_navigation` is simpler and more
  consistent than inventing new execution-engine surface for this plan alone.
- **All three new connectors are OSM-ecosystem-first, not Google-first:** Nominatim/OSRM
  need no registration, no key, and no billing setup at all — a meaningfully lower bar
  than any Google Maps Platform API, and consistent with every other zero-key connector
  already in this codebase (archive.org, IPTV). TomTom is the one exception (needs a
  real key) because no free, keyless *live traffic* data source was found anywhere —
  traffic data is inherently a real-time, infrastructure-heavy product no purely open
  dataset can substitute for.
- **`requiresNetwork` in `ToolCatalog` is metadata only, not a gate:** confirmed via
  code search that nothing in `SafetyEvaluator`/`TaskGraphExecution`/the scheduler
  currently branches on it — set it `true` on `open_navigation` for consistency with
  every other network-dependent tool, but don't assume it changes runtime behavior; if
  a real "skip proactive checks while offline" behavior is ever wanted for
  `TravelRoutingPrompt`, that's new logic, not something flipping this flag gets for
  free.


## 2026-11-09 — TomTom routing, traffic insights, Google Maps hand-off

- The TomTom key also covers the **Routing API**: live routes with alternatives, usual-for-this-time and free-flow drive times, jam sections, and predicted times for future starts (`departAt`).
- `TomTomRoutingConnector` now drives the trip preview and the new `traffic_insights` tool. OSRM + flow-segment stays as the fallback when there's no key.
- Navigation and the live traffic map hand off to Google Maps by intent. There's no SDK and no key. Ilan asked for it, and it falls back to `geo:` when Google Maps isn't installed.
- Details: `AGENTOS_FEATURE_BACKLOG.md` › "Traffic insights, best time to leave, faster routes, Google Maps hand-off".
