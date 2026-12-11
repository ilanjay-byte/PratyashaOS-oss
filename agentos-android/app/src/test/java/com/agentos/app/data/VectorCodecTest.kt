package com.agentos.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VectorCodecTest {

    @Test
    fun `packing and unpacking a vector round-trips exactly`() {
        val original = floatArrayOf(0.1f, -0.5f, 3.25f, 0f, 128.125f)
        val roundTripped = original.toByteArray().toFloatArray()
        assertEquals(original.size, roundTripped.size)
        original.indices.forEach { i -> assertEquals(original[i], roundTripped[i], 0.0001f) }
    }

    @Test
    fun `identical vectors have cosine similarity 1`() {
        val v = floatArrayOf(1f, 2f, 3f)
        assertEquals(1f, cosineSimilarity(v, v), 0.0001f)
    }

    @Test
    fun `opposite vectors have cosine similarity -1`() {
        val a = floatArrayOf(1f, 0f)
        val b = floatArrayOf(-1f, 0f)
        assertEquals(-1f, cosineSimilarity(a, b), 0.0001f)
    }

    @Test
    fun `orthogonal vectors have cosine similarity 0`() {
        val a = floatArrayOf(1f, 0f)
        val b = floatArrayOf(0f, 1f)
        assertEquals(0f, cosineSimilarity(a, b), 0.0001f)
    }

    @Test
    fun `a zero vector never divides by zero`() {
        val a = floatArrayOf(0f, 0f)
        val b = floatArrayOf(1f, 1f)
        assertEquals(0f, cosineSimilarity(a, b), 0.0001f)
    }

    @Test
    fun `mismatched vector sizes fail fast`() {
        assertThrows(IllegalArgumentException::class.java) {
            cosineSimilarity(floatArrayOf(1f, 2f), floatArrayOf(1f))
        }
    }
}
