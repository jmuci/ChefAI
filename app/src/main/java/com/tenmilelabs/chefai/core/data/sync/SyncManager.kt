package com.tenmilelabs.chefai.core.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.tenmilelabs.chefai.core.data.sync.worker.SyncWorker
import com.tenmilelabs.chefai.recipes.data.worker.RecipeImageBackfillWorker
import com.tenmilelabs.chefai.recipes.data.worker.RecipeImageUploadWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val PERIODIC_SYNC_INTERVAL = 1440L  // 24 hours in minutes
private const val BACKOFF_DELAY_SECONDS = 30L
private const val BOOKMARK_SYNC_DELAY_SECONDS = 5L

@Singleton
class SyncManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val syncStatusHolder: SyncStatusHolder
) : SyncScheduler {
    companion object {
        const val SYNC_WORK_NAME = "recipe_sync"
        const val PERIODIC_SYNC_WORK_NAME = "recipe_periodic_sync"
        const val IMAGE_BACKFILL_WORK_NAME = "recipe_image_backfill"
        const val IMAGE_UPLOAD_WORK_NAME = "recipe_image_upload"
    }

    val syncStatus: StateFlow<SyncStatus> get() = syncStatusHolder.syncStatus

    /**
     * Enqueue a one-time sync immediately (e.g., on app foreground, after login).
     * Uses KEEP policy to avoid stacking duplicate requests.
     */
    override fun requestImmediateSync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(connectedConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(SYNC_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Enqueue a sync immediately, replacing any queued (but not yet running) work.
     * Used for user-initiated pull-to-refresh so the request is never silently ignored.
     */
    override fun requestManualSync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(connectedConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(SYNC_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Enqueue a debounced sync after a local mutation.
     * 5-second delay allows batching multiple rapid mutations into one sync cycle.
     * Uses KEEP policy so rapid mutations don't stack requests.
     */
    override fun requestMutationSync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(connectedConstraints())
            .setInitialDelay(5, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(SYNC_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Appended to the running sync rather than KEEP'd, which would drop it, or REPLACE'd, which
     * would cancel the run that is asking. Same debounce as [requestMutationSync].
     */
    override fun requestFollowUpSync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(connectedConstraints())
            .setInitialDelay(5, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(SYNC_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /**
     * Enqueue a bookmark-specific sync with a short delay, using REPLACE policy.
     * Each call resets the delay window — rapid bookmark events within the delay window
     * are coalesced into a single sync. "Almost immediate" for the first action.
     */
    override fun requestBookmarkSync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(connectedConstraints())
            .setInitialDelay(BOOKMARK_SYNC_DELAY_SECONDS, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(SYNC_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Schedule periodic sync approximately every 24 hours.
     * Only runs when device is charging and has network connectivity.
     */
    override fun schedulePeriodicSync() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIODIC_SYNC_INTERVAL, TimeUnit.MINUTES)
            .setConstraints(periodicSyncConstraints())
            // Every caller also requests an immediate sync. Without a delay a newly scheduled
            // periodic (after login, since logout cancels it) runs its first period at once, as a
            // second full pull alongside that sync (QA F6).
            .setInitialDelay(PERIODIC_SYNC_INTERVAL, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(
                PERIODIC_SYNC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
    }

    /**
     * Enqueue a sweep for recipe images missing on this device.
     * KEEP, so a sync finishing while a sweep is already queued doesn't stack requests.
     */
    override fun scheduleImageBackfill() {
        val request = OneTimeWorkRequestBuilder<RecipeImageBackfillWorker>()
            .setConstraints(imageBackfillConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(IMAGE_BACKFILL_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Enqueue a sweep sending recipe images the backend doesn't have yet.
     * KEEP, so a sync finishing while a sweep is already queued doesn't stack requests.
     */
    override fun scheduleImageUpload() {
        val request = OneTimeWorkRequestBuilder<RecipeImageUploadWorker>()
            .setConstraints(imageUploadConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(IMAGE_UPLOAD_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Cancel all sync work (e.g., on logout).
     */
    override fun cancelAllSync() {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(SYNC_WORK_NAME)
        wm.cancelUniqueWork(PERIODIC_SYNC_WORK_NAME)
        wm.cancelUniqueWork(IMAGE_BACKFILL_WORK_NAME)
        wm.cancelUniqueWork(IMAGE_UPLOAD_WORK_NAME)
    }

    private fun connectedConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    private fun periodicSyncConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresCharging(true)
        .build()

    /**
     * Stricter than every other constraint here. Backfill downloads whole images — up to
     * `MAX_IMAGE_BYTES` each — and escalates to a `WebView` for the bot-walled ones, so it waits for
     * a charger and a network the user isn't paying by the megabyte for.
     */
    private fun imageBackfillConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresCharging(true)
        .build()

    /**
     * Unmetered like the backfill, but deliberately *not* charging-only.
     *
     * Backfill can afford to wait for a charger — it re-derives images that already exist elsewhere,
     * some of them behind a `WebView`. An upload is a single request of a few hundred kilobytes, and
     * a user-taken photo has no copy anywhere until it completes, so making it wait for a charger
     * would extend exactly the window this feature exists to close.
     */
    private fun imageUploadConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .build()
}
