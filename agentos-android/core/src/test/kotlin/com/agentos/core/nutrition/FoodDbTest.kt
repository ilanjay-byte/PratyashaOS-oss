package com.agentos.core.nutrition

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Runs on the real app assets (tools/food_db/build_food_db.py output). */
class FoodDbTest {
    companion object {
        val db: FoodDb by lazy {
            val dir = listOf(File("../app/src/main/assets/food"), File("app/src/main/assets/food")).first { it.exists() }
            FoodDb.parse(File(dir, "foods.tsv").readText(), File(dir, "portions.tsv").readText(), File(dir, "aliases.tsv").readText())
        }
    }

    private fun near(expected: Double, actual: Double?, tol: Double) {
        assertNotNull(actual)
        assertTrue(kotlin.math.abs(expected - actual) <= tol, "expected $expected±$tol, got $actual")
    }

    private fun item(text: String): DraftItem = MealDrafter.draft(db, MealParser.parse(text)).items.single()

    @Test
    fun `database loads`() {
        assertTrue(db.foods.size > 5000)
        assertTrue(db.aliases.size > 150)
        // Every alias points at a food (also checked by the build script).
        db.aliases.values.forEach { assertNotNull(db.food(it), it) }
    }

    @Test
    fun `aliases, plurals and longest alias first`() {
        assertEquals("fndds:2707713", db.match("rotis")?.food?.id)
        assertEquals("fndds:2707713", db.match("chapathi")?.food?.id)
        assertEquals("fndds:2709129", db.match("masala dosa")?.food?.id)
        assertEquals("fndds:2708347", db.match("plain dosa")?.food?.id)
        assertEquals("fndds:2708346", db.match("idlies")?.food?.id)
        assertEquals("recipe:chaas", db.match("chaas")?.food?.id)
        assertEquals("fndds:2708380", db.match("oats")?.food?.id)
        assertEquals("recipe:chai", db.match("masala chai")?.food?.id)
        assertEquals("fndds:2707154", db.match("boiled eggs")?.food?.id)
    }

    @Test
    fun `fallback search needs every word`() {
        assertEquals("Orange, raw", db.match("oranges")?.food?.name) // alias, but also searchable
        assertTrue(db.match("pomegranate")!!.food.name.startsWith("Pomegranate"))
        assertNull(db.match("unobtainium stew"))
    }

    @Test
    fun `household measures with each food's own weights`() {
        near(80.0, item("2 rotis").grams, 0.01) // 2 × medium 40 g
        near(104.0, item("2 large rotis").grams, 0.01)
        near(150.0, item("a katori of dal").grams, 0.01) // 240 g cup × 150/240
        near(158.0, item("1 cup of rice").grams, 0.01)
        near(76.0, item("two idlis").grams, 0.01)
        near(254.2, item("a glass of milk").grams, 0.1) // 244 g cup × 250/240
        near(14.0, item("1 tablespoon ghee").grams, 0.01)
        near(200.0, item("200 g rice").grams, 0.01)
        near(122.5, item("half a cup of raita").grams, 0.01) // recipe portion "1 cup=245"
        assertNull(item("rice").grams) // no amount said: ask
        assertNull(item("2 dal").grams) // dal has no piece weight: ask, don't guess
    }

    @Test
    fun `whole meal`() {
        val d = MealDrafter.draft(db, MealParser.parse("I had 2 rotis, a katori of dal and rice for lunch"))
        assertEquals("lunch", d.mealType)
        assertEquals(listOf("fndds:2707713", "fndds:2707427", "fndds:2708408"), d.items.map { it.food?.id })
        assertEquals(false, d.complete)
        // 80 g roti (239 kcal) + 150 g dal (218 kcal)
        near(239.2 + 217.5, d.items.take(2).sumOf { it.nutrients!!.kcal!! }, 1.0)
    }

    @Test
    fun `recipes are internally consistent`() {
        db.foods.values.filter { it.source == "RECIPE" }.forEach { f ->
            assertEquals(false, f.per100.atwaterMismatch(0.2), "${f.name}: ${f.per100}")
            // Up to 600: sweets and deep-fried snacks (kaju katli 528, murukku 508) are that dense.
            assertTrue((f.per100.kcal ?: 0.0) in 15.0..600.0, "${f.name}: ${f.per100.kcal}")
        }
    }

