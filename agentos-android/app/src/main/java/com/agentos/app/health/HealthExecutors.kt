package com.agentos.app.health

import android.Manifest
import android.content.Context
import android.os.Build
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.HealthPrecautionEntity
import com.agentos.app.data.SleepLogEntity
import com.agentos.app.data.WorkoutEntity
import com.agentos.app.health.HealthRepository.Companion.toRecord
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.health.FitnessGoal
import com.agentos.core.health.Intensity
import com.agentos.core.health.MedicationPrecautions
import com.agentos.core.health.PrecautionFlag
import com.agentos.core.health.RecoveryModel
import com.agentos.core.health.SleepSource
import com.agentos.core.health.WorkoutRecommender
import com.agentos.core.health.WorkoutRecord
import com.agentos.core.health.WorkoutSource
import com.agentos.core.health.WorkoutType
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * AGENTOS_HEALTH_FITNESS_PLAN.md — the health tools' Layer 2 executors. Each returns a ready-to-show
 * "summary" (what ToolExecutorAdapter displays) plus structured fields. Decisions all come from
 * com.agentos.core.health; these only read/write AgentOS's own store.
 */

private fun Map<String, ParamValue>.str(key: String): String? = (this[key] as? ParamValue.StringValue)?.value
private fun Map<String, ParamValue>.int(key: String): Int? = (this[key] as? ParamValue.IntValue)?.value
private fun Map<String, ParamValue>.dbl(key: String): Double? = (this[key] as? ParamValue.DoubleValue)?.value
private fun timeOf(millis: Long): String = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(millis))
private fun minutesBetween(start: Long, end: Long): Int = ((end - start) / 60_000L).toInt()

internal fun healthDisclaimer(hasPrecautions: Boolean): String =
    if (hasPrecautions) MedicationPrecautions.DISCLAIMER else WorkoutRecommendationText.DISCLAIMER

/** Fixed, code-owned disclaimer — never model-generated (same rule the original card had). */
object WorkoutRecommendationText {
    const val DISCLAIMER = "General wellness guidance from your own activity and sleep data, not " +
        "medical advice — check with a professional about your individual needs."
}

class StartWorkoutExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.START_WORKOUT, appContext, listOf(Manifest.permission.ACTIVITY_RECOGNITION)) {
            val type = WorkoutType.parse(parameters.str("type"))
            val (session, started) = WorkoutSession.start(appContext, type)
            val what = session.type?.label ?: "workout"
            val summary = when {
                !started -> "Already recording your $what since ${timeOf(session.startMillis)}"
                type == null -> "Recording your workout — I'll work out what it was from your movement. Say \"stop my workout\" when you're done"
                FitnessProfileStore.heartRateMonitor(appContext) != null ->
                    "Recording your $what with your heart-rate monitor. Say \"stop my workout\" when you're done"
                else -> "Recording your $what. Say \"stop my workout\" when you're done"
            }
            // Phase 6 (fitness → nutrition): a carb snack first with a low-sugar-risk medicine.
            val fuel = if (!started) "" else runCatching {
                val food = com.agentos.app.nutrition.NutritionRepository(appContext)
                com.agentos.core.nutrition.WorkoutFuel.before(food.foodPrecautions(), food.lastMealToday(), session.startMillis).render()
            }.getOrDefault("")
            mapOf("summary" to (summary + if (fuel.isNotBlank()) ". $fuel" else "").asParam(), "type" to (session.type?.name ?: "AUTO").asParam(), "alreadyActive" to (!started).asParam())
        }
}

class StopWorkoutExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.STOP_WORKOUT, appContext) {
            val override = parameters.str("intensity")?.let { runCatching { Intensity.valueOf(it) }.getOrNull() }
            val finished = WorkoutSession.stop(appContext, override)
            val summary = when {
                finished == null -> "No workout is being recorded right now"
                finished.entity == null -> "That was under a minute, so I didn't save it"
                else -> {
                    val e = finished.entity
                    val mins = minutesBetween(e.startMillis, e.endMillis)
                    buildString {
                        append("Saved a $mins-minute ${Intensity.valueOf(e.intensity).name.lowercase()} ${finished.type.label}")
                        if (finished.autoDetected) {
                            append(if (finished.type == WorkoutType.OTHER) " (couldn't tell the type from your movement)" else " (detected from your movement)")
                        }
                        e.steps?.takeIf { it > 0 }?.let { append(" · %,d steps".format(it)) }
                        finished.cadenceSpm?.let { append(" · $it steps/min") }
                        e.avgHeartRate?.let { append(" · avg $it bpm, max ${e.maxHeartRate} bpm") }
                    }
                }
            }
            // Phase 6 (fitness → nutrition): what it burned and what to eat to recover.
            val fuel = finished?.entity?.toRecord()?.let { record ->
                runCatching {
                    val food = com.agentos.app.nutrition.NutritionRepository(appContext)
                    com.agentos.core.nutrition.WorkoutFuel.after(record, food.profile().weightKg, food.foodPrecautions()).render()
                }.getOrDefault("")
            }.orEmpty()
            buildMap {
                put("summary", (summary + if (fuel.isNotBlank()) ". $fuel" else "").asParam())
                put("saved", (finished?.entity != null).asParam())
                finished?.entity?.let { put("workoutId", it.id.asParam()); put("type", it.type.asParam()) }
            }
        }
}

class LogWorkoutExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.LOG_WORKOUT, appContext) {
            val type = WorkoutType.parse(parameters.str("type")) ?: error("missing or unknown 'type'")
            val minutes = parameters.int("durationMinutes")?.takeIf { it in 1..600 } ?: error("missing 'durationMinutes'")
            val intensity = parameters.str("intensity")?.let { runCatching { Intensity.valueOf(it) }.getOrNull() } ?: type.defaultIntensity
            val now = System.currentTimeMillis()
            AgentDatabase.get(appContext).workoutDao().insert(
                WorkoutEntity(
                    id = UUID.randomUUID().toString(), type = type.name, intensity = intensity.name,
                    startMillis = now - minutes * 60_000L, endMillis = now, steps = null,
                    avgHeartRate = null, maxHeartRate = null, hrvRmssdMs = null,
                    source = WorkoutSource.MANUAL.name, autoDetected = false, createdAt = now,
                ),
            )
            val weekly = HealthRepository(appContext).weekly(now)
            // Phase 6 (fitness → nutrition): recovery food for a workout logged after the fact too.
            val fuel = runCatching {
                val food = com.agentos.app.nutrition.NutritionRepository(appContext)
                val record = WorkoutRecord(type, intensity, now - minutes * 60_000L, now, source = WorkoutSource.MANUAL)
                com.agentos.core.nutrition.WorkoutFuel.after(record, food.profile().weightKg, food.foodPrecautions()).render()
            }.getOrDefault("")
            val summary = "Logged a $minutes-minute ${intensity.name.lowercase()} ${type.label}. " +
                weekly.summaryLines().joinToString("; ").replaceFirstChar { it.uppercase() } +
                if (fuel.isNotBlank()) ". $fuel" else ""
            mapOf("summary" to summary.asParam(), "type" to type.name.asParam(), "durationMinutes" to minutes.asParam())
        }
}

class LogSleepExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.LOG_SLEEP, appContext) {
            val hours = parameters.dbl("hours")?.takeIf { it > 0 && it <= 16 } ?: error("missing 'hours'")
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val local = Instant.ofEpochMilli(now).atZone(zone)
            // Said in the morning → woke up roughly now; said later in the day → assume a 7am wake.
            val end = if (local.hour in 4..12) now else local.toLocalDate().atTime(7, 0).atZone(zone).toInstant().toEpochMilli().coerceAtMost(now)
            AgentDatabase.get(appContext).sleepLogDao().insert(
                SleepLogEntity(startMillis = end - (hours * 3_600_000).toLong(), endMillis = end, source = SleepSource.LOGGED.name, createdAt = now),
            )
            val note = if (hours < RecoveryModel.SLEEP_TARGET_HOURS) " — under the 7h target, so I'll keep today's suggestion lighter" else ""
            mapOf("summary" to "Logged ${RecoveryModel.fmtHours(hours)} of sleep$note".asParam(), "hours" to hours.asParam())
        }
}

class WorkoutRecommendationExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.WORKOUT_RECOMMENDATION, appContext) {
            val plan = HealthRepository(appContext).recommend()
            mapOf(
                "summary" to WorkoutRecommender.describe(plan).asParam(),
                "subtitle" to healthDisclaimer(plan.cautions.isNotEmpty()).asParam(),
                "type" to plan.type.name.asParam(),
                "intensity" to plan.intensity.name.asParam(),
                "durationMinutes" to plan.durationMinutes.asParam(),
                "readiness" to plan.readiness.score.asParam(),
                "readinessLevel" to plan.readiness.level.name.asParam(),
                "restDay" to plan.isRestDay.asParam(),
            )
        }
}

class FitnessProgressExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.FITNESS_PROGRESS, appContext) {
            val now = System.currentTimeMillis()
            val repo = HealthRepository(appContext)
            val weekly = repo.weekly(now)
            val goal = weekly.goal
            val steps = repo.stepsToday(now)
            val nights = repo.sleepNights(now)
            val goalNote = if (FitnessProfileStore.isGoalSet(appContext)) "" else " (default goal — say \"set my fitness goal to…\" to change it)"
            val summary = buildString {
                append("Goal: ${goal.label}$goalNote. ")
                append(weekly.summaryLines().joinToString("; ").replaceFirstChar { it.uppercase() }).append(". ")
                append("%,d of %,d steps today".format(steps, goal.dailySteps))
                if (nights.isNotEmpty()) append("; averaging ${RecoveryModel.fmtHours(nights.map { it.hours }.average())} of sleep over ${nights.size} night(s)")
                append('.')
                val left = weekly.daysLeft
                if (weekly.cardioRemaining > 0) append(" ${weekly.cardioRemaining} cardio minutes to go with $left day(s) left this week.")
                else append(" Cardio target done for the week.")
            }
            mapOf(
                "summary" to summary.asParam(),
                "cardioMinutes" to weekly.cardioMinutes.asParam(),
                "strengthSessions" to weekly.strengthSessions.asParam(),
                "stepsToday" to steps.asParam(),
            )
        }
}

class SetFitnessGoalExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SET_FITNESS_GOAL, appContext) {
            val goal = parameters.str("goal")?.let { runCatching { FitnessGoal.valueOf(it) }.getOrNull() ?: FitnessGoal.parse(it) }
                ?: error("missing or unknown 'goal'")
            FitnessProfileStore.setGoal(appContext, goal)
            val summary = "Fitness goal set to ${goal.label}: ${goal.cardioMinutes} cardio minutes and ${goal.strengthSessions} " +
                "strength session${if (goal.strengthSessions == 1) "" else "s"} a week, %,d steps a day".format(goal.dailySteps)
            mapOf("summary" to summary.asParam(), "goal" to goal.name.asParam())
        }
}

