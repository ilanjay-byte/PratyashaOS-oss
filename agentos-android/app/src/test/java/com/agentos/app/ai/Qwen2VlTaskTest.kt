package com.agentos.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The pure pieces of the Qwen2-VL-2B migration: the ChatML prompt shape every task sends through
 * [Qwen2VlEngine], the duplicate filter [PrescriptionParser] applies to Qwen2-VL's output, and the
 * cleanup [WorkoutPhrasing] applies to its one-sentence answer. Native inference itself isn't
 * unit-testable here (see [com.agentos.llama.LlamaInference]); it is verified on the F34.
 */
class Qwen2VlTaskTest {

    @Test
    fun `chatPrompt puts instructions in a system turn and leaves the assistant turn open`() {
        assertEquals(
            "<|im_start|>system\nRULES<|im_end|>\n<|im_start|>user\nUser said: \"call mom\"<|im_end|>\n<|im_start|>assistant\n",
            Qwen2VlEngine.chatPrompt("RULES", "User said: \"call mom\""),
        )
    }

    @Test
    fun `chatPrompt without instructions has no system turn`() {
        assertEquals(
            "<|im_start|>user\nhello<|im_end|>\n<|im_start|>assistant\n",
            Qwen2VlEngine.chatPrompt(null, "hello"),
        )
    }

    @Test
    fun `chatPrompt keeps the fixed instructions as a shared prefix so the engine can cache them`() {
        val a = Qwen2VlEngine.chatPrompt("RULES", "User said: \"call mom\"")
        val b = Qwen2VlEngine.chatPrompt("RULES", "User said: \"where am i\"")
        val shared = a.commonPrefixWith(b)
        assertEquals("<|im_start|>system\nRULES<|im_end|>\n<|im_start|>user\nUser said: \"", shared)
    }

    @Test
    fun `duplicate medications collapse to the first, case and trailing punctuation ignored`() {
        // Shape of a real Qwen2-VL-2B repetition run (D05_c2: Paracetamol repeated until the token limit).
        val repeated = List(7) { ParsedMedication("Paracetamol", "650mg", 2, 5) } +
            ParsedMedication("paracetamol.", "650 mg", 1, 7) +
            ParsedMedication("Cetirizine", "10mg", 1, 5)
        assertEquals(
            listOf(ParsedMedication("Paracetamol", "650mg", 2, 5), ParsedMedication("Cetirizine", "10mg", 1, 5)),
            dropDuplicateMedications(repeated),
        )
    }

    @Test
    fun `distinct medications are untouched`() {
        val meds = listOf(ParsedMedication("Metformin", "500mg", 2, 90), ParsedMedication("Avas", "10mg", 1, 90))
        assertEquals(meds, dropDuplicateMedications(meds))
    }

    @Test
    fun `firstSentenceLine strips the quotes Qwen2-VL wraps answers in`() {
        // Verbatim F34 output (phase_d/logs/vlm_eval/llm_tasks, 4.5 h rest case).
        assertEquals(
            "Today, try to get a good night's sleep and focus on light activities to avoid fatigue.",
            firstSentenceLine("\"Today, try to get a good night's sleep and focus on light activities to avoid fatigue.\""),
        )
        assertEquals("Rest well today.", firstSentenceLine("“Rest well today.”\nExtra line"))
    }

    @Test
    fun `firstSentenceLine keeps an unquoted first line, caps length, and rejects blanks`() {
        assertEquals("A moderate workout would be a good choice.", firstSentenceLine("\n  A moderate workout would be a good choice.\n"))
        assertEquals(220, firstSentenceLine("x".repeat(300))!!.length)
        assertNull(firstSentenceLine("  \n \"\" \n"))
    }
}
