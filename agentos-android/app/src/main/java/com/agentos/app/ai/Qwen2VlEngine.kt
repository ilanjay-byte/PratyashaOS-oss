package com.agentos.app.ai

import android.content.Context
import android.util.Log
import com.agentos.llama.LlamaInference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "Qwen2VlEngine"
private const val MODEL_ASSET = "models/qwen2-vl-2b/Qwen2-VL-2B-Instruct-Q4_K_M.gguf"
private const val MODEL_FILE = "Qwen2-VL-2B-Instruct-Q4_K_M.gguf"
// The vision projector (image encoder) — loaded only when a READ task first needs it.
private const val MMPROJ_ASSET = "models/qwen2-vl-2b/mmproj-Qwen2-VL-2B-Instruct-Q8_0.gguf"
private const val MMPROJ_FILE = "mmproj-Qwen2-VL-2B-Instruct-Q8_0.gguf"

// Token budget shared by every task's cached prompt (unified KV): classification ~1.2k, extraction
// ~0.8k + OCR text + 256, phrasing ~0.1k, answers ~0.3k + question + 160. KV is ~28 KB/token for Qwen2-VL-2B's language model, so
// 6144 tokens is ~176 MB. When it fills, the native side drops every cached prefix and re-decodes.
private const val N_CTX = 6144

// 2-4 threads measured fastest on the F34 (2 big + 6 little cores); 8 was 2-3x slower.
private const val N_THREADS = 4

// Free the ~1.1-2.1 GB the model holds once the assistant has been idle this long.
// 10 min (was 3): since the prompt KV is restored from disk on reload, keeping the model longer is
// a pure latency win (~3 s warm vs ~11 s after a reload, F34), and MainActivity releases it at once
// when Android reports memory pressure.
private const val IDLE_UNLOAD_MS = 10 * 60 * 1000L

/**
 * The app's only on-device LLM: Qwen2-VL-2B-Instruct (Apache-2.0), replacing Gemma 3 270M and
 * Qwen3-0.6B (phase_d/vlm_eval/MODEL_CONSOLIDATION.md — on the F34 it matched or beat both on
 * intent classification, prompt interpretation and prescription extraction).
 *
 * One model and one resident llama context, shared by every [Task]. Each task owns a KV-cache
 * sequence that keeps its previous prompt, so a request that starts with the task's fixed
 * instructions only decodes what changed (classification: ~1,150 cached of ~1,160 prompt tokens).
 * Calls are serialized — one context, one decode at a time. The model loads on first use and is
 * unloaded after [IDLE_UNLOAD_MS] without a call, or on [release].
 */
object Qwen2VlEngine {
    // ANSWER (AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B) is open answers; it keeps its own cached
    // instructions like the other text tasks. READ stays sequence 3 (no cache between images).
    enum class Task(val sequence: Int) { CLASSIFY(0), EXTRACT(1), PHRASE(2), READ(3), ANSWER(4) }

    /** One call's cost, for logs and the debug harnesses. */
    data class Stats(val promptTokens: Int, val reusedTokens: Int, val generatedTokens: Int, val loadMs: Long, val generateMs: Long)

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var llama: LlamaInference? = null
    private var idleUnload: Job? = null

    @Volatile
    var lastStats: Stats? = null
        private set

    // Vision-projector load settings (see LlamaInference.loadVision). Settable for the frozen-replay
    // harness's A/B runs; a change reloads the projector on the next READ.
    @Volatile
    var visionWarmup: Boolean = false

    @Volatile
    var visionFlashAttn: Int = 1
    private var loadedVisionConfig: Pair<Boolean, Int>? = null

    // Language-model memory settings (see LlamaInference.load/openContext). Settable for the debug
    // harnesses' A/B runs; a change reloads the model on the next call.
    @Volatile
    var repackWeights: Boolean = true

    // llama.cpp's default 512. 128 shrinks the reserved compute buffer (303 -> 76 MiB) but not what
    // is resident: the logits part is only touched for output tokens, so the F34's peak anonymous
    // memory was the same either way (phase_d/qwen2vl_integration/M2_RESULTS.md).
    @Volatile
    var nUbatch: Int = 512
    private var loadedModelConfig: Pair<Boolean, Int>? = null

