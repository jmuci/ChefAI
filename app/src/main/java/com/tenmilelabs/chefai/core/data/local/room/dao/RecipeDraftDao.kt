package com.tenmilelabs.chefai.core.data.local.room.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.tenmilelabs.chefai.core.data.local.room.RecipeDraftEntity
import java.util.UUID

/**
 * Data Access Object for recipe drafts (auto-save / process-death recovery).
 */
@Dao
interface RecipeDraftDao {

    @Upsert
    suspend fun saveDraft(draft: RecipeDraftEntity)

    @Query("SELECT * FROM recipe_drafts WHERE recipeId = :recipeId")
    suspend fun getDraft(recipeId: UUID): RecipeDraftEntity?

    /**
     * The most recently saved draft of a recipe that doesn't exist yet. "Create recipe" resumes it
     * when the editor that wrote it is gone, e.g. after a force-stop or a swipe from Recents (QA N5).
     */
    @Query("SELECT * FROM recipe_drafts WHERE isNewRecipe = 1 ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getLatestNewRecipeDraft(): RecipeDraftEntity?

    @Query("DELETE FROM recipe_drafts WHERE recipeId = :recipeId")
    suspend fun deleteDraft(recipeId: UUID)

    @Query("DELETE FROM recipe_drafts")
    suspend fun deleteAllDrafts()
}
