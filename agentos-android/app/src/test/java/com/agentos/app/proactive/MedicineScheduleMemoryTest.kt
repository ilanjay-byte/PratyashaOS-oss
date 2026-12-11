package com.agentos.app.proactive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gate added after a real F34 hardware finding — see [MedicineScheduleMemory.
 * OCR_CONFIDENCE_THRESHOLD]'s own kdoc: a genuinely garbled real prescription photo's OCR text
 * got confidently fabricated into two plausible-looking, entirely fake medications instead of
 * being declined. This is what proves the fix actually blocks that class of input, not just the
 * grammar/parsing bug found alongside it.
 */
class MedicineScheduleMemoryTest {

    @Test
    fun `rejects OCR confidence below the threshold`() {
        // The real, garbled OCR text from the F34 test that got fabricated into fake medications
        // — its Tesseract confidence isn't logged from that run, but any low value must be
        // rejected regardless of the exact number.
        assertFalse(MedicineScheduleMemory.passesOcrConfidenceGate(0.2f))
        assertFalse(MedicineScheduleMemory.passesOcrConfidenceGate(0.0f))
    }

    @Test
    fun `rejects PaddleOCR confidences the old 0_55 gate let through`() {
        // phase_d/calibration/RESULTS.md: real PaddleOCR captures with a mangled drug line
        // ("Tab.Gipii" for Glimepiride, "Tab.Cetig" for Cetirizine) scored 0.860-0.869 overall —
        // the band the old 0.55 threshold waved through and the calibrated cutoff now rejects.
        assertFalse(MedicineScheduleMemory.passesOcrConfidenceGate(0.86f))
        assertFalse(MedicineScheduleMemory.passesOcrConfidenceGate(0.6f))
    }

    @Test
    fun `accepts OCR confidence at or above the threshold`() {
        assertTrue(MedicineScheduleMemory.passesOcrConfidenceGate(MedicineScheduleMemory.OCR_CONFIDENCE_THRESHOLD))
        assertTrue(MedicineScheduleMemory.passesOcrConfidenceGate(0.9f))
    }
}
