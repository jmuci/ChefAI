package com.tenmilelabs.chefai.core.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Observes device connectivity state via [ConnectivityManager] and exposes it
 * as a [StateFlow]. Used by [SyncStatusViewModel] to show an "Offline" indicator
 * when the device has no network connection.
 */
@Singleton
class NetworkMonitor @Inject constructor(
    @ApplicationContext context: Context
) : ConnectivityObserver {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _isOnline = MutableStateFlow(checkCurrentConnectivity())
    override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val validatedNetworks = ValidatedNetworks<Network>()

    // Online means at least one network with validated internet. Tracked per network, because
    // inside onLost ConnectivityManager.activeNetwork can still return the network being lost
    // (QA F4: the header said "Synced" for as long as the device was offline).
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) {
            _isOnline.value = validatedNetworks.remove(network)
            Timber.d("Network lost, isOnline=${_isOnline.value}")
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            val hasInternet =
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            _isOnline.value = validatedNetworks.update(network, hasInternet)
        }
    }

    init {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivityManager.registerNetworkCallback(request, networkCallback)
    }

    private fun checkCurrentConnectivity(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}

/**
 * The networks that currently have validated internet. Each update returns whether any remain,
 * so one network losing (or gaining) validation doesn't decide the answer for the others.
 */
internal class ValidatedNetworks<K : Any> {
    private val networks = mutableSetOf<K>()

    @Synchronized
    fun update(network: K, validated: Boolean): Boolean {
        if (validated) networks += network else networks -= network
        return networks.isNotEmpty()
    }

    @Synchronized
    fun remove(network: K): Boolean {
        networks -= network
        return networks.isNotEmpty()
    }
}
