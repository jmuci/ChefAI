package com.tenmilelabs.chefai.mealplans.ui.create

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.tenmilelabs.chefai.R
import com.tenmilelabs.chefai.auth.domain.SessionManager
import com.tenmilelabs.chefai.auth.domain.model.AuthToken
import com.tenmilelabs.chefai.auth.domain.model.UserSession
import com.tenmilelabs.chefai.collections.data.repository.FakeCollectionsRepository
import com.tenmilelabs.chefai.core.data.sync.FakeSyncExecutor
import com.tenmilelabs.chefai.core.domain.model.User
import com.tenmilelabs.chefai.core.util.MainCoroutineRule
import com.tenmilelabs.chefai.mealplans.data.local.SavedPlanImageStore
import com.tenmilelabs.chefai.mealplans.data.repository.FakeMealPlanRepository
import com.tenmilelabs.chefai.mealplans.data.repository.FakeSavedMealPlanRepository
import com.tenmilelabs.chefai.mealplans.domain.model.SavedMealPlan
import com.tenmilelabs.chefai.core.testutil.recipePreview1
import com.tenmilelabs.chefai.core.testutil.recipePreview2
import com.tenmilelabs.chefai.mealplans.domain.model.DietaryRestriction
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlan
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlanDay
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlanPreferences
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlanStatus
import com.tenmilelabs.chefai.mealplans.domain.model.MealSlot
import com.tenmilelabs.chefai.core.ui.navigation.AppDestinationArgs
import com.tenmilelabs.chefai.recipes.data.repository.FakeRecipesRepository
import com.tenmilelabs.chefai.mealplans.domain.model.MealType
import com.tenmilelabs.chefai.mealplans.domain.model.RecipeSource
import com.tenmilelabs.chefai.mealplans.domain.model.VarietyPreference
import com.tenmilelabs.chefai.mealplans.domain.usecase.GenerateMealPlanUseCase
import com.tenmilelabs.chefai.mealplans.domain.usecase.LocalMealPlanGenerator
import com.tenmilelabs.chefai.mealplans.domain.usecase.ObserveSavedRecipesUseCase
import io.mockk.every
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@ExperimentalCoroutinesApi
class CreateMealPlanViewModelTest {

    @get:Rule
    val mainCoroutineRule = MainCoroutineRule()

    private lateinit var repository: FakeMealPlanRepository
    private lateinit var recipesRepository: FakeRecipesRepository
    private lateinit var sessionManager: SessionManager
    private lateinit var syncExecutor: FakeSyncExecutor
    private lateinit var savedRepository: FakeSavedMealPlanRepository
    private lateinit var imageStore: SavedPlanImageStore
    private lateinit var collectionsRepository: FakeCollectionsRepository
    private lateinit var viewModel: CreateMealPlanViewModel

    private val testUserId = UUID.randomUUID()

    /** Saved (bookmarked) recipes the wizard counts; enough by default to allow COLLECTION_ONLY. */
    private var savedRecipeCount = 50

