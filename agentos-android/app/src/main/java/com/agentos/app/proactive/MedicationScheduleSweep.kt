package com.agentos.app.proactive

import android.content.Context
import android.util.Log
import com.agentos.app.alarm.AlarmScheduler
import com.agentos.app.alarm.AlarmStore
import com.agentos.app.alarm.ScheduledAlarm
import com.agentos.app.data.AgentDatabase

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — automatic cleanup for a medication course
 * once its stated duration elapses. Unlike [DeleteMedicationScheduleExecutor], this is never
 * user-initiated — it's the periodic half of "explicit delete control", ensuring a course that's
 * simply over (the user never explicitly deleted it) doesn't keep ringing daily reminders
 * forever. Piggybacks on [ScheduledIntentSweepWorker]'s existing 15-minute cadence rather than
 * scheduling a second periodic worker for a check this cheap.
 */
object MedicationScheduleSweep {
    private const val TAG = "MedicationScheduleSweep"

    suspend fun sweep(appContext: Context) {
        val dao = AgentDatabase.get(appContext).medicationScheduleDao()
        val expired = dao.allExpired(System.currentTimeMillis())
        for (entity in expired) {
            entity.requestCodes().forEach { requestCode -> AlarmScheduler.cancel(appContext, requestCode) }
            dao.delete(entity.id)
            Log.i(TAG, "sweep: expired medication schedule for ${entity.name} (id=${entity.id})")
        }
        sweepOrphanedAlarms(appContext)
    }

    /**
     * Cancels medication reminder alarms whose schedule row no longer exists — e.g. a destructive
     * DB rebuild wiped `medication_schedule` while the alarms (SharedPreferences, see AlarmStore)
     * survived and kept ringing; found for real on the F34 2026-11-04 (a leftover "Metformin
     * 500 mg" alarm from the Phase D mock prescriptions). Runs at app start, at boot before
     * BootRescheduleReceiver re-arms anything, and on the 15-minute sweep. Never touches an alarm
     * it can't positively identify as a medication reminder — see [orphanedMedicationAlarms].
     */
    suspend fun sweepOrphanedAlarms(appContext: Context): List<Int> {
        val referenced = AgentDatabase.get(appContext).medicationScheduleDao().all().flatMap { it.requestCodes() }.toSet()
        val orphans = orphanedMedicationAlarms(AlarmScheduler.allPending(appContext), referenced) { AlarmStore.owner(appContext, it) }
        for (requestCode in orphans) {
            AlarmScheduler.cancel(appContext, requestCode)
            Log.i(TAG, "sweepOrphanedAlarms: cancelled orphaned medication alarm requestCode=$requestCode")
        }
        return orphans
    }

    private val LEGACY_MESSAGE = Regex("^Time to take (.+) of (.+)$")

    /**
     * The pure decision. An alarm is a medication reminder only if it's tagged
     * [AlarmStore.OWNER_MEDICATION], or — for alarms created before tagging existed — its label
     * and message are *both* exactly what SetMedicationScheduleExecutor writes ("<name> <dose>" +
     * "Time to take <dose> of <name>"). A user's own alarm ("time to take my pills", label
     * "AgentOS alarm") never satisfies both, so it is never swept.
     */
    internal fun orphanedMedicationAlarms(
        alarms: List<ScheduledAlarm>,
        referencedRequestCodes: Set<Int>,
        ownerOf: (Int) -> String?,
    ): List<Int> = alarms.filter { alarm ->
        alarm.requestCode !in referencedRequestCodes && isMedicationAlarm(alarm, ownerOf(alarm.requestCode))
    }.map { it.requestCode }

    internal fun isMedicationAlarm(alarm: ScheduledAlarm, owner: String?): Boolean {
        if (owner == AlarmStore.OWNER_MEDICATION) return true
        if (owner != null) return false
        val m = LEGACY_MESSAGE.matchEntire(alarm.message ?: return false) ?: return false
        val (dose, name) = m.destructured
        return alarm.label == "$name $dose"
    }
}
