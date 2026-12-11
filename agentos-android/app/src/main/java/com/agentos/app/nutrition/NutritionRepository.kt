package com.agentos.app.nutrition

import android.content.Context
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.BodyProfileEntity
import com.agentos.app.data.MealItemEntity
import com.agentos.app.data.MealLogEntity
import com.agentos.app.data.MealWithItems
import com.agentos.app.data.NutrientColumns
import com.agentos.app.data.PackagedFoodEntity
import com.agentos.app.health.FitnessProfileStore
import com.agentos.app.health.HealthRepository
import com.agentos.core.nutrition.AdviceResult
import com.agentos.core.nutrition.BodyProfile
import com.agentos.core.nutrition.EatenItem
import com.agentos.core.nutrition.EatenMeal
import com.agentos.core.nutrition.FoodPrecaution
import com.agentos.core.nutrition.FoodPrecautions
import com.agentos.core.nutrition.PortionAdvisor
import com.agentos.core.nutrition.EnergyModel
import com.agentos.core.nutrition.EnergyTarget
import com.agentos.core.nutrition.Nutrients
import com.agentos.core.nutrition.LabelBasis
import com.agentos.core.nutrition.NutritionLabel
import com.agentos.core.nutrition.ProductRecord
import com.agentos.core.nutrition.ProductSource
import com.agentos.core.nutrition.Sex
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 0/1 — the only place nutrition Room rows become core models.
 */
