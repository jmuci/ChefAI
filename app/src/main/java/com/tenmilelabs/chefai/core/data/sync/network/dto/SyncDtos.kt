package com.tenmilelabs.chefai.core.data.sync.network.dto

import kotlinx.serialization.Serializable

@Serializable
data class SyncPushRequest(
    val recipes: List<SyncRecipeDto>,
    val bookmarkedRecipes: List<SyncBookmarkPushDto> = emptyList(),
    val mealPlans: List<SyncMealPlanDto> = emptyList(),
    val groceryListItems: List<SyncGroceryListItem> = emptyList(),
    val cookEvents: List<SyncCookEventDto> = emptyList(),
    val savedMealPlans: List<SyncSavedMealPlanDto> = emptyList()
)

@Serializable
data class SyncBookmarkPushDto(
    val userId: String,
    val recipeId: String,
    val updatedAt: Long,
    val deletedAt: Long?,
    /** The bookmark's star. Ignored by a backend that doesn't store it yet (it ignores unknown keys). */
    val starred: Boolean = false,
    /** The bookmark's go-to mark; same backend caveat as [starred]. */
    val goTo: Boolean = false,
)

@Serializable
data class SyncRecipeDto(
    val uuid: String,
    val title: String,
    val description: String,
    val imageUrl: String,
    val imageUrlThumbnail: String,
    /**
     * Content hash of the recipe's image on the backend, or `null` if none was ever uploaded.
     *
     * Server-owned. The server ignores whatever a push carries here and echoes its own value, so a
     * client cannot point a recipe at a blob it did not upload, and the field takes no part in
     * last-writer-wins. Defaulted so a server that predates image upload still deserialises.
     */
    val imageBlobId: String? = null,
    val prepTimeMinutes: Int,
    val cookTimeMinutes: Int,
    val servings: Int,
    /**
     * ISO 639-1 code of the recipe's language, or `null` when unknown. Defaulted so a server that
     * predates language tracking still deserialises — see [com.tenmilelabs.chefai.core.data.sync.mapper.toRecipeEntity]
     * for why a `null` here never erases a value this device already has.
     */
    val language: String? = null,
    val creatorId: String,
    val recipeExternalUrl: String?,
    val privacy: String,
    val version: Int = 1,
    val updatedAt: Long,
    val deletedAt: Long?,
    val steps: List<SyncRecipeStepDto>,
    val ingredients: List<SyncRecipeIngredientDto>,
    val tagIds: List<String>,
    val labelIds: List<String>
)

@Serializable
data class SyncRecipeStepDto(
    val uuid: String,
    val orderIndex: Int,
    val instruction: String
)

@Serializable
data class SyncRecipeIngredientDto(
    val ingredientId: String,
    val quantity: Double,
    val unit: String,
    /**
     * Sent only for an ingredient the server has never seen (a local `PENDING` row): the server
     * then creates it as the pusher's own ingredient (ADR-020). Omitted from the JSON when null.
     */
    val displayName: String? = null,
)

@Serializable
data class SyncPushResponse(
    val accepted: List<AcceptedEntityDto>,
    val conflicts: List<ConflictEntityDto>,
    val errors: List<SyncErrorDto>,
    val serverTimestamp: Long,
    val bookmarkedRecipes: List<BookmarkAcceptedDto> = emptyList(),
    val bookmarkErrors: List<BookmarkErrorDto> = emptyList(),
    val mealPlans: MealPlanPushResults = MealPlanPushResults(),
    val groceryListItems: GroceryItemPushResults = GroceryItemPushResults(),
    val cookEvents: CookEventPushResults = CookEventPushResults(),
    val savedMealPlans: SavedMealPlanPushResults = SavedMealPlanPushResults()
)

@Serializable
data class BookmarkAcceptedDto(
    val userId: String,
    val recipeId: String,
    val serverUpdatedAt: Long
)

@Serializable
data class BookmarkErrorDto(
    val recipeId: String,
    val reason: String,
    val message: String
)

@Serializable
data class AcceptedEntityDto(
    val uuid: String,
    val serverUpdatedAt: Long
)

@Serializable
data class ConflictEntityDto(
    val uuid: String,
    val reason: String,
    val serverVersion: SyncRecipeDto
)

@Serializable
data class SyncErrorDto(
    val uuid: String,
    val reason: String,
    val message: String
)

@Serializable
data class SyncIngredientDto(
    val uuid: String,
    val displayName: String,
    val allergenId: String?,
    val sourcePrimaryId: String?,
    val updatedAt: Long,
    val deletedAt: Long?
)

@Serializable
data class SyncAllergenDto(
    val uuid: String,
    val displayName: String,
    val updatedAt: Long,
    val deletedAt: Long?
)

@Serializable
data class SyncSourceClassificationDto(
    val uuid: String,
    val category: String,
    val subcategory: String?,
    val updatedAt: Long,
    val deletedAt: Long?
)

@Serializable
data class SyncTagDto(
    val uuid: String,
    val displayName: String,
    val updatedAt: Long,
    val deletedAt: Long?
)

