package space.ondavi.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.content.edit
import androidx.core.content.getSystemService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class NetworkState(val forcedOffline: Boolean, val connected: Boolean, val unmetered: Boolean = false) {
    val offline: Boolean get() = forcedOffline || !connected
}

internal class NetworkMode private constructor(context: Context) {
    private val preferences = context.getSharedPreferences("network_mode", Context.MODE_PRIVATE)
    private val connectivity = requireNotNull(context.getSystemService<ConnectivityManager>())
    private val initial = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
    private val values = MutableStateFlow(
        NetworkState(
            preferences.getBoolean("forced_offline", false),
            initial.validated(),
            initial.unmetered()
        )
    )
    val state = values.asStateFlow()

    init {
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            private var current = connectivity.activeNetwork

            override fun onAvailable(network: Network) {
                current = network
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (network == current) values.update {
                    it.copy(connected = capabilities.validated(), unmetered = capabilities.unmetered())
                }
            }

            override fun onLost(network: Network) {
                if (network != current) return
                current = null
                values.update { it.copy(connected = false, unmetered = false) }
            }
        })
    }

    fun setForcedOffline(enabled: Boolean) {
        preferences.edit { putBoolean("forced_offline", enabled) }
        values.update { it.copy(forcedOffline = enabled) }
    }

    companion object {
        @Volatile private var instance: NetworkMode? = null

        fun get(context: Context): NetworkMode = instance ?: synchronized(this) {
            instance ?: NetworkMode(context.applicationContext).also { instance = it }
        }
    }
}

private fun NetworkCapabilities?.validated(): Boolean =
    this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

private fun NetworkCapabilities?.unmetered(): Boolean =
    this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
