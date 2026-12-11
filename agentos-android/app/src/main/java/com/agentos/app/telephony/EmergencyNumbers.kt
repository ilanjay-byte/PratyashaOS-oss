package com.agentos.app.telephony

import android.content.Context
import android.os.Build
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager

/**
 * Real, device-verified emergency-number check — deliberately never a hardcoded list. Emergency
 * numbers are region- and carrier-specific (India's 112, the US's 911, and many others besides,
 * each with legacy aliases carriers still route), and Android's own APIs already track the
 * current, accurate set for wherever the SIM/network actually is — no reason to duplicate that
 * as a guess. TelephonyManager.isEmergencyNumber() (API 29+) is the current source of truth;
 * PhoneNumberUtils.isEmergencyNumber() is the pre-Q fallback (deprecated in favor of the above
 * starting API 29, but still functional back to API 1 — this app's minSdk is 26). Used by
 * ResolveContactTool to flag a resolved number so RuleBasedSafetyEvaluator can bypass
 * make_call's CONFIRM gate for it — see that class's kdoc for why.
 */
object EmergencyNumbers {
    fun isEmergency(appContext: Context, number: String): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            telephonyManager.isEmergencyNumber(number)
        } else {
            @Suppress("DEPRECATION")
            PhoneNumberUtils.isEmergencyNumber(number)
        }
    }.getOrDefault(false)
}
