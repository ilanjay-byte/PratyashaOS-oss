package com.agentos.app.data

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * AGENTOS_NUTRITION_PLAN.md — MIGRATION_11_12 must create exactly what Room's exported v12 schema
 * expects for the four nutrition tables, or Room's post-migration validation crashes on a device
 * that holds real v11 data. Fails if an entity changes without the migration SQL being re-copied.
 */
class NutritionMigrationTest {
    @Test
    fun `migration SQL matches the exported v12 schema`() {
        val schema = listOf(File("schemas"), File("app/schemas"))
            .map { File(it, "com.agentos.app.data.AgentDatabase/12.json") }
            .first { it.exists() }
        val entities = JSONObject(schema.readText()).getJSONObject("database").getJSONArray("entities")
        val tables = setOf("body_profile", "packaged_food", "meal_log", "meal_item")
        val expected = mutableListOf<String>()
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val name = e.getString("tableName")
            if (name !in tables) continue
            expected += e.getString("createSql").replace("\${TABLE_NAME}", name)
            val indices = e.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) expected += indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", name)
        }
        assertEquals(expected, MIGRATION_11_12_SQL)
    }
}