class ConnectHeartRateMonitorExecutor(private val appContext: Context) : ToolExecutor {
    private val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.CONNECT_HEART_RATE_MONITOR, appContext, permissions) {
            val client = HeartRateMonitorClient(appContext)
            if (!client.isBluetoothOn()) {
                return@executeGuarded mapOf("summary" to "Bluetooth is off — turn it on, then ask me to connect your heart-rate monitor again".asParam(), "found" to false.asParam())
            }
            val found = client.scan()
            val best = found.firstOrNull() ?: return@executeGuarded mapOf(
                "summary" to ("No heart-rate monitor found nearby. Put it on (most straps only switch on when worn) or turn on " +
                    "heart-rate broadcast on your watch, then try again. Only devices using the standard Bluetooth heart-rate " +
                    "service work — some brands' watches only talk to their own app.").asParam(),
                "found" to false.asParam(),
            )
            // Some watches (the Noise Pulse Go Buzz) advertise the heart-rate service without
            // implementing it; they speak their own protocol, which AgentOS syncs instead.
            val watch = NoiseWatchClient(appContext)
            found.take(3).firstOrNull { watch.isNoiseWatch(it.address) }?.let { w ->
                FitnessProfileStore.setTracker(appContext, w.address, w.name)
                val hrOn = runCatching { NoiseWatchSync.ensureContinuousHeartRate(appContext, w.address) }.getOrDefault(false)
                val result = runCatching { NoiseWatchSync.sync(appContext, w.address) }.getOrNull()
                val hrNote = if (hrOn) " All-day heart-rate monitoring is on." else ""
                val summary = if (result != null) "Connected to ${w.name}.$hrNote ${trackerSyncSummary(result)}"
                else "Saved ${w.name}, but the first sync didn't finish — keep it close and say \"sync my watch\""
                return@executeGuarded mapOf("summary" to summary.asParam(), "found" to true.asParam(), "name" to w.name.asParam(), "tracker" to true.asParam())
            }
            FitnessProfileStore.setHeartRateMonitor(appContext, FitnessProfileStore.HeartRateMonitor(best.address, best.name))
            val reading = client.readOnce(best.address)
            val summary = if (reading != null) {
                "Connected to ${best.name} — reading ${reading.bpm} bpm. It'll be used whenever you record a workout"
            } else {
                "Saved ${best.name}, but no heart-rate reading came through — make sure it's being worn. It'll be used when you record a workout"
            }
            buildMap {
                put("summary", summary.asParam())
                put("found", true.asParam())
                put("name", best.name.asParam())
                reading?.let { put("bpm", it.bpm.asParam()) }
            }
        }
}

internal fun trackerSyncSummary(r: NoiseWatchSync.Result): String = buildString {
    if (!r.hasData) {
        append("The watch had no activity recorded yet — wear it for a while (and overnight for sleep), then sync again")
    } else {
        val parts = buildList {
            r.stepsToday?.let { add("%,d steps today".format(it)) }
            r.restingHeartRate?.let { add("resting heart rate $it bpm") }
            if (r.sleepNights > 0) add("${r.sleepNights} night(s) of sleep")
        }
        append("Synced ${r.daysSynced} day(s) from your watch")
        if (parts.isNotEmpty()) append(": ").append(parts.joinToString(" · "))
    }
    r.battery?.let { append(". Watch battery $it%") }
    if (r.failedRecords > 0) append(" (${r.failedRecords} record(s) didn't come through — try again closer to the phone)")
}

class SyncFitnessTrackerExecutor(private val appContext: Context) : ToolExecutor {
    private val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SYNC_FITNESS_TRACKER, appContext, permissions) {
            val tracker = FitnessProfileStore.tracker(appContext) ?: return@executeGuarded mapOf(
                "summary" to "No fitness watch connected yet — say \"connect my watch\" with it nearby".asParam(),
                "synced" to false.asParam(),
            )
            if (!NoiseWatchClient(appContext).isBluetoothOn()) {
                return@executeGuarded mapOf("summary" to "Bluetooth is off — turn it on, then ask me to sync your watch again".asParam(), "synced" to false.asParam())
            }
            val result = runCatching { NoiseWatchSync.sync(appContext, tracker.address) }
            result.fold(
                onSuccess = { r ->
                    mapOf(
                        "summary" to trackerSyncSummary(r).asParam(), "synced" to true.asParam(),
                        "days" to r.daysSynced.asParam(), "stepsToday" to (r.stepsToday ?: 0).asParam(),
                    )
                },
                onFailure = { e ->
                    if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                    mapOf("summary" to "Couldn't reach ${tracker.name} — make sure it's on your wrist and near the phone, then try again".asParam(), "synced" to false.asParam())
                },
            )
        }
}

class ConfirmHealthPrecautionExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.CONFIRM_HEALTH_PRECAUTION, appContext) {
            val generic = parameters.str("generic") ?: error("missing 'generic'")
            val flags = parameters.str("flags")?.split(",")?.mapNotNull { runCatching { PrecautionFlag.valueOf(it.trim()) }.getOrNull() }
                ?.takeIf { it.isNotEmpty() } ?: error("missing 'flags'")
            val days = parameters.int("durationDays")?.coerceIn(1, 365) ?: 30
            val now = System.currentTimeMillis()
            val displayName = parameters.str("displayName") ?: generic
            AgentDatabase.get(appContext).healthPrecautionDao().upsert(
                HealthPrecautionEntity(
                    generic = generic, displayName = displayName, drugClass = parameters.str("drugClass") ?: "",
                    flags = flags.joinToString(",") { it.name }, confirmedAt = now,
                    expiresAt = now + TimeUnit.DAYS.toMillis(days.toLong()),
                ),
            )
            val summary = "Got it — workout and food suggestions will account for $displayName for the next $days day(s). " +
                "Say \"forget my medication precautions\" to remove this"
            mapOf("summary" to summary.asParam(), "subtitle" to MedicationPrecautions.DISCLAIMER.asParam(), "generic" to generic.asParam())
        }
}

class ClearHealthPrecautionsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.CLEAR_HEALTH_PRECAUTIONS, appContext) {
            // Optional "generic": just that medicine (the Your profile screen's Remove).
            val one = (parameters["generic"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() }
            val dao = AgentDatabase.get(appContext).healthPrecautionDao()
            val removed = if (one != null) dao.delete(one) else dao.deleteAll()
            val name = (parameters["displayName"] as? ParamValue.StringValue)?.value ?: one
            val summary = when {
                removed == 0 && one != null -> "$name wasn't saved"
                removed == 0 -> "There were no medication precautions saved"
                one != null -> "Removed $name — workout and food suggestions no longer account for it"
                else -> "Deleted $removed medication precaution(s)"
            }
            mapOf("summary" to summary.asParam(), "removed" to removed.asParam())
        }
}

/**
 * "check my heart rate" — the latest reading the watch took (syncing first if the last sync is
 * over [STALE_MS] old), with today's resting/low/high; or one live reading from a paired strap.
 * The on-device model used to send this to an action that doesn't exist.
 */
class HeartRateQueryExecutor(private val appContext: Context) : ToolExecutor {
    private val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.HEART_RATE_QUERY, appContext, permissions) {
            val tracker = FitnessProfileStore.tracker(appContext)
            val strap = FitnessProfileStore.heartRateMonitor(appContext)
            if (tracker == null && strap != null) {
                val reading = HeartRateMonitorClient(appContext).readOnce(strap.address)
                return@executeGuarded mapOf(
                    "summary" to (reading?.let { "${it.bpm} bpm right now, from ${strap.name}" }
                        ?: "Couldn't get a reading from ${strap.name} — make sure it's on and being worn").asParam(),
                    "bpm" to (reading?.bpm ?: 0).asParam(),
                )
            }
            if (tracker == null) {
                return@executeGuarded mapOf("summary" to "No heart-rate device is connected — say \"connect my watch\" with it nearby".asParam(), "bpm" to 0.asParam())
            }
            val now = System.currentTimeMillis()
            var syncNote = ""
            if (now - (tracker.lastSyncMillis ?: 0L) > STALE_MS) {
                if (NoiseWatchClient(appContext).isBluetoothOn()) {
                    runCatching { NoiseWatchSync.sync(appContext, tracker.address) }.onFailure { syncNote = " (couldn't reach the watch just now, so this is from the last sync)" }
                } else syncNote = " (Bluetooth is off, so this is from the last sync)"
            }
            val zone = ZoneId.systemDefault()
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val day = AgentDatabase.get(appContext).trackerDayDao().get(today.toString())
            val samples = day?.heartRateSamples?.split(",")?.map { it.trim().toIntOrNull() ?: 0 }.orEmpty()
            val lastIdx = samples.indexOfLast { it > 0 }
            if (day == null || lastIdx < 0) {
                return@executeGuarded mapOf(
                    "summary" to "Your watch hasn't recorded a heart rate today yet — keep it snug on your wrist; it measures every ${day?.hrIntervalMinutes ?: 5} minutes$syncNote".asParam(),
                    "bpm" to 0.asParam(),
                )
            }
            val at = today.atStartOfDay(zone).plusMinutes(lastIdx.toLong() * day.hrIntervalMinutes).toInstant().toEpochMilli()
            val bpm = samples[lastIdx]
            val worn = samples.filter { it > 0 }
            val summary = buildString {
                append("$bpm bpm at ${timeOf(at)} from your watch")
                // A reading hours old usually means the watch is off the wrist — say so, don't
                // present it as current.
                val ageMin = (now - at) / 60_000L
                if (ageMin > 30) append(" — that's ${if (ageMin >= 120) "${ageMin / 60} hours" else "$ageMin minutes"} ago; no newer readings, so it may be off your wrist")
                append(". Today: ")
                append(listOfNotNull(day.restingHeartRate?.let { "resting $it" }, "low ${day.minHeartRate ?: worn.min()}", "high ${day.maxHeartRate ?: worn.max()}").joinToString(", "))
                append(" bpm")
                append(syncNote)
            }
            mapOf("summary" to summary.asParam(), "bpm" to bpm.asParam(), "atMillis" to at.asParam())
        }

    private companion object { const val STALE_MS = 10 * 60_000L }
}

