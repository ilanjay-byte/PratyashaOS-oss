# AgentOS — Health & Fitness Capability

**Decision (2026-11-04, Ilan):** AgentOS owns its health data end to end. No Health Connect,
Samsung Health or Google Fit dependency. Trackers connect only through open Bluetooth standards.
Health Connect was removed from the app (dependency, manifest permission, consent launcher,
`HealthConnectSleepReader`).

Why: (1) a standalone AgentOS has to ship its own health store anyway; (2) on the F34 the Health
Connect permission screen still self-dismisses (~100ms, empty grant set) even on the release
Android 16 build `BP2A.250605.031` — re-tested 2026-11-04, lock-task ruled out
(`mLockTaskModeState=NONE`), root cause unknown; (3) proprietary tracker apps would make the
open-source-only rule impossible to keep.

## The six goals → what's built

| # | Goal | Built | Where |
|---|---|---|---|
| 1 | Select a workout, or auto-identify it | "start a run" / "start a workout" (auto) / "stop my workout". Auto-detect = step cadence from persisted step-counter rows (≥140 spm run, ≥100 brisk walk) | `WorkoutSession`, `WorkoutSessionService`, `core/health/WorkoutAutoDetector` |
| 2 | Connect a fitness tracker | Standard Bluetooth Heart Rate Service (0x180D/0x2A37) scan, remember, stream into a recording; avg/max HR + RMSSD saved | `HeartRateMonitorClient`, `core/health/HeartRateMeasurement`; Noise watch connector (below) |
| 3 | Recovery-aware next workout | Readiness 0–100: session-RPE load, ACWR (≥14 days history), hours since last hard session, consecutive days | `core/health/RecoveryModel` |
| 4 | Sleep-aware | Phone-only sleep estimate (screen on/off + steps, brief wake-ups merged) or a logged night ("I slept 6 hours") — logged wins | `core/health/SleepEstimator`, `SensorFusionService` screen receiver |
| 5 | Workouts toward goals from activity | Goals (WHO/ACSM weekly targets), weekly progress, favourite cardio type from history, beginner cap, MODERATE-day shortening | `core/health/WorkoutRecommender`, `FitnessProfileStore` |
| 6 | Plan adjusted for medical history | Drug-class table (~70 generics + Indian brands) → precaution flags. Conservative-only (cap intensity / exclude types / add caution), user-confirmed SUGGEST card after a medication schedule is approved, disclaimer on every card, fuzzy (OCR-typo) matches labelled | `core/health/MedicationPrecautions`, `HealthPrecautionProposer` |

Voice tools (10, `ToolCatalog` now 80): `start_workout`, `stop_workout`, `log_workout`,
`log_sleep`, `workout_recommendation`, `fitness_progress`, `set_fitness_goal`,
`connect_heart_rate_monitor`, `confirm_health_precaution` (SUGGEST-card payload),
`clear_health_precautions` (the only CONFIRM-gated one — health data, explicit delete).

Daily card: `WorkoutRecommendation` — after 06:00, once a day, from both `MainActivity.onCreate`
and the 15-min `ScheduledIntentSweepWorker` (onCreate alone rarely re-runs on the Device-Owner
home app). Approving a workout card **starts recording that workout**; a rest-day card opens the
full recommendation.

Storage: Room v9 adds `workout`, `sleep_log`, `screen_event` (10-day retention),
`health_precaution`. **Real 8→9 migration** (SQL copied from Room's exported
`app/schemas/.../9.json`); schema export is now on for future migrations.

## Noise watch connector (2026-11-05)

The user's Noise Pulse Go Buzz (`Pulse Go Buzz_80FA`, fw 1.2.2) advertises 0x180D but doesn't implement it.
Its proprietary protocol was decoded once from the SDK bundled in NoiseFit 5.4.8 (`com.zhapp.ble`).
AgentOS now talks to the watch directly; NoiseFit is not a runtime dependency.

- **Protocol** (`core/health/noise/NoiseProtocol.kt`, JVM-tested against captured replies):
  - service `16186f00-…`: write on `6f02`, replies on `6f01`
  - framing: `00000000<N>` header plus indexed chunks, with READY/DONE acks
  - payload: protobuf `SEWear`
  - commands: set time (48), device info (32), battery (33), history index (112), record by id (113), HR monitor get/set (214/215)
  - records: daily (24 hourly steps/distance/calories, big-endian u16), continuous HR (1 byte per 5 min, plus resting/min/max), sleep
