package com.agentos.app.connectivity

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/** Shared lookup — null on hardware with no Bluetooth radio at all (rare, but a real
 *  possibility unlike the phone-always-has-a-battery assumption DeviceStatusQueryExecutor
 *  gets to make), which every executor below reports as an honest failure rather than a
 *  crash. */
private fun bluetoothAdapter(appContext: Context): BluetoothAdapter? =
    (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

private const val BLUETOOTH_CONNECT_PERMISSION = Manifest.permission.BLUETOOTH_CONNECT

/**
 * Real `BluetoothAdapter#isEnabled`/`#getBondedDevices` read — bonded ("paired") devices
 * only, not currently-connected/actively-streaming ones (Android exposes no public API for
 * a third-party app to query per-profile connection state without a `BluetoothProfile`
 * proxy per profile, which is real extra plumbing not worth it just to answer "what's
 * paired"). Device names, not MAC addresses, in the summary — see
 * ToolExecutorAdapter#successSummary.
 */
class BluetoothStatusQueryExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.BLUETOOTH_STATUS_QUERY, appContext, listOf(BLUETOOTH_CONNECT_PERMISSION)) {
        val adapter = bluetoothAdapter(appContext) ?: error("no Bluetooth adapter on this device")
        val pairedNames = adapter.bondedDevices.orEmpty().map { it.name ?: it.address }
        mapOf(
            "enabled" to adapter.isEnabled.asParam(),
            "pairedCount" to pairedNames.size.asParam(),
            "pairedNames" to pairedNames.joinToString(", ").asParam(),
        )
    }
}

/**
 * Dispatches `BluetoothAdapter.ACTION_REQUEST_ENABLE` — the only way a non-privileged app
 * can turn Bluetooth on since Android put `enable()` behind `BLUETOOTH_PRIVILEGED`. Same
 * "fire the system UI, don't wait for a result" shape `SetTimerExecutor` already uses for
 * `ACTION_SET_TIMER`: shows a real system consent dialog, but this executor reports that
 * the request was made, not that Bluetooth is now definitely on (the user could tap Deny) —
 * `enabled` in the output means "request dispatched", read literally as that, not as a
 * confirmed post-condition.
 */
class BluetoothOnExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.BLUETOOTH_ON, appContext, listOf(BLUETOOTH_CONNECT_PERMISSION)) {
        val adapter = bluetoothAdapter(appContext) ?: error("no Bluetooth adapter on this device")
        if (adapter.isEnabled) {
            mapOf("alreadyEnabled" to true.asParam())
        } else {
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(appContext.packageManager) == null) {
                error("no system handler for ACTION_REQUEST_ENABLE")
            }
            appContext.startActivity(intent)
            mapOf("alreadyEnabled" to false.asParam())
        }
    }
}

/**
 * Real `BluetoothAdapter#disable()` attempt — unlike [BluetoothOnExecutor], there is no
 * public "request disable" intent for a non-privileged app to launch; Android expects the
 * user to do this from Quick Settings/Settings. `disable()` has required
 * `BLUETOOTH_PRIVILEGED` since API 31 on AOSP, a signature permission Device Owner's
 * silent-grant (`DeviceOwnerManager.grantPermissionSilently`, dangerous/runtime permissions
 * only) can't reach — so this was originally expected to throw `SecurityException` on a
 * modern device. **Real F34 hardware verification (2026-09-02) found otherwise**: `disable()`
 * returned `true` and the radio genuinely powered off (confirmed via
 * `settings get global bluetooth_on` and `dumpsys bluetooth_manager`). Whatever the exact
 * mechanism — Device Owner status reaching further than AOSP docs suggest, a Samsung/Knox
 * carve-out, or the restriction not applying the way understood — this call works end to end
 * on real hardware. `executeGuarded`'s catch-all still applies if a future device disagrees;
 * reported honestly either way, same "try it, report honestly" pattern as the location gap
 * investigation (see AGENTOS_FEATURE_BACKLOG.md).
 */
class BluetoothOffExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.BLUETOOTH_OFF, appContext, listOf(BLUETOOTH_CONNECT_PERMISSION)) {
        val adapter = bluetoothAdapter(appContext) ?: error("no Bluetooth adapter on this device")
        if (!adapter.isEnabled) {
            mapOf("alreadyDisabled" to true.asParam())
        } else {
            @Suppress("DEPRECATION")
            val disabled = adapter.disable()
            mapOf("alreadyDisabled" to false.asParam(), "disableCallSucceeded" to disabled.asParam())
        }
    }
}
