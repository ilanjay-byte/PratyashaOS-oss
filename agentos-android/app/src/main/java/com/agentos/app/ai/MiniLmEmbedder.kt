package com.agentos.app.ai

import android.content.Context
import com.ml.shubham0204.sentence_embeddings.SentenceEmbedding
import java.io.File

private const val MODEL_ASSET_DIR = "models/all-minilm-l6-v2"

/**
 * Real on-device sentence embeddings — all-MiniLM-L6-v2 (384-dim) via a real, published
 * Android library (`io.gitlab.shubham0204:sentence-embeddings`) that wraps ONNX Runtime
 * plus a Rust-compiled HuggingFace tokenizer, avoiding a hand-implemented WordPiece
 * tokenizer. Backs Context DB Tier 3 (AgentOS Context DB.dc.html) — RoomConversationLog
 * embeds every turn, MemorySearchExecutor embeds queries to compare against them.
 *
 * Config values (useTokenTypeIds/outputTensorName/normalizeEmbeddings) match the
 * library's own reference config for this exact model, not guessed.
 */
class MiniLmEmbedder(private val appContext: Context) {
    private val sentenceEmbedding = SentenceEmbedding()
    private var loaded = false

    suspend fun embed(text: String): FloatArray {
        ensureLoaded()
        return sentenceEmbedding.encode(text)
    }

    private suspend fun ensureLoaded() {
        if (loaded) return
        val modelFile = copyAssetToInternalStorage("model.onnx")
        val tokenizerBytes = appContext.assets.open("$MODEL_ASSET_DIR/tokenizer.json").use { it.readBytes() }
        sentenceEmbedding.init(
            modelFilepath = modelFile.absolutePath,
            tokenizerBytes = tokenizerBytes,
            useTokenTypeIds = true,
            outputTensorName = "last_hidden_state",
            normalizeEmbeddings = true,
        )
        loaded = true
    }

    private fun copyAssetToInternalStorage(fileName: String): File {
        val outFile = File(appContext.filesDir, "all-minilm-l6-v2-$fileName")
        if (!outFile.exists()) {
            appContext.assets.open("$MODEL_ASSET_DIR/$fileName").use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return outFile
    }

    companion object {
        // Both RoomConversationLog (embeds every turn) and MemorySearchExecutor (embeds
        // queries) need one of these — shared so the ~90MB ONNX model loads once per
        // process, not twice.
        @Volatile private var instance: MiniLmEmbedder? = null

        fun get(appContext: Context): MiniLmEmbedder =
            instance ?: synchronized(this) {
                instance ?: MiniLmEmbedder(appContext.applicationContext).also { instance = it }
            }
    }
}
