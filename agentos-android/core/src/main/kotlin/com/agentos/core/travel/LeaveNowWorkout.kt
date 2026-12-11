package com.agentos.core.travel

import com.agentos.core.health.TimeSpan
import com.agentos.core.health.WorkoutSlotFinder
import java.time.Instant
import java.time.ZoneId

/**
 * Compound demo (2026-11-09): a calendar event with a location → one card that plans the trip
 * (leave-by from predicted traffic) and fits today's recommended workout around it. Approving
 * adds the workout to the calendar, sets a "time to leave" alarm and opens the route. Pure: the
 * routes, calendar and workout plan come in; the decisions and wording live here.
 */
object LeaveNowWorkout {
    /** Getting ready after a workout (shower, change) before leaving — on top of the slot buffer. */
    const val GET_READY_MINUTES = 20L

    /**
     * Today's earliest free slot for a [durationMinutes] workout that doesn't collide with [busy]
     * or with the trip itself: from [GET_READY_MINUTES] before [leaveByMillis] until the drive
     * home after [eventEndMillis]. Null when nothing fits today.
     */
    fun workoutSlot(
        nowMillis: Long,
        durationMinutes: Int,
        busy: List<TimeSpan>,
        leaveByMillis: Long,
        eventEndMillis: Long,
        driveSeconds: Int,
        zone: ZoneId,
    ): TimeSpan? {
        val trip = TimeSpan(leaveByMillis - GET_READY_MINUTES * 60_000L, eventEndMillis + driveSeconds * 1000L)
        val slot = WorkoutSlotFinder.find(nowMillis, durationMinutes, busy + trip, zone) ?: return null
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return slot.takeIf { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() == today }
    }

    data class Card(
        val eventTitle: String,
        val eventStartMillis: Long,
        val leaveByMillis: Long,
        val driveMinutes: Int,
        val via: String?,
        /** Minutes over usual for this time right now; null when unknown. */
        val trafficVsUsual: Int?,
        val workoutTitle: String?,
        val workout: TimeSpan?,
        /** Why there's no workout in the card (rest day, already done, no gap), if any. */
        val noWorkoutReason: String? = null,
        /** The drive if you left right now, when it differs from [driveMinutes] (the forecast for leave-by). */
        val nowDriveMinutes: Int? = null,
    )

    fun describe(c: Card, zone: ZoneId): String = buildString {
        val clock = { ms: Long -> TripInsights.clock(ms, zone) }
        append("${c.eventTitle} at ${clock(c.eventStartMillis)}: leave by ${clock(c.leaveByMillis)}")
        // driveMinutes is TomTom's forecast for the leave-by time, while "heavier than usual" is
        // about right now. Side by side they read as a contradiction ("34 min drive … traffic
        // heavier than usual right now" when it was 48 min right then, F34 2026-12-04), so when
        // the two drives differ the card says which is which.
        val heavy = (c.trafficVsUsual ?: 0) >= TripInsights.USUAL_MARGIN_MIN
        val nowDrive = c.nowDriveMinutes?.takeIf { it != c.driveMinutes }
        append(" — ${TripInsights.fmt(c.driveMinutes)} drive")
        if (nowDrive != null) append(" then")
        c.via?.let { append(" via $it") }
        when {
            heavy && nowDrive != null -> append(". Traffic is heavier than usual right now (${TripInsights.fmt(nowDrive)} if you left now)")
            heavy -> append(", traffic heavier than usual right now")
        }
        append(".")
        if (c.workout != null && c.workoutTitle != null) {
            val before = c.workout.endMillis <= c.leaveByMillis
            append(" You're free at ${clock(c.workout.startMillis)} for today's ${c.workoutTitle.replaceFirstChar { it.lowercase() }}")
            append(if (before) ", done in time to get ready." else ", after you're back.")
            append(" Approve to add it to your calendar, set a ${clock(c.leaveByMillis)} leave alarm and see the route.")
        } else {
            c.noWorkoutReason?.let { append(" $it") }
            append(" Approve to set a ${clock(c.leaveByMillis)} leave alarm and see the route.")
        }
    }
}
