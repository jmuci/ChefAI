package com.tenmilelabs.chefai.household.ui

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.tenmilelabs.chefai.auth.data.network.dto.AuthResponse
import com.tenmilelabs.chefai.auth.domain.SessionManager
import com.tenmilelabs.chefai.core.data.local.UuidV7Generator
import com.tenmilelabs.chefai.core.domain.model.HouseholdRole
import com.tenmilelabs.chefai.core.testutil.createTestSessionManagerWithAuthSource
import com.tenmilelabs.chefai.core.util.MainCoroutineRule
import com.tenmilelabs.chefai.household.domain.model.Household
import com.tenmilelabs.chefai.household.domain.model.HouseholdInvite
import com.tenmilelabs.chefai.household.domain.model.HouseholdInviteLink
import com.tenmilelabs.chefai.household.domain.model.HouseholdJoinOutcome
import com.tenmilelabs.chefai.household.domain.model.HouseholdMember
import com.tenmilelabs.chefai.household.domain.model.PendingHouseholdInvite
import com.tenmilelabs.chefai.household.domain.repository.FakeHouseholdRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@ExperimentalCoroutinesApi
class HouseholdViewModelTest {

    @get:Rule
    val mainCoroutineRule = MainCoroutineRule()

    private lateinit var householdRepository: FakeHouseholdRepository
    private lateinit var sessionManager: SessionManager
    private lateinit var userId: UUID

    @Before
    fun setup() {
        householdRepository = FakeHouseholdRepository()
        val (manager, authSource) =
            createTestSessionManagerWithAuthSource(CoroutineScope(mainCoroutineRule.testDispatcher))
        sessionManager = manager
        userId = UuidV7Generator.newId()
        authSource.authResponse = AuthResponse(
            token = "fake_token",
            refreshToken = "fake_refresh",
            userId = userId.toString(),
            username = "chef",
            email = "chef@example.com",
            expiresIn = 3600,
        )
        runBlocking { sessionManager.login("chef@example.com", "password123") }
    }

    private fun createViewModel() = HouseholdViewModel(householdRepository, sessionManager)

    private fun householdWithMe(role: HouseholdRole) = Household(
        uuid = UuidV7Generator.newId(),
        name = "The Test Kitchen",
        ownerId = if (role == HouseholdRole.OWNER) userId else UuidV7Generator.newId(),
        members = listOf(
            HouseholdMember(userId, "Me", "", role),
            HouseholdMember(UuidV7Generator.newId(), "Someone Else", "", HouseholdRole.OWNER)
                .takeIf { role != HouseholdRole.OWNER },
        ).filterNotNull(),
    )

