package com.tenmilelabs.chefai.mealplans.ui.detail

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.tenmilelabs.chefai.auth.domain.SessionManager
import com.tenmilelabs.chefai.auth.domain.model.AuthToken
import com.tenmilelabs.chefai.auth.domain.model.UserSession
import com.tenmilelabs.chefai.collections.data.repository.FakeCollectionsRepository
import com.tenmilelabs.chefai.core.data.sync.FakeSyncExecutor
import com.tenmilelabs.chefai.core.domain.model.HouseholdRole
import com.tenmilelabs.chefai.core.domain.model.User
import com.tenmilelabs.chefai.core.testutil.recipePreview1
import com.tenmilelabs.chefai.core.testutil.recipePreview2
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
import com.tenmilelabs.chefai.mealplans.domain.model.MealSlot
import com.tenmilelabs.chefai.mealplans.domain.model.MealType
import com.tenmilelabs.chefai.mealplans.domain.model.RecipeSource
import com.tenmilelabs.chefai.mealplans.domain.model.VarietyPreference
import com.tenmilelabs.chefai.mealplans.domain.shoppinglist.PlannedIngredient
import com.tenmilelabs.chefai.mealplans.domain.usecase.GenerateMealPlanUseCase
import com.tenmilelabs.chefai.mealplans.domain.usecase.LocalMealPlanGenerator
import com.tenmilelabs.chefai.mealplans.domain.usecase.ObserveSavedRecipesUseCase
import com.tenmilelabs.chefai.recipes.data.repository.FakeRecipesRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@ExperimentalCoroutinesApi
class MealPlanDetailViewModelTest {

    @get:Rule
    val mainCoroutineRule = MainCoroutineRule()

    private lateinit var mealPlanRepository: FakeMealPlanRepository
    private lateinit var recipesRepository: FakeRecipesRepository
    private lateinit var syncExecutor: FakeSyncExecutor
    private lateinit var shoppingListRepository: FakeShoppingListRepository
    private lateinit var householdRepository: FakeHouseholdRepository
    private lateinit var sessionManager: SessionManager
    private val collectionsRepository = FakeCollectionsRepository()

    private val planId = UUID.randomUUID()
    private val dayId = UUID.randomUUID()
    private val testUserId = UUID.randomUUID()

    @Before
    fun setup() {
        mealPlanRepository = FakeMealPlanRepository()
        recipesRepository = FakeRecipesRepository()
        recipesRepository.setRecipePreviewsToEmit(listOf(recipePreview1, recipePreview2))
        syncExecutor = FakeSyncExecutor()
        shoppingListRepository = FakeShoppingListRepository()
        householdRepository = FakeHouseholdRepository()
        sessionManager = mockk()
        // Default to authenticated: the existing generation tests below exercise the server round
        // trip (requestGeneration/daysFromServer), which only an authenticated session takes — see
        // GenerateMealPlanUseCase. Anonymous routing has its own tests below.
        authenticatedSession()
    }

    private fun anonymousSession() {
        every { sessionManager.getCurrentUserId() } returns testUserId
        every { sessionManager.userSession } returns MutableStateFlow(UserSession.Anonymous(testUserId))
    }

    private fun authenticatedSession() {
        every { sessionManager.getCurrentUserId() } returns testUserId
        every { sessionManager.userSession } returns MutableStateFlow(
            UserSession.Authenticated(
                user = User(testUserId, "Test", "t@example.com", ""),
                authToken = AuthToken("token", "refresh", Long.MAX_VALUE),
            )
        )
    }

    // --- State ---

