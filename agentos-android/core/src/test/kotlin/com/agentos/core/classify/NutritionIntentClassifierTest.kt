package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

/** AGENTOS_NUTRITION_PLAN.md Phase 0/1 — classifier + planner coverage for the nutrition tools. */
class NutritionIntentClassifierTest {
    private val classifier = RuleBasedIntentClassifier()
    private val builder = RuleBasedTaskGraphBuilder()

    private suspend fun c(text: String): ClassifiedIntent = classifier.classify(text)

    private suspend fun assertRoute(text: String, action: String) {
        val intent = c(text)
        assertEquals(Domain.FITNESS, intent.domain, "domain for \"$text\"")
        assertEquals(action, intent.action, "action for \"$text\"")
    }

    @Test
    fun `scan food label`() = runTest {
        assertRoute("scan this food label", "scan_food")
        assertRoute("Scan the nutrition label", "scan_food")
        assertRoute("read the nutritional information", "scan_food")
        assertRoute("check the nutrition facts", "scan_food")
        assertRoute("scan my biscuits", "scan_food")
        assertRoute("scan this snack", "scan_food")
        assertRoute("how many calories are in this", "scan_food")
        assertRoute("what's the nutrition value in this", "scan_food")
        val graph = assertNotNull(builder.build(c("scan this food label")))
        assertEquals(ToolNames.SCAN_FOOD, graph.nodes.single().toolName)
    }

    @Test
    fun `existing scan commands are unchanged`() = runTest {
        assertEquals("scan_document", c("scan this document").action)
        assertEquals("camera_ocr", c("scan this text").action)
        assertEquals("read_prescription", c("scan my prescription").action)
    }

    @Test
    fun `log a portion of the scanned food`() = runTest {
        for (text in listOf("I ate half the pack", "I had the whole packet", "I just ate 2 servings", "I had 40 g of it",
            "I ate all of it", "I finished a quarter of the bag", "i had one serving")) {
            assertRoute(text, "log_meal")
            val graph = assertNotNull(builder.build(c(text)), text)
            assertEquals(ToolNames.LOG_MEAL, graph.nodes.single().toolName)
            assertNotNull(graph.nodes.single().params["portion"])
        }
    }

    @Test
    fun `workout logs still win`() = runTest {
        assertEquals("log_workout", c("I did 45 minutes of yoga").action)
        assertEquals("log_workout", c("I had a 30 minute run").action)
    }

    @Test
    fun `nutrition today`() = runTest {
        assertRoute("how many calories have I had today", "nutrition_today")
        assertRoute("how many calories do I have left", "nutrition_today")
        assertRoute("calories left", "nutrition_today")
        assertRoute("what's my calorie target", "nutrition_today")
        assertRoute("what have I eaten today", "nutrition_today")
        assertRoute("how much protein have I had", "nutrition_today")
    }

    @Test
    fun `body profile`() = runTest {
        for (text in listOf("I weigh 72 kg", "my weight is 68 kg", "I'm 34 years old", "I am 175 cm tall",
            "I'm 5 ft 9", "I'm 34, male, 175 cm and 72 kg", "update my weight")) {
            assertRoute(text, "set_body_profile")
        }
        val graph = assertNotNull(builder.build(c("I weigh 72 kg")))
        assertEquals("I weigh 72 kg", graph.nodes.single().params["text"])
    }

    @Test
    fun `body-ish sentences that aren't profiles don't route there`() = runTest {
        assertNotEquals("set_body_profile", c("I'm 5 minutes away").action)
        assertNotEquals("set_body_profile", c("I'm on my way").action)
    }

    @Test
    fun `delete last meal`() = runTest {
        assertRoute("delete my last meal", "delete_meal")
        assertRoute("undo that food entry", "delete_meal")
        assertRoute("remove the last snack", "delete_meal")
    }