    /** Qwen's ChatML turns: an optional system turn, the user turn, an open assistant turn. */
    fun chatPrompt(system: String?, user: String): String {
        val sys = if (system != null) "<|im_start|>system\n$system<|im_end|>\n" else ""
        return "$sys<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n"
    }

    suspend fun generate(
        appContext: Context,
        task: Task,
        prompt: String,
        grammar: String,
        maxTokens: Int,
        repeatPenaltyLastN: Int = 0,
        repeatPenalty: Float = 1.0f,
        /** Streaming: the text generated so far, after each token (whole characters only). */
        onText: ((String) -> Unit)? = null,
    ): String = mutex.withLock {
        idleUnload?.cancel()
        val t0 = System.nanoTime()
        val engine = ensureLoaded(appContext.applicationContext)
        val t1 = System.nanoTime()
        val listener = onText?.let { callback ->
            val bytes = java.io.ByteArrayOutputStream()
            com.agentos.llama.LlamaInference.PieceListener { piece ->
                bytes.write(piece)
                callback(Utf8.completePrefix(bytes.toByteArray()))
            }
        }
        val out = engine.generateCached(task.sequence, prompt, grammar, maxTokens, repeatPenaltyLastN, repeatPenalty, listener)
        val t2 = System.nanoTime()
        val (p, r, g) = engine.lastStats().let { Triple(it[0], it[1], it[2]) }
        // A long decode just happened (cold model, or the instructions changed): keep it on disk
        // so the next reload restores it in well under a second instead of re-decoding.
        if (task != Task.READ && p - r > 256) {
            runCatching { engine.saveSequence(task.sequence, stateFile(appContext, task).absolutePath) }
        }
        lastStats = Stats(p, r, g, (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000)
        Log.i(TAG, "$task: prompt=$p reused=$r generated=$g load=${(t1 - t0) / 1_000_000}ms generate=${(t2 - t1) / 1_000_000}ms")
        idleUnload = scope.launch {
            delay(IDLE_UNLOAD_MS)
            release()
        }
        out
    }

    /**
     * Reads one image: [rgb] is [width]x[height] packed RGB, and [instruction] follows the image in
     * the user turn. Loads the vision projector on first use (~0.7 GB more while loaded). Runs on
     * the READ sequence, which holds no cache between images.
     */
    suspend fun readImage(
        appContext: Context,
        rgb: ByteArray,
        width: Int,
        height: Int,
        instruction: String,
        maxTokens: Int = 64,
    ): String = mutex.withLock {
        idleUnload?.cancel()
        val t0 = System.nanoTime()
        val engine = ensureLoaded(appContext.applicationContext)
        val config = visionWarmup to visionFlashAttn
        if (engine.visionLoaded && loadedVisionConfig != config) engine.unloadVision()
        if (!engine.visionLoaded) {
            val mmproj = withContext(Dispatchers.IO) { copyAssetToInternalStorage(appContext.applicationContext, MMPROJ_ASSET, MMPROJ_FILE) }
            check(engine.loadVision(mmproj.absolutePath, N_THREADS, config.first, config.second)) { "Failed to load $MMPROJ_FILE" }
            loadedVisionConfig = config
        }
        val t1 = System.nanoTime()
        val prompt = chatPrompt(null, LlamaInference.MEDIA_MARKER + instruction)
        val out = engine.generateWithImage(Task.READ.sequence, rgb, width, height, prompt, "", maxTokens)
        val t2 = System.nanoTime()
        val (p, r, g) = engine.lastStats().let { Triple(it[0], it[1], it[2]) }
        lastStats = Stats(p, r, g, (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000)
        Log.i(TAG, "READ ${width}x$height: prompt=$p generated=$g load=${(t1 - t0) / 1_000_000}ms generate=${(t2 - t1) / 1_000_000}ms")
        idleUnload = scope.launch {
            delay(IDLE_UNLOAD_MS)
            release()
        }
        out
    }

    /** Unloads the vision projector (~0.7 GB) but keeps the language model and its cached prompts:
     *  after a photo's re-reads, so extraction and everything after run without it. */
    suspend fun releaseVision() = mutex.withLock {
        llama?.takeIf { it.visionLoaded }?.let {
            it.unloadVision()
            Log.i(TAG, "vision projector unloaded")
        }
        loadedVisionConfig = null
    }

    /** Unloads the model and its context now (idle timeout, low memory, tests). */
    suspend fun release() = mutex.withLock {
        llama?.let {
            it.unload()
            Log.i(TAG, "unloaded")
        }
        llama = null
        loadedVisionConfig = null
        loadedModelConfig = null
    }

    private suspend fun ensureLoaded(appContext: Context): LlamaInference {
        val config = repackWeights to nUbatch
        llama?.let {
            if (loadedModelConfig == config) return it
            it.unload()
            llama = null
            loadedVisionConfig = null
        }
        val engine = LlamaInference()
        val model = withContext(Dispatchers.IO) { copyAssetToInternalStorage(appContext, MODEL_ASSET, MODEL_FILE) }
        check(engine.load(model.absolutePath, config.first)) { "Failed to load $MODEL_FILE" }
        if (!engine.openContext(N_CTX, Task.values().size, N_THREADS, config.second)) {
            engine.unload()
            error("Failed to open a $N_CTX-token context")
        }
        llama = engine
        loadedModelConfig = config
        // Restore each text task's saved prompt KV (see generate): a reload then costs the model
        // load (~5 s on the F34), not a ~68 s re-decode of the classifier instructions. Stale files
        // are harmless — generateCached only reuses the prefix that still matches token for token.
        for (task in Task.values().filter { it != Task.READ }) {
            val f = stateFile(appContext, task)
            if (f.isFile) {
                val restored = runCatching { engine.loadSequence(task.sequence, f.absolutePath) }.getOrDefault(0)
                if (restored == 0) f.delete() else Log.i(TAG, "$task: restored $restored cached prompt tokens")
            }
        }
        return engine
    }

    /** Per-task saved prompt state; tied to the model file name so a model swap never reuses it. */
    private fun stateFile(appContext: Context, task: Task): File =
        File(File(appContext.filesDir, "llm_state").apply { mkdirs() }, "${MODEL_FILE}.${task.name.lowercase()}.state")

    // Copies via a temp file and renames on success: an interrupted first copy of a ~1 GB asset
    // must not leave a truncated model that every later launch would trust because it "exists".
    private fun copyAssetToInternalStorage(appContext: Context, asset: String, fileName: String): File {
        val out = File(appContext.filesDir, fileName)
        val expected = appContext.assets.openFd(asset).use { it.length }
        if (out.exists() && out.length() == expected) return out
        val tmp = File(appContext.filesDir, "$fileName.part")
        appContext.assets.open(asset).use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 20) } }
        check(tmp.length() == expected) { "Copy of $fileName incomplete: ${tmp.length()} of $expected bytes" }
        check(tmp.renameTo(out)) { "Could not rename ${tmp.name}" }
        return out
    }
}

/** Decodes the whole characters at the start of a UTF-8 byte stream, leaving a cut-off last one out. */
internal object Utf8 {
    fun completePrefix(bytes: ByteArray): String {
        var end = bytes.size
        // Walk back over at most 3 continuation bytes to the last lead byte; drop it if its
        // character isn't complete yet.
        var i = bytes.size - 1
        var back = 0
        while (i >= 0 && back < 4 && (bytes[i].toInt() and 0xC0) == 0x80) { i--; back++ }
        if (i >= 0) {
            val lead = bytes[i].toInt() and 0xFF
            val need = when {
                lead < 0x80 -> 1
                lead >= 0xF0 -> 4
                lead >= 0xE0 -> 3
                lead >= 0xC0 -> 2
                else -> 1
            }
            if (bytes.size - i < need) end = i
        }
        return String(bytes, 0, end, Charsets.UTF_8)
    }
}
