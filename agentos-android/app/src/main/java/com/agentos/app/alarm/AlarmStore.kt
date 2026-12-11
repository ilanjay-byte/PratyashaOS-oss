package com.agentos.app.alarm

import android.content.Context

/**
 * Plain SharedPreferences persistence for [ScheduledAlarm] — deliberately not Room: this needs
 * to be readable from [BootRescheduleReceiver] as early and simply as possible after a reboot,
 * before there's any real reason to have brought up the app's Room DB yet, and the data shape
 * here is simple enough that a real schema/DAO would be pure overhead. See AlarmScheduler.
 */
internal object AlarmStore {
    private const val PREFS_NAME = "agentos_alarms"
    private const val KEY_IDS = "alarm_ids"
    private const val FIELD_SEPARATOR = "|"

    /** Who created an alarm, when it wasn't the user directly. Stored as its own key, not a
     *  field in the encoded row, so the row format (and every row written before this) is
     *  untouched. Only [OWNER_MEDICATION] exists today — see MedicationScheduleSweep. */
    const val OWNER_MEDICATION = "medication"
    private fun ownerKey(requestCode: Int) = "owner_$requestCode"

    fun setOwner(appContext: Context, requestCode: Int, owner: String) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(ownerKey(requestCode), owner).apply()
    }

    /** Days between doses for a medication alarm (1 = daily). Absent on alarms written before
     *  recurring doses existed — those are daily medication alarms, so 1 is the right default. */
    private fun intervalKey(requestCode: Int) = "interval_$requestCode"

    fun setIntervalDays(appContext: Context, requestCode: Int, days: Int) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putInt(intervalKey(requestCode), days).apply()
    }

    fun intervalDays(appContext: Context, requestCode: Int): Int =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(intervalKey(requestCode), 1)

    fun owner(appContext: Context, requestCode: Int): String? =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(ownerKey(requestCode), null)

    fun save(appContext: Context, alarm: ScheduledAlarm) {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ids = (prefs.getStringSet(KEY_IDS, emptySet()) ?: emptySet()).toMutableSet()
        ids += alarm.requestCode.toString()
        prefs.edit()
            .putStringSet(KEY_IDS, ids)
            .putString(entryKey(alarm.requestCode), encode(alarm))
            .apply()
    }

    fun remove(appContext: Context, requestCode: Int) {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ids = (prefs.getStringSet(KEY_IDS, emptySet()) ?: emptySet()).toMutableSet()
        ids -= requestCode.toString()
        prefs.edit()
            .putStringSet(KEY_IDS, ids)
            .remove(entryKey(requestCode))
            .remove(ownerKey(requestCode))
            .remove(intervalKey(requestCode))
            .apply()
    }

    fun all(appContext: Context): List<ScheduledAlarm> {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ids = prefs.getStringSet(KEY_IDS, emptySet()) ?: emptySet()
        return ids.mapNotNull { id ->
            val raw = prefs.getString(entryKey(id.toInt()), null) ?: return@mapNotNull null
            decode(id.toInt(), raw)
        }
    }

    private fun entryKey(requestCode: Int) = "alarm_$requestCode"

    // message last and un-split-further now (String.split's limit keeps it intact even if it
    // contains "|" itself — a real spoken message realistically won't, but this stays correct
    // either way, same reasoning this file already applied to label before Phase 1 Task 5 added
    // a field after it). An empty string, not a sentinel, represents "no message" — decode maps
    // it back to null — so a row persisted before this change (only 4 fields) still decodes
    // correctly: parts.getOrNull(4) is simply absent, same as an empty message would be.
    private fun encode(alarm: ScheduledAlarm): String =
        listOf(alarm.hour, alarm.minute, alarm.triggerMillis, alarm.label, alarm.message.orEmpty())
            .joinToString(FIELD_SEPARATOR)

    private fun decode(requestCode: Int, raw: String): ScheduledAlarm? {
        val parts = raw.split(FIELD_SEPARATOR, limit = 5)
        if (parts.size < 4) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        val triggerMillis = parts[2].toLongOrNull() ?: return null
        val message = parts.getOrNull(4)?.takeIf { it.isNotEmpty() }
        return ScheduledAlarm(requestCode, hour, minute, parts[3], triggerMillis, message)
    }
}
