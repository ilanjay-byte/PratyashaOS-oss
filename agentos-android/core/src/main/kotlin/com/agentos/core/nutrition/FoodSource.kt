package com.agentos.core.nutrition

import kotlin.math.abs
import kotlin.math.roundToInt

/** Where a product's per-100 values came from when they didn't come from reading the label now. */
enum class ProductSource {
    /** Values the user typed from this pack before (the manual-entry card). */
    TYPED,
    /** This pack's label, read by an earlier scan. */
    LABEL,
    /** Open Food Facts (openfoodfacts.org, ODbL community data). */
    OPEN_FOOD_FACTS,
}

/** A product found by its barcode. */
data class ProductRecord(
    val barcode: String,
    val name: String?,
    val brand: String?,
    val per100: Nutrients,
    val basis: LabelBasis,
    val netQuantity: Double?,
    val servingSize: Double?,
    val source: ProductSource,
    /** The packaged_food row this came from when it's already saved on the phone (offline, reused). */
    val savedId: String? = null,
) {
    /** "Hershey's Cocoa (Hershey's)", or null when the source has no name. */
    val displayName: String?
        get() {
            val n = name?.trim()?.takeIf { it.isNotEmpty() } ?: return brand?.trim()?.takeIf { it.isNotEmpty() }
            val b = brand?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() && !n.contains(it, ignoreCase = true) }
            return if (b != null) "$n ($b)" else n
        }
}

/** What scan_food does with a photo, given the label reading and any barcode match. */
sealed interface FoodResolution {
    /** The label was read: its values are used; a barcode match only names the product. */
    data class FromLabel(val label: NutritionLabel, val name: String?, val barcode: String?) : FoodResolution

    /** The label wasn't readable, but the barcode found the product. */
    data class FromProduct(val label: NutritionLabel, val product: ProductRecord) : FoodResolution

