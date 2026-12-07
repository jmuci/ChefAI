package com.tenmilelabs.chefai.mealplans.ui.shoppinglist

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.tenmilelabs.chefai.auth.domain.SessionManager
import com.tenmilelabs.chefai.core.data.repository.FakeUserPreferencesRepository
import com.tenmilelabs.chefai.core.testutil.createTestSessionManager
import com.tenmilelabs.chefai.core.domain.model.HouseholdRole
import com.tenmilelabs.chefai.core.ui.navigation.AppDestinationArgs
import com.tenmilelabs.chefai.core.util.MainCoroutineRule
import com.tenmilelabs.chefai.household.domain.model.Household
import com.tenmilelabs.chefai.household.domain.model.HouseholdMember
import com.tenmilelabs.chefai.household.domain.repository.FakeHouseholdRepository
import com.tenmilelabs.chefai.mealplans.data.repository.FakeMealPlanRepository
import com.tenmilelabs.chefai.mealplans.data.repository.FakeShoppingListRepository
import com.tenmilelabs.chefai.mealplans.domain.model.DietaryRestriction
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlan
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlanDay
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlanPreferences
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlanStatus
import com.tenmilelabs.chefai.mealplans.domain.model.MealType
import com.tenmilelabs.chefai.mealplans.domain.model.RecipeSource
import com.tenmilelabs.chefai.mealplans.domain.model.VarietyPreference
import com.tenmilelabs.chefai.mealplans.domain.shoppinglist.CheckedBy
import com.tenmilelabs.chefai.mealplans.domain.shoppinglist.GrocerySection
import com.tenmilelabs.chefai.mealplans.domain.shoppinglist.PlannedIngredient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@ExperimentalCoroutinesApi
class ShoppingListViewModelTest {

    @get:Rule
    val mainCoroutineRule = MainCoroutineRule()

    private lateinit var mealPlanRepository: FakeMealPlanRepository
    private lateinit var shoppingListRepository: FakeShoppingListRepository
    private lateinit var userPreferencesRepository: FakeUserPreferencesRepository
    private lateinit var householdRepository: FakeHouseholdRepository
    private lateinit var sessionManager: SessionManager

    private val planId = UUID.randomUUID()
    private val recipeId = UUID.randomUUID()

    @Before
    fun setup() {
        mealPlanRepository = FakeMealPlanRepository()
        shoppingListRepository = FakeShoppingListRepository()
        userPreferencesRepository = FakeUserPreferencesRepository()
        householdRepository = FakeHouseholdRepository()
        sessionManager = createTestSessionManager(CoroutineScope(mainCoroutineRule.testDispatcher))
    }

