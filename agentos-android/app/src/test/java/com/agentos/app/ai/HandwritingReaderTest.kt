package com.agentos.app.ai

import com.agentos.app.native.executors.RecognizedLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure parts of [HandwritingReader]: which lines Qwen2-VL re-reads, which of its readings are
 * used, and how the page text is reassembled. Lines below are the verbatim rotated-crop PP-OCRv5
 * reading of frozen capture D14_c1 (phase_d/logs/frozen_replay/raw_e0e384b, C7).
 */
class HandwritingReaderTest {

    private val d14 = listOf(
        "GREEn PARK CLIniC, Bangalore", "Dr. Suresh Kumar", "Patient: Fat'na Sheikh", "Age/sex: 28/",
        "Date:  26109/ 2026", "Diagnosis: UTT", "vitals: Temp 9902", "Rx",
        "1. Cap Nitrofurantonin 10omg-1-0-1 (B)×5day", "S. klemar",
    ).mapIndexed { i, t -> RecognizedLine(t, 0.9f, crop = i) }

    @Test
    fun `re-reads the Rx-evidence line and its neighbours only`() {
        // Line 8 has a 1-0-1 pattern and "Cap"; 7 ("Rx") and 9 (the signature) are its neighbours.
        assertEquals(listOf(7, 8, 9), selectLinesToReread(d14))
    }

    @Test
    fun `neighbours without an OCR line are skipped and overlaps counted once`() {
        val lines = listOf(
            RecognizedLine("Rx", 0.9f, crop = 0),
            RecognizedLine("1. TAB SHELCAL 500mg", 0.9f, crop = 1),
            // crop 2 was detected but recognized as blank, so it has no line
            RecognizedLine("2. TAB ACECLOFENAC 100mg-1-0-1 (BD)", 0.9f, crop = 3),
            RecognizedLine("Advice: light exercise", 0.9f, crop = 4),
        )
        assertEquals(listOf(0, 1, 3, 4), selectLinesToReread(lines))
    }

    @Test
    fun `a page without prescription evidence re-reads nothing`() {
        assertEquals(emptyList<Int>(), selectLinesToReread(d14.take(7)))
    }

    @Test
    fun `usable readings exclude blanks, punctuation-only output and box coordinates`() {
        assertTrue(isUsableReading("1. Cap Nitrofurantoin 100mg - 1-0-1 (BD) x 5 days"))
        assertTrue(isUsableReading("Rx"))
        assertFalse(isUsableReading(""))
        assertFalse(isUsableReading("  \n "))
        assertFalse(isUsableReading("..."))
        // Verbatim F34 outputs where Qwen2-VL answered with a bounding box instead of text.
        assertFalse(isUsableReading("(10,10),(985,985)"))
        assertFalse(isUsableReading("(187,137),(877,912)"))
    }

    @Test
    fun `assembled text replaces re-read lines and keeps the rest in OCR order`() {
        val text = assembleText(d14, mapOf(8 to "1. Cap Nitrofurantoin 100mg - 1-0-1 (BD) x 5 days"))
        val lines = text.lines()
        assertEquals(10, lines.size)
        assertEquals("1. Cap Nitrofurantoin 100mg - 1-0-1 (BD) x 5 days", lines[8])
        assertEquals("Rx", lines[7])
        assertEquals("GREEn PARK CLIniC, Bangalore", lines[0])
    }
}
