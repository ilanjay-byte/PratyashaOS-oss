package com.agentos.app.proactive

import android.content.Context

/**
 * Per-category mute for proactive SUGGEST-tier proposals (AGENTOS_PROACTIVE_LAYER_PLAN.md
 * Phase 0 Task 5) — same thin SharedPreferences-wrapper shape as
 * [com.agentos.app.home.DismissedReminders], ships with the tier itself rather than bolted on
 * after the first "stop suggesting this" complaint. [category] is each feature's own string
 * (e.g. "parking_spot_memory", "subscription_watch") — checked by that feature's own
 * trigger-detection code *before* ever creating a [com.agentos.app.data.ScheduledIntentEntity]
 * row, so a muted category never even reaches the database, not just gets hidden in the UI.
 *
 * **Dismiss-streak auto-mute (real gap closed 2026-09-18):** the plan's own Task 5 called this a
 * "mute/frequency store", but only mute ever shipped — every dismiss on the real production
 * `NeedsYouSection` card was a one-off (`ScheduledIntentEntity.Status.CANCELLED` on that one
 * row only), and [mute]/[unmute] were reachable only from `ProactiveLayerDebugReceiver`, never
 * from anything a real user can touch. That means the app never actually remembered "I keep
 * dismissing these" as user-preference context — a category the user rejected ten times in a row
 * kept proposing exactly as eagerly as one they'd never seen. [recordDismissal]/
 * [resetDismissStreak] close that: [com.agentos.app.proactive.ScheduledIntentScheduler.dismiss]
 * (the one shared dismiss path every capability already goes through) now calls
 * [recordDismissal] and auto-mutes once [AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS] consecutive
 * dismissals pile up with no approval in between; [ScheduledIntentScheduler.approve] resets the
 * streak, since an approval means the category is still wanted. This is infrastructure-level —
 * wired once here, inherited by every current and future proactive capability, the same
 * "ships free" centralization the mute check itself already uses.
 */
object SuggestionPreferences {
    private const val PREFS_NAME = "proactive_suggestion_prefs"
    private const val KEY_MUTED_CATEGORIES = "muted_categories"
    private const val KEY_DISMISS_STREAK_PREFIX = "dismiss_streak_"

    /** Reasoned first draft, not empirically calibrated — same honesty standard the
     *  OCR-confidence cutoff in `MedicineScheduleMemory` holds itself to. */
    const val AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS = 3

    /** Muted itself, or its whole feature is ("subscription_watch" covers "subscription_watch:X"). */
    fun isMuted(appContext: Context, category: String): Boolean {
        val muted = mutedCategories(appContext)
        return category in muted || com.agentos.core.proactive.SuggestionCategories.base(category) in muted
    }

    /** Item 12: reverses a feature-level mute *and* every per-item mute under it — "turn
     *  subscription alerts back on" should bring back every merchant. Returns what was unmuted. */
    fun unmuteFeature(appContext: Context, feature: String): Set<String> {
        val hit = mutedCategories(appContext).filter { com.agentos.core.proactive.SuggestionCategories.base(it) == feature }.toSet()
        hit.forEach { unmute(appContext, it) }
        return hit
    }

    fun unmuteAll(appContext: Context): Set<String> = mutedCategories(appContext).also { all -> all.forEach { unmute(appContext, it) } }

    fun mute(appContext: Context, category: String) {
        val prefs = prefs(appContext)
        prefs.edit().putStringSet(KEY_MUTED_CATEGORIES, mutedCategories(appContext) + category).apply()
    }

    fun unmute(appContext: Context, category: String) {
        val prefs = prefs(appContext)
        prefs.edit().putStringSet(KEY_MUTED_CATEGORIES, mutedCategories(appContext) - category).apply()
        prefs.edit().remove(KEY_DISMISS_STREAK_PREFIX + category).apply()
    }

    fun mutedCategories(appContext: Context): Set<String> =
        prefs(appContext).getStringSet(KEY_MUTED_CATEGORIES, emptySet()).orEmpty()

    fun dismissStreak(appContext: Context, category: String): Int =
        prefs(appContext).getInt(KEY_DISMISS_STREAK_PREFIX + category, 0)

    /**
     * Called on every real dismiss. Returns the new streak so the caller can log/act on it.
     * Auto-mutes [category] the moment the streak reaches
     * [AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS] — the actual "remember the user keeps saying no"
     * behavior this object was missing.
     */
    fun recordDismissal(appContext: Context, category: String): Int {
        val streak = dismissStreak(appContext, category) + 1
        prefs(appContext).edit().putInt(KEY_DISMISS_STREAK_PREFIX + category, streak).apply()
        if (shouldAutoMute(streak)) mute(appContext, category)
        return streak
    }

    /** Called on every real approve — an approved proposal means the category is still wanted,
     *  so a prior run of dismissals shouldn't count toward auto-mute. */
    fun resetDismissStreak(appContext: Context, category: String) {
        prefs(appContext).edit().remove(KEY_DISMISS_STREAK_PREFIX + category).apply()
    }

    /** Pure threshold check, pulled out so it's unit-testable without a real [Context] — same
     *  split the rest of this codebase's Android-glue-vs-pure-logic classes already use. */
    fun shouldAutoMute(consecutiveDismissals: Int): Boolean =
        consecutiveDismissals >= AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS

    private fun prefs(appContext: Context) = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
