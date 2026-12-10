package com.example.playback

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.data.local.PlaybackPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class AudioOutputType {
    PHONE_SPEAKER,
    WIRED_HEADSET,
    USB_AUDIO,
    BLUETOOTH_AUDIO,
    CAR_AUDIO,
    HEARING_AID,
    OTHER
}

data class AudioOutputDevice(
    val id: String,
    val name: String,
    val type: AudioOutputType,
    val isActive: Boolean = false,
    val batteryPercent: Int? = null,
    val savedVolumePercent: Int? = null,
    val address: String? = null
) {
    val isExternal: Boolean
        get() = type != AudioOutputType.PHONE_SPEAKER

    val isBluetooth: Boolean
        get() = type == AudioOutputType.BLUETOOTH_AUDIO ||
            type == AudioOutputType.CAR_AUDIO ||
            type == AudioOutputType.HEARING_AID

    val routeSubtitle: String
        get() = when (type) {
            AudioOutputType.PHONE_SPEAKER -> "Built-in Speaker"
            AudioOutputType.WIRED_HEADSET -> "Wired Audio"
            AudioOutputType.USB_AUDIO -> "USB Audio"
            AudioOutputType.BLUETOOTH_AUDIO -> "Bluetooth Audio"
            AudioOutputType.CAR_AUDIO -> "Car Audio"
            AudioOutputType.HEARING_AID -> "Hearing Aid"
            AudioOutputType.OTHER -> "Audio Output"
        }
}

data class AudioOutputUiState(
    val activeDevice: AudioOutputDevice = AudioOutputDevice(
        id = "phone_speaker",
        name = "Phone Speaker",
        type = AudioOutputType.PHONE_SPEAKER,
        isActive = true
    ),
    val pairedBluetoothDevices: List<AudioOutputDevice> = emptyList(),
    val volumePercent: Int = 50,
    val isMuted: Boolean = false,
    val hasBluetoothConnectPermission: Boolean = false,
    val isBluetoothEnabled: Boolean = false
)

/**
 * Observes live Android audio routing (zero permissions required via [AudioManager]),
 * system media volume, optional paired Bluetooth audio devices & battery percentages
 * (when `BLUETOOTH_CONNECT` is granted on Android 12+), and per-device remembered volume.
 */
