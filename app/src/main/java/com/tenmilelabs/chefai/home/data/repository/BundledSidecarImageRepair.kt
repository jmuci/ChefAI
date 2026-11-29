package com.tenmilelabs.chefai.home.data.repository

import com.tenmilelabs.chefai.home.data.cache.LayoutCacheDataSource
import com.tenmilelabs.chefai.home.domain.repository.HomeRecipeSidecarRepository
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import javax.inject.Inject

/**
 * Applies the bundled `home.json` sidecar's images to recipes already in Room that have none.
 *
 * The bundled sidecar is only upserted on a first run with no cached or network layout, so a row
 * written from an older APK's sidecar (one that shipped editorial recipes with an empty
 * `imageUrl`) never sees a newer APK's image otherwise, and shows the error placeholder forever.
 * The UPDATE behind [HomeRecipeSidecarRepository.repairImages] only touches image-less rows, so
 * running this on every start is safe and, once repaired, a no-op.
 */
class BundledSidecarImageRepair @Inject constructor(
    private val layoutCacheDataSource: LayoutCacheDataSource,
    private val sidecarRepository: HomeRecipeSidecarRepository,
) {

    suspend operator fun invoke() {
        try {
            val sidecar = layoutCacheDataSource.readBundledLayout().sidecar ?: return
            sidecarRepository.repairImages(sidecar)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Failed to repair recipe images from the bundled sidecar")
        }
    }
}
