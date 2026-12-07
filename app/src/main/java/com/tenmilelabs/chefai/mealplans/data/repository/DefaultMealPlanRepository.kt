package com.tenmilelabs.chefai.mealplans.data.repository

import com.tenmilelabs.chefai.core.data.local.UuidV7Generator
import com.tenmilelabs.chefai.core.data.local.room.carryForwardCookedMarks
import com.tenmilelabs.chefai.core.data.local.room.MealPlanDayEntity
import com.tenmilelabs.chefai.core.data.local.room.RecipeCookEventEntity
import com.tenmilelabs.chefai.core.data.local.room.TransactionRunner
import com.tenmilelabs.chefai.core.data.local.room.dao.HouseholdDao
import com.tenmilelabs.chefai.core.data.local.room.dao.MealPlanDao
import com.tenmilelabs.chefai.core.data.local.room.dao.RecipeCookEventDao
import com.tenmilelabs.chefai.core.data.local.util.SyncState
import com.tenmilelabs.chefai.core.data.local.util.nextUpdatedAt
import com.tenmilelabs.chefai.core.data.sync.SyncOrchestrator
import com.tenmilelabs.chefai.core.data.sync.SyncScheduler
import com.tenmilelabs.chefai.mealplans.data.mapper.toDomain
import com.tenmilelabs.chefai.mealplans.data.mapper.toEntity
import com.tenmilelabs.chefai.mealplans.data.mapper.toJson
import com.tenmilelabs.chefai.mealplans.data.network.GenerateStatelessResult
import com.tenmilelabs.chefai.mealplans.data.network.MealPlanNetworkDataSource
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlan
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlanDay
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlanPreferences
import com.tenmilelabs.chefai.mealplans.domain.model.MealPlanStatus
import com.tenmilelabs.chefai.mealplans.domain.model.MealSlot
import com.tenmilelabs.chefai.mealplans.domain.model.RemovedMeal
import com.tenmilelabs.chefai.mealplans.domain.repository.MealPlanRepository
import com.tenmilelabs.chefai.mealplans.domain.usecase.MealPlanReorder
import com.tenmilelabs.chefai.mealplans.domain.usecase.MealRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultMealPlanRepository @Inject constructor(
    private val mealPlanDao: MealPlanDao,
    private val householdDao: HouseholdDao,
    private val recipeCookEventDao: RecipeCookEventDao,
    private val mealPlanNetworkDataSource: MealPlanNetworkDataSource,
    private val syncScheduler: SyncScheduler,
    private val syncOrchestrator: SyncOrchestrator,
    private val transactionRunner: TransactionRunner,
) : MealPlanRepository {

    // Days are combined from their own Room flow rather than read once per plan emission: marking
    // a meal cooked only touches meal_plan_days, which would not re-trigger a meal_plans query.
    override fun observeMealPlan(uuid: UUID): Flow<MealPlan?> =
        combine(
            mealPlanDao.observeMealPlanById(uuid),
            mealPlanDao.observeDaysForMealPlan(uuid),
        ) { entity, days -> entity?.toDomain(days) }

    override fun observeMealPlanDay(dayId: UUID): Flow<MealPlanDay?> =
        mealPlanDao.observeDayById(dayId).map { it?.toDomain() }

    // Includes plans other household members own: pull stores them under the owner's userId, so
    // filtering on the caller's userId alone would hide every shared plan from non-owners.
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeMealPlansForUser(userId: UUID): Flow<List<MealPlan>> =
        householdDao.observeCachedHousehold().map { it?.uuid }.distinctUntilChanged()
            .flatMapLatest { householdId ->
                combine(
                    mealPlanDao.observeMealPlansForUser(userId, householdId),
                    mealPlanDao.observeDaysForUser(userId, householdId),
                ) { entities, allDays ->
                    val daysByPlan = allDays.groupBy { it.mealPlanId }
                    entities.map { entity -> entity.toDomain(daysByPlan[entity.uuid].orEmpty()) }
                }
            }

    override suspend fun createMealPlan(mealPlan: MealPlan) {
        // A plan made while in a household is shared with it. The server accepts householdId only
        // on insert and rejects one that isn't the caller's own, so it has to be set here, now.
        val householdId = mealPlan.householdId ?: householdDao.getCachedHouseholdId()
        val entity = mealPlan.copy(householdId = householdId).toEntity()
        mealPlanDao.upsertMealPlan(entity)
        if (mealPlan.days.isNotEmpty()) {
            mealPlanDao.upsertDays(mealPlan.days.map { it.toEntity(mealPlan.uuid).stampedAgainst(null, entity.updatedAt) })
        }
        syncScheduler.requestMutationSync()
    }

    override suspend fun deleteMealPlan(uuid: UUID) {
        mealPlanDao.softDelete(uuid, System.currentTimeMillis())
        syncScheduler.requestMutationSync()
    }

    override suspend fun requestGeneration(planId: UUID): Result<Unit> {
        return try {
            val response = mealPlanNetworkDataSource.generateMealPlan(planId.toString())
            // Immediately update local status to GENERATING so UI reflects it
            mealPlanDao.getLiveMealPlanById(planId)?.let { existing ->
                mealPlanDao.upsertMealPlan(
                    existing.copy(
                        status = response.status,
                        syncState = SyncState.SYNCED
                    )
                )
            }
            Timber.d("requestGeneration: plan $planId accepted, status=${response.status}")
            Result.success(Unit)
        } catch (e: Exception) {
            Timber.e(e, "requestGeneration: failed for plan $planId")
            Result.failure(e)
        }
    }

    override suspend fun generateStatelessAndSave(
        planId: UUID,
        preferences: MealPlanPreferences,
    ): Result<Int> {
        return when (val result = mealPlanNetworkDataSource.generateStateless(preferences.toJson())) {
            is GenerateStatelessResult.Success -> {
                syncOrchestrator.persistGeneratedRecipes(result.response)

                val days = result.response.days.map { it.toDomain() }
                val written = applyGeneratedDays(planId, days) ?: run {
                    Timber.w("generateStatelessAndSave: plan $planId not found")
                    return Result.failure(IllegalStateException("Meal plan $planId not found locally"))
                }

                Timber.d("generateStatelessAndSave: filled plan $planId with $written day(s)")
                Result.success(written)
            }
            is GenerateStatelessResult.Error -> {
                Timber.w("generateStatelessAndSave: failed for plan $planId: ${result.message}")
                Result.failure(Exception(result.message))
            }
        }
    }

    /**
     * Replaces [planId]'s days with [days] and marks the plan READY, in one transaction, carrying
     * cooked marks forward by day index (see [carryForwardCookedMarks]) so a regenerated schedule
     * doesn't silently un-cook meals whose recipe didn't change.
     *
     * A no-op that returns `0` without touching Room when [days] is empty: an unsuccessful
     * generation attempt (a server response with no candidates, an on-device scheduler that found
     * nothing) must never wipe an existing, working schedule just because this call produced
     * nothing to replace it with.
     *
     * @return the number of days written, or `null` if [planId] has no local row to attach them to.
     */
    private suspend fun applyGeneratedDays(planId: UUID, days: List<MealPlanDay>): Int? {
        val existing = mealPlanDao.getLiveMealPlanById(planId) ?: return null
        if (days.isEmpty()) return 0

        transactionRunner {
            val previousByDayIndex = mealPlanDao.getDaysForMealPlan(planId).associateBy { it.dayIndex }
            val updatedAt = nextUpdatedAt(existing.updatedAt, System.currentTimeMillis())
            mealPlanDao.deleteDaysForMealPlan(planId)
            mealPlanDao.upsertDays(
                days.map { it.toEntity(planId).carryForwardCookedMarks(previousByDayIndex).stampedAgainst(null, updatedAt) }
            )
            mealPlanDao.upsertMealPlan(
                existing.copy(
                    status = MealPlanStatus.READY.name,
                    syncState = SyncState.PENDING,
                    updatedAt = updatedAt,
                )
            )
        }

        syncScheduler.requestMutationSync()
        return days.size
    }

    override suspend fun setMealCooked(dayId: UUID, slot: MealSlot, cooked: Boolean) {
        val day = mealPlanDao.getDayById(dayId) ?: return
        val recipeId = when (slot) {
            MealSlot.LUNCH -> day.lunchRecipeId
            MealSlot.DINNER -> day.dinnerRecipeId
        }
        val cookedAt = if (cooked) System.currentTimeMillis() else null
        transactionRunner {
            when (slot) {
                MealSlot.LUNCH -> mealPlanDao.setLunchCookedAt(dayId, cookedAt)
                MealSlot.DINNER -> mealPlanDao.setDinnerCookedAt(dayId, cookedAt)
            }
            if (recipeId != null) recordCookEvent(day, slot, recipeId, cookedAt)
        }
        // The cooked mark itself is local-only, but the cook event it wrote syncs (ADR-017).
        if (recipeId != null) syncScheduler.requestMutationSync()
    }

    /**
     * Keeps the durable cook history in step with the slot's mark. Marking is idempotent — a slot
     * that already has a live event for [recipeId] keeps it. Un-marking tombstones the event
     * rather than deleting it so the deletion syncs (ADR-017); it still leaves no history behind,
     * since tombstones are excluded from "cooked before". Marking again afterwards mints a new
     * event id: the server treats a tombstone as final for its id.
     */
    private suspend fun recordCookEvent(
        day: MealPlanDayEntity,
        slot: MealSlot,
        recipeId: UUID,
        cookedAt: Long?,
    ) {
        if (cookedAt == null) {
            recipeCookEventDao.tombstoneForSlot(
                day.mealPlanId, day.dayIndex, slot.name, recipeId, deletedAt = System.currentTimeMillis(),
            )
            return
        }
        if (recipeCookEventDao.getLiveForSlot(day.mealPlanId, day.dayIndex, slot.name, recipeId) != null) return
        recipeCookEventDao.insert(
            RecipeCookEventEntity(
                uuid = UuidV7Generator.newId(),
                recipeId = recipeId,
                mealPlanId = day.mealPlanId,
                dayIndex = day.dayIndex,
                slot = slot.name,
                cookedAt = cookedAt,
            )
        )
    }

    override suspend fun saveLocallyGeneratedDays(planId: UUID, days: List<MealPlanDay>) {
        val written = applyGeneratedDays(planId, days) ?: run {
            Timber.w("saveLocallyGeneratedDays: plan $planId not found")
            return
        }
        Timber.d("saveLocallyGeneratedDays: filled plan $planId with $written day(s) on device")
    }

    override suspend fun assignRecipeToSlot(
        planId: UUID,
        dayIndex: Int,
        slot: MealSlot,
        recipeId: UUID,
    ): Boolean {
        val existing = mealPlanDao.getLiveMealPlanById(planId) ?: return false
        transactionRunner {
            val updatedAt = nextUpdatedAt(existing.updatedAt, System.currentTimeMillis())
            val stored = mealPlanDao.getDaysForMealPlan(planId).firstOrNull { it.dayIndex == dayIndex }
            val day = stored
                ?: MealPlanDayEntity(
                    uuid = UUID.randomUUID(),
                    mealPlanId = planId,
                    dayIndex = dayIndex,
                    dinnerRecipeId = null,
                    lunchRecipeId = null,
                )
            val updated = when (slot) {
                MealSlot.LUNCH -> day.copy(lunchRecipeId = recipeId, lunchCookedAt = null)
                MealSlot.DINNER -> day.copy(dinnerRecipeId = recipeId, dinnerCookedAt = null)
            }
            mealPlanDao.upsertDays(listOf(updated.stampedAgainst(stored, updatedAt)))
            mealPlanDao.upsertMealPlan(existing.copy(syncState = SyncState.PENDING, updatedAt = updatedAt))
        }
        syncScheduler.requestMutationSync()
        return true
    }

    override suspend fun assignRecipeToSlotWithoutRepeats(
        planId: UUID,
        dayIndex: Int,
        slot: MealSlot,
        recipeId: UUID,
    ): Boolean {
        val existing = mealPlanDao.getLiveMealPlanById(planId) ?: return false
        transactionRunner {
            val days = mealPlanDao.getDaysForMealPlan(planId)
            val target = days.firstOrNull { it.dayIndex == dayIndex }
                ?: MealPlanDayEntity(
                    uuid = UUID.randomUUID(),
                    mealPlanId = planId,
                    dayIndex = dayIndex,
                    dinnerRecipeId = null,
                    lunchRecipeId = null,
                )
            val displaced = when (slot) {
                MealSlot.LUNCH -> target.lunchRecipeId
                MealSlot.DINNER -> target.dinnerRecipeId
            }
            val changed = linkedMapOf(target.uuid to target.withRecipe(slot, recipeId))

            if (displaced != null && displaced != recipeId) {
                // The first uncooked slot elsewhere that holds the picked recipe takes the displaced one.
                val duplicate = days.sortedBy { it.dayIndex }.firstNotNullOfOrNull { day ->
                    val current = changed[day.uuid] ?: day
                    MealSlot.entries.firstOrNull { other ->
                        val isTarget = day.uuid == target.uuid && other == slot
                        !isTarget && current.recipeIn(other) == recipeId && current.cookedAtIn(other) == null
                    }?.let { current to it }
                }
                if (duplicate != null) {
                    val (day, duplicateSlot) = duplicate
                    changed[day.uuid] = day.withRecipe(duplicateSlot, displaced)
                }
            }

            val updatedAt = nextUpdatedAt(existing.updatedAt, System.currentTimeMillis())
            val storedById = days.associateBy { it.uuid }
            mealPlanDao.upsertDays(changed.values.map { it.stampedAgainst(storedById[it.uuid], updatedAt) })
            mealPlanDao.upsertMealPlan(existing.copy(syncState = SyncState.PENDING, updatedAt = updatedAt))
        }
        syncScheduler.requestMutationSync()
        return true
    }

    private fun MealPlanDayEntity.recipeIn(slot: MealSlot): UUID? = when (slot) {
        MealSlot.LUNCH -> lunchRecipeId
        MealSlot.DINNER -> dinnerRecipeId
    }

    private fun MealPlanDayEntity.cookedAtIn(slot: MealSlot): Long? = when (slot) {
        MealSlot.LUNCH -> lunchCookedAt
        MealSlot.DINNER -> dinnerCookedAt
    }

    private fun MealPlanDayEntity.withRecipe(slot: MealSlot, recipeId: UUID): MealPlanDayEntity = when (slot) {
        MealSlot.LUNCH -> copy(lunchRecipeId = recipeId, lunchCookedAt = null)
        MealSlot.DINNER -> copy(dinnerRecipeId = recipeId, dinnerCookedAt = null)
    }

    override suspend fun appendRecipeAsNewDay(planId: UUID, slot: MealSlot, recipeId: UUID): Boolean {
        val existing = mealPlanDao.getLiveMealPlanById(planId) ?: return false
        transactionRunner {
            val preferences = existing.toDomain(emptyList()).preferences
            val lastIndex = mealPlanDao.getDaysForMealPlan(planId).maxOfOrNull { it.dayIndex } ?: -1
            val newIndex = maxOf(lastIndex + 1, preferences.planLengthDays)
            val updatedAt = nextUpdatedAt(existing.updatedAt, System.currentTimeMillis())
            val day = MealPlanDayEntity(
                uuid = UUID.randomUUID(),
                mealPlanId = planId,
                dayIndex = newIndex,
                dinnerRecipeId = recipeId.takeIf { slot == MealSlot.DINNER },
                lunchRecipeId = recipeId.takeIf { slot == MealSlot.LUNCH },
            )
            mealPlanDao.upsertDays(listOf(day.stampedAgainst(null, updatedAt)))
            mealPlanDao.upsertMealPlan(
                existing.copy(
                    preferencesJson = preferences.copy(planLengthDays = newIndex + 1).toJson(),
                    syncState = SyncState.PENDING,
                    updatedAt = updatedAt,
                )
            )
        }
        syncScheduler.requestMutationSync()
        return true
    }

    override suspend fun moveMeal(planId: UUID, from: MealRef, to: MealRef): Boolean {
        val existing = mealPlanDao.getLiveMealPlanById(planId) ?: return false
        var moved = false
        transactionRunner {
            val days = mealPlanDao.getDaysForMealPlan(planId)
            val changed = MealPlanReorder.move(days.map { it.toDomain() }, from, to)
            if (changed != null) {
                val updatedAt = nextUpdatedAt(existing.updatedAt, System.currentTimeMillis())
                val byId = days.associateBy { it.uuid }
                mealPlanDao.upsertDays(
                    changed.mapNotNull { day ->
                        val stored = byId[day.uuid] ?: return@mapNotNull null
                        stored.copy(lunchRecipeId = day.lunchRecipeId, dinnerRecipeId = day.dinnerRecipeId)
                            .stampedAgainst(stored, updatedAt)
                    }
                )
                mealPlanDao.upsertMealPlan(existing.copy(syncState = SyncState.PENDING, updatedAt = updatedAt))
                moved = true
            }
        }
        if (moved) syncScheduler.requestMutationSync()
        return moved
    }

    override suspend fun removeMeal(planId: UUID, dayId: UUID, slot: MealSlot): RemovedMeal? {
        val existing = mealPlanDao.getLiveMealPlanById(planId) ?: return null
        val removed = transactionRunner {
            val day = mealPlanDao.getDayById(dayId)?.takeIf { it.mealPlanId == planId }
            val recipeId = day?.recipeIn(slot)
            if (day == null || recipeId == null) {
                null
            } else {
                val updatedAt = nextUpdatedAt(existing.updatedAt, System.currentTimeMillis())
                mealPlanDao.upsertDays(listOf(day.withSlot(slot, recipeId = null, cookedAt = null).stampedAgainst(day, updatedAt)))
                mealPlanDao.upsertMealPlan(existing.copy(syncState = SyncState.PENDING, updatedAt = updatedAt))
                RemovedMeal(planId, dayId, slot, recipeId, day.cookedAtIn(slot))
            }
        }
        if (removed != null) syncScheduler.requestMutationSync()
        return removed
    }

    override suspend fun restoreMeal(meal: RemovedMeal): Boolean {
        val existing = mealPlanDao.getLiveMealPlanById(meal.planId) ?: return false
        val restored = transactionRunner {
            val day = mealPlanDao.getDayById(meal.dayId)?.takeIf { it.mealPlanId == meal.planId }
            if (day == null || day.recipeIn(meal.slot) != null) {
                false
            } else {
                val updatedAt = nextUpdatedAt(existing.updatedAt, System.currentTimeMillis())
                mealPlanDao.upsertDays(listOf(day.withSlot(meal.slot, meal.recipeId, meal.cookedAt).stampedAgainst(day, updatedAt)))
                mealPlanDao.upsertMealPlan(existing.copy(syncState = SyncState.PENDING, updatedAt = updatedAt))
                true
            }
        }
        if (restored) syncScheduler.requestMutationSync()
        return restored
    }

    /**
     * Stamps each slot whose recipe differs from [before] (every slot, for a new day) with [at], so
     * the server's per-slot merge knows this device edited it (ADR-014, December 2026 amendment).
     * Untouched slots keep the stamp they were pulled with.
     */
    private fun MealPlanDayEntity.stampedAgainst(before: MealPlanDayEntity?, at: Long): MealPlanDayEntity = copy(
        lunchUpdatedAt = if (before == null || before.lunchRecipeId != lunchRecipeId) at else lunchUpdatedAt,
        dinnerUpdatedAt = if (before == null || before.dinnerRecipeId != dinnerRecipeId) at else dinnerUpdatedAt,
    )

    private fun MealPlanDayEntity.withSlot(slot: MealSlot, recipeId: UUID?, cookedAt: Long?): MealPlanDayEntity =
        when (slot) {
            MealSlot.LUNCH -> copy(lunchRecipeId = recipeId, lunchCookedAt = cookedAt)
            MealSlot.DINNER -> copy(dinnerRecipeId = recipeId, dinnerCookedAt = cookedAt)
        }
}
