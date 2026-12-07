package com.tenmilelabs.chefai.core.data.local.room.dao

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.tenmilelabs.chefai.core.data.local.room.AllergenEntity
import com.tenmilelabs.chefai.core.data.local.room.BookmarkedRecipeEntity
import com.tenmilelabs.chefai.core.data.local.room.CustomShoppingItemEntity
import com.tenmilelabs.chefai.core.data.local.room.HouseholdEntity
import com.tenmilelabs.chefai.core.data.local.room.HouseholdInviteEntity
import com.tenmilelabs.chefai.core.data.local.room.HouseholdMemberEntity
import com.tenmilelabs.chefai.core.data.local.room.IngredientEntity
import com.tenmilelabs.chefai.core.data.local.room.LabelEntity
import com.tenmilelabs.chefai.core.data.local.room.MealPlanDayEntity
import com.tenmilelabs.chefai.core.data.local.room.MealPlanEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeCookEventEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeDraftEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeImageStateEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeIngredientEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeLabelCrossRef
import com.tenmilelabs.chefai.core.data.local.room.RecipeStepEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeTagCrossRef
import com.tenmilelabs.chefai.core.data.local.room.SavedMealPlanEntity
import com.tenmilelabs.chefai.core.data.local.room.ShoppingListCheckEntity
import com.tenmilelabs.chefai.core.data.local.room.SourceClassificationEntity
import com.tenmilelabs.chefai.core.data.local.room.SyncMetadataEntity
import com.tenmilelabs.chefai.core.data.local.room.TagEntity
import com.tenmilelabs.chefai.core.data.local.room.UserEntity
import com.tenmilelabs.chefai.core.data.local.room.UuidConverters

@Database(
    entities = [
        AllergenEntity::class,
        BookmarkedRecipeEntity::class,
        CustomShoppingItemEntity::class,
        HouseholdEntity::class,
        HouseholdMemberEntity::class,
        HouseholdInviteEntity::class,
        IngredientEntity::class,
        LabelEntity::class,
        MealPlanEntity::class,
        MealPlanDayEntity::class,
        RecipeCookEventEntity::class,
        RecipeDraftEntity::class,
        RecipeEntity::class,
        RecipeImageStateEntity::class,
        RecipeIngredientEntity::class,
        RecipeLabelCrossRef::class,
        RecipeStepEntity::class,
        RecipeTagCrossRef::class,
        SavedMealPlanEntity::class,
        ShoppingListCheckEntity::class,
        SourceClassificationEntity::class,
        SyncMetadataEntity::class,
        TagEntity::class,
        UserEntity::class
    ],
    version = 21,
    exportSchema = true
)
@TypeConverters(UuidConverters::class)
abstract class ChefAIDataBase : RoomDatabase() {
    abstract fun allergenDao(): AllergenDao
    abstract fun bookmarkedRecipeDao(): BookmarkedRecipeDao
    abstract fun ingredientDao(): IngredientDao
    abstract fun labelDao(): LabelDao
    abstract fun recipeDao(): RecipeDao
    abstract fun recipeCookEventDao(): RecipeCookEventDao
    abstract fun recipeImageStateDao(): RecipeImageStateDao
    abstract fun recipeIngredientDao(): RecipeIngredientDao
    abstract fun recipeStepDao(): RecipeStepDao
    abstract fun sourceClassificationDao(): SourceClassificationDao
    abstract fun tagDao(): TagDao
    abstract fun userDao(): UserDao
    abstract fun recipeTagCrossRefDao(): RecipeTagCrossRefDao
    abstract fun recipeLabelCrossRefDao(): RecipeLabelCrossRefDao
    abstract fun syncMetadataDao(): SyncMetadataDao
    abstract fun recipeDraftDao(): RecipeDraftDao
    abstract fun mealPlanDao(): MealPlanDao
    abstract fun savedMealPlanDao(): SavedMealPlanDao
    abstract fun shoppingListCheckDao(): ShoppingListCheckDao
    abstract fun customShoppingItemDao(): CustomShoppingItemDao
    abstract fun householdDao(): HouseholdDao
}

