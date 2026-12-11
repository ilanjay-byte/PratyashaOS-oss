package com.agentos.app.native.executors

import android.content.Context
import com.agentos.app.alarm.AlarmScheduler
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.MedicationScheduleEntity
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import java.util.UUID
import java.util.concurrent.TimeUnit

// Fixed, evenly-spaced dose times across waking hours — a real scheduling decision, not
// user-configurable in this first pass (same "one documented answer to a genuinely ambiguous
// question" reasoning DateTimePhraseParser's own day-of-week convention documents for itself).
// 1x/day defaults to a normal morning dose time; 2-4x/day space doses roughly 4-6 hours apart
// within a 8am-8pm window rather than attempting to infer meal times from OCR text that rarely
// states them.
private val DOSE_TIMES: Map<Int, List<Pair<Int, Int>>> = mapOf(
    1 to listOf(9 to 0),
    2 to listOf(9 to 0, 21 to 0),
    3 to listOf(8 to 0, 14 to 0, 20 to 0),
    4 to listOf(8 to 0, 12 to 0, 16 to 0, 20 to 0),
)

/** The pure half of the dose-time decision — top-level so [SetMedicationScheduleExecutorTest]
 *  can exercise it directly without constructing [SetMedicationScheduleExecutor] (whose
 *  [executeGuarded] call needs a real Android `Context`), same "extract the pure branch"
 *  pattern [com.agentos.app.native.executors.stepsToday] already uses. */
internal fun doseTimesFor(timesPerDay: Int): List<Pair<Int, Int>> =
    DOSE_TIMES[timesPerDay.coerceIn(1, 4)] ?: DOSE_TIMES.getValue(1)

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — the medicine-schedule SUGGEST card's approval
 * action. Creates one real [AlarmScheduler] alarm per computed dose time (see [DOSE_TIMES]) and
 * records a [MedicationScheduleEntity] so [DeleteMedicationScheduleExecutor]/
 * [com.agentos.app.proactive.MedicationScheduleSweep] can find and cancel every one of them
 * later — an alarm created here with nothing tracking it back to this record would be
 * impossible to clean up.
 */
class SetMedicationScheduleExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(ToolNames.SET_MEDICATION_SCHEDULE, appContext) {
        val name = (parameters["name"] as? ParamValue.StringValue)?.value ?: error("missing 'name' parameter")
        val dose = (parameters["dose"] as? ParamValue.StringValue)?.value ?: error("missing 'dose' parameter")
        val timesPerDay = (parameters["timesPerDay"] as? ParamValue.IntValue)?.value ?: error("missing 'timesPerDay' parameter")
        val durationDays = (parameters["durationDays"] as? ParamValue.IntValue)?.value ?: error("missing 'durationDays' parameter")

        // Optional, from a spoken schedule ("every 3 days at 5 pm starting today"); a
        // prescription card passes none of these and keeps the fixed daily dose times.
        val intervalDays = ((parameters["intervalDays"] as? ParamValue.IntValue)?.value ?: 1).coerceIn(1, 31)
        val hour = (parameters["hour"] as? ParamValue.IntValue)?.value?.takeIf { it in 0..23 }
        val minute = (parameters["minute"] as? ParamValue.IntValue)?.value?.takeIf { it in 0..59 } ?: 0
        val startTomorrow = (parameters["startTomorrow"] as? ParamValue.StringValue)?.value == "true"
        val zone = java.time.ZoneId.systemDefault()
        val times = if (hour != null) listOf(hour to minute) else doseTimesFor(timesPerDay)
        val doseWords = if (dose == "your dose") "your dose" else dose
        val alarms = times.map { (h, m) ->
            val alarm = AlarmScheduler.schedule(
                appContext, h, m,
                label = if (dose == "your dose") name else "$name $dose",
                message = "Time to take $doseWords of $name",
                owner = com.agentos.app.alarm.AlarmStore.OWNER_MEDICATION,
            )
            com.agentos.app.alarm.AlarmStore.setIntervalDays(appContext, alarm.requestCode, intervalDays)
            if (hour != null || startTomorrow) {
                val first = com.agentos.core.health.MedicationTiming.firstDoseMillis(System.currentTimeMillis(), h, m, startTomorrow, zone)
                if (first != alarm.triggerMillis) AlarmScheduler.reschedule(appContext, alarm, first)
                alarm.copy(triggerMillis = first)
            } else alarm
        }
        val requestCodes = alarms.map { it.requestCode }

        val now = System.currentTimeMillis()
        val entity = MedicationScheduleEntity(
            id = UUID.randomUUID().toString(),
            name = name,
            dose = dose,
            timesPerDay = timesPerDay,
            durationDays = durationDays,
            startedAtMillis = now,
            expiresAtMillis = now + TimeUnit.DAYS.toMillis(durationDays.toLong()),
            alarmRequestCodes = MedicationScheduleEntity.encodeRequestCodes(requestCodes),
            createdAt = now,
        )
        AgentDatabase.get(appContext).medicationScheduleDao().insert(entity)
        // AGENTOS_HEALTH_FITNESS_PLAN.md goal 6 — offer (never apply) a drug-class exercise
        // precaution; failure here must not undo the schedule the user just approved.
        runCatching { com.agentos.app.health.HealthPrecautionProposer.proposeFor(appContext, name, durationDays) }

        mapOf(
            "name" to name.asParam(),
            "dose" to dose.asParam(),
            "timesPerDay" to timesPerDay.asParam(),
            "durationDays" to durationDays.asParam(),
            "intervalDays" to intervalDays.asParam(),
            "firstDose" to (alarms.minOfOrNull { it.triggerMillis } ?: 0L).asParam(),
            "doseTimes" to times.joinToString(", ") { (h, m) -> java.time.LocalTime.of(h, m).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.ENGLISH)) }.asParam(),
        )
    }
}
