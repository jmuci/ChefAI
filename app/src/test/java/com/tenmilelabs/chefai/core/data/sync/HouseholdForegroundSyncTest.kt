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

    private fun sync(authenticated: Boolean = true, inHousehold: Boolean = true) =
        HouseholdForegroundSync(
            scheduler = scheduler,
            isAuthenticated = { authenticated },
            isInHousehold = { inHousehold },
            intervalMs = 1_000L,
        )

    @Test
    fun `requests a sync every interval for a household member`() = runTest {
        val job = launch { sync().run() }
        advanceTimeBy(3_500L)
        job.cancel()
        assertThat(scheduler.immediateSyncCount).isEqualTo(3)
    }

    @Test
    fun `does nothing outside a household`() = runTest {
        val job = launch { sync(inHousehold = false).run() }
        advanceTimeBy(3_500L)
        job.cancel()
        assertThat(scheduler.immediateSyncCount).isEqualTo(0)
    }

    @Test
    fun `does nothing when not authenticated`() = runTest {
        val job = launch { sync(authenticated = false).run() }
        advanceTimeBy(3_500L)
        job.cancel()
        assertThat(scheduler.immediateSyncCount).isEqualTo(0)
    }
}