class NutritionRepository(private val appContext: Context, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val db get() = AgentDatabase.get(appContext)

    suspend fun profile(): BodyProfile = db.bodyProfileDao().get()?.let {
        BodyProfile(it.weightKg, it.heightCm, it.birthYear, it.sex?.let { s -> runCatching { Sex.valueOf(s) }.getOrNull() })
    } ?: BodyProfile()

    suspend fun saveProfile(p: BodyProfile, nowMillis: Long = System.currentTimeMillis()) =
        db.bodyProfileDao().upsert(BodyProfileEntity(weightKg = p.weightKg, heightCm = p.heightCm, birthYear = p.birthYear, sex = p.sex?.name, updatedAt = nowMillis))

    private fun midnight(nowMillis: Long): Long = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    /** Today's target, or null until the profile is complete. */
    suspend fun target(nowMillis: Long = System.currentTimeMillis()): EnergyTarget? {
        val health = HealthRepository(appContext, zone)
        val start = midnight(nowMillis)
        return EnergyModel.target(
            profile = profile(),
            goal = FitnessProfileStore.goal(appContext),
            stepsToday = health.stepsToday(nowMillis),
            workoutsToday = health.workouts(start).filter { it.endMillis >= start },
            year = Instant.ofEpochMilli(nowMillis).atZone(zone).year,
        )
    }

    suspend fun mealsToday(nowMillis: Long = System.currentTimeMillis()): List<MealWithItems> {
        val meals = db.mealLogDao().mealsSince(midnight(nowMillis))
        if (meals.isEmpty()) return emptyList()
        val items = db.mealLogDao().itemsFor(meals.map { it.id }).groupBy { it.mealId }
        return meals.map { MealWithItems(it, items[it.id].orEmpty()) }
    }

    suspend fun eatenToday(nowMillis: Long = System.currentTimeMillis()): Pair<Nutrients, Int> {
        val meals = mealsToday(nowMillis)
        val total = meals.flatMap { it.items }.fold(Nutrients()) { acc, item -> acc + item.nutrients.toCore() }
        return total to meals.size
    }

    suspend fun saveLabel(
        label: NutritionLabel,
        name: String,
        photoPath: String?,
        source: String = SOURCE_LABEL,
        barcode: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): PackagedFoodEntity {
        val entity = PackagedFoodEntity(
            id = UUID.randomUUID().toString(), name = name, per100 = NutrientColumns.of(label.per100), unit = label.unit,
            servingSize = label.servingSize, netQuantity = label.netQuantity, warnings = label.warnings.joinToString("\n"),
            source = source, barcode = barcode, photoPath = photoPath, createdAt = nowMillis,
        )
        db.packagedFoodDao().upsert(entity)
        return entity
    }

    /** A product this phone already knows by barcode: offline, and preferred over Open Food Facts.
     *  Keeps where the values originally came from (typed, a label reading, or Open Food Facts). */
    suspend fun savedProduct(barcode: String): ProductRecord? = db.packagedFoodDao().byBarcode(barcode)?.let { f ->
        ProductRecord(
            barcode = barcode, name = f.name.takeIf { it != DEFAULT_FOOD_NAME }, brand = null, per100 = f.per100.toCore(),
            basis = if (f.unit == "ml") LabelBasis.PER_100ML else LabelBasis.PER_100G,
            netQuantity = f.netQuantity, servingSize = f.servingSize,
            source = when (f.source) {
                SOURCE_MANUAL -> ProductSource.TYPED
                SOURCE_OPEN_FOOD_FACTS -> ProductSource.OPEN_FOOD_FACTS
                else -> ProductSource.LABEL
            },
            savedId = f.id,
        )
    }

    suspend fun food(id: String): PackagedFoodEntity? = db.packagedFoodDao().get(id)

    /** The last scanned food, if it was scanned recently enough to be what "half the pack" means. */
    suspend fun recentFood(nowMillis: Long = System.currentTimeMillis()): PackagedFoodEntity? =
        db.packagedFoodDao().latest()?.takeIf { nowMillis - it.createdAt <= RECENT_SCAN_MS }

    suspend fun logPackaged(food: PackagedFoodEntity, amount: Double, nowMillis: Long = System.currentTimeMillis()): Pair<MealLogEntity, Nutrients> {
        val nutrients = food.per100.toCore().scaled(amount / 100.0)
        val meal = MealLogEntity(id = UUID.randomUUID().toString(), eatenAt = nowMillis, mealType = mealType(nowMillis), source = food.source, createdAt = nowMillis)
        db.mealLogDao().insert(
            meal,
            listOf(MealItemEntity(mealId = meal.id, foodId = food.id, name = food.name, amount = amount, unit = food.unit, nutrients = NutrientColumns.of(nutrients), needsCheck = food.warnings.isNotBlank())),
        )
        return meal to nutrients
    }

    /** One spoken meal (Phase 3): each item's food id, name, grams and nutrients for those grams. */
    data class LoggedItem(val foodId: String, val name: String, val grams: Double, val nutrients: Nutrients)

    suspend fun logItems(
        items: List<LoggedItem>,
        mealType: String?,
        source: String = SOURCE_VOICE,
        photoPath: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): MealLogEntity {
        val meal = MealLogEntity(
            id = UUID.randomUUID().toString(), eatenAt = nowMillis,
            mealType = mealType?.uppercase()?.takeIf { it in setOf("BREAKFAST", "LUNCH", "DINNER", "SNACK") } ?: mealType(nowMillis),
            source = source, createdAt = nowMillis, photoPath = photoPath,
        )
        db.mealLogDao().insert(
            meal,
            items.map { MealItemEntity(mealId = meal.id, foodId = it.foodId, name = it.name, amount = it.grams, unit = "g", nutrients = NutrientColumns.of(it.nutrients), needsCheck = false) },
        )
        return meal
    }

    /** Phase 5: the food rules of the medicines the user confirmed (same rows the workout advice uses). */
    suspend fun foodPrecautions(nowMillis: Long = System.currentTimeMillis()): List<FoodPrecaution> =
        db.healthPrecautionDao().active(nowMillis)
            .map { FoodPrecaution(it.displayName, FoodPrecautions.flagsFor(it.generic, it.drugClass)) }
            .filter { it.flags.isNotEmpty() }

    suspend fun mealsForAdvice(nowMillis: Long, mealId: String? = null): Pair<List<EatenMeal>, EatenMeal?> {
        val meals = mealsToday(nowMillis).map { m ->
            m.meal.id to EatenMeal(m.meal.mealType, m.meal.eatenAt, m.items.map { EatenItem(it.name, it.amount, it.nutrients.toCore()) })
        }
        return meals.map { it.second } to meals.firstOrNull { it.first == mealId }?.second
    }

    /** When the user last ate today (latest logged meal), or null. Phase 6 pre-workout snack. */
    suspend fun lastMealToday(nowMillis: Long = System.currentTimeMillis()): Long? =
        db.mealLogDao().mealsSince(midnight(nowMillis)).maxOfOrNull { it.eatenAt }

    /** Portion suggestions after [mealId] was logged, or for the whole day when null (Phase 5). */
    suspend fun advice(mealId: String?, nowMillis: Long = System.currentTimeMillis()): AdviceResult {
        val (today, meal) = mealsForAdvice(nowMillis, mealId)
        val start = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val workouts = HealthRepository(appContext, zone).workouts(start).filter { it.endMillis >= start }
        return PortionAdvisor.advise(meal, today, foodPrecautions(nowMillis), target(nowMillis), workouts)
    }

    suspend fun latestMeal(): MealWithItems? {
        val meal = db.mealLogDao().latest() ?: return null
        return MealWithItems(meal, db.mealLogDao().itemsFor(listOf(meal.id)))
    }

    suspend fun deleteMeal(id: String): Int = db.mealLogDao().delete(id)

    fun mealType(nowMillis: Long): String = when (Instant.ofEpochMilli(nowMillis).atZone(zone).hour) {
        in 5..10 -> "BREAKFAST"
        in 11..15 -> "LUNCH"
        in 16..18 -> "SNACK"
        else -> "DINNER"
    }

    companion object {
        const val RECENT_SCAN_MS = 6 * 3_600_000L
        const val DEFAULT_FOOD_NAME = "Packaged food"
        const val SOURCE_LABEL = "LABEL"
        const val SOURCE_OPEN_FOOD_FACTS = "OPEN_FOOD_FACTS"
        const val SOURCE_MANUAL = "MANUAL"
        const val SOURCE_VOICE = "VOICE"
    }
}

