# Contributing to AgentOS

Thanks for your interest. Issues and pull requests are welcome.

## Licensing of contributions

By submitting a contribution, you agree it is licensed under the Apache License 2.0,
the same license as the project (Apache-2.0 section 5).

## Before you open a pull request

- Build and run the unit tests:
  `cd agentos-android && ./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug`
- Describe what you changed and how you tested it, including on which device if you
  ran it on hardware.

## Project rules

- **Everything runs on the device.** Don't add cloud inference or cloud backup.
- **Open source dependencies only.** Don't add new proprietary SDKs. The existing
  exceptions (Google Play services Location, Spotify SDKs) are listed in NOTICE.
- **No secrets or personal data in the repo.** API keys go in `local.properties` (see
  `agentos-android/local.properties.example`). Tests use the dummy phone number
  `9876501234`; never commit a real one.
- **No plain HTTP** except a page the user opens in the built-in browser after its
  warning. `NoPlainHttpOutsideBrowserTest` enforces this.
- Debug-build broadcast receivers must require `android.permission.DUMP`.
- Don't commit model weights. Add a `download-model.sh` next to the model instead, like
  the ones under `agentos-android/app/src/main/assets/models/`.