/**
 * Adds [com.tenmilelabs.chefai.core.data.local.room.RecipeEntity.localImagePath] and
 * [com.tenmilelabs.chefai.core.data.local.room.RecipeDraftEntity.localImagePath] — the on-device
 * path to an image downloaded at import time, for sources whose CDN blocks a plain HTTP client. See
 * ADR-010 Decision 6.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE recipes ADD COLUMN localImagePath TEXT")
        db.execSQL("ALTER TABLE recipe_drafts ADD COLUMN localImagePath TEXT")
    }
}

/**
 * Retires `recipe_drafts.selectedImageUri` and adds
 * [com.tenmilelabs.chefai.core.data.local.room.RecipeImageStateEntity]'s table.
 *
 * `selectedImageUri` held the raw `content://` string from the photo picker, which nothing ever read
 * back — `RecipeDraft.toRecipe()` dropped it on save, and the picker's read grant did not survive
 * process death anyway. A picked photo is now copied into `RecipeImageStore` at pick time and lives
 * in `localImagePath` alongside a scraped one, so the column has no remaining job. See ADR-012.
 *
 * The column is removed by rebuilding the table rather than with `ALTER TABLE … DROP COLUMN`, which
 * needs SQLite 3.35 — only guaranteed from API 34, below this module's `minSdk`.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `recipe_drafts_new` (
                `recipeId` BLOB NOT NULL, `isNewRecipe` INTEGER NOT NULL, `title` TEXT NOT NULL,
                `description` TEXT NOT NULL, `imageUrl` TEXT NOT NULL, `localImagePath` TEXT,
                `prepTimeMinutes` TEXT NOT NULL, `cookTimeMinutes` TEXT NOT NULL,
                `servings` TEXT NOT NULL, `externalUrl` TEXT NOT NULL, `ingredientsJson` TEXT NOT NULL,
                `stepsJson` TEXT NOT NULL, `tagsJson` TEXT NOT NULL, `labelsJson` TEXT NOT NULL,
                `version` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`recipeId`)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO `recipe_drafts_new` (
                `recipeId`, `isNewRecipe`, `title`, `description`, `imageUrl`, `localImagePath`,
                `prepTimeMinutes`, `cookTimeMinutes`, `servings`, `externalUrl`, `ingredientsJson`,
                `stepsJson`, `tagsJson`, `labelsJson`, `version`, `updatedAt`
            )
            SELECT
                `recipeId`, `isNewRecipe`, `title`, `description`, `imageUrl`, `localImagePath`,
                `prepTimeMinutes`, `cookTimeMinutes`, `servings`, `externalUrl`, `ingredientsJson`,
                `stepsJson`, `tagsJson`, `labelsJson`, `version`, `updatedAt`
            FROM `recipe_drafts`
            """.trimIndent()
        )
        db.execSQL("DROP TABLE `recipe_drafts`")
        db.execSQL("ALTER TABLE `recipe_drafts_new` RENAME TO `recipe_drafts`")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `recipe_image_state` (
                `recipeId` BLOB NOT NULL, `attempts` INTEGER NOT NULL, `lastAttemptAt` INTEGER NOT NULL,
                PRIMARY KEY(`recipeId`),
                FOREIGN KEY(`recipeId`) REFERENCES `recipes`(`uuid`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
    }
}

/**
 * Adds the columns Stage 2 of #132 needs to upload a recipe's image to the backend and fetch it back
 * on another device.
 *
 * `recipes.imageBlobId` is the content hash of the uploaded image, and is the one image-related
 * field that *does* travel through sync — it is the pointer a second device needs for bytes it
 * cannot re-derive. It is server-owned; see ADR-012 Decision 7.
 *
 * The three `recipe_image_state` columns track the upload half of the ladder, deliberately separate
 * from the existing download counters so a recipe stuck on one cannot block the other.
 *
 * Plain `ADD COLUMN` throughout — unlike [MIGRATION_2_3] nothing is being removed, so none of the
 * table-rebuild dance is needed.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE recipes ADD COLUMN imageBlobId TEXT")
        db.execSQL("ALTER TABLE recipe_image_state ADD COLUMN uploadAttempts INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE recipe_image_state ADD COLUMN lastUploadAttemptAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE recipe_image_state ADD COLUMN uploadedFileModifiedAt INTEGER")
    }
}

/**
 * Adds [com.tenmilelabs.chefai.core.data.local.room.RecipeDraftEntity.privacy].
 *
 * Existing rows are backfilled to 'PUBLIC' rather than to the new Kotlin default of PRIVATE:
 * before this change `RecipeDraft.toRecipe()` hardcoded PUBLIC, so a draft already in flight was
 * going to save as public, and a migration should preserve that rather than silently change it.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE recipe_drafts ADD COLUMN privacy TEXT NOT NULL DEFAULT 'PUBLIC'")
    }
}

/**
 * Adds the per-slot cooked timestamps on
 * [com.tenmilelabs.chefai.core.data.local.room.MealPlanDayEntity] that back "mark as cooked" on the
 * meal-plan detail screen.
 *
 * Nullable with no default: `null` means "not cooked yet", which is the right state for every row
 * that already exists, so no backfill is needed. Plain `ADD COLUMN` — nothing is being removed, so
 * none of [MIGRATION_2_3]'s table-rebuild dance applies.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE meal_plan_days ADD COLUMN dinnerCookedAt INTEGER")
        db.execSQL("ALTER TABLE meal_plan_days ADD COLUMN lunchCookedAt INTEGER")
    }
}

/**
 * Adds `shopping_list_checks`, which backs ticking items off a meal plan's shopping list.
 *
 * Local-only, so there is no sync bookkeeping on it. `ON DELETE CASCADE` from `meal_plans` means a
 * deleted plan takes its ticks with it — the list has no meaning without the plan.
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `shopping_list_checks` (
                `mealPlanId` BLOB NOT NULL, `itemKey` TEXT NOT NULL, `checkedAt` INTEGER NOT NULL,
                PRIMARY KEY(`mealPlanId`, `itemKey`),
                FOREIGN KEY(`mealPlanId`) REFERENCES `meal_plans`(`uuid`)
                    ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_shopping_list_checks_mealPlanId` " +
                "ON `shopping_list_checks` (`mealPlanId`)"
        )
    }
}

/**
 * Adds calories/protein-per-serving to [com.tenmilelabs.chefai.core.data.local.room.RecipeEntity]
 * and [com.tenmilelabs.chefai.core.data.local.room.RecipeDraftEntity] — lightweight nutrition,
 * scraped from the source or entered by hand, never computed from ingredients.
 *
 * `recipes` columns are nullable with no default: `null` means unknown, which is the right state
 * for every row that already exists. `recipe_drafts` columns follow that table's existing
 * form-input convention (plain `TEXT NOT NULL`, blank means not entered yet), backfilled to `''`
 * like every other required text column would need to be — no user-visible value is invented.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE recipes ADD COLUMN caloriesPerServing INTEGER")
        db.execSQL("ALTER TABLE recipes ADD COLUMN proteinGramsPerServing INTEGER")
        db.execSQL("ALTER TABLE recipe_drafts ADD COLUMN caloriesPerServing TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE recipe_drafts ADD COLUMN proteinGramsPerServing TEXT NOT NULL DEFAULT ''")
    }
}

/**
 * Households (ADR-014): adds the three read-through cache tables
 * ([com.tenmilelabs.chefai.core.data.local.room.HouseholdEntity],
 * [com.tenmilelabs.chefai.core.data.local.room.HouseholdMemberEntity],
 * [com.tenmilelabs.chefai.core.data.local.room.HouseholdInviteEntity]), a nullable
 * `meal_plans.householdId` (null for every existing plan — all personal), and makes
 * `shopping_list_checks` a [com.tenmilelabs.chefai.core.data.local.util.SyncableCrossRef].
 *
 * `shopping_list_checks` existing rows backfill `checked = 1` and `syncState = 'SYNCED'`, not
 * `'PENDING'`: every row that already exists is a tick a real device made before this feature
 * shipped, and pushing it as a brand-new edit the moment sync wiring lands would misrepresent it
 * as something the user just did. `updatedAt` backfills from `checkedAt`, the closest fact the row
 * already carries about "when". See [ShoppingListCheckEntity]'s "Transitional note" doc for why
 * `checked` has no live consumer yet.
 *
 * Amended post-review (still pre-release, no installed base to preserve — see fix commit): the
 * `meal_plans.householdId` index this migration creates was missing from [MealPlanEntity]'s own
 * `@Entity(indices = ...)`, so Room's compiled schema disagreed with what this SQL actually
 * created — [MealPlanEntity] now declares it. The `household_members` index was widened from a
 * plain `Index("householdId")` to a composite covering [HouseholdDao.observeMembers]'s
 * `ORDER BY role, displayName`, since a plain single-column index there was redundant with the
 * table's own composite primary key.
 *
 * Amended again while building A3 against the real (now-shipped) backend contract:
 * `household_invites` drops `householdName`/`inviterDisplayName` (added `expiresAt` instead) — the
 * backend's `GET /households/invites/pending` (what populates this table) never returns names,
 * only `GET /households/invites/preview?token=` does, and a pending invite has no token to preview
 * with. See [com.tenmilelabs.chefai.core.data.local.room.HouseholdInviteEntity]'s doc.
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `households` (
                `uuid` BLOB NOT NULL, `name` TEXT NOT NULL, `ownerId` BLOB NOT NULL,
                `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`uuid`)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `household_members` (
                `householdId` BLOB NOT NULL, `userId` BLOB NOT NULL, `displayName` TEXT NOT NULL,
                `avatarUrl` TEXT NOT NULL, `role` TEXT NOT NULL, `joinedAt` INTEGER NOT NULL,
                PRIMARY KEY(`householdId`, `userId`)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_household_members_householdId_role_displayName` " +
                "ON `household_members` (`householdId`, `role`, `displayName`)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `household_invites` (
                `inviteId` BLOB NOT NULL, `householdId` BLOB NOT NULL, `expiresAt` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`inviteId`)
            )
            """.trimIndent()
        )

        db.execSQL("ALTER TABLE meal_plans ADD COLUMN householdId BLOB")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_meal_plans_householdId` ON `meal_plans` (`householdId`)"
        )

        db.execSQL("ALTER TABLE shopping_list_checks ADD COLUMN checked INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE shopping_list_checks ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE shopping_list_checks ADD COLUMN deletedAt INTEGER")
        db.execSQL("ALTER TABLE shopping_list_checks ADD COLUMN syncState TEXT NOT NULL DEFAULT 'SYNCED'")
        db.execSQL("UPDATE shopping_list_checks SET updatedAt = checkedAt")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_shopping_list_checks_syncState_updatedAt` " +
                "ON `shopping_list_checks` (`syncState`, `updatedAt`)"
        )
    }
}

/**
 * Adds [com.tenmilelabs.chefai.core.data.local.room.ShoppingListCheckEntity.checkedBy] (ADR-014
 * §"who checked this" follow-up) — the wire already carried `SyncGroceryListItem.checkedBy` since
 * A8, but nothing persisted it locally, so the UI had nothing to resolve a display name from. No
 * backfill needed: every pre-existing row predates this column, and `null` ("unknown checker") is
 * the honest state for a tick made before this feature could record who made it.
 */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE shopping_list_checks ADD COLUMN checkedBy BLOB")
    }
}

