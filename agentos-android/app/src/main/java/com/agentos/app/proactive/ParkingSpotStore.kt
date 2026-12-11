package com.agentos.app.proactive

import android.content.Context

/**
 * The single most recent saved parking location — AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1
 * Task 2. One slot, not a history: "where did I park" only ever means the latest save: a fresh
 * save (a new drive, a new parking spot) simply overwrites the old one, the same "grows-only via
 * one real tool" shape [com.agentos.app.data.SeenMessageEntity] documents for itself, minus even
 * needing Room — a single value has no query surface Room's own overhead would earn its keep for.
 * Real, deliberately out of scope for this pass: no voice "where's my car" retrieval tool reads
 * this yet (see [com.agentos.core.model.ToolNames.SAVE_PARKING_SPOT]'s own kdoc) — this store
 * exists now so the data has somewhere real to live once that tool is built.
 */
object ParkingSpotStore {
    private const val PREFS_NAME = "parking_spot"
    private const val KEY_LAT = "lat"
    private const val KEY_LNG = "lng"
    private const val KEY_SAVED_AT = "saved_at"

    data class ParkingSpot(val lat: Double, val lng: Double, val savedAtMillis: Long)

    fun save(appContext: Context, lat: Double, lng: Double) {
        prefs(appContext).edit()
            .putString(KEY_LAT, lat.toString())
            .putString(KEY_LNG, lng.toString())
            .putLong(KEY_SAVED_AT, System.currentTimeMillis())
            .apply()
    }

    fun current(appContext: Context): ParkingSpot? {
        val prefs = prefs(appContext)
        val lat = prefs.getString(KEY_LAT, null)?.toDoubleOrNull() ?: return null
        val lng = prefs.getString(KEY_LNG, null)?.toDoubleOrNull() ?: return null
        val savedAt = prefs.getLong(KEY_SAVED_AT, 0L)
        return ParkingSpot(lat, lng, savedAt)
    }

    fun clear(appContext: Context) = prefs(appContext).edit().clear().apply()

    private fun prefs(appContext: Context) = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