    @Before
    fun setup() {
        repository = FakeMealPlanRepository()
        recipesRepository = FakeRecipesRepository()
        // No local recipes by default, so the on-device fallback cannot fill a plan and the
        // remote path alone decides the outcome. Tests that exercise the fallback seed this.
        recipesRepository.setRecipePreviewsToEmit(emptyList())
        sessionManager = mockk()
        // Default to authenticated: most of this file's SaveMealPlan tests exercise the server
        // round trip (requestGeneration/daysFromServer), which only an authenticated session
        // takes — see generateForSession. Anonymous routing has its own dedicated tests below.
        authenticatedSession()
        syncExecutor = FakeSyncExecutor()
        savedRepository = FakeSavedMealPlanRepository()
        imageStore = mockk(relaxed = true)
        collectionsRepository = FakeCollectionsRepository()
        viewModel = createViewModel()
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

    private fun createViewModel(
        savedRecipeCount: Int = this.savedRecipeCount,
        savedStateHandle: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle(),
    ): CreateMealPlanViewModel {
        val observeSavedRecipes = mockk<ObserveSavedRecipesUseCase> {
            every { this@mockk.invoke() } returns flowOf(
                List(savedRecipeCount) { recipePreview1.copy(uuid = UUID.randomUUID()) }
            )
        }
        val generateMealPlanUseCase = GenerateMealPlanUseCase(
            mealPlanRepository = repository,
            sessionManager = sessionManager,
            syncExecutor = syncExecutor,
            localMealPlanGenerator = LocalMealPlanGenerator(recipesRepository, repository, collectionsRepository),
        )
        return CreateMealPlanViewModel(
            mealPlanRepository = repository,
            sessionManager = sessionManager,
            observeSavedRecipes = observeSavedRecipes,
            generateMealPlanUseCase = generateMealPlanUseCase,
            savedMealPlanRepository = savedRepository,
            savedPlanImageStore = imageStore,
            savedStateHandle = savedStateHandle,
            clock = clock,
        )
    }

    /** Midday, so "yesterday" and "today" never straddle a DST shift or midnight. */
    private val now = java.time.ZonedDateTime.of(2026, 10, 25, 12, 0, 0, 0, java.time.ZoneOffset.UTC)
    private val clock = java.time.Clock.fixed(now.toInstant(), java.time.ZoneOffset.UTC)
    private val today = now.toLocalDate()

    // --- Default state ---

    @Test
    fun `initial state has correct defaults`() = runTest {
        val state = viewModel.uiState.value
        assertThat(state.planLengthDays).isEqualTo(5)
        assertThat(state.mealType).isEqualTo(MealType.DINNER)
        assertThat(state.servingsPerMeal).isEqualTo(2)
        assertThat(state.dietaryRestrictions).isEmpty()
        assertThat(state.recipeSource).isEqualTo(RecipeSource.COLLECTION_ONLY)
        assertThat(state.maxPrepTimeMinutes).isNull()
        assertThat(state.batchCooking).isFalse()
        assertThat(state.leftoverFriendly).isFalse()
        assertThat(state.varietyPreference).isEqualTo(VarietyPreference.MEDIUM)
        assertThat(state.isSaving).isFalse()
    }

    // --- Step 1: Basics ---

    @Test
    fun `SetPlanLength updates planLengthDays`() = runTest {
        viewModel.onAction(WizardAction.SetPlanLength(7))
        assertThat(viewModel.uiState.value.planLengthDays).isEqualTo(7)
    }

    @Test
    fun `SetMealType updates mealType`() = runTest {
        viewModel.onAction(WizardAction.SetMealType(MealType.DINNER_AND_LUNCH))
        assertThat(viewModel.uiState.value.mealType).isEqualTo(MealType.DINNER_AND_LUNCH)
    }

    @Test
    fun `SetServings updates servingsPerMeal`() = runTest {
        viewModel.onAction(WizardAction.SetServings(4))
        assertThat(viewModel.uiState.value.servingsPerMeal).isEqualTo(4)
    }

    @Test
    fun `SetServings clamps value to minimum of 1`() = runTest {
        viewModel.onAction(WizardAction.SetServings(0))
        assertThat(viewModel.uiState.value.servingsPerMeal).isEqualTo(1)
    }

    @Test
    fun `SetServings clamps value to maximum of 12`() = runTest {
        viewModel.onAction(WizardAction.SetServings(99))
        assertThat(viewModel.uiState.value.servingsPerMeal).isEqualTo(12)
    }

    // --- Step 2: Preferences ---

    @Test
    fun `ToggleDietaryRestriction adds restriction when not selected`() = runTest {
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.VEGAN))
        assertThat(viewModel.uiState.value.dietaryRestrictions).contains(DietaryRestriction.VEGAN)
    }

    @Test
    fun `ToggleDietaryRestriction removes restriction when already selected`() = runTest {
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.VEGAN))
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.VEGAN))
        assertThat(viewModel.uiState.value.dietaryRestrictions).doesNotContain(DietaryRestriction.VEGAN)
    }

    @Test
    fun `ToggleDietaryRestriction selecting NONE clears others and sets NONE`() = runTest {
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.VEGAN))
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.GLUTEN_FREE))
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.NONE))
        assertThat(viewModel.uiState.value.dietaryRestrictions).containsExactly(DietaryRestriction.NONE)
    }

    @Test
    fun `ToggleDietaryRestriction toggling NONE twice clears everything`() = runTest {
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.NONE))
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.NONE))
        assertThat(viewModel.uiState.value.dietaryRestrictions).isEmpty()
    }

    @Test
    fun `ToggleDietaryRestriction selecting specific restriction removes NONE`() = runTest {
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.NONE))
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.VEGAN))
        assertThat(viewModel.uiState.value.dietaryRestrictions).containsExactly(DietaryRestriction.VEGAN)
    }

    @Test
    fun `SetRecipeSource updates recipeSource`() = runTest {
        viewModel.onAction(WizardAction.SetRecipeSource(RecipeSource.INCLUDE_PUBLIC))
        assertThat(viewModel.uiState.value.recipeSource).isEqualTo(RecipeSource.INCLUDE_PUBLIC)
    }

    @Test
    fun `SetMaxPrepTime updates maxPrepTimeMinutes`() = runTest {
        viewModel.onAction(WizardAction.SetMaxPrepTime(30))
        assertThat(viewModel.uiState.value.maxPrepTimeMinutes).isEqualTo(30)
    }

    @Test
    fun `SetMaxPrepTime with null clears the limit`() = runTest {
        viewModel.onAction(WizardAction.SetMaxPrepTime(30))
        viewModel.onAction(WizardAction.SetMaxPrepTime(null))
        assertThat(viewModel.uiState.value.maxPrepTimeMinutes).isNull()
    }

    // --- Step 3: Advanced ---

    @Test
    fun `SetBatchCooking updates batchCooking`() = runTest {
        viewModel.onAction(WizardAction.SetBatchCooking(true))
        assertThat(viewModel.uiState.value.batchCooking).isTrue()
    }

    @Test
    fun `SetLeftoverFriendly updates leftoverFriendly`() = runTest {
        viewModel.onAction(WizardAction.SetLeftoverFriendly(true))
        assertThat(viewModel.uiState.value.leftoverFriendly).isTrue()
    }

    @Test
    fun `SetVarietyPreference updates varietyPreference`() = runTest {
        viewModel.onAction(WizardAction.SetVarietyPreference(VarietyPreference.HIGH))
        assertThat(viewModel.uiState.value.varietyPreference).isEqualTo(VarietyPreference.HIGH)
    }

    // --- Included recipe ---

    private fun wizardFor(
        recipeId: UUID,
        slot: MealSlot? = null,
        startDate: java.time.LocalDate? = null,
    ) = createViewModel(
        savedStateHandle = androidx.lifecycle.SavedStateHandle(
            listOfNotNull(
                AppDestinationArgs.RECIPE_ID_ARG to recipeId.toString(),
                slot?.let { AppDestinationArgs.MEAL_PLAN_SLOT_ARG to it.name },
                startDate?.let { AppDestinationArgs.START_DATE_ARG to it.toString() },
            ).toMap()
        )
    )

    private suspend fun savedPlanDays(event: CreateMealPlanEvent): List<MealPlanDay> {
        val id = when (event) {
            is CreateMealPlanEvent.MealPlanReady -> event.mealPlanId
            is CreateMealPlanEvent.MealPlanSavedAsDraft -> event.mealPlanId
            else -> error("unexpected event $event")
        }
        return repository.observeMealPlan(id).first()?.days.orEmpty()
    }

    @Test
    fun `SaveMealPlan puts the included recipe in day 1 dinner after generation`() = runTest {
        val recipeId = UUID.randomUUID()
        repository.daysFromServer = listOf(serverDay())
        val wizard = wizardFor(recipeId)

        wizard.uiEvents.test {
            wizard.onAction(WizardAction.SaveMealPlan)
            val days = savedPlanDays(awaitItem())
            assertThat(days.single { it.dayIndex == 0 }.dinnerRecipeId).isEqualTo(recipeId)
        }
    }

    @Test
    fun `SaveMealPlan with an included recipe reports ready even when generation found nothing`() = runTest {
        val recipeId = UUID.randomUUID()
        val wizard = wizardFor(recipeId)

        wizard.uiEvents.test {
            wizard.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanReady::class.java)
            assertThat(savedPlanDays(event).single().dinnerRecipeId).isEqualTo(recipeId)
        }
    }

    @Test
    fun `a recipe picked for a date starts the plan on that date, ahead of the default`() = runTest {
        val picked = today.plusDays(4)
        // Meals today and tomorrow would otherwise default the start to the day after.
        repository.emitPlans(existingPlan(name = "Plan", createdAt = now, lengthDays = 2, plannedDays = 2))

        val wizard = wizardFor(UUID.randomUUID(), MealSlot.DINNER, startDate = picked)

        assertThat(wizard.uiState.value.startDate).isEqualTo(picked)
        wizard.uiEvents.test {
            wizard.onAction(WizardAction.SaveMealPlan)
            val id = (awaitItem() as CreateMealPlanEvent.MealPlanReady).mealPlanId
            assertThat(repository.observeMealPlan(id).first()?.startDate).isEqualTo(picked)
        }
    }

    @Test
    fun `a lunch pick defaults the plan to lunches and dinners and fills day 1 lunch`() = runTest {
        val recipeId = UUID.randomUUID()
        val wizard = wizardFor(recipeId, MealSlot.LUNCH)

        assertThat(wizard.uiState.value.mealType).isEqualTo(MealType.DINNER_AND_LUNCH)
        wizard.uiEvents.test {
            wizard.onAction(WizardAction.SaveMealPlan)
            val first = savedPlanDays(awaitItem()).single { it.dayIndex == 0 }
            assertThat(first.lunchRecipeId).isEqualTo(recipeId)
            assertThat(first.dinnerRecipeId).isNull()
        }
    }

    @Test
    fun `a lunch pick moves to dinner when the user switches the plan to dinners only`() = runTest {
        val recipeId = UUID.randomUUID()
        val wizard = wizardFor(recipeId, MealSlot.LUNCH)
        wizard.onAction(WizardAction.SetMealType(MealType.DINNER))

        wizard.uiEvents.test {
            wizard.onAction(WizardAction.SaveMealPlan)
            val first = savedPlanDays(awaitItem()).single { it.dayIndex == 0 }
            assertThat(first.dinnerRecipeId).isEqualTo(recipeId)
            assertThat(first.lunchRecipeId).isNull()
        }
    }

    @Test
    fun `SaveMealPlan without an included recipe is unchanged`() = runTest {
        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanSavedAsDraft::class.java)
            assertThat(savedPlanDays(event)).isEmpty()
        }
    }

    // --- Save ---

    @Test
    fun `SaveMealPlan emits MealPlanReady when the server returns a schedule`() = runTest {
        repository.daysFromServer = listOf(serverDay())

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanReady::class.java)
        }
    }

    @Test
    fun `SaveMealPlan emits MealPlanSavedAsDraft when the server accepts but returns no days`() = runTest {
        // The server accepts generation but the pull doesn't come back with any days (e.g. a
        // race, or an empty candidate pool). With no local recipes either, there is nothing left
        // to fall back to.
        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanSavedAsDraft::class.java)
        }
    }

    @Test
    fun `SaveMealPlan emits MealPlanSavedAsDraft when sync fails and there are no local recipes`() = runTest {
        syncExecutor.shouldThrow = true
        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanSavedAsDraft::class.java)
        }
    }

    @Test
    fun `SaveMealPlan emits MealPlanSavedAsDraft when generation fails and there are no local recipes`() = runTest {
        repository.shouldFailGeneration = true
        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanSavedAsDraft::class.java)
        }
    }

    @Test
    fun `SaveMealPlan falls back to on-device generation when sync fails`() = runTest {
        syncExecutor.shouldThrow = true
        recipesRepository.setRecipePreviewsToEmit(listOf(recipePreview1, recipePreview2))
        // The wizard defaults to COLLECTION_ONLY, which draws from bookmarks.
        collectionsRepository.setBookmarkedIds(setOf(recipePreview1.uuid, recipePreview2.uuid))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanReady::class.java)
        }

        val userId = sessionManager.getCurrentUserId()!!
        val plan = repository.observeMealPlansForUser(userId).first().single()
        assertThat(repository.locallyGeneratedIds).containsExactly(plan.uuid)
        assertThat(plan.days).hasSize(plan.preferences.planLengthDays)
        assertThat(plan.status).isEqualTo(MealPlanStatus.READY)
    }

    @Test
    fun `SaveMealPlan prefers the server schedule over on-device generation`() = runTest {
        repository.daysFromServer = listOf(serverDay())
        recipesRepository.setRecipePreviewsToEmit(listOf(recipePreview1, recipePreview2))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            awaitItem()
        }

        assertThat(repository.locallyGeneratedIds).isEmpty()
    }

    @Test
    fun `SaveMealPlan persists plan with correct preferences`() = runTest {
        viewModel.onAction(WizardAction.SetPlanLength(3))
        viewModel.onAction(WizardAction.SetMealType(MealType.DINNER_AND_LUNCH))
        viewModel.onAction(WizardAction.SetServings(4))
        viewModel.onAction(WizardAction.ToggleDietaryRestriction(DietaryRestriction.VEGAN))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            awaitItem()
        }

        val userId = sessionManager.getCurrentUserId()!!
        val saved = repository.observeMealPlansForUser(userId).first()
        assertThat(saved).hasSize(1)
        val plan = saved.first()
        assertThat(plan.preferences.planLengthDays).isEqualTo(3)
        assertThat(plan.preferences.mealType).isEqualTo(MealType.DINNER_AND_LUNCH)
        assertThat(plan.preferences.servingsPerMeal).isEqualTo(4)
        assertThat(plan.preferences.dietaryRestrictions).containsExactly(DietaryRestriction.VEGAN)
        assertThat(plan.name).contains("3")
    }

    @Test
    fun `SaveMealPlan resets isSaving to false after success`() = runTest {
        repository.daysFromServer = listOf(serverDay())
        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            awaitItem()
        }
        assertThat(viewModel.uiState.value.isSaving).isFalse()
    }

    @Test
    fun `SaveMealPlan emits ShowError when repository throws`() = runTest {
        repository.shouldThrowOnCreate = true

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.ShowError::class.java)
            assertThat((event as CreateMealPlanEvent.ShowError).message)
                .isEqualTo(R.string.meal_plan_save_error)
        }
    }

    @Test
    fun `SaveMealPlan resets isSaving to false after error`() = runTest {
        repository.shouldThrowOnCreate = true

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            awaitItem()
        }
        assertThat(viewModel.uiState.value.isSaving).isFalse()
    }

    // --- Save for later ---

    @Test
    fun `save for later is off by default and does not gate Next`() = runTest {
        val state = viewModel.uiState.value
        assertThat(state.saveForLater).isFalse()
        assertThat(state.canProceedFromPreferences).isTrue()
    }

    @Test
    fun `Next is gated on a title once save for later is on`() = runTest {
        viewModel.onAction(WizardAction.SetSaveForLater(true))
        assertThat(viewModel.uiState.value.canProceedFromPreferences).isFalse()

        viewModel.onAction(WizardAction.SetSavedTitle("   "))
        assertThat(viewModel.uiState.value.canProceedFromPreferences).isFalse()

        viewModel.onAction(WizardAction.SetSavedTitle("Weeknights"))
        assertThat(viewModel.uiState.value.canProceedFromPreferences).isTrue()
    }

    @Test
    fun `turning save for later off keeps the typed title and stops gating Next`() = runTest {
        viewModel.onAction(WizardAction.SetSaveForLater(true))
        viewModel.onAction(WizardAction.SetSavedTitle("Weeknights"))
        viewModel.onAction(WizardAction.SetSaveForLater(false))

        assertThat(viewModel.uiState.value.savedTitle).isEqualTo("Weeknights")
        assertThat(viewModel.uiState.value.canProceedFromPreferences).isTrue()
    }

    @Test
    fun `SetSavedTitle caps the title at 60 characters`() = runTest {
        viewModel.onAction(WizardAction.SetSavedTitle("x".repeat(80)))
        assertThat(viewModel.uiState.value.savedTitle).hasLength(SavedMealPlan.MAX_TITLE_LENGTH)
    }

    @Test
    fun `SaveMealPlan with save for later saves the template and names the plan after it`() = runTest {
        repository.daysFromServer = listOf(serverDay())
        coEvery { imageStore.writeFromUri(viewModel.savedPlanId, "content://photo") } returns "/files/hero.jpg"
        viewModel.onAction(WizardAction.SetSaveForLater(true))
        viewModel.onAction(WizardAction.SetSavedTitle("  Weeknights  "))
        viewModel.onAction(WizardAction.SavedImagePicked("content://photo"))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanReady::class.java)
            val planId = (event as CreateMealPlanEvent.MealPlanReady).mealPlanId

            val call = savedRepository.saveCalls.single()
            assertThat(call.savedPlanId).isEqualTo(viewModel.savedPlanId)
            assertThat(call.userId).isEqualTo(testUserId)
            assertThat(call.mealPlanId).isEqualTo(planId)
            assertThat(call.title).isEqualTo("Weeknights")
            assertThat(call.heroImagePath).isEqualTo("/files/hero.jpg")
            assertThat(repository.observeMealPlan(planId).first()?.name).isEqualTo("Weeknights")
        }
    }

    @Test
    fun `SaveMealPlan with save for later off saves nothing and keeps the default name`() = runTest {
        repository.daysFromServer = listOf(serverDay())
        viewModel.onAction(WizardAction.SetSavedTitle("Weeknights")) // typed, then toggled off

        viewModel.uiEvents.test {
            val event = run {
                viewModel.onAction(WizardAction.SaveMealPlan)
                awaitItem() as CreateMealPlanEvent.MealPlanReady
            }
            assertThat(savedRepository.saveCalls).isEmpty()
            assertThat(repository.observeMealPlan(event.mealPlanId).first()?.name).isEqualTo("5-day meal plan")
        }
    }

    @Test
    fun `a save failure on a DRAFT navigates to the plan once, flagged, with no ShowError`() = runTest {
        // No days from the server and no local recipes: the plan stays a DRAFT, which cannot be saved.
        savedRepository.saveFailure = IllegalStateException("plan has no days")
        viewModel.onAction(WizardAction.SetSaveForLater(true))
        viewModel.onAction(WizardAction.SetSavedTitle("Weeknights"))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            val navigation = awaitItem()
            assertThat(navigation).isInstanceOf(CreateMealPlanEvent.MealPlanSavedAsDraft::class.java)
            assertThat((navigation as CreateMealPlanEvent.MealPlanSavedAsDraft).savedPlanFailed).isTrue()
            val planId = navigation.mealPlanId
            assertThat(repository.observeMealPlan(planId).first()).isNotNull()
        }
    }

    @Test
    fun `a failed image copy sets the flag, leaves no path and does not block the save`() = runTest {
        repository.daysFromServer = listOf(serverDay())
        coEvery { imageStore.writeFromUri(any(), any()) } returns null
        viewModel.onAction(WizardAction.SetSaveForLater(true))
        viewModel.onAction(WizardAction.SetSavedTitle("Weeknights"))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SavedImagePicked("content://broken"))
            expectNoEvents()
            assertThat(viewModel.uiState.value.savedImageFailed).isTrue()
            assertThat(viewModel.uiState.value.savedImagePath).isNull()
            assertThat(viewModel.uiState.value.isImportingImage).isFalse()

            viewModel.onAction(WizardAction.SaveMealPlan)
            assertThat(awaitItem()).isInstanceOf(CreateMealPlanEvent.MealPlanReady::class.java)
            assertThat(savedRepository.saveCalls.single().heroImagePath).isNull()
        }
    }

    @Test
    fun `a later successful pick clears the image-failed flag`() = runTest {
        coEvery { imageStore.writeFromUri(any(), "content://broken") } returns null
        coEvery { imageStore.writeFromUri(any(), "content://ok") } returns "/files/hero.jpg"
        viewModel.onAction(WizardAction.SavedImagePicked("content://broken"))
        assertThat(viewModel.uiState.value.savedImageFailed).isTrue()

        viewModel.onAction(WizardAction.SavedImagePicked("content://ok"))

        assertThat(viewModel.uiState.value.savedImageFailed).isFalse()
        assertThat(viewModel.uiState.value.savedImagePath).isEqualTo("/files/hero.jpg")
    }

    @Test
    fun `switching save for later off clears the image-failed flag`() = runTest {
        coEvery { imageStore.writeFromUri(any(), any()) } returns null
        viewModel.onAction(WizardAction.SavedImagePicked("content://broken"))

        viewModel.onAction(WizardAction.SetSaveForLater(false))

        assertThat(viewModel.uiState.value.savedImageFailed).isFalse()
    }

    @Test
    fun `RemoveSavedImage clears the path and deletes the copied file`() = runTest {
        coEvery { imageStore.writeFromUri(any(), any()) } returns "/files/hero.jpg"
        viewModel.onAction(WizardAction.SavedImagePicked("content://photo"))
        assertThat(viewModel.uiState.value.savedImagePath).isEqualTo("/files/hero.jpg")

        viewModel.onAction(WizardAction.RemoveSavedImage)

        assertThat(viewModel.uiState.value.savedImagePath).isNull()
        coVerify { imageStore.delete(viewModel.savedPlanId) }
    }

    @Test
    fun `dismissing the picker changes nothing`() = runTest {
        viewModel.onAction(WizardAction.SavedImagePicked(null))
        assertThat(viewModel.uiState.value.isImportingImage).isFalse()
        assertThat(viewModel.uiState.value.savedImagePath).isNull()
        coVerify(exactly = 0) { imageStore.writeFromUri(any(), any()) }
    }

    // --- Collection too small ---

    @Test
    fun `collectionTooSmall is true and recipeSource defaults to INCLUDE_PUBLIC when under 10 saved recipes`() = runTest {
        val vm = createViewModel(savedRecipeCount = 9)
        val state = vm.uiState.value
        assertThat(state.collectionTooSmall).isTrue()
        assertThat(state.recipeSource).isEqualTo(RecipeSource.INCLUDE_PUBLIC)
    }

    @Test
    fun `collectionTooSmall is false when user has 10 or more saved recipes`() = runTest {
        val vm = createViewModel(savedRecipeCount = 10)
        val state = vm.uiState.value
        assertThat(state.collectionTooSmall).isFalse()
        assertThat(state.recipeSource).isEqualTo(RecipeSource.COLLECTION_ONLY)
    }

    @Test
    fun `SetRecipeSource to COLLECTION_ONLY is ignored when collection is too small`() = runTest {
        val vm = createViewModel(savedRecipeCount = 5)
        vm.onAction(WizardAction.SetRecipeSource(RecipeSource.COLLECTION_ONLY))
        assertThat(vm.uiState.value.recipeSource).isEqualTo(RecipeSource.INCLUDE_PUBLIC)
    }

    // --- Session-based generation routing ---
    // See GenerateMealPlanUseCase: the path taken depends on session type (Anonymous vs
    // Authenticated) *and* recipeSource, not just one or the other.

    @Test
    fun `anonymous plus COLLECTION_ONLY never calls the network, goes straight to local generation`() = runTest {
        anonymousSession()
        recipesRepository.setRecipePreviewsToEmit(listOf(recipePreview1, recipePreview2))
        collectionsRepository.setBookmarkedIds(setOf(recipePreview1.uuid, recipePreview2.uuid))
        val vm = createViewModel() // default recipeSource is COLLECTION_ONLY

        vm.uiEvents.test {
            vm.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanReady::class.java)
        }

        assertThat(repository.generationRequestedIds).isEmpty()
        assertThat(repository.statelessGenerationRequestedIds).isEmpty()
        assertThat(repository.locallyGeneratedIds).hasSize(1)
    }

    @Test
    fun `anonymous plus COLLECTION_ONLY with no local recipes saves as draft without any network call`() = runTest {
        anonymousSession()
        val vm = createViewModel() // no local recipes seeded (setup default)

        vm.uiEvents.test {
            vm.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanSavedAsDraft::class.java)
        }

        assertThat(repository.generationRequestedIds).isEmpty()
        assertThat(repository.statelessGenerationRequestedIds).isEmpty()
    }

    @Test
    fun `anonymous plus INCLUDE_PUBLIC uses the stateless endpoint, not requestGeneration`() = runTest {
        anonymousSession()
        repository.daysFromStatelessServer = listOf(serverDay())
        val vm = createViewModel()
        vm.onAction(WizardAction.SetRecipeSource(RecipeSource.INCLUDE_PUBLIC))

        vm.uiEvents.test {
            vm.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanReady::class.java)
        }

        assertThat(repository.statelessGenerationRequestedIds).hasSize(1)
        assertThat(repository.generationRequestedIds).isEmpty()
        assertThat(syncExecutor.syncCount).isEqualTo(0)
    }

    @Test
    fun `anonymous plus INCLUDE_PUBLIC falls back to local generation when the stateless call fails`() = runTest {
        anonymousSession()
        repository.shouldFailStatelessGeneration = true
        recipesRepository.setRecipePreviewsToEmit(listOf(recipePreview1, recipePreview2))
        val vm = createViewModel()
        vm.onAction(WizardAction.SetRecipeSource(RecipeSource.INCLUDE_PUBLIC))

        vm.uiEvents.test {
            vm.onAction(WizardAction.SaveMealPlan)
            val event = awaitItem()
            assertThat(event).isInstanceOf(CreateMealPlanEvent.MealPlanReady::class.java)
        }

        assertThat(repository.statelessGenerationRequestedIds).hasSize(1)
        assertThat(repository.locallyGeneratedIds).hasSize(1)
    }

    @Test
    fun `authenticated session never calls the stateless endpoint, regardless of recipeSource`() = runTest {
        // authenticatedSession() is the default from setup()
        repository.daysFromServer = listOf(serverDay())
        viewModel.onAction(WizardAction.SetRecipeSource(RecipeSource.INCLUDE_PUBLIC))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            awaitItem()
        }

        assertThat(repository.generationRequestedIds).hasSize(1)
        assertThat(repository.statelessGenerationRequestedIds).isEmpty()
    }

    // --- Start date ---

    @Test
    fun `start date defaults to today when nothing is planned`() = runTest {
        assertThat(viewModel.uiState.value.startDate).isEqualTo(today)
    }

    @Test
    fun `start date defaults to the day after the last planned meal`() = runTest {
        // Given meals planned today and tomorrow
        repository.emitPlans(existingPlan(name = "Plan", createdAt = now, lengthDays = 2, plannedDays = 2))

        // When the wizard opens
        val vm = createViewModel()

        // Then it defaults to the day after tomorrow
        assertThat(vm.uiState.value.startDate).isEqualTo(today.plusDays(2))
    }

    @Test
    fun `opened from the week view, the start date defaults within that week`() = runTest {
        // Given an empty week two weeks out, and a meal tomorrow
        repository.emitPlans(existingPlan(name = "Plan", createdAt = now, lengthDays = 2, plannedDays = 2))
        val browsedWeek = today.plusDays(14)

        // When the wizard opens from that week
        val vm = createViewModel(
            savedStateHandle = androidx.lifecycle.SavedStateHandle(
                mapOf(com.tenmilelabs.chefai.core.ui.navigation.AppDestinationArgs.WEEK_START_ARG to browsedWeek.toString())
            ),
        )

        // Then it defaults to that week's first day, ignoring meals outside it
        assertThat(vm.uiState.value.startDate).isEqualTo(browsedWeek)
    }

    @Test
    fun `SetStartDate overrides the default`() = runTest {
        viewModel.onAction(WizardAction.SetStartDate(today.plusDays(5)))

        assertThat(viewModel.uiState.value.startDate).isEqualTo(today.plusDays(5))
    }

    @Test
    fun `SaveMealPlan persists the chosen start date`() = runTest {
        viewModel.onAction(WizardAction.SetStartDate(today.plusDays(3)))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)
            awaitItem()
        }

        val saved = repository.observeMealPlansForUser(testUserId).first().single()
        assertThat(saved.startDate).isEqualTo(today.plusDays(3))
    }

    @Test
    fun `SaveMealPlan checks overlap from the chosen start date`() = runTest {
        // Given a 3-day plan covering today through the day after tomorrow
        repository.emitPlans(existingPlan(name = "Current", createdAt = now, lengthDays = 3))

        // When the new plan starts the day after it ends
        viewModel.onAction(WizardAction.SetStartDate(today.plusDays(3)))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)

            // Then there is no overlap to report
            val event = awaitItem() as CreateMealPlanEvent.MealPlanSavedAsDraft
            assertThat(event.overlappingPlanName).isNull()
        }
    }

    // --- Overlap notice ---

    @Test
    fun `SaveMealPlan names an existing plan the new one overlaps`() = runTest {
        // Given a 3-day plan created yesterday (it still covers today and tomorrow)
        repository.emitPlans(existingPlan(name = "3-day meal plan", createdAt = now.minusDays(1), lengthDays = 3))

        viewModel.uiEvents.test {
            // When a 5-day plan is created today
            viewModel.onAction(WizardAction.SaveMealPlan)

            // Then the outcome names the overlapped plan
            val event = awaitItem() as CreateMealPlanEvent.MealPlanSavedAsDraft
            assertThat(event.overlappingPlanName).isEqualTo("3-day meal plan")
        }
    }

    @Test
    fun `SaveMealPlan names no plan when existing plans have already ended`() = runTest {
        // Given a 3-day plan that ended yesterday
        repository.emitPlans(existingPlan(name = "Last week", createdAt = now.minusDays(3), lengthDays = 3))

        viewModel.uiEvents.test {
            viewModel.onAction(WizardAction.SaveMealPlan)

            val event = awaitItem() as CreateMealPlanEvent.MealPlanSavedAsDraft
            assertThat(event.overlappingPlanName).isNull()
        }
    }

    private fun existingPlan(
        name: String,
        createdAt: java.time.ZonedDateTime,
        lengthDays: Int,
        plannedDays: Int = 0,
    ): MealPlan {
        val millis = createdAt.toInstant().toEpochMilli()
        return MealPlan(
            uuid = UUID.randomUUID(),
            userId = testUserId,
            name = name,
            preferences = MealPlanPreferences(
                planLengthDays = lengthDays,
                mealType = MealType.DINNER,
                dietaryRestrictions = emptySet(),
                recipeSource = RecipeSource.COLLECTION_ONLY,
                maxPrepTimeMinutes = null,
                servingsPerMeal = 2,
                batchCooking = false,
                leftoverFriendly = false,
                varietyPreference = VarietyPreference.MEDIUM,
            ),
            status = MealPlanStatus.READY,
            createdAt = millis,
            updatedAt = millis,
            days = (0 until plannedDays).map { index ->
                MealPlanDay(
                    uuid = UUID.randomUUID(),
                    dayIndex = index,
                    dinnerRecipeId = UUID.randomUUID(),
                    lunchRecipeId = null,
                )
            },
        )
    }

    /** A day standing in for one the backend generator produced. */
    private fun serverDay() = MealPlanDay(
        uuid = UUID.randomUUID(),
        dayIndex = 0,
        dinnerRecipeId = UUID.randomUUID(),
        lunchRecipeId = null,
    )
}
