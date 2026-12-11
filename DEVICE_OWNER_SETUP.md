# AgentOS — Device Owner provisioning checklist (F34 bring-up unit)

Companion to `AGENTOS_F34_DEVICE_PLAN.md` Phase 1. This is a **manual,
order-sensitive process** — Device Owner status can only be granted while the
device has zero accounts ever added, so it has to be redone from scratch after
any factory reset. Follow in order; don't skip ahead on an account-sign-in
screen "to get past it."

Confirmed working end-to-end on the F34 bring-up unit (serial `<serial>`,
`model:SM_E346B device:m34x`) on 2026-08-19.

## 1. Factory reset

**Settings → General management → Reset → Factory data reset** → enter PIN →
**Delete all**. Confirm you're resetting the labeled bring-up unit, not the
daily-use phone — both share the same `SM-E346B` model string.

## 2. Setup wizard — skip every account sign-in

Go slowly; screens vary slightly by firmware.

1. Language/region/Wi-Fi screens — proceed normally, none of these sign you in.
2. **Samsung account screen** — no visible "Skip" button on this firmware.
   Tap the **back arrow** (top-left) → confirm **Skip** in the dialog that
   appears.
3. **Google sign-in screen** — same pattern: back arrow → confirm **Skip**.
4. Remaining screens (terms, screen lock, biometrics, Assistant offer) —
   decline/skip anything optional; none of them touch account state.
5. Land on the home screen with zero accounts. If any screen ever forces an
   account before this point with no skip path, **stop** — that's the
   hard-blocker scenario from `AGENTOS_F34_DEVICE_PLAN.md` Phase 1's risk
   note. Didn't happen on this unit/firmware.

## 3. Enable Developer Options + USB debugging

1. **Settings → About phone → Software information → tap Build number 7×.**
2. **Settings → Security and privacy → Auto Blocker → turn off.** Real
   gotcha hit on this unit: Auto Blocker (default-on since One UI 6+) keeps
   the USB debugging toggle **greyed out** with no explanation until this is
   turned off. Not optional to skip — USB debugging won't budge otherwise.
3. **Settings → Developer options → USB debugging → on.**
4. Connect via USB. Approve the **"Allow USB debugging?"** popup on the
   phone, check **"Always allow from this computer"** (this is what lets a
   later reboot reconnect without re-approval).
5. Confirm from the host: `adb devices -l` → should show `device` (not
   `unauthorized`) with `model:SM_E346B device:m34x`.
6. Confirm zero accounts: `adb shell dumpsys account` → primary user should
   show `Accounts: 0`.

## 4. Build and install

