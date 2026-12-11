package com.agentos.app.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Offline re-scoring tool, not a regular test: re-applies the production backstop
 * ([BackstopLevel.FULL]) to the parsed model output a frozen-replay run logged, so a change to the
 * deterministic post-processing can be scored on all 49 captures without re-running the model on
 * the phone. Skipped unless `BACKSTOP_REPLAY_IN` (a frozen-replay .jsonl) is set; writes the same
 * rows with `proposed.FULL` replaced to `BACKSTOP_REPLAY_OUT`, for phase_d's scorers. The text is the
 * row's `ocr_text`, or its `model_input` for text-input configs (C5), which log no `ocr_text`.
 */
class BackstopReplayTest {
    @Test
    fun replay() {
        val input = System.getenv("BACKSTOP_REPLAY_IN")
        assumeTrue("BACKSTOP_REPLAY_IN not set", input != null)
        val output = File(System.getenv("BACKSTOP_REPLAY_OUT") ?: "$input.rebackstop.jsonl")
        output.printWriter().use { out ->
            File(input!!).forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                val row = JSONObject(line)
                val parsed = row.optJSONArray("parsed") ?: JSONArray()
                val medications = (0 until parsed.length()).map { i ->
                    val m = parsed.getJSONObject(i)
                    ParsedMedication(m.getString("name"), m.getString("dose"), m.getInt("timesPerDay"), m.getInt("durationDays"))
                }
                val full = applyBackstop(BackstopLevel.FULL, dropDuplicateMedications(medications), row.optString("ocr_text").ifEmpty { row.getString("model_input") })
                val proposed = row.optJSONObject("proposed") ?: JSONObject()
                proposed.put("FULL", JSONArray(full.map { JSONObject(mapOf("name" to it.name, "dose" to it.dose, "timesPerDay" to it.timesPerDay, "durationDays" to it.durationDays, "timesPerDayRead" to it.timesPerDayRead, "durationRead" to it.durationRead)) }))
                row.put("proposed", proposed)
                out.println(row.toString())
            }
        }
    }
}