/**
 * Adds the recipe's language (an ISO 639-1 code) to
 * [com.tenmilelabs.chefai.core.data.local.room.RecipeEntity] and
 * [com.tenmilelabs.chefai.core.data.local.room.RecipeDraftEntity], plus the draft-only
 * `languageNeedsConfirmation` flag an import sets when the page's language was only a guess.
 *
 * No backfill: `null` ("unknown") is the honest state for every recipe saved before languages were
 * tracked — most are probably English, but guessing would hide the ones that aren't. Existing
 * drafts default to "no confirmation needed", since none of them came from a language-aware import.
 */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE recipes ADD COLUMN language TEXT")
        db.execSQL("ALTER TABLE recipe_drafts ADD COLUMN language TEXT")
        db.execSQL("ALTER TABLE recipe_drafts ADD COLUMN languageNeedsConfirmation INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * Adds `recipe_cook_events`, the durable "cooked before" history (#273), and backfills it from the
 * cooked marks already sitting on `meal_plan_days` so nobody's existing history is lost.
 *
 * Each non-null `dinnerCookedAt` / `lunchCookedAt` whose slot still holds a recipe becomes one
 * event. The ids are `randomblob(16)` rather than UUIDv7s: this table is local-only and never
 * ordered by id, so time-sortability buys nothing here.
 */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `recipe_cook_events` (
                `uuid` BLOB NOT NULL, `recipeId` BLOB NOT NULL, `mealPlanId` BLOB NOT NULL,
                `dayIndex` INTEGER NOT NULL, `slot` TEXT NOT NULL, `cookedAt` INTEGER NOT NULL,
                PRIMARY KEY(`uuid`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_recipe_cook_events_recipeId` ON `recipe_cook_events` (`recipeId`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_recipe_cook_events_mealPlanId_dayIndex_slot` " +
                "ON `recipe_cook_events` (`mealPlanId`, `dayIndex`, `slot`)"
        )
        db.execSQL(
            """
            INSERT INTO recipe_cook_events (uuid, recipeId, mealPlanId, dayIndex, slot, cookedAt)
            SELECT randomblob(16), dinnerRecipeId, mealPlanId, dayIndex, 'DINNER', dinnerCookedAt
            FROM meal_plan_days
            WHERE dinnerCookedAt IS NOT NULL AND dinnerRecipeId IS NOT NULL
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO recipe_cook_events (uuid, recipeId, mealPlanId, dayIndex, slot, cookedAt)
            SELECT randomblob(16), lunchRecipeId, mealPlanId, dayIndex, 'LUNCH', lunchCookedAt
            FROM meal_plan_days
            WHERE lunchCookedAt IS NOT NULL AND lunchRecipeId IS NOT NULL
            """.trimIndent()
        )
    }
}

