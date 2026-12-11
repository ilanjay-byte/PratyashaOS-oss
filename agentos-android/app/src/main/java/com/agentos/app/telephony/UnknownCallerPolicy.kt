package com.agentos.app.telephony

import android.content.Context

/**
 * Persisted on/off toggle for "silence unknown callers" — Telephony Tier 1 (2026-09-01, see
 * AGENTOS_FEATURE_BACKLOG.md). Off by default (never silently changes real call-handling
 * behavior without an explicit "silence unknown callers"/"stop silencing unknown callers"
 * command) — a thin SharedPreferences wrapper, same shape [com.agentos.app.home.DismissedReminders]
 * already uses. Read by [AgentOsCallScreeningService] alongside its existing
 * [SpamListStore.isBlocked] check, not by [IncomingCallListener] — this is a pre-ring decision,
 * only reachable while AgentOS holds `android.app.role.CALL_SCREENING`. Enforced there via
 * `CallResponse.Builder.setSilenceCall` (API 31+) — a real gentler primitive that does exist,
 * correcting an earlier assumption recorded here that it didn't; see that service's own kdoc.
 */
object UnknownCallerPolicy {
    private const val PREFS_NAME = "unknown_caller_policy"
    private const val KEY_SILENCE_UNKNOWN = "silence_unknown"

    fun isSilencingUnknownCallers(appContext: Context): Boolean =
        prefs(appContext).getBoolean(KEY_SILENCE_UNKNOWN, false)

    fun setSilencingUnknownCallers(appContext: Context, enabled: Boolean) {
        prefs(appContext).edit().putBoolean(KEY_SILENCE_UNKNOWN, enabled).apply()
    }

    private fun prefs(appContext: Context) = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
