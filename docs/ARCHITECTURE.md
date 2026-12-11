# AgentOS — Architecture decisions (2026-07-10, last updated 2026-12-10)

> **Current state (2026-12-10).** This file is a decision log: sections 1–5 are kept as
> written, with their own update notes, and section 6 lists the standing decisions made
> since. For what's shipped and open, see `AGENTOS_BACKLOG_OVERVIEW.md`. In short: one
> native Android app (`agentos-android/`, `:core` + `:app` + `:llama`), 108 tools, run as
> Device Owner on a Samsung Galaxy F34 5G over wireless ADB, built with `./gradlew` and
> installed with `adb`. CI builds and unit-tests every push; Firebase Test Lab is
> supplementary.

Revisions to the plan in the design deck (`AgentOS Deck.dc.html`), made necessary
by a change in available hardware/tooling. These are decisions, not aspirations —
they constrain how the repo is built and tested going forward.

> **Update (2026-07-14 reconciliation):** Section 1's "no local laptop" premise was
> specific to the Claude Code *web* session that wrote this doc — it had no device or
> local machine. A separate, later session had a real laptop with Android Studio, the
> SDK, and an emulator fully installed and verified, and built Layer 2 (Native
> Capabilities) there: 10 real `ToolExecutor`s (telephony, SMS, contacts, calendar,
> alarms, notifications, location, camera OCR) plus `SensorFusionService`. The two
> lines of work have since been merged: this doc's `core/` (classify → plan → safety →
> execute → synthesize) and `android/` (Compose UI) moved into `agentos-android/` as
> the `:core` and `:app` Gradle modules, and `core/`'s simulated tool backends
> (`tools/DefaultTools.kt`/`ContactBook.kt`) were replaced by the real executors via
> `com.agentos.app.orchestration.ToolExecutorAdapter`. Local Android Studio dev is now
> the primary path (`agentos-android/` builds and runs directly); CI and Firebase Test
> Lab (section 2) remain valid as supplementary automated verification, not the only
> way to build. Sections below describe the pre-merge state and are kept for history —
> path references (`core/`, `android/`, `app/`) now mean `agentos-android/core/`,
> `agentos-android/app/`, and `docs/arch-viewer/` respectively. Six of the original
> "six basic mobile-native domains" below — media (send_media), settings
> (change_setting), and camera (capture_photo/record_video) — had no real executor and
> were dropped rather than kept simulated; the classifier now covers exactly the tools
> with a real Layer 2 executor (see `agentos-android/core/src/main/kotlin/com/agentos/
> core/classify/RuleBasedIntentClassifier.kt`).

## 1. Development happens entirely on cloud/web via GitHub

No local laptop is assumed. All work is done through Claude Code on the web
against this repository; verification that can't run in that sandbox (Android
SDK builds, device tests) is pushed to GitHub Actions, which has unrestricted
network access. Concretely:

- `core/` (plain Kotlin/JVM) builds and unit-tests in the sandbox directly —
  no Android SDK dependency.
- `android/` cannot be compiled in the sandbox (`dl.google.com` / Gradle
  distribution hosts are not reachable there) — it's built and tested in
  `.github/workflows/ci.yml` instead, where the runner has full internet
  access and the Android SDK preinstalled.
- Gradle wrapper binaries can't be generated in the sandbox either (same
  network restriction), so CI uses `gradle/actions/setup-gradle` to provision
  a pinned Gradle version rather than relying on a checked-in wrapper jar.

## 2. Cloud device: Firebase Test Lab replaces the physical Samsung M53 5G

The design targeted a physical Samsung M53 5G for Phase 1/2. That device is no
longer available, so device-level verification (installing the APK, running
instrumented UI tests, capturing screenshots/video of the intent flow) moves to
**Firebase Test Lab**, driven from `.github/workflows/firebase-test-lab.yml`.

- Requires two repo secrets to activate: `GCP_SA_KEY` (a GCP service account
  JSON key with the Firebase Test Lab API enabled) and `FIREBASE_PROJECT_ID`.
  Until those are added, the workflow is a documented no-op.
- The workflow builds `app-debug.apk` + `app-debug-androidTest.apk` from
  `android/` and runs them against a device model chosen to approximate the
  M53 (mid-range, Android 13+) — pick the closest real match from
  `gcloud firebase test android models list` once the project is set up, and
  update the `--device` flag in the workflow.
- This is a *test/verification* surface, not a redesign of the product: the
  on-device AI runtime (Gemma 3 270M, Whisper, Piper TTS) is still meant to run
  on-device in later phases; Firebase Test Lab just gives us a real Android
  device to install and drive the APK on on-device without owning the hardware.

## 3. Prototype phase, trimmed scope

Phase 2 ("Prototype") in the deck listed: external ride/food connectors,
multi-agent parallel execution, vision, OTA updates, and UPI payments. Given
the hardware/tooling change, that's deferred. The immediate build target is
the **core loop only**:

