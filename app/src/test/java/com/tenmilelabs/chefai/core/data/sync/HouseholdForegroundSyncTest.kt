package com.tenmilelabs.chefai.core.data.sync

import com.google.common.truth.Truth.assertThat
import com.tenmilelabs.chefai.core.testutil.FakeSyncScheduler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdForegroundSyncTest {

    private class CountingScheduler : SyncScheduler by FakeSyncScheduler() {
        var immediateSyncCount = 0
        override fun requestImmediateSync() {
            immediateSyncCount++
        }
    }

    private val scheduler = CountingScheduler()

    private var inHousehold = true
    private var refreshCount = 0
    private var refreshRemovesUs = false

    private fun sync(authenticated: Boolean = true) =
        HouseholdForegroundSync(
            scheduler = scheduler,
            isAuthenticated = { authenticated },
            isInHousehold = { inHousehold },
            refreshHousehold = {
                refreshCount++
                if (refreshRemovesUs) inHousehold = false
            },
            intervalMs = 1_000L,
        )

    @Test
    fun `requests a sync every interval for a household member`() = runTest {
        val job = launch { sync().run() }
        advanceTimeBy(3_500L)
        job.cancel()
        assertThat(scheduler.immediateSyncCount).isEqualTo(3)
        assertThat(refreshCount).isEqualTo(3)
    }

    @Test
    fun `stops syncing once a refresh finds we were removed`() = runTest {
        // Given the next household refresh reports we are no longer a member
        refreshRemovesUs = true

        // When a few intervals pass
        val job = launch { sync().run() }
        advanceTimeBy(3_500L)
        job.cancel()

        // Then it refreshed once, found no household, and never synced or refreshed again
        assertThat(refreshCount).isEqualTo(1)
        assertThat(scheduler.immediateSyncCount).isEqualTo(0)
    }

    @Test
    fun `does nothing outside a household`() = runTest {
        inHousehold = false
        val job = launch { sync().run() }
        advanceTimeBy(3_500L)
        job.cancel()
        assertThat(scheduler.immediateSyncCount).isEqualTo(0)
        assertThat(refreshCount).isEqualTo(0)
    }

    @Test
    fun `does nothing when not authenticated`() = runTest {
        val job = launch { sync(authenticated = false).run() }
        advanceTimeBy(3_500L)
        job.cancel()
        assertThat(scheduler.immediateSyncCount).isEqualTo(0)
    }
}
