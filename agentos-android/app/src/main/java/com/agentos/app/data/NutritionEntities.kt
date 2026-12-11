package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import com.agentos.core.nutrition.Nutrients

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 0/1 — the nutrition half of AgentOS's own health store
 * (schema v12). On-device only, like every other health table.
 */

/** Nutrient columns shared by packaged_food (per 100 g/ml) and meal_item (for the amount eaten). */
data class NutrientColumns(
    val kcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val sugarG: Double? = null,
    val addedSugarG: Double? = null,
    val fatG: Double? = null,
    val satFatG: Double? = null,
    val transFatG: Double? = null,
    val fibreG: Double? = null,
    val cholesterolMg: Double? = null,
    val sodiumMg: Double? = null,
) {
    fun toCore() = Nutrients(kcal, proteinG, carbsG, sugarG, addedSugarG, fatG, satFatG, transFatG, fibreG, cholesterolMg, sodiumMg)

    companion object {
        fun of(n: Nutrients) = NutrientColumns(
            n.kcal, n.proteinG, n.carbsG, n.sugarG, n.addedSugarG, n.fatG, n.satFatG, n.transFatG, n.fibreG, n.cholesterolMg, n.sodiumMg,
        )
    }
}

/** Weight/height/age/sex for the energy target. One row (id = 1); fields fill in over time. */
@Entity(tableName = "body_profile")
data class BodyProfileEntity(
    @PrimaryKey val id: Int = 1,
    val weightKg: Double?,
    val heightCm: Double?,
    val birthYear: Int?,
    /** [com.agentos.core.nutrition.Sex] name. */
    val sex: String?,
    val updatedAt: Long,
)

@Dao
interface BodyProfileDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: BodyProfileEntity)

    @Query("SELECT * FROM body_profile WHERE id = 1")
    suspend fun get(): BodyProfileEntity?

    @Query("DELETE FROM body_profile")
    suspend fun clear(): Int
}

/** A packaged food read off its label (or, from Phase 2, Open Food Facts). Values per 100 g/ml. */
@Entity(tableName = "packaged_food")
data class PackagedFoodEntity(
    @PrimaryKey val id: String,
    val name: String,
    @Embedded val per100: NutrientColumns,
    /** "g" or "ml". */
    val unit: String,
    val servingSize: Double?,
    val netQuantity: Double?,
    /** Newline-joined parser warnings the user was shown. */
    val warnings: String,
    /** LABEL (read off the pack), OPEN_FOOD_FACTS (looked up by barcode) or MANUAL (typed by the user). */
    val source: String,
    val barcode: String?,
    val photoPath: String?,
    val createdAt: Long,
)

@Dao
interface PackagedFoodDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(food: PackagedFoodEntity)

    @Query("SELECT * FROM packaged_food WHERE id = :id")
    suspend fun get(id: String): PackagedFoodEntity?

    @Query("SELECT * FROM packaged_food ORDER BY createdAt DESC LIMIT 1")
    suspend fun latest(): PackagedFoodEntity?

    /** The newest saved reading for a barcode (a label read, an Open Food Facts copy, or typed). */
    @Query("SELECT * FROM packaged_food WHERE barcode = :barcode ORDER BY CASE source WHEN 'MANUAL' THEN 0 WHEN 'LABEL' THEN 1 ELSE 2 END, createdAt DESC LIMIT 1")
    suspend fun byBarcode(barcode: String): PackagedFoodEntity?

    /** Debug harness only. */
    @Query("DELETE FROM packaged_food WHERE createdAt >= :sinceMillis")
    suspend fun deleteCreatedSince(sinceMillis: Long): Int
}

/** One eating occasion. Items carry the nutrients; Phase 1 meals have a single item. */
@Entity(tableName = "meal_log", indices = [Index("eatenAt")])
data class MealLogEntity(
    @PrimaryKey val id: String,
    val eatenAt: Long,
    /** BREAKFAST / LUNCH / SNACK / DINNER, from the time of day. */
    val mealType: String,
    /** LABEL / BARCODE / PLATE / VOICE. */
    val source: String,
    val createdAt: Long,
    /** The meal's photo (Phase 4, schema v13), when one was taken for it. A record only. */
    val photoPath: String? = null,
)

@Entity(tableName = "meal_item", indices = [Index("mealId")])
data class MealItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mealId: String,
    /** packaged_food id (or food DB id from Phase 3); null for a free-text item. */
    val foodId: String?,
    val name: String,
    val amount: Double,
    /** "g" or "ml". */
    val unit: String,
    @Embedded val nutrients: NutrientColumns,
    /** True when the label had warnings the user logged through anyway. */
    val needsCheck: Boolean,
)

data class MealWithItems(val meal: MealLogEntity, val items: List<MealItemEntity>)

@Dao
interface MealLogDao {
    @Insert
    suspend fun insertMeal(meal: MealLogEntity)

    @Insert
    suspend fun insertItems(items: List<MealItemEntity>)

    @Transaction
    suspend fun insert(meal: MealLogEntity, items: List<MealItemEntity>) {
        insertMeal(meal)
        insertItems(items)
    }

    @Query("SELECT * FROM meal_log WHERE eatenAt >= :sinceMillis ORDER BY eatenAt ASC")
    suspend fun mealsSince(sinceMillis: Long): List<MealLogEntity>

    @Query("SELECT * FROM meal_item WHERE mealId IN (:mealIds)")
    suspend fun itemsFor(mealIds: List<String>): List<MealItemEntity>

    @Query("SELECT * FROM meal_log ORDER BY eatenAt DESC LIMIT 1")
    suspend fun latest(): MealLogEntity?

    @Query("DELETE FROM meal_item WHERE mealId = :mealId")
    suspend fun deleteItems(mealId: String): Int

    @Query("DELETE FROM meal_log WHERE id = :mealId")
    suspend fun deleteMealRow(mealId: String): Int

    @Transaction
    suspend fun delete(mealId: String): Int {
        deleteItems(mealId)
        return deleteMealRow(mealId)
    }

    /** Debug harness only. */
    @Query("DELETE FROM meal_item WHERE mealId IN (SELECT id FROM meal_log WHERE createdAt >= :sinceMillis)")
    suspend fun deleteItemsCreatedSince(sinceMillis: Long): Int

    /** Debug harness only. */
    @Query("DELETE FROM meal_log WHERE createdAt >= :sinceMillis")
    suspend fun deleteMealsCreatedSince(sinceMillis: Long): Int
}
