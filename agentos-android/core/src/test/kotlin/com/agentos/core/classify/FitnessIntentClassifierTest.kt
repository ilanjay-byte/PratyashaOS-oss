package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import com.agentos.core.model.ToolNames
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** AGENTOS_HEALTH_FITNESS_PLAN.md — classifier + planner coverage for the health tools. */
class FitnessIntentClassifierTest {
    private val classifier = RuleBasedIntentClassifier()
    private val builder = RuleBasedTaskGraphBuilder()

    private suspend fun c(text: String): ClassifiedIntent = classifier.classify(text)

    private suspend fun assertRoute(text: String, action: String, slots: Map<String, String> = emptyMap()) {
        val intent = c(text)
        assertEquals(Domain.FITNESS, intent.domain, "domain for \"$text\"")
        assertEquals(action, intent.action, "action for \"$text\"")
        for ((k, v) in slots) assertEquals(v, intent.slots[k], "slot $k for \"$text\"")
    }

    @Test
    fun `start and stop workouts`() = runTest {
        assertRoute("Start a run", "start_workout", mapOf("type" to "RUN"))
        assertRoute("start my walk", "start_workout", mapOf("type" to "WALK"))
        assertRoute("Begin a yoga session", "start_workout", mapOf("type" to "YOGA"))
        assertRoute("record a bike ride", "start_workout", mapOf("type" to "CYCLE"))
        assertRoute("start a workout", "start_workout")
        assertNull(c("start a workout").slots["type"])
        assertRoute("stop my workout", "stop_workout")
        assertRoute("End the run, it was hard", "stop_workout", mapOf("intensity" to "HARD"))
        assertRoute("I'm done with my workout", "stop_workout")
        assertRoute("finish my walk", "stop_workout")
    }

    @Test
    fun `log workouts and sleep`() = runTest {
        assertRoute("log a 30 minute run", "log_workout", mapOf("type" to "RUN", "durationMinutes" to "30"))
        assertRoute("I did 45 minutes of yoga", "log_workout", mapOf("type" to "YOGA", "durationMinutes" to "45"))
        assertRoute("I went for a 20 minute walk", "log_workout", mapOf("type" to "WALK", "durationMinutes" to "20"))
        assertRoute("I ran for 1 hour, it was tough", "log_workout", mapOf("type" to "RUN", "durationMinutes" to "60", "intensity" to "HARD"))
        assertRoute("I just did a 40 min strength training session", "log_workout", mapOf("type" to "STRENGTH", "durationMinutes" to "40"))
        assertRoute("I slept 6 hours last night", "log_sleep", mapOf("hours" to "6.00"))
        assertRoute("I only slept 5 hours and 30 minutes", "log_sleep", mapOf("hours" to "5.50"))
        assertRoute("log 7.5 hours of sleep", "log_sleep", mapOf("hours" to "7.50"))
    }

    @Test
    fun `recommendation, progress, goal, monitor, clear`() = runTest {
        for (t in listOf("What workout should I do today?", "Should I work out today", "am I recovered", "recommend a workout",
            "what should my next workout be", "Should I rest today?", "check my readiness")) {
            assertRoute(t, "workout_recommendation")
        }
        for (t in listOf("how's my fitness this week", "am I on track", "weekly fitness summary", "fitness progress")) {
            assertRoute(t, "fitness_progress")
        }
        assertRoute("set my fitness goal to lose weight", "set_fitness_goal")
        assertRoute("I want to run a 5k", "set_fitness_goal")
        assertRoute("my goal is to build muscle", "set_fitness_goal")
        assertRoute("connect my heart rate monitor", "connect_heart_rate_monitor")
        assertRoute("pair my fitness tracker", "connect_heart_rate_monitor")
        for (t in listOf("sync my watch", "Sync my fitness tracker", "get the data from my watch", "pull data from my fitness band", "sync my health data")) {
            assertRoute(t, "sync_fitness_tracker")
        }
        assertRoute("connect my watch", "connect_heart_rate_monitor")
        assertRoute("forget my medication precautions", "clear_health_precautions")
    }

