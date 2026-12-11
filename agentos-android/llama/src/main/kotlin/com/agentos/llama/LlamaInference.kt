package com.agentos.llama

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Kotlin/JNI bridge to the vendored llama.cpp (pinned release b9995, see
 * `src/main/cpp/llama.cpp/` and `llama_jni.cpp`). One instance owns one loaded model;
 * [generate] is blocking on the native side (not the design doc's streaming
 * `Flow<Token>` — a deliberate first-version simplification, see root plan) so it's
 * always called from a coroutine via [Dispatchers.IO].
 */
class LlamaInference {
    private var handle: Long = 0
    private var session: Long = 0
    private var vision: Long = 0

    /**
     * [repackWeights] lets llama.cpp copy the weights into its interleaved CPU layout (faster
     * kernels) — an anonymous-memory copy as large as the model, on top of the memory-mapped file.
     * Without it the weights are used straight from the mapping.
     */
    suspend fun load(modelPath: String, repackWeights: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        check(handle == 0L) { "Model already loaded" }
        handle = nativeLoadModel(modelPath, repackWeights)
        handle != 0L
    }

    /**
     * [repeatPenaltyLastN]/[repeatPenalty] default to llama.cpp's own documented "disabled"
     * values (`penalty_last_n = 0`, `penalty_repeat = 1.0`) — any caller that doesn't pass them
     * gets byte-identical behavior to before this parameter existed. Deliberately opt-in, not a
     * global default: [com.agentos.app.ai.PrescriptionParser] passes real values after a real
     * recall-gap finding (83% of missed medications traced to the model regurgitating its own
     * few-shot examples — a pure-greedy-decode-with-no-repetition-penalty failure mode); other
     * callers like [com.agentos.app.ai.GemmaIntentClassifier] are untouched, scoped deliberately
     * per AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md's own decision to contain this change's
     * blast radius to the one feature it was investigated for, not the shared native sampler
     * chain's default behavior for every caller.
     */
    suspend fun generate(
        prompt: String,
        grammar: String,
        maxTokens: Int = 128,
        repeatPenaltyLastN: Int = 0,
        repeatPenalty: Float = 1.0f,
    ): String =
        withContext(Dispatchers.IO) {
            check(handle != 0L) { "Model not loaded" }
            nativeGenerate(handle, prompt, grammar, maxTokens, repeatPenaltyLastN, repeatPenalty)
        }

    /**
     * Opens one resident context over the loaded model for [generateCached]: [nSequences]
     * independent KV-cache sequences (one per task) sharing an [nCtx]-token budget, decoding on
     * [nThreads] threads. Each sequence keeps its previous prompt's KV, so a prompt that starts
     * with the same fixed instructions only decodes what differs. [nUbatch] is the most tokens
     * decoded in one pass; the compute buffer holds logits for that many tokens, so it scales with
     * it (~0.6 MiB per token for a 152k vocabulary).
     */
    suspend fun openContext(nCtx: Int, nSequences: Int, nThreads: Int, nUbatch: Int = 512): Boolean = withContext(Dispatchers.IO) {
        check(handle != 0L) { "Model not loaded" }
        check(session == 0L) { "Context already open" }
        session = nativeOpenContext(handle, nCtx, nSequences, nThreads, nUbatch)
        session != 0L
    }

    /** [generate] on the resident context's [sequence], reusing that sequence's cached prefix. */
    suspend fun generateCached(
        sequence: Int,
        prompt: String,
        grammar: String,
        maxTokens: Int = 128,
        repeatPenaltyLastN: Int = 0,
        repeatPenalty: Float = 1.0f,
        listener: PieceListener? = null,
    ): String = withContext(Dispatchers.IO) {
        check(session != 0L) { "Context not open" }
        nativeGenerateCached(session, handle, sequence, prompt, grammar, maxTokens, repeatPenaltyLastN, repeatPenalty, listener)
    }

    /** Receives each generated token's bytes as it is sampled, on the generating thread. A piece
     *  can end part-way through a UTF-8 character, so join bytes before decoding. */
    fun interface PieceListener {
        fun onPiece(bytes: ByteArray)
    }

    /** (prompt tokens, of which reused from the cache, tokens generated) for the last [generateCached]. */
    /** Writes sequence [seq]'s cached prompt (KV + tokens) to [path]. */
    suspend fun saveSequence(seq: Int, path: String): Boolean = withContext(Dispatchers.IO) {
        session != 0L && nativeSaveSequence(session, seq, path)
    }