/**
 * v12 → v13: `meal_plans.startEpochDay`, the date the wizard's "Which day does the meal plan
 * start?" picked. Nullable with no backfill — existing plans keep `createdAt`'s date as day 0
 * (ADR-015 Decision 2), which is exactly what they showed before, so nothing moves on upgrade.
 */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `meal_plans` ADD COLUMN `startEpochDay` INTEGER")
    }
}

/**
 * v13 → v14: `bookmarked_recipes.isStarred` / `isGoTo`, the star and go-to marks on a bookmark.
 * Both default to 0, so every existing bookmark stays a plain one.
 */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `bookmarked_recipes` ADD COLUMN `isStarred` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `bookmarked_recipes` ADD COLUMN `isGoTo` INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * v14 → v15: makes `recipe_cook_events` syncable (ADR-017): adds `updatedAt`, `deletedAt` and
 * `syncState`.
 *
 * Existing rows backfill as `PENDING`, unlike [MIGRATION_6_7]'s `SYNCED`: cook history has never
 * been on the server, so every event already here must upload or it exists on this device only.
 * `updatedAt` backfills from `cookedAt`, the closest fact a row carries about "when" (the server
 * ignores it on push and stamps its own).
 */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE recipe_cook_events ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE recipe_cook_events ADD COLUMN deletedAt INTEGER")
        db.execSQL("ALTER TABLE recipe_cook_events ADD COLUMN syncState TEXT NOT NULL DEFAULT 'PENDING'")
        db.execSQL("UPDATE recipe_cook_events SET updatedAt = cookedAt")
    }
}

