# AgentOS

An agent-based mobile OS layer for Android. You say or type what you want, and an on-device
agent works out the intent, plans the steps, asks for confirmation where it matters, and
carries it out across the phone's capabilities. It replaces opening apps one by one.
**Everything runs on the device. There is no cloud backend.**

AgentOS is a research prototype, developed and tested on a single phone (Samsung Galaxy
F34 5G). Expect rough edges.

## What it does

119 tools across:

- **Phone and messages**: calls, SMS, contacts, missed-call auto-reply, spam list
- **Time**: calendar, alarms, timers, reminders
- **Media**: Jamendo, archive.org, IPTV and your own music files; Spotify playback control and search
- **Camera and gallery**, with hardware controls (focus, exposure, flash, white balance)
- **Health and fitness**: BLE watch and heart rate, sleep, workouts. The data stays in
  AgentOS; it does not use Health Connect.
- **Nutrition**: label and barcode scanning, an on-device food database, spoken meals,
  portion advice
- **Prescriptions**: reading handwritten prescriptions with an on-device vision model
- **Maps and traffic**: OpenStreetMap / Nominatim / OSRM, with "leave now" alerts
- **Web**: a built-in browser that can open, search, read aloud, summarize and share pages
- **Open answers** from the on-device model, and a proactive layer that suggests actions
  from context

## On-device AI stack

| Role | Component |
| --- | --- |
| Intent classification, prescription reading, open answers | Qwen2-VL-2B-Instruct (Q4_K_M) on llama.cpp |
| Speech to text | Whisper tiny.en on sherpa-onnx / ONNX Runtime |
| Text to speech | Piper (en_US-ljspeech-medium) on sherpa-onnx |
| Semantic memory (Context DB) | all-MiniLM-L6-v2 + Room |
| OCR | PP-OCRv5 mobile, Tesseract |

## Repository layout

| Path | Contents |
| --- | --- |
| `agentos-android/` | The Android app: `:core` (classify → plan → safety → execute → synthesize), `:app` (UI, executors, connectors, AI runtime), `:llama` (JNI wrapper around vendored llama.cpp) |
| `docs/` | `ARCHITECTURE.md` (decision log), `AGENTOS_CONSOLIDATED.md`, and `arch-viewer/` (interactive architecture diagram) |
| `*.dc.html` | Design and concept pages: screens, sheets, architecture diagrams, deck |
| `AGENTOS_*.md` | Plans, backlog and results for each feature area; start with `AGENTOS_BACKLOG_OVERVIEW.md` |

## Building

Requirements:

- JDK 17
- Android SDK with platform 37, NDK `27.3.13750724` and CMake `3.31.6`
- An arm64 Android device, Android 8.0 (API 26) or later. The build targets
  `arm64-v8a` only.

Steps:

1. **Configure.** Copy `agentos-android/local.properties.example` to
   `agentos-android/local.properties` and set `sdk.dir`. All API keys are optional;
   without one, the matching connector is simply unavailable.
2. **Download the models** (about 1.9 GB in total). They are not in the repository:

   ```bash
   cd agentos-android/app/src/main/assets/models
   for d in */; do (cd "$d" && bash download-model.sh); done
   ```

3. **Optional: Spotify playback control.** Download `spotify-app-remote-release-0.8.0.aar`
   from the [Spotify Android SDK releases](https://github.com/spotify/android-sdk/releases)
   into `agentos-android/app/libs/`. Without it the app still builds, and Spotify
   requests open the Spotify app's own search instead of playing directly.
4. **Build and test:**

   ```bash
   cd agentos-android
   ./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
   ```

5. **Install:**

   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

AgentOS is designed to run as the Device Owner, which makes it the whole device
experience (kiosk-style) without root or an unlocked bootloader. Follow `DEVICE_OWNER_SETUP.md`, and use a test device: setting a
Device Owner requires a factory-reset phone with no accounts.

Debug-build broadcast receivers require `android.permission.DUMP`, so drive them with
`adb shell am broadcast …`.

## Privacy and security

- All inference runs on the device. Connectors call only the services you configure.
- `allowBackup=false`: no cloud backup.
- No plain HTTP except a page you open in the built-in browser after its
  "Not secure" warning. `NoPlainHttpOutsideBrowserTest` enforces this.

To report a vulnerability, see `SECURITY.md`.

## License

The source code is licensed under the [Apache License 2.0](LICENSE). Third-party
components and models have their own licenses, listed in [NOTICE](NOTICE). APKs built
with Piper TTS include espeak-ng (GPL-3.0), so distributing such an APK falls under
GPL-3.0 terms; NOTICE explains this.

Contributions are welcome. See `CONTRIBUTING.md`.
