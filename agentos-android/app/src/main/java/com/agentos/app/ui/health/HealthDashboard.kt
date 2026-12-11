package com.agentos.app.ui.health

import android.content.Context
import com.agentos.app.data.AgentDatabase
import com.agentos.app.health.FitnessProfileStore
import com.agentos.app.health.HealthRepository
import com.agentos.app.health.StepTimeline
import com.agentos.app.health.WorkoutSession
import com.agentos.core.health.Intensity
import com.agentos.core.health.SleepNight
import com.agentos.core.health.WeeklyProgress
import com.agentos.core.health.WorkoutPlan
import com.agentos.core.health.WorkoutType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Everything the Health section shows, loaded once per open/refresh from AgentOS's own store. */
data class HealthDashboard(
    val plan: WorkoutPlan,
    val weekly: WeeklyProgress,
    val stepsToday: Int,
    val stepGoal: Int,
    val heart: HeartNow?,
    val lastNight: SleepNight?,
    /** The watch's stage breakdown and score for [lastNight], when it came from the watch. */
    val lastNightStages: com.agentos.core.health.SleepStages? = null,
    val watch: FitnessProfileStore.Tracker?,
    val strapName: String?,
    val days: List<DaySummary>,
    val workouts: List<WorkoutRow>,
    val active: WorkoutSession.Active?,
    /** Phase 6: the Food tab. Null if it couldn't be loaded. */
    val food: FoodSummary? = null,
)

/** One logged meal on the Food tab. */
data class MealRowUi(val mealType: String, val atMillis: Long, val items: String, val kcal: Double, val photoPath: String?, val needsCheck: Boolean)

/** AGENTOS_NUTRITION_PLAN.md Phase 6 — the Food tab: today vs the target, meals, a 7-day trend, advice. */
data class FoodSummary(
    val eaten: com.agentos.core.nutrition.Nutrients,
    val target: com.agentos.core.nutrition.EnergyTarget?,
    val missingProfile: List<String>,
    val meals: List<MealRowUi>,
    /** Calories per day, oldest first, 7 days ending today. */
    val days: List<Pair<LocalDate, Double>>,
    val advice: String,
    val medicines: List<String>,
)

data class HeartNow(val bpm: Int, val atMillis: Long, val resting: Int?, val low: Int?, val high: Int?)

/** One day of the Trends tab. Null = no data that day. */
data class DaySummary(val date: LocalDate, val steps: Int, val restingHr: Int?, val minHr: Int?, val maxHr: Int?, val sleepHours: Double?)

data class WorkoutRow(val type: WorkoutType?, val intensity: Intensity?, val startMillis: Long, val minutes: Int, val steps: Int?, val avgHr: Int?, val source: String)

object HealthDashboardLoader {
    suspend fun load(context: Context, zone: ZoneId = ZoneId.systemDefault()): HealthDashboard {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val repo = HealthRepository(app, zone)
        val db = AgentDatabase.get(app)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val plan = repo.recommend(now)
        val weekly = repo.weekly(now)
        val nights = repo.sleepNights(now, 7)
        val trackerDays = db.trackerDayDao().since(today.minusDays(6).toString()).associateBy { it.date }
        val stepSamples = db.stepSampleDao().since(today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli())

        val days = (6 downTo 0).map { back ->
            val date = today.minusDays(back.toLong())
            val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val phone = StepTimeline.stepsBetween(stepSamples, from, minOf(to, now))
            val t = trackerDays[date.toString()]
            val hrValues = t?.heartRateSamples?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.filter { it > 0 }.orEmpty()
            DaySummary(
                date = date,
                steps = maxOf(phone, t?.steps ?: 0),
                restingHr = t?.restingHeartRate,
                minHr = t?.minHeartRate ?: hrValues.minOrNull(),
                maxHr = t?.maxHeartRate ?: hrValues.maxOrNull(),
                sleepHours = nights.firstOrNull { Instant.ofEpochMilli(it.endMillis).atZone(zone).toLocalDate() == date }?.hours,
            )
        }

        val heart = trackerDays[today.toString()]?.let { t ->
            val samples = t.heartRateSamples.split(",").map { it.trim().toIntOrNull() ?: 0 }
            val last = samples.indexOfLast { it > 0 }
            if (last < 0) null else HeartNow(
                bpm = samples[last],
                atMillis = today.atStartOfDay(zone).plusMinutes(last.toLong() * t.hrIntervalMinutes).toInstant().toEpochMilli(),
                resting = t.restingHeartRate, low = days.last().minHr, high = days.last().maxHr,
            )
        }

        val workouts = db.workoutDao().since(now - 30 * HealthRepository.DAY_MS).sortedByDescending { it.startMillis }.map {
            WorkoutRow(
                type = runCatching { WorkoutType.valueOf(it.type) }.getOrNull(),
                intensity = runCatching { Intensity.valueOf(it.intensity) }.getOrNull(),
                startMillis = it.startMillis, minutes = ((it.endMillis - it.startMillis) / 60_000L).toInt(),
                steps = it.steps, avgHr = it.avgHeartRate, source = it.source,
            )
        }

        val lastNight = nights.firstOrNull { Instant.ofEpochMilli(it.endMillis).atZone(zone).toLocalDate() == today }
        val food = runCatching { loadFood(app, now, today, zone) }.getOrNull()
        return HealthDashboard(
            plan = plan, weekly = weekly, stepsToday = repo.stepsToday(now), stepGoal = weekly.goal.dailySteps,
            heart = heart, lastNight = lastNight, lastNightStages = lastNight?.let { repo.stagesOf(it) },
            watch = FitnessProfileStore.tracker(app), strapName = FitnessProfileStore.heartRateMonitor(app)?.name,
            days = days, workouts = workouts, active = WorkoutSession.active(app), food = food,
        )
    }

    private suspend fun loadFood(app: Context, now: Long, today: LocalDate, zone: ZoneId): FoodSummary {
        val repo = com.agentos.app.nutrition.NutritionRepository(app, zone)
        val db = AgentDatabase.get(app).mealLogDao()
        val weekStart = today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli()
        val weekMeals = db.mealsSince(weekStart)
        val items = if (weekMeals.isEmpty()) emptyMap() else db.itemsFor(weekMeals.map { it.id }).groupBy { it.mealId }
        val days = (6 downTo 0).map { back ->
            val date = today.minusDays(back.toLong())
            date to weekMeals.filter { Instant.ofEpochMilli(it.eatenAt).atZone(zone).toLocalDate() == date }
                .sumOf { m -> items[m.id].orEmpty().sumOf { it.nutrients.kcal ?: 0.0 } }
        }
        val todays = weekMeals.filter { Instant.ofEpochMilli(it.eatenAt).atZone(zone).toLocalDate() == today }.sortedByDescending { it.eatenAt }
        val meals = todays.map { m ->
            val its = items[m.id].orEmpty()
            MealRowUi(
                mealType = m.mealType, atMillis = m.eatenAt,
                items = its.joinToString(", ") { "${it.name} ${com.agentos.core.nutrition.Nutrients.fmt(it.amount)} ${it.unit}" },
                kcal = its.sumOf { it.nutrients.kcal ?: 0.0 }, photoPath = m.photoPath, needsCheck = its.any { it.needsCheck },
            )
        }
        val (eaten, _) = repo.eatenToday(now)
        return FoodSummary(
            eaten = eaten, target = repo.target(now), missingProfile = repo.profile().missing(), meals = meals, days = days,
            advice = repo.advice(null, now).render(), medicines = repo.foodPrecautions(now).map { it.drugName },
        )
    }
}
