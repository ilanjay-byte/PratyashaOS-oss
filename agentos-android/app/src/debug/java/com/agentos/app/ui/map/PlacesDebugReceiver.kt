package com.agentos.app.ui.map

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.agentos.app.data.AgentDatabase
import com.agentos.app.proactive.ParkingSpotStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Debug-only: remove test places by exact name, and the saved parking spot.
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.places.debug.DELETE_PLACE --es label AgentOSTestSpot2
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.places.debug.CLEAR_PARKING
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.places.debug.DELETE_VISITS_AT --es lat 12.9716 --es lng 77.5946
 */
class PlacesDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            "com.agentos.app.places.debug.CLEAR_PARKING" -> { ParkingSpotStore.clear(app); Log.i(TAG, "parking spot cleared") }
            "com.agentos.app.places.debug.DELETE_VISITS_AT" -> {
                val lat = intent.getStringExtra("lat")?.toDoubleOrNull() ?: run { Log.w(TAG, "--es lat required"); return }
                val lng = intent.getStringExtra("lng")?.toDoubleOrNull() ?: run { Log.w(TAG, "--es lng required"); return }
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try { Log.i(TAG, "deleted ${AgentDatabase.get(app).placeVisitDao().deleteAt(lat, lng)} visit(s) at $lat,$lng") } finally { pending.finish() }
                }
            }
            "com.agentos.app.places.debug.DELETE_PLACE" -> {
                val label = intent.getStringExtra("label") ?: run { Log.w(TAG, "--es label required"); return }
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try { Log.i(TAG, "deleted ${AgentDatabase.get(app).namedPlaceDao().deleteByLabel(label)} place(s) named $label") } finally { pending.finish() }
                }
            }
        }
    }

    private companion object { const val TAG = "PlacesDebug" }
}
