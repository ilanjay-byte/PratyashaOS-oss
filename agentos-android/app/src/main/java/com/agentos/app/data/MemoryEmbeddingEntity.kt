package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Context DB Tier 3 — one row per embedded conversation turn (AgentOS Context
 * DB.dc.html). [vector] is a packed 384-float MiniLM embedding (see VectorCodec).
 * MemorySearchExecutor scans these with cosine similarity rather than a real FAISS
 * index — at a personal assistant's data scale (hundreds-thousands of turns) a linear
 * scan is just as fast and skips vendoring a whole new native ANN-index dependency.
 */
@Entity(tableName = "memory_embedding")
data class MemoryEmbeddingEntity(
    @PrimaryKey val embeddingId: String,
    val turnId: String,
    val domain: String?,
    val summaryText: String,
    val vector: ByteArray,
    val createdAt: Long,
)

@Dao
interface MemoryEmbeddingDao {
    @Insert
    suspend fun insert(embedding: MemoryEmbeddingEntity)

    @Query("SELECT * FROM memory_embedding")
    suspend fun all(): List<MemoryEmbeddingEntity>
}
