package com.agentos.app.home

import android.content.Context

/**
 * Local-only "suspend" state for the home-screen reminders summary. Hiding a reminder from view
 * is explicitly not a real mutation — no alarm or calendar event is touched, only whether this
 * summary shows it — so this is a thin SharedPreferences wrapper, not a tool/executor. Keys are
 * "alarm:<triggerMillis>" or "event:<eventId>"; a dismissed key naturally stops applying once
 * its target no longer matches (a new alarm gets a new triggerMillis; a deleted event's id
 * never recurs), so this never needs its own cleanup pass.
 */
object DismissedReminders {
    private const val PREFS_NAME = "home_summary_dismissed"
    private const val KEY_DISMISSED = "dismissed"

    fun all(appContext: Context): Set<String> = prefs(appContext).getStringSet(KEY_DISMISSED, emptySet()).orEmpty()

    fun dismiss(appContext: Context, key: String) {
        val prefs = prefs(appContext)
        // A new set, not a mutated copy of the one getStringSet returned — SharedPreferences
        // explicitly documents that returned set as one callers must never modify in place.
        prefs.edit().putStringSet(KEY_DISMISSED, all(appContext) + key).apply()
    }

    private fun prefs(appContext: Context) = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
