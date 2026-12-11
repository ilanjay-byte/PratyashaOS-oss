package com.agentos.app.native

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure branching logic — no Context, no Robolectric, just fake isGranted lambdas. */
class PermissionGateTest {

    @Test
    fun `all granted returns empty list`() {
        val missing = PermissionGate.evaluateMissing(listOf("A", "B")) { true }
        assertEquals(emptyList<String>(), missing)
    }

    @Test
    fun `none granted returns all as missing`() {
        val missing = PermissionGate.evaluateMissing(listOf("A", "B")) { false }
        assertEquals(listOf("A", "B"), missing)
    }

    @Test
    fun `partial grant returns only the ungranted ones`() {
        val granted = setOf("A")
        val missing = PermissionGate.evaluateMissing(listOf("A", "B", "C")) { it in granted }
        assertEquals(listOf("B", "C"), missing)
    }

    @Test
    fun `empty required list is always satisfied`() {
        val missing = PermissionGate.evaluateMissing(emptyList()) { false }
        assertEquals(emptyList<String>(), missing)
    }
}
