package com.agentos.app.native.executors

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * TelecomManager.placeCall() — direct binder call, synchronous, no delivery callback to bridge.
 * parameters: "number" (String, required), "sim" (String "1"/"2", optional — dual-SIM awareness,
 * Telephony Tier 1, 2026-09-01, see AGENTOS_FEATURE_BACKLOG.md; the F34 is dual-SIM).
 *
 * "sim" (spoken 1-based) resolves to a real [PhoneAccountHandle] via [SubscriptionManager]'s
 * active subscription list (matched by [android.telephony.SubscriptionInfo.getSimSlotIndex], 0-
 * based) and [TelephonyManager.getSubscriptionId] (the public, documented bridge from a call-
 * capable account back to which subscription it belongs to, API 30+ — guarded, this app's
 * minSdk is 26) — [TelecomManager.getCallCapablePhoneAccounts]'s own order is never assumed to
 * already match slot order. Resolution failing for any reason (not dual-SIM, requested slot
 * doesn't exist, API too old) doesn't block the call itself — it still places on whatever the
 * system's own default account is, same "degrade gracefully, be honest about it in the result"
 * shape [com.agentos.app.media.PlayArchiveMediaExecutor]'s own formatFallback uses, just via a
 * "simResolved" flag here instead of failing outright.
 */
class MakeCallExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.MAKE_CALL,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE),
    ) {
        val number = (parameters["number"] as? ParamValue.StringValue)?.value
            ?: error("missing 'number' parameter")
        val requestedSim = (parameters["sim"] as? ParamValue.StringValue)?.value?.toIntOrNull()

        val extras = Bundle()
        var simResolved = false
        if (requestedSim != null) {
            resolvePhoneAccountHandle(requestedSim)?.let { handle ->
                extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                simResolved = true
            }
        }

        val telecomManager = appContext.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        telecomManager.placeCall(Uri.fromParts("tel", number, null), extras)
        buildMap {
            put("number", number.asParam())
            if (requestedSim != null) put("simResolved", simResolved.asParam())
        }
    }

    /** slot is 1-based ("SIM 1"/"SIM 2" as spoken). Returns null (never throws) on anything that
     *  keeps this from resolving — a missing optional SIM-selection capability shouldn't fail
     *  the whole call, same reasoning the class kdoc documents. */
    private fun resolvePhoneAccountHandle(slot: Int): PhoneAccountHandle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null // getSubscriptionId(handle) is API 30+
        return runCatching {
            val subscriptionManager = appContext.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
            val targetSubscriptionId = subscriptionManager.activeSubscriptionInfoList
                ?.firstOrNull { it.simSlotIndex == slot - 1 }
                ?.subscriptionId
                ?: return@runCatching null

            val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            val telecomManager = appContext.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            telecomManager.callCapablePhoneAccounts.firstOrNull { handle ->
                telephonyManager.getSubscriptionId(handle) == targetSubscriptionId
            }
        }.getOrNull()
    }
}