- **Transport:** `NoiseWatchClient`, a coroutine GATT session (MTU 247, one request at a time).
- **Sync:** `NoiseWatchSync` sets the clock, then reads battery, firmware, the index, and the last 7 days' records.
  - Storage: `tracker_day` (schema v10) and `sleep_log` with source TRACKER.
  - Idempotent.
  - Read-only on the watch apart from the clock; **never binds**.
- **Tools:**
  - `connect_heart_rate_monitor` probes scan hits for the Noise service and saves the watch as a tracker, not as an HR strap.
  - `sync_fitness_tracker` ("sync my watch").
  - Background top-up at most every 2 h from the 15-minute sweep.
- **Where the data is used:**
  - `stepsToday` = max(phone, watch), never summed.
  - Sleep priority: LOGGED > TRACKER > ESTIMATED.
- **Unverified until the watch is worn:**
  - hourly step and HR values against the watch face
  - distance/calorie units (stored raw, not shown)
  - sleep timestamp units (seconds assumed; ms tolerated)
- **Open questions:**
  - Fixed 2026-11-05: the set-time offset is in **7.5-minute units** on this firmware (IST = 44). NoiseFit's SDK computes quarter-hours (22), which left the watch at UTC+2:45. Verified on the watch face. HR samples taken 15:55–16:04 IST on 2026-11-05 sit 2 h 45 min early in that day's record.
  - Resolved 2026-11-05 (user-approved): the watch shipped with HR monitoring OFF (`SESettingMenu.heartRateMonitor.mode=1`). Get is 214 and set is 215. `ensureContinuousHeartRate` switches it to AUTO / all-day and keeps the interval (5 min) and alert values. It runs only on "connect my watch", so a sync never overrides the user turning it off on the watch. HR samples began arriving right after.
  - Done 2026-11-09: the watch never fills its resting-HR field, so it's derived from the overnight low and fed into `RecoveryModel` against a 7-day personal baseline.

## Health compound demos (2026-11-05)

Each demo chains health data into another service's tool, with the usual context-merge carrying the planning node's output into the action node. All decisions are in `core/health/HealthCompoundPlanning.kt` (JVM-tested).