    @Test
    fun `real phrasings that used to fall through to the slow LLM`() = runTest {
        assertRoute("I am going for a walk.", "start_workout", mapOf("type" to "WALK"))
        assertEquals("stop_workout", c("end work up.").action)
        assertRoute("how is my heart doing", "heart_rate_query")
        assertRoute("how is my pulse looking", "heart_rate_query")
        assertRoute("what is my fitness trends", "open_health", mapOf("tab" to "trends"))
        assertRoute("check fitness tracker trends", "open_health", mapOf("tab" to "trends"))
        assertRoute("how did i sleep last night", "sleep_summary")
        for (t in listOf("how was my sleep", "sleep score", "how long did I sleep", "did I sleep well")) assertRoute(t, "sleep_summary")
        assertRoute("show my sleep trends", "open_health", mapOf("tab" to "trends"))
        assertEquals("log_sleep", c("I slept 6 hours").action)
        for (t in listOf("scan a prescription", "scan another prescription", "read the prescription", "capture prescription")) {
            assertEquals("read_prescription", c(t).action, t)
        }
        assertEquals("start_workout", c("start a run").action)
        assertEquals("workout_with_music", c("start a run with music").action)
    }

    @Test
    fun `open the health section and the places map`() = runTest {
        for (t in listOf("open health", "show my fitness dashboard", "open the health and fitness app", "go to health")) assertRoute(t, "open_health")
        for (t in listOf("show my places", "open the map", "open maps", "show me on the map")) {
            assertEquals("open_places", c(t).action, t)
        }
        assertEquals("fitness_progress", c("how's my fitness this week").action)
        assertNotEquals("open_places", c("navigate to the gym").action)
    }

    @Test
    fun `heart rate questions and spoken medicine schedules`() = runTest {
        for (t in listOf("check my heart rate", "what's my heart rate", "what is my resting heart rate", "how fast is my pulse", "can you get my heart rate from my watch")) {
            assertRoute(t, "heart_rate_query")
        }
        val m = c("I take Montec LC every 3 days for my allergy. set an alarm at 5:00pm starting today")
        assertEquals("set_medication_schedule", m.action)
        assertEquals("Montec LC", m.slots["name"]); assertEquals("3", m.slots["intervalDays"]); assertEquals("17", m.slots["hour"])
        assertEquals("set_medication_schedule", c("remind me to take metformin 500 mg twice a day").action)
        // The sentences a prescription card pre-fills when it couldn't read the dosing, completed.
        for ((t, want) in listOf(
            "Remind me to take Amoxicillin 500 MG for 7 days, 3 times a day" to Triple("Amoxicillin", "3", "7"),
            "Remind me to take Amoxicillin 500 MG 3 times a day" to Triple("Amoxicillin", "3", null),
            "Remind me to take SHELCAL 500mg once a day for 60 days" to Triple("SHELCAL", "1", "60"),
            "Remind me to take METFORMIN 500mg twice a day for 90 days" to Triple("METFORMIN", "2", "90"),
            // What the home card's answer chips send (look-and-feel pass, 2026-12-04).
            "Remind me to take Amoxicillin 500 MG for 7 days, once a day" to Triple("Amoxicillin", "1", "7"),
            "Remind me to take Amoxicillin 500 MG for 7 days, twice a day" to Triple("Amoxicillin", "2", "7"),
            "Remind me to take Ibuprofen 400 mg twice a day for 5 days" to Triple("Ibuprofen", "2", "5"),
            "Remind me to take Ibuprofen 400 mg 3 times a day for 10 days" to Triple("Ibuprofen", "3", "10"),
        )) {
            val r = c(t)
            println("PREFILL $t -> ${r.action} ${r.slots}")
            assertEquals("set_medication_schedule", r.action, t)
            assertEquals(want.first, r.slots["name"], t); assertEquals(want.second, r.slots["timesPerDay"], t)
            if (want.third != null) assertEquals(want.third, r.slots["durationDays"], t)
        }
        // Not medicine: no medicine signal, or no frequency/time.
        assertNotEquals("set_medication_schedule", c("I take the bus every day").action)
        assertNotEquals("set_medication_schedule", c("I take a walk every evening at 6").action)
        assertEquals("set_alarm", c("set an alarm for 5 pm").action)
    }

