package com.example.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors Wi-Fi <-> Cellular transitions and triggers ICE restart + signaling reconnection
 * when the underlying network interface changes.
 */
class NetworkMonitor(
    context: Context,
    private val onNetworkChanged: (networkType: String) -> Unit
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _networkType = MutableStateFlow(currentNetworkType())
    val networkType: StateFlow<String> = _networkType.asStateFlow()

    private val _isOnline = MutableStateFlow(checkOnline())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val type = currentNetworkType()
            val changed = type != _networkType.value
            _networkType.value = type
            _isOnline.value = true
            if (changed) onNetworkChanged(type)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val type = capsToLabel(caps)
            val changed = type != _networkType.value
            _networkType.value = type
            _isOnline.value = true
            if (changed) onNetworkChanged(type)
        }

        override fun onLost(network: Network) {
            _isOnline.value = checkOnline()
            _networkType.value = currentNetworkType()
        }
    }

    fun start() {
        if (registered) return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            connectivityManager.registerNetworkCallback(request, callback)
            registered = true
        }
    }

    fun stop() {
        if (!registered) return
        runCatching { connectivityManager.unregisterNetworkCallback(callback) }
        registered = false
    }

    private fun checkOnline(): Boolean {
        val active = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun currentNetworkType(): String {
        val active = connectivityManager.activeNetwork ?: return "Offline"
        val caps = connectivityManager.getNetworkCapabilities(active) ?: return "Offline"
        return capsToLabel(caps)
    }

    private fun capsToLabel(caps: NetworkCapabilities): String = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
        else -> "Connected"
    }
}