    @Test
    fun `emits NoHousehold when the cache has nothing`() = runTest {
        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is HouseholdUiState.Loading) awaitItem() else it }
            assertThat(state).isEqualTo(HouseholdUiState.NoHousehold)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `emits Success with the owner role`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is HouseholdUiState.Loading) awaitItem() else it }
            assertThat(state).isInstanceOf(HouseholdUiState.Success::class.java)
            assertThat((state as HouseholdUiState.Success).myRole).isEqualTo(HouseholdRole.OWNER)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Success carries the caller's own user id`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is HouseholdUiState.Loading) awaitItem() else it }
            assertThat((state as HouseholdUiState.Success).currentUserId).isEqualTo(userId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `emits Success with the member role`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.MEMBER))

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is HouseholdUiState.Loading) awaitItem() else it }
            assertThat((state as HouseholdUiState.Success).myRole).isEqualTo(HouseholdRole.MEMBER)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `myRole falls back to MEMBER when the caller is not in the cached roster`() = runTest {
        householdRepository.seedHousehold(
            Household(
                uuid = UuidV7Generator.newId(),
                name = "Stale Cache",
                ownerId = UuidV7Generator.newId(),
                members = listOf(HouseholdMember(UuidV7Generator.newId(), "Someone Else", "", HouseholdRole.OWNER)),
            )
        )

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is HouseholdUiState.Loading) awaitItem() else it }
            assertThat((state as HouseholdUiState.Success).myRole).isEqualTo(HouseholdRole.MEMBER)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a refresh failure with nothing cached surfaces Error`() = runTest {
        householdRepository.refreshResult = Result.failure(RuntimeException("boom"))

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is HouseholdUiState.Loading) awaitItem() else it }
            assertThat(state).isInstanceOf(HouseholdUiState.Error::class.java)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a background refresh failure leaves an already-cached household visible`() = runTest {
        householdRepository.household = householdWithMe(HouseholdRole.OWNER)
        householdRepository.refreshResult = Result.failure(RuntimeException("boom"))

        createViewModel().uiState.test {
            val state = awaitItem().let { if (it is HouseholdUiState.Loading) awaitItem() else it }
            assertThat(state).isInstanceOf(HouseholdUiState.Success::class.java)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `onCreateHousehold with a blank name does not call the repository`() = runTest {
        createViewModel().onCreateHousehold("   ")

        assertThat(householdRepository.lastCreatedHouseholdName).isNull()
    }

    @Test
    fun `onCreateHousehold trims the name before creating`() = runTest {
        householdRepository.createHouseholdResult = Result.success(householdWithMe(HouseholdRole.OWNER))

        createViewModel().onCreateHousehold("  The Test Kitchen  ")

        assertThat(householdRepository.lastCreatedHouseholdName).isEqualTo("The Test Kitchen")
    }

    @Test
    fun `onCreateHousehold failure emits ShowError`() = runTest {
        householdRepository.createHouseholdResult = Result.failure(RuntimeException("boom"))
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onCreateHousehold("The Test Kitchen")
            assertThat(awaitItem()).isInstanceOf(HouseholdEvent.ShowError::class.java)
        }
    }

    @Test
    fun `onInviteByLink success emits ShareInviteLink`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))
        householdRepository.createInviteLinkResult =
            Result.success(HouseholdInviteLink("https://pocket-chef.app?token=abc", "abc", null))
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onInviteByLink()
            assertThat(awaitItem()).isInstanceOf(HouseholdEvent.ShareInviteLink::class.java)
        }
    }

    @Test
    fun `onInviteByLink failure emits ShowError`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))
        householdRepository.createInviteLinkResult = Result.failure(RuntimeException("boom"))
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onInviteByLink()
            assertThat(awaitItem()).isInstanceOf(HouseholdEvent.ShowError::class.java)
        }
    }

    @Test
    fun `onInviteByEmail success emits InviteSent`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))
        householdRepository.inviteByEmailResult = Result.success(Unit)
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onInviteByEmail("friend@example.com")
            assertThat(awaitItem()).isEqualTo(HouseholdEvent.InviteSent)
        }
        assertThat(householdRepository.lastInvitedEmail).isEqualTo("friend@example.com")
    }

    @Test
    fun `onInviteByEmail failure emits ShowError`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))
        householdRepository.inviteByEmailResult = Result.failure(RuntimeException("no such user"))
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onInviteByEmail("nobody@example.com")
            assertThat(awaitItem()).isInstanceOf(HouseholdEvent.ShowError::class.java)
        }
    }

    @Test
    fun `onRemoveMember refused for a MEMBER`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.MEMBER))
        val viewModel = createViewModel()
        val someoneElse = UuidV7Generator.newId()

        viewModel.onRemoveMember(someoneElse)

        assertThat(householdRepository.lastRemovedMemberId).isNull()
    }

    @Test
    fun `onRemoveMember succeeds for an OWNER`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))
        householdRepository.removeMemberResult = Result.success(Unit)
        val viewModel = createViewModel()
        val someoneElse = UuidV7Generator.newId()

        viewModel.onRemoveMember(someoneElse)

        assertThat(householdRepository.lastRemovedMemberId).isEqualTo(someoneElse)
    }

    @Test
    fun `onLeaveHousehold emits LeftHousehold on success`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.MEMBER))
        householdRepository.leaveHouseholdResult = Result.success(Unit)
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onLeaveHousehold()
            assertThat(awaitItem()).isEqualTo(HouseholdEvent.LeftHousehold)
        }
    }

    @Test
    fun `onLeaveHousehold failure emits ShowError`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.MEMBER))
        householdRepository.leaveHouseholdResult = Result.failure(RuntimeException("boom"))
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onLeaveHousehold()
            assertThat(awaitItem()).isInstanceOf(HouseholdEvent.ShowError::class.java)
        }
    }

    // --- Pending invite inbox ---

    private fun pendingInvite() = PendingHouseholdInvite(
        inviteId = UuidV7Generator.newId(),
        householdId = UuidV7Generator.newId(),
        expiresAt = System.currentTimeMillis() + 999_999L,
        createdAt = System.currentTimeMillis(),
    )

    @Test
    fun `pendingInvites reflects the repository's list`() = runTest {
        val invite = pendingInvite()
        householdRepository.pendingInvites = listOf(invite)

        createViewModel().pendingInvites.test {
            assertThat(awaitItem()).containsExactly(invite)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `onAcceptPendingInvite on success emits PendingInviteResolved`() = runTest {
        householdRepository.acceptInviteResult =
            HouseholdJoinOutcome.Joined(householdWithMe(HouseholdRole.MEMBER))
        val invite = pendingInvite()
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onAcceptPendingInvite(invite.inviteId)
            assertThat(awaitItem()).isEqualTo(HouseholdEvent.PendingInviteResolved)
        }
        assertThat(householdRepository.lastAcceptedInviteId).isEqualTo(invite.inviteId)
    }

    @Test
    fun `onAcceptPendingInvite maps InvalidOrExpired to ShowError`() = runTest {
        householdRepository.acceptInviteResult = HouseholdJoinOutcome.InvalidOrExpired
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onAcceptPendingInvite(UuidV7Generator.newId())
            assertThat(awaitItem()).isInstanceOf(HouseholdEvent.ShowError::class.java)
        }
    }

    @Test
    fun `onDeclinePendingInvite on success emits PendingInviteResolved`() = runTest {
        householdRepository.declineInviteResult = Result.success(Unit)
        val invite = pendingInvite()
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onDeclinePendingInvite(invite.inviteId)
            assertThat(awaitItem()).isEqualTo(HouseholdEvent.PendingInviteResolved)
        }
        assertThat(householdRepository.lastDeclinedInviteId).isEqualTo(invite.inviteId)
    }

    @Test
    fun `onDeclinePendingInvite failure emits ShowError`() = runTest {
        householdRepository.declineInviteResult = Result.failure(RuntimeException("boom"))
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onDeclinePendingInvite(UuidV7Generator.newId())
            assertThat(awaitItem()).isInstanceOf(HouseholdEvent.ShowError::class.java)
        }
    }

    // --- Outstanding invites (owner's own management view) ---

    private fun outstandingInvite() = HouseholdInvite(
        inviteId = UuidV7Generator.newId(),
        inviteeEmail = "sam@example.com",
        singleUse = true,
        maxUses = null,
        useCount = 0,
        expiresAt = System.currentTimeMillis() + 999_999L,
        createdAt = System.currentTimeMillis(),
    )

    @Test
    fun `outstandingInvites loads for an owner after refresh`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))
        val invite = outstandingInvite()
        householdRepository.listOutstandingInvitesResult = Result.success(listOf(invite))

        createViewModel().outstandingInvites.test {
            assertThat(awaitItem()).containsExactly(invite)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `outstandingInvites stays empty for a MEMBER`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.MEMBER))
        householdRepository.listOutstandingInvitesResult =
            Result.success(listOf(outstandingInvite()))

        createViewModel().outstandingInvites.test {
            assertThat(awaitItem()).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `onRevokeInvite success reloads outstandingInvites`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))
        val invite = outstandingInvite()
        householdRepository.listOutstandingInvitesResult = Result.success(listOf(invite))
        householdRepository.revokeInviteResult = Result.success(Unit)
        val viewModel = createViewModel()

        viewModel.outstandingInvites.test {
            assertThat(awaitItem()).containsExactly(invite)

            householdRepository.listOutstandingInvitesResult = Result.success(emptyList())
            viewModel.onRevokeInvite(invite.inviteId)
            assertThat(awaitItem()).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(householdRepository.lastRevokedInviteId).isEqualTo(invite.inviteId)
    }

    @Test
    fun `onRevokeInvite failure emits ShowError`() = runTest {
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))
        householdRepository.revokeInviteResult = Result.failure(RuntimeException("boom"))
        val viewModel = createViewModel()

        viewModel.events.test {
            viewModel.onRevokeInvite(UuidV7Generator.newId())
            assertThat(awaitItem()).isInstanceOf(HouseholdEvent.ShowError::class.java)
        }
    }

    // region F8 — auto-refresh polls only what can change

    @Test
    fun `auto-refresh tick for an owner reloads sent invites without re-fetching the household`() = runTest {
        // Given an owner whose household the app-wide sync already keeps fresh
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.OWNER))
        val viewModel = createViewModel()
        val refreshesBefore = householdRepository.refreshCount
        val listsBefore = householdRepository.listOutstandingInvitesCount

        // When the screen's poll ticks
        viewModel.onAutoRefreshTick()

        // Then only the owner's sent invites are fetched
        assertThat(householdRepository.refreshCount).isEqualTo(refreshesBefore)
        assertThat(householdRepository.listOutstandingInvitesCount).isEqualTo(listsBefore + 1)
    }

    @Test
    fun `auto-refresh tick for a member makes no request`() = runTest {
        // Given a member
        householdRepository.seedHousehold(householdWithMe(HouseholdRole.MEMBER))
        val viewModel = createViewModel()
        val refreshesBefore = householdRepository.refreshCount
        val listsBefore = householdRepository.listOutstandingInvitesCount

        // When the screen's poll ticks
        viewModel.onAutoRefreshTick()

        // Then nothing is fetched — the roster arrives through the app-wide household sync
        assertThat(householdRepository.refreshCount).isEqualTo(refreshesBefore)
        assertThat(householdRepository.listOutstandingInvitesCount).isEqualTo(listsBefore)
    }

    @Test
    fun `auto-refresh tick with no household does a full refresh to pick up new invites`() = runTest {
        // Given no household
        val viewModel = createViewModel()
        val refreshesBefore = householdRepository.refreshCount

        // When the screen's poll ticks
        viewModel.onAutoRefreshTick()

        // Then the household and incoming invites are re-fetched
        assertThat(householdRepository.refreshCount).isEqualTo(refreshesBefore + 1)
    }

    @Test
    fun `auto-refresh tick surfaces a member who joined since the last tick`() = runTest {
        // Given an owner viewing the household
        val household = householdWithMe(HouseholdRole.OWNER)
        householdRepository.seedHousehold(household)
        val viewModel = createViewModel()

        viewModel.uiState.test {
            val first = awaitItem().let { if (it is HouseholdUiState.Loading) awaitItem() else it }
            assertThat((first as HouseholdUiState.Success).household.members).hasSize(1)

            // When the app-wide sync caches a new member and the screen ticks
            val newcomer = HouseholdMember(UuidV7Generator.newId(), "Newcomer", "", HouseholdRole.MEMBER)
            householdRepository.household = household.copy(members = household.members + newcomer)
            viewModel.onAutoRefreshTick()

            // Then the screen shows them without being re-opened
            val updated = awaitItem() as HouseholdUiState.Success
            assertThat(updated.household.members).contains(newcomer)
            cancelAndIgnoreRemainingEvents()
        }
    }

    // endregion
}
