package com.agentos.app.travel

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Hands a trip to Google Maps for live turn-by-turn and its live traffic map (Ilan, 2026-11-09:
 * "live map can be directed to Google Maps"). Plain intents to the installed app — no SDK, no key,
 * nothing sent by AgentOS. Without Google Maps, falls back to any maps app (geo:) or the browser.
 */
object GoogleMapsHandoff {
    const val PACKAGE = "com.google.android.apps.maps"

    fun installed(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)

    /** Start driving navigation; [via] steers it onto the alternative the user picked. */
    fun navigate(context: Context, destination: LatLng, label: String, via: LatLng? = null): Boolean {
        val d = "${destination.lat},${destination.lng}"
        val uri = if (via == null) Uri.parse("google.navigation:q=$d&mode=d")
        else Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$d&waypoints=${via.lat},${via.lng}&travelmode=driving&dir_action=navigate")
        if (installed(context) && start(context, Intent(Intent.ACTION_VIEW, uri).setPackage(PACKAGE))) return true
        return start(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$d(${Uri.encode(label)})")))
    }

    /** Google Maps' live traffic layer centred between [a] and [b]. */
    fun liveTraffic(context: Context, a: LatLng, b: LatLng?): Boolean {
        val c = b?.let { LatLng((a.lat + it.lat) / 2, (a.lng + it.lng) / 2) } ?: a
        val zoom = b?.let { val km = a.distanceMeters(it) / 1000; when { km < 4 -> 14; km < 10 -> 13; km < 20 -> 12; km < 45 -> 11; else -> 9 } } ?: 14
        val uri = Uri.parse("https://www.google.com/maps/@?api=1&map_action=map&center=${c.lat},${c.lng}&zoom=$zoom&layer=traffic")
        if (installed(context) && start(context, Intent(Intent.ACTION_VIEW, uri).setPackage(PACKAGE))) return true
        return start(context, Intent(Intent.ACTION_VIEW, uri))
    }

    private fun start(context: Context, intent: Intent): Boolean =
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
}
