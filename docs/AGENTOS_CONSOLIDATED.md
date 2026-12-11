# AgentOS — Consolidated product and architecture document

As of 2026-12-10 · Markdown copy of the Claude Doc
[AgentOS — Consolidated product and architecture document](https://claude.ai/artifact/1wdfCL6gDZbCedz6ABVULP).
The Claude Doc is the editable original; regenerate this copy when it changes.

## Overview

AgentOS is an agent-based phone operating layer: the user says what they want, and an on-device agent does it across phone services, with no apps to open and no cloud. As of 10 December 2026 it runs as a native Android app with **119 tools across 15 service domains**, set up as Device Owner on a Samsung Galaxy F34 5G, with every AI model running on the phone.

| Fact | Status |
| --- | --- |
| Product form | Native Android app (`agentos-android/`, Kotlin), version 0.1.0, set up as Device Owner (launcher takeover, kiosk lock, silent permission grants) |
| Tools | 119 in the tool catalog, across telephony, messaging, clock, contacts, calendar, location, notifications, camera, media, memory, fitness, device, connectivity, web and assistant |
| AI | All on the phone: Qwen2-VL-2B (language and vision), Whisper (speech-to-text), Piper (text-to-speech), MiniLM (memory search), PaddleOCR and Tesseract (text recognition) |
| Reference device | Samsung Galaxy F34 5G (SM-E346B), Exynos 1280, about 5.5 GB usable RAM, One UI 8 |
| Cloud | None for intelligence. Network is used only for named free public services (maps, traffic, music catalogues, food database lookups) |
| Data | Stays on the phone: no cloud backup, no device-to-device transfer, no plain-HTTP traffic |
| Development | Built with Gradle and installed with adb over wireless debugging; CI builds and unit-tests every push |

The sections below cover what has been built (Features), how it fits together (Architecture), the software stack and how a person uses it (Software and user guide), what it needs to run (Hardware requirements), and what is still open (Future backlog). Figures marked "measured" come from runs on the F34; the prescription-reading results are in-sample, from one writer's handwriting.

## Features developed so far

AgentOS covers eleven capability areas with 119 tools. Its signature is compound requests: one sentence that chains several services, such as "text Priya I'm on my way and call her in 10 minutes".

### Capabilities by area

| Area | Tools | What a person can do |
| --- | --- | --- |
| Calls, messages and contacts | 31 | Call by name or number (dual SIM); answer, reject, hold, resume, mute, speaker, keypad tones; silence unknown callers; caller ID and block list (on the phone); call and message history questions; reply to the last message; send, mark read, delete threads; save, edit and delete contacts; schedule a call for later. AgentOS holds the default Dialer and SMS roles |
| Health and fitness | 17 | Start, stop and log workouts (auto-detects walks and runs); sleep log and summary; resting heart rate; BLE heart-rate monitors and the Noise watch (steps, heart rate, sleep); recovery-aware workout recommendations; goals and progress; plan a workout into a free calendar slot; sleep-aware wake time; workout music by mood and tempo; medicine-aware precautions |
| Nutrition | 10 | Body profile and daily energy target; scan a packaged-food label or barcode (Open Food Facts, then manual entry); spoken meals ("I had 2 rotis and a katori of dal") against an on-device food database (USDA plus Indian recipes); meal photos kept with the meal; portion advice from confirmed medicines and activity; Food tab |
| Prescriptions and medicines | part of Device | Photograph a prescription: OCR plus Qwen2-VL re-reading of handwriting proposes a medicine schedule. Dosing it can't read is asked, never guessed; every card ends "Check this matches your prescription." Approved schedules become alarms |
| Media | 10 | Play the user's own music files (FLAC, MP3, …), Creative Commons music (Jamendo, archive.org) by genre or free text, IPTV live TV and radio; pause, resume, stop, skip, volume, through one mini player |
| Camera and gallery | part of Device | Photo, macro, video and portrait modes, lens choice, live tips, hardware Pro controls (ISO, shutter, focus, white balance, flash); document scan to reminders, calendar card or Scans; gallery; read text from a photo |
| Maps, places and traffic | part of Device | Current location, parking spot, named places (Home, Work), frequent destinations, OpenStreetMap trip preview, live traffic, best time to leave, faster routes, hand-off to Google Maps navigation |
| Calendar, clock and memory | 7 + memory | Read and add events with dates ("add a meeting tomorrow at 5 pm"), delete events; alarms with messages, timers, next alarm; search past conversations by meaning |
| Device and connectivity | 7 + status | Bluetooth and Wi-Fi status, on/off, connect; battery and device status; read and clear notifications |
| Suggestions control | 3 | "Stop suggesting workouts", "turn … back on", "what have I muted" |
| Web browsing | 8 | AgentOS's own browser for any website: open a site by address or name, search the web (DuckDuckGo), back/forward/reload/tabs, read a page aloud, find on a page, summarize a page with the on-device model, send a page or its summary by SMS, clear browsing data. Browse and read only; plain-HTTP sites open after a warning |
| Open answers | 3 | Questions and advice answered by the on-device model, streamed sentence by sentence (no live facts, no medicine doses, caveats for health, legal and money); requests AgentOS can't do yet are said plainly and logged as feature requests |

### Proactive suggestions

AgentOS proposes actions on its own as cards that need one tap, never acting without it. All of these were verified on the F34:

- Day-ahead prompts for tomorrow's events
- Parking-spot memory
- Contact briefing before a call or meeting
- Travel routing and leave-now alerts with live heavy-traffic checks and an exact leave-by time
- Subscription watch
- Alarm messages
- Frequent-destination routing
- Medicine schedules from a photographed prescription
- Daily workout card

Cards dismissed repeatedly are muted automatically, with a toast saying how to undo it.

### Compound requests (built and verified)

- Call and save a contact; decline a call with a message; call back the last caller
- Read the last message and call back; "who called and texted me"
- Send a text and schedule a call; block a number and delete its thread
- Missed-call auto-text to unknown Indian mobile numbers (off by default, at most 3 a day)
- "Text my location"
- Calendar event → leave-now card + workout suggestion
- Workout + mood/tempo music; workout into a free slot; sleep-aware alarm
- Document → scan → medicine reminders, calendar card or Scans
- "I had … can I have dessert?"; workout ↔ food notes

### Home screen and look

- **Briefing home:** today's tiles (leave-by, steps, food, alarm), then a "Needs you" section of cards with named buttons. When nothing is pending, a Today grid and "You could ask" examples
- **Answer chips:** a medicine card missing its dosing offers tap-to-answer chips (Once a day, Twice, 3 times, 5/7/10 days)
- **Backgrounds:** plain, five public-domain photos, or the user's own photo
- **Screens:** Health (Today, Trends, Workouts, Food), Places map and **Your profile** (name, body details, goal, medicines, missed-call auto-text switch)

## Architecture

Every request runs one loop on the phone: capture → classify → plan a task graph → safety gate → execute → reply. Five layers carry it, from the screen down to the hardware.

```text
Every request runs on the phone, from voice to action

+----------------------------------------------------------------------+
| 5 · UI surface                                                       |
|   Mic and input bar, confirm sheets, Needs-you cards, Health,        |
|   Places, Profile                                                    |
|   Step 1: speak or type  ·  Step 7: reply on screen and aloud        |
+----------------------------------------------------------------------+
| 4 · Orchestration                                                    |
|   Task-graph builder, safety evaluator, 119-tool registry,           |
|   executor, Context DB                                               |
|   Step 4: plan the task graph  ·  Step 5: safety gate                |
+----------------------------------------------------------------------+
| 3 · AI runtime                              --> On-device AI:        |
|   Rules, then Qwen2-VL-2B; Whisper, Piper,      no cloud model;      |
|   MiniLM, PP-OCRv5, Tesseract                   nothing leaves       |
|   Step 2: speech to text · Step 3: classify     the phone            |
+----------------------------------------------------------------------+
| 2 · Native capabilities                     - -> External services   |
|   One executor per tool: calls, SMS, calendar,  (HTTPS, optional):   |
|   CameraX, media3, BLE, sensors                 Nominatim, OSRM,     |
|   Step 6: execute the tools                     TomTom, Jamendo,     |
|                                                 archive.org,         |
|                                                 iptv-org,            |
|                                                 Open Food Facts      |
+----------------------------------------------------------------------+
| 1 · Hardware and OS                                                  |
|   Galaxy F34 under Device Owner: launcher, kiosk lock, silent        |
|   permission grants · Exynos 1280, CPU only, 6 GB RAM                |
+----------------------------------------------------------------------+
```

A request enters at the UI, is understood in the AI runtime, planned and gated in orchestration, and carried out by native executors; only maps, traffic, music catalogues and barcode lookups ever leave the phone. The detailed diagrams are `AgentOS Layer Stack.dc.html`, `AgentOS AI Runtime.dc.html` and `AgentOS AI Runtime Pipeline.dc.html`.

### Layers

| Layer | Role | Main parts |
| --- | --- | --- |
| 5. UI surface | What the person sees and says | Jetpack Compose: Briefing home, intent bar and mic, confirm sheets, suggestion cards, mini player, Health, Places, Profile, camera and gallery |
| 4. Orchestration | Turns an intent into safe actions | `AgentFlowController`, task-graph builder, `SafetyEvaluator`, tool registry (119 `ToolSpec`s), resumable task-graph executor, result synthesis, proactive scheduler, Context DB |
| 3. AI runtime | Understands speech, text and images | Qwen2-VL-2B on llama.cpp; Whisper, Piper, MiniLM and PP-OCRv5 on ONNX Runtime; Tesseract |
| 2. Native capabilities | Does things on the phone | One executor per tool over Android APIs: telephony and `InCallService`, SMS, contacts, calendar, alarms, CameraX, MediaStore, media3/ExoPlayer, BLE, sensor fusion, location |
| 1. Hardware and OS | The device | Galaxy F34 under Device Owner: launcher takeover, kiosk lock, silent permission grants |

The code splits into three Gradle modules. `:core` is plain Kotlin with no Android dependency (classifier rules, planning, safety, execution, tool catalog), so it unit-tests on any machine. `:app` is the Android app with the executors, AI engines and UI. `:llama` is the llama.cpp JNI wrapper.

### How a request is understood

1. **Speech to text:** Whisper tiny.en turns the recording into text; silence markers are dropped.
2. **Rules first:** a rule-based classifier answers about 65% of requests instantly, with no model.
3. **Language model second:** only when the rules give up, Qwen2-VL-2B classifies the request. A grammar limits its answer to a real action name and its details. Its fixed instructions stay cached, so a warm answer takes about 2.9 s.
4. **Recovery:** if the model returns "unknown", the person gets up to three real actions to tap instead of a dead end.
5. **Task graph:** the intent becomes one or more tool calls with dependencies. Compound requests become multi-node graphs; a contact name is resolved before a call.

### Safety gate

Every tool declares whether it can be undone, who it affects (self, a third party, money) and its approval level. The safety evaluator enforces the level before anything runs:

| Level | Behaviour | Example |
| --- | --- | --- |
| Silent | Runs at once | Read the calendar, play music |
| Notify | Runs, then says so | Silent actions when the battery is below 15% |
| Confirm | Needs a tap on a confirm sheet | Make a call, send a text |
| Confirm once | The person's own tap in a live viewfinder is the approval | Read a prescription, scan a label or document |
| Confirm biometric | Needs a fingerprint or face check | Reserved for payments (none built yet) |
| Suggest | Shown as a card, runs only when tapped | Proactive suggestions, medicine schedules |
| Blocked | Never runs | Camera reading while the phone is in a pocket |

Sensor context adjusts the level: calls and texts always need confirmation while driving, and a call to a number the phone itself verifies as an emergency number skips the sheet. The confirm sheet follows each tool's real reversibility: actions that can be undone get a plain confirmation, and irreversible ones get the strong warning.

### Context DB (on-device memory)

One Room database on the phone holds conversation turns with MiniLM embeddings (memory search by meaning), scheduled intents and suggestion cards, medicine schedules, places and visits, step samples and workouts, sleep, meals and foods, captured photos and scans, subscriptions, seen messages and the block list. Memory search is a brute-force cosine scan, which is enough at one person's history size.

### External connectors

All connectors use free public services over HTTPS. Each degrades honestly when unconfigured or offline:

- **Maps and traffic:** Nominatim (geocoding), OSRM via routing.openstreetmap.de (routes), TomTom (live traffic), OpenStreetMap tiles
- **Music and media:** Jamendo, archive.org and iptv-org playlists (Spotify and Pixabay connectors remain in the code but no request reaches them)
- **Food:** Open Food Facts barcode lookup

There is no AgentOS server, and no account is needed for intelligence.

### Standing decisions

- **One on-device language model:** Qwen2-VL-2B replaced Gemma 3 270M and Qwen3-0.6B on 2026-11-03. It matched or beat both and is the only one that reads images.
- **Device Owner, not a custom ROM:** bootloader unlocking is blocked on this phone's One UI 8, so AgentOS gets OS-level control through Android's Device Owner mode.
- **CPU only:** the Exynos 1280's NPU has no working NNAPI backend for llama.cpp or ONNX Runtime, and the Vulkan GPU path is blocked.
- **Health data is AgentOS-owned:** no Health Connect, Samsung Health or Google Fit; trackers connect over open BLE.
- **No AI photo post-processing:** photos improve through hardware controls only.
- **Security baseline:** debug hooks reachable only from adb, no real phone numbers in the code, no cloud backup, no plain-HTTP traffic, automatic texts to strangers opt-in and rate-limited.
- **Open source only:** llama.cpp, ONNX Runtime, sherpa-onnx, media3, CameraX, Room; no proprietary vendor SDKs.

## Software and user guide

AgentOS is one Android app built entirely from free, open-source components except Google's location library and the unused Spotify client. It installs with `./gradlew` and `adb`, then takes over the phone as Device Owner.

### Software stack

| Component | Version | Used for |
| --- | --- | --- |
| Kotlin, Gradle, Android Gradle Plugin | AGP 9.1.1 | Language and build |
| Android SDK | compile 37, target 34, minimum 26 (Android 8.0) | Platform APIs; arm64-v8a only |
| Jetpack Compose (BOM) | 2024.09.00 | All screens |
| Room | 2.8.4 | Context DB |
| WorkManager | 2.10.1 | Background and scheduled work |
| CameraX | 1.3.4 | Camera, scanning, viewfinder |
| media3 / ExoPlayer | 1.10.1 | Music, IPTV (HLS), media session |
| osmdroid | 6.1.20 | OpenStreetMap maps |
| Play services location | 21.2.0 | Location fixes |
| llama.cpp (vendored) | release b9995 | Qwen2-VL-2B text and vision |
| ONNX Runtime | 1.22.0 | PP-OCRv5, MiniLM |
| sherpa-onnx | bundled | Whisper and Piper |
| sentence-embeddings | bundled | MiniLM tokenizer and encoder |
| tesseract4android | 4.9.0 | General text recognition |
| Kotlin coroutines | 1.8.1 | Concurrency |

### On-device models

| Model | File size | Job |
| --- | --- | --- |
| Qwen2-VL-2B-Instruct, Q4_K_M | 986 MB | Classify requests the rules miss; extract medicines; phrase workout sentences |
| Qwen2-VL vision projector, Q8_0 | 710 MB | Re-read handwritten prescription lines |
| Whisper tiny.en, INT8 | 103 MB | Speech to text (English) |
| all-MiniLM-L6-v2 | 90 MB | Memory search |
| PP-OCRv5 mobile (detect + recognize) | 21 MB | Prescriptions, document scans, food labels |
| Piper en_US-ljspeech-medium | 19 MB | Spoken replies |
| Tesseract English (tessdata_best) | 15 MB | "Read this text" scans |

Models are bundled in the APK (about 2.1 GB) and are git-ignored; each has a `download-model.sh` to run after cloning.

### Setting up a phone

1. **Factory reset** and finish setup with **no Samsung or Google account**: Device Owner can only be granted on a phone that has never had an account.
2. **Enable Developer options and debugging.** On One UI 6 and later, turn off Auto Blocker first or the debugging switch stays grey.
3. **Configure keys** in `local.properties` (all optional): `JAMENDO_CLIENT_ID`, `MAPS_TRAFFIC_API_KEY` (TomTom), `AUDIT_TEST_PHONE_NUMBER` (only for real-call tests).
4. **Download the models** with each `download-model.sh`.
5. **Build and install:** `./gradlew :app:installDebug`.
6. **Make AgentOS the Device Owner:** `adb shell dpm set-device-owner` with AgentOS's admin component. AgentOS then grants itself its permissions, becomes the launcher, and takes the Dialer and SMS roles.
7. **Reconnect over wireless debugging** each session with `adb connect <ip>:<port>`.

The full checklist is `DEVICE_OWNER_SETUP.md`. The app requests 45 Android permissions, covering calls, SMS, contacts, calendar, camera, microphone, location, Bluetooth, media, activity recognition, notifications, exact alarms and foreground services.

### Using AgentOS

**Asking for something.** Tap the mic in the input bar, speak, and tap Stop; or type. AgentOS answers on screen and out loud. Short requests work best: "call Priya", "wake me at 6:30", "how did I sleep", "play my songs", "what's traffic like to work".

**Compound requests.** Say several things at once: "text Priya I'm on my way and call her in 10 minutes".

**Approving actions.** Anything that reaches another person (a call, a text) or can't be undone opens a confirm sheet. Nothing irreversible happens without a tap.

**The home screen.** The top shows today's tiles: leave-by time, steps, food and the next alarm. Below, **Needs you** lists cards that want a decision, each with named buttons ("Set leave alarm", "Set reminders", "Not now"). When nothing is pending, the Today grid and "You could ask" examples appear; tap one to run it.

**Medicines from a prescription.** Say "scan a prescription", photograph it, and keep AgentOS open while it reads (about a minute). Check each proposed medicine card against the paper; if a dose couldn't be read, tap the answer chip. "Set reminders" creates the alarms.

**Health and food.** Open Health ("open health") for Today, Trends, Workouts and Food tabs. Say "I'm going for a walk", "log 30 minutes of yoga", "I had 2 rotis and dal", or scan a food label or barcode.

**Places and travel.** "Save this as Home", "where did I park", "open places", "best time to leave for work". Leave-now cards appear before calendar events that have a location.

**Music.** "Play my songs" shuffles the phone's music; "play Oru Kana from my phone" finds one song; "play jazz" or "play BBC radio" uses free catalogues. "Pause", "next" and "louder" work on whatever is playing.

**Your profile.** Tap the greeting (or say "open my profile") to set your name, body details, fitness goal and medicines, and to turn missed-call auto-text on or off.

**Backgrounds.** The button at the top right of the home screen picks a plain background, one of five photos, or your own.

**Fewer suggestions.** "Stop suggesting workouts", "turn workout suggestions back on", "what have I muted".

## Hardware requirements

AgentOS has been tested on one phone, the Samsung Galaxy F34 5G. The binding limits are about 1.4 GB of free RAM for the language model, an ARMv8.2 CPU with dot-product instructions, and about 4 GB of free storage. The "minimum" column is derived from that one device's measurements, not tested on others.

| Requirement | Minimum (derived) | Reference device (tested) |
| --- | --- | --- |
| Phone | Android phone that can be factory reset and set up with no account (needed for Device Owner) | Samsung Galaxy F34 5G, SM-E346B |
| OS | Android 8.0 (API 26) or later; behaviour targets API 34 | One UI 8 |
| CPU | 64-bit ARM (arm64-v8a) with ARMv8.2 dot-product and FP16 | Exynos 1280: 2× Cortex-A78 + 6× Cortex-A55 |
| NPU / GPU | Not used | APU and Mali-G68 MP4 present but unusable (no NNAPI backend; Vulkan path blocked) |
| RAM | 6 GB total, with about 1.4 GB free for AgentOS's language model while it is loaded | 6 GB variant, about 5.3–5.5 GB usable, 2.4 GB typically available |
| Storage | About 4 GB free: 2.1 GB app with models, plus model copies unpacked to app storage on first use | Capacity not recorded; 2.12 GB APK installed |
| Telephony | SIM, voice calls and SMS (dual SIM supported) | Dual SIM, 5G |
| Microphone and speaker | Required for voice | Built in |
| Camera | Rear camera with autofocus; manual controls via Camera2 for Pro mode | 50 MP main sensor; captures at about 12.5 MP for OCR |
| Location | GPS; network location needs Google Play services and an account | GPS works outdoors; indoor fixes are slow without network location |
| Sensors | Accelerometer, step counter, light, proximity (barometer optional) | 5 of 6 expected sensors; no barometer |
| Bluetooth | Bluetooth Low Energy, for heart-rate monitors and the Noise watch | Built in |
| Network | Optional; used only for maps, traffic, music catalogues and barcode lookups | Wi-Fi or mobile data |

### Development machine

Any Linux, macOS or Windows computer that runs Gradle, the Android SDK and the NDK (CMake 3.31.6, NDK 27.3). The reference machine is a Lenovo ThinkPad T14 (Intel Core i7, 16 GB RAM, 250 GB+ free). Android Studio is optional.

### Measured performance on the F34

| Task | Time (measured) |
| --- | --- |
| Request matched by rules | Instant (no model) |
| Request classified by Qwen2-VL, warm | 2.9 s median |
| Same, after the model was unloaded for idle | about 11 s (model load 5–7 s) |
| Speech to text, short phrase | 1.6 s |
| Spoken reply, short phrase | 3.5 s |
| Prescription photo, end to end | 61 s median (OCR 2.6 s, re-reading 42.5 s, extraction 12.1 s) |
| Camera text recognition (Tesseract) | 6.8 s |

The language model holds about 1.2 GB while loaded and up to about 1.35 GB plus a 677 MiB file-backed projector while reading a photo. It is freed after 10 minutes idle or when Android reports memory pressure.

## Future backlog

One proactive item is open (#8, prescription sign-off). Beyond it, the backlog is a set of real-world checks that need a person or a second phone, features not yet built, and reviews only Ilan can do. Compound cross-service requests stay the priority over deeper single-service features. The live index is `AGENTOS_BACKLOG_OVERVIEW.md`.

### Open proactive item

- **#8 Medicine schedule from a photographed prescription:** built and live. Dosing it can't read is asked, never guessed; on the in-sample, one-writer test set, silently wrong frequency or duration went from 9 cards to 0. **Open:** Ilan's re-review of what ships, on the prescription sign-off sheet.

### Checks that need a person or a second phone

| Area | Item | What's needed |
| --- | --- | --- |
| Telephony | Merge calls | Two real calls at once |
| Telephony | Live silencing of unknown callers | A real incoming call from a second phone |
| Telephony | Audible mute and speaker result | A live two-party call |
| Compound | Missed-call auto-text, live ringing path | A real unanswered call, with the Profile switch on |
| Security | Missed-calls switch on screen | View the new Profile switch on the F34 |
| Security | Debug hooks refuse other apps | A broadcast from a separate test app |
| Look and feel | Buttons that create alarms | Tap "Set reminders" or a sending answer chip |
| Health | Noise watch values | Wear it (including overnight), sync, compare with the watch face; confirms distance, calorie and sleep units |
| Health | Cadence auto-detect | A real walk or run with the phone |
| Camera | Document detector; document → calendar card | A real printed page; one tap on the home card |
| Camera | Assist tips in varied light | Hand-held use (thresholds are first drafts) |
| Media | Song-title clean-up on the phone | Play a song with a watermarked title tag |

### Not yet built

- **Food ordering via Swiggy** (backlogged 2026-12-04): Swiggy Builders Club, OAuth on the phone, biometric confirm for payment. Blocked on Ilan's developer application and Swiggy's answers on static IPs, the `agentos://` redirect, staging, payment methods and cancellation. ONDC and Zomato were ruled out.
- **Security, low findings:** API keys compiled into the APK, the debuggable build, CI permissions, pinning GitHub Actions to exact commits; the old test number remains in git history.
- **Release build:** `assembleRelease` fails lint (`InvalidFragmentVersionForActivityResult` in `MainActivity.kt`).
- **Classifier:** out-of-scope requests can still map to a wrong action ("order a pizza" → set alarm); time arithmetic ("half past seven"); dropped halves of some compound requests; Whisper mishearings.
- **Nutrition:** labels OCR can't read are refused (no vision fallback); `read_prescription` and `camera_ocr` ignore photo rotation (needs a frozen-replay re-run); curved barcodes can be misread; the low-battery notice says "ran automatically" for user-tapped actions.
- **Calendar:** `block_number` is irreversible because there is no unblock tool.
- **Health:** auto-detect unrecorded walks and runs; an activity model for cycling and strength; heart-rate-zone intensity; diagnosis-line extraction from prescriptions; the precaution card on every read; distance and calories once units are confirmed.
- **Camera:** Panorama (parked 2026-11-04); nine assist-tip ideas (blocked lens, blurry-shot retake, burst, warm-light white balance, night sky, closed eyes, composition, low storage, mirrored selfie text).
- **Compound ideas:** prescription → reminders and precautions in one step; missed call → "call back after your meeting"; scanned bill → due-date reminder.
- **Suggestions:** a visual settings screen for mutes (voice control exists).

### Reviews only Ilan can do

- [ ] **Health:** medicine-precaution flags and wording; recovery cut-offs; fitness-goal targets and the beginner cap
- [ ] **Nutrition:** the 24 Indian recipes and 241 aliases, USDA paneer values, household measures, energy-model constants, the medicine-to-food table, thresholds and wording, dessert and workout-fuel wording
- [ ] **Health compound demos:** 75-minute prep before the first event, 7.5-hour sleep target, +30-minute catch-up rule, 06:30–21:00 workout window
- [ ] **Prescriptions:** the sign-off sheet (wording, proposal rules, dosing asks)

### Paper track

- [ ] Phase E scope decision, then the Phase A related-work rewrite
- [ ] Phase C item 3 (registration-gate threshold); Phase D items 3 (capture-method confound) and 5 (OCR related-work paragraph)
- [ ] Phase F patent filing (time-sensitive)

### Out of scope

Voicemail, video calling, a crowd-sourced spam database and MMS/RCS depend on carriers. Bluetooth profile-level connect needs a system signature. Live call-screening transcripts have no public call-audio API. Health Connect, Samsung Health and Google Fit are ruled out, as is AI photo post-processing. Service-provider discount suggestions (#10) were closed as won't build: there is no free, generic offer API.

## Sources

This document consolidates the AgentOS repository as of `main` at merge commit 6ede658 (PR #52, 10 December 2026). Detail and real-hardware write-ups live in these files:

| File | Covers |
| --- | --- |
| `AGENTOS_BACKLOG_OVERVIEW.md` | Index of what's shipped and open |
| `AGENTOS_FEATURE_BACKLOG.md` | Per-domain gaps and shipped work, with verification notes |
| `AGENTOS_PROACTIVE_BACKLOG.md`, `AGENTOS_PROACTIVE_LAYER_PLAN.md` | Proactive suggestions 1–12 and their phases |
| `docs/ARCHITECTURE.md` | Architecture decision log |
| `AGENTOS_F34_DEVICE_PLAN.md`, `DEVICE_OWNER_SETUP.md` | Device bring-up, hardware audit, Device Owner setup |
| `agentos-android/llama/README.md`, `phase_d/vlm_eval/MODEL_CONSOLIDATION.md`, `phase_d/qwen2vl_integration/M2_RESULTS.md` | AI runtime, model choice, memory and timing |
| `AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md`, `AGENTOS_PRESCRIPTION_SIGNOFF.md` | Prescription reading and its sign-off |
| `AGENTOS_HEALTH_FITNESS_PLAN.md`, `AGENTOS_NUTRITION_PLAN.md`, `AGENTOS_CAMERA_PLAN.md` | Health, nutrition and camera |
| `AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md`, `AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md` | Connectors, routing and traffic |
| `AGENTOS_ARXIV_SUBSTANCE_PLAN.md` | Paper track |
| `AgentOS AI Runtime.dc.html`, `AgentOS AI Runtime Pipeline.dc.html`, `AgentOS Layer Stack.dc.html` | Architecture diagrams |
| `agentos-android/core/.../ToolCatalog.kt`, `agentos-android/app/build.gradle.kts` | Tool list, safety levels, dependencies |
