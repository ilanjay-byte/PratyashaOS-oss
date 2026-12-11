package com.agentos.app.nutrition

import android.content.Context
import android.util.Log
import com.agentos.core.nutrition.LabelBasis
import com.agentos.core.nutrition.Nutrients
import com.agentos.core.nutrition.ProductRecord
import com.agentos.core.nutrition.ProductSource
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val TAG = "OpenFoodFacts"

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 2 — Open Food Facts (openfoodfacts.org): free, no API key, open
 * data (ODbL). Looks a product up by barcode only; nothing else about the user is sent. The
 * public API asks clients to identify themselves with a User-Agent (an app name, no contact
 * details here). Same "degrade to null on any failure" shape as the other connectors: scan_food
 * works offline and simply falls back to manual entry.
 *
 * Coverage is thin for Indian brands: of three real F34 captures' barcodes (2026-11-19) only
 * Hershey's Cocoa was listed.
 */
class OpenFoodFactsConnector(private val appContext: Context) {
    suspend fun lookup(barcode: String): ProductRecord? = withContext(Dispatchers.IO) {
        if (!Regex("""^\d{8,14}$""").matches(barcode)) return@withContext null
        val url = URL("https://world.openfoodfacts.org/api/v2/product/$barcode.json?fields=$FIELDS")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "AgentOS/${appContext.packageName} (on-device personal agent)")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.i(TAG, "lookup $barcode: HTTP ${connection.responseCode}")
                return@withContext null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseOpenFoodFactsProduct(barcode, body).also { Log.i(TAG, "lookup $barcode -> ${it?.displayName ?: "not found"}") }
        } catch (e: Exception) {
            Log.w(TAG, "lookup $barcode failed: ${e.message}")
            null
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 6_000
        const val FIELDS = "code,product_name,brands,quantity,product_quantity,product_quantity_unit,serving_size,serving_quantity,nutriments"
    }
}

/**
 * Open Food Facts v2 product JSON → a [ProductRecord], or null when the product isn't found or
 * has no per-100 values. Units: OFF stores sodium and cholesterol in grams (→ mg here); energy in
 * kcal when given, else kJ ÷ 4.184; sodium from salt ÷ 2.5 only when sodium itself is missing.
 */
internal fun parseOpenFoodFactsProduct(barcode: String, json: String): ProductRecord? {
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    if (root.optInt("status", 0) != 1) return null
    val p = root.optJSONObject("product") ?: return null
    val n = p.optJSONObject("nutriments") ?: return null
    fun num(key: String): Double? = if (n.has(key) && !n.isNull(key)) n.optDouble(key).takeIf { !it.isNaN() && it >= 0 } else null
    val kcal = num("energy-kcal_100g") ?: num("energy_100g")?.let { it / 4.184 }
    val sodiumG = num("sodium_100g") ?: num("salt_100g")?.let { it / 2.5 }
    val per100 = Nutrients(
        kcal = kcal,
        proteinG = num("proteins_100g"),
        carbsG = num("carbohydrates_100g"),
        sugarG = num("sugars_100g"),
        addedSugarG = num("added-sugars_100g"),
        fatG = num("fat_100g"),
        satFatG = num("saturated-fat_100g"),
        transFatG = num("trans-fat_100g"),
        fibreG = num("fiber_100g"),
        cholesterolMg = num("cholesterol_100g")?.let { it * 1000 },
        sodiumMg = sodiumG?.let { it * 1000 },
    )
    if (per100.knownCount() == 0) return null
    val qtyUnit = p.optString("product_quantity_unit").lowercase()
    val basis = if (qtyUnit == "ml" || qtyUnit == "l" || Regex("""(?i)\d\s*(ml|l)\b""").containsMatchIn(p.optString("quantity"))) LabelBasis.PER_100ML else LabelBasis.PER_100G
    val net = p.optDouble("product_quantity").takeIf { !it.isNaN() && it > 0 }?.let { if (qtyUnit == "kg" || qtyUnit == "l") it * 1000 else it }
    return ProductRecord(
        barcode = barcode,
        name = p.optString("product_name").takeIf { it.isNotBlank() },
        brand = p.optString("brands").takeIf { it.isNotBlank() },
        per100 = per100,
        basis = basis,
        netQuantity = net,
        servingSize = p.optDouble("serving_quantity").takeIf { !it.isNaN() && it > 0 },
        source = ProductSource.OPEN_FOOD_FACTS,
    )
}