@Serializable
data class SyncLabelDto(
    val uuid: String,
    val displayName: String,
    val updatedAt: Long,
    val deletedAt: Long?
)

@Serializable
data class SyncCreatorDto(
    val uuid: String,
    val displayName: String,
    val email: String? = null,
    val avatarUrl: String? = null,
    val updatedAt: Long,
    val deletedAt: Long?
)

/**
 * Response body for `GET /api/v1/recipes/{recipeId}` — fetches one recipe aggregate the
 * device hasn't synced yet (ChefAI#186), e.g. a search result tapped before any pull has
 * delivered it. Shares [SyncRecipeDto] and the same reference-data/creator shapes
 * [SyncPullResponse] already carries, so the exact upsert ordering [SyncOrchestrator] uses
 * for a pull page applies here unchanged — see [SyncOrchestrator.fetchAndPersistRecipe].
 */
@Serializable
data class RecipeDetailResponseDto(
    val recipe: SyncRecipeDto,
    val referenceData: SyncReferenceDataDto,
    val creators: List<SyncCreatorDto>
)

@Serializable
data class SyncReferenceDataDto(
    val ingredients: List<SyncIngredientDto> = emptyList(),
    val allergens: List<SyncAllergenDto> = emptyList(),
    val sourceClassifications: List<SyncSourceClassificationDto> = emptyList(),
    val tags: List<SyncTagDto> = emptyList(),
    val labels: List<SyncLabelDto> = emptyList(),
)

@Serializable
data class SyncPullResponse(
    val recipes: List<SyncRecipeDto>,
    val serverTimestamp: Long,
    val hasMore: Boolean,
    val creators: List<SyncCreatorDto> = emptyList(),
    val allergens: List<SyncAllergenDto> = emptyList(),
    val sourceClassifications: List<SyncSourceClassificationDto> = emptyList(),
    val ingredients: List<SyncIngredientDto> = emptyList(),
    val tags: List<SyncTagDto> = emptyList(),
    val labels: List<SyncLabelDto> = emptyList(),
    val bookmarkedRecipes: List<SyncBookmarkPullDto> = emptyList(),
    val mealPlans: List<SyncMealPlanDto> = emptyList(),
    val groceryListItems: List<SyncGroceryListItem> = emptyList(),
    val cookEvents: List<SyncCookEventDto> = emptyList(),
    val savedMealPlans: List<SyncSavedMealPlanDto> = emptyList()
)

@Serializable
data class SyncBookmarkPullDto(
    val userId: String,
    val recipeId: String,
    val updatedAt: Long,
    val deletedAt: Long?,
    /** `null` when the backend doesn't send it (not stored server-side yet) — keep the local value. */
    val starred: Boolean? = null,
    /** `null` when the backend doesn't send it — keep the local value, as for [starred]. */
    val goTo: Boolean? = null,
)

// --- Meal Plan Sync DTOs ---

@Serializable
data class SyncMealPlanDto(
    val uuid: String,
    /**
     * The plan's real owner — never inferred from the caller. A household member who can edit a
     * shared plan is frequently not its owner; the client must not stamp `ownerId = <whoever
     * pulled it>`, or the first shared plan a member pulls silently reassigns ownership on their
     * device. See [com.tenmilelabs.chefai.core.data.sync.mapper.toMealPlanEntity] and ADR-014.
     */
    val ownerId: String,
    /** Null = personal, unchanged pre-households behavior. Non-null = visible to every active
     *  member of that household, not just [ownerId]. */
    val householdId: String? = null,
    val name: String,
    val status: String,
    val preferencesJson: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    val days: List<SyncMealPlanDayDto>,
    /**
     * ISO-8601 calendar date (`2026-10-28`) day 0 lands on — a date, not an instant, so every
     * device reads the same day whatever its zone. Optional: `null` for plans that predate the
     * field and from a backend that does not store it yet; the pull path then keeps the local value.
     */
    val startDate: String? = null,
)

@Serializable
data class SyncMealPlanDayDto(
    val uuid: String,
    val dayIndex: Int,
    val dinnerRecipeId: String?,
    val lunchRecipeId: String?,
    /**
     * When the dinner slot last changed (epoch millis). The server merges days slot by slot on it
     * (ADR-014, December 2026 amendment). Always sent; null on pull means a row from before stamps
     * existed, which counts as the plan's `updatedAt`.
     */
    val dinnerUpdatedAt: Long? = null,
    /** As [dinnerUpdatedAt], for the lunch slot. */
    val lunchUpdatedAt: Long? = null,
)

@Serializable
data class MealPlanPushResults(
    val accepted: List<AcceptedEntityDto> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val errors: List<SyncErrorDto> = emptyList(),
    /**
     * The server's winning copy of each plan in [conflicts], applied at once so the row settles
     * even when its winner is already behind the pull cursor. Empty from a backend that only
     * sends ids; the client then waits for a pull, as before.
     */
    val conflictVersions: List<SyncMealPlanDto> = emptyList()
)

