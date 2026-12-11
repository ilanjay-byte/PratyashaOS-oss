package com.agentos.app.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Packs a MiniLM embedding into a BLOB column and back — shared by RoomConversationLog
 *  (writes) and MemorySearchExecutor (reads for cosine similarity). */
fun FloatArray.toByteArray(): ByteArray =
    ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN).also { buffer ->
        forEach { buffer.putFloat(it) }
    }.array()

fun ByteArray.toFloatArray(): FloatArray {
    val buffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    return FloatArray(size / 4) { buffer.float }
}

/** Pure math, no Android dependency — MiniLM embeddings are already L2-normalized
 *  (see MiniLmEmbedder's normalizeEmbeddings=true), so this is just a dot product,
 *  but computed generally in case that ever changes. Used by MemorySearchExecutor's
 *  brute-force scan instead of a real FAISS index — see MemoryEmbeddingEntity. */
fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
    require(a.size == b.size) { "Vector size mismatch: ${a.size} vs ${b.size}" }
    var dot = 0f
    var normA = 0f
    var normB = 0f
    for (i in a.indices) {
        dot += a[i] * b[i]
        normA += a[i] * a[i]
        normB += b[i] * b[i]
    }
    val denom = sqrt(normA) * sqrt(normB)
    return if (denom == 0f) 0f else dot / denom
}
