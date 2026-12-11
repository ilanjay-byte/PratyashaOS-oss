package com.agentos.app.health

import android.content.Context
import com.agentos.core.health.FitnessGoal

/** Small per-user settings for the health capability — a goal and a remembered heart-rate monitor.
 *  SharedPreferences, not Room: two scalar values with no history, same reasoning AlarmStore uses. */
object FitnessProfileStore {
    private const val PREFS = "fitness_profile"
    private const val KEY_GOAL = "goal"
    private const val KEY_HRM_ADDRESS = "hrm_address"
    private const val KEY_HRM_NAME = "hrm_name"

    private const val KEY_TRACKER_ADDRESS = "tracker_address"
    private const val KEY_TRACKER_NAME = "tracker_name"
    private const val KEY_TRACKER_BATTERY = "tracker_battery"
    private const val KEY_TRACKER_FIRMWARE = "tracker_firmware"
    private const val KEY_TRACKER_LAST_SYNC = "tracker_last_sync"

    data class HeartRateMonitor(val address: String, val name: String)

    /** A fitness watch AgentOS syncs from (today: the Noise Pulse Go Buzz protocol). */
    data class Tracker(val address: String, val name: String, val batteryPercent: Int?, val firmware: String?, val lastSyncMillis: Long?)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** GENERAL_FITNESS (the WHO baseline) until the user picks one. */
    fun goal(context: Context): FitnessGoal =
        prefs(context).getString(KEY_GOAL, null)?.let { runCatching { FitnessGoal.valueOf(it) }.getOrNull() }
            ?: FitnessGoal.GENERAL_FITNESS

    fun isGoalSet(context: Context): Boolean = prefs(context).contains(KEY_GOAL)

    fun setGoal(context: Context, goal: FitnessGoal) = prefs(context).edit().putString(KEY_GOAL, goal.name).apply()

    fun heartRateMonitor(context: Context): HeartRateMonitor? {
        val p = prefs(context)
        val address = p.getString(KEY_HRM_ADDRESS, null) ?: return null
        return HeartRateMonitor(address, p.getString(KEY_HRM_NAME, null) ?: "heart-rate monitor")
    }

    fun setHeartRateMonitor(context: Context, monitor: HeartRateMonitor) =
        prefs(context).edit().putString(KEY_HRM_ADDRESS, monitor.address).putString(KEY_HRM_NAME, monitor.name).apply()

    fun tracker(context: Context): Tracker? {
        val p = prefs(context)
        val address = p.getString(KEY_TRACKER_ADDRESS, null) ?: return null
        return Tracker(
            address, p.getString(KEY_TRACKER_NAME, null) ?: "fitness watch",
            p.getInt(KEY_TRACKER_BATTERY, -1).takeIf { it >= 0 }, p.getString(KEY_TRACKER_FIRMWARE, null),
            p.getLong(KEY_TRACKER_LAST_SYNC, 0L).takeIf { it > 0 },
        )
    }

    fun setTracker(context: Context, address: String, name: String) =
        prefs(context).edit().putString(KEY_TRACKER_ADDRESS, address).putString(KEY_TRACKER_NAME, name).apply()

    fun recordTrackerSync(context: Context, battery: Int?, firmware: String?, atMillis: Long) = prefs(context).edit().apply {
        battery?.let { putInt(KEY_TRACKER_BATTERY, it) }
        firmware?.let { putString(KEY_TRACKER_FIRMWARE, it) }
        putLong(KEY_TRACKER_LAST_SYNC, atMillis)
    }.apply()
}
