package com.agentos.core.health

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure decision logic behind the health compound demos (AGENTOS_HEALTH_FITNESS_PLAN.md,
 * "Compound demos"). Each one turns health data plus another service's data into the
 * parameters of a second service's tool; the app layer only reads the inputs and runs the tools.
 */

/** Workout → music: which play_archive_media `category` suits it (the app's ArchiveOrgConnector
 *  maps each to a Creative Commons netlabel-music query). */
object WorkoutMusic {
    fun categoryFor(type: WorkoutType?): String = when (type) {
        WorkoutType.YOGA -> "calm workout"
        WorkoutType.WALK -> "upbeat workout"
        WorkoutType.STRENGTH -> "rock workout"
        WorkoutType.RUN, WorkoutType.CYCLE, WorkoutType.SWIM, WorkoutType.HIIT, WorkoutType.OTHER, null -> "energetic workout"
    }

    /** Jamendo search for a workout: any of [tags] (fuzzytags), within [speeds] (Jamendo's own
     *  tempo buckets: verylow, low, medium, high, veryhigh). [label] is what the user hears. */
    data class JamendoQuery(val tags: List<String>, val speeds: List<String>, val label: String)

    fun jamendoFor(type: WorkoutType?): JamendoQuery = when (type) {
        WorkoutType.YOGA -> JamendoQuery(listOf("ambient", "relaxation", "meditation"), listOf("verylow", "low"), "calm ambient")
        WorkoutType.WALK -> JamendoQuery(listOf("pop", "happy", "funk"), listOf("medium", "high"), "upbeat pop")
        WorkoutType.STRENGTH -> JamendoQuery(listOf("rock", "metal", "energetic"), listOf("high", "veryhigh"), "hard-hitting rock")
        WorkoutType.SWIM -> JamendoQuery(listOf("electronic", "energetic"), listOf("medium", "high"), "steady electronic")
        WorkoutType.RUN, WorkoutType.CYCLE, WorkoutType.HIIT, WorkoutType.OTHER, null ->
            JamendoQuery(listOf("electronic", "energetic", "dance"), listOf("high", "veryhigh"), "high-tempo electronic")
    }
}

/** Interval in epoch millis. */
data class TimeSpan(val startMillis: Long, val endMillis: Long)

/** Health × calendar: the first free slot for a workout, today or (failing that) tomorrow. */
object WorkoutSlotFinder {
    val DAY_START: LocalTime = LocalTime.of(6, 30)
    val DAY_END: LocalTime = LocalTime.of(21, 0)
    const val BUFFER_MINUTES = 10L
    private const val STEP_MINUTES = 15L
    /** Longer than this is an all-day / multi-day block, not a real busy period. */
    private val ALL_DAY = Duration.ofHours(12)

    /**
     * Earliest slot of [durationMinutes] that starts at least [leadMinutes] from [nowMillis] on a
     * 15-minute boundary, inside [DAY_START]–[DAY_END], keeping [BUFFER_MINUTES] clear either
     * side of every event in [busy]. [preferTomorrow] skips today. Looks two days ahead at most.
     */
    fun find(
        nowMillis: Long,
        durationMinutes: Int,
        busy: List<TimeSpan>,
        zone: ZoneId,
        preferTomorrow: Boolean = false,
        leadMinutes: Long = 15,
    ): TimeSpan? {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val events = busy.filter { Duration.ofMillis(it.endMillis - it.startMillis) < ALL_DAY }.sortedBy { it.startMillis }
        val dur = Duration.ofMinutes(durationMinutes.toLong())
        val buffer = Duration.ofMinutes(BUFFER_MINUTES)
        val firstDay = if (preferTomorrow) 1L else 0L
        for (offset in firstDay..firstDay + 1) {
            val date = now.toLocalDate().plusDays(offset)
            val windowEnd = date.atTime(DAY_END).atZone(zone)
            var cursor = roundUp(maxOf(date.atTime(DAY_START).atZone(zone), now.plusMinutes(leadMinutes)))
            for (e in events) {
                val eStart = Instant.ofEpochMilli(e.startMillis).atZone(zone)
                val eEnd = Instant.ofEpochMilli(e.endMillis).atZone(zone)
                if (!eEnd.plus(buffer).isAfter(cursor)) continue
                if (!cursor.plus(dur).plus(buffer).isAfter(eStart)) break // fits before this event
                cursor = roundUp(eEnd.plus(buffer))
            }
            if (!cursor.plus(dur).isAfter(windowEnd)) {
                return TimeSpan(cursor.toInstant().toEpochMilli(), cursor.plus(dur).toInstant().toEpochMilli())
            }
        }
        return null
    }

    private fun roundUp(t: ZonedDateTime): ZonedDateTime {
        val base = t.withSecond(0).withNano(0)
        val extra = (STEP_MINUTES - base.minute % STEP_MINUTES) % STEP_MINUTES
        val rounded = base.plusMinutes(extra)
        return if (rounded.isBefore(t)) rounded.plusMinutes(STEP_MINUTES) else rounded
    }
}

