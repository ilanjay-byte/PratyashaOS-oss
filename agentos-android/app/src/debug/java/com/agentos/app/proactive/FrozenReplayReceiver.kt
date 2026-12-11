package com.agentos.app.proactive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.PowerManager
import android.util.Log
import com.agentos.app.ai.BackstopLevel
import com.agentos.app.ai.ExtractionConfig
import com.agentos.app.ai.ParsedMedication
import com.agentos.app.ai.HandwritingReader
import com.agentos.app.ai.PrescriptionParser
import com.agentos.app.ai.applyBackstop
import com.agentos.app.ai.parsePrescriptionMedications
import com.agentos.app.ai.repairTruncatedJsonArray
import com.agentos.app.native.executors.OcrAccelerator
import com.agentos.app.native.executors.PaddleOcrEngine
import com.agentos.app.native.executors.summarizeLines
import com.agentos.app.native.executors.TesseractOcrEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * phase_d/FROZEN_REPLAY_RESULTS.md (E1/E3/E4) — replays the frozen E2 captures through a chosen
 * extraction configuration without recapturing. Debug source set only; nothing here is reachable
 * from a release build or changes a production default.
 *
 * Inputs: files/frozen_replay/in/ids.txt (one capture id per line) and, per id, <id>.ocr.txt (the
 * PaddleOCR text saved at capture time) and <id>.jpg (the raw camera JPEG). phase_d/run_replay.sh
 * pushes them. Output: files/frozen_replay/out/<run>.jsonl, one JSON object per capture per
 * repeat. Runs are serialized (one model load at a time) and hold a partial wake lock.
 *
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.debug.FROZEN_REPLAY \
 *     --es run C5_r1 --es config C5 [--ei repeats 3] [--es ids D05_c1_...,D06_c2_...]
 *
 * config: C1 Tesseract re-OCR of the JPEG + production extraction · C5 saved PaddleOCR text +
 * production extraction (the output also carries the NONE/STOPLIST_ONLY backstop levels, i.e. C2
 * and C3, from the same generation) · C4 as C5 with the prompt-primed repetition penalty on
 * (production runs Qwen2-VL-2B without it) · C6 as C5 with line-scoped extraction ·
 * HYBRID runs Milestone 2's live path on the JPEG (rotated-crop OCR, Qwen2-VL re-reading the Rx
 * lines via HandwritingReader, production extraction from that text; ocr_conf is PaddleOCR's, for
 * the gate) · PADDLE_REOCR re-runs PaddleOCR on the JPEG
 * only (checks the saved text is reproducible), no extraction · C7 re-runs PaddleOCR on the JPEG
 * with rotated boxes and perspective crops (PaddleOcrEngine orientedBoxes) + production extraction ·
 * OCR_BENCH (phase_d/ocr_eval) runs rotated-crop OCR only, with --es rec mobile|en|server (en/server
 * read files/frozen_replay/models/<rec>/{rec.onnx,dict.txt}) and --es accel
 * CPU|XNNPACK|NNAPI|NNAPI_FP16, recording per-stage timings; --es fixed det|both swaps in the
 * fixed-input-shape detector (and, for "both", the fixed 48x960 mobile recognizer) from
 * files/frozen_replay/models/fixed/ · BACKSTOP_ONLY generates nothing: it reads <id>.raw.txt (another
 * model's raw JSON output, e.g. Qwen2-VL-2B's from phase_d/vlm_eval) and <id>.ocr.txt (the text to
 * ground against) and runs PrescriptionParser's own parse + truncation repair + every
 * [BackstopLevel], so an external model's output is judged by exactly the app's backstop. Progress logs under tag
 * "FrozenReplay".
 */