```
capture → classify + route → build task graph → evaluate safety → execute → synthesize
```

with **one real external connector** (a ride-hailing style API) as the single
proof point that the orchestration layer can call out past its own process —
not the full multi-connector, multi-agent, vision, payments, OTA surface.

Deferred to a later phase: vision/camera understanding, UPI payments +
biometric payment gate, OTA update mechanism, multi-agent parallel execution,
additional connectors beyond the one proof point.

### What this means for the current code

- `core/` now implements the real pipeline end to end — `classify/`
  (rule-based classifier), `planning/` (intent → task graph), `tools/` (the
  registry + simulated tool backends), `safety/` (gate evaluation), and
  `execution/` (the resumable task-graph executor) — orchestrated by
  `AgentFlowController`. It covers six basic mobile-native domains: telephony
  (call), messaging (text), media (share photo/video), clock (alarm/timer),
  settings (toggle a setting), and camera (capture photo/record video).
  Contact resolution and the tool backends are in-memory simulations (see
  `tools/ContactBook.kt` / `tools/DefaultTools.kt`) standing in for real
  Android APIs (telephony, `SmsManager`, `CameraX`, `ContactsContract`, etc.) —
  swapping those in later doesn't require touching the classifier, planner,
  safety evaluator, or executor, since they all depend only on the `Tool`
  interface.
- `android/` drives this engine through a free-text `IntentBar`, suggestion
  chips for each domain, and generic clarify/confirm/result UI (no longer
  hardcoded to CALL/ALARM) — see `ui/screen/AgentOSScreen.kt`.
- Still simulated / not yet done: the actual Android-native tool
  implementations (real telephony, SMS, camera, settings, contacts APIs), the
  on-device AI runtime (Gemma 3 270M, Whisper, Piper TTS) for real speech
  capture and LLM-path classification, and the one real external connector
  called out in the trimmed Prototype scope above.
- `app/` (the Vite/React app) is the architecture-visualization deck, not the
  product UI — it stays as reference/demo material.

## 4. `device_profile.json` — locked pattern (2026-08-19)

Per-device hardware-capability config, standing architecture decision from
`AGENTOS_F34_DEVICE_PLAN.md` Phase 3: the AI Runtime and Native Capabilities
layers read a device's actual measured capabilities from
`assets/device_profiles/<model>.json` (`DeviceProfileRepository`,
`agentos-android/app/src/main/java/com/agentos/app/device/`) rather than
hardcoding a single hardware profile, or rediscovering the same facts
implicitly at runtime scattered across multiple call sites. Same tier as the
"uniform two-stage classify→route" and "fail-closed NoCapability routing"
decisions below — a standing principle, not a one-off implementation detail.

Deliberately minimal schema (five fields, matching the original locked
decision exactly — resist adding more for capabilities no device has yet):
`version`, `deviceModel`, `aiDelegateId`, `sensorChannels`, `cameraProfileId`,
`ramCeilingMb`. `DeviceProfileRepository` matches on `Build.MODEL`
(normalized — Samsung reports this device as both `"SM-E346B"` and
`"SM_E346B"` depending on the source, confirmed via real hardware, not
assumed), falling back to `device_profiles/default.json` for any unrecognized
device rather than crashing or refusing to return a profile.

F34's real profile (`device_profiles/sm_e346b.json`) is populated from
AGENTOS_F34_DEVICE_PLAN.md Phase 2's actual measured hardware audit, not
placeholders: `aiDelegateId: "cpu"` (NNAPI has no backend in this project's
vendored llama.cpp at all — confirmed via the upstream feature-request issue,
not assumed; the Vulkan GPU path hit a real, still-open build blocker) and
`sensorChannels` deliberately omits the barometer (F34 has none, confirmed via
`SensorManager.getDefaultSensor` returning null on real hardware).

First real (not just theoretical) consumption point: `SensorFusionService`'s
`registerSensors()` — which sensors to even attempt registering is now driven
by the profile's `sensorChannels` list instead of a hardcoded call to
`registerIfAvailable` for every sensor type and relying on its runtime
null-check to silently no-op on ones a given device lacks. AI Runtime
(`GemmaIntentClassifier`/`Qwen3IntentClassifier`/etc. at the time; since 2026-11-03
the only one is `Qwen2VlIntentClassifier`) doesn't yet have a
real branch point to wire `aiDelegateId` into — every device today runs the
one and only code path (CPU) — so it isn't force-wired there; the field
exists and is populated with real data so that whenever a real acceleration
path is unblocked, it's a config change here, not a hardcoded assumption
newly scattered through the AI Runtime.

## 5. F34 (SM-E346B) is the validated primary test device (2026-08-20)

Section 2 above is historical — written when there was no physical device at
all and Firebase Test Lab stood in for the (no longer available) Samsung M53
5G. That's no longer the situation: `AGENTOS_F34_DEVICE_PLAN.md` documents a
real Galaxy F34 5G (model `SM-E346B`, serial `<serial>`) bring-up across
five phases, all complete, and it's now the actual validated device this repo
targets — not a stand-in, not a cloud proxy.

