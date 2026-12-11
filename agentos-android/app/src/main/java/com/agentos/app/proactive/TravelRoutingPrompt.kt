package com.agentos.app.proactive

import android.content.Context
import android.util.Log
import com.agentos.app.data.AgentDatabase
import com.agentos.app.native.executors.CalendarReadExecutor
import com.agentos.app.native.executors.GetLocationExecutor
import com.agentos.app.native.sensor.AgentContextRepository
import com.agentos.app.travel.GeocodingConnector
import com.agentos.app.travel.LatLng
import com.agentos.app.travel.distanceMeters
import com.agentos.app.travel.RouteEstimate
import com.agentos.app.travel.RoutingConnector
import com.agentos.app.travel.TrafficConditions
import com.agentos.app.travel.TrafficConnector
import com.agentos.app.travel.TomTomRoutingConnector
import com.agentos.app.health.HealthRepository
import com.agentos.app.health.calendarEvents
import com.agentos.app.ui.map.TripPlanner
import com.agentos.core.travel.LeaveNowWorkout
import com.agentos.core.travel.TripInsights
import com.agentos.core.model.AgentContext
import com.agentos.core.model.Domain
import com.agentos.core.model.ParamValue
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import com.agentos.core.model.asParam
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 2 — real proactive feature covering
 * backlog items 4 (travel routing) and 5 (leave-now alerts) together: "leave-now" is item 4's
 * own proposal computed with a traffic-aware ETA instead of a static one, not a second feature
 * (see that plan doc's own Decisions log). Piggybacks on [ScheduledIntentSweepWorker]'s existing
 * 15-minute cadence rather than scheduling a second periodic worker — same reasoning
 * [MedicationScheduleSweep]'s own kdoc already documents for itself; "leave now" is
 * time-sensitive throughout the day, unlike [DayAheadSchedulePrompt]'s once-per-day check.
 *
 * Dedup is per-event, not per-feature — `category = "$CATEGORY_PREFIX:$eventId"`, checked via
 * [com.agentos.app.data.ScheduledIntentDao.allWithCategory] before proposing, same real pattern
 * [SubscriptionWatch] already establishes for "one natural key, one category, checked before
 * every proposal" (its own per-sender category, here a per-event one).
 */
object TravelRoutingPrompt {
    private const val TAG = "TravelRoutingPrompt"
    private const val CATEGORY_PREFIX = "travel_routing"

    // 2026-11-09: 6 h (was 3 h), so the card can still fit a workout in before leaving. The
    // leave-by time comes from TomTom's *predicted* traffic for the departure, so it holds up
    // hours ahead.
    private const val LOOKAHEAD_MINUTES = 360

    // Below this, there's no useful lead time left to act on a suggestion — the proposed
    // "leave by" time could even already be in the past by the time it's shown.
    private const val MIN_EVENT_LEAD_MINUTES = 15

    // A card can be made up to 6 h ahead from wherever the phone was then. Within this long of
    // leave-by it's re-planned once from where the phone is now, with fresh traffic, and updated
    // in place (same card, new time and wording). Once only: a re-plan can't drift the card
    // every 15-min sweep.
    internal const val REPLAN_WINDOW_MINUTES = 60

    suspend fun checkForUpcomingTrips(appContext: Context) {
        runCatching { check(appContext) }.onFailure { Log.w(TAG, "check failed", it) }
    }

    private suspend fun check(appContext: Context) {
        val now = System.currentTimeMillis()
        val windowEnd = now + LOOKAHEAD_MINUTES * 60_000L
        val calendarResult = CalendarReadExecutor(appContext).execute(
            mapOf("startMillis" to now.asParam(), "endMillis" to windowEnd.asParam()),
            AgentContext(),
        )
        if (!calendarResult.success) {
            // Most likely READ_CALENDAR not granted — same "background job silently doing
            // nothing, not crashing, not nagging" degradation DayAheadSchedulePrompt already
            // documents for itself.
            Log.i(TAG, "check: calendar_read failed (${calendarResult.errorReason}), skipping")
            return
        }
        val events = (calendarResult.output["events"] as? ParamValue.ListValue)?.items.orEmpty()
        val dao = AgentDatabase.get(appContext).scheduledIntentDao()

        for (eventValue in events) {
            val fields = (eventValue as? ParamValue.StructValue)?.fields ?: continue
            val eventId = (fields["eventId"] as? ParamValue.LongValue)?.value ?: continue
            val location = (fields["location"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() } ?: continue
            val title = (fields["title"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() } ?: "your event"
            val startMillis = (fields["startMillis"] as? ParamValue.LongValue)?.value ?: continue
            val endMillis = (fields["endMillis"] as? ParamValue.LongValue)?.value ?: (startMillis + 3_600_000L)
            val minutesUntilStart = (startMillis - now) / 60_000
            if (minutesUntilStart < MIN_EVENT_LEAD_MINUTES) continue

            val category = "$CATEGORY_PREFIX:$eventId"
            if (SuggestionPreferences.isMuted(appContext, category)) continue
            val existing = dao.allWithCategory(category)
            // Anything the user already acted on (approved, dismissed) or that expired stays
            // settled; only a card still showing can be re-planned.
            val replacing = existing.singleOrNull { it.status == com.agentos.app.data.ScheduledIntentEntity.Status.FIRED.name && it.expiresAt > now }
            if (existing.isNotEmpty() && (replacing == null || !needsReplan(replacing.triggerParams, replacing.expiresAt, now))) continue

            runCatching { proposeIfWorthwhile(appContext, category, title, location, startMillis, endMillis, replacing) }
                .onFailure { Log.w(TAG, "proposeIfWorthwhile failed for event $eventId", it) }
        }
    }

    private suspend fun proposeIfWorthwhile(
        appContext: Context,
        category: String,
        title: String,
        location: String,
        eventStartMillis: Long,
        eventEndMillis: Long,
        replacing: com.agentos.app.data.ScheduledIntentEntity? = null,
    ) {
        val origin = AgentContextRepository.current().location
        if (origin == null) {
            Log.i(TAG, "proposeIfWorthwhile: no current location fix yet, skipping \"$title\"")
            return
        }
        val originLatLng = LatLng(origin.lat, origin.lng)
        val destination = GeocodingConnector.get(appContext).geocode(location, near = originLatLng)
        if (destination == null) {
            Log.i(TAG, "proposeIfWorthwhile: couldn't geocode \"$location\" for \"$title\"")
            return
        }
        val zone = java.time.ZoneId.systemDefault()
        val now = System.currentTimeMillis()

        // Leave-by: TomTom's predicted drive time for the latest start that still arrives 10 min
        // early; without a key, the old OSRM × slowdown-at-origin estimate.
        data class Trip(val leaveBy: Long, val driveSeconds: Int, val via: String?, val vsUsual: Int?, val nowDriveSeconds: Int? = null)
        val trip: Trip = if (TomTomRoutingConnector.available) {
            val plan = TripPlanner.plan(appContext, originLatLng, destination, title, eventStartMillis, zone)
            val latest = plan?.let { TripInsights.latestDeparture(it.departures, eventStartMillis) }
            if (plan == null || !plan.trafficAware || latest == null) {
                Log.i(TAG, "proposeIfWorthwhile: \"$title\" no in-time departure (plan=${plan != null})")
                return
            }
            Trip(latest.departMillis, latest.travelSeconds, plan.fastest.option.via, TripInsights.vsUsualMinutes(plan.fastest.option), plan.fastest.option.travelSeconds)
        } else {
            val route = RoutingConnector.get(appContext).estimateRoute(originLatLng, destination)
            if (route == null) {
                Log.i(TAG, "proposeIfWorthwhile: no route estimate for \"$title\"")
                return
            }
            val p = computeLeaveByPlan(eventStartMillis, route, TrafficConnector.get().currentConditions(originLatLng))
            Trip(p.leaveByMillis, p.driveMinutes * 60, null, if (p.hasHeavyTraffic) TripInsights.USUAL_MARGIN_MIN else null)
        }
        if (trip.leaveBy <= now) {
            // Already past the point where leaving now would make it on time — a real,
            // honest case (bad traffic, or the check simply ran too close to the event) worth
            // logging, not silently dropping.
            Log.i(TAG, "proposeIfWorthwhile: \"$title\" already too close to make with current traffic")
            // A re-plan keeps the card it has (its leave-by is still the best estimate it had)
            // and is marked done, so the sweep doesn't retry it every 15 min.
            replacing?.let { AgentDatabase.get(appContext).scheduledIntentDao().update(it.copy(triggerParams = tripParams(originLatLng, replanned = true))) }
            return
        }

        // Fit today's recommended workout around the trip (health compound demo).
        val workout = runCatching { planWorkout(appContext, now, trip.leaveBy, eventEndMillis, trip.driveSeconds, zone) }
            .onFailure { Log.w(TAG, "workout planning failed", it) }.getOrNull()
        val card = LeaveNowWorkout.Card(
            eventTitle = title, eventStartMillis = eventStartMillis, leaveByMillis = trip.leaveBy,
            driveMinutes = TripInsights.minutes(trip.driveSeconds), via = trip.via, trafficVsUsual = trip.vsUsual,
            workoutTitle = workout?.title, workout = workout?.slot, noWorkoutReason = workout?.reason,
            nowDriveMinutes = trip.nowDriveSeconds?.let { TripInsights.minutes(it) },
        )
        val leave = java.time.Instant.ofEpochMilli(trip.leaveBy).atZone(zone)
        val nodes = buildList {
            val slot = card.workout
            val workoutTitle = card.workoutTitle
            if (slot != null && workoutTitle != null) {
                add(
                    ToolCall(
                        id = "workout_slot", toolName = ToolNames.CALENDAR_WRITE,
                        params = mapOf("title" to workoutTitle, "startMillis" to slot.startMillis.toString(), "endMillis" to slot.endMillis.toString()),
                    ),
                )
            }
            add(
                ToolCall(
                    id = "leave_alarm", toolName = ToolNames.SET_ALARM,
                    params = mapOf(
                        "hour" to leave.hour.toString(), "minute" to leave.minute.toString(),
                        "label" to "Leave for $title",
                        "message" to "Time to leave for $title at ${TripInsights.clock(eventStartMillis, zone)} — about ${TripInsights.fmt(card.driveMinutes)} drive.",
                    ),
                ),
            )
            add(
                ToolCall(
                    id = "navigate", toolName = ToolNames.OPEN_NAVIGATION,
                    params = mapOf(
                        "lat" to destination.lat.toString(),
                        "lng" to destination.lng.toString(),
                        "label" to title,
                        // The trip preview shows "Leave by …" from this (2026-11-06).
                        "arriveBy" to eventStartMillis.toString(),
                    ),
                ),
            )
        }
        val description = LeaveNowWorkout.describe(card, zone) + preWorkoutFuel(appContext, card)
        // Pointless once it's time to leave.
        val ttlMillis = (trip.leaveBy - now).coerceAtLeast(5 * 60_000L)
        if (replacing != null) {
            Log.i(
                TAG,
                "re-planned \"$title\": leave by ${TripInsights.clock(replacing.expiresAt, zone)} -> ${TripInsights.clock(trip.leaveBy, zone)}, " +
                    "origin moved ${originShiftMeters(replacing.triggerParams, originLatLng)?.toInt() ?: "?"} m",
            )
            AgentDatabase.get(appContext).scheduledIntentDao().update(
                replacing.copy(
                    taskGraphJson = ScheduledIntentJson.encodeGraph(TaskGraph(nodes)),
                    description = description,
                    expiresAt = now + ttlMillis,
                    triggerParams = tripParams(originLatLng, replanned = true),
                ),
            )
            return
        }
        ScheduledIntentScheduler.proposeNow(
            appContext = appContext,
            domain = Domain.LOCATION,
            graph = TaskGraph(nodes),
            category = category,
            description = description,
            ttlMillis = ttlMillis,
            // Made inside the window already: it's as fresh as a re-plan would be.
            triggerParams = tripParams(originLatLng, replanned = trip.leaveBy - now <= REPLAN_WINDOW_MINUTES * 60_000L),
        )
    }

    private fun tripParams(origin: LatLng, replanned: Boolean): String =
        org.json.JSONObject().put("originLat", origin.lat).put("originLng", origin.lng).put("replanned", replanned).toString()

    private fun originShiftMeters(triggerParams: String, origin: LatLng): Double? = runCatching {
        val j = org.json.JSONObject(triggerParams)
        LatLng(j.getDouble("originLat"), j.getDouble("originLng")).distanceMeters(origin)
    }.getOrNull()

    /** Phase 6: with a low-sugar-risk medicine, a carb-snack reminder for the workout slot on the card. */
    private suspend fun preWorkoutFuel(appContext: Context, card: LeaveNowWorkout.Card): String {
        val slot = card.workout ?: return ""
        return runCatching {
            val food = com.agentos.app.nutrition.NutritionRepository(appContext)
            com.agentos.core.nutrition.WorkoutFuel.before(food.foodPrecautions(), food.lastMealToday(), slot.startMillis).render()
        }.getOrDefault("").let { if (it.isBlank()) "" else "\n\n$it" }
    }

    private data class WorkoutFit(val title: String?, val slot: com.agentos.core.health.TimeSpan?, val reason: String?)

    /** Today's recommended workout and a free slot for it around the trip — or why there isn't one. */
    private suspend fun planWorkout(appContext: Context, now: Long, leaveBy: Long, eventEnd: Long, driveSeconds: Int, zone: java.time.ZoneId): WorkoutFit {
        if (SuggestionPreferences.isMuted(appContext, WorkoutRecommendation.CATEGORY)) return WorkoutFit(null, null, null)
        val startOfDay = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        if (AgentDatabase.get(appContext).workoutDao().since(startOfDay).isNotEmpty()) {
            return WorkoutFit(null, null, "You've already worked out today.")
        }
        val plan = HealthRepository(appContext, zone).recommend(now)
        if (plan.isRestDay) return WorkoutFit(null, null, "Today's a rest day, so no workout to fit in.")
        val minutes = plan.durationMinutes.takeIf { it > 0 } ?: 20
        val busy = if (appContext.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            calendarEvents(appContext, now, now + HealthRepository.DAY_MS).filter { !it.allDay }.map { com.agentos.core.health.TimeSpan(it.startMillis, it.endMillis) }
        } else emptyList()
        val title = "$minutes-min ${plan.intensity.name.lowercase()} ${plan.type.label}".replaceFirstChar { it.uppercase() }
        val slot = LeaveNowWorkout.workoutSlot(now, minutes, busy, leaveBy, eventEnd, driveSeconds, zone)
            ?: return WorkoutFit(null, null, "There's no free $minutes-min gap for today's ${plan.type.label} around the trip.")
        return WorkoutFit(title, slot, null)
    }
}

data class LeaveByPlan(val leaveByMillis: Long, val driveMinutes: Int, val hasHeavyTraffic: Boolean)

/**
 * Package-visible pure function for a direct unit test of the actual decision logic — same
 * "pure calculation kept separately testable from Android/network orchestration" convention
 * [com.agentos.app.travel.parseRouteEstimate]/`SubscriptionWatch.looksRecurring` already
 * establish. Prefers [traffic]'s real current travel time over [route]'s static OSRM estimate
 * when available (a blank/unconfigured `MAPS_TRAFFIC_API_KEY` means [traffic] is null and this
 * silently falls back to the static estimate, same degrade-gracefully shape every connector in
 * this app already uses). "Heavier than usual" is a real, if simple, threshold: current travel
 * time at least 15% over the road's own free-flow time — not a fabricated precision claim, just
 * enough to distinguish genuinely worse-than-normal traffic from ordinary noise.
 */
fun computeLeaveByPlan(
    eventStartMillis: Long,
    route: RouteEstimate,
    traffic: TrafficConditions?,
    // Real, honest buffer added on top of the raw drive-time estimate — parking, walking in,
    // finding the room. Not derived from anything real per-venue, a deliberately simple
    // default, same "simple, not fabricated precision" spirit CalendarWriteExecutor's own
    // defaults document elsewhere in this app.
    arrivalBufferMinutes: Int = 10,
): LeaveByPlan {
    // TomTom's flowSegmentData describes the one road segment at the origin, not the trip: its
    // travel times are that segment's, so they can't stand in for the route's duration (found
    // 2026-11-06 with the first live key — a Bangalore segment reported 32 min regardless of
    // trip length). What carries over is the slowdown: current vs free-flow on that road,
    // applied to OSRM's whole-route estimate. Clamped: never faster than OSRM's free-flow-style
    // estimate, never more than 3× (a closure or bad segment shouldn't triple a trip silently).
    val slowdown = traffic?.slowdownRatio() ?: 1.0
    val effectiveDurationSeconds = (route.durationSeconds * slowdown).toInt()
    val leadMinutes = (effectiveDurationSeconds / 60) + arrivalBufferMinutes
    val leaveByMillis = eventStartMillis - leadMinutes * 60_000L
    val hasHeavyTraffic = slowdown > 1.15
    return LeaveByPlan(
        leaveByMillis = leaveByMillis,
        driveMinutes = effectiveDurationSeconds / 60,
        hasHeavyTraffic = hasHeavyTraffic,
    )
}

/** current ÷ free-flow travel time on the sampled segment, clamped to [1, 3]; null if unusable. */
internal fun TrafficConditions.slowdownRatio(): Double? {
    if (currentTravelTimeSeconds <= 0 || freeFlowTravelTimeSeconds <= 0) return null
    return (currentTravelTimeSeconds.toDouble() / freeFlowTravelTimeSeconds).coerceIn(1.0, 3.0)
}

/**
 * Whether a leave-now card still showing should be re-planned now: within
 * [TravelRoutingPrompt.REPLAN_WINDOW_MINUTES] of its leave-by ([leaveByMillis], the card's expiry)
 * and not re-planned before. A card from before this field existed ("{}") counts as not yet
 * re-planned.
 */
internal fun needsReplan(triggerParams: String, leaveByMillis: Long, nowMillis: Long): Boolean {
    if (leaveByMillis - nowMillis > TravelRoutingPrompt.REPLAN_WINDOW_MINUTES * 60_000L) return false
    val replanned = runCatching { org.json.JSONObject(triggerParams).optBoolean("replanned", false) }.getOrDefault(false)
    return !replanned
}
