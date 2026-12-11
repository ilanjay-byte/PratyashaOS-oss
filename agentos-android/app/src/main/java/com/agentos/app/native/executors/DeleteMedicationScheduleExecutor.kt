package com.agentos.app.native.executors

import android.content.Context
import com.agentos.app.alarm.AlarmScheduler
import com.agentos.app.data.AgentDatabase
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.asParam

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — the plan's required explicit on-device delete
 * control for a medication record. Cancels every real `AlarmManager` registration
 * [SetMedicationScheduleExecutor] created for it (via its persisted `alarmRequestCodes`) before
 * removing the row — same "cancel the real thing before forgetting it existed" ordering
 * [com.agentos.app.proactive.MedicationScheduleSweep] uses for automatic expiry.
 */
class DeleteMedicationScheduleExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ) = executeGuarded(ToolNames.DELETE_MEDICATION_SCHEDULE, appContext) {
        val id = (parameters["id"] as? ParamValue.StringValue)?.value ?: error("missing 'id' parameter")
        val dao = AgentDatabase.get(appContext).medicationScheduleDao()
        val entity = dao.get(id) ?: error("no medication schedule found for id=$id")
        entity.requestCodes().forEach { requestCode -> AlarmScheduler.cancel(appContext, requestCode) }
        dao.delete(id)
        mapOf("name" to entity.name.asParam())
    }
}
