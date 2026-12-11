package com.agentos.app.health

import android.content.Context
import android.util.Log
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.SleepLogEntity
import com.agentos.app.data.TrackerDayEntity
import com.agentos.core.health.SleepSource
import com.agentos.core.health.noise.NoiseCommands
import com.agentos.core.health.noise.NoiseDataType
import com.agentos.core.health.noise.NoiseParse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

private const val TAG = "NoiseWatchSync"

/**
 * Pulls the watch's history into AgentOS's own store: sets the watch clock (its data is keyed to
 * it, and it drifts or resets after a battery drain), reads battery/firmware, then every daily,
 * continuous heart-rate and sleep record from the last [DAYS] days the watch's index lists.
 * Idempotent: a day row is replaced, a sleep night with the same start time is replaced.
 * Read-only on the watch apart from the clock; never binds.
 */
object NoiseWatchSync {
    const val DAYS = 7L
    private val lock = Mutex()

    data class Result(
        val daysSynced: Int,
        val sleepNights: Int,
        val stepsToday: Int?,
        val restingHeartRate: Int?,
        val battery: Int?,
        val firmware: String?,
        val failedRecords: Int,
        /** False when every synced record was empty (watch not worn / nothing recorded yet). */
        val hasData: Boolean = true,
    )

    suspend fun sync(appContext: Context, address: String, zone: ZoneId = ZoneId.systemDefault()): Result = lock.withLock {
        val db = AgentDatabase.get(appContext)
        val now = ZonedDateTime.now(zone)
        val today = now.toLocalDate()
        NoiseWatchClient(appContext).session(address) {
            val clock = runCatching {
                NoiseParse.errorCode(request(NoiseCommands.setTime(now.toEpochSecond(), now.offset.totalSeconds / 60), NoiseCommands.SET_TIME))
            }.getOrNull()
            if (clock != 0) Log.w(TAG, "set time returned $clock")
            val battery = runCatching { NoiseParse.battery(request(NoiseCommands.battery(), NoiseCommands.BATTERY)) }.getOrNull()
            val firmware = runCatching { NoiseParse.deviceInfo(request(NoiseCommands.deviceInfo(), NoiseCommands.DEVICE_INFO))?.firmware }.getOrNull()
            val index = NoiseParse.index(request(NoiseCommands.historyIndex(), NoiseCommands.HISTORY_INDEX))
            val wanted = index
                .filter { it.type in setOf(NoiseDataType.DAILY, NoiseDataType.SLEEP, NoiseDataType.CONTINUOUS_HEART_RATE) }
                .filter { !it.date.isBefore(today.minusDays(DAYS)) && !it.date.isAfter(today) }
                .distinct() // the index can list the same record twice
                .sortedByDescending { it.date } // newest first: a dropped link still keeps today
            Log.i(TAG, "index: ${index.size} entries, fetching ${wanted.size}")

            val days = linkedMapOf<LocalDate, TrackerDayEntity>()
            // Merge into what an earlier sync stored, so a partial sync never blanks a field.
            for (date in wanted.map { it.date }.distinct()) db.trackerDayDao().get(date.toString())?.let { days[date] = it }
            fun day(date: LocalDate) = days.getOrPut(date) { TrackerDayEntity(date.toString(), 0, "", 0, 0, null, null, null, 5, "", SOURCE, 0) }

            var sleeps = 0
            var failed = 0
            val syncedAt = System.currentTimeMillis()
            for (entry in wanted) {
                val reply = try {
                    request(NoiseCommands.dataFor(entry), NoiseCommands.DATA_BY_ID)
                } catch (e: TimeoutCancellationException) {
                    failed++; Log.w(TAG, "timeout on $entry"); continue
                } catch (e: CancellationException) {
                    throw e
                } catch (e: NoiseWatchClient.NoiseWatchException) {
                    Log.w(TAG, "link lost at $entry", e); failed++; break
                }
                when (entry.type) {
                    NoiseDataType.DAILY -> NoiseParse.daily(reply)?.let { d ->
                        days[d.date] = day(d.date).copy(
                            steps = d.stepsTotal, hourlySteps = d.steps.joinToString(","),
                            rawDistance = d.distance.sum(), rawCalories = d.calories.sum(), syncedAt = syncedAt,
                        )
                    }
                    NoiseDataType.CONTINUOUS_HEART_RATE -> NoiseParse.heartRate(reply)?.let { h ->
                        days[h.date] = day(h.date).copy(
                            restingHeartRate = h.resting, minHeartRate = h.min, maxHeartRate = h.max,
                            hrIntervalMinutes = h.intervalMinutes, heartRateSamples = h.samples.joinToString(","), syncedAt = syncedAt,
                        )
                    }
                    NoiseDataType.SLEEP -> NoiseParse.sleep(reply)?.let { s ->
                        val start = toMillis(s.startEpochSeconds)
                        val end = toMillis(s.endEpochSeconds)
                        if (end - start in 30 * 60_000L..16 * 3_600_000L) {
                            db.sleepLogDao().deleteBySourceAt(SleepSource.TRACKER.name, start)
                            db.sleepLogDao().insert(
                                SleepLogEntity(
                                    startMillis = start, endMillis = end, source = SleepSource.TRACKER.name, createdAt = syncedAt,
                                    lightMinutes = s.lightMinutes, deepMinutes = s.deepMinutes, remMinutes = s.remMinutes,
                                    awakeMinutes = s.awakeMinutes, score = s.score,
                                ),
                            )
                            sleeps++
                        }
                    }
                }
            }
            // The watch never fills its own resting-HR field: derive it from last night's samples.
            val trackerNights = db.sleepLogDao().since(today.minusDays(DAYS + 1).atStartOfDay(zone).toInstant().toEpochMilli())
                .filter { it.source == SleepSource.TRACKER.name }
            for ((date, row) in days.toList()) {
                if (row.syncedAt != syncedAt || row.restingHeartRate != null) continue
                val samples = (listOfNotNull(days[date.minusDays(1)] ?: db.trackerDayDao().get(date.minusDays(1).toString())) + row)
                    .flatMap { samplesOf(it, zone) }
                val night = trackerNights.lastOrNull { java.time.Instant.ofEpochMilli(it.endMillis).atZone(zone).toLocalDate() == date }
                val (from, to) = night?.let { it.startMillis to it.endMillis }
                    ?: (date.atStartOfDay(zone).toInstant().toEpochMilli() to date.atTime(6, 0).atZone(zone).toInstant().toEpochMilli())
                com.agentos.core.health.RestingHeartRate.fromSamples(samples, from, to)?.let { days[date] = row.copy(restingHeartRate = it) }
            }
            days.values.filter { it.syncedAt == syncedAt }.forEach { db.trackerDayDao().upsert(it) }
            FitnessProfileStore.recordTrackerSync(appContext, battery, firmware, syncedAt)
            val todayRow = days[today] ?: db.trackerDayDao().get(today.toString())
            val resting = days.values.sortedByDescending { it.date }.firstNotNullOfOrNull { it.restingHeartRate }
            val fresh = days.values.filter { it.syncedAt == syncedAt }
            val hasData = sleeps > 0 || fresh.any { it.steps > 0 || it.restingHeartRate != null || it.heartRateSamples.split(",").any { v -> (v.toIntOrNull() ?: 0) > 0 } }
            Result(fresh.size, sleeps, todayRow?.steps, resting, battery, firmware, failed, hasData)
        }
    }

