package com.agentos.app.deviceowner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.agentos.app.MainActivity

/**
 * adb-triggerable verification harness for AGENTOS_F34_DEVICE_PLAN.md Phase 1 Task 5
 * — debug builds only (see src/debug/AndroidManifest.xml; this class doesn't exist in
 * the main/release source set at all, not just gated at runtime). Lets each Device
 * Owner capability be exercised individually from an adb shell without needing
 * production UI for what is, for now, a one-time hardware bring-up verification.
 *
 * Trigger via:
 *   adb shell am broadcast -a com.agentos.app.debug.STATUS
 *   adb shell am broadcast -a com.agentos.app.debug.SET_HOME_APP
 *   adb shell am broadcast -a com.agentos.app.debug.CLEAR_HOME_APP
 *   adb shell am broadcast -a com.agentos.app.debug.SET_LOCK_TASK_WHITELIST
 *   adb shell am broadcast -a com.agentos.app.debug.START_LOCK_TASK   (needs MainActivity running)
 *   adb shell am broadcast -a com.agentos.app.debug.STOP_LOCK_TASK
 *   adb shell am broadcast -a com.agentos.app.debug.GRANT_PERMISSION --es permission android.permission.CAMERA
 *   adb shell am broadcast -a com.agentos.app.debug.CLEAR_DEVICE_OWNER
 * Results land in logcat under tag "DeviceOwnerDebug" (plus the per-capability tags
 * in DeviceOwnerManager/MainActivity). An implicit broadcast (plain `-a`, no `-n`) can
 * silently match nothing once the app isn't in the foreground — target the component
 * explicitly (`-n com.agentos.app/.deviceowner.DeviceOwnerDebugReceiver`) if a broadcast
 * seems to do nothing.
 */
class DeviceOwnerDebugReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "DeviceOwnerDebug"

        const val ACTION_STATUS = "com.agentos.app.debug.STATUS"
        const val ACTION_SET_HOME_APP = "com.agentos.app.debug.SET_HOME_APP"
        const val ACTION_CLEAR_HOME_APP = "com.agentos.app.debug.CLEAR_HOME_APP"
        const val ACTION_SET_LOCK_TASK_WHITELIST = "com.agentos.app.debug.SET_LOCK_TASK_WHITELIST"
        const val ACTION_START_LOCK_TASK = "com.agentos.app.debug.START_LOCK_TASK"
        const val ACTION_STOP_LOCK_TASK = "com.agentos.app.debug.STOP_LOCK_TASK"
        const val ACTION_GRANT_PERMISSION = "com.agentos.app.debug.GRANT_PERMISSION"
        const val EXTRA_PERMISSION = "permission"
        // AgentOS_ClaudeCode_Plan_AssistantRoleExperiment.md's non-Device-Owner install test —
        // the one direction this harness never needed before. See DeviceOwnerManager
        // .clearDeviceOwner's kdoc for why this can't just be an adb dpm command.
        const val ACTION_CLEAR_DEVICE_OWNER = "com.agentos.app.debug.CLEAR_DEVICE_OWNER"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_STATUS -> Log.i(TAG, DeviceOwnerManager.statusSummary(context))

            ACTION_SET_HOME_APP ->
                Log.i(TAG, "SET_HOME_APP -> ${DeviceOwnerManager.setSelfAsHomeApp(context)}")

            ACTION_CLEAR_HOME_APP ->
                Log.i(TAG, "CLEAR_HOME_APP -> ${DeviceOwnerManager.clearSelfAsHomeApp(context)}")

            ACTION_SET_LOCK_TASK_WHITELIST ->
                Log.i(TAG, "SET_LOCK_TASK_WHITELIST -> ${DeviceOwnerManager.setLockTaskWhitelisted(context)}")

            ACTION_START_LOCK_TASK ->
                Log.i(TAG, "START_LOCK_TASK -> ${MainActivity.startLockTaskOnCurrentInstance()}")

            ACTION_STOP_LOCK_TASK ->
                Log.i(TAG, "STOP_LOCK_TASK -> ${MainActivity.stopLockTaskOnCurrentInstance()}")

            ACTION_GRANT_PERMISSION -> {
                val permission = intent.getStringExtra(EXTRA_PERMISSION)
                if (permission == null) {
                    Log.w(TAG, "GRANT_PERMISSION: missing --es permission <name> extra")
                } else {
                    Log.i(TAG, "GRANT_PERMISSION($permission) -> " +
                        "${DeviceOwnerManager.grantPermissionSilently(context, permission)}")
                }
            }

            ACTION_CLEAR_DEVICE_OWNER ->
                Log.i(TAG, "CLEAR_DEVICE_OWNER -> ${DeviceOwnerManager.clearDeviceOwner(context)}")

            else -> Log.w(TAG, "Unhandled action: ${intent.action}")
        }
    }
}
