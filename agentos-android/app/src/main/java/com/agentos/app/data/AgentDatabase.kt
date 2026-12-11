package com.agentos.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** The Context DB (AgentOS Context DB.dc.html) — Tiers 1-3 in one local Room database. */
@Database(
    entities = [
        ConversationTurnEntity::class,
        ServiceSubscriptionEntity::class,
        MemoryEmbeddingEntity::class,
        StepSampleEntity::class,
        CapturedPhotoEntity::class,
        SpamNumberEntity::class,
        SeenMessageEntity::class,
        ScheduledIntentEntity::class,
        MedicationScheduleEntity::class,
        PlaceVisitEntity::class,
        NamedPlaceEntity::class,
        WorkoutEntity::class,
        SleepLogEntity::class,
        ScreenEventEntity::class,
        HealthPrecautionEntity::class,
        TrackerDayEntity::class,
        BodyProfileEntity::class,
        PackagedFoodEntity::class,
        MealLogEntity::class,
        MealItemEntity::class,
        FeatureRequestEntity::class,
    ],
    version = 14,
    // Exported to app/schemas/ from v9 on, so every later migration's SQL can be copied from
    // Room's own generated schema instead of hand-written (AGENTOS_HEALTH_FITNESS_PLAN.md).
    exportSchema = true,
)
abstract class AgentDatabase : RoomDatabase() {
    abstract fun conversationTurnDao(): ConversationTurnDao
    abstract fun serviceSubscriptionDao(): ServiceSubscriptionDao
    abstract fun memoryEmbeddingDao(): MemoryEmbeddingDao
    abstract fun stepSampleDao(): StepSampleDao
    abstract fun capturedPhotoDao(): CapturedPhotoDao
    abstract fun spamNumberDao(): SpamNumberDao
    abstract fun seenMessageDao(): SeenMessageDao
    abstract fun scheduledIntentDao(): ScheduledIntentDao
    abstract fun medicationScheduleDao(): MedicationScheduleDao
    abstract fun placeVisitDao(): PlaceVisitDao
    abstract fun namedPlaceDao(): NamedPlaceDao
    abstract fun workoutDao(): WorkoutDao
    abstract fun sleepLogDao(): SleepLogDao
    abstract fun screenEventDao(): ScreenEventDao
    abstract fun healthPrecautionDao(): HealthPrecautionDao
    abstract fun trackerDayDao(): TrackerDayDao
    abstract fun bodyProfileDao(): BodyProfileDao
    abstract fun packagedFoodDao(): PackagedFoodDao
    abstract fun mealLogDao(): MealLogDao
    abstract fun featureRequestDao(): FeatureRequestDao

