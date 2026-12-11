package com.agentos.app.data

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 4: v13 adds meal_log.photoPath as a nullable TEXT column, exactly what MIGRATION_12_13's ALTER makes. */
class MealPhotoMigrationTest {
    @Test
    fun `v13 schema has a nullable photoPath on meal_log`() {
        val schema = listOf(File("schemas"), File("app/schemas")).map { File(it, "com.agentos.app.data.AgentDatabase/13.json") }.first { it.exists() }
        val entities = JSONObject(schema.readText()).getJSONObject("database").getJSONArray("entities")
        val meal = (0 until entities.length()).map { entities.getJSONObject(it) }.first { it.getString("tableName") == "meal_log" }
        val fields = meal.getJSONArray("fields")
        val photo = (0 until fields.length()).map { fields.getJSONObject(it) }.first { it.getString("columnName") == "photoPath" }
        assertEquals("TEXT", photo.getString("affinity"))
        assertTrue(!photo.optBoolean("notNull", false))
        assertTrue(meal.getString("createSql").contains("`photoPath` TEXT,") || meal.getString("createSql").contains("`photoPath` TEXT)"))
    }
}
