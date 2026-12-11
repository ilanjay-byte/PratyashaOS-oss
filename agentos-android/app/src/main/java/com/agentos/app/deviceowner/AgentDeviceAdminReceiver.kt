package com.agentos.app.deviceowner

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Device Owner foundation for AgentOS — see AGENTOS_F34_DEVICE_PLAN.md Phase 1.
 *
 * This exists because F34's bootloader can't be unlocked (Phase 0), so the
 * original LineageOS-fork/Magisk-root "OS Base" plan is off the table.
 * `DevicePolicyManager` Device Owner status is the closest achievable
 * simulation of "AgentOS is the OS" without root: launcher takeover,
 * lock-task kiosk mode, and silent (no-prompt) permission grants all key off
 * this component being registered as the device's active admin.
 *
 * Granted via `adb shell dpm set-device-owner
 * com.agentos.app/.deviceowner.AgentDeviceAdminReceiver` — only possible
 * while the device has zero accounts ever added (Phase 1 Task 1). Not
 * grantable through any UI; this receiver only becomes a *Device Owner*
 * admin via that adb path, not by a user manually enabling it as a regular
 * device admin from Settings.
 *
 * Deliberately minimal for now — this is Phase 1 Task 2 (component +
 * manifest registration) only. Launcher takeover / lock-task / silent
 * permission grants are Phase 1 Task 5 and belong in their own class(es)
 * once Device Owner status is confirmed granted (Task 4).
 */
class AgentDeviceAdminReceiver : DeviceAdminReceiver() {

    companion object {
        private const val TAG = "AgentDeviceAdmin"

        fun componentName(context: Context): ComponentName =
            ComponentName(context, AgentDeviceAdminReceiver::class.java)

        /** True once `dpm set-device-owner` has succeeded for this app. */
        fun isDeviceOwner(context: Context): Boolean {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            return dpm.isDeviceOwnerApp(context.packageName)
        }
    }

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i(TAG, "Device admin enabled — device owner status: ${isDeviceOwner(context)}")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Log.w(TAG, "Device admin disabled — AgentOS loses Device Owner capabilities " +
            "(launcher takeover, lock-task, silent permission grants) if this happens.")
    }
}