    companion object {
        @Volatile private var instance: AgentDatabase? = null

        /** AGENTOS_HEALTH_FITNESS_PLAN.md — adds the health store. SQL copied verbatim from
         *  Room's generated app/schemas/.../9.json so Room's post-migration validation matches. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `workout` (`id` TEXT NOT NULL, `type` TEXT NOT NULL, `intensity` TEXT NOT NULL, `startMillis` INTEGER NOT NULL, `endMillis` INTEGER NOT NULL, `steps` INTEGER, `avgHeartRate` INTEGER, `maxHeartRate` INTEGER, `hrvRmssdMs` REAL, `source` TEXT NOT NULL, `autoDetected` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `sleep_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startMillis` INTEGER NOT NULL, `endMillis` INTEGER NOT NULL, `source` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `screen_event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `screenOn` INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `health_precaution` (`generic` TEXT NOT NULL, `displayName` TEXT NOT NULL, `drugClass` TEXT NOT NULL, `flags` TEXT NOT NULL, `confirmedAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, PRIMARY KEY(`generic`))")
            }
        }

        /** Fitness-watch connector — the tracker_day table. SQL copied from app/schemas/.../10.json. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `tracker_day` (`date` TEXT NOT NULL, `steps` INTEGER NOT NULL, `hourlySteps` TEXT NOT NULL, `rawDistance` INTEGER NOT NULL, `rawCalories` INTEGER NOT NULL, `restingHeartRate` INTEGER, `minHeartRate` INTEGER, `maxHeartRate` INTEGER, `hrIntervalMinutes` INTEGER NOT NULL, `heartRateSamples` TEXT NOT NULL, `source` TEXT NOT NULL, `syncedAt` INTEGER NOT NULL, PRIMARY KEY(`date`))")
            }
        }

        /** Sleep stages + score on sleep_log (tracker nights). Nullable columns, no rebuild. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (c in listOf("lightMinutes", "deepMinutes", "remMinutes", "awakeMinutes", "score")) {
                    db.execSQL("ALTER TABLE `sleep_log` ADD COLUMN `$c` INTEGER")
                }
            }
        }

        /** AGENTOS_NUTRITION_PLAN.md Phase 0/1 — body profile, packaged foods, meal log. SQL copied
         *  from app/schemas/.../12.json. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_11_12_SQL.forEach(db::execSQL)
            }
        }

        /** AGENTOS_NUTRITION_PLAN.md Phase 4 — a meal's photo. Nullable column, no rebuild. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `meal_log` ADD COLUMN `photoPath` TEXT")
            }
        }

        /** AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — the feature-request log. SQL copied from
         *  app/schemas/.../14.json. */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_13_14_SQL)
            }
        }
        fun get(appContext: Context): AgentDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(appContext, AgentDatabase::class.java, "agentos.db")
                    // 8 -> 9 is a real migration: the F34 now holds real data (medication
                    // schedules, places, conversation memory) a destructive rebuild would wipe.
                    // The destructive fallback stays only for versions older than 8, which no
                    // device still runs.
                    .addMigrations(MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
    }
}

internal const val MIGRATION_13_14_SQL =
    "CREATE TABLE IF NOT EXISTS `feature_request` (`key` TEXT NOT NULL, `what` TEXT NOT NULL, `lastRequest` TEXT NOT NULL, `count` INTEGER NOT NULL, `firstAskedAt` INTEGER NOT NULL, `lastAskedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))"

internal val MIGRATION_11_12_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `body_profile` (`id` INTEGER NOT NULL, `weightKg` REAL, `heightCm` REAL, `birthYear` INTEGER, `sex` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `packaged_food` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `unit` TEXT NOT NULL, `servingSize` REAL, `netQuantity` REAL, `warnings` TEXT NOT NULL, `source` TEXT NOT NULL, `barcode` TEXT, `photoPath` TEXT, `createdAt` INTEGER NOT NULL, `kcal` REAL, `proteinG` REAL, `carbsG` REAL, `sugarG` REAL, `addedSugarG` REAL, `fatG` REAL, `satFatG` REAL, `transFatG` REAL, `fibreG` REAL, `cholesterolMg` REAL, `sodiumMg` REAL, PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `meal_log` (`id` TEXT NOT NULL, `eatenAt` INTEGER NOT NULL, `mealType` TEXT NOT NULL, `source` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE INDEX IF NOT EXISTS `index_meal_log_eatenAt` ON `meal_log` (`eatenAt`)",
    "CREATE TABLE IF NOT EXISTS `meal_item` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `mealId` TEXT NOT NULL, `foodId` TEXT, `name` TEXT NOT NULL, `amount` REAL NOT NULL, `unit` TEXT NOT NULL, `needsCheck` INTEGER NOT NULL, `kcal` REAL, `proteinG` REAL, `carbsG` REAL, `sugarG` REAL, `addedSugarG` REAL, `fatG` REAL, `satFatG` REAL, `transFatG` REAL, `fibreG` REAL, `cholesterolMg` REAL, `sodiumMg` REAL)",
    "CREATE INDEX IF NOT EXISTS `index_meal_item_mealId` ON `meal_item` (`mealId`)",
)
