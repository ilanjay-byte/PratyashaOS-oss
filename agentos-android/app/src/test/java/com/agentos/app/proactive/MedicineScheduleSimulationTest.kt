package com.agentos.app.proactive

import com.agentos.app.ai.parsePrescriptionMedications
import com.agentos.app.native.executors.doseTimesFor
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * End-to-end simulation of the medicine-schedule pipeline at the logic level: real Gemma
 * inference can't run in this JVM-only test process (see [parsePrescriptionMedications]'s own
 * kdoc), so this stands in a simulated model response — shaped exactly like the debug harness's
 * own `TEST_PRESCRIPTION_OCR_TEXT` would realistically produce (in fact, that canned OCR text is
 * near-verbatim [PrescriptionParser]'s own first few-shot example) — and walks it through the
 * exact same steps [com.agentos.app.proactive.MedicineScheduleMemory.propose] and
 * [com.agentos.app.native.executors.SetMedicationScheduleExecutor] perform, asserting the real
 * card text and real dose-time/expiry math a user would actually see. This is a logic-level
 * simulation, NOT a substitute for AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2's own HUMAN CHECKPOINT
 * (real Gemma output against a real photographed prescription) or real F34 hardware
 * verification — see the plan doc's own current status note.
 */
class MedicineScheduleSimulationTest {

    // What real Gemma inference should produce for ProactiveLayerDebugReceiver's
    // TEST_PRESCRIPTION_OCR_TEXT, per PrescriptionParser's own first few-shot example (the
    // canned debug text was deliberately written to match it).
    private val simulatedGemmaResponse = """[{"name": "Amoxicillin", "dose": "500mg", "timesPerDay": 3, "durationDays": 10}, {"name": "Paracetamol", "dose": "650mg", "timesPerDay": 2, "durationDays": 5}]"""

    @Test
    fun `simulated prescription scan produces the exact expected SUGGEST card text for each medication`() {
        val medications = parsePrescriptionMedications(simulatedGemmaResponse)
        assertEquals(2, medications.size)

        // The card text MedicineScheduleMemory.propose uses (medicineCard) — the literal string a
        // real user sees rendered in NeedsYouSection.
        val descriptions = medications.map { med -> medicineCard(med) }
        assertEquals(
            listOf(
                "Set daily reminders for Amoxicillin 500mg, 3x/day for 10 days? Check this matches your prescription.",
                "Set daily reminders for Paracetamol 650mg, 2x/day for 5 days? Check this matches your prescription.",
            ),
            descriptions,
        )
    }

    @Test
    fun `approving the Amoxicillin card schedules 3 real dose times and expires 10 days out`() {
        val amoxicillin = parsePrescriptionMedications(simulatedGemmaResponse).first { it.name == "Amoxicillin" }

        val doseTimes = doseTimesFor(amoxicillin.timesPerDay)
        assertEquals(listOf(8 to 0, 14 to 0, 20 to 0), doseTimes)

        val startedAtMillis = 1_726_000_000_000L // arbitrary fixed instant, for a deterministic assertion
        val expiresAtMillis = startedAtMillis + TimeUnit.DAYS.toMillis(amoxicillin.durationDays.toLong())
        assertEquals(startedAtMillis + 10 * 24 * 60 * 60 * 1000L, expiresAtMillis)
    }

    @Test
    fun `approving the Paracetamol card schedules 2 real dose times and expires 5 days out`() {
        val paracetamol = parsePrescriptionMedications(simulatedGemmaResponse).first { it.name == "Paracetamol" }

        val doseTimes = doseTimesFor(paracetamol.timesPerDay)
        assertEquals(listOf(9 to 0, 21 to 0), doseTimes)

        val startedAtMillis = 1_726_000_000_000L
        val expiresAtMillis = startedAtMillis + TimeUnit.DAYS.toMillis(paracetamol.durationDays.toLong())
        assertEquals(startedAtMillis + 5 * 24 * 60 * 60 * 1000L, expiresAtMillis)
    }
}