/**
 * v15 → v16: adds `saved_meal_plans`, the reusable meal-plan templates behind the Saved tab.
 * A new table, so existing data is untouched and there is nothing to backfill.
 */
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `saved_meal_plans` (
                `uuid` BLOB NOT NULL, `userId` BLOB NOT NULL, `title` TEXT NOT NULL,
                `preferencesJson` TEXT NOT NULL, `daysJson` TEXT NOT NULL, `sourceMealPlanId` BLOB,
                `heroImagePath` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL,
                `deletedAt` INTEGER, `syncState` TEXT NOT NULL,
                PRIMARY KEY(`uuid`),
                FOREIGN KEY(`userId`) REFERENCES `users`(`uuid`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_saved_meal_plans_userId` ON `saved_meal_plans` (`userId`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_saved_meal_plans_syncState_updatedAt` " +
                "ON `saved_meal_plans` (`syncState`, `updatedAt`)"
        )
    }
}

/**
 * v16 → v17: `shopping_list_checks.displayNameOverride` / `removed`, the user's rename and removal
 * of a shopping-list line. Both default to "untouched", so every existing line reads as before.
 */
val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `shopping_list_checks` ADD COLUMN `displayNameOverride` TEXT")
        db.execSQL("ALTER TABLE `shopping_list_checks` ADD COLUMN `removed` INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * Adds `shopping_list_custom_items` — lines a person typed onto a meal plan's shopping list,
 * with who added them. Local-only; see [com.tenmilelabs.chefai.core.data.local.room.CustomShoppingItemEntity].
 */
val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `shopping_list_custom_items` (
                `uuid` BLOB NOT NULL, `mealPlanId` BLOB NOT NULL, `name` TEXT NOT NULL,
                `checked` INTEGER NOT NULL, `removed` INTEGER NOT NULL, `addedByUserId` BLOB,
                `addedByName` TEXT, `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`uuid`),
                FOREIGN KEY(`mealPlanId`) REFERENCES `meal_plans`(`uuid`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_shopping_list_custom_items_mealPlanId` " +
                "ON `shopping_list_custom_items` (`mealPlanId`)"
        )
    }
}

