package com.tenmilelabs.chefai.core.data.sync

import com.google.common.truth.Truth.assertThat
import com.tenmilelabs.chefai.auth.domain.model.DeletedUser
import com.tenmilelabs.chefai.core.data.local.UuidV7Generator
import com.tenmilelabs.chefai.core.data.local.room.FakeTransactionRunner
import com.tenmilelabs.chefai.core.data.local.room.MealPlanDayEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeCookEventEntity
import com.tenmilelabs.chefai.core.data.sync.network.dto.CookEventAcceptedDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.CookEventErrorDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.CookEventPushResults
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncCookEventDto
import com.tenmilelabs.chefai.core.data.local.room.RecipeEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeIngredientEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeLabelCrossRef
import com.tenmilelabs.chefai.core.data.local.room.RecipeStepEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeTagCrossRef
import com.tenmilelabs.chefai.core.data.local.room.ShoppingListCheckEntity
import com.tenmilelabs.chefai.core.data.local.room.IngredientEntity
import com.tenmilelabs.chefai.core.data.local.room.BookmarkedRecipeEntity
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeAllergenDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeBookmarkedRecipeDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeMealPlanDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeSavedMealPlanDao
import com.tenmilelabs.chefai.core.data.local.room.SavedMealPlanEntity
import com.tenmilelabs.chefai.core.data.sync.network.dto.AcceptedEntityDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SavedMealPlanPushResults
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncErrorDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncSavedMealPlanDayDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncSavedMealPlanDto
import com.tenmilelabs.chefai.core.domain.model.User
import com.tenmilelabs.chefai.mealplans.data.local.SavedPlanImageStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeIngredientDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeLabelDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeImageStateDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeIngredientDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeLabelCrossRefDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeStepDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeTagCrossRefDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeCookEventDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeShoppingListCheckDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeSourceClassificationDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeSyncMetadataDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeTagDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeUserDao
import com.tenmilelabs.chefai.core.data.local.util.RecipePrivacy
import com.tenmilelabs.chefai.core.data.local.util.SyncState
import com.tenmilelabs.chefai.core.data.sync.mapper.toEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toMealPlanEntity
import com.tenmilelabs.chefai.core.data.sync.network.FakeSyncNetworkDataSource
import com.tenmilelabs.chefai.core.data.sync.network.dto.ConflictEntityDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncBookmarkPullDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncCreatorDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.BookmarkErrorDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.GroceryItemErrorDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.GroceryItemIdentifierDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.MealPlanPushResults
import com.tenmilelabs.chefai.core.data.sync.network.dto.GroceryItemPushResults
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncGroceryListItem
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncMealPlanDayDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncMealPlanDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncPullResponse
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncPushResponse
import com.tenmilelabs.chefai.core.data.sync.network.dto.GenerateMealPlanStatelessResponseDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.RecipeDetailResponseDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncIngredientDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncLabelDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncReferenceDataDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncRecipeDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncRecipeIngredientDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncRecipeStepDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncTagDto
import com.tenmilelabs.chefai.auth.domain.SessionManager
import com.tenmilelabs.chefai.core.testutil.createTestSessionManager
import com.tenmilelabs.chefai.recipes.data.network.FakeRecipeDetailNetworkDataSource
import com.tenmilelabs.chefai.recipes.data.network.RecipeDetailNetworkResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.util.UUID

@ExperimentalCoroutinesApi
class SyncOrchestratorTest {

    // SUT
    private lateinit var syncOrchestrator: SyncOrchestrator

    // Fakes
    private lateinit var recipeDao: FakeRecipeDao
    private lateinit var recipeStepDao: FakeRecipeStepDao
    private lateinit var allergenDao: FakeAllergenDao
    private lateinit var sourceClassificationDao: FakeSourceClassificationDao
    private lateinit var ingredientDao: FakeIngredientDao
    private lateinit var labelDao: FakeLabelDao
    private lateinit var tagDao: FakeTagDao
    private lateinit var recipeIngredientDao: FakeRecipeIngredientDao
    private lateinit var recipeTagCrossRefDao: FakeRecipeTagCrossRefDao
    private lateinit var recipeLabelCrossRefDao: FakeRecipeLabelCrossRefDao
    private lateinit var bookmarkedRecipeDao: FakeBookmarkedRecipeDao
    private lateinit var mealPlanDao: FakeMealPlanDao
    private lateinit var shoppingListCheckDao: FakeShoppingListCheckDao
    private lateinit var cookEventDao: FakeRecipeCookEventDao
    private lateinit var savedPlanDao: FakeSavedMealPlanDao
    private lateinit var savedPlanImageStore: SavedPlanImageStore
    private lateinit var sessionManager: SessionManager
    private lateinit var userDao: FakeUserDao
    private lateinit var syncMetadataDao: FakeSyncMetadataDao
    private lateinit var syncNetworkDataSource: FakeSyncNetworkDataSource
    private lateinit var recipeDetailNetworkDataSource: FakeRecipeDetailNetworkDataSource

    /** A pass-through TransactionRunner that just executes the block (no real transaction). */
    private val fakeTransactionRunner = FakeTransactionRunner()

    private val testDispatcher = StandardTestDispatcher()

    // Test data
    // The signed-in (here: anonymous) session's own id: push only sends rows the current user owns.
    private val creatorId: UUID by lazy { requireNotNull(sessionManager.getCurrentUserId()) }
    private val recipeId1 = UuidV7Generator.newId()
    private val recipeId2 = UuidV7Generator.newId()
    private val stepId1 = UuidV7Generator.newId()
    private val ingredientId1 = UuidV7Generator.newId()
    private val tagId1 = UuidV7Generator.newId()
    private val labelId1 = UuidV7Generator.newId()

    @Before
    fun setup() {
        recipeDao = FakeRecipeDao()
        recipeStepDao = FakeRecipeStepDao()
        recipeIngredientDao = FakeRecipeIngredientDao()
        allergenDao = FakeAllergenDao()
        sourceClassificationDao = FakeSourceClassificationDao()
        ingredientDao = FakeIngredientDao()
        labelDao = FakeLabelDao()
        tagDao = FakeTagDao()
        userDao = FakeUserDao()
        recipeTagCrossRefDao = FakeRecipeTagCrossRefDao()
        recipeLabelCrossRefDao = FakeRecipeLabelCrossRefDao()
        bookmarkedRecipeDao = FakeBookmarkedRecipeDao()
        mealPlanDao = FakeMealPlanDao()
        shoppingListCheckDao = FakeShoppingListCheckDao()
        cookEventDao = FakeRecipeCookEventDao()
        savedPlanDao = FakeSavedMealPlanDao()
        savedPlanImageStore = mockk(relaxed = true)
        sessionManager = createTestSessionManager(CoroutineScope(testDispatcher))
        syncMetadataDao = FakeSyncMetadataDao()
        syncNetworkDataSource = FakeSyncNetworkDataSource()
        recipeDetailNetworkDataSource = FakeRecipeDetailNetworkDataSource()

        syncOrchestrator = buildOrchestrator(sessionManager)
    }

    // --- Helper functions ---

    private fun buildOrchestrator(session: SessionManager) = SyncOrchestrator(
        syncNetworkDataSource = syncNetworkDataSource,
        recipeDetailNetworkDataSource = recipeDetailNetworkDataSource,
        recipeDao = recipeDao,
        recipeImageStateDao = FakeRecipeImageStateDao(),
        recipeStepDao = recipeStepDao,
        allergenDao = allergenDao,
        sourceClassificationDao = sourceClassificationDao,
        ingredientDao = ingredientDao,
        tagDao = tagDao,
        labelDao = labelDao,
        userDao = userDao,
        recipeIngredientDao = recipeIngredientDao,
        recipeTagCrossRefDao = recipeTagCrossRefDao,
        recipeLabelCrossRefDao = recipeLabelCrossRefDao,
        bookmarkedRecipeDao = bookmarkedRecipeDao,
        mealPlanDao = mealPlanDao,
        shoppingListCheckDao = shoppingListCheckDao,
        recipeCookEventDao = cookEventDao,
        savedMealPlanDao = savedPlanDao,
        savedPlanImageStore = savedPlanImageStore,
        sessionManager = session,
        syncMetadataDao = syncMetadataDao,
        transactionRunner = fakeTransactionRunner,
        ioDispatcher = testDispatcher
    )

    private fun createDirtyRecipe(
        uuid: UUID = UuidV7Generator.newId(),
        title: String = "Dirty Recipe",
        syncState: SyncState = SyncState.PENDING,
        updatedAt: Long = 1000L
    ): RecipeEntity = RecipeEntity(
        uuid = uuid,
        title = title,
        description = "Description",
        imageUrl = "",
        imageUrlThumbnail = "",
        prepTimeMinutes = 10,
        cookTimeMinutes = 20,
        servings = 4,
        creatorId = creatorId,
        recipeExternalUrl = null,
        privacy = RecipePrivacy.PUBLIC,
        updatedAt = updatedAt,
        deletedAt = null,
        syncState = syncState
    )

    private fun createSyncRecipeDto(
        uuid: UUID = UuidV7Generator.newId(),
        title: String = "Server Recipe",
        updatedAt: Long = 2000L,
        deletedAt: Long? = null
    ): SyncRecipeDto = SyncRecipeDto(
        uuid = uuid.toString(),
        title = title,
        description = "Server description",
        imageUrl = "",
        imageUrlThumbnail = "",
        prepTimeMinutes = 10,
        cookTimeMinutes = 20,
        servings = 4,
        creatorId = creatorId.toString(),
        recipeExternalUrl = null,
        privacy = "PUBLIC",
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        steps = listOf(
            SyncRecipeStepDto(uuid = UuidV7Generator.newId().toString(), orderIndex = 0, instruction = "Step 1")
        ),
        ingredients = listOf(
            SyncRecipeIngredientDto(ingredientId = ingredientId1.toString(), quantity = 100.0, unit = "grams")
        ),
        tagIds = listOf(tagId1.toString()),
        labelIds = listOf(labelId1.toString())
    )

    private fun createSyncMealPlanDto(
        uuid: UUID = UuidV7Generator.newId(),
        // Defaults to the current session's own id — i.e. "a plan I own" — since that's what
        // every pre-households test here implicitly assumed. Override explicitly (e.g. to a
        // different UUID) for a shared-plan/ownership-bug regression test.
        ownerId: UUID = requireNotNull(sessionManager.getCurrentUserId()),
        householdId: UUID? = null,
        name: String = "Server Plan",
        status: String = "READY",
        updatedAt: Long = 2000L,
        deletedAt: Long? = null,
        days: List<SyncMealPlanDayDto> = emptyList(),
        startDate: String? = null,
    ): SyncMealPlanDto = SyncMealPlanDto(
        uuid = uuid.toString(),
        ownerId = ownerId.toString(),
        householdId = householdId?.toString(),
        name = name,
        status = status,
        preferencesJson = "{}",
        createdAt = 1000L,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        days = days,
        startDate = startDate,
    )

    private fun createSyncGroceryListItem(
        mealPlanId: UUID,
        itemKey: String = "onion",
        checked: Boolean = true,
        updatedAt: Long = 2000L,
        deletedAt: Long? = null,
    ): SyncGroceryListItem = SyncGroceryListItem(
        mealPlanId = mealPlanId.toString(),
        itemKey = itemKey,
        checked = checked,
        checkedBy = null,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    private fun createSyncMealPlanDayDto(
        uuid: UUID = UuidV7Generator.newId(),
        dayIndex: Int = 0,
        dinnerRecipeId: UUID? = null,
        lunchRecipeId: UUID? = null,
    ): SyncMealPlanDayDto = SyncMealPlanDayDto(
        uuid = uuid.toString(),
        dayIndex = dayIndex,
        dinnerRecipeId = dinnerRecipeId?.toString(),
        lunchRecipeId = lunchRecipeId?.toString(),
    )

    // ==================== PUSH TESTS ====================

    @Test
    fun `push with no dirty recipes is a no-op`() = runTest(testDispatcher) {
        val result = syncOrchestrator.sync()

        assertThat(result.pushResult.accepted).isEqualTo(0)
        assertThat(result.pushResult.conflicts).isEqualTo(0)
        assertThat(result.pushResult.errors).isEqualTo(0)
        assertThat(syncNetworkDataSource.capturedPushRequests).isEmpty()
    }

    @Test
    fun `push sends dirty recipes to network`() = runTest(testDispatcher) {
        val dirtyRecipe = createDirtyRecipe(uuid = recipeId1)
        recipeDao.upsertRecipe(dirtyRecipe)

        syncOrchestrator.sync()

        assertThat(syncNetworkDataSource.capturedPushRequests).hasSize(1)
        val request = syncNetworkDataSource.capturedPushRequests.first()
        assertThat(request.recipes).hasSize(1)
        assertThat(request.recipes[0].uuid).isEqualTo(recipeId1.toString())
    }

    @Test
    fun `push assembles complete recipe aggregate DTO`() = runTest(testDispatcher) {
        val recipe = createDirtyRecipe(uuid = recipeId1)
        recipeDao.upsertRecipe(recipe)
        recipeStepDao.upsertStep(
            RecipeStepEntity(stepId1, recipeId1, 0, "Mix things", 1000L, null)
        )
        // Ingredient must be SYNCED (i.e. pulled from server) to pass the push filter
        ingredientDao.upsertIngredient(
            IngredientEntity(
                uuid = ingredientId1,
                displayName = "Test Ingredient",
                allergenId = null,
                sourcePrimaryId = null,
                updatedAt = 1000L,
                deletedAt = null,
                syncState = SyncState.SYNCED
            )
        )
        recipeIngredientDao.upsertRecipeIngredient(
            RecipeIngredientEntity(recipeId1, ingredientId1, 200.0, "grams", 1000L)
        )
        recipeTagCrossRefDao.upsertCrossRef(
            RecipeTagCrossRef(recipeId1, tagId1, 1000L, null)
        )
        recipeLabelCrossRefDao.upsertCrossRef(
            RecipeLabelCrossRef(recipeId1, labelId1, 1000L, null)
        )

        syncOrchestrator.sync()

        val dto = syncNetworkDataSource.capturedPushRequests[0].recipes[0]
        assertThat(dto.steps).hasSize(1)
        assertThat(dto.steps[0].instruction).isEqualTo("Mix things")
        assertThat(dto.ingredients).hasSize(1)
        assertThat(dto.ingredients[0].ingredientId).isEqualTo(ingredientId1.toString())
        assertThat(dto.tagIds).containsExactly(tagId1.toString())
        assertThat(dto.labelIds).containsExactly(labelId1.toString())
    }

    @Test
    fun `push accepted recipes become SYNCED`() = runTest(testDispatcher) {
        val recipe = createDirtyRecipe(uuid = recipeId1)
        recipeDao.upsertRecipe(recipe)
        recipeStepDao.upsertStep(
            RecipeStepEntity(stepId1, recipeId1, 0, "Step", 1000L, null)
        )

        val serverTimestamp = 5000L
        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = listOf(AcceptedEntityDto(recipeId1.toString(), serverTimestamp)),
                conflicts = emptyList(),
                errors = emptyList(),
                serverTimestamp = serverTimestamp
            )
        )