/** Health × calendar × clock: a wake time from recent sleep and tomorrow's first commitment. */
object WakeTimePlanner {
    const val FALL_ASLEEP_MINUTES = 15L
    /** Time between waking and the first event (get ready + travel) — a first draft. */
    const val PREP_MINUTES = 75L
    const val BASE_TARGET_HOURS = 7.5
    /** Recent average this far under [RecoveryModel.SLEEP_TARGET_HOURS] earns 30 extra minutes. */
    private const val DEBT_THRESHOLD_HOURS = 1.0
    /** Asked before this, assume a normal bedtime instead of "now". */
    private val EARLIEST_BEDTIME = LocalTime.of(20, 0)
    private val DEFAULT_BEDTIME = LocalTime.of(22, 30)
    private val LATEST_BEDTIME_CUTOFF = LocalTime.of(4, 0)
    private const val MIN_SENSIBLE_SLEEP_HOURS = 3.0

    data class FirstEvent(val title: String, val startMillis: Long)

    data class WakePlan(
        val wakeMillis: Long,
        val hour: Int,
        val minute: Int,
        val bedMillis: Long,
        val assumedBedtime: Boolean,
        val sleepHours: Double,
        val targetHours: Double,
        val catchUp: Boolean,
        /** True when the first event forced a wake time short of the target. */
        val constrained: Boolean,
        val firstEvent: FirstEvent?,
        val recentAverageHours: Double?,
    )

    /** The date the alarm is for: tomorrow, unless it's already past midnight (then today). */
    fun wakeDate(nowMillis: Long, zone: ZoneId): LocalDate {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        return if (now.toLocalTime().isBefore(LATEST_BEDTIME_CUTOFF)) now.toLocalDate() else now.toLocalDate().plusDays(1)
    }

    fun plan(nowMillis: Long, recentNights: List<SleepNight>, firstEvent: FirstEvent?, zone: ZoneId): WakePlan {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val t = now.toLocalTime()
        val lateEnough = !t.isBefore(EARLIEST_BEDTIME) || t.isBefore(LATEST_BEDTIME_CUTOFF)
        val bed = if (lateEnough) now else now.toLocalDate().atTime(DEFAULT_BEDTIME).atZone(zone)
        val asleep = bed.plusMinutes(FALL_ASLEEP_MINUTES)

        val recent = recentNights.take(3).map { it.hours }.takeIf { it.isNotEmpty() }?.average()
        val catchUp = recent != null && recent < RecoveryModel.SLEEP_TARGET_HOURS - DEBT_THRESHOLD_HOURS
        val target = BASE_TARGET_HOURS + if (catchUp) 0.5 else 0.0

        var wake = roundToFive(asleep.plusMinutes((target * 60).roundToInt().toLong()))
        var constrained = false
        val event = firstEvent?.takeIf { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDate() == wake.toLocalDate() }
        if (event != null) {
            val latest = floorToFive(Instant.ofEpochMilli(event.startMillis).atZone(zone).minusMinutes(PREP_MINUTES))
            if (latest.isBefore(wake)) {
                // Never plan less than a few hours; past that, the event wins and we say so.
                val minWake = asleep.plusMinutes((MIN_SENSIBLE_SLEEP_HOURS * 60).toLong())
                wake = if (latest.isBefore(minWake)) roundToFive(minWake) else latest
                constrained = true
            }
        }
        val sleepHours = Duration.between(asleep, wake).toMinutes() / 60.0
        return WakePlan(
            wake.toInstant().toEpochMilli(), wake.hour, wake.minute, bed.toInstant().toEpochMilli(), !lateEnough,
            sleepHours, target, catchUp, constrained, event, recent,
        )
    }

    private fun roundToFive(t: ZonedDateTime): ZonedDateTime {
        val base = t.withSecond(0).withNano(0)
        val r = base.minute % 5
        return if (r == 0) base else base.plusMinutes((5 - r).toLong())
    }

    private fun floorToFive(t: ZonedDateTime): ZonedDateTime = t.withSecond(0).withNano(0).let { it.minusMinutes((it.minute % 5).toLong()) }

    private fun clock(millis: Long, zone: ZoneId) =
        DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH).format(Instant.ofEpochMilli(millis).atZone(zone))

    /** What the user sees when the plan is made. Code-owned text, never model-generated. */
    fun describe(p: WakePlan, zone: ZoneId): String = buildString {
        append("Wake at ${clock(p.wakeMillis, zone)} for ${RecoveryModel.fmtHours(p.sleepHours)} of sleep")
        if (p.assumedBedtime) append(", if you're in bed by ${clock(p.bedMillis, zone)}")
        append(".")
        if (p.catchUp && p.recentAverageHours != null) {
            append(" You've averaged ${RecoveryModel.fmtHours(p.recentAverageHours)} lately, so I added 30 minutes.")
        }
        p.firstEvent?.let { e ->
            val at = clock(e.startMillis, zone)
            if (p.constrained) append(" That's short of ${RecoveryModel.fmtHours(p.targetHours)} because of \"${e.title}\" at $at — an early night would help.")
            else append(" Leaves time before \"${e.title}\" at $at.")
        }
    }

    /** Spoken when the alarm rings. */
    fun morningMessage(p: WakePlan, zone: ZoneId): String = buildString {
        append("Good morning.")
        p.firstEvent?.let { append(" First up: ${it.title} at ${clock(it.startMillis, zone)}.") }
    }
}