/**
 * Adds the household and inviter names to `household_invites`, so the in-app invite card can say
 * who invited you to what. Nullable: the table is a read-through cache that is wholesale-replaced
 * on the next refresh, which fills them in.
 */
val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `household_invites` ADD COLUMN `householdName` TEXT")
        db.execSQL("ALTER TABLE `household_invites` ADD COLUMN `inviterDisplayName` TEXT")
    }
}

/**
 * Adds per-slot edit stamps to `meal_plan_days` (ADR-014, "meal-plan slots merge per slot"),
 * backfilled from the parent plan's `updatedAt` — the time the whole plan, and so every slot in it,
 * was last known to change. That makes an upgraded device push exactly what the old whole-plan rule
 * would have decided until a slot is edited again.
 */
val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `meal_plan_days` ADD COLUMN `dinnerUpdatedAt` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `meal_plan_days` ADD COLUMN `lunchUpdatedAt` INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            """
            UPDATE `meal_plan_days`
            SET `dinnerUpdatedAt` = (SELECT `updatedAt` FROM `meal_plans` WHERE `meal_plans`.`uuid` = `meal_plan_days`.`mealPlanId`),
                `lunchUpdatedAt` = (SELECT `updatedAt` FROM `meal_plans` WHERE `meal_plans`.`uuid` = `meal_plan_days`.`mealPlanId`)
            """.trimIndent()
        )
    }
}

/**
 * Data only, no schema change (ADR-020). Before user-created ingredients, the push left out every
 * ingredient the device had created, and the recipe still came back SYNCED: the server copy lost
 * those lines. This re-marks such recipes PENDING so the next push sends them again, now with the
 * ingredients' names.
 *
 * `updatedAt` moves forward by [REPAIR_STAMP_NUDGE_MILLIS]. After an accept the device holds the
 * server's accept time while the server keeps the device's edit time, so a device clock running
 * ahead leaves the local stamp behind the server's, and an unchanged resend would lose LWW
 * (`SERVER_NEWER`) and never repair. The nudge tolerates that skew; an edit made elsewhere more
 * than the nudge after the last push still wins, and the device then pulls it, as before.
 *
 * Only a PENDING cross-ref counts: the device made it, so the recipe is the user's own. Refs that
 * arrived with someone else's recipe are SYNCED.
 */
/** See [MIGRATION_20_21]. */
internal const val REPAIR_STAMP_NUDGE_MILLIS = 5 * 60 * 1000L

val MIGRATION_20_21 = object : Migration(20, 21) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            UPDATE `recipes` SET `syncState` = 'PENDING', `updatedAt` = `updatedAt` + $REPAIR_STAMP_NUDGE_MILLIS
            WHERE `syncState` = 'SYNCED' AND `deletedAt` IS NULL AND `uuid` IN (
                SELECT ri.`recipeId` FROM `recipe_ingredients` ri
                JOIN `ingredients` i ON i.`uuid` = ri.`ingredientId`
                WHERE ri.`syncState` = 'PENDING' AND ri.`deletedAt` IS NULL AND i.`syncState` = 'PENDING'
            )
            """.trimIndent()
        )
    }
}