    /** Restores a sequence saved by [saveSequence]; returns tokens restored (0 = nothing usable). */
    suspend fun loadSequence(seq: Int, path: String): Int = withContext(Dispatchers.IO) {
        if (session != 0L) nativeLoadSequence(session, seq, path) else 0
    }

    fun lastStats(): IntArray = if (session != 0L) nativeLastStats(session) else IntArray(3)

    /**
     * Loads the model's multimodal projector (e.g. Qwen2-VL's mmproj GGUF) for [generateWithImage].
     * [warmup] runs mtmd's dummy encode at load, which for Qwen2-VL sizes buffers for a 46x46-token
     * image (~25x a 64-px line crop) — on the F34 that got the app killed by the low-memory killer.
     * [flashAttn] is llama_flash_attn_type: -1 auto, 0 off, 1 on.
     */
    suspend fun loadVision(mmprojPath: String, nThreads: Int, warmup: Boolean = false, flashAttn: Int = 1): Boolean =
        withContext(Dispatchers.IO) {
            check(handle != 0L) { "Model not loaded" }
            if (vision == 0L) vision = nativeLoadVision(handle, mmprojPath, nThreads, warmup, flashAttn)
            vision != 0L
        }

    val visionLoaded: Boolean get() = vision != 0L

    /**
     * Generation on the resident context's [sequence] from [prompt] plus one image: [rgb] is
     * [width]x[height] packed RGB (3 bytes per pixel), and [prompt] must contain [MEDIA_MARKER]
     * where the image goes. The sequence is cleared before and after (an image prompt has no
     * reusable prefix). Requires [openContext] and [loadVision].
     */
    suspend fun generateWithImage(
        sequence: Int,
        rgb: ByteArray,
        width: Int,
        height: Int,
        prompt: String,
        grammar: String,
        maxTokens: Int,
    ): String = withContext(Dispatchers.IO) {
        check(session != 0L) { "Context not open" }
        check(vision != 0L) { "Vision not loaded" }
        nativeGenerateWithImage(session, handle, vision, sequence, rgb, width, height, prompt, grammar, maxTokens)
    }

    fun unloadVision() {
        if (vision != 0L) {
            nativeFreeVision(vision)
            vision = 0
        }
    }

    fun closeContext() {
        if (session != 0L) {
            nativeCloseContext(session)
            session = 0
        }
    }

    fun unload() {
        unloadVision()
        closeContext()
        if (handle != 0L) {
            nativeFree(handle)
            handle = 0
        }
    }

    private external fun nativeLoadModel(modelPath: String, repackWeights: Boolean): Long
    private external fun nativeGenerate(
        handle: Long,
        prompt: String,
        grammar: String,
        maxTokens: Int,
        repeatPenaltyLastN: Int,
        repeatPenalty: Float,
    ): String
    private external fun nativeFree(handle: Long)
    private external fun nativeOpenContext(handle: Long, nCtx: Int, nSequences: Int, nThreads: Int, nUbatch: Int): Long
    private external fun nativeGenerateCached(
        session: Long,
        handle: Long,
        sequence: Int,
        prompt: String,
        grammar: String,
        maxTokens: Int,
        repeatPenaltyLastN: Int,
        repeatPenalty: Float,
        listener: PieceListener?,
    ): String
    private external fun nativeLastStats(session: Long): IntArray
    private external fun nativeSaveSequence(session: Long, seq: Int, path: String): Boolean
    private external fun nativeLoadSequence(session: Long, seq: Int, path: String): Int
    private external fun nativeCloseContext(session: Long)
    private external fun nativeLoadVision(handle: Long, mmprojPath: String, nThreads: Int, warmup: Boolean, flashAttn: Int): Long
    private external fun nativeGenerateWithImage(
        session: Long,
        handle: Long,
        vision: Long,
        sequence: Int,
        rgb: ByteArray,
        width: Int,
        height: Int,
        prompt: String,
        grammar: String,
        maxTokens: Int,
    ): String
    private external fun nativeFreeVision(vision: Long)

    companion object {
        /** mtmd's default media marker (`mtmd_default_marker()` in llama.cpp b9995). */
        const val MEDIA_MARKER = "<__media__>"

        init {
            System.loadLibrary("llama_jni")
        }
    }
}
