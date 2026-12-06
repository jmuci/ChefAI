package com.tenmilelabs.chefai

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.tenmilelabs.chefai.auth.domain.SessionManager
import com.tenmilelabs.chefai.auth.domain.model.UserSession
import com.tenmilelabs.chefai.core.data.sync.HouseholdForegroundSync
import com.tenmilelabs.chefai.core.data.sync.SyncScheduler
import com.tenmilelabs.chefai.core.di.ApplicationScope
import com.tenmilelabs.chefai.household.domain.repository.HouseholdRepository
import com.tenmilelabs.chefai.home.data.repository.BundledSidecarImageRepair
import com.tenmilelabs.chefai.recipes.data.local.MissingRecipeImageRepair
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import timber.log.Timber.DebugTree
import javax.inject.Inject

/**
 * Custom Application class for ChefAI.
 * Sets up Timber logging, Coil ImageLoader, WorkManager via Hilt DI,
 * and foreground sync triggering via ProcessLifecycleOwner.
 */
@HiltAndroidApp
class ChefAIApplication : Application(), SingletonImageLoader.Factory, Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var syncScheduler: SyncScheduler
    @Inject lateinit var sessionManager: SessionManager
    @Inject lateinit var householdRepository: HouseholdRepository
    @Inject lateinit var missingRecipeImageRepair: MissingRecipeImageRepair
    @Inject lateinit var bundledSidecarImageRepair: BundledSidecarImageRepair
    @Inject @field:ApplicationScope lateinit var applicationScope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ImageLoaderEntryPoint {
        fun imageLoader(): ImageLoader
    }

    override fun onCreate() {
        super.onCreate()
        // Initialize Timber for debug logging
        if (BuildConfig.DEBUG) {
            Timber.plant(DebugTree())
        }

        // Rows restored from a backup (or left by an interrupted wipe) can point at image files
        // that no longer exist; clear them so the UI falls back to the remote URL.
        applicationScope.launch { missingRecipeImageRepair() }
        // Rows saved from an older bundled home sidecar may have no image; give them the current one.
        applicationScope.launch { bundledSidecarImageRepair() }

        // Trigger immediate sync when app comes to foreground
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    if (sessionManager.userSession.value is UserSession.Authenticated) {
                        Timber.d("App foregrounded — requesting immediate sync")
                        syncScheduler.requestImmediateSync()
                    }
                }
            }
        )

        // Household members pull each other's plans and ticks only while the app is in front.
        val householdSync = HouseholdForegroundSync(
            scheduler = syncScheduler,
            isAuthenticated = { sessionManager.userSession.value is UserSession.Authenticated },
            isInHousehold = { householdRepository.observeMyHousehold().first() != null },
            // A failed refresh (offline) keeps the cached household; the sync still runs.
            refreshHousehold = {
                householdRepository.refresh().onFailure { Timber.d(it, "Household refresh failed") }
            },
        )
        ProcessLifecycleOwner.get().lifecycleScope.launch {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                householdSync.run()
            }
        }
    }

    /**
     * Returns the ImageLoader provided by Hilt DI.
     * Uses EntryPoint to ensure the ImageLoader is available even before field injection.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val entryPoint = EntryPointAccessors.fromApplication(
            this, // Use 'this' Application instance, not the context parameter
            ImageLoaderEntryPoint::class.java
        )
        val loader = entryPoint.imageLoader()
        Timber.d("Providing ImageLoader to Coil: $loader")
        return loader
    }
}