    /**
     * Turns on the watch's all-day heart-rate sampling if it's off (the watch ships with it off, so
     * it records no HR at all). Only called when the user connects the watch — a later sync never
     * overrides someone switching it off on the watch. Keeps the watch's interval and alert values.
     * Returns true if it's on afterwards.
     */
    suspend fun ensureContinuousHeartRate(appContext: Context, address: String): Boolean = lock.withLock {
        NoiseWatchClient(appContext).session(address) {
            val current = NoiseParse.heartRateMonitor(request(NoiseCommands.getHeartRateMonitor(), NoiseCommands.GET_HEART_RATE_MONITOR))
                ?: return@session false
            if (current.autoMeasure && current.allDay) return@session true
            val wanted = current.copy(autoMeasure = true, allDay = true, frequencyMinutes = current.frequencyMinutes.takeIf { it > 0 } ?: 5)
            val ok = NoiseParse.errorCode(request(NoiseCommands.setHeartRateMonitor(wanted), NoiseCommands.SET_HEART_RATE_MONITOR)) == 0
            Log.i(TAG, "continuous HR enabled=$ok (was $current)")
            ok
        }
    }

    /** Every 2 h at most — background top-up from the 15-minute sweep, so the morning workout card
     *  sees last night's tracked sleep. Silent no-op without a tracker, Bluetooth or permission. */
    suspend fun syncIfDue(appContext: Context, minIntervalMs: Long = 2 * 3_600_000L) {
        val tracker = FitnessProfileStore.tracker(appContext) ?: return
        if (System.currentTimeMillis() - (tracker.lastSyncMillis ?: 0L) < minIntervalMs) return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            appContext.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        if (!NoiseWatchClient(appContext).isBluetoothOn()) return
        runCatching { sync(appContext, tracker.address) }
            .onSuccess { Log.i(TAG, "background sync: $it") }
            .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "background sync failed: ${it.message}") }
    }

    /** A day row's heart-rate samples as (epoch millis, bpm). */
    internal fun samplesOf(row: TrackerDayEntity, zone: ZoneId): List<Pair<Long, Int>> {
        val start = LocalDate.parse(row.date).atStartOfDay(zone).toInstant().toEpochMilli()
        return row.heartRateSamples.split(",").mapIndexedNotNull { i, v ->
            v.trim().toIntOrNull()?.takeIf { it > 0 }?.let { start + i * row.hrIntervalMinutes * 60_000L to it }
        }
    }

    /** Sleep timestamps: seconds per the SDK; tolerate milliseconds in case a firmware differs. */
    private fun toMillis(t: Long) = if (t > 100_000_000_000L) t else t * 1000

    const val SOURCE = "NOISE"
}