class AudioOutputController(
    private val context: Context,
    private val preferences: PlaybackPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val batteryCacheByAddress = mutableMapOf<String, Int>()
    private var rememberBluetoothVolume: Boolean = false
    private var savedDeviceVolumes: Map<String, Int> = emptyMap()
    private var lastAppliedVolumeDeviceId: String? = null
    private var lastNonZeroVolumePercent: Int = 50

    private val _uiState = MutableStateFlow(AudioOutputUiState())
    val uiState: StateFlow<AudioOutputUiState> = _uiState.asStateFlow()

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshAll(allowAutoVolumeRestore = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshAll(allowAutoVolumeRestore = true)
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_VOLUME_CHANGED -> refreshVolumeOnly()
                ACTION_BATTERY_LEVEL_CHANGED -> {
                    val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                    if (device != null && level in 0..100) {
                        batteryCacheByAddress[device.address] = level
                    }
                    refreshAll(allowAutoVolumeRestore = false)
                }
                BluetoothAdapter.ACTION_STATE_CHANGED,
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    refreshAll(allowAutoVolumeRestore = true)
                }
            }
        }
    }

    init {
        scope.launch {
            preferences.settingsFlow.collect { settings ->
                rememberBluetoothVolume = settings.rememberBluetoothVolume
                savedDeviceVolumes = settings.deviceVolumes
                refreshAll(allowAutoVolumeRestore = false)
            }
        }

        runCatching {
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
        }

        val filter = IntentFilter().apply {
            addAction(ACTION_VOLUME_CHANGED)
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                systemReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
        }

        refreshAll(allowAutoVolumeRestore = false)
    }

    fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun onPermissionResult() {
        refreshAll(allowAutoVolumeRestore = false)
    }

    fun refreshDevices() {
        refreshAll(allowAutoVolumeRestore = false)
    }

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val targetIndex = ((clamped / 100f) * maxVol).roundToInt().coerceIn(0, maxVol)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetIndex, 0)
        }
        if (clamped > 0) lastNonZeroVolumePercent = clamped
        _uiState.update { it.copy(volumePercent = clamped, isMuted = clamped == 0) }

        val active = _uiState.value.activeDevice
        if (rememberBluetoothVolume && active.isBluetooth) {
            scope.launch {
                preferences.setDeviceVolume(active.id, clamped)
            }
        }
    }

    fun toggleMute() {
        val current = _uiState.value
        if (current.isMuted || current.volumePercent == 0) {
            setVolumePercent(lastNonZeroVolumePercent.coerceIn(15, 100))
        } else {
            lastNonZeroVolumePercent = current.volumePercent
            setVolumePercent(0)
        }
    }

    private fun refreshVolumeOnly() {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        val pct = ((curVol.toFloat() / maxVol.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        if (pct > 0) lastNonZeroVolumePercent = pct
        _uiState.update { it.copy(volumePercent = pct, isMuted = pct == 0) }
    }

    @SuppressLint("MissingPermission")
    private fun refreshAll(allowAutoVolumeRestore: Boolean) {
        val hasBtPerm = hasBluetoothPermission()
        val adapter = runCatching { bluetoothManager?.adapter }.getOrNull()
        val btEnabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false)

        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        val volPct = ((curVol.toFloat() / maxVol.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        if (volPct > 0) lastNonZeroVolumePercent = volPct

        // 1. Detect active output route via AudioManager (zero permissions required)
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        }.getOrDefault(emptyList())

        val detectedActive = pickPrimaryOutputDevice(outputs)

        // 2. Enumerate paired Bluetooth audio devices if permitted
        val pairedList = if (hasBtPerm && btEnabled && adapter != null) {
            buildPairedBluetoothDevices(adapter, detectedActive)
        } else {
            emptyList()
        }

        // Enrich active device with battery & address from matched BluetoothDevice if available
        val matchedPaired = pairedList.firstOrNull { it.isActive }
        val activeDevice = if (matchedPaired != null && detectedActive.isBluetooth) {
            detectedActive.copy(
                id = matchedPaired.id,
                name = matchedPaired.name.ifBlank { detectedActive.name },
                type = matchedPaired.type,
                batteryPercent = matchedPaired.batteryPercent,
                savedVolumePercent = savedDeviceVolumes[matchedPaired.id],
                address = matchedPaired.address
            )
        } else {
            detectedActive.copy(
                savedVolumePercent = savedDeviceVolumes[detectedActive.id]
            )
        }

        _uiState.value = AudioOutputUiState(
            activeDevice = activeDevice,
            pairedBluetoothDevices = pairedList,
            volumePercent = volPct,
            isMuted = volPct == 0,
            hasBluetoothConnectPermission = hasBtPerm,
            isBluetoothEnabled = btEnabled
        )

        // 3. Auto-restore remembered volume when switching onto a Bluetooth device
        if (allowAutoVolumeRestore && rememberBluetoothVolume && activeDevice.isBluetooth) {
            if (lastAppliedVolumeDeviceId != activeDevice.id) {
                lastAppliedVolumeDeviceId = activeDevice.id
                val remembered = savedDeviceVolumes[activeDevice.id]
                if (remembered != null && remembered != volPct) {
                    setVolumePercent(remembered)
                }
            }
        } else if (!activeDevice.isBluetooth) {
            lastAppliedVolumeDeviceId = null
        }
    }

    private fun pickPrimaryOutputDevice(outputs: List<AudioDeviceInfo>): AudioOutputDevice {
        // Priority: Bluetooth A2DP / BLE Audio / Hearing Aid > USB > Wired > SCO > Speaker
        val ranked = outputs.sortedBy { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLE_SPEAKER,
                AudioDeviceInfo.TYPE_BLE_BROADCAST -> 0
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 1
                AudioDeviceInfo.TYPE_HEARING_AID -> 2
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_USB_DEVICE -> 3
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> 4
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> 5
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 8
                else -> 9
            }
        }

        val primary = ranked.firstOrNull {
            it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE &&
                it.type != AudioDeviceInfo.TYPE_TELEPHONY
        } ?: return AudioOutputDevice(
            id = "phone_speaker",
            name = "Phone Speaker",
            type = AudioOutputType.PHONE_SPEAKER,
            isActive = true
        )

        val mappedType = when (primary.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST -> AudioOutputType.BLUETOOTH_AUDIO
            AudioDeviceInfo.TYPE_HEARING_AID -> AudioOutputType.HEARING_AID
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> AudioOutputType.WIRED_HEADSET
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE -> AudioOutputType.USB_AUDIO
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioOutputType.PHONE_SPEAKER
            else -> AudioOutputType.OTHER
        }

        val rawName = primary.productName?.toString()?.trim().orEmpty()
        val displayName = when {
            mappedType == AudioOutputType.PHONE_SPEAKER -> "Phone Speaker"
            rawName.isNotBlank() && !rawName.equals(Build.MODEL, ignoreCase = true) -> rawName
            mappedType == AudioOutputType.WIRED_HEADSET -> "Wired Headphones"
            mappedType == AudioOutputType.USB_AUDIO -> "USB Audio DAC"
            mappedType == AudioOutputType.BLUETOOTH_AUDIO -> "Bluetooth Audio"
            mappedType == AudioOutputType.HEARING_AID -> "Hearing Aid"
            else -> "Audio Output"
        }

        val deviceAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            primary.address.takeIf { it.isNotBlank() }
        } else null

        val stableId = deviceAddress ?: "${mappedType.name.lowercase()}_${displayName.lowercase()}"
        return AudioOutputDevice(
            id = stableId,
            name = displayName,
            type = mappedType,
            isActive = true,
            batteryPercent = deviceAddress?.let { batteryCacheByAddress[it] },
            address = deviceAddress
        )
    }

    @SuppressLint("MissingPermission")
    private fun buildPairedBluetoothDevices(
        adapter: BluetoothAdapter,
        activeRoute: AudioOutputDevice
    ): List<AudioOutputDevice> {
        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val a2dpConnected = runCatching {
            bluetoothManager?.getConnectedDevices(BluetoothProfile.GATT).orEmpty()
                .mapTo(mutableSetOf()) { it.address }
        }.getOrDefault(emptySet())

        return bonded
            .filter { device -> isLikelyAudioBluetoothDevice(device) }
            .map { device ->
                val name = runCatching { device.name }.getOrNull()?.trim().orEmpty()
                    .ifBlank { "Bluetooth Device" }
                val address = device.address
                val isCar = isCarAudioClass(device)
                val isHearing = device.bluetoothClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET &&
                    name.contains("hearing", ignoreCase = true)
                val type = when {
                    isCar -> AudioOutputType.CAR_AUDIO
                    isHearing -> AudioOutputType.HEARING_AID
                    else -> AudioOutputType.BLUETOOTH_AUDIO
                }
                val matchesActive = activeRoute.isBluetooth && (
                    (!activeRoute.address.isNullOrBlank() && activeRoute.address.equals(address, ignoreCase = true)) ||
                        activeRoute.name.equals(name, ignoreCase = true) ||
                        (a2dpConnected.contains(address) && activeRoute.name == "Bluetooth Audio")
                    )
                val battery = readBluetoothBatteryLevel(device)
                AudioOutputDevice(
                    id = address,
                    name = name,
                    type = type,
                    isActive = matchesActive,
                    batteryPercent = battery,
                    savedVolumePercent = savedDeviceVolumes[address],
                    address = address
                )
            }
            .sortedWith(compareByDescending<AudioOutputDevice> { it.isActive }.thenBy { it.name.lowercase() })
    }

    @SuppressLint("MissingPermission")
    private fun isLikelyAudioBluetoothDevice(device: BluetoothDevice): Boolean {
        val major = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
        if (major == BluetoothClass.Device.Major.AUDIO_VIDEO) return true
        val minor = runCatching { device.bluetoothClass?.deviceClass }.getOrNull()
        if (minor == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES ||
            minor == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ||
            minor == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
            minor == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER ||
            minor == BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO ||
            minor == BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO
        ) return true
        val uuids = runCatching { device.uuids }.getOrNull()
        return uuids?.any {
            val s = it.uuid.toString().lowercase()
            s.startsWith("0000110b") || // A2DP Sink
                s.startsWith("00001108") || // Headset
                s.startsWith("0000111e") || // Handsfree
                s.startsWith("0000184e")    // LE Audio
        } == true
    }

    @SuppressLint("MissingPermission")
    private fun isCarAudioClass(device: BluetoothDevice): Boolean {
        val cls = runCatching { device.bluetoothClass?.deviceClass }.getOrNull()
        val name = runCatching { device.name }.getOrNull().orEmpty().lowercase()
        return cls == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
            name.contains("car") ||
            name.contains("handsfree") ||
            name.contains("myford") ||
            name.contains("honda") ||
            name.contains("toyota") ||
            name.contains("kia") ||
            name.contains("hyundai")
    }

    private fun readBluetoothBatteryLevel(device: BluetoothDevice): Int? {
        batteryCacheByAddress[device.address]?.let { return it }
        val reflected = runCatching {
            val method = device.javaClass.getMethod("getBatteryLevel")
            (method.invoke(device) as? Int)?.takeIf { it in 0..100 }
        }.getOrNull()
        if (reflected != null) {
            batteryCacheByAddress[device.address] = reflected
        }
        return reflected
    }

    companion object {
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        fun openBluetoothSettings(context: Context) {
            runCatching {
                val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }

        fun openSystemOutputOrVolumePanel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val opened = runCatching {
                    val intent = Intent(Settings.Panel.ACTION_VOLUME).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (opened) return
            }
            openBluetoothSettings(context)
        }
    }
}
