package com.agentos.app.proactive

import android.content.Context
import android.util.Log
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.PlaceVisitEntity
import com.agentos.app.travel.LatLng
import com.agentos.app.travel.distanceMeters
import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 2 — the actual "recommend a route to a
 * commonly used destination" behavior: surfaces *which* places (from [PlaceVisitEntity]'s dwell
 * log, see SensorFusionService) are worth naming, nudging the user toward the real
 * [ToolNames.SAVE_NAMED_PLACE] voice command rather than naming them itself. Daily cadence, not
 * piggybacked on [ScheduledIntentSweepWorker]'s 15-minute sweep like [TravelRoutingPrompt] —
 * this is about long-run visit patterns, not same-day urgency.
 *
 * Same "no natural approve action, the description is the value, mute is the only real
 * interaction" shape [WorkoutRecommendation]/[ContactContextBriefing] already use — payload
 * wraps [ToolNames.DEVICE_STATUS_QUERY] like those do. Dedup is per-cluster
 * (`"$CATEGORY_PREFIX:<rounded centroid>"`), same per-natural-key pattern [SubscriptionWatch]/
 * [TravelRoutingPrompt] already establish.
 */
object FrequentDestinationDetector {
    private const val TAG = "FrequentDestinationDetector"
    const val CATEGORY_PREFIX = "frequent_destination"
    private const val PREFS_NAME = "frequent_destination_detector"
    private const val KEY_LAST_RUN_DATE = "last_run_date"

    // Distinct calendar days, not raw visit count — a single long stay shouldn't look like
    // three visits. Three is a deliberately simple bar, same "simple, not fabricated
    // precision" spirit SubscriptionWatch's own thresholds already use.
    private const val MIN_DISTINCT_DAYS = 3

    // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md's own explicit privacy decision — raw visit
    // rows are not kept forever.
    private const val RETENTION_DAYS = 90L

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(System.currentTimeMillis())

    /** Called from `MainActivity.onCreate()` alongside DayAheadSchedulePrompt/
     *  WorkoutRecommendation's own `runIfNewDay` calls — same idempotent-per-real-day shape. */
    suspend fun runIfNewDay(appContext: Context) {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayKey()
        if (prefs.getString(KEY_LAST_RUN_DATE, null) == today) return
        prefs.edit().putString(KEY_LAST_RUN_DATE, today).apply()
        runCatching { runCheck(appContext) }.onFailure { Log.w(TAG, "runCheck failed, will retry tomorrow", it) }
    }

    private suspend fun runCheck(appContext: Context) {
        val db = AgentDatabase.get(appContext)
        val visitDao = db.placeVisitDao()
        val namedDao = db.namedPlaceDao()
        val intentDao = db.scheduledIntentDao()

        visitDao.deleteOlderThan(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(RETENTION_DAYS))

        val namedPlaces = namedDao.all().map { LatLng(it.lat, it.lng) }
        val clusters = clusterVisits(visitDao.all())

        for (cluster in clusters) {
            if (cluster.distinctDayCount < MIN_DISTINCT_DAYS) continue
            // Already named — nothing to nudge toward.
            if (namedPlaces.any { it.distanceMeters(cluster.centroid) <= DEFAULT_CLUSTER_RADIUS_METERS }) continue

            val category = "$CATEGORY_PREFIX:${"%.3f".format(cluster.centroid.lat)}_${"%.3f".format(cluster.centroid.lng)}"
            if (SuggestionPreferences.isMuted(appContext, category)) continue
            if (intentDao.allWithCategory(category).isNotEmpty()) continue

            val description = "You've visited a nearby location ${cluster.distinctDayCount}+ times — " +
                "say \"save this place as [name]\" to set up a quick route there."
            val graph = TaskGraph(listOf(ToolCall(id = "status", toolName = ToolNames.DEVICE_STATUS_QUERY)))
            ScheduledIntentScheduler.proposeNow(
                appContext = appContext,
                domain = Domain.LOCATION,
                graph = graph,
                category = category,
                description = description,
            )
        }
    }
}

data class VisitCluster(val centroid: LatLng, val distinctDayCount: Int)

// Same "same place" tolerance as the named-place match check above — kept as a single
// top-level constant, not duplicated, so both always agree on what "the same place" means.
private const val DEFAULT_CLUSTER_RADIUS_METERS = 150.0

/**
 * Package-visible pure function, direct unit test target — same "pure calculation kept
 * separately testable from Android/Room orchestration" convention `computeLeaveByPlan`/
 * `SubscriptionWatch.looksRecurring` already establish. Plain greedy single-pass clustering
 * (a point joins the first existing cluster within [clusterRadiusMeters] of that cluster's
 * running centroid, else starts a new one) — order-dependent and not globally optimal, but
 * deliberately simple: this only needs to distinguish "the same place" from "a different
 * place" at a ~150m scale, not produce a precise partition.
 */
fun clusterVisits(visits: List<PlaceVisitEntity>, clusterRadiusMeters: Double = DEFAULT_CLUSTER_RADIUS_METERS): List<VisitCluster> {
    val clusters = mutableListOf<MutableList<PlaceVisitEntity>>()
    for (visit in visits) {
        val point = LatLng(visit.lat, visit.lng)
        val existing = clusters.firstOrNull { cluster -> centroidOf(cluster).distanceMeters(point) <= clusterRadiusMeters }
        if (existing != null) existing.add(visit) else clusters.add(mutableListOf(visit))
    }
    return clusters.map { cluster ->
        VisitCluster(
            centroid = centroidOf(cluster),
            distinctDayCount = cluster.map { dayKeyOf(it.timestamp) }.toSet().size,
        )
    }
}

private fun centroidOf(points: List<PlaceVisitEntity>): LatLng =
    LatLng(points.map { it.lat }.average(), points.map { it.lng }.average())

private fun dayKeyOf(timestamp: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestamp))
