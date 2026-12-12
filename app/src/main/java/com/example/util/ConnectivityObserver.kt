package com.example.util

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NetworkQualityTier(val label: String) {
    OFFLINE("Offline"),
    SLOW("Slow network"),
    CELLULAR("Mobile data"),
    FAST_WIFI("Fast Wi-Fi")
}

/**
 * Live reactive internet connectivity & bandwidth-tier monitor backed by Android's ConnectivityManager.
 * Uses only the normal install-time ACCESS_NETWORK_STATE permission (zero runtime prompts).
 */
class ConnectivityObserver(context: Context) {

    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    @Volatile
    private var lastStreamSlowdownAtMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val slowdownExpireRunnable = Runnable { refreshAllStates() }

    private val _isOnline = MutableStateFlow(checkCurrentConnectivity())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isUnmeteredWifi = MutableStateFlow(checkCurrentUnmeteredWifi())
    val isUnmeteredWifi: StateFlow<Boolean> = _isUnmeteredWifi.asStateFlow()

    private val _isSlowNetwork = MutableStateFlow(checkCurrentSlowNetwork())
    val isSlowNetwork: StateFlow<Boolean> = _isSlowNetwork.asStateFlow()

    private val _networkTier = MutableStateFlow(computeCurrentNetworkTier())
    val networkTier: StateFlow<NetworkQualityTier> = _networkTier.asStateFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refreshAllStates()
        }

        override fun onLost(network: Network) {
            refreshAllStates()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            _isOnline.value = hasValidatedInternet(networkCapabilities)
            _isUnmeteredWifi.value = hasUnmeteredWifi(networkCapabilities)
            val slow = isSlowConnection(networkCapabilities) || isInSlowdownCooldown()
            _isSlowNetwork.value = slow
            _networkTier.value = resolveTier(networkCapabilities)
        }

        override fun onUnavailable() {
            _isOnline.value = false
            _isUnmeteredWifi.value = false
            _isSlowNetwork.value = false
            _networkTier.value = NetworkQualityTier.OFFLINE
        }
    }

    init {
        runCatching {
            connectivityManager?.registerDefaultNetworkCallback(networkCallback)
        }
    }

    private fun refreshAllStates() {
        _isOnline.value = checkCurrentConnectivity()
        _isUnmeteredWifi.value = checkCurrentUnmeteredWifi()
        _isSlowNetwork.value = checkCurrentSlowNetwork()
        _networkTier.value = computeCurrentNetworkTier()
    }

    /**
     * Called when an active stream takes unusually long to buffer or stalls repeatedly even on Wi-Fi.
     * Temporarily steps down adaptive streaming quality for 5 minutes so playback stays smooth.
     */
    fun reportStreamSlowdown() {
        lastStreamSlowdownAtMs = System.currentTimeMillis()
        mainHandler.removeCallbacks(slowdownExpireRunnable)
        mainHandler.postDelayed(slowdownExpireRunnable, SLOWDOWN_COOLDOWN_MS + 250L)
        refreshAllStates()
    }

    private fun isInSlowdownCooldown(): Boolean {
        val ts = lastStreamSlowdownAtMs
        return ts > 0L && (System.currentTimeMillis() - ts) < SLOWDOWN_COOLDOWN_MS
    }

    fun isCurrentlyOnline(): Boolean {
        val current = checkCurrentConnectivity()
        if (_isOnline.value != current) {
            _isOnline.value = current
        }
        return current
    }

    fun isCurrentlyOnUnmeteredWifi(): Boolean {
        val current = checkCurrentUnmeteredWifi()
        if (_isUnmeteredWifi.value != current) {
            _isUnmeteredWifi.value = current
        }
        return current
    }

    fun isCurrentlySlowNetwork(): Boolean {
        val current = checkCurrentSlowNetwork()
        if (_isSlowNetwork.value != current) {
            _isSlowNetwork.value = current
        }
        return current
    }

    fun currentNetworkTier(): NetworkQualityTier {
        val current = computeCurrentNetworkTier()
        if (_networkTier.value != current) {
            _networkTier.value = current
        }
        return current
    }

    private fun checkCurrentConnectivity(): Boolean {
        val cm = connectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return hasValidatedInternet(caps)
    }

    private fun checkCurrentUnmeteredWifi(): Boolean {
        val cm = connectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return hasUnmeteredWifi(caps)
    }

    private fun checkCurrentSlowNetwork(): Boolean {
        val cm = connectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return isSlowConnection(caps) || (hasValidatedInternet(caps) && isInSlowdownCooldown())
    }

    private fun computeCurrentNetworkTier(): NetworkQualityTier {
        val cm = connectivityManager ?: return NetworkQualityTier.OFFLINE
        val activeNetwork = cm.activeNetwork ?: return NetworkQualityTier.OFFLINE
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return NetworkQualityTier.OFFLINE
        return resolveTier(caps)
    }

    private fun resolveTier(caps: NetworkCapabilities): NetworkQualityTier {
        if (!hasValidatedInternet(caps)) return NetworkQualityTier.OFFLINE
        if (isSlowConnection(caps) || isInSlowdownCooldown()) return NetworkQualityTier.SLOW
        val downKbps = caps.linkDownstreamBandwidthKbps
        val isFastUnmetered = (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            (downKbps <= 0 || downKbps >= 15_000)
        return if (isFastUnmetered) NetworkQualityTier.FAST_WIFI else NetworkQualityTier.CELLULAR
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

    private fun hasUnmeteredWifi(caps: NetworkCapabilities): Boolean {
        if (!hasValidatedInternet(caps)) return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun isSlowConnection(caps: NetworkCapabilities): Boolean {
        if (!hasValidatedInternet(caps)) return false
        val downKbps = caps.linkDownstreamBandwidthKbps
        if (downKbps in 1..2_000) return true
        val isMeteredCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return isMeteredCellular && downKbps in 1..3_500
    }

    companion object {
        private const val SLOWDOWN_COOLDOWN_MS = 5L * 60L * 1000L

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
