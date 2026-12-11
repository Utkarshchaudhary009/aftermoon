package com.example.data.jam

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Zero-permission local Wi-Fi Jam discovery (Apple AirDrop / SharePlay feel) powered by
 * Android's built-in NsdManager (DNS-SD / mDNS) with proper MulticastLock lifecycle cleanup.
 *
 * Host encodes the 6-character Jam code and sanitized first name directly inside the DNS-SD
 * service label ("ALJ_<CODE>_<NAME>") so nearby friends discover active sessions instantaneously
 * without needing extra port resolution roundtrips or Bluetooth/Location runtime prompts.
 */
class NearbyJamDiscoveryManager(context: Context) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        runCatching { appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager }.getOrNull()
    private val wifiManager: WifiManager? =
        runCatching { appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager }.getOrNull()

    private var multicastLock: WifiManager.MulticastLock? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var activeBroadcastCode: String? = null

    private val _nearbyJams = MutableStateFlow<List<NearbyJamBeacon>>(emptyList())
    val nearbyJams: StateFlow<List<NearbyJamBeacon>> = _nearbyJams.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _isBroadcasting = MutableStateFlow(false)
    val isBroadcasting: StateFlow<Boolean> = _isBroadcasting.asStateFlow()

    @Synchronized
    fun startBroadcasting(jamCode: String, hostName: String) {
        val manager = nsdManager ?: return
        val normalizedCode = jamCode.trim().uppercase().take(6)
        if (normalizedCode.length != 6) return
        if (activeBroadcastCode == normalizedCode && _isBroadcasting.value) return

        stopBroadcasting()
        acquireMulticastLock()

        val safeHost = hostName
            .trim()
            .substringBefore(" ")
            .filter { it.isLetterOrDigit() }
            .take(16)
            .ifBlank { "Host" }

        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "${SERVICE_PREFIX}_${normalizedCode}_${safeHost}"
            serviceType = SERVICE_TYPE
            port = DUMMY_NSD_PORT
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                activeBroadcastCode = normalizedCode
                _isBroadcasting.value = true
                Log.d(TAG, "Nearby Jam broadcast registered: ${info.serviceName}")
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "Nearby Jam broadcast failed (code=$errorCode)")
                activeBroadcastCode = null
                _isBroadcasting.value = false
                releaseMulticastLockIfIdle()
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {
                activeBroadcastCode = null
                _isBroadcasting.value = false
                releaseMulticastLockIfIdle()
            }

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                activeBroadcastCode = null
                _isBroadcasting.value = false
                releaseMulticastLockIfIdle()
            }
        }

        registrationListener = listener
        runCatching {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { err ->
            Log.w(TAG, "Unable to register Nearby Jam NSD service: ${err.message}")
            registrationListener = null
            _isBroadcasting.value = false
            releaseMulticastLockIfIdle()
        }
    }

    @Synchronized
    fun stopBroadcasting() {
        val manager = nsdManager
        val listener = registrationListener
        registrationListener = null
        activeBroadcastCode = null
        _isBroadcasting.value = false
        if (manager != null && listener != null) {
            runCatching { manager.unregisterService(listener) }
        }
        releaseMulticastLockIfIdle()
    }

    @Synchronized
    fun startDiscovery(excludeJamCode: String? = null) {
        val manager = nsdManager ?: return
        if (_isScanning.value && discoveryListener != null) return

        stopDiscovery()
        acquireMulticastLock()
        _nearbyJams.value = emptyList()

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _isScanning.value = true
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                val beacon = parseBeacon(service.serviceName) ?: return
                if (!excludeJamCode.isNullOrBlank() &&
                    beacon.jamCode.equals(excludeJamCode, ignoreCase = true)
                ) {
                    return
                }
                if (activeBroadcastCode != null &&
                    beacon.jamCode.equals(activeBroadcastCode, ignoreCase = true)
                ) {
                    return
                }
                _nearbyJams.update { existing ->
                    if (existing.any { it.jamCode == beacon.jamCode }) existing
                    else existing + beacon
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val beacon = parseBeacon(service.serviceName)
                _nearbyJams.update { existing ->
                    existing.filterNot {
                        it.serviceName == service.serviceName ||
                            (beacon != null && it.jamCode == beacon.jamCode)
                    }
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _isScanning.value = false
                releaseMulticastLockIfIdle()
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Nearby Jam discovery failed to start (code=$errorCode)")
                _isScanning.value = false
                runCatching { manager.stopServiceDiscovery(this) }
                discoveryListener = null
                releaseMulticastLockIfIdle()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isScanning.value = false
                discoveryListener = null
                releaseMulticastLockIfIdle()
            }
        }

        discoveryListener = listener
        runCatching {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { err ->
            Log.w(TAG, "Unable to start Nearby Jam discovery: ${err.message}")
            discoveryListener = null
            _isScanning.value = false
            releaseMulticastLockIfIdle()
        }
    }

    @Synchronized
    fun stopDiscovery() {
        val manager = nsdManager
        val listener = discoveryListener
        discoveryListener = null
        _isScanning.value = false
        if (manager != null && listener != null) {
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        releaseMulticastLockIfIdle()
    }

    private fun parseBeacon(rawServiceName: String?): NearbyJamBeacon? {
        val name = rawServiceName?.trim().orEmpty()
        if (!name.startsWith("${SERVICE_PREFIX}_")) return null
        val parts = name.split("_")
        if (parts.size < 3) return null
        val code = parts[1].uppercase().take(6)
        if (!CODE_REGEX.matches(code)) return null
        // NsdManager may append " (2)" if duplicate service names existed briefly
        val hostName = parts[2].substringBefore(" ").trim().ifBlank { "Friend" }
        return NearbyJamBeacon(
            jamCode = code,
            hostName = hostName,
            serviceName = name
        )
    }

    private fun acquireMulticastLock() {
        runCatching {
            val lock = multicastLock ?: wifiManager?.createMulticastLock(LOCK_TAG)?.apply {
                setReferenceCounted(false)
            }?.also { multicastLock = it }
            if (lock != null && !lock.isHeld) {
                lock.acquire()
            }
        }
    }

    private fun releaseMulticastLockIfIdle() {
        if (discoveryListener == null && registrationListener == null) {
            runCatching {
                if (multicastLock?.isHeld == true) {
                    multicastLock?.release()
                }
            }
        }
    }

    companion object {
        private const val TAG = "NearbyJamDiscovery"
        private const val SERVICE_TYPE = "_afterlifejam._tcp."
        private const val SERVICE_PREFIX = "ALJ"
        private const val LOCK_TAG = "AfterLifeJamMulticastLock"
        private const val DUMMY_NSD_PORT = 41923
        private val CODE_REGEX = Regex("^[A-Z0-9]{6}$")
    }
}
