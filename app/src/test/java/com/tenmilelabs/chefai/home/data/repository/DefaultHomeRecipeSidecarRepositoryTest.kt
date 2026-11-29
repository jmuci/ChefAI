package com.tenmilelabs.chefai.home.data.repository

import com.google.common.truth.Truth.assertThat
import com.tenmilelabs.chefai.core.data.local.room.FakeTransactionRunner
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeIngredientDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeLabelDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeIngredientDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeLabelCrossRefDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeStepDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeRecipeTagCrossRefDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeTagDao
import com.tenmilelabs.chefai.core.data.local.room.dao.FakeUserDao
import com.tenmilelabs.chefai.home.data.model.SidecarIngredient
import com.tenmilelabs.chefai.home.data.model.SidecarStep
import com.tenmilelabs.chefai.core.data.local.util.SyncState
import com.tenmilelabs.chefai.home.data.mapper.toRecipeEntity
import com.tenmilelabs.chefai.home.data.mapper.toRecipeStepEntity
import com.tenmilelabs.chefai.home.data.model.HomeSidecarDto
import com.tenmilelabs.chefai.home.data.model.SidecarCreatorDto
import com.tenmilelabs.chefai.home.data.model.SidecarLabelDto
import com.tenmilelabs.chefai.home.data.model.SidecarRecipeDto
import com.tenmilelabs.chefai.home.data.model.SidecarTagDto
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.util.UUID

class DefaultHomeRecipeSidecarRepositoryTest {

    private lateinit var recipeDao: FakeRecipeDao
    private lateinit var tagDao: FakeTagDao
    private lateinit var labelDao: FakeLabelDao
    private lateinit var userDao: FakeUserDao
    private lateinit var recipeTagDao: FakeRecipeTagCrossRefDao
    private lateinit var recipeLabelDao: FakeRecipeLabelCrossRefDao
    private lateinit var ingredientDao: FakeIngredientDao
    private lateinit var recipeIngredientDao: FakeRecipeIngredientDao
    private lateinit var recipeStepDao: FakeRecipeStepDao
    private lateinit var repository: DefaultHomeRecipeSidecarRepository

    private val creatorId = "dead0000-cafe-4000-8000-000000000001"
    private val tagId = "dead0000-cafe-4000-8000-000000000010"
    private val labelId = "dead0000-cafe-4000-8000-000000000020"
    private val recipe1Id = "dead0000-cafe-4000-8000-000000000101"
    private val recipe2Id = "dead0000-cafe-4000-8000-000000000102"

    private val sidecar = HomeSidecarDto(
        creators = listOf(SidecarCreatorDto(uuid = creatorId, displayName = "ChefAI Editorial")),
        tags = listOf(SidecarTagDto(uuid = tagId, displayName = "Quick")),
        labels = listOf(SidecarLabelDto(uuid = labelId, displayName = "Staff Pick")),
        recipes = listOf(
            SidecarRecipeDto(
                uuid = recipe1Id,
                title = "Herb-Crusted Chicken",
                description = "Juicy roasted chicken.",
                imageUrl = "https://example.com/chicken.jpg",
                imageUrlThumbnail = "https://example.com/chicken-thumb.jpg",
                prepTimeMinutes = 15,
                cookTimeMinutes = 40,
                servings = 4,
                creatorId = creatorId,
                privacy = "PUBLIC",
                updatedAt = 1773792000000L,
                tagIds = listOf(tagId),
                labelIds = listOf(labelId),
            ),
            SidecarRecipeDto(
                uuid = recipe2Id,
                title = "Mushroom Risotto",
                description = "Creamy risotto.",
                imageUrl = "https://example.com/risotto.jpg",
                imageUrlThumbnail = "https://example.com/risotto-thumb.jpg",
                prepTimeMinutes = 10,
                cookTimeMinutes = 30,
                servings = 2,
                creatorId = creatorId,
                privacy = "PUBLIC",
                updatedAt = 1773792000000L,
                tagIds = emptyList(),
                labelIds = emptyList(),
            ),
        ),
    )