/**
 * The label just scanned, waiting for "how much did you have?" — drives FoodPortionCard. Cleared
 * when a portion is logged or the card is dismissed. In memory only: the packaged_food row is the
 * durable record, and voice ("I ate half the pack") finds it through [NutritionRepository.recentFood].
 */
object PendingFoodPortion {
    data class Pending(
        val foodId: String,
        val name: String,
        val unit: String,
        val servingSize: Double?,
        val netQuantity: Double?,
        val per100Headline: String,
        val warnings: List<String>,
        /** "Read from the label" / "Matched by barcode …: Hershey's Cocoa" — where the numbers came from. */
        val sourceNote: String? = null,
    )

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending

    fun set(p: Pending) { _pending.value = p }
    fun clear() { _pending.value = null }
    fun clearIf(foodId: String) { if (_pending.value?.foodId == foodId) _pending.value = null }
}

/**
 * A scan that couldn't produce values (label unreadable, barcode missing or unknown), waiting for
 * the user to type the panel's values — drives ManualLabelCard. Typed values are saved under the
 * barcode, so the same product scans instantly (and offline) next time.
 */
object PendingManualLabel {
    data class Pending(val reason: String, val barcode: String?, val partial: Nutrients?, val photoPath: String?)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending

    fun set(p: Pending) { _pending.value = p }
    fun clear() { _pending.value = null }
}

/**
 * A spoken meal waiting to be checked and logged (Phase 3) — drives MealDraftCard. Each row keeps
 * what was said, the matched food (or none), the grams when the amount was said and could be
 * converted, and quick amount choices for rows that still need one.
 */
object PendingMealDraft {
    data class Row(
        val said: String,
        val foodId: String?,
        val name: String?,
        val per100: Nutrients?,
        val grams: Double?,
        val note: String,
        /** "1 katori ≈ 150 g" style choices for a row without an amount. */
        val choices: List<Pair<String, Double>>,
        /** A plain "coffee"/"tea": the kinds to pick from (foodId is null until one is picked). */
        val options: List<Option> = emptyList(),
    )

    /** One kind of an ambiguous drink: its food, grams for the amount said (or null), and amount choices. */
    data class Option(val label: String, val foodId: String, val per100: Nutrients, val grams: Double?, val choices: List<Pair<String, Double>>)

    data class Draft(val key: Long, val rows: List<Row>, val mealType: String?, val photoPath: String? = null)

    private val _pending = MutableStateFlow<Draft?>(null)
    val pending: StateFlow<Draft?> = _pending

    fun set(d: Draft) { _pending.value = d }
    fun clear() { _pending.value = null }
}

/**
 * Phase 4: a meal photo just taken ("take a photo of my lunch"), waiting for the user to say
 * what's on the plate. The next spoken meal within [WINDOW_MS] picks it up and the photo is
 * stored with that meal. Shown on the home screen until then.
 */
object PendingMealPhoto {
    const val WINDOW_MS = 60 * 60_000L

    data class Photo(val path: String, val takenAt: Long, val mealType: String?)

    private val _pending = MutableStateFlow<Photo?>(null)
    val pending: StateFlow<Photo?> = _pending

    fun set(p: Photo) { _pending.value = p }
    fun clear() { _pending.value = null }

    /** The waiting photo, if it was taken recently enough to belong to the meal being described. */
    fun current(nowMillis: Long = System.currentTimeMillis()): Photo? = _pending.value?.takeIf { nowMillis - it.takenAt <= WINDOW_MS }
}