    @Test
    fun `health compound demos`() = runTest {
        assertRoute("start a run with music", "workout_with_music", mapOf("type" to "RUN"))
        assertRoute("start my yoga session and play some music", "workout_with_music", mapOf("type" to "YOGA"))
        assertRoute("play some music for my workout", "workout_with_music")
        assertRoute("find time for a walk today", "schedule_workout", mapOf("type" to "WALK"))
        assertRoute("schedule my next workout", "schedule_workout")
        assertRoute("block out time for a run tomorrow", "schedule_workout", mapOf("type" to "RUN", "day" to "tomorrow"))
        assertRoute("add a workout to my calendar", "schedule_workout")
        assertRoute("set my alarm based on my sleep", "sleep_alarm")
        assertRoute("set a smart alarm", "sleep_alarm")
        assertRoute("when should I wake up tomorrow", "sleep_alarm")
        assertRoute("wake me up in time for my first meeting", "sleep_alarm")
    }

    @Test
    fun `compound health rules leave plain alarms, music, workouts and meetings alone`() = runTest {
        assertEquals("set_alarm", c("set an alarm for 6 am").action)
        assertEquals("start_workout", c("start a run").action)
        assertNotEquals("workout_with_music", c("play some jazz music").action)
        assertNotEquals("schedule_workout", c("schedule a meeting with Priya tomorrow at 3").action)
        assertNotEquals("schedule_workout", c("schedule a run tomorrow at 7").action)
        assertEquals("workout_recommendation", c("what workout should I do today").action)
    }

    @Test
    fun `existing intents are not captured by the health rules`() = runTest {
        assertEquals("send_sms", c("Text Priya saying let's start a run tomorrow").action)
        assertEquals("send_sms", c("message Arun saying I slept 6 hours lol").action)
        assertEquals("fitness_insights", c("how many steps have I taken").action)
        assertNotEquals("stop_workout", c("stop the music").action)
        assertNotEquals("connect_heart_rate_monitor", c("connect to wifi HomeNet").action)
        assertNotEquals(Domain.FITNESS, c("watch news on IPTV").domain)
        assertNotEquals(Domain.FITNESS, c("set an alarm for 7am").domain)
        assertNotEquals(Domain.FITNESS, c("stop tracking my location").domain)
    }

    @Test
    fun `planner builds single-node graphs and refuses incomplete ones`() = runTest {
        val start = builder.build(c("start a run"))!!
        assertEquals(ToolNames.START_WORKOUT, start.nodes.single().toolName)
        assertEquals("RUN", start.nodes.single().params["type"])
        val log = builder.build(c("I did 45 minutes of yoga"))!!
        assertEquals(mapOf("type" to "YOGA", "durationMinutes" to "45"), log.nodes.single().params)
        assertEquals("WEIGHT_LOSS", builder.build(c("set my fitness goal to lose weight"))!!.nodes.single().params["goal"])
        assertEquals("ENDURANCE", builder.build(c("I want to run a 5k"))!!.nodes.single().params["goal"])
        assertEquals("STRENGTH", builder.build(c("my goal is to build muscle"))!!.nodes.single().params["goal"])
        // Unparseable goal → no plan, not a guess.
        assertNull(builder.build(c("my goal is to visit Paris")))
        assertEquals(ToolNames.WORKOUT_RECOMMENDATION, builder.build(c("am I recovered"))!!.nodes.single().toolName)
        assertEquals(ToolNames.CLEAR_HEALTH_PRECAUTIONS, builder.build(c("forget my medication precautions"))!!.nodes.single().toolName)
    }
}