@Serializable
data class GenerateMealPlanResponse(
    val uuid: String,
    val status: String,
    val updatedAt: Long
)

@Serializable
data class GenerateMealPlanStatelessRequest(val preferencesJson: String)

/**
 * Response body for `POST /api/v1/meal-plans/generate` — the anonymous-capable, stateless
 * counterpart to `POST /meal-plans/{id}/generate`. Shaped like [RecipeDetailResponseDto] plus a
 * day list rather than a bare day list alone: an anonymous device has typically never received the
 * assigned recipes, so the server bundles every recipe aggregate the days reference in the same
 * round trip. [creators] sits outside [referenceData] for the same FK-safety reason as
 * [RecipeDetailResponseDto.creators].
 */
@Serializable
data class GenerateMealPlanStatelessResponseDto(
    val days: List<SyncMealPlanDayDto>,
    val recipes: List<SyncRecipeDto>,
    val referenceData: SyncReferenceDataDto,
    val creators: List<SyncCreatorDto>
)

// --- Grocery List Sync DTOs ---

/**
 * An explicit `checked: Boolean`, not a tombstone-on-uncheck: unchecking an item is an ordinary
 * LWW update, not a delete-then-recreate, so a toggle/untoggle cycle never accumulates tombstone
 * rows. [deletedAt] means only "this item left the list entirely" (e.g. removed from the plan) —
 * see ADR-014 §0.3.
 */
@Serializable
data class SyncGroceryListItem(
    val mealPlanId: String,
    val itemKey: String,
    val checked: Boolean,
    /** Whoever last checked/unchecked this item — server-derived on push, never trusted from a
     *  pushed payload; only meaningful on a pulled item. */
    val checkedBy: String? = null,
    /** The user's own name for this line; null = no rename. Display-only, `itemKey` never changes. */
    val displayNameOverride: String? = null,
    /** The user removed this line from the list (not the same as [deletedAt]). */
    val removed: Boolean = false,
    val updatedAt: Long,
    val deletedAt: Long?
)

@Serializable
data class GroceryItemAcceptedDto(
    val mealPlanId: String,
    val itemKey: String,
    val serverUpdatedAt: Long
)

@Serializable
data class GroceryItemIdentifierDto(
    val mealPlanId: String,
    val itemKey: String
)

@Serializable
data class GroceryItemErrorDto(
    val mealPlanId: String,
    val itemKey: String,
    val reason: String,
    val message: String
)

@Serializable
data class GroceryItemPushResults(
    val accepted: List<GroceryItemAcceptedDto> = emptyList(),
    val conflicts: List<GroceryItemIdentifierDto> = emptyList(),
    val errors: List<GroceryItemErrorDto> = emptyList(),
    /** The server's winning copy of each item in [conflicts]; see [MealPlanPushResults.conflictVersions]. */
    val conflictVersions: List<SyncGroceryListItem> = emptyList()
)

// --- Cook History Sync DTOs (ADR-017) ---

/**
 * One time a recipe was cooked, in both directions. On push `updatedAt` is ignored (the server
 * stamps its own); on pull it is the row's server timestamp. A non-null [deletedAt] is a tombstone
 * — the meal was un-marked — and is final for [id].
 */
@Serializable
data class SyncCookEventDto(
    val id: String,
    val recipeId: String,
    val mealPlanId: String,
    val dayIndex: Int,
    val slot: String,
    val cookedAt: Long,
    val updatedAt: Long = 0L,
    val deletedAt: Long? = null
)

@Serializable
data class CookEventAcceptedDto(
    val id: String,
    val serverUpdatedAt: Long
)

/** [reason] is the backend's `CookEventErrors` name, kept a String so a new code can't break parsing. */
@Serializable
data class CookEventErrorDto(
    val id: String,
    val reason: String,
    val message: String
)

@Serializable
data class CookEventPushResults(
    val accepted: List<CookEventAcceptedDto> = emptyList(),
    val errors: List<CookEventErrorDto> = emptyList()
)

// --- Saved Meal Plan Sync DTOs ---

/** A saved meal plan template, in both directions. `heroImagePath` is device-local and never sent. */
@Serializable
data class SyncSavedMealPlanDto(
    val uuid: String,
    val ownerId: String,
    val title: String,
    val preferencesJson: String,
    val days: List<SyncSavedMealPlanDayDto>,
    val sourceMealPlanId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

@Serializable
data class SyncSavedMealPlanDayDto(
    val dayIndex: Int,
    val lunchRecipeId: String? = null,
    val dinnerRecipeId: String? = null
)

/** Same shape as [MealPlanPushResults]; [SyncErrorDto.reason] stays a String so new codes can't break parsing. */
@Serializable
data class SavedMealPlanPushResults(
    val accepted: List<AcceptedEntityDto> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val errors: List<SyncErrorDto> = emptyList(),
    /** The server's winning copy of each plan in [conflicts]; see [MealPlanPushResults.conflictVersions]. */
    val conflictVersions: List<SyncSavedMealPlanDto> = emptyList()
)
