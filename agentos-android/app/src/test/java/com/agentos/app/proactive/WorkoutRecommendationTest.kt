package com.agentos.app.proactive

import com.agentos.app.health.WorkoutRecommendationText
import com.agentos.core.health.ActivePrecaution
import com.agentos.core.health.FitnessGoal
import com.agentos.core.health.MedicationPrecautions
import com.agentos.core.health.PrecautionFlag
import com.agentos.core.health.SleepNight
import com.agentos.core.health.SleepSource
import com.agentos.core.health.WorkoutRecommender
import com.agentos.core.model.ToolNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class WorkoutRecommendationTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = java.time.LocalDate.of(2026, 11, 4).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
    private fun sleep(h: Double) = SleepNight(now - (h * 3_600_000).toLong(), now, SleepSource.ESTIMATED)

    @Test
    fun `a workout card starts that workout and carries the fixed disclaimer`() {
        val plan = WorkoutRecommender.recommend(now, FitnessGoal.GENERAL_FITNESS, emptyList(), listOf(sleep(8.0)), 1000, zone = zone)
        val (text, graph) = WorkoutRecommendation.cardFor(plan)
        assertEquals(ToolNames.START_WORKOUT, graph.nodes.single().toolName)
        assertEquals(plan.type.name, graph.nodes.single().params["type"])
        assertTrue(text.endsWith(WorkoutRecommendationText.DISCLAIMER))
        assertTrue("estimated from phone use" in text)
    }

    @Test
    fun `a rest-day card opens the recommendation instead of starting anything`() {
        val plan = WorkoutRecommender.recommend(now, FitnessGoal.GENERAL_FITNESS, emptyList(), listOf(sleep(3.5)), 1000,
            listOf(ActivePrecaution("Amoxicillin", setOf(PrecautionFlag.ACUTE_INFECTION))), zone)
        val (text, graph) = WorkoutRecommendation.cardFor(plan)
        assertTrue(plan.isRestDay)
        assertEquals(ToolNames.WORKOUT_RECOMMENDATION, graph.nodes.single().toolName)
        assertTrue(text.endsWith(MedicationPrecautions.DISCLAIMER))
    }
}