class FrozenReplayReceiver : BroadcastReceiver() {
    private companion object {
        const val TAG = "FrozenReplay"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val serial = Mutex()
    }

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val run = intent.getStringExtra("run") ?: error("--es run <name> is required")
        val configName = intent.getStringExtra("config") ?: error("--es config <C1|C4|C5|C6|C7|HYBRID|PADDLE_REOCR|OCR_BENCH|BACKSTOP_ONLY> is required")
        val repeats = intent.getIntExtra("repeats", 1)
        val only = intent.getStringExtra("ids")?.split(",")?.map { it.trim() }?.toSet()
        val rec = intent.getStringExtra("rec") ?: "mobile"
        val accel = OcrAccelerator.valueOf(intent.getStringExtra("accel") ?: "CPU")
        val fixed = intent.getStringExtra("fixed") ?: "none"
        applyEngineDebugExtras(intent)
        // Not goAsync(): a full replay takes far longer than any broadcast timeout. The app is
        // the device owner, so its process outlives the receiver; results go to a file, not back
        // through the broadcast.
        scope.launch { serial.withLock { replay(appContext, run, configName, repeats, only, rec, accel, fixed) } }
        Log.i(TAG, "queued run=$run config=$configName repeats=$repeats")
    }

    private suspend fun replay(
        appContext: Context, run: String, configName: String, repeats: Int, only: Set<String>?,
        rec: String, accel: OcrAccelerator, fixed: String,
    ) {
        val inDir = File(appContext.filesDir, "frozen_replay/in")
        val outFile = File(appContext.filesDir, "frozen_replay/out/$run.jsonl").apply { parentFile?.mkdirs(); delete() }
        val ids = File(inDir, "ids.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && (only == null || it in only) }
        val extraction = when (configName) {
            "C1", "C5", "C7", "HYBRID" -> ExtractionConfig.PRODUCTION
            "C4" -> ExtractionConfig(repetitionPenalty = true)
            "C6" -> ExtractionConfig(lineScoped = true)
            "PADDLE_REOCR", "OCR_BENCH", "BACKSTOP_ONLY" -> null
            else -> error("unknown config $configName")
        }
        val wakeLock = (appContext.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "agentos:frozen_replay")
        wakeLock.acquire(6 * 60 * 60 * 1000L)
        val tesseract by lazy { TesseractOcrEngine(appContext) }
        val paddle by lazy { PaddleOcrEngine(appContext) }
        val paddleOriented by lazy { PaddleOcrEngine(appContext, orientedBoxes = true) }
        val bench by lazy {
            val dir = File(appContext.filesDir, "frozen_replay/models/$rec")
            val fixedDir = File(appContext.filesDir, "frozen_replay/models/fixed")
            val detOverride = if (fixed == "det" || fixed == "both") File(fixedDir, "det_736x960.onnx") else null
            when {
                fixed == "both" -> PaddleOcrEngine(appContext, orientedBoxes = true, recModelOverride = File(fixedDir, "rec_48x960.onnx"),
                    accelerator = accel, detModelOverride = detOverride, recFixedWidth = 960)
                rec == "mobile" -> PaddleOcrEngine(appContext, orientedBoxes = true, accelerator = accel, detModelOverride = detOverride)
                else -> PaddleOcrEngine(appContext, orientedBoxes = true, recModelOverride = File(dir, "rec.onnx"),
                    recDictOverride = File(dir, "dict.txt"), accelerator = accel, detModelOverride = detOverride)
            }
        }
        Log.i(TAG, "START run=$run config=$configName ids=${ids.size} repeats=$repeats rec=$rec accel=$accel fixed=$fixed")
        try {
            for ((i, id) in ids.withIndex()) {
                for (rep in 1..repeats) {
                    val out = JSONObject().put("run", run).put("config", configName).put("capture_id", id).put("rep", rep)
                    try {
                        if (configName == "BACKSTOP_ONLY") {
                            val raw = File(inDir, "$id.raw.txt").readText()
                            val text = File(inDir, "$id.ocr.txt").readText()
                            val parsed = try {
                                parsePrescriptionMedications(raw)
                            } catch (e: org.json.JSONException) {
                                repairTruncatedJsonArray(raw)?.let { parsePrescriptionMedications(it) } ?: emptyList()
                            }
                            out.put("ocr_source", "external").put("model", "external").put("raw", raw)
                                .put("parsed", meds(parsed))
                                .put("proposed", JSONObject().apply {
                                    BackstopLevel.values().forEach { put(it.name, meds(applyBackstop(it, parsed, text))) }
                                })
                                .put("error", JSONObject.NULL)
                            outFile.appendText(out.toString() + "\n")
                            Log.i(TAG, "run=$run ${i + 1}/${ids.size} rep=$rep $id")
                            continue
                        }
                        if (configName == "OCR_BENCH") {
                            val bytes = File(inDir, "$id.jpg").readBytes()
                            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            val t0 = System.nanoTime()
                            val lines = bench.recognizeLines(bitmap)
                            val ms = (System.nanoTime() - t0) / 1_000_000
                            val (text, conf) = summarizeLines(lines)
                            val t = bench.lastTimings
                            out.put("ocr_source", "paddle_bench").put("rec", rec).put("accel", accel.name).put("fixed", fixed)
                                .put("ocr_text", text).put("ocr_conf", conf.toDouble()).put("ocr_ms", ms)
                                .put("load_ms", t?.loadMs).put("det_ms", t?.detMs).put("rec_ms", t?.recMs).put("crops", t?.crops)
                                .put("rss_kb", rssKb())
                                .put("lines", JSONArray(lines.map {
                                    JSONObject().put("crop", it.crop).put("conf", it.confidence.toDouble()).put("text", it.text)
                                }))
                                .put("error", JSONObject.NULL)
                            outFile.appendText(out.toString() + "\n")
                            Log.i(TAG, "run=$run ${i + 1}/${ids.size} rep=$rep $id ocr_ms=$ms")
                            continue
                        }
                        val ocrText: String
                        when (configName) {
                            "HYBRID" -> {
                                // Milestone 2's live path on a frozen photo: rotated-crop OCR
                                // with crops (ReadPrescriptionExecutor), Qwen2-VL re-reading the
                                // Rx lines (HandwritingReader), then extraction from that text.
                                val bytes = File(inDir, "$id.jpg").readBytes()
                                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                val t0 = System.nanoTime()
                                val page = paddleOriented.recognizePage(bitmap)
                                val (text, conf) = summarizeLines(page.lines)
                                val ocrMs = (System.nanoTime() - t0) / 1_000_000
                                val hybrid = HandwritingReader(appContext).read(page)
                                ocrText = hybrid.text
                                out.put("ocr_source", "hybrid").put("ocr_conf", conf.toDouble()).put("ocr_ms", ocrMs)
                                    .put("paddle_text", text).put("ocr_text", hybrid.text)
                                    .put("reread", hybrid.reread).put("fallbacks", hybrid.fallbacks).put("vlm_ms", hybrid.vlmMs)
                                    .put("readings", JSONObject(hybrid.readings.mapKeys { it.key.toString() }))
                                page.crops.values.forEach { it.recycle() }
                            }
                            "C1", "PADDLE_REOCR", "C7" -> {
                                // Same decode the live capture path uses (ReadPrescriptionExecutor).
                                val bytes = File(inDir, "$id.jpg").readBytes()
                                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                val t0 = System.nanoTime()
                                if (configName == "C1") {
                                    val (text, conf) = tesseract.recognize(bitmap)
                                    ocrText = text
                                    out.put("ocr_source", "tesseract").put("ocr_conf", conf.toDouble())
                                } else {
                                    val lines = (if (configName == "C7") paddleOriented else paddle).recognizeLines(bitmap)
                                    ocrText = lines.joinToString("\n") { it.text }
                                    val totalChars = lines.sumOf { it.text.length }
                                    out.put("ocr_source", if (configName == "C7") "paddle_reocr_oriented" else "paddle_reocr").put("ocr_conf",
                                        if (totalChars == 0) 0.0 else lines.sumOf { it.confidence.toDouble() * it.text.length } / totalChars)
                                        .put("lines", JSONArray(lines.map { JSONObject().put("conf", it.confidence.toDouble()).put("text", it.text) }))
                                }
                                out.put("ocr_ms", (System.nanoTime() - t0) / 1_000_000).put("ocr_text", ocrText)
                            }
                            else -> {
                                ocrText = File(inDir, "$id.ocr.txt").readText()
                                out.put("ocr_source", "saved_paddleocr")
                            }
                        }
                        if (extraction != null) {
                            val trace = PrescriptionParser(appContext, extraction).trace(ocrText)
                            out.put("model", extraction.model.name)
                                .put("model_input", trace.modelInput ?: JSONObject.NULL)
                                .put("raw", trace.raw ?: JSONObject.NULL)
                                .put("parsed", meds(trace.parsed))
                                .put("proposed", JSONObject().apply {
                                    BackstopLevel.values().forEach { put(it.name, meds(trace.proposed.getValue(it))) }
                                })
                                .put("load_ms", trace.loadMs).put("generate_ms", trace.generateMs)
                                .put("rss_before_kb", trace.rssBeforeLoadKb).put("rss_after_kb", trace.rssAfterGenerateKb)
                                .put("error", trace.error ?: JSONObject.NULL)
                        }
                    } catch (e: Exception) {
                        out.put("error", e.toString())
                    }
                    outFile.appendText(out.toString() + "\n")
                    Log.i(TAG, "run=$run ${i + 1}/${ids.size} rep=$rep $id error=${out.opt("error")}")
                }
            }
            Log.i(TAG, "DONE run=$run -> ${outFile.absolutePath}")
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }

    private fun rssKb(): Long = runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("VmRSS:") }
            .split(Regex("\\s+"))[1].toLong()
    }.getOrDefault(-1L)

    private fun meds(list: List<ParsedMedication>) = JSONArray(list.map {
        JSONObject().put("name", it.name).put("dose", it.dose)
            .put("timesPerDay", it.timesPerDay).put("durationDays", it.durationDays)
    })
}