/** Opens the Health section (Material 3 Today / Trends / Workouts). */
class OpenHealthExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.OPEN_HEALTH, appContext) {
            val tab = when ((parameters["tab"] as? ParamValue.StringValue)?.value?.lowercase()) { "trends" -> 1; "workouts" -> 2; "food" -> 3; else -> 0 }
            com.agentos.app.camera.SurfaceRequests.openHealth(tab)
            mapOf("summary" to "Opening Health".asParam())
        }
}

/**
 * "how did I sleep" — the most recent night (logged > watch > phone estimate), with the watch's
 * stage breakdown and score and the derived resting heart rate against the user's own baseline.
 * Syncs the watch first when the last sync is stale, so the night it just recorded is included.
 */
class SleepSummaryExecutor(private val appContext: Context) : ToolExecutor {
    private val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SLEEP_SUMMARY, appContext, permissions) {
            val now = System.currentTimeMillis()
            FitnessProfileStore.tracker(appContext)?.let { t ->
                if (now - (t.lastSyncMillis ?: 0L) > 30 * 60_000L && NoiseWatchClient(appContext).isBluetoothOn()) {
                    runCatching { NoiseWatchSync.sync(appContext, t.address) }
                }
            }
            val zone = ZoneId.systemDefault()
            val repo = HealthRepository(appContext, zone)
            val night = repo.sleepNights(now, 7).firstOrNull()
            val stages = night?.let { repo.stagesOf(it) }
            // Resting HR for the morning that night ended, against the days before it.
            val restingByDay = night?.let { n ->
                val wake = Instant.ofEpochMilli(n.endMillis).atZone(zone).toLocalDate()
                AgentDatabase.get(appContext).trackerDayDao().since(wake.minusDays(8).toString())
                    .filter { java.time.LocalDate.parse(it.date) <= wake }.mapNotNull { r -> r.restingHeartRate?.let { r.date to it } }
            }.orEmpty()
            val wakeDay = night?.let { Instant.ofEpochMilli(it.endMillis).atZone(zone).toLocalDate().toString() }
            val resting = restingByDay.lastOrNull()?.takeIf { it.first == wakeDay }?.second
            val usual = com.agentos.core.health.RestingHeartRate.baseline(restingByDay.filter { it.first != wakeDay }.map { it.second })
            var summary = com.agentos.core.health.SleepSummary.describe(night, stages, resting, usual, zone)
            if (night != null && now - night.endMillis > 36 * 3_600_000L) {
                val day = java.text.SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(night.endMillis))
                summary = "There's no record for last night. Your last recorded sleep was on $day: " + summary.replaceFirstChar { it.lowercase() }
            }
            buildMap {
                put("summary", summary.asParam())
                night?.let { put("hours", it.hours.asParam()) }
                stages?.score?.let { put("score", it.asParam()) }
                resting?.let { put("restingHeartRate", it.asParam()) }
            }
        }
}
