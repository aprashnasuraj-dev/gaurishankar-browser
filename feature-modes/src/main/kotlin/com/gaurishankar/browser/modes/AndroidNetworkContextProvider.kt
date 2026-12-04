package com.gaurishankar.browser.modes

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Reads Android network state only; it never probes the network. */
class AndroidNetworkContextProvider(context: Context) {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)

    fun snapshot(): NetworkContext {
        val network = connectivity.activeNetwork
        val capabilities = network?.let(connectivity::getNetworkCapabilities)
        val validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val downstream = capabilities?.linkDownstreamBandwidthKbps?.takeIf { it > 0 }
        return NetworkContext(
            metered = connectivity.isActiveNetworkMetered,
            dataSaverEnabled = dataSaverEnabled(),
            validated = validated,
            estimatedDownKbps = downstream,
        )
    }

    private fun dataSaverEnabled(): Boolean =
        connectivity.restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED
}
