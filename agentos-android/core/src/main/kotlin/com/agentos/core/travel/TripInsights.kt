package com.agentos.core.travel

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** A slowdown on one stretch of a route (TomTom's TRAFFIC section). */
data class Jam(val delaySeconds: Int, val road: String?, val category: String)

/** One drivable route right now, traffic included. */
data class RouteOption(
    val travelSeconds: Int,
    val lengthMeters: Int,
    /** The same route with empty roads. */
    val noTrafficSeconds: Int,
    /** What this route usually takes at this time of day, if the provider knows. */
    val historicSeconds: Int?,
    /** Live delay over free-flow, from incidents and jams. */
    val delaySeconds: Int,
    /** The road that carries most of the route ("Outer Ring Road"), to tell routes apart. */
    val via: String?,
    val jams: List<Jam> = emptyList(),
)

/** Predicted drive time if you set off at [departMillis]. */
data class DepartureOption(val departMillis: Long, val travelSeconds: Int) {
    val arriveMillis: Long get() = departMillis + travelSeconds * 1000L
}

/**
 * Traffic insights for a trip: is traffic worse than usual, is another route faster, and is it
 * worth leaving later. Pure — the routes and predictions come from the routing connector.
 * Wording is code-owned, never model-generated.
 */
object TripInsights {
    /** Minutes a later start must save before it's worth suggesting waiting. */
    const val WORTH_WAITING_MIN = 5
    /** How far from "usual" traffic must be (minutes) before it's called out. */
    const val USUAL_MARGIN_MIN = 3
    /** Arrive this many minutes early when there's a deadline (same as the leave-now card). */
    const val ARRIVAL_BUFFER_MIN = 10

    fun minutes(seconds: Int) = (seconds / 60.0).roundToInt()

    /**
     * The departure with the shortest drive. A later start must save at least [WORTH_WAITING_MIN]
     * minutes over the earliest option to win — otherwise go now. With [arriveByMillis], only
     * departures that still arrive [ARRIVAL_BUFFER_MIN] minutes early count.
     */
    fun bestDeparture(options: List<DepartureOption>, arriveByMillis: Long? = null): DepartureOption? {
        val ok = options.sortedBy { it.departMillis }
            .filter { arriveByMillis == null || it.arriveMillis <= arriveByMillis - ARRIVAL_BUFFER_MIN * 60_000L }
        val first = ok.firstOrNull() ?: return null
        val quickest = ok.minBy { it.travelSeconds }
        return if (first.travelSeconds - quickest.travelSeconds >= WORTH_WAITING_MIN * 60) quickest else first
    }

    /** The most a later start would save over the earliest one, in minutes (0 if none is quicker). */
    fun maxSavingMinutes(options: List<DepartureOption>): Int {
        val first = options.minByOrNull { it.departMillis } ?: return 0
        return minutes(first.travelSeconds - options.minOf { it.travelSeconds }).coerceAtLeast(0)
    }

    /**
     * The latest start that still arrives [ARRIVAL_BUFFER_MIN] minutes before [arriveByMillis], to
     * the minute. The predictions are sampled 15 min apart, so the latest on-time sample alone
     * erred up to 15 min early (F34, 2026-12-04: leave by 10:37 for a 34-min drive to an 11:27
     * event). Between that sample and the next, too-late one the drive time is taken as changing
     * linearly; after the last sample it's held, for at most one more step.
     */
    fun latestDeparture(options: List<DepartureOption>, arriveByMillis: Long): DepartureOption? {
        val target = arriveByMillis - ARRIVAL_BUFFER_MIN * 60_000L
        val sorted = options.sortedBy { it.departMillis }
        val onTime = sorted.lastOrNull { it.arriveMillis <= target } ?: return null
        val next = sorted.firstOrNull { it.departMillis > onTime.departMillis }
        val departMillis = if (next == null) {
            (target - onTime.travelSeconds * 1000L).coerceAtMost(onTime.departMillis + SAMPLE_STEP_MS)
        } else {
            // depart(x) = f + x, travel(x) = tf + (tg − tf)·x/span; latest x with f + x + travel(x) ≤ target.
            val span = (next.departMillis - onTime.departMillis).toDouble()
            val slope = (next.travelSeconds - onTime.travelSeconds) * 1000.0 / span
            val slack = (target - onTime.arriveMillis).toDouble()
            val x = if (1 + slope <= 0) span else (slack / (1 + slope)).coerceIn(0.0, span)
            onTime.departMillis + x.toLong()
        }.let { it - it % 60_000L }.coerceAtLeast(onTime.departMillis)
        if (departMillis == onTime.departMillis) return onTime
        val x = departMillis - onTime.departMillis
        val travel = if (next == null) onTime.travelSeconds
        else onTime.travelSeconds + ((next.travelSeconds - onTime.travelSeconds) * x / (next.departMillis - onTime.departMillis)).toInt()
        return DepartureOption(departMillis, travel)
    }

    private const val SAMPLE_STEP_MS = 15 * 60_000L

    /** Compared with what this route usually takes now: negative = lighter than usual. */
    fun vsUsualMinutes(route: RouteOption): Int? = route.historicSeconds?.let { minutes(route.travelSeconds - it) }

    fun describe(
        label: String,
        routes: List<RouteOption>,
        departures: List<DepartureOption>,
        nowMillis: Long,
        arriveByMillis: Long?,
        zone: ZoneId,
    ): String {
        val fastest = routes.minByOrNull { it.travelSeconds }
            ?: return "I couldn't get a route to $label right now."
        val sb = StringBuilder()
        val km = "%.1f km".format(Locale.ENGLISH, fastest.lengthMeters / 1000.0)
        sb.append("$label is ${fmt(minutes(fastest.travelSeconds))} away right now ($km")
        fastest.via?.let { sb.append(" via $it") }
        sb.append(").")

        // Traffic now vs. usual for this time, and where it's slow.
        val vsUsual = vsUsualMinutes(fastest)
        when {
            vsUsual == null -> Unit
            vsUsual >= USUAL_MARGIN_MIN -> sb.append(" Traffic is heavier than usual — about ${fmt(vsUsual)} slower.")
            vsUsual <= -USUAL_MARGIN_MIN -> sb.append(" Traffic is lighter than usual for this time.")
            else -> sb.append(" Traffic is about normal for this time.")
        }
        val worstJam = fastest.jams.filter { it.delaySeconds >= 120 }.maxByOrNull { it.delaySeconds }
        worstJam?.let { j -> sb.append(" The biggest hold-up is ${fmt(minutes(j.delaySeconds))}${j.road?.let { " on $it" } ?: ""}.") }

        // Other routes.
        val others = routes.filter { it !== fastest }.sortedBy { it.travelSeconds }
        others.firstOrNull()?.let { alt ->
            val d = minutes(alt.travelSeconds - fastest.travelSeconds)
            if (fastest.via != null) {
                sb.append(" That's the fastest of ${routes.size} routes")
                if (alt.via != null) sb.append("; via ${alt.via} takes ${if (d <= 0) "about the same" else "$d min longer"}")
                sb.append(".")
            }
        }

        // When to leave.
        if (arriveByMillis != null) {
            val latest = latestDeparture(departures, arriveByMillis)
            val now = departures.minByOrNull { it.departMillis }
            if (latest == null) {
                val eta = now?.arriveMillis ?: (nowMillis + fastest.travelSeconds * 1000L)
                sb.append(" Leave now — even then you'd get there around ${clock(eta, zone)}, after ${clock(arriveByMillis, zone)}.")
            } else if (latest.departMillis - nowMillis < 5 * 60_000L) {
                sb.append(" Leave now to get there by ${clock(arriveByMillis, zone)}.")
            } else {
                sb.append(" To get there by ${clock(arriveByMillis, zone)}, leave by ${clock(latest.departMillis, zone)} (${fmt(minutes(latest.travelSeconds))} drive then).")
            }
        } else if (departures.size >= 2) {
            val now = departures.minBy { it.departMillis }
            val best = bestDeparture(departures)
            val worst = departures.maxBy { it.travelSeconds }
            if (best != null && best !== now) {
                val saved = minutes(now.travelSeconds - best.travelSeconds)
                sb.append(" If you can wait, leaving at ${clock(best.departMillis, zone)} cuts it to ${fmt(minutes(best.travelSeconds))} — $saved min quicker.")
            } else {
                val most = maxSavingMinutes(departures)
                if (most >= 2) sb.append(" Waiting won't help much — the most you'd save in the next ${hoursAhead(departures)} is $most min.")
                else sb.append(" Now is the best time to leave in the next ${hoursAhead(departures)}.")
                if (minutes(worst.travelSeconds - now.travelSeconds) >= 10) {
                    sb.append(" It gets slower later — ${fmt(minutes(worst.travelSeconds))} if you leave at ${clock(worst.departMillis, zone)}.")
                }
            }
        }
        return sb.toString()
    }

    private fun hoursAhead(d: List<DepartureOption>): String {
        val span = ((d.maxOf { it.departMillis } - d.minOf { it.departMillis }) / 60_000L).toInt()
        return if (span >= 90) "${(span + 30) / 60} hours" else "$span minutes"
    }

    fun fmt(min: Int) = if (min < 60) "$min min" else if (min % 60 == 0) "${min / 60} h" else "${min / 60} h ${min % 60} min"
    fun clock(ms: Long, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH).format(Instant.ofEpochMilli(ms).atZone(zone))

    /**
     * Departure times to try. Without a deadline: now, then every 15 min up to 2 h ahead. With
     * [arriveByMillis]: now, plus 15-min steps back from the last sensible start (deadline minus
     * the arrival buffer and 10 min), so the leave-by answer is found however far off it is.
     */
    fun candidateDepartures(nowMillis: Long, arriveByMillis: Long? = null, maxOptions: Int = 9): List<Long> {
        val step = 15 * 60_000L
        if (arriveByMillis == null) return (0 until maxOptions).map { nowMillis + it * step }
        val lastStart = arriveByMillis - (ARRIVAL_BUFFER_MIN + 10) * 60_000L
        return listOf(nowMillis) + generateSequence(lastStart) { it - step }.takeWhile { it > nowMillis + 5 * 60_000L }.take(maxOptions - 1).toList().reversed()
    }

    /**
     * "6 pm", "6:30pm", "18:30", "7" (→ the next 7 o'clock) as the next such time after [nowMillis].
     * Null when it isn't a time.
     */
    fun parseClockTime(text: String, nowMillis: Long, zone: ZoneId): Long? {
        val m = Regex("""(?i)^\s*(\d{1,2})(?:[:.](\d{2}))?\s*(a\.?m\.?|p\.?m\.?)?\s*$""").find(text) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        val ampm = m.groupValues[3].lowercase().replace(".", "")
        if (h > 23 || min > 59) return null
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val candidates = when {
            ampm == "pm" && h in 1..11 -> listOf(h + 12)
            ampm == "am" && h == 12 -> listOf(0)
            ampm.isNotEmpty() -> listOf(h)
            h in 1..11 -> listOf(h, h + 12) // "by 6": whichever 6 comes next
            else -> listOf(h)
        }
        return (0..1).flatMap { day -> candidates.map { LocalDate.from(now).plusDays(day.toLong()).atTime(LocalTime.of(it, min)).atZone(zone) } }
            .filter { it.isAfter(now) }.minOrNull()?.toInstant()?.toEpochMilli()
    }
}
