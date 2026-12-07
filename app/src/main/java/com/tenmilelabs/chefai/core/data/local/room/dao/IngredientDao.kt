package com.tenmilelabs.chefai.core.data.local.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.tenmilelabs.chefai.core.data.local.room.IngredientEntity
import com.tenmilelabs.chefai.core.data.local.room.relations.IngredientWithDetails
import com.tenmilelabs.chefai.core.data.local.room.relations.IngredientWithRecipes
import kotlinx.coroutines.flow.Flow
import java.util.UUID

/**
 * Data Access Object for the ingredients table.
 */
@Dao
interface IngredientDao {
    @Query("SELECT * FROM ingredients")
    suspend fun getAllIngredients(): List<IngredientEntity>

    @Query("SELECT * FROM ingredients")
    fun observeAll(): Flow<List<IngredientEntity>>

    @Query("SELECT * FROM ingredients WHERE uuid = :uuid")
    suspend fun getIngredientById(uuid: UUID): IngredientEntity?

    @Query("SELECT * FROM ingredients WHERE uuid = :uuid")
    fun observeIngredientById(uuid: UUID): Flow<IngredientEntity?>

    @Transaction
    @Query("SELECT * FROM ingredients WHERE uuid = :uuid")
    suspend fun getIngredientWithRecipes(uuid: UUID): IngredientWithRecipes?

    @Transaction
    @Query("SELECT * FROM ingredients")
    fun observeIngredientsWithRecipes(): Flow<List<IngredientWithRecipes>>

    @Transaction
    @Query("SELECT * FROM ingredients WHERE uuid = :uuid")
    suspend fun getIngredientWithDetails(uuid: UUID): IngredientWithDetails?

    @Transaction
    @Query("SELECT * FROM ingredients")
    fun observeIngredientsWithDetails(): Flow<List<IngredientWithDetails>>

    @Query("DELETE FROM ingredients WHERE uuid = :uuid")
    suspend fun deleteIngredient(uuid: UUID)

    @Query("DELETE FROM ingredients")
    suspend fun deleteAllIngredients()

    @Upsert
    suspend fun upsertIngredient(ingredient: IngredientEntity)

    @Upsert
    suspend fun upsertAll(ingredients: List<IngredientEntity>)

    /**
     * Inserts [ingredient] only when no row with its uuid exists yet. Ingredients are shared
     * reference data: a recipe save must never overwrite a pulled row, which would reset it to
     * PENDING (dropping it from the push via [getSyncedExistingIds]) and null its allergen/source.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(ingredient: IngredientEntity)

    /** [insertIfAbsent] for a batch. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIfAbsent(ingredients: List<IngredientEntity>)

    /**
     * Downgrades rows in [uuids] from SYNCED to PENDING, leaving every other state alone. For ids
     * the device minted itself and once mislabelled as known to the server (#338).
     */
    @Query("UPDATE ingredients SET syncState = 'PENDING' WHERE uuid IN (:uuids) AND syncState = 'SYNCED'")
    suspend fun markPendingIfSynced(uuids: List<UUID>)

    @Query("SELECT * FROM ingredients WHERE syncState = 'PENDING'")
    suspend fun getDirty(): List<IngredientEntity>

    @Query("SELECT uuid FROM ingredients WHERE uuid IN (:uuids)")
    suspend fun getExistingIds(uuids: List<UUID>): List<UUID>

    @Query("SELECT uuid FROM ingredients WHERE uuid IN (:uuids) AND syncState = 'SYNCED'")
    suspend fun getSyncedExistingIds(uuids: List<UUID>): List<UUID>

    @Query("SELECT * FROM ingredients WHERE uuid IN (:uuids)")
    suspend fun getByIds(uuids: List<UUID>): List<IngredientEntity>

    /**
     * Upgrades rows in [uuids] from PENDING to SYNCED: the server created them from a pushed name
     * (ADR-020). Any other state is left alone.
     */
    @Query("UPDATE ingredients SET syncState = 'SYNCED' WHERE uuid IN (:uuids) AND syncState = 'PENDING'")
    suspend fun markSyncedIfPending(uuids: List<UUID>)
}