        syncOrchestrator.sync()

        val updatedRecipe = recipeDao.getRecipeById(recipeId1)!!
        assertThat(updatedRecipe.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(updatedRecipe.updatedAt).isEqualTo(serverTimestamp)
    }

    @Test
    fun `push conflicts replace local with server version`() = runTest(testDispatcher) {
        val localRecipe = createDirtyRecipe(uuid = recipeId1, title = "Local Title", updatedAt = 1000L)
        recipeDao.upsertRecipe(localRecipe)

        val serverVersion = createSyncRecipeDto(uuid = recipeId1, title = "Server Title", updatedAt = 3000L)
        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = emptyList(),
                conflicts = listOf(
                    ConflictEntityDto(
                        uuid = recipeId1.toString(),
                        reason = "stale_version",
                        serverVersion = serverVersion
                    )
                ),
                errors = emptyList(),
                serverTimestamp = 3000L
            )
        )

        val result = syncOrchestrator.sync()

        assertThat(result.pushResult.conflicts).isEqualTo(1)
        val updatedRecipe = recipeDao.getRecipeById(recipeId1)!!
        assertThat(updatedRecipe.title).isEqualTo("Server Title")
        assertThat(updatedRecipe.syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `push errors keep recipes as PENDING`() = runTest(testDispatcher) {
        val recipe = createDirtyRecipe(uuid = recipeId1)
        recipeDao.upsertRecipe(recipe)

        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = emptyList(),
                conflicts = emptyList(),
                errors = listOf(SyncErrorDto(recipeId1.toString(), "INTERNAL_ERROR", "Internal error")),
                serverTimestamp = 5000L
            )
        )

        val result = syncOrchestrator.sync()

        assertThat(result.pushResult.errors).isEqualTo(1)
        val recipe2 = recipeDao.getRecipeById(recipeId1)!!
        assertThat(recipe2.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `push sends DELETED recipes`() = runTest(testDispatcher) {
        val deletedRecipe = createDirtyRecipe(uuid = recipeId1, syncState = SyncState.DELETED)
        recipeDao.upsertRecipe(deletedRecipe)

        syncOrchestrator.sync()

        assertThat(syncNetworkDataSource.capturedPushRequests).hasSize(1)
        assertThat(syncNetworkDataSource.capturedPushRequests[0].recipes).hasSize(1)
    }

    @Test
    fun `push batches recipes in groups of 50`() = runTest(testDispatcher) {
        // Create 75 dirty recipes -> should produce 2 batches (50 + 25)
        repeat(75) { i ->
            recipeDao.upsertRecipe(createDirtyRecipe(title = "Recipe $i"))
        }

        syncOrchestrator.sync()

        assertThat(syncNetworkDataSource.capturedPushRequests).hasSize(2)
        assertThat(syncNetworkDataSource.capturedPushRequests[0].recipes).hasSize(50)
        assertThat(syncNetworkDataSource.capturedPushRequests[1].recipes).hasSize(25)
    }

    // ==================== PULL TESTS ====================

    @Test
    fun `pull with no data on server is a no-op`() = runTest(testDispatcher) {
        val result = syncOrchestrator.sync()

        assertThat(result.pullResult.upserted).isEqualTo(0)
        assertThat(result.pullResult.deleted).isEqualTo(0)
        assertThat(result.pullResult.pages).isEqualTo(1)
    }

    @Test
    fun `pull inserts new recipe from server`() = runTest(testDispatcher) {
        val serverRecipe = createSyncRecipeDto(uuid = recipeId1, title = "From Server")
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = listOf(serverRecipe),
                serverTimestamp = 5000L,
                hasMore = false
            )
        )

        val result = syncOrchestrator.sync()

        assertThat(result.pullResult.upserted).isEqualTo(1)
        val localRecipe = recipeDao.getRecipeById(recipeId1)!!
        assertThat(localRecipe.title).isEqualTo("From Server")
        assertThat(localRecipe.syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `pull upserts creators from response before recipes`() = runTest(testDispatcher) {
        val unknownCreatorId = UUID.randomUUID()
        val serverRecipe = createSyncRecipeDto(uuid = recipeId1, title = "From Server").copy(
            creatorId = unknownCreatorId.toString()
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = listOf(serverRecipe),
                serverTimestamp = 5000L,
                hasMore = false,
                creators = listOf(
                    SyncCreatorDto(
                        uuid = unknownCreatorId.toString(),
                        displayName = "Chef Jane",
                        email = "jane@example.com",
                        avatarUrl = "https://example.com/avatar.jpg",
                        updatedAt = 5000L,
                        deletedAt = null
                    )
                )
            )
        )

        syncOrchestrator.sync()

        val creator = userDao.getUserById(unknownCreatorId)
        assertThat(creator).isNotNull()
        val existingCreator = creator!!
        assertThat(existingCreator.displayName).isEqualTo("Chef Jane")
        assertThat(existingCreator.email).isEqualTo("jane@example.com")
        assertThat(existingCreator.avatarUrl).isEqualTo("https://example.com/avatar.jpg")
        assertThat(existingCreator.syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `pull reassigns an anonymized recipe to the deleted-user account and keeps its bookmark`() = runTest(testDispatcher) {
        // Given: a SYNCED public recipe by another creator, bookmarked on this device
        val viewerId = requireNotNull(sessionManager.getCurrentUserId())
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, title = "Alice's Stew", syncState = SyncState.SYNCED))
        bookmarkedRecipeDao.upsert(
            BookmarkedRecipeEntity(userId = viewerId, recipeId = recipeId1, updatedAt = 1000L, deletedAt = null, syncState = SyncState.SYNCED)
        )

        // When: its author deletes their account and keeps it (ANONYMIZE) — sync-protocol.md §
        // Deleted Accounts: same content, creatorId moved, the deleted-user account in creators
        val deletedUserId = UUID.fromString(DeletedUser.ID)
        val anonymized = createSyncRecipeDto(uuid = recipeId1, title = "Alice's Stew", updatedAt = 5000L)
            .copy(creatorId = DeletedUser.ID)
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = listOf(anonymized),
                serverTimestamp = 5000L,
                hasMore = false,
                creators = listOf(
                    SyncCreatorDto(
                        uuid = DeletedUser.ID,
                        displayName = DeletedUser.DISPLAY_NAME,
                        email = "",
                        avatarUrl = "",
                        updatedAt = 5000L,
                        deletedAt = null,
                    )
                ),
            )
        )
        syncOrchestrator.sync()

        // Then: the recipe is updated in place, still live, still bookmarked
        val recipe = requireNotNull(recipeDao.getRecipeById(recipeId1))
        assertThat(recipe.creatorId).isEqualTo(deletedUserId)
        assertThat(recipe.title).isEqualTo("Alice's Stew")
        assertThat(recipe.deletedAt).isNull()
        assertThat(userDao.getUserById(deletedUserId)?.displayName).isEqualTo(DeletedUser.DISPLAY_NAME)
        assertThat(bookmarkedRecipeDao.getLive(viewerId, recipeId1)).isNotNull()
    }

    @Test
    fun `pull applies a recipe its deleted author chose to delete as an ordinary tombstone`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED))
        val tombstone = createSyncRecipeDto(uuid = recipeId1, title = "", updatedAt = 5000L, deletedAt = 5000L)
            .copy(creatorId = DeletedUser.ID, steps = emptyList(), ingredients = emptyList(), tagIds = emptyList(), labelIds = emptyList())
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(tombstone), serverTimestamp = 5000L, hasMore = false)
        )

        val result = syncOrchestrator.sync()

        assertThat(result.pullResult.deleted).isEqualTo(1)
        assertThat(recipeDao.getRecipeById(recipeId1)?.deletedAt).isEqualTo(5000L)
    }

    @Test
    fun `pull updates existing SYNCED recipe with server version`() = runTest(testDispatcher) {
        val existingRecipe = createDirtyRecipe(uuid = recipeId1, title = "Old Title", syncState = SyncState.SYNCED)
        recipeDao.upsertRecipe(existingRecipe)

        val serverRecipe = createSyncRecipeDto(uuid = recipeId1, title = "Updated Title", updatedAt = 5000L)
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverRecipe), serverTimestamp = 5000L, hasMore = false)
        )

        syncOrchestrator.sync()

        val updatedRecipe = recipeDao.getRecipeById(recipeId1)!!
        assertThat(updatedRecipe.title).isEqualTo("Updated Title")
    }

    @Test
    fun `pull preserves the device-local cached image path, which the server never sends`() = runTest(testDispatcher) {
        val existingRecipe = createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED)
            .copy(localImagePath = "/data/user/0/com.tenmilelabs.chefai/files/recipe_images/$recipeId1")
        recipeDao.upsertRecipe(existingRecipe)

        // The DTO has no localImagePath field at all — this is what the server sends back for
        // every recipe, cached or not.
        val serverRecipe = createSyncRecipeDto(uuid = recipeId1, title = "Updated Title", updatedAt = 5000L)
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverRecipe), serverTimestamp = 5000L, hasMore = false)
        )

        syncOrchestrator.sync()

        val updatedRecipe = recipeDao.getRecipeById(recipeId1)!!
        assertThat(updatedRecipe.title).isEqualTo("Updated Title")
        assertThat(updatedRecipe.localImagePath)
            .isEqualTo("/data/user/0/com.tenmilelabs.chefai/files/recipe_images/$recipeId1")
    }

    @Test
    fun `pull preserves locally-entered calories and protein, which the server never sends`() = runTest(testDispatcher) {
        val existingRecipe = createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED)
            .copy(caloriesPerServing = 350, proteinGramsPerServing = 12)
        recipeDao.upsertRecipe(existingRecipe)

        // SyncRecipeDto has no calories/protein fields yet (Phase 4) — this is what the server
        // sends back for every recipe, nutrition entered or not.
        val serverRecipe = createSyncRecipeDto(uuid = recipeId1, title = "Updated Title", updatedAt = 5000L)
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverRecipe), serverTimestamp = 5000L, hasMore = false)
        )

        syncOrchestrator.sync()

        val updatedRecipe = recipeDao.getRecipeById(recipeId1)!!
        assertThat(updatedRecipe.title).isEqualTo("Updated Title")
        assertThat(updatedRecipe.caloriesPerServing).isEqualTo(350)
        assertThat(updatedRecipe.proteinGramsPerServing).isEqualTo(12)
    }

    @Test
    fun `pull server wins when local is PENDING and server is newer`() = runTest(testDispatcher) {
        val localRecipe = createDirtyRecipe(uuid = recipeId1, title = "Local Edit", updatedAt = 1000L)
        recipeDao.upsertRecipe(localRecipe)

        val serverRecipe = createSyncRecipeDto(uuid = recipeId1, title = "Server Edit", updatedAt = 2000L)
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverRecipe), serverTimestamp = 3000L, hasMore = false)
        )

        syncOrchestrator.sync()

        val updatedRecipe = recipeDao.getRecipeById(recipeId1)!!
        assertThat(updatedRecipe.title).isEqualTo("Server Edit")
        assertThat(updatedRecipe.syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `pull local wins when local is PENDING and newer than server`() = runTest(testDispatcher) {
        val localRecipe = createDirtyRecipe(uuid = recipeId1, title = "Local Newer", updatedAt = 5000L)
        recipeDao.upsertRecipe(localRecipe)

        // Push phase will try to send this PENDING recipe. Return an error so it stays PENDING.
        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = emptyList(),
                conflicts = emptyList(),
                errors = listOf(SyncErrorDto(recipeId1.toString(), "INTERNAL_ERROR", "Retry later")),
                serverTimestamp = 4000L
            )
        )

        val serverRecipe = createSyncRecipeDto(uuid = recipeId1, title = "Server Older", updatedAt = 3000L)
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverRecipe), serverTimestamp = 4000L, hasMore = false)
        )

        syncOrchestrator.sync()

        val keptRecipe = recipeDao.getRecipeById(recipeId1)!!
        assertThat(keptRecipe.title).isEqualTo("Local Newer")
        assertThat(keptRecipe.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `pull soft-deletes recipe when server sends deletedAt`() = runTest(testDispatcher) {
        val existingRecipe = createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED)
        recipeDao.upsertRecipe(existingRecipe)

        val serverRecipe = createSyncRecipeDto(uuid = recipeId1, deletedAt = 5000L)
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverRecipe), serverTimestamp = 6000L, hasMore = false)
        )

        val result = syncOrchestrator.sync()

        assertThat(result.pullResult.deleted).isEqualTo(1)
        val deletedRecipe = recipeDao.getRecipeById(recipeId1)!!
        assertThat(deletedRecipe.deletedAt).isEqualTo(5000L)
        assertThat(deletedRecipe.syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `pull handles pagination with hasMore`() = runTest(testDispatcher) {
        val serverRecipe1 = createSyncRecipeDto(uuid = recipeId1, title = "Page 1 Recipe", updatedAt = 1000L)
        val serverRecipe2 = createSyncRecipeDto(uuid = recipeId2, title = "Page 2 Recipe", updatedAt = 2000L)

        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverRecipe1), serverTimestamp = 1500L, hasMore = true)
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverRecipe2), serverTimestamp = 2500L, hasMore = false)
        )

        val result = syncOrchestrator.sync()

        assertThat(result.pullResult.upserted).isEqualTo(2)
        assertThat(result.pullResult.pages).isEqualTo(2)
        assertThat(recipeDao.getRecipeById(recipeId1)).isNotNull()
        assertThat(recipeDao.getRecipeById(recipeId2)).isNotNull()
    }

    @Test
    fun `pull stops instead of looping forever when the server's cursor never advances`() = runTest(testDispatcher) {
        syncMetadataDao.upsert(
            com.tenmilelabs.chefai.core.data.local.room.SyncMetadataEntity("recipes", 5000L)
        )

        // hasMore=true on every page, but serverTimestamp never exceeds the starting checkpoint —
        // a misbehaving server that can never be paginated past. Queue several identical pages so
        // the test would fail loudly (by draining the queue) if pull() doesn't stop on its own.
        repeat(5) {
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(recipes = listOf(createSyncRecipeDto(uuid = recipeId1)), serverTimestamp = 5000L, hasMore = true)
            )
        }

        val result = syncOrchestrator.sync()

        assertThat(syncNetworkDataSource.capturedPullCalls).hasSize(1)
        assertThat(result.pullResult.pages).isEqualTo(1)
        // The one page we did receive is still applied — stopping early isn't data loss.
        assertThat(recipeDao.getRecipeById(recipeId1)).isNotNull()
    }

    @Test
    fun `pull updates sync checkpoint`() = runTest(testDispatcher) {
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = emptyList(), serverTimestamp = 9999L, hasMore = false)
        )

        syncOrchestrator.sync()

        val checkpoint = syncMetadataDao.getLastSyncedAt(SyncOrchestrator.ENTITY_TYPE_RECIPES)
        assertThat(checkpoint).isEqualTo(9999L)
    }

    @Test
    fun `pull uses last checkpoint as since parameter`() = runTest(testDispatcher) {
        syncMetadataDao.upsert(
            com.tenmilelabs.chefai.core.data.local.room.SyncMetadataEntity("recipes", 5000L)
        )

        syncOrchestrator.sync()

        assertThat(syncNetworkDataSource.capturedPullCalls).hasSize(1)
        val (since, _) = syncNetworkDataSource.capturedPullCalls.first()
        assertThat(since).isEqualTo(5000L)
    }

    @Test
    fun `pull replaces children during upsert aggregate`() = runTest(testDispatcher) {
        val existingRecipe = createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED)
        recipeDao.upsertRecipe(existingRecipe)
        recipeStepDao.upsertStep(
            RecipeStepEntity(UuidV7Generator.newId(), recipeId1, 0, "Old step", 1000L, null)
        )

        val serverRecipe = createSyncRecipeDto(uuid = recipeId1, updatedAt = 5000L)
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverRecipe), serverTimestamp = 6000L, hasMore = false)
        )

        syncOrchestrator.sync()

        val steps = recipeStepDao.getStepsForRecipe(recipeId1)
        assertThat(steps).hasSize(1)
        assertThat(steps[0].instruction).isEqualTo("Step 1")
        assertThat(steps[0].syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `pull upserts a bookmark for a recipe that exists locally`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED))
        val userId = UuidV7Generator.newId()
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                bookmarkedRecipes = listOf(
                    SyncBookmarkPullDto(
                        userId = userId.toString(),
                        recipeId = recipeId1.toString(),
                        updatedAt = 5000L,
                        deletedAt = null,
                    )
                ),
            )
        )

        syncOrchestrator.sync()

        val bookmarked = bookmarkedRecipeDao.observeBookmarkedRecipeIds(userId).first()
        assertThat(bookmarked).containsExactly(recipeId1)
    }

    @Test
    fun `push carries a bookmark's star and go-to marks`() = runTest(testDispatcher) {
        val userId = requireNotNull(sessionManager.getCurrentUserId()) { "test session should have a user" }
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED))
        bookmarkedRecipeDao.upsert(
            BookmarkedRecipeEntity(
                userId = userId, recipeId = recipeId1, updatedAt = 1000L, deletedAt = null,
                isStarred = true, isGoTo = true,
            )
        )

        syncOrchestrator.sync()

        val pushed = syncNetworkDataSource.capturedPushRequests.single().bookmarkedRecipes.single()
        assertThat(pushed.starred).isTrue()
        assertThat(pushed.goTo).isTrue()
    }

    @Test
    fun `pull keeps local star and go-to marks when the server omits them`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED))
        val userId = UuidV7Generator.newId()
        bookmarkedRecipeDao.upsert(
            BookmarkedRecipeEntity(
                userId = userId, recipeId = recipeId1, updatedAt = 1000L, deletedAt = null,
                syncState = SyncState.SYNCED, isStarred = true, isGoTo = true,
            )
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                bookmarkedRecipes = listOf(
                    // A backend that doesn't store the marks yet sends neither field.
                    SyncBookmarkPullDto(
                        userId = userId.toString(),
                        recipeId = recipeId1.toString(),
                        updatedAt = 5000L,
                        deletedAt = null,
                    )
                ),
            )
        )

        syncOrchestrator.sync()

        val row = requireNotNull(bookmarkedRecipeDao.getLive(userId, recipeId1))
        assertThat(row.isStarred).isTrue()
        assertThat(row.isGoTo).isTrue()
        assertThat(row.updatedAt).isEqualTo(5000L)
    }

    @Test
    fun `pull applies star and go-to marks the server sends`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED))
        val userId = UuidV7Generator.newId()
        bookmarkedRecipeDao.upsert(
            BookmarkedRecipeEntity(
                userId = userId, recipeId = recipeId1, updatedAt = 1000L, deletedAt = null,
                syncState = SyncState.SYNCED, isStarred = true, isGoTo = false,
            )
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                bookmarkedRecipes = listOf(
                    SyncBookmarkPullDto(
                        userId = userId.toString(),
                        recipeId = recipeId1.toString(),
                        updatedAt = 5000L,
                        deletedAt = null,
                        starred = false,
                        goTo = true,
                    )
                ),
            )
        )

        syncOrchestrator.sync()

        val row = requireNotNull(bookmarkedRecipeDao.getLive(userId, recipeId1))
        assertThat(row.isStarred).isFalse()
        assertThat(row.isGoTo).isTrue()
    }

    @Test
    fun `pull skips a bookmark referencing a recipe not known locally rather than failing the sync`() =
        runTest(testDispatcher) {
            // The real Room schema has a foreign key from bookmarked_recipes.recipeId to
            // recipes.uuid — a bookmark for a recipe this device doesn't have (another user's
            // recipe, or an out-of-order/partial pull) must not abort the whole pull transaction.
            val userId = UuidV7Generator.newId()
            val unknownRecipeId = UuidV7Generator.newId()
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = emptyList(),
                    serverTimestamp = 5000L,
                    hasMore = false,
                    bookmarkedRecipes = listOf(
                        SyncBookmarkPullDto(
                            userId = userId.toString(),
                            recipeId = unknownRecipeId.toString(),
                            updatedAt = 5000L,
                            deletedAt = null,
                        )
                    ),
                )
            )

            val result = syncOrchestrator.sync()

            assertThat(bookmarkedRecipeDao.observeBookmarkedRecipeIds(userId).first()).isEmpty()
            // The checkpoint still advances — one bad bookmark doesn't roll back everything else
            // that arrived in the same page.
            assertThat(syncMetadataDao.getLastSyncedAt(SyncOrchestrator.ENTITY_TYPE_RECIPES)).isEqualTo(5000L)
            assertThat(result.pullResult.pages).isEqualTo(1)
        }

    @Test
    fun `push leaves out an ingredient ref with no local row`() = runTest(testDispatcher) {
        val fakeIngredientId = UUID.randomUUID() // not in ingredientDao: no name to send
        val recipe = createDirtyRecipe(uuid = recipeId1)
        recipeDao.upsertRecipe(recipe)
        recipeIngredientDao.upsertRecipeIngredient(
            RecipeIngredientEntity(recipeId1, fakeIngredientId, 1.0, "piece", 1000L)
        )

        syncOrchestrator.sync()

        val dto = syncNetworkDataSource.capturedPushRequests[0].recipes[0]
        assertThat(dto.ingredients).isEmpty()
    }

    @Test
    fun `push sends a device-created ingredient with its name and a known one by id only`() = runTest(testDispatcher) {
        // Given a recipe with one catalogue ingredient and one the user typed in (ADR-020)
        val known = UuidV7Generator.newId()
        val typed = UuidV7Generator.newId()
        ingredientDao.upsertIngredient(ingredient(known, "Milk", SyncState.SYNCED))
        ingredientDao.upsertIngredient(ingredient(typed, "  large eggs ", SyncState.PENDING))
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1))
        recipeIngredientDao.upsertRecipeIngredient(RecipeIngredientEntity(recipeId1, known, 300.0, "ml", 1000L))
        recipeIngredientDao.upsertRecipeIngredient(RecipeIngredientEntity(recipeId1, typed, 2.0, "piece", 1000L))

        // When it is pushed
        syncOrchestrator.sync()

        // Then both refs are sent, only the new one with its (trimmed) name
        val sent = syncNetworkDataSource.capturedPushRequests[0].recipes[0].ingredients.associateBy { it.ingredientId }
        assertThat(sent.keys).containsExactly(known.toString(), typed.toString())
        assertThat(sent.getValue(known.toString()).displayName).isNull()
        assertThat(sent.getValue(typed.toString()).displayName).isEqualTo("large eggs")
    }

    @Test
    fun `an accepted push marks the named ingredient and its ref SYNCED`() = runTest(testDispatcher) {
        val typed = UuidV7Generator.newId()
        ingredientDao.upsertIngredient(ingredient(typed, "Lemon wedges", SyncState.PENDING))
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1))
        recipeIngredientDao.upsertRecipeIngredient(RecipeIngredientEntity(recipeId1, typed, 1.0, "piece", 1000L))
        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = listOf(AcceptedEntityDto(recipeId1.toString(), 5000L)),
                conflicts = emptyList(),
                errors = emptyList(),
                serverTimestamp = 5000L
            )
        )

        syncOrchestrator.sync()

        assertThat(requireNotNull(ingredientDao.getIngredientById(typed)).syncState).isEqualTo(SyncState.SYNCED)
        assertThat(recipeIngredientDao.getIngredientsForRecipe(recipeId1).single().syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `a name the server would refuse is left out of the push and stays PENDING`() = runTest(testDispatcher) {
        val blank = UuidV7Generator.newId()
        ingredientDao.upsertIngredient(ingredient(blank, "   ", SyncState.PENDING))
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1))
        recipeIngredientDao.upsertRecipeIngredient(RecipeIngredientEntity(recipeId1, blank, 1.0, "piece", 1000L))
        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = listOf(AcceptedEntityDto(recipeId1.toString(), 5000L)),
                conflicts = emptyList(),
                errors = emptyList(),
                serverTimestamp = 5000L
            )
        )

        syncOrchestrator.sync()

        assertThat(syncNetworkDataSource.capturedPushRequests[0].recipes[0].ingredients).isEmpty()
        assertThat(requireNotNull(ingredientDao.getIngredientById(blank)).syncState).isEqualTo(SyncState.PENDING)
        assertThat(recipeIngredientDao.getIngredientsForRecipe(recipeId1).single().syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `pushableIngredientName trims and refuses what the server would`() {
        assertThat(SyncOrchestrator.pushableIngredientName("  Caster sugar ")).isEqualTo("Caster sugar")
        assertThat(SyncOrchestrator.pushableIngredientName(" ")).isNull()
        assertThat(SyncOrchestrator.pushableIngredientName("a\u0000b")).isNull()
        assertThat(SyncOrchestrator.pushableIngredientName("x".repeat(SyncOrchestrator.MAX_INGREDIENT_NAME_LENGTH))).isNotNull()
        assertThat(SyncOrchestrator.pushableIngredientName("x".repeat(SyncOrchestrator.MAX_INGREDIENT_NAME_LENGTH + 1))).isNull()
    }

    private fun ingredient(id: UUID, name: String, state: SyncState) = IngredientEntity(
        uuid = id, displayName = name, allergenId = null, sourcePrimaryId = null,
        updatedAt = 1000L, deletedAt = null, syncState = state,
    )

    @Test
    fun `pull does not wipe a locally-pending ingredient the server was never told about`() = runTest(testDispatcher) {
        // Reproduces a data-loss bug: a brand-new ingredient (its catalog entry not yet SYNCED) is
        // filtered out of the push — see "push filters out ingredient refs not known to server" —
        // so the recipe is accepted server-side with zero ingredients. The pull that immediately
        // follows must not treat that empty server list as authoritative and delete the ingredient
        // this device still has; it was never given a chance to actually sync.
        val newIngredientId = UuidV7Generator.newId() // not in ingredientDao -> not SYNCED, filtered from push
        val recipe = createDirtyRecipe(uuid = recipeId1)
        recipeDao.upsertRecipe(recipe)
        recipeIngredientDao.upsertRecipeIngredient(
            RecipeIngredientEntity(recipeId1, newIngredientId, 2.0, "cups", 1000L)
        )

        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = listOf(AcceptedEntityDto(recipeId1.toString(), 5000L)),
                conflicts = emptyList(),
                errors = emptyList(),
                serverTimestamp = 5000L
            )
        )
        // Server echoes back exactly what it received: the recipe, with no ingredients.
        val serverEcho = createSyncRecipeDto(uuid = recipeId1, updatedAt = 5000L).copy(ingredients = emptyList())
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(serverEcho), serverTimestamp = 6000L, hasMore = false)
        )

        syncOrchestrator.sync()

        val ingredients = recipeIngredientDao.getIngredientsForRecipe(recipeId1)
        assertThat(ingredients).hasSize(1)
        assertThat(ingredients[0].ingredientId).isEqualTo(newIngredientId)
        assertThat(ingredients[0].syncState).isEqualTo(SyncState.PENDING)
    }

    // ==================== MEAL PLAN PULL TESTS ====================

    @Test
    fun `pull applies a meal plan and its days for the current user`() = runTest(testDispatcher) {
        val planId = UuidV7Generator.newId()
        val dinnerRecipeId = UuidV7Generator.newId()
        val dayId = UuidV7Generator.newId()
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = dinnerRecipeId, syncState = SyncState.SYNCED))
        val serverPlan = createSyncMealPlanDto(
            uuid = planId,
            name = "Server Plan",
            days = listOf(createSyncMealPlanDayDto(uuid = dayId, dayIndex = 0, dinnerRecipeId = dinnerRecipeId)),
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                mealPlans = listOf(serverPlan),
            )
        )

        syncOrchestrator.sync()

        val savedPlan = mealPlanDao.getMealPlanById(planId)!!
        assertThat(savedPlan.name).isEqualTo("Server Plan")
        assertThat(savedPlan.userId).isEqualTo(sessionManager.getCurrentUserId())
        assertThat(savedPlan.syncState).isEqualTo(SyncState.SYNCED)

        val savedDays = mealPlanDao.getDaysForMealPlan(planId)
        assertThat(savedDays).hasSize(1)
        assertThat(savedDays.single().dinnerRecipeId).isEqualTo(dinnerRecipeId)
    }

    @Test
    fun `pull persists a shared plan under its real owner, not the pulling device's own user id — the ownership bug regression`() =
        runTest(testDispatcher) {
            val planId = UuidV7Generator.newId()
            val realOwnerId = UuidV7Generator.newId()
            val pullingUserId = requireNotNull(sessionManager.getCurrentUserId())
            check(realOwnerId != pullingUserId) { "test is meaningless if these collide" }

            val serverPlan = createSyncMealPlanDto(uuid = planId, ownerId = realOwnerId, name = "Shared Plan")
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = emptyList(),
                    serverTimestamp = 5000L,
                    hasMore = false,
                    mealPlans = listOf(serverPlan),
                    creators = listOf(
                        SyncCreatorDto(
                            uuid = realOwnerId.toString(),
                            displayName = "The Actual Owner",
                            updatedAt = 5000L,
                            deletedAt = null,
                        )
                    ),
                )
            )

            syncOrchestrator.sync()

            val savedPlan = requireNotNull(mealPlanDao.getMealPlanById(planId))
            assertThat(savedPlan.userId).isEqualTo(realOwnerId)
            assertThat(savedPlan.userId).isNotEqualTo(pullingUserId)
        }

    @Test
    fun `pull persists a plan's householdId when the server marks it shared`() = runTest(testDispatcher) {
        val planId = UuidV7Generator.newId()
        val householdId = UuidV7Generator.newId()
        val serverPlan = createSyncMealPlanDto(uuid = planId, householdId = householdId)
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                mealPlans = listOf(serverPlan),
            )
        )

        syncOrchestrator.sync()

        assertThat(requireNotNull(mealPlanDao.getMealPlanById(planId)).householdId).isEqualTo(householdId)
    }

    @Test
    fun `pull drops a day's recipe reference when the recipe never arrives on this device`() =
        runTest(testDispatcher) {
            val planId = UuidV7Generator.newId()
            val knownRecipeId = UuidV7Generator.newId()
            val unknownRecipeId = UuidV7Generator.newId()
            recipeDao.upsertRecipe(createDirtyRecipe(uuid = knownRecipeId, syncState = SyncState.SYNCED))
            val serverPlan = createSyncMealPlanDto(
                uuid = planId,
                days = listOf(
                    createSyncMealPlanDayDto(
                        dayIndex = 0,
                        dinnerRecipeId = unknownRecipeId,
                        lunchRecipeId = knownRecipeId,
                    )
                ),
            )
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = emptyList(),
                    serverTimestamp = 5000L,
                    hasMore = false,
                    mealPlans = listOf(serverPlan),
                )
            )

            syncOrchestrator.sync()

            val savedDay = mealPlanDao.getDaysForMealPlan(planId).single()
            // A recipe this device never received (e.g. a server-generated plan whose candidate
            // query picked something outside the client's pull scope) must not persist as a
            // permanently unresolvable reference — the slot behaves like an unfilled one instead.
            assertThat(savedDay.dinnerRecipeId).isNull()
            assertThat(savedDay.lunchRecipeId).isEqualTo(knownRecipeId)
        }

    @Test
    fun `pull fetches a meal-plan day's recipe on demand instead of dropping it when it's missing from the delta feed`() =
        runTest(testDispatcher) {
            val planId = UuidV7Generator.newId()
            val missingRecipeId = UuidV7Generator.newId()
            recipeDetailNetworkDataSource.resultToReturn =
                RecipeDetailNetworkResult.Success(createRecipeDetailResponseDto(uuid = missingRecipeId))
            val serverPlan = createSyncMealPlanDto(
                uuid = planId,
                days = listOf(createSyncMealPlanDayDto(dayIndex = 0, dinnerRecipeId = missingRecipeId)),
            )
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = emptyList(),
                    serverTimestamp = 5000L,
                    hasMore = false,
                    mealPlans = listOf(serverPlan),
                )
            )

            syncOrchestrator.sync()

            // A recipe the server picked (e.g. a public recipe for INCLUDE_PUBLIC) that never
            // rides the user's own delta feed must still be fetched on demand — see ChefAI's
            // "meal plan missing a day" bug — rather than silently nulling the day's reference.
            assertThat(recipeDetailNetworkDataSource.requestedRecipeIds).contains(missingRecipeId)
            assertThat(recipeDao.getRecipeById(missingRecipeId)?.title).isEqualTo("Fetched Recipe")
            val savedDay = mealPlanDao.getDaysForMealPlan(planId).single()
            assertThat(savedDay.dinnerRecipeId).isEqualTo(missingRecipeId)
        }

    @Test
    fun `pull does not make a redundant on-demand fetch when the meal-plan's recipe already arrives in the same page`() =
        runTest(testDispatcher) {
            val planId = UuidV7Generator.newId()
            val recipeId = UuidV7Generator.newId()
            val serverPlan = createSyncMealPlanDto(
                uuid = planId,
                days = listOf(createSyncMealPlanDayDto(dayIndex = 0, dinnerRecipeId = recipeId)),
            )
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    // The plan's recipe rides this same page's ordinary delta feed — a common
                    // case when the server just generated both together.
                    recipes = listOf(createSyncRecipeDto(uuid = recipeId, title = "From Same Page")),
                    serverTimestamp = 5000L,
                    hasMore = false,
                    mealPlans = listOf(serverPlan),
                )
            )

            syncOrchestrator.sync()

            // No on-demand GET was needed — the recipe was already about to be upserted by the
            // page's own recipe loop. Firing one anyway would be a wasted network round trip.
            assertThat(recipeDetailNetworkDataSource.requestedRecipeIds).isEmpty()
            assertThat(recipeDao.getRecipeById(recipeId)?.title).isEqualTo("From Same Page")
            val savedDay = mealPlanDao.getDaysForMealPlan(planId).single()
            assertThat(savedDay.dinnerRecipeId).isEqualTo(recipeId)
        }

    @Test
    fun `pull fetches a recipe referenced by multiple days only once`() = runTest(testDispatcher) {
        val planId = UuidV7Generator.newId()
        val missingRecipeId = UuidV7Generator.newId()
        recipeDetailNetworkDataSource.resultToReturn =
            RecipeDetailNetworkResult.Success(createRecipeDetailResponseDto(uuid = missingRecipeId))
        val serverPlan = createSyncMealPlanDto(
            uuid = planId,
            days = listOf(
                createSyncMealPlanDayDto(dayIndex = 0, dinnerRecipeId = missingRecipeId),
                createSyncMealPlanDayDto(dayIndex = 1, lunchRecipeId = missingRecipeId),
            ),
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                mealPlans = listOf(serverPlan),
            )
        )

        syncOrchestrator.sync()

        assertThat(recipeDetailNetworkDataSource.requestedRecipeIds.count { it == missingRecipeId })
            .isEqualTo(1)
        val savedDays = mealPlanDao.getDaysForMealPlan(planId).sortedBy { it.dayIndex }
        assertThat(savedDays[0].dinnerRecipeId).isEqualTo(missingRecipeId)
        assertThat(savedDays[1].lunchRecipeId).isEqualTo(missingRecipeId)
    }

    @Test
    fun `pull recovers a previously-dropped recipe reference once it becomes fetchable on a later sync`() =
        runTest(testDispatcher) {
            val planId = UuidV7Generator.newId()
            val recipeId = UuidV7Generator.newId()
            val serverPlan = createSyncMealPlanDto(
                uuid = planId,
                days = listOf(createSyncMealPlanDayDto(dayIndex = 0, dinnerRecipeId = recipeId)),
            )

            // First sync: the on-demand fetch fails (e.g. transient network error), so the
            // reference is dropped rather than persisted as a dangling id.
            recipeDetailNetworkDataSource.resultToReturn = RecipeDetailNetworkResult.Error("boom")
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = emptyList(),
                    serverTimestamp = 5000L,
                    hasMore = false,
                    mealPlans = listOf(serverPlan),
                )
            )
            syncOrchestrator.sync()
            assertThat(mealPlanDao.getDaysForMealPlan(planId).single().dinnerRecipeId).isNull()

            // Second sync: same day comes down again (e.g. server re-sends on the next poll) and
            // the fetch now succeeds — nothing should keep the recipe permanently unresolvable.
            recipeDetailNetworkDataSource.resultToReturn =
                RecipeDetailNetworkResult.Success(createRecipeDetailResponseDto(uuid = recipeId))
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = emptyList(),
                    serverTimestamp = 6000L,
                    hasMore = false,
                    mealPlans = listOf(serverPlan.copy(updatedAt = 6000L)),
                )
            )
            syncOrchestrator.sync()

            assertThat(mealPlanDao.getDaysForMealPlan(planId).single().dinnerRecipeId).isEqualTo(recipeId)
        }

    @Test
    fun `pull applies the server's start date`() = runTest(testDispatcher) {
        val planId = UuidV7Generator.newId()
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                mealPlans = listOf(createSyncMealPlanDto(uuid = planId, startDate = "2026-11-02")),
            )
        )

        syncOrchestrator.sync()

        assertThat(mealPlanDao.getMealPlanById(planId)?.startEpochDay)
            .isEqualTo(java.time.LocalDate.of(2026, 11, 2).toEpochDay())
    }

    @Test
    fun `pull keeps the local start date when the server sends none`() = runTest(testDispatcher) {
        // A backend that does not store startDate yet echoes the plan back without it.
        val planId = UuidV7Generator.newId()
        val localStart = java.time.LocalDate.of(2026, 11, 2).toEpochDay()
        mealPlanDao.upsertMealPlan(
            createSyncMealPlanDto(uuid = planId).toMealPlanEntity().copy(startEpochDay = localStart)
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                mealPlans = listOf(createSyncMealPlanDto(uuid = planId, updatedAt = 3000L)),
            )
        )

        syncOrchestrator.sync()

        assertThat(mealPlanDao.getMealPlanById(planId)?.startEpochDay).isEqualTo(localStart)
    }

    @Test
    fun `pull carries a cooked mark forward when the day still holds the same recipe`() = runTest(testDispatcher) {
        val planId = UuidV7Generator.newId()
        val dinnerRecipeId = UuidV7Generator.newId()
        val localDayId = UuidV7Generator.newId()
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = dinnerRecipeId, syncState = SyncState.SYNCED))
        mealPlanDao.upsertMealPlan(
            createSyncMealPlanDto(uuid = planId).toMealPlanEntity()
        )
        mealPlanDao.upsertDays(
            listOf(
                MealPlanDayEntity(
                    uuid = localDayId,
                    mealPlanId = planId,
                    dayIndex = 0,
                    dinnerRecipeId = dinnerRecipeId,
                    lunchRecipeId = null,
                    dinnerCookedAt = 12345L,
                )
            )
        )

        // Server re-issues day rows with its own uuids, but dayIndex 0 still points at the same recipe.
        val serverDayId = UuidV7Generator.newId()
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                mealPlans = listOf(
                    createSyncMealPlanDto(
                        uuid = planId,
                        days = listOf(
                            createSyncMealPlanDayDto(
                                uuid = serverDayId,
                                dayIndex = 0,
                                dinnerRecipeId = dinnerRecipeId,
                            )
                        ),
                    )
                ),
            )
        )

        syncOrchestrator.sync()

        val savedDays = mealPlanDao.getDaysForMealPlan(planId)
        assertThat(savedDays.single().uuid).isEqualTo(serverDayId)
        assertThat(savedDays.single().dinnerCookedAt).isEqualTo(12345L)
    }

    @Test
    fun `pull drops a cooked mark when the day's recipe changed`() = runTest(testDispatcher) {
        val planId = UuidV7Generator.newId()
        val oldRecipeId = UuidV7Generator.newId()
        val newRecipeId = UuidV7Generator.newId()
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = newRecipeId, syncState = SyncState.SYNCED))
        mealPlanDao.upsertMealPlan(
            createSyncMealPlanDto(uuid = planId).toMealPlanEntity()
        )
        mealPlanDao.upsertDays(
            listOf(
                MealPlanDayEntity(
                    uuid = UuidV7Generator.newId(),
                    mealPlanId = planId,
                    dayIndex = 0,
                    dinnerRecipeId = oldRecipeId,
                    lunchRecipeId = null,
                    dinnerCookedAt = 12345L,
                )
            )
        )

        // Server regenerated day 0 with a different dinner — that meal has not been cooked.
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                mealPlans = listOf(
                    createSyncMealPlanDto(
                        uuid = planId,
                        days = listOf(createSyncMealPlanDayDto(dayIndex = 0, dinnerRecipeId = newRecipeId)),
                    )
                ),
            )
        )

        syncOrchestrator.sync()

        val savedDays = mealPlanDao.getDaysForMealPlan(planId)
        assertThat(savedDays.single().dinnerRecipeId).isEqualTo(newRecipeId)
        assertThat(savedDays.single().dinnerCookedAt).isNull()
    }

    // ==================== GROCERY LIST PULL TESTS ====================

    @Test
    fun `pull upserts a grocery item for a meal plan that already exists locally`() = runTest(testDispatcher) {
        val planId = UuidV7Generator.newId()
        mealPlanDao.upsertMealPlan(createSyncMealPlanDto(uuid = planId).toMealPlanEntity())
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                groceryListItems = listOf(
                    createSyncGroceryListItem(mealPlanId = planId, itemKey = "onion", checked = true)
                ),
            )
        )

        syncOrchestrator.sync()

        assertThat(shoppingListCheckDao.getCheck(planId, "onion")?.checked).isTrue()
    }

    @Test
    fun `pull skips a grocery item referencing a meal plan not known locally rather than failing the sync`() =
        runTest(testDispatcher) {
            val unknownPlanId = UuidV7Generator.newId()
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = emptyList(),
                    serverTimestamp = 5000L,
                    hasMore = false,
                    groceryListItems = listOf(createSyncGroceryListItem(mealPlanId = unknownPlanId)),
                )
            )

            syncOrchestrator.sync()

            assertThat(shoppingListCheckDao.getCheck(unknownPlanId, "onion")).isNull()
        }

    @Test
    fun `pull resolves a grocery item conflict to the newer updatedAt regardless of arrival order`() =
        runTest(testDispatcher) {
            val planId = UuidV7Generator.newId()
            mealPlanDao.upsertMealPlan(createSyncMealPlanDto(uuid = planId).toMealPlanEntity())
            // A locally-pending, newer tick must survive a pull that only carries an older
            // server-side value for the same item — same LWW shape as applyPulledRecipe.
            shoppingListCheckDao.upsert(
                ShoppingListCheckEntity(
                    mealPlanId = planId,
                    itemKey = "onion",
                    checkedAt = 9000L,
                    checked = false,
                    updatedAt = 9000L,
                    syncState = SyncState.PENDING,
                )
            )
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = emptyList(),
                    serverTimestamp = 5000L,
                    hasMore = false,
                    groceryListItems = listOf(
                        createSyncGroceryListItem(mealPlanId = planId, itemKey = "onion", checked = true, updatedAt = 3000L)
                    ),
                )
            )

            syncOrchestrator.sync()

            val local = shoppingListCheckDao.getCheck(planId, "onion")
            assertThat(local?.checked).isFalse()
            assertThat(local?.updatedAt).isEqualTo(9000L)
        }

    @Test
    fun `pull overwrites a local grocery item when the server version is newer`() = runTest(testDispatcher) {
        val planId = UuidV7Generator.newId()
        mealPlanDao.upsertMealPlan(createSyncMealPlanDto(uuid = planId).toMealPlanEntity())
        shoppingListCheckDao.upsert(
            ShoppingListCheckEntity(
                mealPlanId = planId,
                itemKey = "onion",
                checkedAt = 1000L,
                checked = false,
                updatedAt = 1000L,
                syncState = SyncState.PENDING,
            )
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                groceryListItems = listOf(
                    createSyncGroceryListItem(mealPlanId = planId, itemKey = "onion", checked = true, updatedAt = 9000L)
                ),
            )
        )

        syncOrchestrator.sync()

        val local = shoppingListCheckDao.getCheck(planId, "onion")
        assertThat(local?.checked).isTrue()
        assertThat(local?.syncState).isEqualTo(SyncState.SYNCED)
    }

    // ==================== INTEGRATION TESTS ====================

    @Test
    fun `full sync cycle push then pull`() = runTest(testDispatcher) {
        val localRecipe = createDirtyRecipe(uuid = recipeId1, title = "Local Recipe")
        recipeDao.upsertRecipe(localRecipe)

        val newServerRecipe = createSyncRecipeDto(uuid = recipeId2, title = "Server New Recipe")

        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = listOf(AcceptedEntityDto(recipeId1.toString(), 5000L)),
                conflicts = emptyList(),
                errors = emptyList(),
                serverTimestamp = 5000L
            )
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = listOf(newServerRecipe), serverTimestamp = 6000L, hasMore = false)
        )

        val result = syncOrchestrator.sync()

        assertThat(result.pushResult.accepted).isEqualTo(1)
        assertThat(result.pullResult.upserted).isEqualTo(1)

        val syncedLocal = recipeDao.getRecipeById(recipeId1)!!
        assertThat(syncedLocal.syncState).isEqualTo(SyncState.SYNCED)

        val pulledRecipe = recipeDao.getRecipeById(recipeId2)!!
        assertThat(pulledRecipe.title).isEqualTo("Server New Recipe")
        assertThat(pulledRecipe.syncState).isEqualTo(SyncState.SYNCED)
    }

    // ==================== fetchAndPersistRecipe (ChefAI#186) ====================

    private fun createRecipeDetailResponseDto(uuid: UUID = recipeId1) = RecipeDetailResponseDto(
        recipe = createSyncRecipeDto(uuid = uuid, title = "Fetched Recipe"),
        referenceData = SyncReferenceDataDto(
            ingredients = listOf(
                SyncIngredientDto(
                    uuid = ingredientId1.toString(),
                    displayName = "Flour",
                    allergenId = null,
                    sourcePrimaryId = null,
                    updatedAt = 100L,
                    deletedAt = null
                )
            ),
            tags = listOf(SyncTagDto(uuid = tagId1.toString(), displayName = "Quick", updatedAt = 100L, deletedAt = null)),
            labels = listOf(SyncLabelDto(uuid = labelId1.toString(), displayName = "Vegan", updatedAt = 100L, deletedAt = null)),
        ),
        creators = listOf(
            SyncCreatorDto(
                uuid = creatorId.toString(),
                displayName = "Chef Jane",
                email = "jane@example.com",
                avatarUrl = "",
                updatedAt = 100L,
                deletedAt = null
            )
        )
    )

    @Test
    fun `fetchAndPersistRecipe persists the recipe and its reference data, and returns PERSISTED`() =
        runTest(testDispatcher) {
            recipeDetailNetworkDataSource.resultToReturn =
                RecipeDetailNetworkResult.Success(createRecipeDetailResponseDto(uuid = recipeId1))

            val outcome = syncOrchestrator.fetchAndPersistRecipe(recipeId1)

            assertThat(outcome).isEqualTo(RecipeFetchOutcome.PERSISTED)
            assertThat(recipeDao.getRecipeById(recipeId1)?.title).isEqualTo("Fetched Recipe")
            assertThat(recipeDao.getRecipeById(recipeId1)?.syncState).isEqualTo(SyncState.SYNCED)
            assertThat(ingredientDao.getIngredientById(ingredientId1)?.displayName).isEqualTo("Flour")
            assertThat(tagDao.getTagById(tagId1)?.displayName).isEqualTo("Quick")
            assertThat(labelDao.getLabelById(labelId1)?.displayName).isEqualTo("Vegan")
            // Pins the ChefAI#186 fix: creator must be persisted too, or recipes.creatorId is a
            // dangling FK for any device that has never seen this author before.
            assertThat(userDao.getUserById(creatorId)?.displayName).isEqualTo("Chef Jane")
        }

    @Test
    fun `fetchAndPersistRecipe returns NOT_AVAILABLE without writing anything when the recipe is not found`() =
        runTest(testDispatcher) {
            recipeDetailNetworkDataSource.resultToReturn = RecipeDetailNetworkResult.NotFound

            val outcome = syncOrchestrator.fetchAndPersistRecipe(recipeId1)

            assertThat(outcome).isEqualTo(RecipeFetchOutcome.NOT_AVAILABLE)
            assertThat(recipeDao.getRecipeById(recipeId1)).isNull()
        }

    @Test
    fun `fetchAndPersistRecipe returns NETWORK_ERROR without writing anything on an Unauthorized result`() =
        runTest(testDispatcher) {
            recipeDetailNetworkDataSource.resultToReturn = RecipeDetailNetworkResult.Unauthorized

            val outcome = syncOrchestrator.fetchAndPersistRecipe(recipeId1)

            assertThat(outcome).isEqualTo(RecipeFetchOutcome.NETWORK_ERROR)
            assertThat(recipeDao.getRecipeById(recipeId1)).isNull()
        }

    @Test
    fun `fetchAndPersistRecipe returns NETWORK_ERROR without writing anything on an Error result`() =
        runTest(testDispatcher) {
            recipeDetailNetworkDataSource.resultToReturn = RecipeDetailNetworkResult.Error("boom")

            val outcome = syncOrchestrator.fetchAndPersistRecipe(recipeId1)

            assertThat(outcome).isEqualTo(RecipeFetchOutcome.NETWORK_ERROR)
            assertThat(recipeDao.getRecipeById(recipeId1)).isNull()
        }

    // ============ persistGeneratedRecipes (anonymous-capable stateless meal-plan generation) ============

    @Test
    fun `persistGeneratedRecipes writes every recipe and its reference data`() = runTest(testDispatcher) {
        val response = GenerateMealPlanStatelessResponseDto(
            days = emptyList(),
            recipes = listOf(
                createSyncRecipeDto(uuid = recipeId1, title = "Stateless Recipe 1"),
                createSyncRecipeDto(uuid = recipeId2, title = "Stateless Recipe 2"),
            ),
            referenceData = SyncReferenceDataDto(
                ingredients = listOf(
                    SyncIngredientDto(
                        uuid = ingredientId1.toString(),
                        displayName = "Flour",
                        allergenId = null,
                        sourcePrimaryId = null,
                        updatedAt = 100L,
                        deletedAt = null,
                    )
                ),
                tags = listOf(SyncTagDto(uuid = tagId1.toString(), displayName = "Quick", updatedAt = 100L, deletedAt = null)),
                labels = listOf(SyncLabelDto(uuid = labelId1.toString(), displayName = "Vegan", updatedAt = 100L, deletedAt = null)),
            ),
            creators = listOf(
                SyncCreatorDto(
                    uuid = creatorId.toString(),
                    displayName = "Chef Jane",
                    email = "jane@example.com",
                    avatarUrl = "",
                    updatedAt = 100L,
                    deletedAt = null,
                )
            ),
        )

        syncOrchestrator.persistGeneratedRecipes(response)

        assertThat(recipeDao.getRecipeById(recipeId1)?.title).isEqualTo("Stateless Recipe 1")
        assertThat(recipeDao.getRecipeById(recipeId2)?.title).isEqualTo("Stateless Recipe 2")
        assertThat(ingredientDao.getIngredientById(ingredientId1)?.displayName).isEqualTo("Flour")
        assertThat(tagDao.getTagById(tagId1)?.displayName).isEqualTo("Quick")
        assertThat(labelDao.getLabelById(labelId1)?.displayName).isEqualTo("Vegan")
        // The recipe's own creatorId FK must resolve — a fresh anonymous device has never seen
        // this author, same reasoning as fetchAndPersistRecipe's ChefAI#186 fix above.
        assertThat(userDao.getUserById(creatorId)?.displayName).isEqualTo("Chef Jane")
    }

    @Test
    fun `persistGeneratedRecipes updates a recipe already present locally rather than duplicating it`() =
        runTest(testDispatcher) {
            recipeDao.upsertRecipe(
                RecipeEntity(
                    uuid = recipeId1,
                    title = "Stale Local Title",
                    description = "",
                    imageUrl = "",
                    imageUrlThumbnail = "",
                    imageBlobId = null,
                    prepTimeMinutes = 5,
                    cookTimeMinutes = 5,
                    servings = 2,
                    creatorId = creatorId,
                    recipeExternalUrl = null,
                    privacy = RecipePrivacy.PUBLIC,
                    version = 1,
                    updatedAt = 1L,
                    deletedAt = null,
                    syncState = SyncState.SYNCED,
                )
            )
            val response = GenerateMealPlanStatelessResponseDto(
                days = emptyList(),
                recipes = listOf(createSyncRecipeDto(uuid = recipeId1, title = "Fresh Server Title", updatedAt = 500L)),
                referenceData = SyncReferenceDataDto(),
                creators = emptyList(),
            )

            syncOrchestrator.persistGeneratedRecipes(response)

            assertThat(recipeDao.getRecipeById(recipeId1)?.title).isEqualTo("Fresh Server Title")
        }

    // ==================== COOK EVENT SYNC TESTS (ADR-017) ====================

    private fun cookEvent(
        uuid: UUID = UuidV7Generator.newId(),
        recipeId: UUID = recipeId1,
        updatedAt: Long = 1000L,
        deletedAt: Long? = null,
        syncState: SyncState = SyncState.PENDING,
    ) = RecipeCookEventEntity(
        uuid = uuid,
        recipeId = recipeId,
        mealPlanId = UuidV7Generator.newId(),
        dayIndex = 2,
        slot = "DINNER",
        cookedAt = 1000L,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        syncState = syncState,
    )

    private fun cookEventDto(
        uuid: UUID = UuidV7Generator.newId(),
        recipeId: UUID = recipeId1,
        updatedAt: Long = 5000L,
        deletedAt: Long? = null,
    ) = SyncCookEventDto(
        id = uuid.toString(),
        recipeId = recipeId.toString(),
        mealPlanId = UuidV7Generator.newId().toString(),
        dayIndex = 1,
        slot = "LUNCH",
        cookedAt = 900L,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    private fun pullOf(vararg events: SyncCookEventDto) = SyncPullResponse(
        recipes = emptyList(),
        serverTimestamp = 5000L,
        hasMore = false,
        cookEvents = events.toList(),
    )

    private fun pushOf(results: CookEventPushResults) = SyncPushResponse(
        accepted = emptyList(),
        conflicts = emptyList(),
        errors = emptyList(),
        serverTimestamp = 5000L,
        cookEvents = results,
    )

    @Test
    fun `push sends pending cook events and tombstones but not synced ones`() = runTest(testDispatcher) {
        val live = cookEvent()
        val tombstone = cookEvent(deletedAt = 2000L, updatedAt = 2000L)
        cookEventDao.insert(live)
        cookEventDao.insert(tombstone)
        cookEventDao.insert(cookEvent(syncState = SyncState.SYNCED))

        syncOrchestrator.sync()

        val sent = syncNetworkDataSource.capturedPushRequests.single().cookEvents.associateBy { it.id }
        assertThat(sent.keys).containsExactly(live.uuid.toString(), tombstone.uuid.toString())
        assertThat(sent.getValue(live.uuid.toString()).deletedAt).isNull()
        assertThat(sent.getValue(tombstone.uuid.toString()).deletedAt).isEqualTo(2000L)
        assertThat(sent.getValue(live.uuid.toString()).slot).isEqualTo("DINNER")
    }

    @Test
    fun `push with only a dirty cook event still calls the backend`() = runTest(testDispatcher) {
        cookEventDao.insert(cookEvent())

        syncOrchestrator.sync()

        assertThat(syncNetworkDataSource.capturedPushRequests).hasSize(1)
    }

    @Test
    fun `accepted cook event is marked synced with the server timestamp`() = runTest(testDispatcher) {
        val event = cookEvent()
        cookEventDao.insert(event)
        syncNetworkDataSource.pushResponses.addLast(
            pushOf(CookEventPushResults(accepted = listOf(CookEventAcceptedDto(event.uuid.toString(), 7000L))))
        )

        syncOrchestrator.sync()

        val saved = requireNotNull(cookEventDao.getById(event.uuid))
        assertThat(saved.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(saved.updatedAt).isEqualTo(7000L)
        assertThat(cookEventDao.getAllDirty()).isEmpty()
    }

    @Test
    fun `cook event un-marked while its push is in flight stays pending`() = runTest(testDispatcher) {
        val event = cookEvent()
        cookEventDao.insert(event)
        syncNetworkDataSource.onPush = {
            cookEventDao.tombstoneForSlot(event.mealPlanId, event.dayIndex, event.slot, event.recipeId, deletedAt = 3000L)
        }
        syncNetworkDataSource.pushResponses.addLast(
            pushOf(CookEventPushResults(accepted = listOf(CookEventAcceptedDto(event.uuid.toString(), 7000L))))
        )

        syncOrchestrator.sync()

        val saved = requireNotNull(cookEventDao.getById(event.uuid))
        assertThat(saved.syncState).isEqualTo(SyncState.PENDING)
        assertThat(saved.deletedAt).isEqualTo(3000L)
    }

    @Test
    fun `EVENT_ID_TAKEN re-keys a live cook event and queues it again`() = runTest(testDispatcher) {
        val event = cookEvent()
        cookEventDao.insert(event)
        syncNetworkDataSource.pushResponses.addLast(
            pushOf(CookEventPushResults(errors = listOf(CookEventErrorDto(event.uuid.toString(), "EVENT_ID_TAKEN", "taken"))))
        )

        syncOrchestrator.sync()

        assertThat(cookEventDao.getById(event.uuid)).isNull()
        val rekeyed = cookEventDao.all.single()
        assertThat(rekeyed.uuid).isNotEqualTo(event.uuid)
        assertThat(rekeyed.syncState).isEqualTo(SyncState.PENDING)
        assertThat(rekeyed.recipeId).isEqualTo(event.recipeId)
        assertThat(rekeyed.deletedAt).isNull()
    }

    @Test
    fun `EVENT_ID_TAKEN drops a cook event tombstone`() = runTest(testDispatcher) {
        val tombstone = cookEvent(deletedAt = 2000L, updatedAt = 2000L)
        cookEventDao.insert(tombstone)
        syncNetworkDataSource.pushResponses.addLast(
            pushOf(CookEventPushResults(errors = listOf(CookEventErrorDto(tombstone.uuid.toString(), "EVENT_ID_TAKEN", "taken"))))
        )

        syncOrchestrator.sync()

        assertThat(cookEventDao.all).isEmpty()
    }

    @Test
    fun `a validation error parks the cook event so it is not resent forever`() = runTest(testDispatcher) {
        val event = cookEvent()
        cookEventDao.insert(event)
        syncNetworkDataSource.pushResponses.addLast(
            pushOf(CookEventPushResults(errors = listOf(CookEventErrorDto(event.uuid.toString(), "INVALID_SLOT", "bad"))))
        )

        syncOrchestrator.sync()
        syncOrchestrator.sync()

        assertThat(cookEventDao.getById(event.uuid)?.syncState).isEqualTo(SyncState.CANCELLED)
        assertThat(syncNetworkDataSource.capturedPushRequests).hasSize(1)
    }

    @Test
    fun `pull inserts a new cook event as synced`() = runTest(testDispatcher) {
        val dto = cookEventDto()
        syncNetworkDataSource.pullResponses.addLast(pullOf(dto))

        syncOrchestrator.sync()

        val saved = requireNotNull(cookEventDao.getById(UUID.fromString(dto.id)))
        assertThat(saved.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(saved.deletedAt).isNull()
        assertThat(saved.slot).isEqualTo("LUNCH")
        assertThat(saved.updatedAt).isEqualTo(5000L)
    }

    @Test
    fun `pulling the same cook event twice is idempotent`() = runTest(testDispatcher) {
        val dto = cookEventDto()
        syncNetworkDataSource.pullResponses.addLast(pullOf(dto))
        syncNetworkDataSource.pullResponses.addLast(pullOf(dto))

        syncOrchestrator.sync()
        syncOrchestrator.sync()

        assertThat(cookEventDao.all).hasSize(1)
    }

    @Test
    fun `pulled tombstone hides a known cook event`() = runTest(testDispatcher) {
        val event = cookEvent(syncState = SyncState.SYNCED)
        cookEventDao.insert(event)
        syncNetworkDataSource.pullResponses.addLast(
            pullOf(cookEventDto(uuid = event.uuid, updatedAt = 6000L, deletedAt = 5500L))
        )

        syncOrchestrator.sync()

        val saved = requireNotNull(cookEventDao.getById(event.uuid))
        assertThat(saved.deletedAt).isEqualTo(5500L)
        assertThat(saved.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(cookEventDao.observeCookedRecipeIds().first()).isEmpty()
    }

    @Test
    fun `pulled tombstone is final even over a pending local live event`() = runTest(testDispatcher) {
        val event = cookEvent(syncState = SyncState.PENDING)
        cookEventDao.insert(event)
        syncNetworkDataSource.pushResponses.addLast(pushOf(CookEventPushResults()))
        syncNetworkDataSource.pullResponses.addLast(
            pullOf(cookEventDto(uuid = event.uuid, updatedAt = 6000L, deletedAt = 5500L))
        )

        syncOrchestrator.sync()

        assertThat(cookEventDao.getById(event.uuid)?.deletedAt).isEqualTo(5500L)
    }

    @Test
    fun `pulled tombstone for an unknown cook event is skipped`() = runTest(testDispatcher) {
        syncNetworkDataSource.pullResponses.addLast(pullOf(cookEventDto(deletedAt = 5500L)))

        syncOrchestrator.sync()

        assertThat(cookEventDao.all).isEmpty()
    }

    @Test
    fun `pulled live event does not revive a locally un-marked one`() = runTest(testDispatcher) {
        val tombstone = cookEvent(deletedAt = 2000L, updatedAt = 2000L)
        cookEventDao.insert(tombstone)
        syncNetworkDataSource.pushResponses.addLast(pushOf(CookEventPushResults()))
        syncNetworkDataSource.pullResponses.addLast(pullOf(cookEventDto(uuid = tombstone.uuid)))

        syncOrchestrator.sync()

        assertThat(cookEventDao.getById(tombstone.uuid)?.deletedAt).isEqualTo(2000L)
        assertThat(cookEventDao.observeCookedRecipeIds().first()).isEmpty()
    }

    @Test
    fun `cook events do not move the pull cursor`() = runTest(testDispatcher) {
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                cookEvents = listOf(cookEventDto(updatedAt = 99_000L)),
            )
        )

        syncOrchestrator.sync()

        assertThat(syncMetadataDao.getLastSyncedAt(SyncOrchestrator.ENTITY_TYPE_RECIPES)).isEqualTo(5000L)
    }

    // ==================== SAVED MEAL PLAN SYNC ====================

    private val savedOwnerId: UUID by lazy { requireNotNull(sessionManager.getCurrentUserId()) }

    /** A session that reports an authenticated user, which the saved-plan pull requires. */
    private fun signedInSession(): SessionManager = mockk<SessionManager>(relaxed = true).also {
        every { it.getCurrentUser() } returns mockk<User>(relaxed = true)
        every { it.getCurrentUserId() } returns savedOwnerId
    }

    private fun useSignedIn() {
        syncOrchestrator = buildOrchestrator(signedInSession())
    }

    private fun savedPlan(
        uuid: UUID = UuidV7Generator.newId(),
        title: String = "Weeknight Plan",
        updatedAt: Long = 1000L,
        deletedAt: Long? = null,
        heroImagePath: String? = null,
        syncState: SyncState = SyncState.PENDING,
    ) = SavedMealPlanEntity(
        uuid = uuid,
        userId = savedOwnerId,
        title = title,
        preferencesJson = "{}",
        daysJson = "[]",
        heroImagePath = heroImagePath,
        createdAt = 500L,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        syncState = syncState,
    )

    private fun savedPlanDto(
        uuid: UUID = UuidV7Generator.newId(),
        title: String = "Server Plan",
        updatedAt: Long = 5000L,
        deletedAt: Long? = null,
        lunch: UUID? = null,
    ) = SyncSavedMealPlanDto(
        uuid = uuid.toString(),
        ownerId = savedOwnerId.toString(),
        title = title,
        preferencesJson = "{}",
        days = listOf(SyncSavedMealPlanDayDto(0, lunch?.toString(), null)),
        createdAt = 500L,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
    )

    private fun savedPullOf(vararg plans: SyncSavedMealPlanDto) = SyncPullResponse(
        recipes = emptyList(),
        serverTimestamp = 5000L,
        hasMore = false,
        savedMealPlans = plans.toList(),
    )

    private fun savedPushOf(results: SavedMealPlanPushResults) = SyncPushResponse(
        accepted = emptyList(),
        conflicts = emptyList(),
        errors = emptyList(),
        serverTimestamp = 5000L,
        savedMealPlans = results,
    )

    @Test
    fun `push sends pending saved plans and tombstones but not synced ones`() = runTest(testDispatcher) {
        val live = savedPlan(heroImagePath = "/data/photo")
        val tombstone = savedPlan(deletedAt = 2000L, updatedAt = 2000L)
        savedPlanDao.upsert(live)
        savedPlanDao.upsert(tombstone)
        savedPlanDao.upsert(savedPlan(syncState = SyncState.SYNCED))

        syncOrchestrator.sync()

        val sent = syncNetworkDataSource.capturedPushRequests.single().savedMealPlans.associateBy { it.uuid }
        assertThat(sent.keys).containsExactly(live.uuid.toString(), tombstone.uuid.toString())
        assertThat(sent.getValue(live.uuid.toString()).ownerId).isEqualTo(savedOwnerId.toString())
        assertThat(sent.getValue(tombstone.uuid.toString()).deletedAt).isEqualTo(2000L)
    }

    @Test
    fun `accepted saved plan is marked synced with the server timestamp`() = runTest(testDispatcher) {
        val plan = savedPlan()
        savedPlanDao.upsert(plan)
        syncNetworkDataSource.pushResponses.addLast(
            savedPushOf(SavedMealPlanPushResults(accepted = listOf(AcceptedEntityDto(plan.uuid.toString(), 7000L))))
        )

        syncOrchestrator.sync()

        val saved = requireNotNull(savedPlanDao.getById(plan.uuid))
        assertThat(saved.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(saved.updatedAt).isEqualTo(7000L)
    }

    @Test
    fun `saved plan deleted while its push is in flight stays pending`() = runTest(testDispatcher) {
        val plan = savedPlan()
        savedPlanDao.upsert(plan)
        syncNetworkDataSource.onPush = { savedPlanDao.softDelete(plan.uuid, 3000L) }
        syncNetworkDataSource.pushResponses.addLast(
            savedPushOf(SavedMealPlanPushResults(accepted = listOf(AcceptedEntityDto(plan.uuid.toString(), 7000L))))
        )

        syncOrchestrator.sync()

        val saved = requireNotNull(savedPlanDao.getById(plan.uuid))
        assertThat(saved.syncState).isEqualTo(SyncState.PENDING)
        assertThat(saved.deletedAt).isEqualTo(3000L)
    }

    @Test
    fun `saved plan conflict leaves the row pending for the next pull`() = runTest(testDispatcher) {
        val plan = savedPlan()
        savedPlanDao.upsert(plan)
        syncNetworkDataSource.pushResponses.addLast(
            savedPushOf(SavedMealPlanPushResults(conflicts = listOf(plan.uuid.toString())))
        )

        syncOrchestrator.sync()

        assertThat(savedPlanDao.getById(plan.uuid)?.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `SAVED_PLAN_ID_TAKEN re-keys a live saved plan and moves its image`() = runTest(testDispatcher) {
        val plan = savedPlan(heroImagePath = "/old/path")
        savedPlanDao.upsert(plan)
        coEvery { savedPlanImageStore.move(plan.uuid, any()) } returns "/new/path"
        syncNetworkDataSource.pushResponses.addLast(
            savedPushOf(SavedMealPlanPushResults(errors = listOf(SyncErrorDto(plan.uuid.toString(), "SAVED_PLAN_ID_TAKEN", "taken"))))
        )

        syncOrchestrator.sync()

        assertThat(savedPlanDao.getById(plan.uuid)).isNull()
        val rekeyed = savedPlanDao.all.single()
        assertThat(rekeyed.uuid).isNotEqualTo(plan.uuid)
        assertThat(rekeyed.syncState).isEqualTo(SyncState.PENDING)
        assertThat(rekeyed.heroImagePath).isEqualTo("/new/path")
        assertThat(rekeyed.title).isEqualTo(plan.title)
    }

    @Test
    fun `SAVED_PLAN_ID_TAKEN drops a saved plan tombstone`() = runTest(testDispatcher) {
        val tombstone = savedPlan(deletedAt = 2000L, updatedAt = 2000L)
        savedPlanDao.upsert(tombstone)
        syncNetworkDataSource.pushResponses.addLast(
            savedPushOf(SavedMealPlanPushResults(errors = listOf(SyncErrorDto(tombstone.uuid.toString(), "SAVED_PLAN_ID_TAKEN", "taken"))))
        )

        syncOrchestrator.sync()

        assertThat(savedPlanDao.all).isEmpty()
    }

    @Test
    fun `a validation error parks the saved plan so it is not resent forever`() = runTest(testDispatcher) {
        val plan = savedPlan()
        savedPlanDao.upsert(plan)
        syncNetworkDataSource.pushResponses.addLast(
            savedPushOf(SavedMealPlanPushResults(errors = listOf(SyncErrorDto(plan.uuid.toString(), "INVALID_SAVED_PLAN_TITLE", "bad"))))
        )

        syncOrchestrator.sync()
        syncOrchestrator.sync()

        assertThat(savedPlanDao.getById(plan.uuid)?.syncState).isEqualTo(SyncState.CANCELLED)
        assertThat(syncNetworkDataSource.capturedPushRequests).hasSize(1)
    }

    @Test
    fun `pull inserts a new saved plan as synced`() = runTest(testDispatcher) {
        useSignedIn()
        val lunch = UuidV7Generator.newId()
        val dto = savedPlanDto(lunch = lunch)
        syncNetworkDataSource.pullResponses.addLast(savedPullOf(dto))

        syncOrchestrator.sync()

        val saved = requireNotNull(savedPlanDao.getById(UUID.fromString(dto.uuid)))
        assertThat(saved.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(saved.title).isEqualTo("Server Plan")
        assertThat(saved.heroImagePath).isNull()
        assertThat(saved.daysJson).contains(lunch.toString())
    }

    @Test
    fun `pull keeps the local image path of a known saved plan`() = runTest(testDispatcher) {
        useSignedIn()
        val local = savedPlan(heroImagePath = "/data/photo", updatedAt = 1000L, syncState = SyncState.SYNCED)
        savedPlanDao.upsert(local)
        syncNetworkDataSource.pullResponses.addLast(savedPullOf(savedPlanDto(uuid = local.uuid, title = "Renamed", updatedAt = 5000L)))

        syncOrchestrator.sync()

        val saved = requireNotNull(savedPlanDao.getById(local.uuid))
        assertThat(saved.title).isEqualTo("Renamed")
        assertThat(saved.heroImagePath).isEqualTo("/data/photo")
    }

    @Test
    fun `stale pull loses to a newer local edit`() = runTest(testDispatcher) {
        useSignedIn()
        val local = savedPlan(title = "Local edit", updatedAt = 9000L)
        savedPlanDao.upsert(local)
        syncNetworkDataSource.pushResponses.addLast(savedPushOf(SavedMealPlanPushResults()))
        syncNetworkDataSource.pullResponses.addLast(savedPullOf(savedPlanDto(uuid = local.uuid, updatedAt = 5000L)))

        syncOrchestrator.sync()

        assertThat(savedPlanDao.getById(local.uuid)?.title).isEqualTo("Local edit")
    }

    @Test
    fun `pulled tombstone soft-deletes the saved plan and removes its image`() = runTest(testDispatcher) {
        useSignedIn()
        val local = savedPlan(heroImagePath = "/data/photo", updatedAt = 1000L, syncState = SyncState.SYNCED)
        savedPlanDao.upsert(local)
        syncNetworkDataSource.pullResponses.addLast(
            savedPullOf(savedPlanDto(uuid = local.uuid, updatedAt = 6000L, deletedAt = 5500L))
        )

        syncOrchestrator.sync()

        val saved = requireNotNull(savedPlanDao.getById(local.uuid))
        assertThat(saved.deletedAt).isEqualTo(5500L)
        assertThat(saved.heroImagePath).isNull()
        coVerify { savedPlanImageStore.delete(local.uuid) }
    }

    @Test
    fun `pull skips saved plans when there is no authenticated user`() = runTest(testDispatcher) {
        // The default test session is anonymous.
        syncNetworkDataSource.pullResponses.addLast(savedPullOf(savedPlanDto()))

        syncOrchestrator.sync()

        assertThat(savedPlanDao.all).isEmpty()
    }

    @Test
    fun `saved plans do not move the pull cursor`() = runTest(testDispatcher) {
        useSignedIn()
        syncNetworkDataSource.pullResponses.addLast(savedPullOf(savedPlanDto(updatedAt = 99_000L)))

        syncOrchestrator.sync()

        assertThat(syncMetadataDao.getLastSyncedAt(SyncOrchestrator.ENTITY_TYPE_RECIPES)).isEqualTo(5000L)
    }

    // ==================== PULL CURSOR OWNERSHIP AND ROWS THAT NEVER SETTLE ====================
    // Target behaviour from the backend repo's docs/sync-design-review.md (F3 and section 3.4).

    @Test
    fun `pull asks for the next page from the server's cursor when a bookmark on the page is newer`() =
        runTest(testDispatcher) {
            val userId = UuidV7Generator.newId()
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = listOf(createSyncRecipeDto(uuid = recipeId1, updatedAt = 1000L)),
                    serverTimestamp = 1500L,
                    hasMore = true,
                    bookmarkedRecipes = listOf(
                        SyncBookmarkPullDto(
                            userId = userId.toString(),
                            recipeId = recipeId1.toString(),
                            updatedAt = 9000L,
                            deletedAt = null,
                        )
                    ),
                )
            )
            syncNetworkDataSource.pullResponses.addLast(
                SyncPullResponse(
                    recipes = listOf(createSyncRecipeDto(uuid = recipeId2, updatedAt = 2000L)),
                    serverTimestamp = 2500L,
                    hasMore = false,
                )
            )

            syncOrchestrator.sync()

            // Asking from 9000 instead would skip every recipe the server stamped between 1500 and 9000.
            assertThat(syncNetworkDataSource.capturedPullCalls.map { it.first }).containsExactly(0L, 1500L).inOrder()
        }

    @Test
    fun `a meal plan's edit time does not move the pull cursor`() = runTest(testDispatcher) {
        // updatedAt on a pulled plan is the editing device's clock; the cursor is the server's.
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = emptyList(),
                serverTimestamp = 5000L,
                hasMore = false,
                mealPlans = listOf(createSyncMealPlanDto(updatedAt = 99_000L)),
            )
        )

        syncOrchestrator.sync()

        assertThat(syncMetadataDao.getLastSyncedAt(SyncOrchestrator.ENTITY_TYPE_RECIPES)).isEqualTo(5000L)
    }

    @Test
    fun `a recipe the server rejects for good is parked instead of resent on every sync`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1))
        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = emptyList(),
                conflicts = emptyList(),
                errors = listOf(
                    SyncErrorDto(recipeId1.toString(), "INVALID_TEXT", "text fields must not contain the NUL character (U+0000)")
                ),
                serverTimestamp = 5000L
            )
        )

        syncOrchestrator.sync()
        syncOrchestrator.sync()

        assertThat(syncNetworkDataSource.capturedPushRequests).hasSize(1)
        assertThat(recipeDao.getRecipeById(recipeId1)?.syncState).isEqualTo(SyncState.CANCELLED)
    }

    @Test
    fun `a grocery check the server refuses as stale does not stay dirty`() = runTest(testDispatcher) {
        val planId = UuidV7Generator.newId()
        mealPlanDao.upsertMealPlan(createSyncMealPlanDto(uuid = planId).toMealPlanEntity())
        shoppingListCheckDao.upsert(
            ShoppingListCheckEntity(
                mealPlanId = planId,
                itemKey = "onion",
                checkedAt = 1000L,
                checked = false,
                updatedAt = 1000L,
                syncState = SyncState.PENDING,
            )
        )
        // The server refuses the row and the pulls carry nothing: the winning row is already behind
        // this device's cursor, so the conflict entry itself has to carry it.
        val winner = createSyncGroceryListItem(mealPlanId = planId, itemKey = "onion", checked = true, updatedAt = 4000L)
        val refused = SyncPushResponse(
            accepted = emptyList(),
            conflicts = emptyList(),
            errors = emptyList(),
            serverTimestamp = 5000L,
            groceryListItems = GroceryItemPushResults(
                conflicts = listOf(GroceryItemIdentifierDto(planId.toString(), "onion")),
                conflictVersions = listOf(winner),
            ),
        )
        syncNetworkDataSource.pushResponses.addLast(refused)

        syncOrchestrator.sync()
        syncOrchestrator.sync()

        assertThat(shoppingListCheckDao.getCheck(planId, "onion")).isEqualTo(winner.toEntity())
        assertThat(shoppingListCheckDao.getAllDirty()).isEmpty()
        assertThat(syncNetworkDataSource.capturedPushRequests).hasSize(1)
    }

    @Test
    fun `a grocery conflict without a winning row keeps today's behaviour and stays pending`() = runTest(testDispatcher) {
        // A backend that sends only ids: nothing to apply, the row waits for a pull.
        val planId = UuidV7Generator.newId()
        mealPlanDao.upsertMealPlan(createSyncMealPlanDto(uuid = planId).toMealPlanEntity())
        shoppingListCheckDao.upsert(pendingCheck(planId))
        syncNetworkDataSource.pushResponses.addLast(
            errorPush(groceryListItems = GroceryItemPushResults(conflicts = listOf(GroceryItemIdentifierDto(planId.toString(), "onion"))))
        )

        syncOrchestrator.sync()

        assertThat(shoppingListCheckDao.getCheck(planId, "onion")?.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `a meal plan conflict applies the server's winning plan and its days`() = runTest(testDispatcher) {
        val local = pendingMealPlan(updatedAt = 3000L)
        mealPlanDao.upsertMealPlan(local.copy(name = "Local edit"))
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED))
        // Older than the local row: a pull would lose to it, but the server has already decided.
        val winner = createSyncMealPlanDto(
            uuid = local.uuid,
            name = "Server plan",
            updatedAt = 2000L,
            days = listOf(createSyncMealPlanDayDto(dayIndex = 0, dinnerRecipeId = recipeId1)),
        )
        syncNetworkDataSource.pushResponses.addLast(
            errorPush(mealPlans = MealPlanPushResults(conflicts = listOf(local.uuid.toString()), conflictVersions = listOf(winner)))
        )

        syncOrchestrator.sync()

        val plan = requireNotNull(mealPlanDao.getMealPlanById(local.uuid))
        assertThat(plan.name).isEqualTo("Server plan")
        assertThat(plan.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(mealPlanDao.getDaysForMealPlan(local.uuid).single().dinnerRecipeId).isEqualTo(recipeId1)
        assertThat(mealPlanDao.getAllDirty()).isEmpty()
    }

    @Test
    fun `a meal plan edited while its conflicting push is in flight keeps the edit`() = runTest(testDispatcher) {
        val local = pendingMealPlan(updatedAt = 3000L)
        mealPlanDao.upsertMealPlan(local)
        syncNetworkDataSource.onPush = { mealPlanDao.upsertMealPlan(local.copy(name = "Newer edit", updatedAt = 3500L)) }
        val winner = createSyncMealPlanDto(uuid = local.uuid, name = "Server plan", updatedAt = 3200L)
        syncNetworkDataSource.pushResponses.addLast(
            errorPush(mealPlans = MealPlanPushResults(conflicts = listOf(local.uuid.toString()), conflictVersions = listOf(winner)))
        )

        syncOrchestrator.sync()

        val plan = requireNotNull(mealPlanDao.getMealPlanById(local.uuid))
        assertThat(plan.name).isEqualTo("Newer edit")
        assertThat(plan.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `a newer pull over a pending plan keeps the slots edited here after it and stays pending (QA F3)`() = runTest(testDispatcher) {
        // Given a local plan whose lunch was cleared here at 3000 and not yet accepted by the server
        val paella = UuidV7Generator.newId()
        val soup = UuidV7Generator.newId()
        listOf(paella, soup).forEach { recipeDao.upsertRecipe(createDirtyRecipe(uuid = it, syncState = SyncState.SYNCED)) }
        val local = pendingMealPlan(updatedAt = 3000L)
        val dayId = UuidV7Generator.newId()
        mealPlanDao.upsertMealPlan(local)
        mealPlanDao.upsertDays(
            listOf(
                MealPlanDayEntity(dayId, local.uuid, 0, dinnerRecipeId = paella, lunchRecipeId = null, dinnerUpdatedAt = 1000L, lunchUpdatedAt = 3000L)
            )
        )
        syncNetworkDataSource.pushResponses.addLast(errorPush())
        // And the server's copy, newer at plan level, where another member swapped dinner at 4000
        val server = createSyncMealPlanDto(uuid = local.uuid, updatedAt = 4000L).copy(
            days = listOf(createSyncMealPlanDayDto(uuid = dayId, dinnerRecipeId = soup, lunchRecipeId = paella).copy(dinnerUpdatedAt = 4000L, lunchUpdatedAt = 1000L)),
        )
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(recipes = emptyList(), serverTimestamp = 5000L, hasMore = false, mealPlans = listOf(server))
        )

        // When it syncs
        syncOrchestrator.sync()

        // Then both edits are there, and the local one is still waiting to be pushed
        val day = mealPlanDao.getDaysForMealPlan(local.uuid).single()
        assertThat(day.lunchRecipeId).isNull()
        assertThat(day.lunchUpdatedAt).isEqualTo(3000L)
        assertThat(day.dinnerRecipeId).isEqualTo(soup)
        assertThat(day.dinnerUpdatedAt).isEqualTo(4000L)
        assertThat(mealPlanDao.getMealPlanById(local.uuid)?.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `pushed days carry their slot stamps`() = runTest(testDispatcher) {
        val local = pendingMealPlan(updatedAt = 3000L)
        mealPlanDao.upsertMealPlan(local)
        mealPlanDao.upsertDays(listOf(MealPlanDayEntity(UuidV7Generator.newId(), local.uuid, 0, null, null, dinnerUpdatedAt = 1000L, lunchUpdatedAt = 3000L)))

        syncOrchestrator.sync()

        val pushedDay = syncNetworkDataSource.capturedPushRequests.flatMap { it.mealPlans }.single().days.single()
        assertThat(pushedDay.dinnerUpdatedAt).isEqualTo(1000L)
        assertThat(pushedDay.lunchUpdatedAt).isEqualTo(3000L)
    }

    @Test
    fun `a saved plan conflict applies the server's winning copy`() = runTest(testDispatcher) {
        val local = savedPlan(title = "Local edit", updatedAt = 3000L, heroImagePath = "/data/photo")
        savedPlanDao.upsert(local)
        val winner = savedPlanDto(uuid = local.uuid, title = "Server title", updatedAt = 2000L)
        syncNetworkDataSource.pushResponses.addLast(
            savedPushOf(SavedMealPlanPushResults(conflicts = listOf(local.uuid.toString()), conflictVersions = listOf(winner)))
        )

        syncOrchestrator.sync()

        val row = requireNotNull(savedPlanDao.getById(local.uuid))
        assertThat(row).isEqualTo(winner.toEntity(heroImagePath = "/data/photo"))
        assertThat(row.syncState).isEqualTo(SyncState.SYNCED)
    }

    // ==================== PERMANENT PUSH ERRORS ====================

    private fun pendingMealPlan(uuid: UUID = UuidV7Generator.newId(), updatedAt: Long = 1000L) =
        createSyncMealPlanDto(uuid = uuid, updatedAt = updatedAt).toMealPlanEntity()
            .copy(syncState = SyncState.PENDING)

    private fun pendingCheck(mealPlanId: UUID, updatedAt: Long = 1000L) = ShoppingListCheckEntity(
        mealPlanId = mealPlanId,
        itemKey = "onion",
        checkedAt = updatedAt,
        checked = true,
        updatedAt = updatedAt,
        syncState = SyncState.PENDING,
    )

    private fun errorPush(
        mealPlans: MealPlanPushResults = MealPlanPushResults(),
        groceryListItems: GroceryItemPushResults = GroceryItemPushResults(),
        bookmarkErrors: List<BookmarkErrorDto> = emptyList(),
    ) = SyncPushResponse(
        accepted = emptyList(),
        conflicts = emptyList(),
        errors = emptyList(),
        serverTimestamp = 5000L,
        bookmarkErrors = bookmarkErrors,
        mealPlans = mealPlans,
        groceryListItems = groceryListItems,
    )

    @Test
    fun `a recipe error code this client does not know parks the recipe`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1))
        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = emptyList(),
                conflicts = emptyList(),
                errors = listOf(SyncErrorDto(recipeId1.toString(), "SOME_FUTURE_CODE", "new")),
                serverTimestamp = 5000L
            )
        )

        syncOrchestrator.sync()

        assertThat(recipeDao.getRecipeById(recipeId1)?.syncState).isEqualTo(SyncState.CANCELLED)
        assertThat(recipeDao.getAllDirty()).isEmpty()
    }

    @Test
    fun `a recipe edited while its refused push is in flight stays pending`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, updatedAt = 1000L))
        syncNetworkDataSource.onPush = {
            recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, title = "Fixed", updatedAt = 2000L))
        }
        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = emptyList(),
                conflicts = emptyList(),
                errors = listOf(SyncErrorDto(recipeId1.toString(), "INVALID_TEXT", "bad")),
                serverTimestamp = 5000L
            )
        )

        syncOrchestrator.sync()

        assertThat(recipeDao.getRecipeById(recipeId1)?.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `pull replaces a parked recipe only with a newer server version`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, syncState = SyncState.CANCELLED, updatedAt = 3000L))
        syncNetworkDataSource.pullResponses.addLast(
            SyncPullResponse(
                recipes = listOf(createSyncRecipeDto(uuid = recipeId1, title = "Server", updatedAt = 4000L)),
                serverTimestamp = 5000L,
                hasMore = false
            )
        )

        syncOrchestrator.sync()

        val row = requireNotNull(recipeDao.getRecipeById(recipeId1))
        assertThat(row.title).isEqualTo("Server")
        assertThat(row.syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `a meal plan refused for good is parked, a retryable refusal keeps it pending`() = runTest(testDispatcher) {
        val parked = pendingMealPlan()
        val retried = pendingMealPlan()
        mealPlanDao.upsertMealPlan(parked)
        mealPlanDao.upsertMealPlan(retried)
        syncNetworkDataSource.pushResponses.addLast(
            errorPush(
                mealPlans = MealPlanPushResults(
                    errors = listOf(
                        SyncErrorDto(parked.uuid.toString(), "INVALID_HOUSEHOLD", "bad"),
                        SyncErrorDto(retried.uuid.toString(), "MEAL_PLAN_RECIPE_NOT_ACCESSIBLE", "later"),
                    )
                )
            )
        )

        syncOrchestrator.sync()

        assertThat(mealPlanDao.getMealPlanById(parked.uuid)?.syncState).isEqualTo(SyncState.CANCELLED)
        assertThat(mealPlanDao.getMealPlanById(retried.uuid)?.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `a grocery check refused for good is parked`() = runTest(testDispatcher) {
        val plan = createSyncMealPlanDto().toMealPlanEntity()
        mealPlanDao.upsertMealPlan(plan)
        shoppingListCheckDao.upsert(pendingCheck(plan.uuid))
        syncNetworkDataSource.pushResponses.addLast(
            errorPush(
                groceryListItems = GroceryItemPushResults(
                    errors = listOf(GroceryItemErrorDto(plan.uuid.toString(), "onion", "INVALID_ITEM_KEY", "bad"))
                )
            )
        )

        syncOrchestrator.sync()

        assertThat(shoppingListCheckDao.getCheck(plan.uuid, "onion")?.syncState).isEqualTo(SyncState.CANCELLED)
    }

    @Test
    fun `a grocery check whose plan is still waiting to be accepted is not parked`() = runTest(testDispatcher) {
        // The plan hits a retryable error, so the server has no plan to attach the check to yet.
        val plan = pendingMealPlan()
        mealPlanDao.upsertMealPlan(plan)
        shoppingListCheckDao.upsert(pendingCheck(plan.uuid))
        syncNetworkDataSource.pushResponses.addLast(
            errorPush(
                mealPlans = MealPlanPushResults(
                    errors = listOf(SyncErrorDto(plan.uuid.toString(), "INTERNAL_ERROR", "later"))
                ),
                groceryListItems = GroceryItemPushResults(
                    errors = listOf(GroceryItemErrorDto(plan.uuid.toString(), "onion", "MEAL_PLAN_NOT_ACCESSIBLE", "no plan"))
                ),
            )
        )

        syncOrchestrator.sync()

        assertThat(shoppingListCheckDao.getCheck(plan.uuid, "onion")?.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `a bookmark refused for good is parked, one waiting on its recipe is not`() = runTest(testDispatcher) {
        val userId = requireNotNull(sessionManager.getCurrentUserId()) { "test session should have a user" }
        // recipeId1 is already on the server and the bookmark is refused for good; recipeId2 is a
        // local recipe the server refused with a retryable error, so its bookmark can still land.
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, syncState = SyncState.SYNCED))
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId2))
        bookmarkedRecipeDao.upsert(BookmarkedRecipeEntity(userId = userId, recipeId = recipeId1, updatedAt = 1000L, deletedAt = null))
        bookmarkedRecipeDao.upsert(BookmarkedRecipeEntity(userId = userId, recipeId = recipeId2, updatedAt = 1000L, deletedAt = null))
        syncNetworkDataSource.pushResponses.addLast(
            errorPush(
                bookmarkErrors = listOf(
                    BookmarkErrorDto(recipeId1.toString(), "RECIPE_NOT_FOUND", "private"),
                    BookmarkErrorDto(recipeId2.toString(), "RECIPE_NOT_FOUND", "not there yet"),
                )
            ).copy(errors = listOf(SyncErrorDto(recipeId2.toString(), "INTERNAL_ERROR", "later")))
        )

        syncOrchestrator.sync()

        assertThat(bookmarkedRecipeDao.get(userId, recipeId1)?.syncState).isEqualTo(SyncState.CANCELLED)
        assertThat(bookmarkedRecipeDao.get(userId, recipeId2)?.syncState).isEqualTo(SyncState.PENDING)
    }

    // ==================== EDITS MADE WHILE A SYNC RUNS ====================

    @Test
    fun `an edit made while the push is in flight is reported as unsent`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, updatedAt = 1000L))
        syncNetworkDataSource.onPush = {
            recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1, title = "Edited mid-sync", updatedAt = 2000L))
        }

        val result = syncOrchestrator.sync()

        assertThat(result.hasUnsentChanges).isTrue()
    }

    @Test
    fun `a row the server left pending for a retry is not reported as unsent`() = runTest(testDispatcher) {
        // Otherwise a lasting server fault would chain syncs back to back.
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1))
        syncNetworkDataSource.pushResponses.addLast(
            SyncPushResponse(
                accepted = emptyList(),
                conflicts = emptyList(),
                errors = listOf(SyncErrorDto(recipeId1.toString(), "INTERNAL_ERROR", "later")),
                serverTimestamp = 5000L
            )
        )

        val result = syncOrchestrator.sync()

        assertThat(recipeDao.getRecipeById(recipeId1)?.syncState).isEqualTo(SyncState.PENDING)
        assertThat(result.hasUnsentChanges).isFalse()
    }

    @Test
    fun `a sync that sent everything reports nothing unsent`() = runTest(testDispatcher) {
        recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1))

        val result = syncOrchestrator.sync()

        assertThat(result.hasUnsentChanges).isFalse()
    }

    @Test
    fun `two syncs started together run one after the other`() = runTest(testDispatcher) {
        // Given each pull stays in flight for a while and we count overlapping pulls
        var inFlight = 0
        var maxInFlight = 0
        syncNetworkDataSource.onPull = {
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            delay(1_000)
            inFlight--
        }

        // When two syncs start at the same moment (QA F6: login's sync plus a periodic run)
        listOf(async { syncOrchestrator.sync() }, async { syncOrchestrator.sync() }).awaitAll()

        // Then both pulled, but never at the same time
        assertThat(syncNetworkDataSource.capturedPullCalls).hasSize(2)
        assertThat(maxInFlight).isEqualTo(1)
    }

    @Test
    fun `a logout push waits for a sync in progress`() = runTest(testDispatcher) {
        // Given a sync whose pull stays in flight, and an edit made while it does
        var pullInFlight = false
        var pushedDuringPull = false
        syncNetworkDataSource.onPull = {
            pullInFlight = true
            recipeDao.upsertRecipe(createDirtyRecipe(uuid = recipeId1))
            delay(1_000)
            pullInFlight = false
        }
        syncNetworkDataSource.onPush = { if (pullInFlight) pushedDuringPull = true }

        // When logout pushes pending changes during that sync
        val running = async { syncOrchestrator.sync() }
        val logoutPush = async { syncOrchestrator.pushPendingChanges() }
        listOf(running, logoutPush).awaitAll()

        // Then its push waited for the sync instead of interleaving with the pull
        assertThat(pushedDuringPull).isFalse()
        assertThat(syncNetworkDataSource.capturedPushRequests.flatMap { it.recipes }.map { it.uuid })
            .contains(recipeId1.toString())
    }
}
