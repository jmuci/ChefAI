package com.tenmilelabs.chefai.core.data.sync

import com.tenmilelabs.chefai.core.data.local.room.BookmarkedRecipeEntity
import com.tenmilelabs.chefai.core.data.local.room.MealPlanDayEntity
import com.tenmilelabs.chefai.core.data.local.UuidV7Generator
import com.tenmilelabs.chefai.core.data.local.room.dao.RecipeCookEventDao
import com.tenmilelabs.chefai.core.data.local.room.dao.SavedMealPlanDao
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncErrorDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncSavedMealPlanDto
import com.tenmilelabs.chefai.mealplans.data.local.SavedPlanImageStore
import com.tenmilelabs.chefai.core.data.local.room.carryForwardCookedMarks
import com.tenmilelabs.chefai.core.data.local.room.RecipeEntity
import com.tenmilelabs.chefai.core.data.local.room.SavedMealPlanEntity
import com.tenmilelabs.chefai.core.data.local.room.SyncMetadataEntity
import com.tenmilelabs.chefai.core.data.local.room.TransactionRunner
import com.tenmilelabs.chefai.core.data.local.room.dao.AllergenDao
import com.tenmilelabs.chefai.core.data.local.room.dao.BookmarkedRecipeDao
import com.tenmilelabs.chefai.core.data.local.room.dao.IngredientDao
import com.tenmilelabs.chefai.core.data.local.room.dao.LabelDao
import com.tenmilelabs.chefai.core.data.local.room.dao.MealPlanDao
import com.tenmilelabs.chefai.core.data.local.room.dao.RecipeDao
import com.tenmilelabs.chefai.core.data.local.room.dao.RecipeImageStateDao
import com.tenmilelabs.chefai.core.data.local.room.dao.RecipeIngredientDao
import com.tenmilelabs.chefai.core.data.local.room.dao.RecipeLabelCrossRefDao
import com.tenmilelabs.chefai.core.data.local.room.dao.RecipeStepDao
import com.tenmilelabs.chefai.core.data.local.room.dao.RecipeTagCrossRefDao
import com.tenmilelabs.chefai.core.data.local.room.dao.ShoppingListCheckDao
import com.tenmilelabs.chefai.core.data.local.room.dao.SourceClassificationDao
import com.tenmilelabs.chefai.core.data.local.room.dao.SyncMetadataDao
import com.tenmilelabs.chefai.core.data.local.room.dao.TagDao
import com.tenmilelabs.chefai.core.data.local.room.dao.UserDao
import com.tenmilelabs.chefai.core.data.local.util.SyncState
import com.tenmilelabs.chefai.core.data.sync.mapper.toAllergenEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toIngredientEntities
import com.tenmilelabs.chefai.core.data.sync.mapper.toIngredientEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toLabelCrossRefs
import com.tenmilelabs.chefai.core.data.sync.mapper.toLabelEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toMealPlanDayEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toMealPlanEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toRecipeEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toSourceClassificationEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toStepEntities
import com.tenmilelabs.chefai.core.data.sync.mapper.toSyncDto
import com.tenmilelabs.chefai.core.data.sync.mapper.toTagCrossRefs
import com.tenmilelabs.chefai.core.data.sync.mapper.toTagEntity
import com.tenmilelabs.chefai.core.data.sync.mapper.toUserEntity
import com.tenmilelabs.chefai.core.data.sync.network.SyncNetworkDataSource
import com.tenmilelabs.chefai.core.data.sync.network.dto.GenerateMealPlanStatelessResponseDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncBookmarkPushDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncCreatorDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncGroceryListItem
import com.tenmilelabs.chefai.core.data.sync.network.dto.CookEventErrorDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncCookEventDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncMealPlanDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncReferenceDataDto
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncPushRequest
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncPushResponse
import com.tenmilelabs.chefai.core.data.sync.network.dto.SyncRecipeDto
import com.tenmilelabs.chefai.core.di.IoDispatcher
import com.tenmilelabs.chefai.auth.domain.SessionManager
import com.tenmilelabs.chefai.recipes.data.network.RecipeDetailNetworkDataSource
import com.tenmilelabs.chefai.recipes.data.network.RecipeDetailNetworkResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class SyncResult(
    val pushResult: PushResult,
    val pullResult: PullResult,
    /**
     * Rows were edited (or became dirty) while this sync ran, so this run did not send them. The
     * caller should queue another sync; rows this run pushed and the server left `PENDING`
     * (a retryable error) do not count, or a lasting server fault would loop.
     */
    val hasUnsentChanges: Boolean = false,
)

data class PushResult(
    val accepted: Int,
    val conflicts: Int,
    val errors: Int
)

data class PullResult(
    val upserted: Int,
    val deleted: Int,
    val pages: Int
)

/** Outcome of [SyncOrchestrator.fetchAndPersistRecipe] — see ChefAI#186. */
enum class RecipeFetchOutcome { PERSISTED, NOT_AVAILABLE, NETWORK_ERROR }

