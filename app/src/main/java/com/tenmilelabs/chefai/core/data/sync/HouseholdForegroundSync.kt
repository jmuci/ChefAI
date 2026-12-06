package com.tenmilelabs.chefai.core.data.sync

import kotlinx.coroutines.delay

/**
 * Keeps a household member's device current while the app stays open.
 *
 * Sync otherwise runs on foregrounding, after local writes and on a periodic job, so a plan or
 * grocery tick another member makes would not appear until the app is backgrounded and resumed.
 * [run] requests an immediate sync every [intervalMs] while the caller keeps it running (the app
 * scopes it to the process being STARTED), but only for an authenticated user who is in a
 * household: everyone else has nothing a peer can change.
 *
 * Each tick first calls [refreshHousehold]: sync never tells a member they were removed or that
 * the household was deleted, and without the refresh their open plans would stay editable.
 */
class HouseholdForegroundSync(
    private val scheduler: SyncScheduler,
    private val isAuthenticated: () -> Boolean,
    private val isInHousehold: suspend () -> Boolean,
    private val refreshHousehold: suspend () -> Unit,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
) {
    /** Never returns normally; cancel the calling coroutine to stop. */
    suspend fun run() {
        while (true) {
            delay(intervalMs)
            if (!isAuthenticated() || !isInHousehold()) continue
            refreshHousehold()
            if (isInHousehold()) scheduler.requestImmediateSync()
        }
    }

    companion object {
        const val DEFAULT_INTERVAL_MS: Long = 30_000L
    }
}
