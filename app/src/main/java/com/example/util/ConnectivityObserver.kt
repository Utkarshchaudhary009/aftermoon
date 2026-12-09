package com.example.util

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live reactive internet connectivity monitor backed by Android's ConnectivityManager.
 * Uses only the normal install-time ACCESS_NETWORK_STATE permission (zero runtime prompts).
 */
class ConnectivityObserver(context: Context) {

    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _isOnline = MutableStateFlow(checkCurrentConnectivity())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isOnline.value = checkCurrentConnectivity()
        }

        override fun onLost(network: Network) {
            _isOnline.value = checkCurrentConnectivity()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            _isOnline.value = hasValidatedInternet(networkCapabilities)
        }

        override fun onUnavailable() {
            _isOnline.value = false
        }
    }

    init {
        runCatching {
            connectivityManager?.registerDefaultNetworkCallback(networkCallback)
        }
    }

    fun isCurrentlyOnline(): Boolean {
        val current = checkCurrentConnectivity()
        if (_isOnline.value != current) {
            _isOnline.value = current
        }
        return current
    }

    private fun checkCurrentConnectivity(): Boolean {
        val cm = connectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return hasValidatedInternet(caps)
    }

    private fun hasValidatedInternet(caps: NetworkCapabilities): Boolean {
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val hasTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        if (!hasInternet || !hasTransport) return false
        // Check VALIDATED on real networks so captive/no-route Wi-Fi is detected accurately
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    companion object {
        /**
         * Opens Android's native quick Internet Connectivity Panel (Android 10+) so users
         * can toggle Wi-Fi or Mobile Data right over AfterLife, with graceful fallback to
         * system wireless settings on older devices.
         */
        fun openInternetSettings(context: Context) {
            val candidates = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
                }
                add(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                add(Intent(Settings.ACTION_WIFI_SETTINGS))
                add(Intent(Settings.ACTION_SETTINGS))
            }
            for (intent in candidates) {
                val started = runCatching {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (started) return
            }
        }
    }
}