    @Before
    fun setUp() {
        recipeDao = FakeRecipeDao()
        tagDao = FakeTagDao()
        labelDao = FakeLabelDao()
        userDao = FakeUserDao()
        recipeTagDao = FakeRecipeTagCrossRefDao()
        recipeLabelDao = FakeRecipeLabelCrossRefDao()
        ingredientDao = FakeIngredientDao()
        recipeIngredientDao = FakeRecipeIngredientDao()
        recipeStepDao = FakeRecipeStepDao()
        repository = DefaultHomeRecipeSidecarRepository(
            recipeDao = recipeDao,
            tagDao = tagDao,
            labelDao = labelDao,
            userDao = userDao,
            recipeTagCrossRefDao = recipeTagDao,
            recipeLabelCrossRefDao = recipeLabelDao,
            ingredientDao = ingredientDao,
            recipeIngredientDao = recipeIngredientDao,
            recipeStepDao = recipeStepDao,
            transactionRunner = FakeTransactionRunner(),
            ioDispatcher = UnconfinedTestDispatcher(),
        )
    }

    @Test
    fun `new recipes are written with SYNCED state and correct count returned`() = runTest {
        val written = repository.upsertSidecar(sidecar)

        assertThat(written).isEqualTo(2)
        val r1 = recipeDao.getRecipeById(UUID.fromString(recipe1Id))
        assertThat(r1).isNotNull()
        assertThat(r1!!.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(r1.title).isEqualTo("Herb-Crusted Chicken")
    }

    @Test
    fun `PENDING recipe is skipped and its data is never overwritten`() = runTest {
        // Seed an existing PENDING recipe with a local edit that diverges from the sidecar's title
        recipeDao.seed(recipes = listOf(
            sidecar.recipes.first().let { dto ->
                dto.toRecipeEntity()
                    .copy(syncState = SyncState.PENDING, title = "My Unsynced Local Edit")
            }
        ))

        val written = repository.upsertSidecar(sidecar)

        assertThat(written).isEqualTo(1) // only recipe2 written
        // recipe1 must not have been overwritten — neither its sync state nor its data
        val r1 = recipeDao.getRecipeById(UUID.fromString(recipe1Id))
        assertThat(r1!!.syncState).isEqualTo(SyncState.PENDING)
        assertThat(r1.title).isEqualTo("My Unsynced Local Edit")
    }

    @Test
    fun `SYNCED recipe is overwritten with fresh sidecar data`() = runTest {
        // A prior sidecar delivery (or any SYNCED write) left recipe1 with a stale title.
        recipeDao.seed(recipes = listOf(
            sidecar.recipes.first().let { dto ->
                dto.toRecipeEntity()
                    .copy(syncState = SyncState.SYNCED, title = "Old Title")
            }
        ))

        val written = repository.upsertSidecar(sidecar)

        // SYNCED is no longer skipped — both recipes are (re)written, consistent with
        // SyncOrchestrator.applyPulledRecipe, which also overwrites SYNCED rows from server data.
        assertThat(written).isEqualTo(2)
        val r1 = recipeDao.getRecipeById(UUID.fromString(recipe1Id))
        assertThat(r1!!.title).isEqualTo("Herb-Crusted Chicken")
        assertThat(r1.syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `tags and labels are upserted`() = runTest {
        repository.upsertSidecar(sidecar)

        val tag = tagDao.getTagById(UUID.fromString(tagId))
        assertThat(tag).isNotNull()
        assertThat(tag!!.displayName).isEqualTo("Quick")

        val label = labelDao.getLabelById(UUID.fromString(labelId))
        assertThat(label).isNotNull()
        assertThat(label!!.displayName).isEqualTo("Staff Pick")
    }

    @Test
    fun `creator is upserted before recipe`() = runTest {
        repository.upsertSidecar(sidecar)

        val creator = userDao.getUserById(UUID.fromString(creatorId))
        assertThat(creator).isNotNull()
        assertThat(creator!!.displayName).isEqualTo("ChefAI Editorial")
    }

    @Test
    fun `tag cross-refs are written for recipes with tags`() = runTest {
        repository.upsertSidecar(sidecar)

        val tags = recipeTagDao.getTagsForRecipe(UUID.fromString(recipe1Id))
        assertThat(tags).hasSize(1)
        assertThat(tags.first().tagId).isEqualTo(UUID.fromString(tagId))
        assertThat(tags.first().syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `label cross-refs are written for recipes with labels`() = runTest {
        repository.upsertSidecar(sidecar)

        val labels = recipeLabelDao.getLabelsForRecipe(UUID.fromString(recipe1Id))
        assertThat(labels).hasSize(1)
        assertThat(labels.first().labelId).isEqualTo(UUID.fromString(labelId))
        assertThat(labels.first().syncState).isEqualTo(SyncState.SYNCED)
    }

    @Test
    fun `returns zero when all recipes already exist as PENDING`() = runTest {
        // Seed both as PENDING (unpushed local edits) — the only state that still causes a skip
        sidecar.recipes.forEach { dto ->
            recipeDao.seed(recipes = listOf(
                dto.toRecipeEntity()
                    .copy(syncState = SyncState.PENDING)
            ))
        }

        val written = repository.upsertSidecar(sidecar)
        assertThat(written).isEqualTo(0)
    }

    @Test
    fun `tags and labels are upserted even when every recipe is skipped`() = runTest {
        // Seed both recipes as PENDING so every recipe in the sidecar is skipped. Reference data
        // (creators/tags/labels) must still land — the method used to short-circuit to a no-op
        // before reaching those upserts when recipesToWrite ended up empty.
        sidecar.recipes.forEach { dto ->
            recipeDao.seed(recipes = listOf(
                dto.toRecipeEntity()
                    .copy(syncState = SyncState.PENDING)
            ))
        }

        val written = repository.upsertSidecar(sidecar)

        assertThat(written).isEqualTo(0)
        assertThat(userDao.getUserById(UUID.fromString(creatorId))).isNotNull()
        assertThat(tagDao.getTagById(UUID.fromString(tagId))).isNotNull()
        assertThat(labelDao.getLabelById(UUID.fromString(labelId))).isNotNull()
    }

    @Test
    fun `ingredients and recipe ingredient cross-refs are written for new recipes`() = runTest {
        val sidecarWithIngredients = sidecar.copy(
            recipes = listOf(
                sidecar.recipes[0].copy(
                    ingredients = listOf(
                        SidecarIngredient(name = "Chicken breast", quantity = 500.0, unit = "g"),
                        SidecarIngredient(name = "Olive oil", quantity = 2.0, unit = "tbsp"),
                    ),
                ),
            ),
        )

        repository.upsertSidecar(sidecarWithIngredients)

        val crossRefs = recipeIngredientDao.getIngredientsForRecipe(UUID.fromString(recipe1Id))
        assertThat(crossRefs).hasSize(2)
        assertThat(crossRefs.map { it.unit }).containsExactly("g", "tbsp")

        val ingredients = ingredientDao.getAllIngredients()
        assertThat(ingredients).hasSize(2)
        assertThat(ingredients.map { it.displayName }).containsExactly("Chicken breast", "Olive oil")
    }

    @Test
    fun `steps are written for new recipes`() = runTest {
        val sidecarWithSteps = sidecar.copy(
            recipes = listOf(
                sidecar.recipes[0].copy(
                    steps = listOf(
                        SidecarStep(orderIndex = 0, instruction = "Preheat oven to 200°C."),
                        SidecarStep(orderIndex = 1, instruction = "Coat chicken with herbs."),
                    ),
                ),
            ),
        )

        repository.upsertSidecar(sidecarWithSteps)

        val steps = recipeStepDao.getStepsForRecipe(UUID.fromString(recipe1Id))
        assertThat(steps).hasSize(2)
        assertThat(steps.map { it.orderIndex }).containsExactly(0, 1)
        assertThat(steps.first { it.orderIndex == 0 }.instruction).isEqualTo("Preheat oven to 200°C.")
    }

    @Test
    fun `ingredients and steps are not written for skipped (PENDING) recipes`() = runTest {
        recipeDao.seed(recipes = listOf(
            sidecar.recipes[0].toRecipeEntity().copy(syncState = SyncState.PENDING)
        ))

        val sidecarWithData = sidecar.copy(
            recipes = listOf(
                sidecar.recipes[0].copy(
                    ingredients = listOf(SidecarIngredient(name = "Salt", quantity = 1.0, unit = "tsp")),
                    steps = listOf(SidecarStep(orderIndex = 0, instruction = "Season.")),
                ),
            ),
        )

        repository.upsertSidecar(sidecarWithData)

        assertThat(ingredientDao.getAllIngredients()).isEmpty()
        assertThat(recipeIngredientDao.getIngredientsForRecipe(UUID.fromString(recipe1Id))).isEmpty()
        assertThat(recipeStepDao.getStepsForRecipe(UUID.fromString(recipe1Id))).isEmpty()
    }

    // --- #338: name-minted ingredient ids are unknown to the server ---

    @Test
    fun `an ingredient without a server id is written PENDING so the push leaves it out`() = runTest {
        // Given a sidecar ingredient carrying only a name
        val sidecarWithIngredient = sidecar.copy(
            recipes = listOf(
                sidecar.recipes[0].copy(
                    ingredients = listOf(SidecarIngredient(name = "Plain flour", quantity = 100.0, unit = "g")),
                ),
            ),
        )

        // When the sidecar is written
        repository.upsertSidecar(sidecarWithIngredient)

        // Then the minted ingredient is not claimed as known to the server
        val minted = UUID.nameUUIDFromBytes("plain flour".toByteArray())
        assertThat(ingredientDao.getIngredientById(minted)?.syncState).isEqualTo(SyncState.PENDING)
        assertThat(ingredientDao.getSyncedExistingIds(listOf(minted))).isEmpty()
    }

    @Test
    fun `a minted ingredient an older build stored as SYNCED is healed even when its recipe is skipped`() = runTest {
        // Given an install where an earlier delivery wrote the recipe in full and the minted
        // ingredient as SYNCED
        val minted = UUID.nameUUIDFromBytes("plain flour".toByteArray())
        val withIngredient = sidecar.copy(
            recipes = listOf(
                sidecar.recipes[0].copy(
                    ingredients = listOf(SidecarIngredient(name = "Plain flour", quantity = 100.0, unit = "g")),
                ),
            ),
        )
        repository.upsertSidecar(withIngredient)
        ingredientDao.upsertIngredient(
            requireNotNull(ingredientDao.getIngredientById(minted)).copy(syncState = SyncState.SYNCED)
        )

        // When the same sidecar is delivered again (the recipe now has detail, so it is skipped)
        val written = repository.upsertSidecar(withIngredient)

        // Then the row is downgraded to PENDING
        assertThat(written).isEqualTo(0)
        assertThat(ingredientDao.getIngredientById(minted)?.syncState).isEqualTo(SyncState.PENDING)
    }

    @Test
    fun `a server ingredient id is used as-is, SYNCED, and never overwrites the pulled row`() = runTest {
        // Given the catalogue row already pulled from the server, with an allergen
        val serverId = UUID.fromString("2ded662b-0000-3000-8000-000000000001")
        val allergenId = UUID.randomUUID()
        ingredientDao.upsertIngredient(
            com.tenmilelabs.chefai.core.data.local.room.IngredientEntity(
                uuid = serverId, displayName = "Plain Flour", allergenId = allergenId, sourcePrimaryId = null,
                updatedAt = 1L, deletedAt = null, syncState = SyncState.SYNCED,
            )
        )
        val sidecarWithServerId = sidecar.copy(
            recipes = listOf(
                sidecar.recipes[0].copy(
                    ingredients = listOf(
                        SidecarIngredient(name = "Plain flour", quantity = 100.0, unit = "g", ingredientId = serverId.toString()),
                    ),
                ),
            ),
        )

        // When the sidecar is written
        repository.upsertSidecar(sidecarWithServerId)

        // Then the recipe points at the server id and the pulled row is untouched
        val crossRef = recipeIngredientDao.getIngredientsForRecipe(UUID.fromString(recipe1Id)).single()
        assertThat(crossRef.ingredientId).isEqualTo(serverId)
        val stored = requireNotNull(ingredientDao.getIngredientById(serverId))
        assertThat(stored.allergenId).isEqualTo(allergenId)
        assertThat(stored.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(ingredientDao.getAllIngredients()).hasSize(1)
    }

    @Test
    fun `SYNCED recipe with no ingredients gains ingredients and steps from a later sidecar delivery`() = runTest {
        // Simulates the exact scenario the skip-on-SYNCED bug used to strand permanently: an
        // earlier delivery wrote the recipe as SYNCED with no ingredients/steps, and a later
        // delivery carries the missing detail. It must land, not be silently dropped forever.
        recipeDao.seed(recipes = listOf(sidecar.recipes[0].toRecipeEntity()))

        val sidecarWithDetail = sidecar.copy(
            recipes = listOf(
                sidecar.recipes[0].copy(
                    ingredients = listOf(SidecarIngredient(name = "Chicken breast", quantity = 500.0, unit = "g")),
                    steps = listOf(SidecarStep(orderIndex = 0, instruction = "Preheat oven to 200°C.")),
                ),
            ),
        )

        val written = repository.upsertSidecar(sidecarWithDetail)

        assertThat(written).isEqualTo(1)
        val crossRefs = recipeIngredientDao.getIngredientsForRecipe(UUID.fromString(recipe1Id))
        assertThat(crossRefs).hasSize(1)
        assertThat(crossRefs.first().unit).isEqualTo("g")

        val steps = recipeStepDao.getStepsForRecipe(UUID.fromString(recipe1Id))
        assertThat(steps).hasSize(1)
        assertThat(steps.first().instruction).isEqualTo("Preheat oven to 200°C.")
    }

    @Test
    fun `row stored with the retired image host is repointed even when it is skipped for having detail`() = runTest {
        val deadHost = sidecar.recipes[0].toRecipeEntity().copy(
            imageUrl = "https://images.chefai.app/recipes/chicken.jpg",
            imageUrlThumbnail = "https://images.chefai.app/recipes/thumb/chicken.jpg",
            updatedAt = 42L,
        )
        recipeDao.seed(recipes = listOf(deadHost))
        recipeStepDao.upsertStep(SidecarStep(0, "Season.").toRecipeStepEntity(deadHost.uuid, now = 1L))

        repository.upsertSidecar(sidecar)

        val r1 = recipeDao.getRecipeById(UUID.fromString(recipe1Id))!!
        assertThat(r1.imageUrl).isEqualTo("https://example.com/chicken.jpg")
        assertThat(r1.imageUrlThumbnail).isEqualTo("https://example.com/chicken-thumb.jpg")
        // A repair, not an edit: nothing to push.
        assertThat(r1.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(r1.updatedAt).isEqualTo(42L)
    }

    @Test
    fun `row stored with no image gets the sidecar's image even when it is skipped for having detail`() = runTest {
        val noImage = sidecar.recipes[0].toRecipeEntity().copy(imageUrl = "", imageUrlThumbnail = "", updatedAt = 42L)
        recipeDao.seed(recipes = listOf(noImage))
        recipeStepDao.upsertStep(SidecarStep(0, "Season.").toRecipeStepEntity(noImage.uuid, now = 1L))

        repository.upsertSidecar(sidecar)

        val r1 = recipeDao.getRecipeById(UUID.fromString(recipe1Id))!!
        assertThat(r1.imageUrl).isEqualTo("https://example.com/chicken.jpg")
        assertThat(r1.imageUrlThumbnail).isEqualTo("https://example.com/chicken-thumb.jpg")
        assertThat(r1.syncState).isEqualTo(SyncState.SYNCED)
        assertThat(r1.updatedAt).isEqualTo(42L)
    }

    @Test
    fun `repairImages fills an image-less row without touching anything else`() = runTest {
        val noImage = sidecar.recipes[0].toRecipeEntity().copy(
            imageUrl = "",
            imageUrlThumbnail = "",
            title = "Edited locally",
            updatedAt = 42L,
        )
        recipeDao.seed(recipes = listOf(noImage))

        repository.repairImages(sidecar)

        val r1 = recipeDao.getRecipeById(noImage.uuid)!!
        assertThat(r1.imageUrl).isEqualTo("https://example.com/chicken.jpg")
        assertThat(r1.imageUrlThumbnail).isEqualTo("https://example.com/chicken-thumb.jpg")
        assertThat(r1.title).isEqualTo("Edited locally")
        assertThat(r1.updatedAt).isEqualTo(42L)
        // Only rows already stored are repaired; the sidecar's other recipe is not inserted.
        assertThat(recipeDao.getRecipeById(UUID.fromString(recipe2Id))).isNull()
    }

    @Test
    fun `sidecar with no image never blanks a stored one`() = runTest {
        val own = sidecar.recipes[0].toRecipeEntity().copy(imageUrl = "https://images.chefai.app/recipes/chicken.jpg")
        recipeDao.seed(recipes = listOf(own))
        recipeStepDao.upsertStep(SidecarStep(0, "Season.").toRecipeStepEntity(own.uuid, now = 1L))
        val imageless = sidecar.copy(recipes = listOf(sidecar.recipes[0].copy(imageUrl = "", imageUrlThumbnail = "")))

        repository.upsertSidecar(imageless)

        assertThat(recipeDao.getRecipeById(own.uuid)!!.imageUrl).isEqualTo("https://images.chefai.app/recipes/chicken.jpg")
    }

    @Test
    fun `row with a different image host is left alone`() = runTest {
        val own = sidecar.recipes[0].toRecipeEntity().copy(imageUrl = "https://cdn.example.org/mine.jpg")
        recipeDao.seed(recipes = listOf(own))
        // Has detail, so the sidecar skips it and only the repair could have changed the URL.
        recipeStepDao.upsertStep(SidecarStep(0, "Season.").toRecipeStepEntity(own.uuid, now = 1L))

        repository.upsertSidecar(sidecar)

        assertThat(recipeDao.getRecipeById(own.uuid)!!.imageUrl).isEqualTo("https://cdn.example.org/mine.jpg")
    }

    @Test
    fun `hasAllRecipes is false while Room is missing any of the ids`() = runTest {
        val ids = listOf(UUID.fromString(recipe1Id), UUID.fromString(recipe2Id))
        assertThat(repository.hasAllRecipes(ids)).isFalse()

        recipeDao.seed(recipes = listOf(sidecar.recipes.first().toRecipeEntity()))
        assertThat(repository.hasAllRecipes(ids)).isFalse()
    }

    @Test
    fun `hasAllRecipes is true once the sidecar has been written`() = runTest {
        repository.upsertSidecar(sidecar)

        val ids = listOf(UUID.fromString(recipe1Id), UUID.fromString(recipe2Id))
        assertThat(repository.hasAllRecipes(ids)).isTrue()
    }
}
