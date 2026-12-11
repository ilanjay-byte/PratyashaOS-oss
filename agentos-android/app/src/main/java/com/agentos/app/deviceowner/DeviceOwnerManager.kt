package com.agentos.app.deviceowner

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.util.Log

/**
 * Wraps the specific `DevicePolicyManager` capabilities AgentOS actually needs from
 * Device Owner status (AGENTOS_F34_DEVICE_PLAN.md Phase 1 Task 5): launcher takeover,
 * lock-task kiosk mode, and silent (no-prompt) permission grants. All calls are no-ops
 * (log + return false) if the app isn't Device Owner — callers don't need to guard
 * every call site with an `isDeviceOwner` check themselves.
 *
 * `startLockTask()`/`stopLockTask()` themselves are `Activity` instance methods, not
 * `DevicePolicyManager` methods, so they're *not* here — see MainActivity, which holds
 * the whitelisting this class sets up and calls those directly.
 */
object DeviceOwnerManager {
    private const val TAG = "DeviceOwnerManager"

    private fun dpm(context: Context): DevicePolicyManager =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    /**
     * Makes AgentOS the persistent default launcher — this is the literal "AgentOS is
     * the home screen" takeover, the closest available simulation of "is the OS" on a
     * device we can't flash (Phase 0). Requires MainActivity to declare the HOME +
     * DEFAULT categories alongside LAUNCHER in AndroidManifest.xml, or the intent
     * filter below won't resolve to it.
     */
    fun setSelfAsHomeApp(context: Context): Boolean {
        if (!AgentDeviceAdminReceiver.isDeviceOwner(context)) {
            Log.w(TAG, "setSelfAsHomeApp: not device owner, no-op")
            return false
        }
        val filter = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val activity = ComponentName(context, "com.agentos.app.MainActivity")
        dpm(context).addPersistentPreferredActivity(
            AgentDeviceAdminReceiver.componentName(context), filter, activity
        )
        Log.i(TAG, "setSelfAsHomeApp: persistent preferred activity set to $activity")
        return true
    }

    /**
     * Undoes [setSelfAsHomeApp] — for development use, not part of the steady-state flow.
     *
     * Verified on real hardware (Phase 1 Task 5) that the DPM "persistent preferred
     * activity" clear alone is *not* reliable on this device/build: `dumpsys package
     * preferred` still showed the entry with `mAlways=true` afterward, and pressing
     * Home still relaunched AgentOS. Also calling the classic (pre-Device-Owner)
     * `PackageManager.clearPackagePreferredActivities` addresses it — Samsung's fork
     * appears to store/check both, and only clearing the DPM-specific one leaves the
     * older table's entry (or its resolver cache) still authoritative.
     */
    fun clearSelfAsHomeApp(context: Context): Boolean {
        if (!AgentDeviceAdminReceiver.isDeviceOwner(context)) return false
        dpm(context).clearPackagePersistentPreferredActivities(
            AgentDeviceAdminReceiver.componentName(context), context.packageName
        )
        context.packageManager.clearPackagePreferredActivities(context.packageName)
        Log.i(TAG, "clearSelfAsHomeApp: cleared (both DPM persistent + classic preferred-activity tables)")
        return true
    }

    /**
     * Whitelists AgentOS for lock-task mode. This only makes `Activity.startLockTask()`
     * legal to call from within the app — it doesn't itself lock anything.
     */
    fun setLockTaskWhitelisted(context: Context): Boolean {
        if (!AgentDeviceAdminReceiver.isDeviceOwner(context)) {
            Log.w(TAG, "setLockTaskWhitelisted: not device owner, no-op")
            return false
        }
        dpm(context).setLockTaskPackages(
            AgentDeviceAdminReceiver.componentName(context), arrayOf(context.packageName)
        )
        Log.i(TAG, "setLockTaskWhitelisted: ${context.packageName} whitelisted")
        return true
    }

    /**
     * Silently grants a runtime permission — no user-facing prompt. `permission` must
     * already be `<uses-permission>`-declared in the manifest; this only skips the
     * runtime dialog, it doesn't add a permission the manifest never requested.
     */
    fun grantPermissionSilently(context: Context, permission: String): Boolean {
        if (!AgentDeviceAdminReceiver.isDeviceOwner(context)) {
            Log.w(TAG, "grantPermissionSilently($permission): not device owner, no-op")
            return false
        }
        val ok = dpm(context).setPermissionGrantState(
            AgentDeviceAdminReceiver.componentName(context),
            context.packageName,
            permission,
            DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
        )
        val actuallyGranted = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        Log.i(TAG, "grantPermissionSilently($permission): setPermissionGrantState=$ok, " +
            "checkSelfPermission granted=$actuallyGranted")
        return ok && actuallyGranted
    }

    /** One-line status dump for adb/logcat-based verification (Phase 1 Task 5). */
    fun statusSummary(context: Context): String {
        val isDo = AgentDeviceAdminReceiver.isDeviceOwner(context)
        return "isDeviceOwner=$isDo"
    }

    /**
     * Relinquishes Device Owner status — the one direction `DEVICE_OWNER_SETUP.md` never
     * needed until now. `adb shell dpm remove-active-admin` cannot do this: that shell command
     * is restricted to admins declaring `android:testOnly` in their manifest, which AgentOS's
     * real (non-test) admin doesn't. `clearDeviceOwnerApp()` is the one remaining path, and it
     * must be called from the device owner app's own process — hence a debug hook, not an adb
     * command. Real, hardware-untested-until-now uncertainty this call is meant to resolve:
     * whether `adb shell dpm set-device-owner` can re-grant Device Owner afterward (this
     * project's docs assume "zero accounts" is the only real gate, matching how it was first
     * granted — but nothing before AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md's
     * non-Device-Owner install test ever exercised the *reverse* direction to confirm it).
     */
    fun clearDeviceOwner(context: Context): Boolean {
        if (!AgentDeviceAdminReceiver.isDeviceOwner(context)) {
            Log.w(TAG, "clearDeviceOwner: not device owner, no-op")
            return false
        }
        dpm(context).clearDeviceOwnerApp(context.packageName)
        val stillDeviceOwner = AgentDeviceAdminReceiver.isDeviceOwner(context)
        Log.i(TAG, "clearDeviceOwner: cleared, isDeviceOwner now=$stillDeviceOwner")
        return !stillDeviceOwner
    }
}