| Say | Graph | What decides |
|---|---|---|
| "start a run with music", "play some music for my workout" | `start_workout` → `play_workout_music` (reads the started workout's type) | `WorkoutMusic.jamendoFor`: Jamendo mood tags plus tempo bucket (run/HIIT high–veryhigh electronic, strength rock/metal, walk medium pop, yoga verylow–low ambient), popular this month, shuffled. Without a Jamendo key or results, it falls back to archive.org `collection:netlabels` genres, excluding radio shows and podcasts. Bare `subject:electronic` returned talk radio. |
| "find time for a walk today", "schedule my next workout", "block out time for a run tomorrow" | `plan_workout_slot` → `calendar_write` (CONFIRM) | Type and duration come from the readiness recommendation (a named type overrides the type). `WorkoutSlotFinder` picks the first gap at 06:30–21:00 on a 15-min boundary, with 10-min buffers around events. All-day events are ignored; it moves to tomorrow if today is full. The CONFIRM sheet now shows the time. |
| "set my alarm based on my sleep", "set a smart alarm", "when should I wake up tomorrow" | `plan_wake_time` → `set_alarm` | `WakeTimePlanner`: bedtime is now if it's after 20:00, otherwise 22:30 is assumed. Fall asleep in 15 min, then sleep 7.5 h, or 8 h if the last 3 nights averaged under 6 h (watch or estimate). The time is capped at tomorrow's first event − 75 min, and the reply says so; never under 3 h. The spoken alarm message names the first event. |

The thresholds (75-min prep, 7.5 h target, catch-up rule, day window) are first drafts and need a human checkpoint. Jamendo search uses `JAMENDO_CLIENT_ID` from `agentos-android/local.properties` (gitignored; configured on the dev machine 2026-11-05). Verified on the F34: a run played high-tempo electronic, and yoga played calm ambient. One yoga attempt fell back to archive.org, apparently a one-off failed request, and the fallback worked as designed. Only the Client ID is used; the secret is never needed.

## Verification status

| Item | Status |
|---|---|
| Core engine (recovery, recommender, precautions, sleep estimator, auto-detect, HR parser) | 26 JVM tests; `:core` 305/305, `:app` 228/228 |
| Classifier + planner (incl. collisions: "text X saying let's start a run" stays send_sms, bare "stop" stays stop_media) | JVM tests |
| 8→9 migration on the F34's real DB | ✅ every pre-existing table's row count preserved; v9 tables created |
| Goal / sleep log / workout log / recommendation / progress via real pipeline | ✅ F34 |
| Recording: health-type FGS (`types=0x100`), notification, duplicate-start guard, stop + save | ✅ F34 |
| BLE scan path (permission prompt → real 8s scan → honest "none found") | ✅ F34 — **connecting to a real strap unverified (no device)** |
| Precaution SUGGEST card → approve → recommendation uses it → medication disclaimer | ✅ F34 |
| `clear_health_precautions` CONFIRM sheet → delete | ✅ F34 |
| Noise watch: connect → detect protocol → set clock → battery/index/records → store, via real pipeline | ✅ F34 + real watch (data all-zero so far — not yet worn since clock set) |
| 9→10 migration on the F34's real DB | ✅ |
| Health compound demos via the real pipeline: sleep alarm set, workout slot found + CONFIRM + calendar event written, run/yoga + Jamendo mood track playing (netlabel fallback also verified) | ✅ F34 (test alarm/event removed afterwards) |
| Sleep estimate from real overnight screen data | ⏳ collecting since 2026-11-04 — check tomorrow with `HealthDebugReceiver` DUMP |
| Cadence auto-detect on a real walk/run | ⏳ needs a real walk with the phone |

Debug harness: `HealthDebugReceiver` (RUN_UTTERANCE through the real pipeline, DUMP, SEED_DEMO /
CLEAR_DEMO with `--el sinceMillis` + `--ez resetProfile`, PROPOSE_CARD, PROPOSE_PRECAUTION).

## HUMAN CHECKPOINTS (open)

1. `PrecautionFlag` class → flag mapping, caps, exclusions and every caution string
   (`MedicationPrecautions.kt`) — first draft, needs review before shipping past debug.
2. `RecoveryModel` deductions and cut-offs (READY ≥75, MODERATE ≥45; sleep <5h −40, <6h −30,
   <7h −10; hard <24h −30, <48h −15; ACWR >1.5 −30, >1.3 −10; 3+ days in a row −10).
3. Goal weekly targets (`FitnessGoal`) and the beginner cap (30 min, ≤ moderate).

## Known limits

- Sleep estimate can't tell lying awake with the phone down from sleeping, and overestimates
  if the phone is untouched all evening. Shown as "estimated from phone use".
- No barometer on the F34, so no stairs/elevation.
- Intensity of recorded non-walk/run sessions is the type default (no HR-zone intensity yet —
  needs max-HR/age, and beta-blockers make HR unreliable anyway).
- Proprietary trackers (Galaxy Watch, Fitbit, Mi Band history, Garmin history) aren't reachable
  without their apps; HR-broadcast mode on Garmin/Amazfit/Coros, chest straps, and
  open-firmware watches (Bangle.js 2, PineTime) are.
- Prescriptions give drug names only, not diagnoses; the parser could also extract the
  "Diagnosis:" line (present on every Phase D mock document) — not done.
- The precaution card only appears after a medication *schedule* is approved, not on every read.

## Next

1. Background auto-detection of unrecorded walks/runs ("looks like you walked 25 min — log it?").
2. ONNX activity model (UCI-HAR/WISDM) to recognise cycling/strength, which cadence can't see.
3. ~~Overnight HR / resting-HR baseline~~ — built 2026-11-09 (derived resting HR, baseline, readiness, `sleep_summary`).
4. ~~Compound demos~~ — built 2026-11-05 (see above). Workout music uses Jamendo mood/tempo search once a client ID is set.
5. Diagnosis-line extraction feeding the same conservative-only precaution layer.
