package com.agentos.app.nutrition

import android.content.Context
import android.util.Log
import com.agentos.core.nutrition.FoodDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The on-device food database (assets/food, built by tools/food_db/build_food_db.py), loaded once. */
object FoodDbAsset {
    @Volatile private var db: FoodDb? = null
    private val lock = Mutex()

    suspend fun get(appContext: Context): FoodDb = db ?: lock.withLock {
        db ?: withContext(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            fun read(name: String) = appContext.assets.open("food/$name").bufferedReader().use { it.readText() }
            FoodDb.parse(read("foods.tsv"), read("portions.tsv"), read("aliases.tsv")).also {
                Log.i("Nutrition", "food db: ${it.foods.size} foods, ${it.aliases.size} aliases in ${System.currentTimeMillis() - t0} ms")
                db = it
            }
        }
    }
}