```bash
cd agentos-android
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

If this is a fresh machine, you'll likely also need (one-time, see
`AGENTOS_F34_DEVICE_PLAN.md` Phase 0/1 for the full trail): Android SDK
platform 36 + build-tools via `sdkmanager`, NDK `27.3.13750724` (must be the
*real* install — a stub/incomplete NDK dir fails with `CXX1101`), and CMake
**exactly** `3.31.6` (`sdkmanager "cmake;3.31.6"` — a newer default like
`3.22.1` isn't enough, fails with `CXX1300`).

## 5. Grant Device Owner — the actual gate

```bash
adb shell dpm set-device-owner com.agentos.app/.deviceowner.AgentDeviceAdminReceiver
```

Expect:
```
Success: Device owner set to package com.agentos.app/.deviceowner.AgentDeviceAdminReceiver
Active admin set to component com.agentos.app/.deviceowner.AgentDeviceAdminReceiver
```

If this fails, it's most likely Knox Guard blocking Android Enterprise
provisioning (see Phase 1's risk note) — escalate rather than retrying blindly.

Verify it stuck: `adb shell dumpsys device_policy` → look for
`Device Owner: admin=ComponentInfo{com.agentos.app/com.agentos.app.deviceowner.AgentDeviceAdminReceiver}`.

## 6. Gotchas when driving it afterward

- **`adb shell am broadcast -a <action>` alone silently does nothing** if
  AgentOS isn't in the foreground — implicit broadcasts to a backgrounded
  app's manifest receiver are held by the system since Android 8. Always
  target the package explicitly: `adb shell am broadcast -p com.agentos.app -a <action>`.
- **Screen sleeps fast on this unit.** `MainActivity`'s companion `instance`
  (used by `startLockTask()`/`stopLockTask()`) goes null on `onStop`, which
  fires on screen-off. Before any lock-task command: `adb shell input keyevent
  KEYCODE_WAKEUP && adb shell wm dismiss-keyguard`. Same applies right after a
  cold `am start` — give the activity a couple seconds to reach `onStart`
  before expecting `startLockTask()` to find a live instance; a "no live
  MainActivity instance" log means exactly this, not a deeper failure.
- **Clearing launcher takeover needs both preferred-activity tables cleared**,
  not just the Device-Owner-specific one.
  `DevicePolicyManager.clearPackagePersistentPreferredActivities` alone left
  `dumpsys package preferred` still showing `com.agentos.app/.MainActivity`
  with `mAlways=true`, and Home kept relaunching AgentOS even after
  `force-stop`. `DeviceOwnerManager.clearSelfAsHomeApp` now also calls the
  classic `PackageManager.clearPackagePreferredActivities` — after that, Home
  correctly shows Android's normal "Select a Home app" chooser.
- **`read_notifications` needs one more one-time-per-reset step Device Owner
  can't grant silently**: notification-listener access isn't a
  `DevicePolicyManager`-grantable runtime permission. Found during Phase 4
  (AGENTOS_F34_DEVICE_PLAN.md) that it *can* still be done from adb without a
  manual Settings tap, via the standard shell-level command (Android 12+):
  `adb shell cmd notification allow_listener
  com.agentos.app/com.agentos.app.native.executors.AgentNotificationListenerService`.
  Verify it actually bound (usually near-instant) via `adb shell dumpsys
  activity services com.agentos.app | grep -A5 AgentNotificationListenerService`
  — look for `hasBound=true received=true`.
- **Real call blocking needs the same kind of one-time-per-reset adb step**:
  `android.app.role.CALL_SCREENING` isn't `DevicePolicyManager`-grantable
  either (`RoleManager` has no DPM hook). Grant it via:
  `adb shell cmd role add-role-holder android.app.role.CALL_SCREENING com.agentos.app`.
  Verify: `adb shell cmd role get-role-holders android.app.role.CALL_SCREENING`
  should print `com.agentos.app`. Without this, `AgentOsCallScreeningService`
  is simply never invoked and `block_number` falls back to
  `IncomingCallListener`'s ringing-time flag-only behavior — no crash, no
  error, just silently not the real block. See `AgentOsCallScreeningService.kt`.
- **A Home press against AgentOS while it's also the registered default Home
  app spins up a *second*, separate `MainActivity` instance** to fulfill the
  Home role, rather than resuming whichever instance was already running —
  correct Android behavior for any self-registered launcher, confirmed during
  Phase 4. Matters for any test/tooling that tracks a specific Activity
  instance (e.g. `ActivityScenarioRule`) across a Home-key press — the
  original instance's teardown can fail waiting for `DESTROYED` since a
  different live instance is now in front. Not a product bug; just launch/
  close such scenarios manually and tolerate that specific teardown failure.
- **`startLockTask()` returning `true` doesn't mean lock-task enforcement is
  live yet** — under heavy concurrent app-init load (real model/DB/sensor
  startup work), there's a real window, confirmed on real hardware during
  Phase 4, where a Home press within ~1s can transiently reach systemui before
  the OS finishes engaging the lock. Fixed in
  `MainActivity.startLockTaskOnCurrentInstance()` by polling
  `ActivityManager.getLockTaskModeState()` for confirmation (bounded at 2s)
  before reporting success — anything calling `startLockTask()` directly
  instead of through that method should do the same.

## Debug-only adb verification commands

Only present in debug builds (`DeviceOwnerDebugReceiver` — doesn't exist in
release):

```bash
PKG="-p com.agentos.app"
adb shell am broadcast $PKG -a com.agentos.app.debug.STATUS
adb shell am broadcast $PKG -a com.agentos.app.debug.SET_HOME_APP
adb shell am broadcast $PKG -a com.agentos.app.debug.CLEAR_HOME_APP
adb shell am broadcast $PKG -a com.agentos.app.debug.SET_LOCK_TASK_WHITELIST
adb shell am broadcast $PKG -a com.agentos.app.debug.START_LOCK_TASK
adb shell am broadcast $PKG -a com.agentos.app.debug.STOP_LOCK_TASK
adb shell am broadcast $PKG -a com.agentos.app.debug.GRANT_PERMISSION --es permission android.permission.CAMERA
adb shell am broadcast $PKG -a com.agentos.app.debug.CLEAR_DEVICE_OWNER
```

Results log to `adb logcat` under tags `DeviceOwnerDebug` / `DeviceOwnerManager` / `MainActivity`.

## Confirmed persists across reboot (2026-08-19)

Device Owner status, silently-granted permissions, and the lock-task
whitelist all survive `adb reboot` with no re-provisioning — verified via
`dumpsys device_policy`, `checkSelfPermission`, and a live `startLockTask()`
call post-reboot. adb reconnects automatically after reboot without
re-approving the USB debugging popup, as long as "Always allow from this
computer" was checked in step 3.

## Removing Device Owner without a factory reset (verified 2026-09-08)

Everything above documents the forward direction only. The reverse — needed
for `AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md`'s non-Device-Owner
install test — has its own real gotchas, now confirmed on real hardware:

- **`adb shell dpm remove-active-admin <component>` does not work** on
  AgentOS's real admin — it's restricted to admins declaring
  `android:testOnly` in their manifest (`adb shell dpm help` confirms this
  restriction explicitly), which this project's admin isn't and shouldn't be.
  Confirmed via a real `SecurityException: Attempt to remove non-test admin`,
  not assumed from documentation.
- **The only working path is `DevicePolicyManager.clearDeviceOwnerApp()`**,
  callable only from the device owner app's own process — hence
  `DeviceOwnerManager.clearDeviceOwner()` / the debug hook above, not an adb
  command. `adb shell am broadcast $PKG -a com.agentos.app.debug.CLEAR_DEVICE_OWNER`
  worked on the first try.
- **Clearing Device Owner also strips `POLICY_FIXED` from every
  Device-Owner-silently-granted permission** — they stay `granted=true`, just
  no longer policy-locked (a plain `pm revoke` afterward is a normal,
  interactive-dialog-eligible revoke again, not an instant auto-deny).
- **`dpm set-device-owner` genuinely works again afterward**, with zero
  accounts (same precondition as the original grant) — confirmed by actually
  doing it, not assumed from the "should be symmetric" reasoning this
  project's docs never tested before. `Success: Device owner set...`,
  verified via `dumpsys device_policy`.
- **Launcher takeover and the lock-task whitelist do NOT survive the round
  trip** — re-apply both afterward via the existing `SET_HOME_APP`/
  `SET_LOCK_TASK_WHITELIST` debug broadcasts; verify with a real
  `KEYCODE_HOME` press (should resume `MainActivity` directly, no chooser)
  rather than trusting `dumpsys package preferred`'s classic table, which
  doesn't reflect the DPM-specific persistent-preferred-activity state at all.
- **Real, disclosed cost, not fully automatable**: if the unit has any signed-
  in account (Google or Samsung) at the time, it must be removed first via
  Settings, and re-adding it afterward needs a human's actual sign-in
  credentials — not something any adb automation can do on its own.
