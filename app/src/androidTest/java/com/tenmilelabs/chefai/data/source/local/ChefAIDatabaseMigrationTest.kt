package com.tenmilelabs.chefai.data.source.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tenmilelabs.chefai.core.data.local.room.dao.ChefAIDataBase
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_13_14
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_14_15
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_15_16
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_16_17
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_17_18
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_18_19
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_19_20
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_20_21
import com.tenmilelabs.chefai.core.data.local.room.dao.REPAIR_STAMP_NUDGE_MILLIS
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_1_2
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_2_3
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_3_4
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_4_5
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_5_6
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_6_7
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_7_8
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_8_9
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_9_10
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_10_11
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_11_12
import com.tenmilelabs.chefai.core.data.local.room.dao.MIGRATION_12_13
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.UUID

private const val TEST_DB = "migration-test"

/**
 * Verifies the hand-written migrations against the exported schemas.
 *
 * `MigrationTestHelper.runMigrationsAndValidate` fails if the post-migration tables differ from what
 * Room generated for that version in any respect — column order, types, nullability, indices, foreign
 * keys — so the assertions below only need to cover the *data* surviving the move.
 */
@RunWith(AndroidJUnit4::class)
class ChefAIDatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ChefAIDataBase::class.java
    )

    /** Room stores UUIDs as 16-byte blobs — see `UuidConverters`. */
    private fun UUID.toBlob(): ByteArray = ByteBuffer.allocate(16)
        .putLong(mostSignificantBits)
        .putLong(leastSignificantBits)
        .array()

    @Test
    fun migrate2To3_keepsDraftsAndDropsSelectedImageUri() {
        val draftId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 2).use { db ->
            db.execSQL(
                """
                INSERT INTO recipe_drafts (
                    recipeId, isNewRecipe, title, description, imageUrl, selectedImageUri,
                    localImagePath, prepTimeMinutes, cookTimeMinutes, servings, externalUrl,
                    ingredientsJson, stepsJson, tagsJson, labelsJson, version, updatedAt
                ) VALUES (?, 1, 'Carbonara', 'Classic', 'https://example.com/x.jpg',
                    'content://media/42', '/files/recipe_images/x', '10', '20', '2', '',
                    '[]', '[]', '[]', '[]', 1, 555)
                """.trimIndent(),
                arrayOf(draftId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true, MIGRATION_2_3)

        db.query("SELECT title, imageUrl, localImagePath, updatedAt FROM recipe_drafts").use { cursor ->
            assertTrue("the draft row should survive the table rebuild", cursor.moveToFirst())
            assertEquals("Carbonara", cursor.getString(0))
            assertEquals("https://example.com/x.jpg", cursor.getString(1))
            assertEquals("/files/recipe_images/x", cursor.getString(2))
            assertEquals(555L, cursor.getLong(3))
            assertEquals(1, cursor.count)
        }

        db.query("SELECT * FROM recipe_drafts LIMIT 0").use { cursor ->
            assertTrue(
                "selectedImageUri should be gone",
                cursor.columnNames.none { it == "selectedImageUri" }
            )
        }

        db.query("SELECT COUNT(*) FROM recipe_image_state").use { cursor ->
            assertTrue("recipe_image_state should exist and be empty", cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
    }

    @Test
    fun migrate3To4_addsBlobColumnsAndKeepsExistingRows() {
        val recipeId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 3).use { db ->
            db.execSQL(
                """
                INSERT INTO recipes (
                    uuid, title, description, imageUrl, imageUrlThumbnail, localImagePath,
                    prepTimeMinutes, cookTimeMinutes, servings, creatorId, recipeExternalUrl,
                    privacy, version, updatedAt, deletedAt, syncState
                ) VALUES (?, 'Carbonara', 'Classic', 'https://example.com/x.jpg',
                    'https://example.com/x.jpg', '/files/recipe_images/x', 10, 20, 2, ?, NULL,
                    'PUBLIC', 1, 555, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(recipeId.toBlob(), UUID.randomUUID().toBlob())
            )
            db.execSQL(
                "INSERT INTO recipe_image_state (recipeId, attempts, lastAttemptAt) VALUES (?, 2, 999)",
                arrayOf(recipeId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4)

        db.query("SELECT title, localImagePath, imageBlobId FROM recipes").use { cursor ->
            assertTrue("the recipe row should survive", cursor.moveToFirst())
            assertEquals("Carbonara", cursor.getString(0))
            assertEquals("/files/recipe_images/x", cursor.getString(1))
            assertTrue("a pre-existing recipe has never been uploaded", cursor.isNull(2))
        }

        // The download counters must come through untouched: an in-flight backfill that has already
        // burned two of its three attempts must not silently get them back.
        db.query(
            "SELECT attempts, lastAttemptAt, uploadAttempts, lastUploadAttemptAt, " +
                "uploadedFileModifiedAt FROM recipe_image_state"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
            assertEquals(999L, cursor.getLong(1))
            assertEquals("upload attempts start at the NOT NULL default", 0, cursor.getInt(2))
            assertEquals(0L, cursor.getLong(3))
            assertTrue("nothing has been uploaded yet", cursor.isNull(4))
        }
    }

    @Test
    fun migrate4To5_addsPrivacyColumnBackfilledToPublic() {
        val draftId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 4).use { db ->
            db.execSQL(
                """
                INSERT INTO recipe_drafts (
                    recipeId, isNewRecipe, title, description, imageUrl, localImagePath,
                    prepTimeMinutes, cookTimeMinutes, servings, externalUrl,
                    ingredientsJson, stepsJson, tagsJson, labelsJson, version, updatedAt
                ) VALUES (?, 1, 'Carbonara', 'Classic', 'https://example.com/x.jpg', NULL,
                    '10', '20', '2', '', '[]', '[]', '[]', '[]', 1, 555)
                """.trimIndent(),
                arrayOf(draftId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 5, true, MIGRATION_4_5)

        db.query("SELECT title, privacy FROM recipe_drafts").use { cursor ->
            assertTrue("the pre-existing draft row should survive the migration", cursor.moveToFirst())
            assertEquals("Carbonara", cursor.getString(0))
            assertEquals(
                "a draft in flight before this migration was going to save as PUBLIC — " +
                    "RecipeDraft.toRecipe() hardcoded it — so the backfill preserves that",
                "PUBLIC",
                cursor.getString(1)
            )
            assertEquals(1, cursor.count)
        }
    }

    @Test
    fun migrate5To6_keepsPlannedDaysAndStartsThemUncooked() {
        val planId = UUID.randomUUID()
        val dayId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        val dinnerId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 5).use { db ->
            // meal_plans.userId is a CASCADE foreign key onto users, so the owner has to exist.
            db.execSQL(
                """
                INSERT INTO users (uuid, displayName, email, avatarUrl, updatedAt, deletedAt, syncState)
                VALUES (?, 'Tester', 'tester@example.com', '', 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(userId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO meal_plans (
                    uuid, userId, name, status, preferencesJson, createdAt, updatedAt,
                    deletedAt, syncState
                ) VALUES (?, ?, '3-day meal plan', 'READY', '{}', 1, 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob(), userId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO meal_plan_days (uuid, mealPlanId, dayIndex, dinnerRecipeId, lunchRecipeId)
                VALUES (?, ?, 0, ?, NULL)
                """.trimIndent(),
                arrayOf(dayId.toBlob(), planId.toBlob(), dinnerId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 6, true, MIGRATION_5_6)

        db.query("SELECT dayIndex, dinnerCookedAt, lunchCookedAt FROM meal_plan_days").use { cursor ->
            assertTrue("the planned day should survive the migration", cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
            assertTrue(
                "a day that existed before cooked tracking has not been cooked",
                cursor.isNull(1) && cursor.isNull(2)
            )
            assertEquals(1, cursor.count)
        }
    }

    @Test
    fun migrate6To7_addsShoppingListChecksTable() {
        val planId = UUID.randomUUID()
        val userId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 6).use { db ->
            db.execSQL(
                """
                INSERT INTO users (uuid, displayName, email, avatarUrl, updatedAt, deletedAt, syncState)
                VALUES (?, 'Tester', 'tester@example.com', '', 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(userId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO meal_plans (
                    uuid, userId, name, status, preferencesJson, createdAt, updatedAt,
                    deletedAt, syncState
                ) VALUES (?, ?, '3-day meal plan', 'READY', '{}', 1, 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob(), userId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 7, true, MIGRATION_6_7)

        db.query("SELECT name FROM meal_plans WHERE uuid = ?", arrayOf(planId.toBlob())).use { cursor ->
            assertTrue("the meal plan should survive the migration", cursor.moveToFirst())
            assertEquals("3-day meal plan", cursor.getString(0))
        }

        db.execSQL(
            "INSERT INTO shopping_list_checks (mealPlanId, itemKey, checkedAt) VALUES (?, 'onion', 123)",
            arrayOf(planId.toBlob())
        )
        db.query("SELECT itemKey, checkedAt FROM shopping_list_checks").use { cursor ->
            assertTrue("the newly inserted check row should be readable", cursor.moveToFirst())
            assertEquals("onion", cursor.getString(0))
            assertEquals(123L, cursor.getLong(1))
            assertEquals(1, cursor.count)
        }
    }

    @Test
    fun migrate7To8_addsNutritionColumnsNullableOnRecipesBlankOnDrafts() {
        val recipeId = UUID.randomUUID()
        val draftId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 7).use { db ->
            db.execSQL(
                """
                INSERT INTO recipes (
                    uuid, title, description, imageUrl, imageUrlThumbnail, localImagePath,
                    prepTimeMinutes, cookTimeMinutes, servings, creatorId, recipeExternalUrl,
                    privacy, version, updatedAt, deletedAt, syncState
                ) VALUES (?, 'Carbonara', 'Classic', 'https://example.com/x.jpg',
                    'https://example.com/x.jpg', NULL, 10, 20, 2, ?, NULL,
                    'PUBLIC', 1, 555, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(recipeId.toBlob(), UUID.randomUUID().toBlob())
            )
            db.execSQL(
                """
                INSERT INTO recipe_drafts (
                    recipeId, isNewRecipe, title, description, imageUrl, localImagePath,
                    prepTimeMinutes, cookTimeMinutes, servings, externalUrl, privacy,
                    ingredientsJson, stepsJson, tagsJson, labelsJson, version, updatedAt
                ) VALUES (?, 1, 'Carbonara', 'Classic', 'https://example.com/x.jpg', NULL,
                    '10', '20', '2', '', 'PUBLIC', '[]', '[]', '[]', '[]', 1, 555)
                """.trimIndent(),
                arrayOf(draftId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 8, true, MIGRATION_7_8)

        db.query("SELECT title, caloriesPerServing, proteinGramsPerServing FROM recipes").use { cursor ->
            assertTrue("the pre-existing recipe should survive the migration", cursor.moveToFirst())
            assertEquals("Carbonara", cursor.getString(0))
            assertTrue(
                "a recipe that existed before nutrition tracking has unknown, not zero, values",
                cursor.isNull(1) && cursor.isNull(2)
            )
            assertEquals(1, cursor.count)
        }

        db.query(
            "SELECT title, caloriesPerServing, proteinGramsPerServing FROM recipe_drafts"
        ).use { cursor ->
            assertTrue("the pre-existing draft row should survive the migration", cursor.moveToFirst())
            assertEquals("Carbonara", cursor.getString(0))
            assertEquals(
                "drafts follow the table's form-input convention: blank, not null, means not entered",
                "",
                cursor.getString(1)
            )
            assertEquals("", cursor.getString(2))
            assertEquals(1, cursor.count)
        }

        db.execSQL("UPDATE recipes SET caloriesPerServing = 350, proteinGramsPerServing = 12 WHERE uuid = ?", arrayOf(recipeId.toBlob()))
        db.query(
            "SELECT caloriesPerServing, proteinGramsPerServing FROM recipes WHERE uuid = ?",
            arrayOf(recipeId.toBlob())
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(350, cursor.getInt(0))
            assertEquals(12, cursor.getInt(1))
        }
    }

    @Test
    fun migrate8To9_addsHouseholdTablesAndMealPlanHouseholdIdColumn() {
        helper.createDatabase(TEST_DB, 8).close()

        val db = helper.runMigrationsAndValidate(TEST_DB, 9, true, MIGRATION_8_9)

        db.query("SELECT * FROM households LIMIT 0").use { cursor ->
            assertTrue(
                "households should have the expected columns",
                listOf("uuid", "name", "ownerId", "createdAt", "updatedAt").all { it in cursor.columnNames }
            )
        }
        db.query("SELECT * FROM household_members LIMIT 0").use { cursor ->
            assertTrue(
                "household_members should have the expected columns",
                listOf("householdId", "userId", "displayName", "avatarUrl", "role", "joinedAt")
                    .all { it in cursor.columnNames }
            )
        }
        db.query("SELECT * FROM household_invites LIMIT 0").use { cursor ->
            assertTrue(
                "household_invites should have the expected columns",
                listOf("inviteId", "householdId", "expiresAt", "createdAt").all { it in cursor.columnNames }
            )
        }
        db.query("SELECT * FROM meal_plans LIMIT 0").use { cursor ->
            assertTrue("meal_plans should gain householdId", "householdId" in cursor.columnNames)
        }

        // runMigrationsAndValidate(..., true, ...) above already fails the whole test if the real
        // schema's indices disagree with MealPlanEntity/HouseholdMemberEntity's own
        // @Entity(indices = ...) declarations — this is a targeted, more readable check of the
        // same thing. A prior version of this migration created index_meal_plans_householdId in
        // raw SQL without ever declaring it on MealPlanEntity, which the framework's own
        // validation would have caught the first time this test actually ran.
        assertTrue(
            "meal_plans should have an index covering householdId",
            db.query("PRAGMA index_list(`meal_plans`)").use { cursor ->
                val nameCol = cursor.getColumnIndex("name")
                generateSequence { if (cursor.moveToNext()) cursor.getString(nameCol) else null }
                    .any { it == "index_meal_plans_householdId" }
            }
        )
        assertTrue(
            "household_members should have an index covering householdId",
            db.query("PRAGMA index_list(`household_members`)").use { cursor ->
                val nameCol = cursor.getColumnIndex("name")
                generateSequence { if (cursor.moveToNext()) cursor.getString(nameCol) else null }
                    .any { it.startsWith("index_household_members_householdId") }
            }
        )
    }

    @Test
    fun migrate8To9_existingMealPlanGetsNullHouseholdId() {
        val planId = UUID.randomUUID()
        val userId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 8).use { db ->
            db.execSQL(
                """
                INSERT INTO meal_plans (
                    uuid, userId, name, status, preferencesJson, createdAt, updatedAt, deletedAt, syncState
                ) VALUES (?, ?, 'This week', 'READY', '{}', 100, 100, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob(), userId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 9, true, MIGRATION_8_9)

        db.query("SELECT householdId FROM meal_plans WHERE uuid = ?", arrayOf(planId.toBlob())).use { cursor ->
            assertTrue("the pre-existing plan should survive the migration", cursor.moveToFirst())
            assertTrue("an existing plan is personal until explicitly shared", cursor.isNull(0))
        }
    }

    @Test
    fun migrate8To9_shoppingListCheckBackfillsCheckedAndSyncedFromCheckedAt() {
        val planId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 8).use { db ->
            db.execSQL(
                "INSERT INTO shopping_list_checks (mealPlanId, itemKey, checkedAt) VALUES (?, 'onion', 4242)",
                arrayOf(planId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 9, true, MIGRATION_8_9)

        db.query(
            "SELECT checked, updatedAt, deletedAt, syncState FROM shopping_list_checks WHERE mealPlanId = ?",
            arrayOf(planId.toBlob())
        ).use { cursor ->
            assertTrue("the pre-existing tick should survive the migration", cursor.moveToFirst())
            assertEquals("a pre-existing row was a real tick", 1, cursor.getInt(0))
            assertEquals("updatedAt backfills from checkedAt", 4242L, cursor.getLong(1))
            assertTrue("no item has been removed from the list", cursor.isNull(2))
            assertEquals(
                "a pre-existing tick is a historical fact, not a pending edit to push",
                "SYNCED",
                cursor.getString(3)
            )
        }
    }

    @Test
    fun migrate9To10_addsCheckedByColumnAndKeepsExistingChecks() {
        val planId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 9).use { db ->
            db.execSQL(
                "INSERT INTO shopping_list_checks (mealPlanId, itemKey, checkedAt, checked, updatedAt, syncState) " +
                    "VALUES (?, 'onion', 4242, 1, 4242, 'SYNCED')",
                arrayOf(planId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 10, true, MIGRATION_9_10)

        db.query(
            "SELECT itemKey, checkedBy FROM shopping_list_checks WHERE mealPlanId = ?",
            arrayOf(planId.toBlob())
        ).use { cursor ->
            assertTrue("the pre-existing check should survive the migration", cursor.moveToFirst())
            assertEquals("onion", cursor.getString(0))
            assertTrue("a tick made before this column existed has no known checker", cursor.isNull(1))
        }
    }

    @Test
    fun migrate10To11_addsLanguageUnknownOnRecipesAndUnflaggedOnDrafts() {
        val recipeId = UUID.randomUUID()
        val draftId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 10).use { db ->
            db.execSQL(
                """
                INSERT INTO recipes (
                    uuid, title, description, imageUrl, imageUrlThumbnail, localImagePath,
                    prepTimeMinutes, cookTimeMinutes, servings, creatorId, recipeExternalUrl,
                    privacy, version, updatedAt, deletedAt, syncState
                ) VALUES (?, 'Carbonara', 'Classic', 'https://example.com/x.jpg',
                    'https://example.com/x.jpg', NULL, 10, 20, 2, ?, NULL,
                    'PUBLIC', 1, 555, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(recipeId.toBlob(), UUID.randomUUID().toBlob())
            )
            db.execSQL(
                """
                INSERT INTO recipe_drafts (
                    recipeId, isNewRecipe, title, description, imageUrl, localImagePath,
                    prepTimeMinutes, cookTimeMinutes, servings, caloriesPerServing,
                    proteinGramsPerServing, externalUrl, privacy, ingredientsJson, stepsJson,
                    tagsJson, labelsJson, version, updatedAt
                ) VALUES (?, 1, 'Carbonara', 'Classic', 'https://example.com/x.jpg', NULL,
                    '10', '20', '2', '', '', '', 'PUBLIC', '[]', '[]', '[]', '[]', 1, 555)
                """.trimIndent(),
                arrayOf(draftId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 11, true, MIGRATION_10_11)

        db.query("SELECT title, language FROM recipes").use { cursor ->
            assertTrue("the pre-existing recipe should survive the migration", cursor.moveToFirst())
            assertEquals("Carbonara", cursor.getString(0))
            assertTrue("a recipe saved before languages were tracked has an unknown language", cursor.isNull(1))
        }
        db.query("SELECT language, languageNeedsConfirmation FROM recipe_drafts").use { cursor ->
            assertTrue("the pre-existing draft should survive the migration", cursor.moveToFirst())
            assertTrue(cursor.isNull(0))
            assertEquals("an old draft never came from a language-aware import", 0, cursor.getInt(1))
        }
    }

    @Test
    fun migrate11To12_backfillsCookEventsFromExistingCookedMarks() {
        val planId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        val dinnerId = UUID.randomUUID()
        val lunchId = UUID.randomUUID()
        val uncookedId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 11).use { db ->
            db.execSQL(
                """
                INSERT INTO users (uuid, displayName, email, avatarUrl, updatedAt, deletedAt, syncState)
                VALUES (?, 'Tester', 'tester@example.com', '', 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(userId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO meal_plans (
                    uuid, userId, name, status, preferencesJson, createdAt, updatedAt,
                    deletedAt, syncState
                ) VALUES (?, ?, 'Plan', 'READY', '{}', 1, 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob(), userId.toBlob())
            )
            // Day 0: dinner and lunch both cooked. Day 1: nothing cooked.
            db.execSQL(
                """
                INSERT INTO meal_plan_days (
                    uuid, mealPlanId, dayIndex, dinnerRecipeId, lunchRecipeId, dinnerCookedAt, lunchCookedAt
                ) VALUES (?, ?, 0, ?, ?, 111, 222)
                """.trimIndent(),
                arrayOf(UUID.randomUUID().toBlob(), planId.toBlob(), dinnerId.toBlob(), lunchId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO meal_plan_days (
                    uuid, mealPlanId, dayIndex, dinnerRecipeId, lunchRecipeId, dinnerCookedAt, lunchCookedAt
                ) VALUES (?, ?, 1, ?, NULL, NULL, NULL)
                """.trimIndent(),
                arrayOf(UUID.randomUUID().toBlob(), planId.toBlob(), uncookedId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 12, true, MIGRATION_11_12)

        db.query("SELECT recipeId, dayIndex, slot, cookedAt FROM recipe_cook_events ORDER BY cookedAt").use { cursor ->
            assertEquals("only the two cooked slots become events", 2, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertTrue(dinnerId.toBlob().contentEquals(cursor.getBlob(0)))
            assertEquals(0, cursor.getInt(1))
            assertEquals("DINNER", cursor.getString(2))
            assertEquals(111L, cursor.getLong(3))
            assertTrue(cursor.moveToNext())
            assertTrue(lunchId.toBlob().contentEquals(cursor.getBlob(0)))
            assertEquals("LUNCH", cursor.getString(2))
            assertEquals(222L, cursor.getLong(3))
        }
    }

    @Test
    fun migrate12To13_leavesExistingPlansWithoutAStartDate() {
        val planId = UUID.randomUUID()
        val userId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 12).use { db ->
            db.execSQL(
                """
                INSERT INTO users (uuid, displayName, email, avatarUrl, updatedAt, deletedAt, syncState)
                VALUES (?, 'Tester', 'tester@example.com', '', 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(userId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO meal_plans (
                    uuid, userId, name, status, preferencesJson, createdAt, updatedAt,
                    deletedAt, syncState
                ) VALUES (?, ?, 'Plan', 'READY', '{}', 1, 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob(), userId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 13, true, MIGRATION_12_13)

        db.query("SELECT startEpochDay FROM meal_plans").use { cursor ->
            assertTrue("the pre-existing plan should survive the migration", cursor.moveToFirst())
            assertTrue("an old plan keeps createdAt as day 0", cursor.isNull(0))
        }
    }

    @Test
    fun migrate13To14_keepsExistingBookmarksAsPlainOnes() {
        val userId = UUID.randomUUID()
        val recipeId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 13).use { db ->
            db.execSQL(
                """
                INSERT INTO bookmarked_recipes (userId, recipeId, updatedAt, deletedAt, syncState)
                VALUES (?, ?, 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(userId.toBlob(), recipeId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 14, true, MIGRATION_13_14)

        db.query("SELECT isStarred, isGoTo, syncState FROM bookmarked_recipes").use { cursor ->
            assertTrue("the pre-existing bookmark should survive the migration", cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
            assertEquals(0, cursor.getInt(1))
            // Adding the columns isn't a user edit, so the row is not re-pushed.
            assertEquals("SYNCED", cursor.getString(2))
        }
    }

    @Test
    fun migrate14To15_backfillsExistingCookEventsAsPendingSoTheyUpload() {
        val eventId = UUID.randomUUID()
        val recipeId = UUID.randomUUID()
        val planId = UUID.randomUUID()

        helper.createDatabase(TEST_DB, 14).use { db ->
            db.execSQL(
                """
                INSERT INTO recipe_cook_events (uuid, recipeId, mealPlanId, dayIndex, slot, cookedAt)
                VALUES (?, ?, ?, 3, 'DINNER', 4242)
                """.trimIndent(),
                arrayOf(eventId.toBlob(), recipeId.toBlob(), planId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 15, true, MIGRATION_14_15)

        db.query("SELECT cookedAt, updatedAt, deletedAt, syncState FROM recipe_cook_events").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(4242L, cursor.getLong(0))
            assertEquals("updatedAt backfills from cookedAt", 4242L, cursor.getLong(1))
            assertTrue("an existing event is not a tombstone", cursor.isNull(2))
            assertEquals("never uploaded, so it must be pushed", "PENDING", cursor.getString(3))
        }
    }

    @Test
    fun migrate15To16_addsAnEmptySavedMealPlansTableAndKeepsExistingPlans() {
        val userId = UUID.randomUUID()
        val planId = UUID.randomUUID()
        helper.createDatabase(TEST_DB, 15).use { db ->
            db.execSQL(
                """
                INSERT INTO users (uuid, displayName, email, avatarUrl, updatedAt, deletedAt, syncState)
                VALUES (?, 'Chef', 'c@t.com', '', 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(userId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO meal_plans (uuid, userId, name, status, preferencesJson, createdAt, updatedAt, syncState)
                VALUES (?, ?, 'Plan', 'READY', '{}', 1, 1, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob(), userId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 16, true, MIGRATION_15_16)

        db.query("SELECT COUNT(*) FROM saved_meal_plans").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM meal_plans").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("existing plans are untouched", 1, cursor.getInt(0))
        }
    }

    @Test
    fun migrate16To17_addsEditColumns_existingChecksReadAsUntouched() {
        val userId = UUID.randomUUID()
        val planId = UUID.randomUUID()
        helper.createDatabase(TEST_DB, 16).use { db ->
            db.execSQL(
                """
                INSERT INTO users (uuid, displayName, email, avatarUrl, updatedAt, deletedAt, syncState)
                VALUES (?, 'Chef', 'c@t.com', '', 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(userId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO meal_plans (uuid, userId, name, status, preferencesJson, createdAt, updatedAt, syncState)
                VALUES (?, ?, 'Plan', 'READY', '{}', 1, 1, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob(), userId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO shopping_list_checks (mealPlanId, itemKey, checkedAt, checked, updatedAt, syncState)
                VALUES (?, 'onion', 1, 1, 1, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 17, true, MIGRATION_16_17)

        db.query("SELECT checked, displayNameOverride, removed FROM shopping_list_checks").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("the tick is kept", 1, cursor.getInt(0))
            assertTrue("no rename", cursor.isNull(1))
            assertEquals("not removed", 0, cursor.getInt(2))
        }
    }

    @Test
    fun migrate17To18_addsCustomShoppingItemsTable() {
        val userId = UUID.randomUUID()
        val planId = UUID.randomUUID()
        helper.createDatabase(TEST_DB, 17).use { db ->
            db.execSQL(
                """
                INSERT INTO users (uuid, displayName, email, avatarUrl, updatedAt, deletedAt, syncState)
                VALUES (?, 'Chef', 'c@t.com', '', 1, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(userId.toBlob())
            )
            db.execSQL(
                """
                INSERT INTO meal_plans (uuid, userId, name, status, preferencesJson, createdAt, updatedAt, syncState)
                VALUES (?, ?, 'Plan', 'READY', '{}', 1, 1, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob(), userId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 18, true, MIGRATION_17_18)

        db.query("SELECT COUNT(*) FROM shopping_list_custom_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM meal_plans").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("existing plans are untouched", 1, cursor.getInt(0))
        }
    }

    @Test
    fun migrate18To19_addsNullableInviteNamesAndKeepsExistingInvites() {
        val inviteId = UUID.randomUUID()
        helper.createDatabase(TEST_DB, 18).use { db ->
            db.execSQL(
                "INSERT INTO household_invites (inviteId, householdId, expiresAt, createdAt) VALUES (?, ?, 2, 1)",
                arrayOf(inviteId.toBlob(), UUID.randomUUID().toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 19, true, MIGRATION_18_19)

        db.query("SELECT householdName, inviterDisplayName FROM household_invites").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.isNull(0))
            assertTrue(cursor.isNull(1))
        }
    }

    @Test
    fun migrate19To20_stampsEverySlotWithItsPlansUpdatedAt() {
        val planId = UUID.randomUUID()
        val dayId = UUID.randomUUID()
        helper.createDatabase(TEST_DB, 19).use { db ->
            // Foreign keys are off in the helper's database, so no users row is needed.
            db.execSQL(
                """
                INSERT INTO meal_plans (uuid, userId, name, status, preferencesJson, createdAt, updatedAt, deletedAt, syncState)
                VALUES (?, ?, 'Week', 'READY', '{}', 1, 4242, NULL, 'SYNCED')
                """.trimIndent(),
                arrayOf(planId.toBlob(), UUID.randomUUID().toBlob())
            )
            db.execSQL(
                "INSERT INTO meal_plan_days (uuid, mealPlanId, dayIndex, dinnerRecipeId, lunchRecipeId) VALUES (?, ?, 0, NULL, NULL)",
                arrayOf(dayId.toBlob(), planId.toBlob())
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 20, true, MIGRATION_19_20)

        db.query("SELECT dinnerUpdatedAt, lunchUpdatedAt FROM meal_plan_days").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(4242L, cursor.getLong(0))
            assertEquals(4242L, cursor.getLong(1))
        }
    }

    @Test
    fun migrate20To21_rePendsOnlyRecipesHoldingAnUnsentIngredient() {
        val lostIngredient = UUID.randomUUID()   // the user typed it; the server never got it
        val catalogue = UUID.randomUUID()
        val withLost = UUID.randomUUID()
        val clean = UUID.randomUUID()
        val deleted = UUID.randomUUID()
        helper.createDatabase(TEST_DB, 20).use { db ->
            fun recipe(id: UUID, deletedAt: Long?) = db.execSQL(
                """
                INSERT INTO recipes (uuid, title, description, imageUrl, imageUrlThumbnail, prepTimeMinutes,
                    cookTimeMinutes, servings, creatorId, privacy, version, updatedAt, deletedAt, syncState)
                VALUES (?, 'Pancakes', '', '', '', 5, 10, 2, ?, 'PRIVATE', 1, 777, ?, 'SYNCED')
                """.trimIndent(),
                arrayOf(id.toBlob(), UUID.randomUUID().toBlob(), deletedAt)
            )
            fun ingredient(id: UUID, state: String) = db.execSQL(
                "INSERT INTO ingredients (uuid, displayName, updatedAt, syncState) VALUES (?, 'x', 1, ?)",
                arrayOf(id.toBlob(), state)
            )
            fun ref(recipeId: UUID, ingredientId: UUID, state: String) = db.execSQL(
                "INSERT INTO recipe_ingredients (recipeId, ingredientId, quantity, unit, updatedAt, syncState) VALUES (?, ?, 1, 'g', 1, ?)",
                arrayOf(recipeId.toBlob(), ingredientId.toBlob(), state)
            )
            ingredient(lostIngredient, "PENDING")
            ingredient(catalogue, "SYNCED")
            recipe(withLost, deletedAt = null)
            recipe(clean, deletedAt = null)
            recipe(deleted, deletedAt = 900L)
            ref(withLost, catalogue, "SYNCED")
            ref(withLost, lostIngredient, "PENDING")
            ref(clean, catalogue, "SYNCED")
            ref(deleted, lostIngredient, "PENDING")
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 21, true, MIGRATION_20_21)

        fun stateOf(id: UUID): Pair<String, Long> =
            db.query("SELECT syncState, updatedAt FROM recipes WHERE uuid = ?", arrayOf(id.toBlob())).use { c ->
                assertTrue(c.moveToFirst())
                c.getString(0) to c.getLong(1)
            }
        // Nudged forward so a device clock running ahead can't lose the resend to LWW.
        assertEquals("PENDING" to 777L + REPAIR_STAMP_NUDGE_MILLIS, stateOf(withLost))
        assertEquals("SYNCED" to 777L, stateOf(clean))
        assertEquals("SYNCED" to 777L, stateOf(deleted))
    }

    @Test
    fun migrateAll1To21_succeeds() {
        helper.createDatabase(TEST_DB, 1).close()

        helper.runMigrationsAndValidate(
            TEST_DB, 21, true,
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
            MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12,
            MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15,
            MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21,
        )
    }
}
