package com.tenmilelabs.chefai.core.data.local.room.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.tenmilelabs.chefai.core.data.local.room.MealPlanDayEntity
import com.tenmilelabs.chefai.core.data.local.room.MealPlanEntity
import com.tenmilelabs.chefai.core.data.local.util.SyncState
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Dao
interface MealPlanDao {

    /**
     * The user's own plans plus, when [householdId] is non-null, every plan shared with that
     * household — including ones owned by other members, which pull stores under their `userId`.
     */
    @Query(
        """
        SELECT * FROM meal_plans
        WHERE (userId = :userId OR (:householdId IS NOT NULL AND householdId = :householdId))
          AND deletedAt IS NULL
        ORDER BY createdAt DESC
        """
    )
    fun observeMealPlansForUser(userId: UUID, householdId: UUID?): Flow<List<MealPlanEntity>>

    /** Includes tombstones: sync needs them. UI-facing reads and edits use [getLiveMealPlanById]. */
    @Query("SELECT * FROM meal_plans WHERE uuid = :uuid")
    suspend fun getMealPlanById(uuid: UUID): MealPlanEntity?

    /** A plan that has not been deleted, here or by another household member (pulled tombstone). */
    @Query("SELECT * FROM meal_plans WHERE uuid = :uuid AND deletedAt IS NULL")
    suspend fun getLiveMealPlanById(uuid: UUID): MealPlanEntity?

    // Emits null once the plan is deleted, so open screens switch to their not-found state
    // instead of staying editable on a tombstone.
    @Query("SELECT * FROM meal_plans WHERE uuid = :uuid AND deletedAt IS NULL")
    fun observeMealPlanById(uuid: UUID): Flow<MealPlanEntity?>

    @Upsert
    suspend fun upsertMealPlan(mealPlan: MealPlanEntity)

    // The tombstone stamp sorts after the version it deletes even on a slow clock; see nextUpdatedAt.
    @Query("UPDATE meal_plans SET deletedAt = :deletedAt, syncState = 'DELETED', updatedAt = MAX(:deletedAt, updatedAt + 1) WHERE uuid = :uuid")
    suspend fun softDelete(uuid: UUID, deletedAt: Long)

    @Query("SELECT * FROM meal_plans WHERE syncState IN ('PENDING', 'DELETED')")
    suspend fun getAllDirty(): List<MealPlanEntity>

    /**
     * Marks a pushed row with the server's timestamp. Pass [expectedUpdatedAt] — the `updatedAt`
     * the row had when it was pushed — so an edit made while the push was in flight (which bumps
     * `updatedAt`) is left PENDING for the next push instead of being silently marked SYNCED.
     * @return the number of rows updated (0 when the row changed since it was pushed).
     */
    @Query("UPDATE meal_plans SET syncState = :syncState, updatedAt = :updatedAt WHERE uuid = :uuid AND (:expectedUpdatedAt IS NULL OR updatedAt = :expectedUpdatedAt)")
    suspend fun updateSyncState(uuid: UUID, syncState: SyncState, updatedAt: Long, expectedUpdatedAt: Long? = null): Int

    @Query("UPDATE meal_plans SET userId = :newUserId, syncState = 'PENDING', updatedAt = :updatedAt WHERE userId = :oldUserId")
    suspend fun reassignUserAndMarkPending(oldUserId: UUID, newUserId: UUID, updatedAt: Long)

    @Query("SELECT COUNT(*) FROM meal_plans WHERE userId = :userId AND deletedAt IS NULL")
    suspend fun countMealPlansForUser(userId: UUID): Int

    // Household cleanup

    /**
     * Drops shared plans this device no longer has any claim to. A plan the leaving user owns is
     * kept, with its household link cleared — the server does the same, so the two agree. A hard
     * delete, not a soft one: pushing a `DELETED` state for a plan owned by somebody else is not a
     * request this client is authorized to make.
     */
    @Query("DELETE FROM meal_plans WHERE householdId = :householdId AND userId != :keepOwnedBy")
    suspend fun deleteHouseholdPlansNotOwnedBy(householdId: UUID, keepOwnedBy: UUID)

    /**
     * Account switch: hard-deletes every plan not owned by [keepOwnedBy] — the departing account's
     * own plans and any household plans it could see. Days and shopping-list checks cascade.
     */
    @Query("DELETE FROM meal_plans WHERE userId != :keepOwnedBy")
    suspend fun deleteAllNotOwnedBy(keepOwnedBy: UUID)

    /** Un-shares the leaving user's own plans without deleting them. */
    @Query("UPDATE meal_plans SET householdId = NULL WHERE householdId = :householdId AND userId = :userId")
    suspend fun clearHouseholdLinkForOwnPlans(householdId: UUID, userId: UUID)

    // Days

    @Query("SELECT * FROM meal_plan_days WHERE mealPlanId = :mealPlanId ORDER BY dayIndex ASC")
    fun observeDaysForMealPlan(mealPlanId: UUID): Flow<List<MealPlanDayEntity>>

    /**
     * Every day row belonging to a user's live plans (own and, via [householdId], household-shared),
     * so the list screen can show per-plan cooked progress without opening a Room flow per plan.
     */
    @Query(
        """
        SELECT d.* FROM meal_plan_days d
        INNER JOIN meal_plans p ON p.uuid = d.mealPlanId
        WHERE (p.userId = :userId OR (:householdId IS NOT NULL AND p.householdId = :householdId))
          AND p.deletedAt IS NULL
        ORDER BY d.dayIndex ASC
        """
    )
    fun observeDaysForUser(userId: UUID, householdId: UUID?): Flow<List<MealPlanDayEntity>>

    @Query("SELECT * FROM meal_plan_days WHERE mealPlanId = :mealPlanId ORDER BY dayIndex ASC")
    suspend fun getDaysForMealPlan(mealPlanId: UUID): List<MealPlanDayEntity>

    /**
     * A single day by its own id, for screens that only know which slot they were opened from
     * (e.g. a recipe opened from a meal plan) rather than the whole plan.
     */
    @Query("SELECT * FROM meal_plan_days WHERE uuid = :dayId")
    fun observeDayById(dayId: UUID): Flow<MealPlanDayEntity?>

    /** One-shot read of a single day by its own id. */
    @Query("SELECT * FROM meal_plan_days WHERE uuid = :dayId")
    suspend fun getDayById(dayId: UUID): MealPlanDayEntity?

    @Upsert
    suspend fun upsertDays(days: List<MealPlanDayEntity>)

    @Query("DELETE FROM meal_plan_days WHERE mealPlanId = :mealPlanId")
    suspend fun deleteDaysForMealPlan(mealPlanId: UUID)

    /** Marks (or, with a `null` [cookedAt], unmarks) a day's dinner as cooked. */
    @Query("UPDATE meal_plan_days SET dinnerCookedAt = :cookedAt WHERE uuid = :dayId")
    suspend fun setDinnerCookedAt(dayId: UUID, cookedAt: Long?)

    /** Marks (or, with a `null` [cookedAt], unmarks) a day's lunch as cooked. */
    @Query("UPDATE meal_plan_days SET lunchCookedAt = :cookedAt WHERE uuid = :dayId")
    suspend fun setLunchCookedAt(dayId: UUID, cookedAt: Long?)
}
