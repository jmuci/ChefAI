package com.tenmilelabs.chefai.recipes.ui.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.tenmilelabs.chefai.collections.data.repository.FakeCollectionsRepository
import com.tenmilelabs.chefai.core.data.local.UuidV7Generator
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeDraftDao
import com.tenmilelabs.chefai.core.data.local.room.relations.RecipeIngredient
import com.tenmilelabs.chefai.core.data.local.util.RecipePrivacy
import com.tenmilelabs.chefai.core.domain.model.RecipeLanguage
import com.tenmilelabs.chefai.core.domain.model.RecipeStep
import com.tenmilelabs.chefai.core.ui.navigation.AppDestinationArgs
import com.tenmilelabs.chefai.core.data.repository.FakeMetadataRepository
import com.tenmilelabs.chefai.core.data.repository.FakeUserPreferencesRepository
import com.tenmilelabs.chefai.core.testutil.createTestSessionManager
import com.tenmilelabs.chefai.core.testutil.recipe1
import com.tenmilelabs.chefai.core.util.MainCoroutineRule
import com.tenmilelabs.chefai.recipes.data.mapper.toRecipeDraftEntity
import com.tenmilelabs.chefai.recipes.data.repository.FakeRecipesRepository
import com.tenmilelabs.chefai.recipes.domain.model.EditorMode
import com.tenmilelabs.chefai.recipes.domain.model.RecipeDraft
import com.tenmilelabs.chefai.recipes.domain.usecase.CachePickedImage
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeEditorViewModelTest {

    @get:Rule
    val mainCoroutineRule = MainCoroutineRule()

    private lateinit var recipesRepository: FakeRecipesRepository
    private lateinit var collectionsRepository: FakeCollectionsRepository
    private lateinit var metadataRepository: FakeMetadataRepository
    private lateinit var recipeDraftDao: FakeRecipeDraftDao
    private lateinit var cachePickedImage: CachePickedImage
    private lateinit var userPreferencesRepository: FakeUserPreferencesRepository

    @Before
    fun setup() {
        recipesRepository = FakeRecipesRepository()
        collectionsRepository = FakeCollectionsRepository()
        metadataRepository = FakeMetadataRepository()
        recipeDraftDao = FakeRecipeDraftDao()
        userPreferencesRepository = FakeUserPreferencesRepository(initialFallbackLanguage = RecipeLanguage.FRENCH)
        cachePickedImage = CachePickedImage(
            recipeImageStore = mockk(relaxed = true),
            ioDispatcher = mainCoroutineRule.testDispatcher,
        )
    }

    private fun createViewModel(
        recipeId: String? = null,
        draftId: String? = null,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ): RecipeEditorViewModel {
        savedStateHandle.apply {
            if (recipeId != null) set(AppDestinationArgs.RECIPE_ID_ARG, recipeId)
            if (draftId != null) set(AppDestinationArgs.DRAFT_ID_ARG, draftId)
        }
        return RecipeEditorViewModel(
            recipesRepository = recipesRepository,
            collectionsRepository = collectionsRepository,
            metadataRepository = metadataRepository,
            sessionManager = createTestSessionManager(
                testScope = TestScope(StandardTestDispatcher()),
            ),
            recipeDraftDao = recipeDraftDao,
            cachePickedImage = cachePickedImage,
            userPreferencesRepository = userPreferencesRepository,
            ioDispatcher = mainCoroutineRule.testDispatcher,
            savedStateHandle = savedStateHandle,
        )
    }

    // --- Mode Detection ---

    @Test
    fun `create mode when no recipeId in SavedStateHandle`() = runTest {
        val vm = createViewModel()
        assertEquals(EditorMode.Create, vm.mode)
        assertFalse(vm.state.value.isLoading)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `edit mode when recipeId present in SavedStateHandle`() = runTest {
        val recipeId = recipe1.uuid.toString()
        recipesRepository.addStoredRecipe(recipe1)

        val vm = createViewModel(recipeId = recipeId)
        assertTrue(vm.mode is EditorMode.Edit)
        assertEquals(recipe1.uuid, (vm.mode as EditorMode.Edit).recipeId)
        vm.viewModelScope.cancel()
    }

    // --- Seeded Draft (recipe URL import hand-off) ---

    @Test
    fun `draftId arg stays in create mode and adopts the draft id`() = runTest {
        val draftId = UuidV7Generator.newId()

        val vm = createViewModel(draftId = draftId.toString())

        assertEquals(EditorMode.Create, vm.mode)
        assertEquals(draftId, vm.state.value.recipeId)
        assertFalse(vm.state.value.isLoading)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `seeded draft populates editor state and is immediately valid`() = runTest {
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(completeImportedDraft(draftId).toRecipeDraftEntity())

        val vm = createViewModel(draftId = draftId.toString())

        val state = vm.state.value
        assertEquals("Scraped Pancakes", state.recipeFields.title)
        assertEquals("From a food blog", state.recipeFields.description)
        assertEquals("5", state.recipeFields.prepTimeMinutes)
        assertEquals("15", state.recipeFields.cookTimeMinutes)
        assertEquals("4", state.recipeFields.servings)
        assertEquals("https://example.com/pancakes", state.recipeFields.externalUrl)
        assertEquals(1, state.ingredients.selectedIngredients.size)
        assertEquals(1, state.steps.steps.size)
        // The whole point of the import hand-off: the user can save without touching anything.
        assertTrue(state.isFormValid)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `seeded PUBLIC draft leaves the privacy toggle PUBLIC`() = runTest {
        // Regression guard: populateFromDraft must copy draft.privacy into RecipeFields, or every
        // imported draft would silently reset to the RecipeFields default of PRIVATE on open.
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(
            completeImportedDraft(draftId).copy(privacy = RecipePrivacy.PUBLIC).toRecipeDraftEntity()
        )

        val vm = createViewModel(draftId = draftId.toString())

        assertEquals(RecipePrivacy.PUBLIC, vm.state.value.recipeFields.privacy)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `a seeded draft's language survives into the saved recipe`() = runTest {
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(completeImportedDraft(draftId).copy(languageCode = "es").toRecipeDraftEntity())

        val vm = createViewModel(draftId = draftId.toString())
        assertEquals("es", vm.state.value.recipeFields.languageCode)
        vm.dispatch(EditorAction.Save)

        assertEquals("es", recipesRepository.lastCreatedRecipe?.languageCode)
        vm.viewModelScope.cancel()
    }

    // --- Language ---

    @Test
    fun `a recipe written from scratch starts in the fallback language without asking`() = runTest {
        val vm = createViewModel()

        assertEquals("fr", vm.state.value.recipeFields.languageCode)
        assertNull(vm.state.value.languagePrompt)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `an import whose language is a guess opens the prompt on that guess`() = runTest {
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(
            completeImportedDraft(draftId).copy(languageCode = "es", languageNeedsConfirmation = true)
                .toRecipeDraftEntity()
        )

        val vm = createViewModel(draftId = draftId.toString())

        assertEquals(LanguagePrompt(selectedCode = "es", saveOnConfirm = false), vm.state.value.languagePrompt)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `an import with no language guess opens the prompt on the fallback language`() = runTest {
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(
            completeImportedDraft(draftId).copy(languageCode = null, languageNeedsConfirmation = true)
                .toRecipeDraftEntity()
        )

        val vm = createViewModel(draftId = draftId.toString())

        assertEquals("fr", vm.state.value.languagePrompt?.selectedCode)
        // Never written onto the recipe until the user confirms.
        assertNull(vm.state.value.recipeFields.languageCode)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `a confidently detected import opens no prompt`() = runTest {
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(
            completeImportedDraft(draftId).copy(languageCode = "es", languageNeedsConfirmation = false)
                .toRecipeDraftEntity()
        )

        val vm = createViewModel(draftId = draftId.toString())

        assertNull(vm.state.value.languagePrompt)
        assertEquals("es", vm.state.value.recipeFields.languageCode)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `saving with an unconfirmed language asks first and does not save`() = runTest {
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(
            completeImportedDraft(draftId).copy(languageCode = "es", languageNeedsConfirmation = true)
                .toRecipeDraftEntity()
        )
        val vm = createViewModel(draftId = draftId.toString())
        vm.dispatch(EditorAction.LanguagePromptDismissed)

        vm.dispatch(EditorAction.Save)

        assertEquals(LanguagePrompt(selectedCode = "es", saveOnConfirm = true), vm.state.value.languagePrompt)
        assertNull(recipesRepository.lastCreatedRecipe)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `confirming a prompt that Save opened carries on saving in the chosen language`() = runTest {
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(
            completeImportedDraft(draftId).copy(languageCode = "es", languageNeedsConfirmation = true)
                .toRecipeDraftEntity()
        )
        val vm = createViewModel(draftId = draftId.toString())
        vm.dispatch(EditorAction.LanguagePromptDismissed)
        vm.dispatch(EditorAction.Save)

        vm.dispatch(EditorAction.LanguagePromptSelectionChanged("pt"))
        vm.dispatch(EditorAction.LanguagePromptConfirmed)

        assertEquals("pt", recipesRepository.lastCreatedRecipe?.languageCode)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `confirming the prompt opened on load does not save`() = runTest {
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(
            completeImportedDraft(draftId).copy(languageCode = "es", languageNeedsConfirmation = true)
                .toRecipeDraftEntity()
        )
        val vm = createViewModel(draftId = draftId.toString())

        vm.dispatch(EditorAction.LanguagePromptConfirmed)

        assertNull(recipesRepository.lastCreatedRecipe)
        assertFalse(vm.state.value.recipeFields.languageNeedsConfirmation)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `saving a seeded draft takes the create path not update`() = runTest {
        val draftId = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(completeImportedDraft(draftId).toRecipeDraftEntity())

        val vm = createViewModel(draftId = draftId.toString())
        vm.dispatch(EditorAction.Save)

        assertEquals("Scraped Pancakes", recipesRepository.lastCreatedRecipe?.title)
        assertNull(recipesRepository.lastUpdatedRecipe)
        // Source URL survives the round trip into the saved recipe.
        assertEquals(
            "https://example.com/pancakes",
            recipesRepository.lastCreatedRecipe?.recipeExternalUrl,
        )
        vm.viewModelScope.cancel()
    }

    @Test
    fun `malformed recipeId arg falls back to create mode instead of crashing`() = runTest {
        val vm = createViewModel(recipeId = "not-a-uuid")

        assertEquals(EditorMode.Create, vm.mode)
        assertFalse(vm.state.value.isLoading)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `malformed draftId arg falls back to a fresh recipe id`() = runTest {
        val vm = createViewModel(draftId = "not-a-uuid")

        assertEquals(EditorMode.Create, vm.mode)
        assertNotNull(vm.state.value.recipeId)
        assertTrue(vm.state.value.recipeFields.title.isEmpty())
        vm.viewModelScope.cancel()
    }

    /**
     * Mirrors what the recipe URL importer persists before handing off to the editor — including
     * `privacy = PRIVATE`, which is what [com.tenmilelabs.chefai.recipes.data.mapper.toRecipeDraft]
     * (the scraper mapper) always sets.
     */
    private fun completeImportedDraft(draftId: java.util.UUID) = RecipeDraft(
        recipeId = draftId,
        isNewRecipe = true,
        title = "Scraped Pancakes",
        description = "From a food blog",
        prepTimeMinutes = "5",
        cookTimeMinutes = "15",
        servings = "4",
        externalUrl = "https://example.com/pancakes",
        privacy = RecipePrivacy.PRIVATE,
        ingredients = listOf(
            RecipeIngredient(
                ingredientId = UuidV7Generator.newId(),
                ingredientDisplayName = "flour",
                quantity = 2.0,
                unit = "cup",
                allergenName = null,
                srcCategory = null,
                srcSubcategory = null,
            )
        ),
        steps = listOf(
            RecipeStep(
                uuid = UuidV7Generator.newId(),
                orderIndex = 0,
                instruction = "Mix everything together.",
            )
        ),
        updatedAt = 1L,
    )

    // --- Edit Mode Loading ---

    @Test
    fun `edit mode loads recipe and populates state`() = runTest {
        recipesRepository.addStoredRecipe(recipe1)

        val vm = createViewModel(recipeId = recipe1.uuid.toString())
        // UnconfinedTestDispatcher executes eagerly — loadRecipe completes immediately

        val state = vm.state.value
        assertFalse(state.isLoading)
        assertEquals(recipe1.title, state.recipeFields.title)
        assertEquals(recipe1.description, state.recipeFields.description)
        assertEquals(recipe1.prepTimeMinutes.toString(), state.recipeFields.prepTimeMinutes)
        assertEquals(recipe1.cookTimeMinutes.toString(), state.recipeFields.cookTimeMinutes)
        assertEquals(recipe1.servings.toString(), state.recipeFields.servings)
        assertEquals(recipe1.steps.size, state.steps.steps.size)
        assertNotNull(state.originalDraft)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `edit mode restores draft if one exists`() = runTest {
        recipesRepository.addStoredRecipe(recipe1)

        // Pre-save a draft with modified title
        val draft = RecipeDraft(
            recipeId = recipe1.uuid,
            isNewRecipe = false,
            title = "Modified Title",
            description = recipe1.description,
            prepTimeMinutes = recipe1.prepTimeMinutes.toString(),
            cookTimeMinutes = recipe1.cookTimeMinutes.toString(),
            servings = recipe1.servings.toString(),
            version = recipe1.version,
            updatedAt = System.currentTimeMillis(),
        )
        recipeDraftDao.saveDraft(draft.toRecipeDraftEntity())

        val vm = createViewModel(recipeId = recipe1.uuid.toString())

        assertEquals("Modified Title", vm.state.value.recipeFields.title)
        vm.viewModelScope.cancel()
    }

    // --- Save ---

    @Test
    fun `save in create mode calls createRecipe`() = runTest {
        val vm = createViewModel()

        // Fill required fields
        vm.dispatch(EditorAction.TitleChanged("New Recipe"))
        vm.dispatch(EditorAction.DescriptionChanged("Description"))
        vm.dispatch(EditorAction.PrepTimeChanged("10"))
        vm.dispatch(EditorAction.CookTimeChanged("20"))
        vm.dispatch(EditorAction.ServingsChanged("4"))
        vm.dispatch(EditorAction.IngredientQuantityChanged("200"))
        vm.dispatch(EditorAction.IngredientSelected("Flour", java.util.UUID.randomUUID()))
        vm.dispatch(EditorAction.StepInputChanged("Mix"))
        vm.dispatch(EditorAction.AddStep)

        assertTrue(vm.state.value.isFormValid)

        vm.dispatch(EditorAction.Save)

        assertNotNull(recipesRepository.lastCreatedRecipe)
        assertEquals("New Recipe", recipesRepository.lastCreatedRecipe?.title)
        assertFalse(vm.state.value.isSaving)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `a from-scratch create saves as PRIVATE by default`() = runTest {
        val vm = createViewModel()

        vm.dispatch(EditorAction.TitleChanged("New Recipe"))
        vm.dispatch(EditorAction.DescriptionChanged("Description"))
        vm.dispatch(EditorAction.PrepTimeChanged("10"))
        vm.dispatch(EditorAction.CookTimeChanged("20"))
        vm.dispatch(EditorAction.ServingsChanged("4"))
        vm.dispatch(EditorAction.IngredientQuantityChanged("200"))
        vm.dispatch(EditorAction.IngredientSelected("Flour", java.util.UUID.randomUUID()))
        vm.dispatch(EditorAction.StepInputChanged("Mix"))
        vm.dispatch(EditorAction.AddStep)
        // Privacy left untouched — the user never opened the toggle.

        vm.dispatch(EditorAction.Save)

        assertEquals(RecipePrivacy.PRIVATE, recipesRepository.lastCreatedRecipe?.privacy)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `toggling to PUBLIC before save persists PUBLIC`() = runTest {
        val vm = createViewModel()

        vm.dispatch(EditorAction.TitleChanged("New Recipe"))
        vm.dispatch(EditorAction.DescriptionChanged("Description"))
        vm.dispatch(EditorAction.PrepTimeChanged("10"))
        vm.dispatch(EditorAction.CookTimeChanged("20"))
        vm.dispatch(EditorAction.ServingsChanged("4"))
        vm.dispatch(EditorAction.IngredientQuantityChanged("200"))
        vm.dispatch(EditorAction.IngredientSelected("Flour", java.util.UUID.randomUUID()))
        vm.dispatch(EditorAction.StepInputChanged("Mix"))
        vm.dispatch(EditorAction.AddStep)
        vm.dispatch(EditorAction.PrivacyChanged(RecipePrivacy.PUBLIC))

        vm.dispatch(EditorAction.Save)

        assertEquals(RecipePrivacy.PUBLIC, recipesRepository.lastCreatedRecipe?.privacy)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `save in edit mode calls updateRecipe`() = runTest {
        recipesRepository.addStoredRecipe(recipe1)

        val vm = createViewModel(recipeId = recipe1.uuid.toString())

        // Modify title
        vm.dispatch(EditorAction.TitleChanged("Updated Title"))

        assertTrue(vm.state.value.isFormValid)

        vm.dispatch(EditorAction.Save)

        assertNotNull(recipesRepository.lastUpdatedRecipe)
        assertEquals("Updated Title", recipesRepository.lastUpdatedRecipe?.title)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `changing only privacy on a valid existing recipe keeps save enabled and persists it`() = runTest {
        // recipe1 already has ingredients and steps, so isFormValid is true the moment it loads —
        // PrivacyChanged doesn't call revalidate() (privacy isn't a required field), but it must not
        // regress an already-valid form either.
        recipesRepository.addStoredRecipe(recipe1.copy(privacy = RecipePrivacy.PRIVATE))

        val vm = createViewModel(recipeId = recipe1.uuid.toString())
        assertTrue(vm.state.value.isFormValid)

        vm.dispatch(EditorAction.PrivacyChanged(RecipePrivacy.PUBLIC))
        assertTrue(vm.state.value.isFormValid)

        vm.dispatch(EditorAction.Save)

        assertEquals(RecipePrivacy.PUBLIC, recipesRepository.lastUpdatedRecipe?.privacy)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `save clears draft from Room`() = runTest {
        val vm = createViewModel()

        val recipeId = vm.state.value.recipeId

        // Pre-save a draft
        val draft = RecipeDraft(recipeId = recipeId, isNewRecipe = true, title = "Draft", updatedAt = 1L)
        recipeDraftDao.saveDraft(draft.toRecipeDraftEntity())
        assertNotNull(recipeDraftDao.getDraft(recipeId))

        // Fill required fields and save
        vm.dispatch(EditorAction.TitleChanged("Recipe"))
        vm.dispatch(EditorAction.DescriptionChanged("Desc"))
        vm.dispatch(EditorAction.PrepTimeChanged("5"))
        vm.dispatch(EditorAction.CookTimeChanged("10"))
        vm.dispatch(EditorAction.ServingsChanged("2"))
        vm.dispatch(EditorAction.IngredientQuantityChanged("100"))
        vm.dispatch(EditorAction.IngredientSelected("Salt", java.util.UUID.randomUUID()))
        vm.dispatch(EditorAction.StepInputChanged("Cook"))
        vm.dispatch(EditorAction.AddStep)

        vm.dispatch(EditorAction.Save)

        // Draft should be cleared
        assertNull(recipeDraftDao.getDraft(recipeId))
        vm.viewModelScope.cancel()
    }

    @Test
    fun `save does nothing when form is invalid`() = runTest {
        val vm = createViewModel()

        assertFalse(vm.state.value.isFormValid)
        vm.dispatch(EditorAction.Save)

        assertNull(recipesRepository.lastCreatedRecipe)
        assertFalse(vm.state.value.isSaving)
        vm.viewModelScope.cancel()
    }

    // --- Delete ---

    @Test
    fun `delete calls softDeleteRecipe and clears draft`() = runTest {
        recipesRepository.addStoredRecipe(recipe1)

        val vm = createViewModel(recipeId = recipe1.uuid.toString())

        // Pre-save a draft
        val draft = RecipeDraft(
            recipeId = recipe1.uuid, isNewRecipe = false, title = "Draft", updatedAt = 1L
        )
        recipeDraftDao.saveDraft(draft.toRecipeDraftEntity())

        vm.dispatch(EditorAction.ConfirmDelete)

        assertEquals(recipe1.uuid, recipesRepository.lastSoftDeletedId)
        assertNull(recipeDraftDao.getDraft(recipe1.uuid))
        assertFalse(vm.state.value.isDeleting)
        vm.viewModelScope.cancel()
    }

    // --- Discard ---

    @Test
    fun `discarding unsaved changes removes the auto-saved draft`() = runTest {
        recipesRepository.addStoredRecipe(recipe1)

        val vm = createViewModel(recipeId = recipe1.uuid.toString())
        val draft = RecipeDraft(
            recipeId = recipe1.uuid, isNewRecipe = false, title = "Half-typed edit", updatedAt = 1L
        )
        recipeDraftDao.saveDraft(draft.toRecipeDraftEntity())

        vm.dispatch(EditorAction.DiscardDraft)

        // Left behind, the draft outlives the discard and repopulates the editor on the next open.
        assertNull(recipeDraftDao.getDraft(recipe1.uuid))
        vm.viewModelScope.cancel()
    }

    @Test
    fun `discarding navigates back`() = runTest {
        val vm = createViewModel()

        vm.dispatch(EditorAction.DiscardDraft)

        assertEquals(EditorEffect.NavigateBack, vm.effects.first())
        vm.viewModelScope.cancel()
    }

    // --- Dispatch delegates to reducer ---

    @Test
    fun `dispatch TitleChanged updates state via reducer`() = runTest {
        val vm = createViewModel()
        vm.dispatch(EditorAction.TitleChanged("Hello"))
        assertEquals("Hello", vm.state.value.recipeFields.title)
        vm.viewModelScope.cancel()
    }

    // --- Orphaned new-recipe drafts (QA N5) ---

    private suspend fun storeDraft(isNewRecipe: Boolean, title: String, updatedAt: Long): java.util.UUID {
        val id = UuidV7Generator.newId()
        recipeDraftDao.saveDraft(
            RecipeDraft(recipeId = id, isNewRecipe = isNewRecipe, title = title, updatedAt = updatedAt)
                .toRecipeDraftEntity()
        )
        return id
    }

    @Test
    fun `create recipe resumes the latest new-recipe draft and adopts its id`() = runTest {
        // Given two orphaned new-recipe drafts and a newer draft of an existing recipe
        storeDraft(isNewRecipe = true, title = "Older", updatedAt = 1L)
        val latestId = storeDraft(isNewRecipe = true, title = "Latest", updatedAt = 2L)
        storeDraft(isNewRecipe = false, title = "Edit of a saved recipe", updatedAt = 3L)

        // When the user taps Create recipe
        val vm = createViewModel()

        // Then the editor continues the latest new-recipe draft under its id
        assertEquals("Latest", vm.state.value.recipeFields.title)
        assertEquals(latestId, vm.state.value.recipeId)
        assertTrue(vm.state.value.isDirty)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `discarding a resumed draft deletes it`() = runTest {
        // Given an orphaned draft resumed by Create recipe
        val draftId = storeDraft(isNewRecipe = true, title = "Orphan", updatedAt = 1L)
        val vm = createViewModel()

        // When the user closes the editor and picks Discard
        vm.dispatch(EditorAction.DiscardDraft)

        // Then the draft row is gone, so the next Create recipe starts empty
        assertNull(recipeDraftDao.getDraft(draftId))
        assertEquals(0, recipeDraftDao.count())
        vm.viewModelScope.cancel()
    }

    @Test
    fun `a seeded import draft never picks up another draft`() = runTest {
        // Given an orphaned new-recipe draft
        storeDraft(isNewRecipe = true, title = "Orphan", updatedAt = 1L)
        val importId = UuidV7Generator.newId()

        // When the editor opens for an import whose draft row isn't there
        val vm = createViewModel(draftId = importId.toString())

        // Then it keeps the import's id and doesn't show the orphan
        assertEquals(importId, vm.state.value.recipeId)
        assertEquals("", vm.state.value.recipeFields.title)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `a process-death restore keeps the adopted draft id`() = runTest {
        // Given Create recipe resumed an orphaned draft
        val draftId = storeDraft(isNewRecipe = true, title = "Orphan", updatedAt = 1L)
        val handle = SavedStateHandle()
        createViewModel(savedStateHandle = handle).viewModelScope.cancel()
        // ...and a newer orphan appears before the process dies
        storeDraft(isNewRecipe = true, title = "Newer", updatedAt = 5L)

        // When the editor is recreated from the same saved state
        val restored = createViewModel(savedStateHandle = handle)

        // Then it continues the same draft, not the newest one
        assertEquals(draftId, restored.state.value.recipeId)
        assertEquals("Orphan", restored.state.value.recipeFields.title)
        restored.viewModelScope.cancel()
    }

    @Test
    fun `create recipe with no drafts starts empty and clean`() = runTest {
        val vm = createViewModel()

        assertEquals("", vm.state.value.recipeFields.title)
        assertFalse(vm.state.value.isDirty)
        vm.viewModelScope.cancel()
    }

    // --- Save on ON_STOP (QA F10) ---

    @Test
    fun `screen stopping saves the draft without waiting for the auto-save tick`() = runTest {
        // Given a new recipe with a title typed seconds ago
        val vm = createViewModel()
        vm.dispatch(EditorAction.TitleChanged("Half-typed title"))
        assertEquals(0, recipeDraftDao.count())

        // When the app goes to the background
        vm.dispatch(EditorAction.ScreenStopped)

        // Then the draft is already in Room, so process death loses nothing
        val draft = recipeDraftDao.getDraft(vm.state.value.recipeId)
        assertEquals("Half-typed title", draft?.title)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `screen stopping with no edits writes no draft`() = runTest {
        // Given an untouched editor
        val vm = createViewModel()

        // When the app goes to the background
        vm.dispatch(EditorAction.ScreenStopped)

        // Then nothing is saved
        assertEquals(0, recipeDraftDao.count())
        vm.viewModelScope.cancel()
    }

    @Test
    fun `screen stopping after a discard does not write the draft back`() = runTest {
        // Given edits the user then discarded
        val vm = createViewModel()
        vm.dispatch(EditorAction.TitleChanged("Thrown away"))
        vm.dispatch(EditorAction.DiscardDraft)

        // When the editor stops on the way out
        vm.dispatch(EditorAction.ScreenStopped)

        // Then the discarded draft stays gone
        assertEquals(0, recipeDraftDao.count())
        vm.viewModelScope.cancel()
    }
}