    @Test
    fun `emits NotFound for a plan that does not exist`() = runTest {
        mealPlanRepository.emitPlans()

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
            assertThat(state).isEqualTo(ShoppingListUiState.NotFound)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a plan with no days resolves to an empty list`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = emptyList()))

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
            val success = state as ShoppingListUiState.Success
            assertThat(success.list.isEmpty).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `uiState resolves the owner's display name for a shared plan`() = runTest {
        val ownerId = UUID.randomUUID()
        val householdId = UUID.randomUUID()
        mealPlanRepository.emitPlans(planWith(days = emptyList(), userId = ownerId, householdId = householdId))
        householdRepository.seedHousehold(
            Household(
                uuid = householdId,
                name = "The Test Kitchen",
                ownerId = ownerId,
                members = listOf(HouseholdMember(ownerId, "Chef Owner", "", HouseholdRole.OWNER)),
            )
        )

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
            assertThat((state as ShoppingListUiState.Success).ownerDisplayName).isEqualTo("Chef Owner")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `uiState ownerDisplayName is null for a personal plan`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = emptyList(), householdId = null))

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
            assertThat((state as ShoppingListUiState.Success).ownerDisplayName).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `ticking an item flips its checked state`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay())))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem()
                .let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
                as ShoppingListUiState.Success
            val item = initial.list.sections.single().items.single()
            assertThat(item.isChecked).isFalse()

            viewModel.onToggleItem(item)

            val updated = awaitItem() as ShoppingListUiState.Success
            assertThat(updated.list.sections.single().items.single().isChecked).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a checked item resolves the checker's display name from the household`() = runTest {
        val checkerId = UUID.randomUUID()
        val householdId = UUID.randomUUID()
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay()), householdId = householdId))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        householdRepository.seedHousehold(
            Household(
                uuid = householdId,
                name = "The Test Kitchen",
                ownerId = checkerId,
                members = listOf(HouseholdMember(checkerId, "Alex", "", HouseholdRole.OWNER)),
            )
        )

        createViewModel().uiState.test {
            val initial = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
                as ShoppingListUiState.Success
            assertThat(initial.list.sections.single().items.single().checkedBy).isNull()

            shoppingListRepository.setChecked(planId, "onion", checked = true)
            val checked = awaitItem() as ShoppingListUiState.Success
            assertThat(checked.list.sections.single().items.single().checkedBy)
                .isNull() // not yet round-tripped through a pull

            shoppingListRepository.setCheckedBy(planId, "onion", checkerId)

            val updated = awaitItem() as ShoppingListUiState.Success
            assertThat(updated.list.sections.single().items.single().checkedBy).isEqualTo(CheckedBy.Member("Alex"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a ticker missing from the cached roster triggers one roster refresh`() = runTest {
        val knownId = UUID.randomUUID()
        val newcomerId = UUID.randomUUID()
        val householdId = UUID.randomUUID()
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay()), householdId = householdId))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        val before = Household(
            uuid = householdId, name = "Kitchen", ownerId = knownId,
            members = listOf(HouseholdMember(knownId, "Alex", "", HouseholdRole.OWNER)),
        )
        householdRepository.household = before
        householdRepository.householdAfterRefresh = before.copy(
            members = before.members + HouseholdMember(newcomerId, "Wendy", "", HouseholdRole.MEMBER),
        )

        createViewModel().uiState.test {
            awaitItem()
            shoppingListRepository.setChecked(planId, "onion", checked = true)
            shoppingListRepository.setCheckedBy(planId, "onion", newcomerId)

            var name: CheckedBy? = null
            while (name == null) {
                val state = awaitItem() as? ShoppingListUiState.Success ?: continue
                name = state.list.sections.single().items.single().checkedBy
            }
            assertThat(name).isEqualTo(CheckedBy.Member("Wendy"))
            assertThat(householdRepository.refreshCount).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a ticker who has left the household shows as a former member`() = runTest {
        // Given a household whose roster no longer has the person who ticked the onion
        val ownerId = UUID.randomUUID()
        val leaverId = UUID.randomUUID()
        val householdId = UUID.randomUUID()
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay()), householdId = householdId))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        householdRepository.seedHousehold(
            Household(
                uuid = householdId, name = "Kitchen", ownerId = ownerId,
                members = listOf(HouseholdMember(ownerId, "Alex", "", HouseholdRole.OWNER)),
            )
        )

        createViewModel().uiState.test {
            awaitItem()
            // When their tick arrives and a roster refresh still doesn't list them
            shoppingListRepository.setChecked(planId, "onion", checked = true)
            shoppingListRepository.setCheckedBy(planId, "onion", leaverId)

            // Then the line is attributed to a former member
            var checkedBy: CheckedBy? = null
            while (checkedBy == null) {
                val state = awaitItem() as? ShoppingListUiState.Success ?: continue
                checkedBy = state.list.sections.single().items.single().checkedBy
            }
            assertThat(checkedBy).isEqualTo(CheckedBy.FormerMember)
            assertThat(householdRepository.refreshCount).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `an unknown ticker is not called a former member when the roster refresh fails`() = runTest {
        // Given an unknown ticker and no network
        val ownerId = UUID.randomUUID()
        val householdId = UUID.randomUUID()
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay()), householdId = householdId))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        householdRepository.seedHousehold(
            Household(
                uuid = householdId, name = "Kitchen", ownerId = ownerId,
                members = listOf(HouseholdMember(ownerId, "Alex", "", HouseholdRole.OWNER)),
            )
        )
        householdRepository.refreshResult = Result.failure(RuntimeException("offline"))
        val viewModel = createViewModel()

        viewModel.uiState.test {
            awaitItem()
            // When their tick arrives
            shoppingListRepository.setChecked(planId, "onion", checked = true)
            shoppingListRepository.setCheckedBy(planId, "onion", UUID.randomUUID())

            // Then the line has no attribution rather than a possibly wrong one
            val item = (expectMostRecentItem() as ShoppingListUiState.Success).list.sections.single().items.single()
            assertThat(item.isChecked).isTrue()
            assertThat(item.checkedBy).isNull()
            assertThat(householdRepository.refreshCount).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a known ticker does not trigger a roster refresh`() = runTest {
        val checkerId = UUID.randomUUID()
        val householdId = UUID.randomUUID()
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay()), householdId = householdId))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        householdRepository.seedHousehold(
            Household(
                uuid = householdId, name = "Kitchen", ownerId = checkerId,
                members = listOf(HouseholdMember(checkerId, "Alex", "", HouseholdRole.OWNER)),
            )
        )

        createViewModel().uiState.test {
            awaitItem()
            shoppingListRepository.setChecked(planId, "onion", checked = true)
            shoppingListRepository.setCheckedBy(planId, "onion", checkerId)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(householdRepository.refreshCount).isEqualTo(0)
    }

    @Test
    fun `removing an item drops it from the list and emits ItemRemoved, undo brings it back`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay())))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(
                PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup"),
                PlannedIngredient(recipeId, 2, "Garlic", 2.0, "cloves"),
            ),
        )
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
                as ShoppingListUiState.Success
            val onion = initial.list.sections.flatMap { it.items }.first { it.key == "onion" }

            viewModel.events.test {
                viewModel.onDeleteItem(onion)
                assertThat(awaitItem()).isEqualTo(ShoppingListEvent.ItemRemoved("onion", "Onion"))
            }

            val removed = awaitItem() as ShoppingListUiState.Success
            assertThat(removed.list.sections.flatMap { it.items }.map { it.key }).containsExactly("garlic")
            assertThat(removed.list.totalCount).isEqualTo(1)

            viewModel.onUndoRemove("onion")

            val restored = awaitItem() as ShoppingListUiState.Success
            assertThat(restored.list.totalCount).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `renaming an item changes its shown name but not its key or tick`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay())))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
                as ShoppingListUiState.Success
            val onion = initial.list.sections.single().items.single()
            viewModel.onToggleItem(onion)
            awaitItem()

            viewModel.onRenameItem(onion, "  Red onions ")

            val renamed = (awaitItem() as ShoppingListUiState.Success).list.sections.single().items.single()
            assertThat(renamed.displayName).isEqualTo("Red onions")
            assertThat(renamed.key).isEqualTo("onion")
            assertThat(renamed.isChecked).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `renaming to a blank or unchanged name does nothing`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay())))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
                as ShoppingListUiState.Success
            val onion = initial.list.sections.single().items.single()

            viewModel.onRenameItem(onion, "   ")
            viewModel.onRenameItem(onion, onion.displayName)

            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failed removal emits an error and no ItemRemoved`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay())))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        shoppingListRepository.shouldThrowOnSetRemoved = true
        val viewModel = createViewModel()
        val onion = com.tenmilelabs.chefai.mealplans.domain.shoppinglist.ShoppingListItem(
            key = "onion",
            displayName = "Onion",
            quantityLabel = null,
            section = com.tenmilelabs.chefai.mealplans.domain.shoppinglist.GrocerySection.PRODUCE,
            isChecked = false,
        )

        viewModel.events.test {
            viewModel.onDeleteItem(onion)
            assertThat(awaitItem()).isInstanceOf(ShoppingListEvent.ShowError::class.java)
        }
    }

    @Test
    fun `onUncheckAll clears every tick`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay())))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem()
                .let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
                as ShoppingListUiState.Success
            viewModel.onToggleItem(initial.list.sections.single().items.single())
            awaitItem()

            viewModel.onUncheckAll()

            val cleared = awaitItem() as ShoppingListUiState.Success
            assertThat(cleared.list.checkedCount).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `adding a typed item puts it on the list as custom and clears the draft`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = emptyList()))
        val viewModel = createViewModel()

        viewModel.uiState.test {
            awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }

            viewModel.onDraftChanged("  Lemons ")
            assertThat(viewModel.draft.value).isEqualTo("  Lemons ")
            viewModel.onAddDraftItem()

            val updated = awaitItem() as ShoppingListUiState.Success
            val item = updated.list.sections.single().items.single()
            assertThat(item.displayName).isEqualTo("Lemons")
            assertThat(item.isCustom).isTrue()
            assertThat(item.section).isEqualTo(GrocerySection.PRODUCE)
            assertThat(viewModel.draft.value).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `adding a blank draft does nothing`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = emptyList()))
        val viewModel = createViewModel()

        viewModel.uiState.test {
            awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }

            viewModel.onDraftChanged("   ")
            viewModel.onAddDraftItem()

            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failed add restores the draft and surfaces an error`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = emptyList()))
        shoppingListRepository.shouldThrowOnAddCustomItem = true
        val viewModel = createViewModel()

        viewModel.onDraftChanged("Lemons")
        viewModel.events.test {
            viewModel.onAddDraftItem()
            assertThat(awaitItem()).isInstanceOf(ShoppingListEvent.ShowError::class.java)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(viewModel.draft.value).isEqualTo("Lemons")
    }

    @Test
    fun `a custom item shows the household member's current name over the stored one`() = runTest {
        val adderId = UUID.randomUUID()
        val householdId = UUID.randomUUID()
        mealPlanRepository.emitPlans(planWith(days = emptyList(), householdId = householdId))
        householdRepository.seedHousehold(
            Household(
                uuid = householdId,
                name = "The Test Kitchen",
                ownerId = adderId,
                members = listOf(HouseholdMember(adderId, "Alex Renamed", "", HouseholdRole.OWNER)),
            )
        )
        shoppingListRepository.addCustomItem(planId, "Lemons", adderId, "Alex Old")

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
                as ShoppingListUiState.Success
            assertThat(state.list.sections.single().items.single().addedByName).isEqualTo("Alex Renamed")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `ticking, renaming, removing and undoing a custom item go through the custom path`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = emptyList()))
        shoppingListRepository.addCustomItem(planId, "Lemons", null, null)
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem().let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
                as ShoppingListUiState.Success
            val item = initial.list.sections.single().items.single()

            viewModel.onToggleItem(item)
            val ticked = awaitItem() as ShoppingListUiState.Success
            assertThat(ticked.list.checkedCount).isEqualTo(1)

            viewModel.onRenameItem(item, "Limes")
            val renamed = awaitItem() as ShoppingListUiState.Success
            assertThat(renamed.list.sections.single().items.single().displayName).isEqualTo("Limes")

            viewModel.onDeleteItem(renamed.list.sections.single().items.single())
            val removed = awaitItem() as ShoppingListUiState.Success
            assertThat(removed.list.isEmpty).isTrue()

            viewModel.onUndoRemove(item.key)
            val restored = awaitItem() as ShoppingListUiState.Success
            assertThat(restored.list.sections.single().items.single().displayName).isEqualTo("Limes")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a repository failure surfaces an error event`() = runTest {
        mealPlanRepository.emitPlans(planWith(days = listOf(fullDay())))
        shoppingListRepository.setIngredientsForRecipe(
            recipeId,
            listOf(PlannedIngredient(recipeId, 2, "Onion", 1.0, "cup")),
        )
        shoppingListRepository.shouldThrowOnSetChecked = true
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem()
                .let { if (it is ShoppingListUiState.Loading) awaitItem() else it }
                as ShoppingListUiState.Success
            val item = initial.list.sections.single().items.single()

            viewModel.events.test {
                viewModel.onToggleItem(item)
                assertThat(awaitItem()).isInstanceOf(ShoppingListEvent.ShowError::class.java)
                cancelAndIgnoreRemainingEvents()
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    // --- Helpers ---

    private fun createViewModel() = ShoppingListViewModel(
        savedStateHandle = SavedStateHandle().apply {
            set(AppDestinationArgs.MEAL_PLAN_ID_ARG, planId.toString())
        },
        mealPlanRepository = mealPlanRepository,
        shoppingListRepository = shoppingListRepository,
        userPreferencesRepository = userPreferencesRepository,
        householdRepository = householdRepository,
        sessionManager = sessionManager,
    )

    private fun fullDay() = MealPlanDay(
        uuid = UUID.randomUUID(),
        dayIndex = 0,
        dinnerRecipeId = recipeId,
        lunchRecipeId = null,
    )

    private fun planWith(
        days: List<MealPlanDay>,
        userId: UUID = UUID.randomUUID(),
        householdId: UUID? = null,
    ) = MealPlan(
        uuid = planId,
        userId = userId,
        name = "3-day meal plan",
        preferences = MealPlanPreferences(
            planLengthDays = 3,
            mealType = MealType.DINNER,
            dietaryRestrictions = setOf(DietaryRestriction.NONE),
            recipeSource = RecipeSource.INCLUDE_PUBLIC,
            maxPrepTimeMinutes = null,
            servingsPerMeal = 2,
            batchCooking = false,
            leftoverFriendly = false,
            varietyPreference = VarietyPreference.MEDIUM,
        ),
        status = MealPlanStatus.READY,
        createdAt = 0L,
        updatedAt = 0L,
        days = days,
        householdId = householdId,
    )
}