    @Test
    fun `resolves a plan's meals in day order`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay()))

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
            assertThat(state).isInstanceOf(MealPlanDetailUiState.Success::class.java)
            val success = state as MealPlanDetailUiState.Success
            assertThat(success.meals).hasSize(2)
            assertThat(success.meals.none { it.isCooked }).isTrue()
            assertThat(success.totalCount).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `emits NotFound for a plan that does not exist`() = runTest {
        mealPlanRepository.emitPlans()

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
            assertThat(state).isEqualTo(MealPlanDetailUiState.NotFound)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a lunch-and-dinner plan shows slot labels, a dinner-only plan does not`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay(), mealType = MealType.DINNER_AND_LUNCH))
        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
            assertThat((state as MealPlanDetailUiState.Success).showsSlotLabels).isTrue()
            cancelAndIgnoreRemainingEvents()
        }

        mealPlanRepository.emitPlans(
            planWith(
                MealPlanDay(dayId, 0, dinnerRecipeId = recipePreview1.uuid, lunchRecipeId = null),
                mealType = MealType.DINNER,
            )
        )
        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
            assertThat((state as MealPlanDetailUiState.Success).showsSlotLabels).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // --- Shopping list footer count ---

    @Test
    fun `uiState resolves the shopping list's total item count`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay()))
        shoppingListRepository.setIngredientsForRecipe(
            recipePreview1.uuid,
            listOf(PlannedIngredient(recipePreview1.uuid, recipeServings = 2, displayName = "Egg", quantity = 2.0, unit = "")),
        )
        shoppingListRepository.setIngredientsForRecipe(
            recipePreview2.uuid,
            listOf(PlannedIngredient(recipePreview2.uuid, recipeServings = 2, displayName = "Flour", quantity = 200.0, unit = "g")),
        )

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
            assertThat((state as MealPlanDetailUiState.Success).shoppingListItemCount).isEqualTo(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `uiState reports zero shopping list items for an empty plan`() = runTest {
        mealPlanRepository.emitPlans(emptyPlan())

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
            assertThat((state as MealPlanDetailUiState.Success).shoppingListItemCount).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // --- Shared badge ---

    @Test
    fun `uiState resolves the owner's display name for a shared plan`() = runTest {
        val ownerId = UUID.randomUUID()
        val householdId = UUID.randomUUID()
        mealPlanRepository.emitPlans(planWith(fullDay(), userId = ownerId, householdId = householdId))
        householdRepository.seedHousehold(
            Household(
                uuid = householdId,
                name = "The Test Kitchen",
                ownerId = ownerId,
                members = listOf(HouseholdMember(ownerId, "Chef Owner", "", HouseholdRole.OWNER)),
            )
        )

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
            assertThat((state as MealPlanDetailUiState.Success).ownerDisplayName).isEqualTo("Chef Owner")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `uiState ownerDisplayName is null for a personal plan`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay(), householdId = null))

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
            assertThat((state as MealPlanDetailUiState.Success).ownerDisplayName).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // --- Marking cooked ---

    @Test
    fun `toggling a meal cooked marks it in place`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay()))
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem()
                .let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
                as MealPlanDetailUiState.Success
            val meal = initial.meals.first { it.slot == MealSlot.LUNCH }

            viewModel.onToggleCooked(meal)

            val updated = awaitItem() as MealPlanDetailUiState.Success
            assertThat(updated.meals.first { it.slot == MealSlot.LUNCH }.isCooked).isTrue()
            assertThat(updated.meals.first { it.slot == MealSlot.DINNER }.isCooked).isFalse()
            assertThat(updated.cookedCount).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `toggling a cooked meal again marks it outstanding`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay(lunchCookedAt = 50L)))
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem()
                .let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
                as MealPlanDetailUiState.Success

            viewModel.onToggleCooked(initial.meals.first { it.isCooked })

            val updated = awaitItem() as MealPlanDetailUiState.Success
            assertThat(updated.meals.none { it.isCooked }).isTrue()
            assertThat(updated.meals).hasSize(2)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `cooking every meal completes the plan's progress`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay(lunchCookedAt = 1L, dinnerCookedAt = 2L)))

        createViewModel().uiState.test {
            val state = awaitItem()
                .let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
                as MealPlanDetailUiState.Success
            assertThat(state.progress).isEqualTo(1f)
            assertThat(state.meals.all { it.isCooked }).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    // --- Generation ---

    @Test
    fun `onGenerate uses the server schedule when it returns one`() = runTest {
        mealPlanRepository.emitPlans(emptyPlan())
        mealPlanRepository.daysFromServer = listOf(fullDay())

        createViewModel().onGenerate()
        advanceUntilIdle()

        assertThat(mealPlanRepository.generationRequestedIds).containsExactly(planId)
        assertThat(mealPlanRepository.locallyGeneratedIds).isEmpty()
        assertThat(mealPlanRepository.observeMealPlan(planId).first()!!.days).hasSize(1)
    }

    @Test
    fun `onGenerate falls back to on-device generation when the server call fails`() = runTest {
        mealPlanRepository.emitPlans(emptyPlan())
        mealPlanRepository.shouldFailGeneration = true

        createViewModel().onGenerate()
        advanceUntilIdle()

        assertThat(mealPlanRepository.locallyGeneratedIds).containsExactly(planId)
        assertThat(mealPlanRepository.observeMealPlan(planId).first()!!.days).hasSize(3)
    }

    @Test
    fun `onGenerate falls back when the server accepts but delivers no days`() = runTest {
        // The server accepts generation but the pull doesn't come back with any days (e.g. a
        // race, or an empty candidate pool).
        mealPlanRepository.emitPlans(emptyPlan())

        createViewModel().onGenerate()
        advanceUntilIdle()

        assertThat(mealPlanRepository.generationRequestedIds).containsExactly(planId)
        assertThat(mealPlanRepository.locallyGeneratedIds).containsExactly(planId)
    }

    @Test
    fun `onGenerate reports an error when there is nothing to build a plan from`() = runTest {
        mealPlanRepository.emitPlans(emptyPlan())
        mealPlanRepository.shouldFailGeneration = true
        recipesRepository.setRecipePreviewsToEmit(emptyList())
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onGenerate()
            assertThat(awaitItem()).isInstanceOf(MealPlanDetailEvent.ShowError::class.java)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // --- Session-based generation routing ---
    // See GenerateMealPlanUseCase: the path taken depends on session type (Anonymous vs
    // Authenticated) *and* the plan's own recipeSource.

    @Test
    fun `anonymous plus COLLECTION_ONLY never calls the network, goes straight to local generation`() = runTest {
        anonymousSession()
        mealPlanRepository.emitPlans(emptyPlan(recipeSource = RecipeSource.COLLECTION_ONLY))
        collectionsRepository.setBookmarkedIds(setOf(recipePreview1.uuid, recipePreview2.uuid))

        createViewModel().onGenerate()
        advanceUntilIdle()

        assertThat(mealPlanRepository.generationRequestedIds).isEmpty()
        assertThat(mealPlanRepository.statelessGenerationRequestedIds).isEmpty()
        assertThat(mealPlanRepository.locallyGeneratedIds).containsExactly(planId)
    }

    @Test
    fun `anonymous plus INCLUDE_PUBLIC uses the stateless endpoint, not requestGeneration`() = runTest {
        anonymousSession()
        mealPlanRepository.emitPlans(emptyPlan(recipeSource = RecipeSource.INCLUDE_PUBLIC))
        mealPlanRepository.daysFromStatelessServer = listOf(fullDay())

        createViewModel().onGenerate()
        advanceUntilIdle()

        assertThat(mealPlanRepository.statelessGenerationRequestedIds).containsExactly(planId)
        assertThat(mealPlanRepository.generationRequestedIds).isEmpty()
        assertThat(syncExecutor.syncCount).isEqualTo(0)
        assertThat(requireNotNull(mealPlanRepository.observeMealPlan(planId).first()).days).hasSize(1)
    }

    @Test
    fun `anonymous plus INCLUDE_PUBLIC falls back to local generation when the stateless call fails`() = runTest {
        anonymousSession()
        mealPlanRepository.emitPlans(emptyPlan(recipeSource = RecipeSource.INCLUDE_PUBLIC))
        mealPlanRepository.shouldFailStatelessGeneration = true

        createViewModel().onGenerate()
        advanceUntilIdle()

        assertThat(mealPlanRepository.statelessGenerationRequestedIds).containsExactly(planId)
        assertThat(mealPlanRepository.locallyGeneratedIds).containsExactly(planId)
    }

    @Test
    fun `authenticated session never calls the stateless endpoint, regardless of recipeSource`() = runTest {
        // authenticatedSession() is the default from setup()
        mealPlanRepository.emitPlans(emptyPlan(recipeSource = RecipeSource.INCLUDE_PUBLIC))
        mealPlanRepository.daysFromServer = listOf(fullDay())

        createViewModel().onGenerate()
        advanceUntilIdle()

        assertThat(mealPlanRepository.generationRequestedIds).containsExactly(planId)
        assertThat(mealPlanRepository.statelessGenerationRequestedIds).isEmpty()
    }

    // --- Printing ---

    @Test
    fun `onPrintClick emits a print-ready document with one column per day`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay()))
        shoppingListRepository.setIngredientsForRecipe(
            recipePreview1.uuid,
            listOf(PlannedIngredient(recipePreview1.uuid, recipeServings = 2, displayName = "Egg", quantity = 2.0, unit = "")),
        )
        val viewModel = createViewModel()

        viewModel.uiState.test {
            awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }

            viewModel.events.test {
                viewModel.onPrintClick()
                val event = awaitItem()
                assertThat(event).isInstanceOf(MealPlanDetailEvent.PrintReady::class.java)
                val document = (event as MealPlanDetailEvent.PrintReady).document
                assertThat(document.blocks.single().columns).hasSize(1)
                cancelAndIgnoreRemainingEvents()
            }

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `onPrintClick does nothing for an empty plan`() = runTest {
        mealPlanRepository.emitPlans(emptyPlan())
        val viewModel = createViewModel()

        viewModel.uiState.test {
            awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }

            viewModel.events.test {
                viewModel.onPrintClick()
                expectNoEvents()
            }

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `onPrintClick surfaces an error event when ingredients fail to load`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay()))
        shoppingListRepository.shouldThrowOnObserveIngredients = true
        val viewModel = createViewModel()

        viewModel.uiState.test {
            awaitItem().let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }

            viewModel.events.test {
                viewModel.onPrintClick()
                assertThat(awaitItem()).isInstanceOf(MealPlanDetailEvent.ShowError::class.java)
                cancelAndIgnoreRemainingEvents()
            }

            cancelAndIgnoreRemainingEvents()
        }
    }

    // --- Deleting the plan ---

    @Test
    fun `onDeleteConfirmed deletes the plan and emits Deleted`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay()))
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onDeleteConfirmed()
            assertThat(awaitItem()).isEqualTo(MealPlanDetailEvent.Deleted)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(mealPlanRepository.observeMealPlan(planId).first()).isNull()
    }

    @Test
    fun `onDeleteConfirmed emits ShowError and keeps the plan when deleting fails`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay()))
        mealPlanRepository.shouldThrowOnDelete = true
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onDeleteConfirmed()
            assertThat(awaitItem()).isInstanceOf(MealPlanDetailEvent.ShowError::class.java)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(mealPlanRepository.observeMealPlan(planId).first()).isNotNull()
    }

    // --- Removing a meal and refilling the gap ---

    @Test
    fun `removing a meal leaves an open slot and offers an undo`() = runTest {
        // Given a day with lunch and dinner
        mealPlanRepository.emitPlans(planWith(fullDay()))
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val initial = awaitItem()
                .let { if (it is MealPlanDetailUiState.Loading) awaitItem() else it }
                as MealPlanDetailUiState.Success
            val lunch = initial.meals.first { it.slot == MealSlot.LUNCH }

            viewModel.events.test {
                // When the lunch is removed
                viewModel.onRemoveMeal(lunch)

                // Then an undo is offered for exactly that meal
                val event = awaitItem() as MealPlanDetailEvent.MealRemoved
                assertThat(event.removed.slot).isEqualTo(MealSlot.LUNCH)
                assertThat(event.removed.recipeId).isEqualTo(recipePreview1.uuid)
                assertThat(event.recipeTitle).isEqualTo(recipePreview1.title)
                cancelAndIgnoreRemainingEvents()
            }

            // And the slot is now a gap rather than a meal
            val updated = awaitItem() as MealPlanDetailUiState.Success
            assertThat(updated.meals.map { it.slot }).containsExactly(MealSlot.DINNER)
            assertThat(updated.board.slots.first()).isEqualTo(BoardSlot.Open(dayIndex = 0, slot = MealSlot.LUNCH))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `undoing a removal restores the meal with its cooked mark`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay(lunchCookedAt = 42L)))
        val viewModel = createViewModel()
        val lunch = (viewModel.uiState.first { it is MealPlanDetailUiState.Success } as MealPlanDetailUiState.Success)
            .meals.first { it.slot == MealSlot.LUNCH }

        viewModel.events.test {
            viewModel.onRemoveMeal(lunch)
            val event = awaitItem() as MealPlanDetailEvent.MealRemoved
            viewModel.onUndoRemoveMeal(event.removed)
            advanceUntilIdle()
            cancelAndIgnoreRemainingEvents()
        }

        val day = mealPlanRepository.observeMealPlan(planId).first()?.days?.single()
        assertThat(day?.lunchRecipeId).isEqualTo(recipePreview1.uuid)
        assertThat(day?.lunchCookedAt).isEqualTo(42L)
    }

    @Test
    fun `a failed removal reports an error`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay()))
        mealPlanRepository.shouldThrowOnRemove = true
        val viewModel = createViewModel()
        val lunch = (viewModel.uiState.first { it is MealPlanDetailUiState.Success } as MealPlanDetailUiState.Success)
            .meals.first { it.slot == MealSlot.LUNCH }

        viewModel.events.test {
            viewModel.onRemoveMeal(lunch)
            assertThat(awaitItem()).isInstanceOf(MealPlanDetailEvent.ShowError::class.java)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `picking a recipe for an open slot fills it and closes the picker`() = runTest {
        // Given a plan whose day 0 lunch is empty
        mealPlanRepository.emitPlans(planWith(fullDay().copy(lunchRecipeId = null)))
        val viewModel = createViewModel()
        val gap = BoardSlot.Open(dayIndex = 0, slot = MealSlot.LUNCH)

        // When the user opens the picker on it and picks a recipe
        viewModel.onAddRecipe(gap)
        assertThat(viewModel.addRecipeSlot.value).isEqualTo(gap)
        viewModel.onAddRecipePicked(recipePreview2.uuid)
        advanceUntilIdle()

        // Then the slot holds the recipe and the picker is closed
        assertThat(viewModel.addRecipeSlot.value).isNull()
        val day = mealPlanRepository.observeMealPlan(planId).first()?.days?.single()
        assertThat(day?.lunchRecipeId).isEqualTo(recipePreview2.uuid)
    }

    @Test
    fun `dismissing the picker fills nothing`() = runTest {
        mealPlanRepository.emitPlans(planWith(fullDay().copy(lunchRecipeId = null)))
        val viewModel = createViewModel()

        viewModel.onAddRecipe(BoardSlot.Open(dayIndex = 0, slot = MealSlot.LUNCH))
        viewModel.onAddRecipeDismissed()
        viewModel.onAddRecipePicked(recipePreview2.uuid)
        advanceUntilIdle()

        assertThat(mealPlanRepository.observeMealPlan(planId).first()?.days?.single()?.lunchRecipeId).isNull()
    }

    // --- Helpers ---

    private fun createViewModel(): MealPlanDetailViewModel {
        val generateMealPlanUseCase = GenerateMealPlanUseCase(
            mealPlanRepository = mealPlanRepository,
            sessionManager = sessionManager,
            syncExecutor = syncExecutor,
            localMealPlanGenerator = LocalMealPlanGenerator(recipesRepository, mealPlanRepository, collectionsRepository),
        )
        return MealPlanDetailViewModel(
            savedStateHandle = SavedStateHandle().apply {
                set(AppDestinationArgs.MEAL_PLAN_ID_ARG, planId.toString())
            },
            mealPlanRepository = mealPlanRepository,
            recipesRepository = recipesRepository,
            generateMealPlanUseCase = generateMealPlanUseCase,
            shoppingListRepository = shoppingListRepository,
            householdRepository = householdRepository,
            observeSavedRecipes = ObserveSavedRecipesUseCase(sessionManager, collectionsRepository, recipesRepository),
        )
    }

    private fun fullDay(lunchCookedAt: Long? = null, dinnerCookedAt: Long? = null) = MealPlanDay(
        uuid = dayId,
        dayIndex = 0,
        dinnerRecipeId = recipePreview2.uuid,
        lunchRecipeId = recipePreview1.uuid,
        dinnerCookedAt = dinnerCookedAt,
        lunchCookedAt = lunchCookedAt,
    )

    private fun emptyPlan(recipeSource: RecipeSource = RecipeSource.INCLUDE_PUBLIC) =
        planWith(days = emptyList(), recipeSource = recipeSource)

    private fun planWith(
        day: MealPlanDay,
        mealType: MealType = MealType.DINNER_AND_LUNCH,
        userId: UUID = UUID.randomUUID(),
        householdId: UUID? = null,
    ) = planWith(listOf(day), mealType, userId = userId, householdId = householdId)

    private fun planWith(
        days: List<MealPlanDay>,
        mealType: MealType = MealType.DINNER_AND_LUNCH,
        recipeSource: RecipeSource = RecipeSource.INCLUDE_PUBLIC,
        userId: UUID = UUID.randomUUID(),
        householdId: UUID? = null,
    ) = MealPlan(
        uuid = planId,
        userId = userId,
        name = "3-day meal plan",
        preferences = MealPlanPreferences(
            planLengthDays = 3,
            mealType = mealType,
            dietaryRestrictions = setOf(DietaryRestriction.NONE),
            recipeSource = recipeSource,
            maxPrepTimeMinutes = null,
            servingsPerMeal = 2,
            batchCooking = false,
            leftoverFriendly = false,
            varietyPreference = VarietyPreference.MEDIUM,
        ),
        status = MealPlanStatus.DRAFT,
        createdAt = 0L,
        updatedAt = 0L,
        days = days,
        householdId = householdId,
    )
}
