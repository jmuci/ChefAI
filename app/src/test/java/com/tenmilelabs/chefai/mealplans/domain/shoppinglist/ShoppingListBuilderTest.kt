package com.tenmilelabs.chefai.mealplans.domain.shoppinglist

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.tenmilelabs.chefai.core.domain.units.IngredientUnits
import com.tenmilelabs.chefai.core.domain.units.MeasurementSystem
import com.tenmilelabs.chefai.recipes.domain.scaling.RecipeScaling
import org.junit.Test
import java.util.UUID

class ShoppingListBuilderTest {

    private fun ingredient(
        recipeId: UUID,
        recipeServings: Int,
        name: String,
        quantity: Double,
        unit: String = "",
    ) = PlannedIngredient(recipeId, recipeServings, name, quantity, unit)

    private fun ShoppingList.allItems() = sections.flatMap { it.items }

    // --- Edits: removals and renames ---

    @Test
    fun `a removed key is dropped and counts toward neither total nor progress`() {
        val recipeId = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeId, 0, "onion", 1.0, "cup"),
            ingredient(recipeId, 0, "garlic", 2.0, "cloves"),
        )

        val list = ShoppingListBuilder.build(
            ingredients, mapOf(recipeId to 1), 0, checkedKeys = setOf("onion", "garlic"),
            removedKeys = setOf("onion"),
        )

        assertThat(list.allItems().map { it.key }).containsExactly("garlic")
        assertThat(list.totalCount).isEqualTo(1)
        assertThat(list.checkedCount).isEqualTo(1)
    }

    @Test
    fun `a rename changes only the shown name — key, section, quantity and tick are untouched`() {
        val recipeId = UUID.randomUUID()
        val ingredients = listOf(ingredient(recipeId, 0, "onion", 2.0, ""))
        val original = ShoppingListBuilder.build(ingredients, mapOf(recipeId to 1), 0, emptySet())
            .allItems().single()

        val renamed = ShoppingListBuilder.build(
            ingredients, mapOf(recipeId to 1), 0, checkedKeys = setOf("onion"),
            displayNameOverrides = mapOf("onion" to "Zzz red onions"),
        ).allItems().single()

        assertThat(renamed.displayName).isEqualTo("Zzz red onions")
        assertThat(renamed.key).isEqualTo("onion")
        assertThat(renamed.section).isEqualTo(original.section)
        assertThat(renamed.quantityLabel).isEqualTo(original.quantityLabel)
        assertThat(renamed.isChecked).isTrue()
    }

    @Test
    fun `an override for a key no longer on the list is ignored`() {
        val recipeId = UUID.randomUUID()
        val list = ShoppingListBuilder.build(
            listOf(ingredient(recipeId, 0, "onion", 1.0, "")), mapOf(recipeId to 1), 0, emptySet(),
            displayNameOverrides = mapOf("ghost" to "Boo"), removedKeys = setOf("phantom"),
        )

        assertThat(list.allItems().map { it.key }).containsExactly("onion")
    }

    // --- Measurement system ---

    @Test
    fun `converting before grouping merges what would otherwise be two lines`() {
        // The recipes measure the same ingredient differently, which is the whole reason a mixed
        // library needs this: as written they produce "1 cup + 125 g", which is not a shopping
        // instruction anyone can act on.
        val american = UUID.randomUUID()
        val european = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(american, 0, "all-purpose flour", 1.0, "cup"),
            ingredient(european, 0, "all-purpose flour", 125.0, "g"),
        )
        val slots = mapOf(american to 1, european to 1)

        val asWritten = ShoppingListBuilder.build(ingredients, slots, 0, emptySet())
        val metric = ShoppingListBuilder.build(
            ingredients, slots, 0, emptySet(), MeasurementSystem.METRIC,
        )

        assertThat(asWritten.allItems().single().quantityLabel).isEqualTo("1 cup + 125 g")
        assertThat(metric.allItems().single().quantityLabel).isEqualTo("245 g")
    }

    @Test
    fun `the placeholder unit is shown as a bare count and merges with a unitless row`() {
        // Catalog and scraped recipes write the literal "unit" for a line with no unit; it must
        // not reach the screen ("2 unit") nor keep "2 unit + 1" apart from "3".
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 0, "eggs", 2.0, "unit"),
            ingredient(recipeB, 0, "eggs", 1.0, ""),
        )

        val list = ShoppingListBuilder.build(
            ingredients, mapOf(recipeA to 1, recipeB to 1), 0, emptySet(),
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("3")
    }

    @Test
    fun `two spellings of the same unit add up instead of sitting side by side`() {
        // Scraped rows say whatever their page said. "300 g + 200 gram" is not a shopping
        // instruction, and it happens without any conversion being involved at all.
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 0, "flour", 300.0, "g"),
            ingredient(recipeB, 0, "flour", 200.0, "gram"),
        )

        val list = ShoppingListBuilder.build(
            ingredients, mapOf(recipeA to 1, recipeB to 1), 0, emptySet(),
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("500 g")
    }

    @Test
    fun `different units of the same dimension and system merge into one amount`() {
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 0, "potatoes", 500.0, "g"),
            ingredient(recipeB, 0, "potatoes", 1.0, "kg"),
        )

        val list = ShoppingListBuilder.build(
            ingredients, mapOf(recipeA to 1, recipeB to 1), 0, emptySet(), MeasurementSystem.METRIC,
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("1.5 kg")
    }

    @Test
    fun `a unit with no canonical form keeps its own wording`() {
        val recipeId = UUID.randomUUID()
        val ingredients = listOf(ingredient(recipeId, 0, "garlic", 3.0, "cloves"))

        val list = ShoppingListBuilder.build(ingredients, mapOf(recipeId to 1), 0, emptySet())

        assertThat(list.allItems().single().quantityLabel).isEqualTo("3 cloves")
    }

    @Test
    fun `garlic written three ways adds up to one line`() {
        // Issue #280: "1 clove + 0.5 clove peeled crushed + 3 cloves". The singular, the plural and
        // the unit that carries a preparation note are all the same garlic.
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val recipeC = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 0, "Garlic", 1.0, "clove"),
            ingredient(recipeB, 0, "garlic", 0.5, "clove peeled crushed"),
            ingredient(recipeC, 0, "garlic", 3.0, "cloves"),
        )

        val list = ShoppingListBuilder.build(
            ingredients, mapOf(recipeA to 1, recipeB to 1, recipeC to 1), 0, emptySet(),
        )

        // 4.5 cloves, rounded up: half a clove can't be bought on its own.
        assertThat(list.allItems().single().quantityLabel).isEqualTo("5 cloves")
    }

    @Test
    fun `a counting unit is singular when the total is one or less`() {
        val recipeId = UUID.randomUUID()
        val ingredients = listOf(ingredient(recipeId, 0, "garlic", 1.0, "cloves"))

        val list = ShoppingListBuilder.build(ingredients, mapOf(recipeId to 1), 0, emptySet())

        assertThat(list.allItems().single().quantityLabel).isEqualTo("1 clove")
    }

    @Test
    fun `spanish counting units merge and stay spanish`() {
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 0, "ajo", 1.0, "diente"),
            ingredient(recipeB, 0, "ajo", 2.0, "dientes"),
        )

        val list = ShoppingListBuilder.build(
            ingredients, mapOf(recipeA to 1, recipeB to 1), 0, emptySet(),
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("3 dientes")
    }

    @Test
    fun `a trailing preparation note on the name does not split the item`() {
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 0, "garlic", 2.0, "cloves"),
            ingredient(recipeB, 0, "garlic, peeled and crushed", 1.0, "clove"),
        )

        val list = ShoppingListBuilder.build(
            ingredients, mapOf(recipeA to 1, recipeB to 1), 0, emptySet(),
        )

        val item = list.allItems().single()
        assertThat(item.displayName).isEqualTo("garlic")
        assertThat(item.key).isEqualTo("garlic")
        assertThat(item.quantityLabel).isEqualTo("3 cloves")
    }

    @Test
    fun `a total resting on an assumed density is flagged as approximate`() {
        val recipeId = UUID.randomUUID()
        val flour = listOf(ingredient(recipeId, 0, "all-purpose flour", 1.0, "cup"))
        val stock = listOf(ingredient(recipeId, 0, "chicken stock", 1.0, "cup"))
        val slots = mapOf(recipeId to 1)

        val flourList = ShoppingListBuilder.build(flour, slots, 0, emptySet(), MeasurementSystem.METRIC)
        val stockList = ShoppingListBuilder.build(stock, slots, 0, emptySet(), MeasurementSystem.METRIC)

        // A weight guessed from a density is an estimate; a volume-to-volume conversion is exact.
        assertThat(flourList.allItems().single().isApproximate).isTrue()
        assertThat(stockList.allItems().single().isApproximate).isFalse()
    }

    @Test
    fun `an ingredient counted rather than measured is never converted`() {
        val recipeId = UUID.randomUUID()
        val ingredients = listOf(ingredient(recipeId, 0, "garlic", 3.0, "cloves"))

        val list = ShoppingListBuilder.build(
            ingredients, mapOf(recipeId to 1), 0, emptySet(), MeasurementSystem.METRIC,
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("3 cloves")
    }

    // --- Aggregation ---

    @Test
    fun `two recipes needing the same ingredient sum into one item`() {
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 2, "Onion", 1.0, "cup"),
            ingredient(recipeB, 4, "onion", 2.0, "cup"),
        )

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(recipeA to 1, recipeB to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        val item = list.allItems().single()
        assertThat(item.quantityLabel).isEqualTo("3 cup")
    }

    @Test
    fun `differently-cased spellings collapse into the most frequent one`() {
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val recipeC = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 0, "olive oil", 1.0, "tbsp"),
            ingredient(recipeB, 0, "olive oil", 1.0, "tbsp"),
            ingredient(recipeC, 0, "Olive Oil", 1.0, "tbsp"),
        )

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(recipeA to 1, recipeB to 1, recipeC to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        val item = list.allItems().single()
        assertThat(item.displayName).isEqualTo("olive oil")
        assertThat(item.key).isEqualTo("olive oil")
    }

    @Test
    fun `a recipe filling two slots doubles its quantities`() {
        val recipe = UUID.randomUUID()
        val list = ShoppingListBuilder.build(
            ingredients = listOf(ingredient(recipe, 2, "Salt", 1.0)),
            slotCountByRecipe = mapOf(recipe to 2),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("2")
    }

    @Test
    fun `planned servings scale a recipe's own servings`() {
        val scaledRecipe = UUID.randomUUID()
        val yieldlessRecipe = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(scaledRecipe, 2, "Flour", 1.0, "cup"),
            ingredient(yieldlessRecipe, 0, "Sugar", 5.0, "g"),
        )

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(scaledRecipe to 1, yieldlessRecipe to 1),
            plannedServings = 4,
            checkedKeys = emptySet(),
        )

        val byName = list.allItems().associateBy { it.displayName }
        assertThat(byName.getValue("Flour").quantityLabel).isEqualTo("2 cup")
        // No published yield, so DEFAULT_SERVINGS is assumed — and the plan wants exactly that many.
        assertThat(byName.getValue("Sugar").quantityLabel).isEqualTo("5 g")
    }

    @Test
    fun `a recipe with no published yield is scaled from the assumed default, not left alone`() {
        val recipe = UUID.randomUUID()

        val list = ShoppingListBuilder.build(
            ingredients = listOf(ingredient(recipe, 0, "Sugar", 5.0, "g")),
            slotCountByRecipe = mapOf(recipe to 1),
            plannedServings = RecipeScaling.DEFAULT_SERVINGS / 2,
            checkedKeys = emptySet(),
        )

        // The details screen presents this recipe as DEFAULT_SERVINGS portions and halves its
        // quantities at half that; the list has to buy the same amount or the two disagree.
        assertThat(list.allItems().single().quantityLabel).isEqualTo("2.5 g")
    }

    @Test
    fun `mixed units render side by side ordered by unit`() {
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 0, "Broth", 2.0, "tbsp"),
            ingredient(recipeB, 0, "Broth", 100.0, "ml"),
        )

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(recipeA to 1, recipeB to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("100 ml + 2 tbsp")
    }

    @Test
    fun `an item whose only quantities are zero has no quantity label`() {
        val recipe = UUID.randomUUID()
        val list = ShoppingListBuilder.build(
            ingredients = listOf(ingredient(recipe, 0, "Water", 0.0, "cup")),
            slotCountByRecipe = mapOf(recipe to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        assertThat(list.allItems().single().quantityLabel).isNull()
    }

    @Test
    fun `blank display names are dropped`() {
        val recipe = UUID.randomUUID()
        val list = ShoppingListBuilder.build(
            ingredients = listOf(ingredient(recipe, 0, "   ", 1.0, "cup")),
            slotCountByRecipe = mapOf(recipe to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        assertThat(list.isEmpty).isTrue()
    }

    // --- Grouping and ordering ---

    @Test
    fun `sections come back in declaration order with empty sections dropped`() {
        val recipe = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipe, 0, "Chicken breast", 1.0),
            ingredient(recipe, 0, "Milk", 1.0),
            ingredient(recipe, 0, "Salt", 1.0),
        )

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(recipe to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        assertThat(list.sections.map { it.section }).containsExactly(
            GrocerySection.MEAT_AND_SEAFOOD,
            GrocerySection.DAIRY_AND_EGGS,
            GrocerySection.SPICES_AND_BAKING,
        ).inOrder()
    }

    @Test
    fun `items within a section are alphabetical, case-insensitively`() {
        val recipe = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipe, 0, "banana", 1.0),
            ingredient(recipe, 0, "Apple", 1.0),
            ingredient(recipe, 0, "cherry", 1.0),
        )

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(recipe to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        val produce = list.sections.single { it.section == GrocerySection.PRODUCE }
        assertThat(produce.items.map { it.displayName }).containsExactly("Apple", "banana", "cherry").inOrder()
    }

    @Test
    fun `a ticked item keeps its alphabetical position`() {
        val recipe = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipe, 0, "banana", 1.0),
            ingredient(recipe, 0, "Apple", 1.0),
            ingredient(recipe, 0, "cherry", 1.0),
        )

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(recipe to 1),
            plannedServings = 0,
            checkedKeys = setOf("banana"),
        )

        val produce = list.sections.single { it.section == GrocerySection.PRODUCE }
        assertThat(produce.items.map { it.displayName }).containsExactly("Apple", "banana", "cherry").inOrder()
        assertThat(produce.items.single { it.displayName == "banana" }.isChecked).isTrue()
        assertThat(produce.items.filter { it.displayName != "banana" }.all { !it.isChecked }).isTrue()
    }

    // --- checkedBy ---

    @Test
    fun `a ticked item resolves checkedBy from the checker map`() {
        val recipe = UUID.randomUUID()
        val ingredients = listOf(ingredient(recipe, 0, "onion", 1.0))

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(recipe to 1),
            plannedServings = 0,
            checkedKeys = setOf("onion"),
            checkedBy = mapOf("onion" to CheckedBy.Member("Alex")),
        )

        assertThat(list.allItems().single().checkedBy).isEqualTo(CheckedBy.Member("Alex"))
    }

    @Test
    fun `an unticked item never shows a checker even if the map has a stale entry for its key`() {
        val recipe = UUID.randomUUID()
        val ingredients = listOf(ingredient(recipe, 0, "onion", 1.0))

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(recipe to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
            checkedBy = mapOf("onion" to CheckedBy.Member("Alex")),
        )

        assertThat(list.allItems().single().checkedBy).isNull()
    }

    @Test
    fun `a ticked item with no known checker has a null checkedBy`() {
        val recipe = UUID.randomUUID()
        val ingredients = listOf(ingredient(recipe, 0, "onion", 1.0))

        val list = ShoppingListBuilder.build(
            ingredients = ingredients,
            slotCountByRecipe = mapOf(recipe to 1),
            plannedServings = 0,
            checkedKeys = setOf("onion"),
        )

        assertThat(list.allItems().single().checkedBy).isNull()
    }

    // --- Amounts that aren't amounts (no stated quantity, "to taste", descriptors) ---

    /** The production shape: recipes serving 6, planned for 2, each filling one slot. */
    private fun buildForTwo(vararg rows: Pair<UUID, Triple<String, Double, String>>): ShoppingList =
        ShoppingListBuilder.build(
            ingredients = rows.map { (recipe, row) -> ingredient(recipe, 6, row.first, row.second, row.third) },
            slotCountByRecipe = rows.associate { (recipe, _) -> recipe to 1 },
            plannedServings = 2,
            checkedKeys = emptySet(),
        )

    @Test
    fun `an ingredient imported with no amount is listed without one and never scaled`() {
        // Given a line the importer found no amount in, from a recipe scaled 6 -> 2
        val recipe = UUID.randomUUID()

        // When
        val list = buildForTwo(
            recipe to Triple("Sal y pimienta negra recién molida (al gusto)", IngredientUnits.NO_AMOUNT, "unit"),
        )

        // Then it is on the list, with no "0.33" invented for it
        val item = list.allItems().single()
        assertThat(item.displayName).isEqualTo("Sal y pimienta negra recién molida")
        assertThat(item.quantityLabel).isNull()
    }

    @Test
    fun `a to-taste amount is not summed with a measured one`() {
        // Given "0.5 To taste + 0.5 tsp": one recipe salts to taste, another measures it
        val toTaste = UUID.randomUUID()
        val measured = UUID.randomUUID()
        val list = ShoppingListBuilder.build(
            ingredients = listOf(
                ingredient(toTaste, 4, "salt", 1.0, "To taste"),
                ingredient(measured, 4, "salt", 1.0, "tsp"),
            ),
            slotCountByRecipe = mapOf(toTaste to 1, measured to 1),
            plannedServings = 2,
            checkedKeys = emptySet(),
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("½ tsp")
    }

    @Test
    fun `phrases standing in for an amount give no quantity at all`() {
        val recipe = UUID.randomUUID()
        val list = buildForTwo(
            recipe to Triple("parsley", 1.0, "to serve"),
            recipe to Triple("cheese", 1.0, "Sprinkling"),
            recipe to Triple("gin", 1.0, "part"),
        )

        assertThat(list.allItems().map { it.quantityLabel }).containsExactly(null, null, null)
    }

    @Test
    fun `a preparation note or size in the unit column is a count of the ingredient`() {
        // Given "1 sliced", "1 finely chopped", "1 large" and "1 whole" — descriptors stored as units
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val recipeC = UUID.randomUUID()

        // When
        val list = ShoppingListBuilder.build(
            ingredients = listOf(
                ingredient(recipeA, 0, "onion", 1.0, "sliced"),
                ingredient(recipeB, 0, "onion", 1.0, "finely chopped"),
                ingredient(recipeC, 0, "onion", 1.0, "large"),
                ingredient(recipeC, 0, "lemon", 1.0, "whole"),
            ),
            slotCountByRecipe = mapOf(recipeA to 1, recipeB to 1, recipeC to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        // Then
        val byName = list.allItems().associateBy { it.displayName }
        assertThat(byName.getValue("onion").quantityLabel).isEqualTo("3")
        assertThat(byName.getValue("lemon").quantityLabel).isEqualTo("1")
    }

    @Test
    fun `a real unit carrying a note merges with the same unit written plainly`() {
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val recipeC = UUID.randomUUID()
        val list = ShoppingListBuilder.build(
            ingredients = listOf(
                ingredient(recipeA, 0, "parsley", 1.0, "tbs chopped"),
                ingredient(recipeB, 0, "parsley", 1.0, "tablespoon"),
                ingredient(recipeC, 0, "parsley", 1.0, "tbls"),
            ),
            slotCountByRecipe = mapOf(recipeA to 1, recipeB to 1, recipeC to 1),
            plannedServings = 0,
            checkedKeys = emptySet(),
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("3 tbsp")
    }

    // --- Rounding to what a shop sells ---

    @Test
    fun `scaled totals are rounded for shopping rather than shown as raw decimals`() {
        // Given recipes for 6 scaled to 2: every amount becomes a third
        val recipe = UUID.randomUUID()

        // When
        val list = buildForTwo(
            recipe to Triple("rice", 400.0, "g"),
            recipe to Triple("garlic", 1.0, "clove"),
            recipe to Triple("onion", 1.0, ""),
            recipe to Triple("milk", 0.375, "cup"),
            recipe to Triple("butter", 1.5, "tbsp"),
        )

        // Then
        val byName = list.allItems().associate { it.displayName to it.quantityLabel }
        assertThat(byName).containsExactly(
            "rice", "135 g",
            "garlic", "1 clove",
            "onion", "1",
            "milk", "⅛ cup",
            "butter", "½ tbsp",
        )
    }

    @Test
    fun `rounding happens after conversion so metric and imperial both read cleanly`() {
        val recipe = UUID.randomUUID()
        val slots = mapOf(recipe to 1)

        val metric = ShoppingListBuilder.build(
            listOf(ingredient(recipe, 6, "chicken stock", 1.0, "cup")), slots, 2, emptySet(), MeasurementSystem.METRIC,
        )
        val imperial = ShoppingListBuilder.build(
            listOf(ingredient(recipe, 6, "chicken stock", 250.0, "ml")), slots, 2, emptySet(), MeasurementSystem.IMPERIAL,
        )

        // ⅓ cup is 78.9 ml; 250 ml ÷ 3 is 83.3 ml, which is about ⅓ cup
        assertThat(metric.allItems().single().quantityLabel).isEqualTo("80 ml")
        assertThat(imperial.allItems().single().quantityLabel).isEqualTo("⅓ cup")
    }

    // --- Synonyms, notes and cross-kind totals (production run, Oct 2026) ---

    private fun buildUnscaled(
        vararg rows: Triple<String, Double, String>,
        system: MeasurementSystem = MeasurementSystem.AS_WRITTEN,
    ): ShoppingList {
        val recipes = rows.map { UUID.randomUUID() }
        return ShoppingListBuilder.build(
            ingredients = rows.mapIndexed { index, (name, quantity, unit) -> ingredient(recipes[index], 0, name, quantity, unit) },
            slotCountByRecipe = recipes.associateWith { 1 },
            plannedServings = 0,
            checkedKeys = emptySet(),
            measurementSystem = system,
        )
    }

    @Test
    fun `aubergine and egg plants are one produce line`() {
        // Given the British and the US name from two recipes
        // When
        val list = buildUnscaled(Triple("Aubergine", 1.0, ""), Triple("Egg Plants", 225.0, "g"))

        // Then one line, filed under produce rather than dairy & eggs, shown under a name a recipe used
        val item = list.allItems().single()
        assertThat(item.key).isEqualTo("eggplant")
        assertThat(item.displayName).isEqualTo("Aubergine")
        assertThat(item.section).isEqualTo(GrocerySection.PRODUCE)
        assertThat(item.quantityLabel).isEqualTo("225 g + 1 whole")
    }

    @Test
    fun `olive oil and extra virgin olive oil are one line`() {
        val list = buildUnscaled(
            Triple("Olive Oil", 2.0, "tbsp"),
            Triple("Extra Virgin Olive Oil", 1.0, "tbsp"),
            Triple("olive oil", 1.0, "tbsp"),
        )

        val item = list.allItems().single()
        assertThat(item.key).isEqualTo("olive oil")
        assertThat(item.quantityLabel).isEqualTo("4 tbsp")
    }

    @Test
    fun `the synonym table folds each regional pair onto one line`() {
        val pairs = listOf(
            "courgette" to "zucchini",
            "fresh coriander" to "fresh cilantro",
            "rocket" to "arugula",
            "spring onions" to "scallions",
            "green onion" to "spring onion",
        )
        for ((a, b) in pairs) {
            val list = buildUnscaled(Triple(a, 1.0, ""), Triple(b, 2.0, ""))
            assertWithMessage("$a / $b").that(list.allItems()).hasSize(1)
            assertWithMessage("$a / $b").that(list.allItems().single().quantityLabel).isEqualTo("3")
        }
    }

    @Test
    fun `a name without a synonym keeps the key it always had, so existing ticks survive`() {
        assertThat(ShoppingListBuilder.nameKey("Eggs")).isEqualTo("eggs")
        assertThat(ShoppingListBuilder.nameKey("Cherry  Tomatoes")).isEqualTo("cherry tomatoes")
        assertThat(ShoppingListBuilder.nameKey("Jamón serrano")).isEqualTo("jamón serrano")
    }

    @Test
    fun `parenthetical notes are dropped from the name and do not split the item`() {
        // Given the imported Spanish recipe's lines, and the same ingredient written plainly
        val list = buildUnscaled(
            Triple("Aceite de oliva virgen extra (para freír las patatas)", 100.0, "ml"),
            Triple("setas Boletus frescos (si no tenemos frescos, pues se puede usar un bote de desecados)", 300.0, "g"),
            Triple("Sal y pimienta negra recién molida (al gusto)", IngredientUnits.NO_AMOUNT, "unit"),
            Triple("Perejil fresco (una ramita)", 1.0, "ramita"),
            Triple("perejil fresco", 1.0, "ramita"),
            Triple("aceite de oliva", 50.0, "ml"),
        )

        // Then
        val byName = list.allItems().associateBy { it.displayName }
        assertThat(byName.keys).containsExactly(
            "Aceite de oliva virgen extra",
            "setas Boletus frescos",
            "Sal y pimienta negra recién molida",
            "Perejil fresco",
        )
        assertThat(byName.getValue("Aceite de oliva virgen extra").quantityLabel).isEqualTo("150 ml")
        assertThat(byName.getValue("Perejil fresco").quantityLabel).isEqualTo("2 ramitas")
    }

    @Test
    fun `a trailing serving note after a comma does not split the item`() {
        val list = buildUnscaled(Triple("salt, to taste", 1.0, "tsp"), Triple("salt", 1.0, "tsp"))

        val item = list.allItems().single()
        assertThat(item.displayName).isEqualTo("salt")
        assertThat(item.quantityLabel).isEqualTo("2 tsp")
    }

    @Test
    fun `the Spanish recipe's staples are filed by section, not under other`() {
        val list = buildUnscaled(
            Triple("huevos M", 6.0, "unit"),
            Triple("cebolla pequeña", 1.0, "unit"),
            Triple("ajo", 1.0, "diente"),
            Triple("patatas especiales para freír", 1.0, "kg"),
            Triple("Perejil fresco (una ramita)", 1.0, "ramita"),
            Triple("Aceite de oliva virgen extra (para freír las patatas)", 100.0, "ml"),
            Triple("Sal y pimienta negra recién molida (al gusto)", IngredientUnits.NO_AMOUNT, "unit"),
        )

        assertThat(list.sections.map { it.section }).doesNotContain(GrocerySection.OTHER)
        val huevos = list.allItems().single { it.displayName == "huevos M" }
        assertThat(huevos.section).isEqualTo(GrocerySection.DAIRY_AND_EGGS)
        // The placeholder "unit" never reaches the label
        assertThat(huevos.quantityLabel).isEqualTo("6")
    }

    @Test
    fun `a bare count beside a volume says it is a count`() {
        // Given "½ cup" of cherry tomatoes in one recipe and "6" in another
        val asWritten = buildUnscaled(Triple("Cherry Tomatoes", 0.5, "cup"), Triple("Cherry Tomatoes", 6.0, ""))
        val metric = buildUnscaled(
            Triple("Cherry Tomatoes", 0.5, "cup"), Triple("Cherry Tomatoes", 6.0, ""),
            system = MeasurementSystem.METRIC,
        )

        // Then the two can't merge, but the count no longer reads as a stray number
        assertThat(asWritten.allItems().single().quantityLabel).isEqualTo("½ cup + 6 whole")
        assertThat(metric.allItems().single().quantityLabel).isEqualTo("120 ml + 6 whole")
    }

    @Test
    fun `a can and a weight stay separate parts`() {
        // There is no sound conversion between a can and grams — the density table doesn't cover it
        val list = buildUnscaled(
            Triple("Chopped Tomatoes", 0.5, "can"), Triple("Chopped Tomatoes", 133.33, "g"),
            system = MeasurementSystem.METRIC,
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("1 can + 135 g")
    }

    @Test
    fun `in metric a volume and a weight of a known-density ingredient merge into an approximate weight`() {
        // Given 50 ml stays ml (already metric) while 2 tbsp is weighed by the oil density (≈27 g)
        val rows = arrayOf(Triple("olive oil", 50.0, "ml"), Triple("olive oil", 2.0, "tbsp"))

        // When
        val metric = buildUnscaled(*rows, system = MeasurementSystem.METRIC)
        val asWritten = buildUnscaled(*rows)

        // Then metric reads one total, marked approximate; as written keeps the recipes' own units
        val item = metric.allItems().single()
        assertThat(item.quantityLabel).isEqualTo("73 g")
        assertThat(item.isApproximate).isTrue()
        assertThat(asWritten.allItems().single().quantityLabel).isEqualTo("50 ml + 2 tbsp")
    }

    @Test
    fun `a volume and a weight with no known density stay separate in metric`() {
        val list = buildUnscaled(
            Triple("chicken stock", 50.0, "ml"), Triple("chicken stock", 100.0, "g"),
            system = MeasurementSystem.METRIC,
        )

        assertThat(list.allItems().single().quantityLabel).isEqualTo("100 g + 50 ml")
    }

    @Test
    fun `huge stored quantities build a list instead of crashing — issue 335`() {
        // Given rows carrying 1e307, scaled and summed alongside ordinary ones
        val recipeA = UUID.randomUUID()
        val recipeB = UUID.randomUUID()
        val ingredients = listOf(
            ingredient(recipeA, 2, "flour", 1e307, "g"),
            ingredient(recipeB, 4, "flour", 200.0, "g"),
            ingredient(recipeA, 2, "milk", 1e307, "cup"),
            ingredient(recipeA, 2, "eggs", 1e307, ""),
            ingredient(recipeB, 4, "sugar", Double.MAX_VALUE, "tbsp"),
        )

        MeasurementSystem.entries.forEach { system ->
            // When built for six servings (scaling multiplies the huge values further)
            val list = ShoppingListBuilder.build(
                ingredients, mapOf(recipeA to 2, recipeB to 1), 6, emptySet(), system,
            )

            // Then every row still has a label
            assertWithMessage("system $system").that(list.allItems()).hasSize(4)
        }
    }

    // --- Custom items ---

    private fun custom(name: String, isChecked: Boolean = false, addedByName: String? = "Jose Mucientes") =
        CustomShoppingItem(
            id = UUID.randomUUID(),
            mealPlanId = UUID.randomUUID(),
            name = name,
            isChecked = isChecked,
            addedByUserId = null,
            addedByName = addedByName,
        )

    @Test
    fun `a custom item lands in the section its name classifies to`() {
        val list = ShoppingListBuilder.build(
            ingredients = emptyList(), slotCountByRecipe = emptyMap(), plannedServings = 0,
            checkedKeys = emptySet(), customItems = listOf(custom("Milk"), custom("Paper towels")),
        )

        val bySection = list.sections.associate { it.section to it.items.map { item -> item.displayName } }
        assertThat(bySection[GrocerySection.DAIRY_AND_EGGS]).containsExactly("Milk")
        assertThat(bySection[GrocerySection.OTHER]).containsExactly("Paper towels")
    }

    @Test
    fun `a custom item carries who added it and is flagged custom`() {
        val item = custom("Lemons", addedByName = "Ana Muci")

        val built = ShoppingListBuilder.build(
            emptyList(), emptyMap(), 0, emptySet(), customItems = listOf(item),
        ).allItems().single()

        assertThat(built.isCustom).isTrue()
        assertThat(built.customItemId).isEqualTo(item.id)
        assertThat(built.addedByName).isEqualTo("Ana Muci")
        assertThat(built.quantityLabel).isNull()
    }

    @Test
    fun `a custom item is never merged with a recipe line of the same name`() {
        val recipe = UUID.randomUUID()
        val list = ShoppingListBuilder.build(
            ingredients = listOf(ingredient(recipe, 0, "Milk", 1.0, "cup")),
            slotCountByRecipe = mapOf(recipe to 1), plannedServings = 0, checkedKeys = emptySet(),
            customItems = listOf(custom("Milk")),
        )

        val items = list.allItems()
        assertThat(items).hasSize(2)
        assertThat(items.count { it.isCustom }).isEqualTo(1)
    }

    @Test
    fun `custom items count toward progress`() {
        val list = ShoppingListBuilder.build(
            emptyList(), emptyMap(), 0, emptySet(),
            customItems = listOf(custom("Milk", isChecked = true), custom("Eggs")),
        )

        assertThat(list.totalCount).isEqualTo(2)
        assertThat(list.checkedCount).isEqualTo(1)
    }

    @Test
    fun `a blank custom item is dropped`() {
        val list = ShoppingListBuilder.build(
            emptyList(), emptyMap(), 0, emptySet(), customItems = listOf(custom("  ")),
        )

        assertThat(list.isEmpty).isTrue()
    }
}
