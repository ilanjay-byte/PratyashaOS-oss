package com.agentos.core.health

import java.time.LocalDate
import java.time.ZoneId

data class ScreenEvent(val timestampMillis: Long, val screenOn: Boolean)

/**
 * Goal 4 without a wearable — estimates last night's sleep from signals the phone already has:
 * screen on/off transitions (logged by SensorFusionService) and step-counter increments (any
 * steps mean the user was up and walking). The longest overnight stretch with the screen off and
 * no steps is taken as sleep; brief wake-ups (screen on or a few steps, at most
 * [MAX_BRIEF_WAKE_MS]) are merged into it and subtracted from the total.
 *
 * Honest limits, surfaced to the user as "estimated from phone use": it can't tell lying awake
 * with the phone down from sleeping, and it overestimates if the phone is left untouched in the
 * evening. A logged ("I slept 6 hours") night always wins over an estimate.
 */
object SleepEstimator {
    const val MIN_SLEEP_MS = 3 * 3_600_000L
    /** Longer than this isn't a night's sleep, it's a phone left idle (no use, no steps) — e.g.
     *  15–21 h untouched gaps on 2026-11-04/05 came out as "16h 38m of sleep". No estimate then. */
    const val MAX_SLEEP_MS = 13 * 3_600_000L
    const val MAX_BRIEF_WAKE_MS = 5 * 60_000L
    private const val STEP_CLUSTER_MS = 2 * 60_000L
    private const val WINDOW_START_HOUR = 19 // the evening before
    private const val WINDOW_END_HOUR = 13 // the wake-up day
    private const val LATEST_ONSET_HOUR = 6 // a block starting after this isn't "last night"

    private data class Segment(val start: Long, val end: Long)

    fun estimateNight(
        wakeDate: LocalDate,
        screenEvents: List<ScreenEvent>,
        stepTimestamps: List<Long>,
        zone: ZoneId,
    ): SleepNight? {
        val windowStart = wakeDate.minusDays(1).atTime(WINDOW_START_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val windowEnd = wakeDate.atTime(WINDOW_END_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val latestOnset = wakeDate.atTime(LATEST_ONSET_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val events = screenEvents.sortedBy { it.timestampMillis }
        // Need to know the screen state at the window start, or at least have events inside it.
        val before = events.lastOrNull { it.timestampMillis <= windowStart }
        val inside = events.filter { it.timestampMillis in (windowStart + 1) until windowEnd }
        if (before == null && inside.isEmpty()) return null

        // 1. Screen-off segments, clipped to the window.
        val off = mutableListOf<Segment>()
        var offSince: Long? = if (before == null) {
            if (!inside.first().screenOn) null else windowStart // first event is "on" → it was off before
        } else if (!before.screenOn) windowStart else null
        for (event in inside) {
            if (event.screenOn) {
                offSince?.let { if (event.timestampMillis > it) off += Segment(it, event.timestampMillis) }
                offSince = null
            } else if (offSince == null) {
                offSince = event.timestampMillis
            }
        }
        offSince?.let { off += Segment(it, windowEnd) }

        // 2. Cut segments around step clusters (being up and walking).
        val steps = stepTimestamps.filter { it in windowStart until windowEnd }.sorted()
        val clusters = mutableListOf<Segment>()
        for (t in steps) {
            val last = clusters.lastOrNull()
            if (last != null && t - last.end <= STEP_CLUSTER_MS) clusters[clusters.lastIndex] = last.copy(end = t) else clusters += Segment(t, t)
        }
        val asleep = off.flatMap { seg -> cut(seg, clusters) }.filter { it.end > it.start }
        if (asleep.isEmpty()) return null

        // 3. Merge across brief wake-ups.
        data class Block(val start: Long, val end: Long, val asleepMs: Long, val interruptions: Int)
        val blocks = mutableListOf<Block>()
        for (seg in asleep) {
            val last = blocks.lastOrNull()
            if (last != null && seg.start - last.end <= MAX_BRIEF_WAKE_MS) {
                blocks[blocks.lastIndex] = Block(last.start, seg.end, last.asleepMs + (seg.end - seg.start), last.interruptions + 1)
            } else {
                blocks += Block(seg.start, seg.end, seg.end - seg.start, 0)
            }
        }
        val best = blocks.filter { it.start <= latestOnset && it.asleepMs >= MIN_SLEEP_MS }.maxByOrNull { it.asleepMs } ?: return null
        if (best.end - best.start > MAX_SLEEP_MS) return null
        return SleepNight(best.start, best.end, SleepSource.ESTIMATED, best.interruptions, best.asleepMs)
    }

    private fun cut(seg: Segment, clusters: List<Segment>): List<Segment> {
        var pieces = listOf(seg)
        for (c in clusters) {
            if (c.end < seg.start || c.start > seg.end) continue
            pieces = pieces.flatMap { p ->
                if (c.end < p.start || c.start > p.end) listOf(p)
                else listOf(Segment(p.start, c.start), Segment(c.end, p.end))
            }
        }
        return pieces
    }
}