    @Test
    fun `every alias names a word the classifier knows`() {
        db.aliases.keys.forEach { alias ->
            val ok = FoodDb.words(alias).any { w -> w in FoodVocabulary.WORDS || FoodVocabulary.WORDS.any { FoodDb.singular(it) == w } }
            assertTrue(ok, "alias \"$alias\" has no FoodVocabulary word, so \"I had $alias\" wouldn't route")
        }
    }

    @Test
    fun `everyday names`() {
        assertEquals("Roti", db.match("rotis")?.displayName)
        assertEquals("Masala dosa", db.match("masala dosa")?.displayName)
        assertEquals("Paneer", db.food("fndds:2705740")?.label)
        assertEquals("Rice, white, cooked", db.food("fndds:2708408")?.label)
        assertEquals("Chappatti or roti", db.food("fndds:2707713")?.label)
    }

    @Test
    fun `drinks say black or milk`() {
        // Real F34 snack photo: the model's plain "coffee" would have logged milky filter coffee for black coffee.
        val black = "fndds:2710375"
        val filter = "recipe:filter_coffee"
        assertEquals(black, db.match("black coffee")?.food?.id)
        assertEquals(black, db.match("coffee without milk")?.food?.id)
        assertEquals(filter, db.match("milk coffee")?.food?.id)
        assertEquals(filter, db.match("coffee with milk")?.food?.id)
        assertEquals("fndds:2710488", db.match("black tea")?.food?.id)
        assertEquals("fndds:2710488", db.match("tea without milk")?.food?.id)
        assertEquals("recipe:chai", db.match("milk tea")?.food?.id)
        assertEquals("recipe:chai", db.match("tea with milk")?.food?.id)
        assertEquals("fndds:2710490", db.match("green tea")?.food?.id)
        // Black coffee is ~1–2 kcal per 100 g; filter coffee with milk and sugar ~58.
        assertTrue(db.food(black)!!.per100.kcal!! < 5)
    }

    @Test
    fun `spoken drink with milk stays one item`() {
        val d = MealDrafter.draft(db, MealParser.parse("I had a cup of coffee with milk and a boiled egg"))
        assertEquals(listOf("recipe:filter_coffee", "fndds:2707154"), d.items.map { it.food?.id })
        val b = MealDrafter.draft(db, MealParser.parse("I had black coffee without sugar and honey"))
        assertEquals("fndds:2710375", b.items.first().food?.id)
        assertEquals(listOf("black coffee without sugar", "honey"), b.items.map { it.said })
    }

    @Test
    fun `plain coffee or tea asks black or with milk`() {
        val d = MealDrafter.draft(db, MealParser.parse("I had a cup of coffee and a boiled egg"))
        val coffee = d.items.first()
        assertNull(coffee.food)
        assertEquals(listOf("Black coffee", "Coffee with milk"), coffee.options.map { it.label })
        assertTrue(coffee.options.all { it.grams != null }) // "a cup" converts for both kinds
        assertEquals(false, d.complete)
        // No amount: each kind still offered, amount asked after.
        val tea = MealDrafter.draft(db, MealParser.parse("I had tea")).items.single()
        assertEquals(listOf("fndds:2710488", "recipe:chai"), tea.options.map { it.food.id })
        assertNull(tea.options.first().grams)
        // Specific words match directly.
        assertEquals("recipe:chai", MealDrafter.draft(db, MealParser.parse("I had chai")).items.single().food?.id)
        assertEquals("fndds:2710375", MealDrafter.draft(db, MealParser.parse("I had a black coffee")).items.single().food?.id)
        assertTrue(MealDrafter.draft(db, MealParser.parse("I had filter coffee")).items.single().options.isEmpty())
    }

    @Test
    fun `foods from the real plate photos`() {
        // 2026-12-03: the F34 meal photos showed these missing from the database.
        for ((said, id) in listOf("kaju katli" to "recipe:kaju_katli", "2 theplas" to "recipe:thepla", "a katori of kadhi" to "recipe:kadhi",
            "murukku" to "recipe:murukku", "lobia curry" to "recipe:lobia_curry", "a glass of ragi malt" to "recipe:ragi_malt",
            "red rice" to "fndds:2708414", "2 bondas" to "recipe:bonda", "mor kuzhambu" to "recipe:kadhi")) {
            assertEquals(id, item(said).food?.id, said)
        }
        near(80.0, item("2 theplas").grams, 0.01)
        near(36.0, item("3 pieces of kaju katli").grams, 0.01)
        near(250.0, item("a glass of ragi malt").grams, 0.01)
        near(80.0, item("2 bondas").grams, 0.01) // a pakora piece (12 g) gave 24 g on the real photo
    }
}