    /** Nothing usable: ask the user to type the panel's values (never guess). */
    data class NeedsManualEntry(val reason: String, val barcode: String?, val partial: Nutrients?) : FoodResolution
}

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 2 — label first, barcode as backup (Ilan's choice, 2026-11-19).
 * Pure. Label values always win when the label was read: they are what's printed on *this* pack,
 * while Open Food Facts is community data (on the real Hershey's capture it matched the label per
 * 100 g, but listed the serving as 100 g where the pack says 15 g).
 */
object FoodSourceResolver {
    /** Product values differing from the label by more than this get a warning. */
    private const val KCAL_DISAGREEMENT = 0.15

    fun resolve(label: LabelParseResult, barcode: String?, product: ProductRecord?): FoodResolution = when (label) {
        is LabelParseResult.Parsed -> {
            val l = label.label
            val warnings = l.warnings.toMutableList()
            val labelKcal = l.per100.kcal
            val productKcal = product?.per100?.kcal
            if (labelKcal != null && productKcal != null && productKcal > 0 &&
                abs(labelKcal - productKcal) > KCAL_DISAGREEMENT * maxOf(labelKcal, productKcal)
            ) {
                warnings += "${sourceName(product.source)} lists ${productKcal.roundToInt()} kcal per 100 ${l.unit} for this barcode " +
                    "— check the label reading (or that the barcode is this product's)"
            }
            val net = l.netQuantity ?: product?.netQuantity
            FoodResolution.FromLabel(l.copy(netQuantity = net, warnings = warnings), product?.displayName, barcode ?: product?.barcode)
        }
        is LabelParseResult.Unreadable -> {
            if (product != null && coreCount(product.per100) >= 3) {
                val warnings = mutableListOf(
                    when (product.source) {
                        ProductSource.TYPED -> "From the values you typed for barcode ${product.barcode}"
                        ProductSource.LABEL -> "From an earlier reading of this pack's label (barcode ${product.barcode})"
                        ProductSource.OPEN_FOOD_FACTS -> "From Open Food Facts (community data${if (product.savedId != null) ", saved on this phone" else ""}) " +
                            "for barcode ${product.barcode} — check it against the pack"
                    },
                )
                if (product.per100.atwaterMismatch() == true) warnings += "Energy doesn't match protein, carbs and fat in this record"
                FoodResolution.FromProduct(
                    NutritionLabel(
                        per100 = product.per100,
                        basis = product.basis,
                        // A community serving size is often wrong (Hershey's: 100 g vs the printed 15 g);
                        // only a label reading or the user's own entry is trusted for it.
                        perServing = null,
                        servingSize = product.servingSize.takeIf { product.source != ProductSource.OPEN_FOOD_FACTS },
                        netQuantity = product.netQuantity,
                        warnings = warnings,
                    ).let { it.copy(perServing = it.servingSize?.let { s -> it.per100.scaled(s / 100.0) }) },
                    product,
                )
            } else {
                val reason = when {
                    barcode != null && product == null -> "${label.reason}, and barcode $barcode isn't in Open Food Facts or your saved foods"
                    barcode != null -> "${label.reason}, and the record for barcode $barcode is incomplete"
                    else -> "${label.reason}, and there's no readable barcode in the photo"
                }
                FoodResolution.NeedsManualEntry(reason, barcode, label.partial)
            }
        }
    }

    fun sourceName(source: ProductSource): String = when (source) {
        ProductSource.TYPED -> "What you typed earlier"
        ProductSource.LABEL -> "An earlier reading of this label"
        ProductSource.OPEN_FOOD_FACTS -> "Open Food Facts"
    }

    private fun coreCount(n: Nutrients) = listOf(n.kcal, n.proteinG, n.carbsG, n.fatG).count { it != null }
}

/**
 * Values typed by the user from a pack (the manual-entry card). Checked, not trusted blindly:
 * impossible numbers are refused with the reason; an inconsistent set is kept with a warning.
 */
object ManualLabel {
    sealed interface Result {
        data class Ok(val label: NutritionLabel) : Result
        data class Rejected(val reason: String) : Result
    }

    fun build(per100: Nutrients, basis: LabelBasis, netQuantity: Double?, servingSize: Double?): Result {
        val kcal = per100.kcal ?: return Result.Rejected("Energy (kcal) is needed")
        if (kcal < 0 || kcal > 900) return Result.Rejected("Energy must be between 0 and 900 kcal per 100 ${unit(basis)}")
        listOf(per100.proteinG to "protein", per100.carbsG to "carbohydrate", per100.fatG to "fat", per100.sugarG to "sugar",
            per100.satFatG to "saturated fat", per100.fibreG to "fibre").forEach { (v, name) ->
            if (v != null && (v < 0 || v > 100)) return Result.Rejected("$name must be between 0 and 100 g per 100 ${unit(basis)}")
        }
        if (per100.sodiumMg != null && (per100.sodiumMg < 0 || per100.sodiumMg > 40_000)) return Result.Rejected("Sodium must be in mg (0–40,000 per 100 ${unit(basis)})")
        if (netQuantity != null && (netQuantity <= 0 || netQuantity > 10_000)) return Result.Rejected("Pack size must be between 1 and 10,000 ${unit(basis)}")
        if (servingSize != null && (servingSize <= 0 || servingSize > 5_000)) return Result.Rejected("Serving size must be between 1 and 5,000 ${unit(basis)}")
        val warnings = buildList {
            if (per100.atwaterMismatch() == true) add("Energy doesn't match protein, carbs and fat — check what was typed")
            val macros = (per100.proteinG ?: 0.0) + (per100.carbsG ?: 0.0) + (per100.fatG ?: 0.0)
            if (basis == LabelBasis.PER_100G && macros > 102) add("Protein, carbs and fat add up to more than 100 g per 100 g")
        }
        return Result.Ok(
            NutritionLabel(
                per100 = per100, basis = basis, perServing = servingSize?.let { per100.scaled(it / 100.0) },
                servingSize = servingSize, netQuantity = netQuantity, warnings = warnings,
            ),
        )
    }

    private fun unit(basis: LabelBasis) = if (basis == LabelBasis.PER_100ML) "ml" else "g"
}
