package com.agentos.app.proactive

import com.agentos.app.alarm.AlarmStore
import com.agentos.app.alarm.ScheduledAlarm
import org.junit.Assert.assertEquals
import org.junit.Test

class MedicationAlarmOrphanSweepTest {
    private fun alarm(rc: Int, label: String, message: String?) = ScheduledAlarm(rc, 9, 0, label, 0L, message)

    @Test
    fun `only unreferenced medication alarms are swept, never the user's own`() {
        val alarms = listOf(
            alarm(1, "Metformin 500 mg", "Time to take 500 mg of Metformin"), // legacy, orphaned → swept
            alarm(2, "Atorvastatin 10mg", "Time to take 10mg of Atorvastatin"), // legacy, still scheduled → kept
            alarm(3, "Glimepiride 1mg", "Time to take 1mg of Glimepiride"), // tagged, orphaned → swept
            alarm(4, "AgentOS alarm", null), // user wake-up alarm → kept
            alarm(5, "AgentOS alarm", "Time to take my pills"), // user alarm, medication-sounding → kept
            alarm(6, "Pills", "Time to take 2 of Pills extra"), // label doesn't match message → kept
        )
        val owners = mapOf(3 to AlarmStore.OWNER_MEDICATION)
        val swept = MedicationScheduleSweep.orphanedMedicationAlarms(alarms, referencedRequestCodes = setOf(2)) { owners[it] }
        assertEquals(listOf(1, 3), swept)
    }

    @Test
    fun `a tagged alarm referenced by a schedule is kept`() {
        val swept = MedicationScheduleSweep.orphanedMedicationAlarms(
            listOf(alarm(7, "x", "y")), setOf(7),
        ) { AlarmStore.OWNER_MEDICATION }
        assertEquals(emptyList<Int>(), swept)
    }
}