- **The OS-layer implementation is Device-Owner-provisioned kiosk mode, not
  LineageOS/Magisk.** The original vision's bootloader-level OS replacement
  (a LineageOS fork + Magisk root, giving the AI runtime NNAPI/NeuroPilot NPU
  access) is confirmed infeasible on this unit — OEM Unlock was removed
  fleet-wide starting with One UI 8 (which this unit runs), with no known
  public bypass (`AGENTOS_F34_DEVICE_PLAN.md` Phase 0). `DevicePolicyManager`
  Device Owner mode — launcher takeover, lock-task kiosk lock, silent
  permission grants, all verified working and surviving a reboot on real
  hardware — is the closest achievable simulation of "AgentOS *is* the OS"
  without root or an unlocked bootloader, and is the real, current OS-layer
  implementation this repo targets. A real consequence of this pivot: NPU
  acceleration (NNAPI NeuroPilot) is off the table entirely, not just for
  F34 — the vendored llama.cpp has no NNAPI backend at all (confirmed against
  an open upstream feature request, not assumed), so every AI Runtime
  classifier runs CPU-only (`device_profiles/sm_e346b.json`'s
  `aiDelegateId: "cpu"`, §4 above) regardless of bootloader state.
- **Firebase Test Lab and F34 now serve different, non-overlapping purposes,
  not one replacing the other.** Test Lab (`firebase-test-lab.yml`) is a
  generic cloud device for broad instrumented-test coverage independent of
  any specific hardware — useful, but it cannot provision Device Owner status
  (needs a physical device with zero accounts, `adb shell dpm
  set-device-owner`, and a specific no-account setup sequence — see
  `DEVICE_OWNER_SETUP.md`), cannot exercise real telephony/SMS/incoming-call
  hardware, and isn't the real SM-E346B chipset/sensor set. Anything
  depending on those — kiosk-containment checks, the incoming-SMS/call
  receivers, real make_call/send_sms, the full `Phase4EndToEndValidationTest`
  suite — only runs against the real, physical F34.
- **CI (`ci.yml`) builds and unit-tests on every push** (`:core:test
  :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest`) —
  this catches compile errors and JVM-testable logic regressions
  automatically, but does not and cannot exercise F34-specific hardware
  behavior; GitHub-hosted runners have no physical device access. Per
  `AGENTOS_F34_DEVICE_PLAN.md` Phase 5's own framing, Device Owner
  provisioning isn't CI-automatable in the usual sense — this is a deliberate
  scope boundary, not an oversight, and is why F34 hardware validation stays
  a documented manual/local step rather than something faked into looking
  automated.
- **The single build and test commands the Phase 5 gate asked for**, run from
  `agentos-android/` with F34 as the sole connected device (`adb devices -l`
  first, per `AGENTOS_F34_DEVICE_PLAN.md` Phase 0's serial-not-model-string
  caution if more than one device could ever be connected):
  - Build + install: `./gradlew :app:installDebug`
  - Full validation suite: `./gradlew :app:connectedDebugAndroidTest` — runs
    every instrumented test class, including `Phase4EndToEndValidationTest`.
    make_call/send_sms (the only two scenarios with a real outward side
    effect) are skipped by default; see that file's kdoc for the explicit
    opt-in flag and why standing authorization from one run doesn't carry
    into the next.

## 6. Standing decisions since 2026-08-20

Each is recorded in detail in the doc named; this is the one-line index.

- **Qwen2-VL-2B is the only on-device LLM** (2026-11-03), used for both intent
  classification fallback and prescription reading, with a prompt cache on disk and a
  mapped vision projector. Rule-based classification still answers first.
  (`AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md`, `agentos-android/llama/README.md`)
- **Health data is AgentOS-owned; no Health Connect** (2026-11-04). Trackers connect over
  open BLE. The Noise watch protocol was decoded once and NoiseFit is never a runtime
  dependency. (`AGENTOS_HEALTH_FITNESS_PLAN.md`)
- **No AI photo post-processing** (2026-11-04). Photos are improved through hardware
  controls only (ISO, shutter, focus, WB, flash). (`AGENTOS_CAMERA_PLAN.md`)
- **The confirm sheet follows each tool's real reversibility** (2026-12-03, PR #42).
- **Prescriptions ask for dosing they can't read and never guess it** (2026-12-04, PR #47).
- **Security baseline** (2026-12-04, PR #50):
  - debug receivers require `android.permission.DUMP`;
  - no real phone numbers in the repo (the test number is in `local.properties`);
  - `allowBackup=false` and no device-transfer extraction;
  - no cleartext HTTP at all (Numverify removed, `caller_id_lookup` on-device);
  - automatic texts to unknown callers are opt-in and rate-limited.
- **Food ordering, if built, goes through Swiggy Builders Club** (2026-12-04, plan only,
  open PR #44); ONDC and Zomato were ruled out.