    @Test
    fun `spoken meals route to log_food_items`() = runTest {
        for (text in listOf("I had 2 rotis, a katori of dal and rice for lunch", "I ate three idlis with sambar",
            "for breakfast I had poha and chai", "breakfast: 2 boiled eggs and toast", "I drank a glass of milk",
            "log 2 chapatis for dinner", "we had biryani", "I just ate a banana", "ate three idlis with sambar and coconut chutney for breakfast")) {
            assertRoute(text, "log_food_items")
            val graph = assertNotNull(builder.build(c(text)), text)
            assertEquals(ToolNames.LOG_FOOD_ITEMS, graph.nodes.single().toolName)
            assertEquals(text, graph.nodes.single().params["text"])
        }
    }

    @Test
    fun `not meals`() = runTest {
        assertNotEquals("log_food_items", c("I had a call with Priya").action)
        assertNotEquals("log_food_items", c("I had to leave early").action)
        assertNotEquals("log_food_items", c("I had dinner with Priya").action)
        assertEquals("log_workout", c("I had a 30 minute run").action)
        assertEquals("log_meal", c("I ate half the pack").action)
        assertEquals("log_meal", c("I had 40 g of it").action)
    }

    @Test
    fun `meal photo`() = runTest {
        for ((text, meal) in listOf("take a photo of my lunch" to "lunch", "click a picture of my breakfast" to "breakfast",
            "photograph my plate" to null, "snap my dinner" to "dinner", "log my lunch with a photo" to "lunch", "take a pic of my snack" to "snack")) {
            assertRoute(text, "capture_meal_photo")
            val graph = assertNotNull(builder.build(c(text)), text)
            assertEquals(ToolNames.CAPTURE_MEAL_PHOTO, graph.nodes.single().toolName)
            assertEquals(meal, graph.nodes.single().params["mealType"], text)
        }
        // A plain photo still opens the camera.
        assertEquals("open_camera", c("take a photo").action)
        assertEquals("open_camera", c("take a picture").action)
    }

    @Test
    fun `portion advice`() = runTest {
        for (text in listOf("what should I eat for dinner", "what can I have for lunch", "how many rotis should I eat",
            "give me portion advice", "how should I change my portions", "is this meal ok for my diabetes", "can I have dessert", "diet tips")) {
            assertRoute(text, "portion_advice")
            assertEquals(ToolNames.PORTION_ADVICE, assertNotNull(builder.build(c(text)), text).nodes.single().toolName)
        }
        assertEquals("nutrition_today", c("how many calories do I have left").action)
        assertEquals("log_food_items", c("I had 2 rotis and dal").action)
    }

    @Test
    fun `meal then dessert is a two-step plan`() = runTest {
        for ((text, meal) in listOf(
            "I had dal, rice and sabzi, can I have dessert?" to "I had dal, rice and sabzi",
            "I ate 2 rotis and paneer — can I still have a kaju katli" to "I ate 2 rotis and paneer",
            "for lunch I had biryani. Should I have ice cream?" to "for lunch I had biryani",
        )) {
            val intent = c(text)
            assertEquals("meal_then_dessert", intent.action, text)
            assertEquals(meal, intent.slots["meal"], text)
            val graph = assertNotNull(builder.build(intent), text)
            assertEquals(listOf(ToolNames.LOG_FOOD_ITEMS, ToolNames.PORTION_ADVICE), graph.nodes.map { it.toolName })
            assertEquals(meal, graph.nodes[0].params["text"])
            assertEquals("dessert", graph.nodes[1].params["question"])
            assertEquals(listOf("food"), graph.nodes[1].dependsOn)
        }
        val alone = c("can I have dessert")
        assertEquals("portion_advice", alone.action)
        assertEquals("dessert", alone.slots["question"])
        assertEquals("log_food_items", c("I had 2 rotis and dal").action)
    }

    @Test
    fun `food tab`() = runTest {
        for (text in listOf("show my food log", "open the nutrition tab", "show me my meal history", "what did I eat this week")) {
            val i = c(text)
            assertEquals("open_health", i.action, text)
            assertEquals("food", i.slots["tab"], text)
        }
        assertEquals("trends", c("show my fitness trends").slots["tab"])
    }
}

