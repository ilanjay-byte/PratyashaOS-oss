package com.agentos.app.connectivity

import android.content.Context
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Real `WifiManager#addNetworkPrivileged` + `#enableNetwork` — connects to a specific network
 * by SSID, with an optional password (absent means an open network). `addNetworkPrivileged`
 * (API 30+) is a real, documented Device Owner/Profile Owner/system/carrier-app privilege —
 * unlike `WIFI_ON`/`WIFI_OFF`'s `setWifiEnabled()` carve-out (general to all DO/PO apps,
 * undocumented at the `disable()` call site specifically — see `BluetoothOffExecutor`'s kdoc
 * for that whole story), this one is exactly what the Android docs promise a Device Owner app.
 * Below API 30 there's no privileged equivalent reachable from a non-system app; reported as an
 * honest failure rather than attempted via the legacy (also privilege-gated, less predictable)
 * `WifiManager#addNetwork`.
 */
class WifiConnectExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.WIFI_CONNECT, appContext) {
        val ssid = (parameters["ssid"] as? ParamValue.StringValue)?.value ?: error("missing 'ssid' parameter")
        val password = (parameters["password"] as? ParamValue.StringValue)?.value

        if (Build.VERSION.SDK_INT < 30) {
            error("wifi_connect requires API 30+ (addNetworkPrivileged) — this device is API ${Build.VERSION.SDK_INT}")
        }
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: error("no WiFi adapter on this device")

        @Suppress("DEPRECATION")
        val config = WifiConfiguration().apply {
            SSID = "\"$ssid\""
            if (password != null) {
                preSharedKey = "\"$password\""
            } else {
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            }
        }

        val result = wifiManager.addNetworkPrivileged(config)
        if (result.networkId == -1) {
            error("addNetworkPrivileged failed with status ${result.statusCode}")
        }

        @Suppress("DEPRECATION")
        val enabled = wifiManager.enableNetwork(result.networkId, true)

        mapOf(
            "ssid" to ssid.asParam(),
            "networkId" to result.networkId.asParam(),
            "enableCallSucceeded" to enabled.asParam(),
        )
    }
}
