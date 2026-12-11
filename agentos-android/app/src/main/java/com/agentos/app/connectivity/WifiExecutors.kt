package com.agentos.app.connectivity

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Real `WifiManager#isWifiEnabled` + a genuine "is the *active* network actually WIFI"
 * check (`ConnectivityManager`/`NetworkCapabilities.TRANSPORT_WIFI`) — being WiFi-enabled
 * and being connected via WiFi are different facts (radio on, no network joined is a real
 * state). SSID/signal come from `WifiManager#getConnectionInfo` (deprecated but still the
 * only public source pre-`WifiInfo`-via-`NetworkCapabilities` refactor most devices in the
 * field actually exercise) and require `ACCESS_FINE_LOCATION` to return a real value —
 * treated as best-effort, not a hard requirement: without it this legitimately returns
 * `"<unknown ssid>"`, same graceful-degradation shape `formatFallback` uses elsewhere, not
 * a reason to fail the whole query.
 */
class WifiStatusQueryExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.WIFI_STATUS_QUERY, appContext) {
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: error("no WiFi adapter on this device")
        val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = connectivityManager.activeNetwork
        val capabilities = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
        val connectedViaWifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

        @Suppress("DEPRECATION")
        val connectionInfo = if (connectedViaWifi) wifiManager.connectionInfo else null
        val ssid = connectionInfo?.ssid?.trim('"')?.takeUnless { it.isBlank() || it == "<unknown ssid>" }

        mapOf(
            "enabled" to wifiManager.isWifiEnabled.asParam(),
            "connected" to connectedViaWifi.asParam(),
            "ssid" to (ssid ?: "").asParam(),
            "signalDbm" to (connectionInfo?.rssi ?: 0).asParam(),
        )
    }
}

/**
 * Real `WifiManager#setWifiEnabled(true)` attempt. Unlike Bluetooth's `enable()`/`disable()`
 * (gated by `BLUETOOTH_PRIVILEGED`, a signature permission Device Owner can't grant),
 * `setWifiEnabled` has a *documented* Device Owner/Profile Owner exception to its API-29+
 * "regular apps get a no-op" restriction — AgentOS being Device Owner on the F34 means this
 * is expected to actually succeed, not just fire a UI and hope, unlike `BluetoothOnExecutor`.
 * Real hardware confirmation is still pending (no F34 attached this session) — reported
 * honestly either way via `toggleCallSucceeded`, not assumed.
 */
class WifiOnExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.WIFI_ON, appContext) {
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: error("no WiFi adapter on this device")
        if (wifiManager.isWifiEnabled) {
            mapOf("alreadyEnabled" to true.asParam())
        } else {
            @Suppress("DEPRECATION")
            val succeeded = wifiManager.setWifiEnabled(true)
            mapOf("alreadyEnabled" to false.asParam(), "toggleCallSucceeded" to succeeded.asParam())
        }
    }
}

/** Same Device Owner exception as [WifiOnExecutor], the disable direction. */
class WifiOffExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.WIFI_OFF, appContext) {
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: error("no WiFi adapter on this device")
        if (!wifiManager.isWifiEnabled) {
            mapOf("alreadyDisabled" to true.asParam())
        } else {
            @Suppress("DEPRECATION")
            val succeeded = wifiManager.setWifiEnabled(false)
            mapOf("alreadyDisabled" to false.asParam(), "toggleCallSucceeded" to succeeded.asParam())
        }
    }
}