@Singleton
class SyncOrchestrator @Inject constructor(
    private val syncNetworkDataSource: SyncNetworkDataSource,
    private val recipeDetailNetworkDataSource: RecipeDetailNetworkDataSource,
    private val allergenDao: AllergenDao,
    private val sourceClassificationDao: SourceClassificationDao,
    private val ingredientDao: IngredientDao,
    private val tagDao: TagDao,
    private val labelDao: LabelDao,
    private val userDao: UserDao,
    private val recipeDao: RecipeDao,
    private val recipeImageStateDao: RecipeImageStateDao,
    private val recipeStepDao: RecipeStepDao,
    private val recipeIngredientDao: RecipeIngredientDao,
    private val recipeTagCrossRefDao: RecipeTagCrossRefDao,
    private val recipeLabelCrossRefDao: RecipeLabelCrossRefDao,
    private val bookmarkedRecipeDao: BookmarkedRecipeDao,
    private val mealPlanDao: MealPlanDao,
    private val shoppingListCheckDao: ShoppingListCheckDao,
    private val recipeCookEventDao: RecipeCookEventDao,
    private val savedMealPlanDao: SavedMealPlanDao,
    private val savedPlanImageStore: SavedPlanImageStore,
    private val sessionManager: SessionManager,
    private val syncMetadataDao: SyncMetadataDao,
    private val transactionRunner: TransactionRunner,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : SyncExecutor, PendingChangesPusher {
    companion object {
        const val ENTITY_TYPE_RECIPES = "recipes"
        private const val PUSH_BATCH_SIZE = 50
        private const val COOK_EVENT_ID_TAKEN = "EVENT_ID_TAKEN"
        private const val SAVED_PLAN_ID_TAKEN = "SAVED_PLAN_ID_TAKEN"
        private const val BOOKMARK_RECIPE_NOT_FOUND = "RECIPE_NOT_FOUND"
        private const val GROCERY_MEAL_PLAN_NOT_ACCESSIBLE = "MEAL_PLAN_NOT_ACCESSIBLE"

        /** The server's limit on a new ingredient's name (`RecipeContentLimits` in the backend). */
        internal const val MAX_INGREDIENT_NAME_LENGTH = 200

        /**
         * [raw] trimmed, or null when the server would refuse it as a new ingredient's name: blank,
         * over [MAX_INGREDIENT_NAME_LENGTH], or holding a control character. A refused name fails
         * the whole recipe, so such a ref is left out of the push instead.
         */
        internal fun pushableIngredientName(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_INGREDIENT_NAME_LENGTH) return null
            if (trimmed.any { it.isISOControl() }) return null
            return trimmed
        }

        /**
         * Push error reasons for recipes, bookmarks, meal plans and grocery checks that a later
         * resend can clear, so the row stays `PENDING`. Every other reason, including one this
         * client does not know yet, parks the row as `CANCELLED` (skipped by `getAllDirty`) until
         * the next local edit marks it `PENDING` again. Cook events and saved plans have their own
         * handlers below.
         */
        private val RETRYABLE_PUSH_ERRORS: Set<String> = setOf("MEAL_PLAN_RECIPE_NOT_ACCESSIBLE", "INTERNAL_ERROR")

        private fun parseUuidOrNull(value: String): UUID? = runCatching { UUID.fromString(value) }.getOrNull()
    }

    /**
     * One push or pull at a time. WorkManager can run two SyncWorkers at once (the periodic work
     * has its own unique name, and REPLACE cancels a running worker that may still be mid-write),
     * and two runs both pulling from the same checkpoint download everything twice and race on the
     * same rows (QA F6). A run that waits here pulls from wherever the first one left the checkpoint.
     */
    private val runLock = Mutex()

    override suspend fun sync(): SyncResult = withContext(ioDispatcher) { runLock.withLock { syncLocked() } }

    private suspend fun syncLocked(): SyncResult {
        val dirtyBefore = dirtyVersions()
        val pushResult = push()
        val pullResult = pull()
        // A dirty version this run never saw: an edit made mid-sync, or a row the push re-keyed
        // after an *_ID_TAKEN error.
        val hasUnsentChanges = !dirtyBefore.containsAll(dirtyVersions())
        return SyncResult(pushResult, pullResult, hasUnsentChanges)
    }

    /** Every dirty row this device would push, keyed by table, id and `updatedAt`. */
    private suspend fun dirtyVersions(): Set<Triple<String, Any, Long>> = buildSet {
        dirtyRecipesForCurrentUser().forEach { add(Triple("recipe", it.uuid, it.updatedAt)) }
        dirtyBookmarksForCurrentUser().forEach { add(Triple("bookmark", it.userId to it.recipeId, it.updatedAt)) }
        mealPlanDao.getAllDirty().forEach { add(Triple("mealPlan", it.uuid, it.updatedAt)) }
        shoppingListCheckDao.getAllDirty().forEach { add(Triple("grocery", it.mealPlanId to it.itemKey, it.updatedAt)) }
        recipeCookEventDao.getAllDirty().forEach { add(Triple("cookEvent", it.uuid, it.updatedAt)) }
        dirtySavedPlansForCurrentUser().forEach { add(Triple("savedPlan", it.uuid, it.updatedAt)) }
    }

    override suspend fun pushPendingChanges(): PushResult = withContext(ioDispatcher) { runLock.withLock { push() } }

    override suspend fun countPendingChanges(): Int = withContext(ioDispatcher) {
        dirtyRecipesForCurrentUser().size +
            dirtyBookmarksForCurrentUser().size +
            mealPlanDao.getAllDirty().size +
            shoppingListCheckDao.getAllDirty().size +
            recipeCookEventDao.getAllDirty().size +
            dirtySavedPlansForCurrentUser().size
    }

    /**
     * Only the current user's own recipes are pushed. Room can hold another account's PENDING rows
     * (left by a sign-out, or carried in by a backup restore), and pushing them would send that
     * account's data under this one's token. Meal plans can't be filtered the same way — household
     * members push plans they don't own — so the backend enforces those.
     */
    private suspend fun dirtyRecipesForCurrentUser(): List<RecipeEntity> =
        ownedByCurrentUser("recipe", recipeDao.getAllDirty()) { it.creatorId }

    /** Saved plans are never shared (ADR-018), so the same rule as recipes applies. */
    private suspend fun dirtySavedPlansForCurrentUser(): List<SavedMealPlanEntity> =
        ownedByCurrentUser("saved plan", savedMealPlanDao.getAllDirty()) { it.userId }

    private fun <T> ownedByCurrentUser(kind: String, rows: List<T>, ownerOf: (T) -> UUID): List<T> {
        val currentUserId = sessionManager.getCurrentUserId() ?: return emptyList()
        val (owned, foreign) = rows.partition { ownerOf(it) == currentUserId }
        if (foreign.isNotEmpty()) {
            Timber.w("Push: skipping ${foreign.size} $kind row(s) owned by another account")
        }
        return owned
    }

    /**
     * Only bookmarks that belong to the current authenticated user are pushed. Bookmarks with stale
     * local UUIDs would be rejected by the backend (USER_MISMATCH).
     */
    private suspend fun dirtyBookmarksForCurrentUser(): List<BookmarkedRecipeEntity> {
        val allDirtyBookmarks = bookmarkedRecipeDao.getAllDirty()
        val authenticatedUserId = sessionManager.getCurrentUserId()
        return if (authenticatedUserId != null) {
            val (valid, stale) = allDirtyBookmarks.partition { it.userId == authenticatedUserId }
            if (stale.isNotEmpty()) {
                Timber.w("Push: Skipping ${stale.size} bookmark(s) with non-matching userId (expected $authenticatedUserId)")
            }
            valid
        } else {
            Timber.w("Push: No authenticated userId available, skipping all bookmark pushes")
            emptyList()
        }
    }

    private suspend fun push(): PushResult {
        val dirtyRecipes = dirtyRecipesForCurrentUser()
        val dirtyBookmarks = dirtyBookmarksForCurrentUser()

        val dirtyMealPlans = mealPlanDao.getAllDirty()
        val syncMealPlans = dirtyMealPlans.map { plan ->
            val days = mealPlanDao.getDaysForMealPlan(plan.uuid)
            plan.toSyncDto(days)
        }

        val dirtyGroceryItems = shoppingListCheckDao.getAllDirty()
        val syncGroceryItems = dirtyGroceryItems.map { it.toSyncDto() }

        val dirtyCookEvents = recipeCookEventDao.getAllDirty()
        val syncCookEvents = dirtyCookEvents.map { it.toSyncDto() }

        val dirtySavedPlans = dirtySavedPlansForCurrentUser()
        val syncSavedPlans = dirtySavedPlans.map { it.toSyncDto() }

        if (dirtyRecipes.isEmpty() && dirtyBookmarks.isEmpty() && dirtyMealPlans.isEmpty() &&
            dirtyGroceryItems.isEmpty() && dirtyCookEvents.isEmpty() && dirtySavedPlans.isEmpty()
        ) {
            Timber.d("Push: Nothing dirty to push")
            return PushResult(0, 0, 0)
        }

        Timber.d("Push: Found ${dirtyRecipes.size} dirty recipes, ${dirtyBookmarks.size} dirty bookmarks, ${dirtyMealPlans.size} dirty meal plans, ${dirtyGroceryItems.size} dirty grocery items, ${dirtyCookEvents.size} dirty cook events, ${dirtySavedPlans.size} dirty saved plans")

        val syncRecipes = dirtyRecipes.map { recipe -> buildSyncRecipeDto(recipe) }
        val syncBookmarks = dirtyBookmarks.map { it.toSyncPushDto() }

        // The local `updatedAt` each row had when it was read for this push. Accepting a row only
        // marks it SYNCED if it still has this value — see RecipeDao.updateSyncState.
        val pushedVersions = PushedVersions(
            recipes = dirtyRecipes.associate { it.uuid to it.updatedAt },
            bookmarks = dirtyBookmarks.associate { (it.userId to it.recipeId) to it.updatedAt },
            mealPlans = dirtyMealPlans.associate { it.uuid to it.updatedAt },
            groceryItems = dirtyGroceryItems.associate { (it.mealPlanId to it.itemKey) to it.updatedAt },
            cookEvents = dirtyCookEvents.associate { it.uuid to it.updatedAt },
            savedPlans = dirtySavedPlans.associate { it.uuid to it.updatedAt },
        )

        var totalAccepted = 0
        var totalConflicts = 0
        var totalErrors = 0

        // Batch recipes; bookmarks/meal plans/grocery items ride along in every batch (or a final
        // batch when there are no recipes to chunk)
        val recipeBatches = syncRecipes.chunked(PUSH_BATCH_SIZE).ifEmpty { listOf(emptyList()) }
        recipeBatches.forEachIndexed { index, recipeBatch ->
            // Only include bookmarks, meal plans, and grocery items in the last batch to avoid
            // duplicate processing
            val bookmarkBatch = if (index == recipeBatches.lastIndex) syncBookmarks else emptyList()
            val mealPlanBatch = if (index == recipeBatches.lastIndex) syncMealPlans else emptyList()
            val groceryBatch = if (index == recipeBatches.lastIndex) syncGroceryItems else emptyList()
            val cookEventBatch = if (index == recipeBatches.lastIndex) syncCookEvents else emptyList()
            val savedPlanBatch = if (index == recipeBatches.lastIndex) syncSavedPlans else emptyList()
            Timber.d("Push: Sending batch of ${recipeBatch.size} recipes, ${bookmarkBatch.size} bookmarks, ${mealPlanBatch.size} meal plans, ${groceryBatch.size} grocery items, ${cookEventBatch.size} cook events, ${savedPlanBatch.size} saved plans")
            // TODO decouple synchronization of unrelated entities such a recipes and meal plans.
            val response = syncNetworkDataSource.pushRecipes(
                SyncPushRequest(recipeBatch, bookmarkBatch, mealPlanBatch, groceryBatch, cookEventBatch, savedPlanBatch)
            )
            processPushResponse(response, recipeBatch, pushedVersions)
            totalAccepted += response.accepted.size
            totalConflicts += response.conflicts.size
            totalErrors += response.errors.size
        }

        Timber.d("Push: completed — accepted=$totalAccepted, conflicts=$totalConflicts, errors=$totalErrors")
        return PushResult(totalAccepted, totalConflicts, totalErrors)
    }

    private fun BookmarkedRecipeEntity.toSyncPushDto() = SyncBookmarkPushDto(
        userId = userId.toString(),
        recipeId = recipeId.toString(),
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        starred = isStarred,
        goTo = isGoTo,
    )

    private suspend fun buildSyncRecipeDto(recipe: RecipeEntity): SyncRecipeDto {
        val steps = recipeStepDao.getStepsForRecipe(recipe.uuid)
        val allIngredients = recipeIngredientDao.getIngredientsForRecipe(recipe.uuid)
        val tags = recipeTagCrossRefDao.getTagsForRecipe(recipe.uuid)
        val labels = recipeLabelCrossRefDao.getLabelsForRecipe(recipe.uuid)

        // A ref whose ingredient the server already knows (SYNCED) goes as an id. One this device
        // created (PENDING: hand-typed or imported) goes with its name, and the server creates it
        // as the user's own ingredient (ADR-020). A ref with no local row, or a name the server
        // would reject, is still left out: sending it would fail the whole recipe.
        val ingredientDtos = if (allIngredients.isEmpty()) {
            emptyList()
        } else {
            val rows = ingredientDao.getByIds(allIngredients.map { it.ingredientId }).associateBy { it.uuid }
            val dtos = allIngredients.mapNotNull { ref ->
                val row = rows[ref.ingredientId] ?: return@mapNotNull null
                if (row.syncState == SyncState.SYNCED) {
                    ref.toSyncDto()
                } else {
                    pushableIngredientName(row.displayName)?.let { name -> ref.toSyncDto(displayName = name) }
                }
            }
            if (dtos.size < allIngredients.size) {
                Timber.w(
                    "buildSyncRecipeDto: recipe %s has %d ingredient ref(s) the server can't take, skipping",
                    recipe.uuid,
                    allIngredients.size - dtos.size
                )
            }
            dtos
        }

        return recipe.toSyncDto(steps, emptyList(), tags, labels).copy(ingredients = ingredientDtos)
    }

    private class PushedVersions(
        val recipes: Map<UUID, Long>,
        val bookmarks: Map<Pair<UUID, UUID>, Long>,
        val mealPlans: Map<UUID, Long>,
        val groceryItems: Map<Pair<UUID, String>, Long>,
        val cookEvents: Map<UUID, Long>,
        val savedPlans: Map<UUID, Long>,
    )

    private suspend fun processPushResponse(
        response: SyncPushResponse,
        pushedRecipes: List<SyncRecipeDto>,
        pushedVersions: PushedVersions,
    ) {
        // Unlike steps/tags/labels, ingredient refs can be filtered before push (buildSyncRecipeDto
        // leaves out a ref with no local row or an unusable name) — so "recipe X was accepted"
        // doesn't mean every local ingredient ref for X was actually sent. Blanket-marking every
        // local row SYNCED used to lie about the ones filtered out, which made the following pull's
        // upsertRecipeAggregate treat them as safe to delete — permanently losing ingredients the
        // server was never told about. Marking only the ones actually included keeps the rest
        // PENDING so upsertRecipeAggregate can tell the two cases apart and preserve them.
        val pushedIngredientIdsByRecipe = pushedRecipes.associate { dto ->
            dto.uuid to dto.ingredients.map { UUID.fromString(it.ingredientId) }
        }
        // Ingredients sent with a name: an accepted recipe means the server now has them (ADR-020).
        val namedIngredientIdsByRecipe = pushedRecipes.associate { dto ->
            dto.uuid to dto.ingredients.filter { it.displayName != null }.map { UUID.fromString(it.ingredientId) }
        }

        // Process accepted recipes
        for (accepted in response.accepted) {
            val uuid = UUID.fromString(accepted.uuid)
            transactionRunner {
                // Even when the recipe changed mid-push, the server created these rows, so later
                // pushes can send them by id.
                val namedIngredientIds = namedIngredientIdsByRecipe[accepted.uuid].orEmpty()
                if (namedIngredientIds.isNotEmpty()) ingredientDao.markSyncedIfPending(namedIngredientIds)
                val marked = recipeDao.updateSyncState(
                    uuid, SyncState.SYNCED, accepted.serverUpdatedAt,
                    expectedUpdatedAt = pushedVersions.recipes[uuid],
                )
                if (marked == 0) {
                    // Edited (or deleted) while the push was in flight: leave the whole aggregate
                    // PENDING so the next push carries the newer version.
                    Timber.d("Push: recipe $uuid changed during push, leaving it PENDING")
                } else {
                    recipeStepDao.updateSyncStateForRecipe(uuid, SyncState.SYNCED, accepted.serverUpdatedAt)
                    val pushedIngredientIds = pushedIngredientIdsByRecipe[accepted.uuid].orEmpty()
                    if (pushedIngredientIds.isNotEmpty()) {
                        recipeIngredientDao.updateSyncStateForRecipeIngredients(
                            uuid, pushedIngredientIds, SyncState.SYNCED, accepted.serverUpdatedAt
                        )
                    }
                    recipeTagCrossRefDao.updateSyncStateForRecipe(uuid, SyncState.SYNCED, accepted.serverUpdatedAt)
                    recipeLabelCrossRefDao.updateSyncStateForRecipe(uuid, SyncState.SYNCED, accepted.serverUpdatedAt)
                }
            }
        }

        // Process conflicts: server wins, replace local
        for (conflict in response.conflicts) {
            Timber.d("Push conflict for ${conflict.uuid}: ${conflict.reason}")
            transactionRunner {
                upsertRecipeAggregate(conflict.serverVersion)
            }
        }

        // Process errors: retryable ones stay PENDING, the rest are parked so they stop resending
        for (error in response.errors) {
            Timber.w("Push error for ${error.uuid}: ${error.reason} - ${error.message}")
            if (error.reason in RETRYABLE_PUSH_ERRORS) continue
            val uuid = parseUuidOrNull(error.uuid) ?: continue
            val pushedAt = pushedVersions.recipes[uuid] ?: continue
            // Same version guard as an accept: an edit made mid-push stays PENDING.
            recipeDao.updateSyncState(uuid, SyncState.CANCELLED, pushedAt, expectedUpdatedAt = pushedAt)
        }

        // Process accepted bookmarks
        for (accepted in response.bookmarkedRecipes) {
            val userId = UUID.fromString(accepted.userId)
            val recipeId = UUID.fromString(accepted.recipeId)
            bookmarkedRecipeDao.updateSyncState(
                userId, recipeId, SyncState.SYNCED, accepted.serverUpdatedAt,
                expectedUpdatedAt = pushedVersions.bookmarks[userId to recipeId],
            )
        }

        for (error in response.bookmarkErrors) {
            Timber.w("Bookmark push error for recipeId=${error.recipeId}: ${error.reason} - ${error.message}")
            if (error.reason in RETRYABLE_PUSH_ERRORS) continue
            val recipeId = parseUuidOrNull(error.recipeId) ?: continue
            // A bookmark on a recipe this device has not got onto the server yet is refused as
            // RECIPE_NOT_FOUND; it can succeed once the recipe does, so it is not parked.
            if (error.reason == BOOKMARK_RECIPE_NOT_FOUND && recipeDao.getRecipeById(recipeId)?.syncState == SyncState.PENDING) continue
            val (key, pushedAt) = pushedVersions.bookmarks.entries.firstOrNull { it.key.second == recipeId } ?: continue
            bookmarkedRecipeDao.updateSyncState(key.first, recipeId, SyncState.CANCELLED, pushedAt, expectedUpdatedAt = pushedAt)
        }

        // Process accepted meal plans
        for (accepted in response.mealPlans.accepted) {
            val uuid = UUID.fromString(accepted.uuid)
            mealPlanDao.updateSyncState(
                uuid, SyncState.SYNCED, accepted.serverUpdatedAt,
                expectedUpdatedAt = pushedVersions.mealPlans[uuid],
            )
        }

        // Meal plan conflicts: server wins. A backend that sends the winning copy has it applied
        // now; one that sends only ids leaves the row for the next pull.
        if (response.mealPlans.conflicts.isNotEmpty()) {
            Timber.w("MealPlan push conflicts: ${response.mealPlans.conflicts}")
        }
        if (response.mealPlans.conflictVersions.isNotEmpty()) {
            resolveMissingMealPlanRecipes(response.mealPlans.conflictVersions, idsArrivingThisPage = emptySet())
            for (dto in response.mealPlans.conflictVersions) {
                val uuid = UUID.fromString(dto.uuid)
                if (editedDuringPush(mealPlanDao.getMealPlanById(uuid)?.updatedAt, pushedVersions.mealPlans[uuid])) continue
                transactionRunner { applyPulledMealPlan(dto, serverDecided = true) }
            }
        }

        for (error in response.mealPlans.errors) {
            Timber.w("MealPlan push error for ${error.uuid}: ${error.reason} - ${error.message}")
            if (error.reason in RETRYABLE_PUSH_ERRORS) continue
            val uuid = parseUuidOrNull(error.uuid) ?: continue
            val pushedAt = pushedVersions.mealPlans[uuid] ?: continue
            mealPlanDao.updateSyncState(uuid, SyncState.CANCELLED, pushedAt, expectedUpdatedAt = pushedAt)
        }

        // Process accepted grocery items
        for (accepted in response.groceryListItems.accepted) {
            val mealPlanId = UUID.fromString(accepted.mealPlanId)
            shoppingListCheckDao.updateSyncState(
                mealPlanId,
                accepted.itemKey,
                SyncState.SYNCED,
                accepted.serverUpdatedAt,
                expectedUpdatedAt = pushedVersions.groceryItems[mealPlanId to accepted.itemKey],
            )
        }

        // Grocery item conflicts: server wins, applied now when the winning copy is sent (as for
        // meal plans above)
        if (response.groceryListItems.conflicts.isNotEmpty()) {
            Timber.w("GroceryItem push conflicts: ${response.groceryListItems.conflicts}")
        }
        for (dto in response.groceryListItems.conflictVersions) {
            val mealPlanId = UUID.fromString(dto.mealPlanId)
            val local = shoppingListCheckDao.getCheck(mealPlanId, dto.itemKey)
            if (editedDuringPush(local?.updatedAt, pushedVersions.groceryItems[mealPlanId to dto.itemKey])) continue
            applyPulledGroceryListItem(dto, serverDecided = true)
        }

        for (error in response.groceryListItems.errors) {
            Timber.w("GroceryItem push error for ${error.mealPlanId}/${error.itemKey}: ${error.reason} - ${error.message}")
            if (error.reason in RETRYABLE_PUSH_ERRORS) continue
            val mealPlanId = parseUuidOrNull(error.mealPlanId) ?: continue
            // A check on a plan the server has not accepted yet (the plan itself hit a retryable
            // error above) is refused as MEAL_PLAN_NOT_ACCESSIBLE; it can succeed once the plan does.
            if (error.reason == GROCERY_MEAL_PLAN_NOT_ACCESSIBLE && mealPlanDao.getMealPlanById(mealPlanId)?.syncState == SyncState.PENDING) continue
            val pushedAt = pushedVersions.groceryItems[mealPlanId to error.itemKey] ?: continue
            shoppingListCheckDao.updateSyncState(mealPlanId, error.itemKey, SyncState.CANCELLED, pushedAt, expectedUpdatedAt = pushedAt)
        }

        // Cook events: no conflicts list — a tombstone is final server-side and a re-mark mints a
        // new id, so there is nothing to merge (ADR-017).
        for (accepted in response.cookEvents.accepted) {
            val uuid = UUID.fromString(accepted.id)
            recipeCookEventDao.updateSyncState(
                uuid, SyncState.SYNCED, accepted.serverUpdatedAt,
                expectedUpdatedAt = pushedVersions.cookEvents[uuid],
            )
        }

        for (error in response.cookEvents.errors) {
            handleCookEventPushError(error)
        }

        // Saved plans: version-guarded like meal plans, so an edit made mid-flight stays PENDING.
        for (accepted in response.savedMealPlans.accepted) {
            val uuid = UUID.fromString(accepted.uuid)
            savedMealPlanDao.updateSyncState(
                uuid, SyncState.SYNCED, accepted.serverUpdatedAt,
                expectedUpdatedAt = pushedVersions.savedPlans[uuid],
            )
        }

        // Conflict: the server holds a newer copy. Like meal plans, it is applied now when the
        // response carries it, otherwise the next pull applies it (last-writer-wins on updatedAt).
        if (response.savedMealPlans.conflicts.isNotEmpty()) {
            Timber.w("SavedMealPlan push conflicts: ${response.savedMealPlans.conflicts}")
        }
        for (dto in response.savedMealPlans.conflictVersions) {
            val uuid = UUID.fromString(dto.uuid)
            if (editedDuringPush(savedMealPlanDao.getById(uuid)?.updatedAt, pushedVersions.savedPlans[uuid])) continue
            applyPulledSavedMealPlan(dto, serverDecided = true)
        }

        for (error in response.savedMealPlans.errors) {
            handleSavedPlanPushError(error)
        }
    }

    /**
     * True when a row was edited after it was read for this push. A server decision about the
     * pushed version (a conflict's winning copy) must not overwrite that newer edit; the next push
     * carries it instead.
     */
    private fun editedDuringPush(localUpdatedAt: Long?, pushedUpdatedAt: Long?): Boolean =
        localUpdatedAt != null && pushedUpdatedAt != null && localUpdatedAt != pushedUpdatedAt

    /**
     * A refused saved plan must not stay `PENDING`, or every sync would resend it forever.
     * `SAVED_PLAN_ID_TAKEN` is the one reason a retry can fix: a live row is re-keyed with a fresh
     * id (its local photo is renamed to match) and re-queued, a tombstone is dropped. Anything else
     * (`INVALID_SAVED_PLAN_TITLE`, `INVALID_SAVED_PLAN_DAYS`, `INVALID_SOURCE_MEAL_PLAN`,
     * `INVALID_UUID`, `INVALID_OWNER`, `OWNER_MISMATCH`, or a code this client doesn't know yet) is
     * a failure no resend can change, so the row is parked as `CANCELLED`, which `getAllDirty` skips.
     */
    private suspend fun handleSavedPlanPushError(error: SyncErrorDto) {
        Timber.w("SavedMealPlan push error for ${error.uuid}: ${error.reason} - ${error.message}")
        val uuid = runCatching { UUID.fromString(error.uuid) }.getOrNull() ?: return
        val local = savedMealPlanDao.getById(uuid) ?: return
        if (error.reason == SAVED_PLAN_ID_TAKEN) {
            if (local.deletedAt != null) {
                savedMealPlanDao.delete(uuid)
                savedPlanImageStore.delete(uuid)
            } else {
                val newId = UuidV7Generator.newId()
                val newPath = savedPlanImageStore.move(uuid, newId)
                savedMealPlanDao.reassignId(uuid, newId)
                if (newPath != null) {
                    savedMealPlanDao.getById(newId)?.let { savedMealPlanDao.upsert(it.copy(heroImagePath = newPath)) }
                }
            }
        } else {
            savedMealPlanDao.setSyncState(uuid, SyncState.CANCELLED)
        }
    }

    /**
     * A refused cook event must not stay `PENDING`, or every sync would resend it forever.
     * `EVENT_ID_TAKEN` is the only reason a retry can fix — another user already owns the id, so a
     * live event is re-keyed with a fresh one and re-queued, and a tombstone is dropped (the server
     * never took the live event under that id, so there is nothing to retract). Anything else is a
     * validation failure no resend can change: the row is parked as `CANCELLED`, which `getAllDirty`
     * skips, and still counts toward "cooked before" locally.
     */
    private suspend fun handleCookEventPushError(error: CookEventErrorDto) {
        Timber.w("CookEvent push error for ${error.id}: ${error.reason} - ${error.message}")
        val uuid = runCatching { UUID.fromString(error.id) }.getOrNull() ?: return
        val local = recipeCookEventDao.getById(uuid) ?: return
        if (error.reason == COOK_EVENT_ID_TAKEN) {
            if (local.deletedAt != null) {
                recipeCookEventDao.delete(uuid)
            } else {
                recipeCookEventDao.reassignId(uuid, UuidV7Generator.newId())
            }
        } else {
            recipeCookEventDao.setSyncState(uuid, SyncState.CANCELLED)
        }
    }

    private suspend fun pull(): PullResult {
        var since = syncMetadataDao.getLastSyncedAt(ENTITY_TYPE_RECIPES) ?: 0L
        var pages = 0
        var totalUpserted = 0
        var totalDeleted = 0

        Timber.d("Pull: starting from checkpoint=$since")

        do {
            val response = syncNetworkDataSource.pullRecipes(since = since, limit = 100)
            Timber.d("Pull: received ${response.recipes.size} recipes, ${response.mealPlans.size} meal plans, ${response.groceryListItems.size} grocery items, ${response.cookEvents.size} cook events, ${response.savedMealPlans.size} saved plans, hasMore=${response.hasMore}")

            if (response.mealPlans.isNotEmpty()) {
                val idsArrivingThisPage = response.recipes.mapTo(mutableSetOf()) { it.uuid }
                resolveMissingMealPlanRecipes(response.mealPlans, idsArrivingThisPage)
            }

            transactionRunner {
                // Upsert reference data in FK dependency order before recipes:
                //   creators (leaf) → recipes.creatorId (CASCADE)
                //   allergens (leaf) → ingredients.allergenId (RESTRICT)
                //   source_classifications (leaf) → ingredients.sourcePrimaryId (SET_NULL)
                //   ingredients → recipe_ingredients.ingredientId (RESTRICT)
                //   tags (leaf) → recipe_tags.tagId (RESTRICT)
                //   labels (leaf) → recipe_labels.labelId (RESTRICT)
                userDao.upsertAll(response.creators.map { it.toUserEntity() })
                allergenDao.upsertAll(response.allergens.map { it.toAllergenEntity() })
                sourceClassificationDao.upsertAll(response.sourceClassifications.map { it.toSourceClassificationEntity() })
                ingredientDao.upsertAll(response.ingredients.map { it.toIngredientEntity() })
                tagDao.upsertAll(response.tags.map { it.toTagEntity() })
                labelDao.upsertAll(response.labels.map { it.toLabelEntity() })

                for (syncRecipe in response.recipes) {
                    val result = applyPulledRecipe(syncRecipe)
                    if (result == ApplyResult.DELETED) totalDeleted++ else totalUpserted++
                }

                for (bookmark in response.bookmarkedRecipes) {
                    applyPulledBookmark(bookmark)
                }

                if (response.mealPlans.isNotEmpty()) {
                    // Every plan's real owner rides in the DTO itself (SyncMealPlanDto.ownerId) —
                    // the FK it needs is satisfied by the `creators` union upserted above, not by
                    // resolving the current session's own id, so meal-plan sync no longer depends
                    // on being authenticated the way it used to (see ADR-014 §5.1). Households
                    // require an account server-side, though, so a non-empty response for an
                    // anonymous session would mean that invariant broke upstream — surfaced loudly
                    // rather than silently special-cased here, since the data itself is still safe
                    // to apply either way.
                    if (sessionManager.getCurrentUser() == null) {
                        Timber.e("Pull: received ${response.mealPlans.size} meal plan(s) for an anonymous session — this should be impossible")
                    }
                    for (dto in response.mealPlans) {
                        applyPulledMealPlan(dto)
                    }
                }

                for (item in response.groceryListItems) {
                    applyPulledGroceryListItem(item)
                }

                for (event in response.cookEvents) {
                    applyPulledCookEvent(event)
                }

                if (response.savedMealPlans.isNotEmpty()) {
                    if (sessionManager.getCurrentUser() == null) {
                        Timber.w("Pull: skipping ${response.savedMealPlans.size} saved plan(s) — no authenticated user")
                    } else {
                        for (dto in response.savedMealPlans) {
                            applyPulledSavedMealPlan(dto)
                        }
                    }
                }
            }

            // The server owns the cursor (sync-protocol.md, "Cursor stability guarantee"). Row
            // `updatedAt`s are edit times on other devices' clocks; folding them in used to jump
            // the cursor past recipes still waiting on a later page.
            val newCursor = response.serverTimestamp
            val cursorAdvanced = newCursor > since
            syncMetadataDao.upsert(SyncMetadataEntity(ENTITY_TYPE_RECIPES, newCursor))

            since = newCursor
            pages++

            if (!cursorAdvanced && response.hasMore) {
                // A cursor that can't move forward while the server still claims more data would
                // spin here forever, re-fetching the same page on every iteration. Stop and let
                // the next scheduled sync retry from this checkpoint instead of hanging the
                // caller and hammering the backend indefinitely.
                Timber.w("Pull: cursor stalled at $since after page $pages despite hasMore=true — stopping to avoid an infinite loop")
                break
            }
        } while (response.hasMore)

        Timber.d("Pull: completed — upserted=$totalUpserted, deleted=$totalDeleted, pages=$pages")
        return PullResult(totalUpserted, totalDeleted, pages)
    }

    /**
     * Fetches one recipe by id from `GET /api/v1/recipes/{recipeId}` and persists it, for a
     * search result the device hasn't pulled yet (ChefAI#186) — [pull] can't help here since
     * it's authenticated and delta-scoped, and an anonymous session's [pull] never even runs
     * (see [com.tenmilelabs.chefai.core.data.sync.worker.SyncWorker]).
     *
     * Upserts reference data in the exact same FK order [pull] uses (see the comment in
     * [pull]) before [upsertRecipeAggregate], inside one [transactionRunner] — this is the
     * only transaction in this call path, so nesting isn't a concern even though
     * [upsertRecipeAggregate]'s other two callers each wrap it in their own.
     */
    /**
     * Persists the recipes carried by a stateless meal-plan generation response — see
     * [com.tenmilelabs.chefai.mealplans.data.network.GenerateStatelessResult]. Same FK-order
     * upsert as [fetchAndPersistRecipe], applied to every recipe in the response inside one
     * transaction rather than one recipe at a time.
     */
    suspend fun persistGeneratedRecipes(response: GenerateMealPlanStatelessResponseDto): Unit =
        transactionRunner {
            persistReferenceData(response.creators, response.referenceData)
            response.recipes.forEach { upsertRecipeAggregate(it) }
        }

    suspend fun fetchAndPersistRecipe(recipeId: UUID): RecipeFetchOutcome =
        when (val result = recipeDetailNetworkDataSource.fetchRecipe(recipeId)) {
            is RecipeDetailNetworkResult.Success -> {
                transactionRunner {
                    persistReferenceData(result.response.creators, result.response.referenceData)
                    upsertRecipeAggregate(result.response.recipe)
                }
                RecipeFetchOutcome.PERSISTED
            }
            RecipeDetailNetworkResult.NotFound -> RecipeFetchOutcome.NOT_AVAILABLE
            RecipeDetailNetworkResult.Unauthorized, is RecipeDetailNetworkResult.Error -> {
                Timber.w("fetchAndPersistRecipe: fetch failed for %s: %s", recipeId, result)
                RecipeFetchOutcome.NETWORK_ERROR
            }
        }

    /**
     * Upserts reference data in the FK dependency order [pull] and both callers above rely on:
     * creators (leaf) -> recipes.creatorId (CASCADE); allergens/source classifications (leaf) ->
     * ingredients (RESTRICT/SET_NULL); ingredients -> recipe_ingredients (RESTRICT); tags/labels
     * (leaf) -> their cross-refs (RESTRICT). Must run inside the caller's own [transactionRunner].
     */
    private suspend fun persistReferenceData(
        creators: List<SyncCreatorDto>,
        referenceData: SyncReferenceDataDto,
    ) {
        userDao.upsertAll(creators.map { it.toUserEntity() })
        allergenDao.upsertAll(referenceData.allergens.map { it.toAllergenEntity() })
        sourceClassificationDao.upsertAll(
            referenceData.sourceClassifications.map { it.toSourceClassificationEntity() }
        )
        ingredientDao.upsertAll(referenceData.ingredients.map { it.toIngredientEntity() })
        tagDao.upsertAll(referenceData.tags.map { it.toTagEntity() })
        labelDao.upsertAll(referenceData.labels.map { it.toLabelEntity() })
    }

    private suspend fun applyPulledRecipe(syncRecipe: SyncRecipeDto): ApplyResult {
        val recipeUuid = UUID.fromString(syncRecipe.uuid)
        val localRecipe = recipeDao.getRecipeById(recipeUuid)

        // Handle soft-deleted recipes
        if (syncRecipe.deletedAt != null) {
            if (localRecipe != null) {
                recipeDao.upsertRecipe(
                    localRecipe.copy(
                        deletedAt = syncRecipe.deletedAt,
                        syncState = SyncState.SYNCED,
                        updatedAt = syncRecipe.updatedAt
                    )
                )
            }
            return ApplyResult.DELETED
        }

        when {
            // New recipe from server
            localRecipe == null -> {
                upsertRecipeAggregate(syncRecipe)
            }
            // Previously synced, update with server version
            localRecipe.syncState == SyncState.SYNCED -> {
                upsertRecipeAggregate(syncRecipe)
            }
            // Local has unpushed changes, or a version the server refused (parked): either way only
            // a newer server version replaces it
            localRecipe.syncState == SyncState.PENDING || localRecipe.syncState == SyncState.CANCELLED -> {
                if (syncRecipe.updatedAt > localRecipe.updatedAt) {
                    // Server wins
                    upsertRecipeAggregate(syncRecipe)
                }
                // else: local is newer, skip — push will send it next cycle
            }
        }

        return ApplyResult.UPSERTED
    }

    private suspend fun upsertRecipeAggregate(syncRecipe: SyncRecipeDto) {
        val recipeId = UUID.fromString(syncRecipe.uuid)

        // The DTO never carries the device-local cached-image path, or (until Phase 4) calories/
        // protein per serving, and may omit the language (see SyncMapper.toRecipeEntity) — read back
        // whatever this device already has so this upsert doesn't wipe them.
        val existing = recipeDao.getRecipeById(recipeId)
        recipeDao.upsertRecipe(
            syncRecipe.toRecipeEntity(
                localImagePath = existing?.localImagePath,
                caloriesPerServing = existing?.caloriesPerServing,
                proteinGramsPerServing = existing?.proteinGramsPerServing,
                existingLanguage = existing?.language,
            )
        )

        // A recipe whose image blob changed — most often from null, when another device finally
        // uploaded one — deserves a fresh set of download attempts. Without this, three failures
        // collected while the image was unobtainable would permanently blind this device to the
        // copy that has since appeared.
        if (existing != null && existing.imageBlobId != syncRecipe.imageBlobId) {
            recipeImageStateDao.delete(recipeId)
        }

        recipeStepDao.deleteAllForRecipe(recipeId)
        recipeStepDao.upsertAll(syncRecipe.toStepEntities())

        // Ingredients this device already has that the server has never accepted — saved since the
        // last push, or left out of it (buildSyncRecipeDto), so a PENDING
        // cross-ref here doesn't mean "stale," it means "not yet offered to the server." A pull is
        // otherwise server-authoritative, but for this table specifically the server's list is known
        // incomplete, so these must survive the delete-and-replace below or they're gone for good.
        val localPendingIngredients = recipeIngredientDao.getIngredientsForRecipe(recipeId)
            .filter { it.syncState == SyncState.PENDING }

        recipeIngredientDao.deleteAllForRecipe(recipeId)
        val ingredientEntities = syncRecipe.toIngredientEntities()
        // We prevent upserting recipes that reference ingredients that that don't exist in Room.
        val validEntities = if (ingredientEntities.isEmpty()) {
            emptyList()
        } else {
            val referencedIds = ingredientEntities.map { it.ingredientId }
            val existingIds = ingredientDao.getExistingIds(referencedIds).toSet()
            val valid = ingredientEntities.filter { it.ingredientId in existingIds }
            if (valid.size < ingredientEntities.size) {
                val missing = referencedIds.filterNot { it in existingIds }
                Timber.w("upsertRecipeAggregate: recipe %s references %d unknown ingredientId(s), skipping them: %s", syncRecipe.uuid, missing.size, missing)
            }
            valid
        }
        // Server-confirmed entries win on overlap; distinctBy keeps the first occurrence.
        recipeIngredientDao.upsertAll((validEntities + localPendingIngredients).distinctBy { it.ingredientId })

        recipeTagCrossRefDao.deleteAllForRecipe(recipeId)
        val tagCrossRefs = syncRecipe.toTagCrossRefs()
        if (tagCrossRefs.isNotEmpty()) {
            val referencedTagIds = tagCrossRefs.map { it.tagId }
            val existingTagIds = tagDao.getExistingIds(referencedTagIds).toSet()
            val validTagRefs = tagCrossRefs.filter { it.tagId in existingTagIds }
            if (validTagRefs.size < tagCrossRefs.size) {
                val missing = referencedTagIds.filterNot { it in existingTagIds }
                Timber.w("upsertRecipeAggregate: recipe %s references %d unknown tagId(s), skipping them: %s", syncRecipe.uuid, missing.size, missing)
            }
            recipeTagCrossRefDao.upsertAll(validTagRefs)
        }

        recipeLabelCrossRefDao.deleteAllForRecipe(recipeId)
        val labelCrossRefs = syncRecipe.toLabelCrossRefs()
        if (labelCrossRefs.isNotEmpty()) {
            val referencedLabelIds = labelCrossRefs.map { it.labelId }
            val existingLabelIds = labelDao.getExistingIds(referencedLabelIds).toSet()
            val validLabelRefs = labelCrossRefs.filter { it.labelId in existingLabelIds }
            if (validLabelRefs.size < labelCrossRefs.size) {
                val missing = referencedLabelIds.filterNot { it in existingLabelIds }
                Timber.w("upsertRecipeAggregate: recipe %s references %d unknown labelId(s), skipping them: %s", syncRecipe.uuid, missing.size, missing)
            }
            recipeLabelCrossRefDao.upsertAll(validLabelRefs)
        }
    }

    private suspend fun applyPulledBookmark(dto: com.tenmilelabs.chefai.core.data.sync.network.dto.SyncBookmarkPullDto) {
        val userId = UUID.fromString(dto.userId)
        val recipeId = UUID.fromString(dto.recipeId)
        if (dto.deletedAt != null) {
            bookmarkedRecipeDao.softDelete(userId, recipeId, dto.deletedAt)
        } else {
            // bookmarked_recipes.recipeId is a foreign key into recipes.uuid. A bookmark can
            // reference a recipe this device hasn't (or no longer has) locally — a pull for a
            // recipe from another user, or an out-of-order/partial sync — and upserting it
            // unconditionally throws SQLiteConstraintException, aborting the whole pull
            // transaction inside a single bad row. Skip it instead, mirroring how tag/label
            // cross-refs are validated against their local catalog above.
            if (recipeDao.getRecipeById(recipeId) == null) {
                Timber.w("applyPulledBookmark: bookmark references unknown recipe %s, skipping", recipeId)
                return
            }
            // A backend that doesn't store star/go-to yet omits them; read back this device's
            // marks so a pull doesn't wipe them (the same fallback recipes use for `language`).
            val existing = bookmarkedRecipeDao.get(userId, recipeId)
            bookmarkedRecipeDao.upsert(
                BookmarkedRecipeEntity(
                    userId = userId,
                    recipeId = recipeId,
                    updatedAt = dto.updatedAt,
                    deletedAt = null,
                    syncState = SyncState.SYNCED,
                    isStarred = dto.starred ?: existing?.isStarred ?: false,
                    isGoTo = dto.goTo ?: existing?.isGoTo ?: false,
                )
            )
        }
    }

    /**
     * Fetches any recipe a pulled meal plan's days reference but this device hasn't synced —
     * e.g. a public recipe the server's generator picked for `INCLUDE_PUBLIC` that was never
     * part of this user's own delta feed (`response.recipes` is scoped to recipes relevant to
     * the user, not every recipe a meal plan might reference). Runs before [pull]'s own
     * transaction opens, same as that page's network call, so [dropUnknownRecipes] finds the
     * recipe on disk instead of permanently nulling the day's reference to it.
     *
     * @param idsArrivingThisPage this page's own `response.recipes` ids, skipped here since
     *   they're about to be upserted by the ordinary recipe loop a moment later in the same
     *   transaction — fetching them individually first would just be a redundant network call.
     */
    private suspend fun resolveMissingMealPlanRecipes(
        mealPlans: List<SyncMealPlanDto>,
        idsArrivingThisPage: Set<String>,
    ) {
        val referencedIds = mealPlans
            .flatMap { it.days }
            .flatMap { listOfNotNull(it.dinnerRecipeId, it.lunchRecipeId) }
            .distinct()
            .filterNot { it in idsArrivingThisPage }
            .map(UUID::fromString)

        for (recipeId in referencedIds) {
            if (recipeDao.getRecipeById(recipeId) == null) {
                fetchAndPersistRecipe(recipeId)
            }
        }
    }

    /**
     * @param serverDecided true for a push conflict's winning copy: the server already compared
     *   versions, so the local last-writer-wins check is skipped.
     */
    private suspend fun applyPulledMealPlan(dto: SyncMealPlanDto, serverDecided: Boolean = false) {
        val planUuid = UUID.fromString(dto.uuid)
        val localPlan = mealPlanDao.getMealPlanById(planUuid)

        // If local has unpushed changes and is newer, skip — push will send it next cycle
        if (!serverDecided && localPlan != null && localPlan.syncState == SyncState.PENDING && dto.updatedAt <= localPlan.updatedAt) {
            return
        }

        // A backend that does not store startDate yet echoes the plan back without it; keep the
        // local one rather than letting the pull snap the plan back to its createdAt date.
        // A newer pull over a still-PENDING plan (edited while this sync was running): slots edited
        // here after the pulled copy's stamp are kept, and the plan stays PENDING so they push next
        // — the same per-slot rule the server applies (ADR-014, December 2026 amendment).
        val keepLocalSlots = !serverDecided && localPlan?.syncState == SyncState.PENDING
        val currentDays = mealPlanDao.getDaysForMealPlan(planUuid)
        val localById = if (keepLocalSlots) currentDays.associateBy { it.uuid } else emptyMap()
        var keptLocalSlot = false

        val entity = dto.toMealPlanEntity().let { pulled ->
            if (pulled.startEpochDay == null) pulled.copy(startEpochDay = localPlan?.startEpochDay) else pulled
        }

        // "Cooked" is local-only state the sync payload knows nothing about, so capture it before
        // the replace below and carry it forward. Keyed by dayIndex rather than day uuid: the
        // server re-issues day rows with its own ids when it regenerates a plan, but the position
        // in the week is what the user marked cooked.
        val previousDays = currentDays.associateBy { it.dayIndex }

        val pulledDays = dto.days.map { dayDto ->
            val pulled = dropUnknownRecipes(dayDto.toMealPlanDayEntity(planUuid, planUpdatedAt = dto.updatedAt))
                .carryForwardCookedMarks(previousDays)
            val local = localById[pulled.uuid] ?: return@map pulled
            var merged = pulled
            if (local.lunchUpdatedAt > pulled.lunchUpdatedAt) {
                merged = merged.copy(lunchRecipeId = local.lunchRecipeId, lunchUpdatedAt = local.lunchUpdatedAt, lunchCookedAt = local.lunchCookedAt)
                keptLocalSlot = true
            }
            if (local.dinnerUpdatedAt > pulled.dinnerUpdatedAt) {
                merged = merged.copy(dinnerRecipeId = local.dinnerRecipeId, dinnerUpdatedAt = local.dinnerUpdatedAt, dinnerCookedAt = local.dinnerCookedAt)
                keptLocalSlot = true
            }
            merged
        }

        mealPlanDao.upsertMealPlan(if (keptLocalSlot) entity.copy(syncState = SyncState.PENDING) else entity)
        // Always replace days — server is authoritative (especially after generation)
        mealPlanDao.deleteDaysForMealPlan(planUuid)
        if (pulledDays.isNotEmpty()) mealPlanDao.upsertDays(pulledDays)
    }

    /**
     * Applies one pulled saved plan, last-writer-wins on `updatedAt`: a pull older than (or equal
     * to) the local row loses, so an unpushed local edit isn't clobbered. The device-local photo
     * is never in the payload, so an existing row keeps its `heroImagePath`; a pulled tombstone
     * also removes the photo file. Like cook events, no foreign key to recipes, so nothing needs
     * to have arrived first. [serverDecided] skips the last-writer-wins check, as for
     * [applyPulledMealPlan].
     */
    private suspend fun applyPulledSavedMealPlan(dto: SyncSavedMealPlanDto, serverDecided: Boolean = false) {
        val uuid = UUID.fromString(dto.uuid)
        val local = savedMealPlanDao.getById(uuid)
        if (!serverDecided && local != null && dto.updatedAt <= local.updatedAt) return

        if (dto.deletedAt != null) {
            savedPlanImageStore.delete(uuid)
            savedMealPlanDao.upsert(dto.toEntity(heroImagePath = null))
        } else {
            savedMealPlanDao.upsert(dto.toEntity(heroImagePath = local?.heroImagePath))
        }
    }

    /**
     * Applies one pulled cook event idempotently. A tombstone is final server-side, so it wins over
     * any local state for that id; an unknown tombstone is skipped (nothing here to hide). A live
     * event is inserted when new, left alone when already known, and never revives a row this
     * device has already un-marked — the pending local tombstone is about to reach the server.
     * No foreign keys (history outlives plans and recipes), so a pulled event never needs the plan
     * or recipe it names to be on this device.
     */
    private suspend fun applyPulledCookEvent(dto: SyncCookEventDto) {
        val local = recipeCookEventDao.getById(UUID.fromString(dto.id))
        val tombstonedAt = dto.deletedAt
        when {
            tombstonedAt != null ->
                if (local != null) recipeCookEventDao.applyTombstone(local.uuid, tombstonedAt, dto.updatedAt)
            local == null -> recipeCookEventDao.insert(dto.toEntity())
        }
    }

    /**
     * `shopping_list_checks.mealPlanId` is a foreign key into `meal_plans.uuid`. An item for a
     * plan this device hasn't (yet) received — a household member's device that hasn't synced the
     * plan itself, or a pull page ordered before the plan's own — would otherwise throw
     * `SQLiteConstraintException` and abort the whole pull transaction over a single row, same
     * shape as [applyPulledBookmark]'s guard. The same pull cycle usually delivers the plan too
     * (meal plans are applied first, above); if not, the next pull re-delivers this item.
     * [serverDecided] skips the last-writer-wins check, as for [applyPulledMealPlan].
     */
    private suspend fun applyPulledGroceryListItem(dto: SyncGroceryListItem, serverDecided: Boolean = false) {
        val mealPlanId = UUID.fromString(dto.mealPlanId)
        if (mealPlanDao.getMealPlanById(mealPlanId) == null) {
            Timber.w("applyPulledGroceryListItem: unknown mealPlanId %s, skipping", mealPlanId)
            return
        }
        val local = shoppingListCheckDao.getCheck(mealPlanId, dto.itemKey)
        if (!serverDecided && local != null && local.syncState == SyncState.PENDING && local.updatedAt > dto.updatedAt) {
            return // local is newer — same LWW shape as applyPulledRecipe
        }
        shoppingListCheckDao.upsert(dto.toEntity())
    }

    /**
     * Nulls out a day's recipe reference(s) that still don't resolve on this device after
     * [resolveMissingMealPlanRecipes] already tried to fetch them.
     *
     * `meal_plan_days.dinnerRecipeId`/`lunchRecipeId` carry no local FK (see
     * [MealPlanDayEntity]), so a pulled day can reference a recipe this device never receives via
     * the ordinary delta feed — e.g. a server-generated plan whose candidate query picked a public
     * recipe outside what the client's own pull is scoped to deliver. This is only reached when
     * that on-demand fetch came back `NOT_AVAILABLE` (recipe genuinely gone) or `NETWORK_ERROR`;
     * the latter will retry on the next pull. Dropping the reference makes the slot behave like
     * any other unfilled one — [MealPlanBoard] already skips a day/slot with no recipe assigned.
     */
    private suspend fun dropUnknownRecipes(day: MealPlanDayEntity): MealPlanDayEntity {
        val dinner = day.dinnerRecipeId?.takeIf { recipeDao.getRecipeById(it) != null }
        val lunch = day.lunchRecipeId?.takeIf { recipeDao.getRecipeById(it) != null }
        if (dinner == day.dinnerRecipeId && lunch == day.lunchRecipeId) return day

        Timber.w(
            "applyPulledMealPlan: day %s references unknown recipe(s) — dinner=%s lunch=%s, dropping",
            day.uuid,
            day.dinnerRecipeId.takeIf { dinner == null },
            day.lunchRecipeId.takeIf { lunch == null },
        )
        return day.copy(dinnerRecipeId = dinner, lunchRecipeId = lunch)
    }

    private enum class ApplyResult { UPSERTED, DELETED }
}
