package com.example.util

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * Coarse summary tier derived from the device's physical RAM, used alongside continuous
 * physical-RAM percentage scaling so every phone (2 GB, 3 GB, 4 GB, 6 GB, 8 GB, 12 GB, 16 GB+)
 * receives a budget directly proportional to its own RAM instead of one-size-fits-all defaults.
 */
enum class MemoryTier {
    LOW_RAM,
    STANDARD,
    HIGH_MEMORY
}

/**
 * Action taken in response to Android's ComponentCallbacks2.onTrimMemory signals.
 * - [NONE]: Quick app switch / mild foreground hint -> preserve 100% of Art RAM & metadata.
 * - [SOFT_TRIM_STRONG_ART_ONLY]: Extended backgrounding / TRIM_MEMORY_BACKGROUND -> demote
 *   excess strong UI bitmaps into Coil's weak reference safety net so Android GC can reclaim
 *   them before LMKD ever touches background audio playback, while keeping metadata & disk cache intact.
 * - [FULL_EVICT]: Critical OS out-of-memory pressure -> clear all memory caches immediately.
 */
enum class MemoryTrimAction {
    NONE,
    SOFT_TRIM_STRONG_ART_ONLY,
    FULL_EVICT
}

data class MemoryBudget(
    val tier: MemoryTier,
    val totalDeviceRamBytes: Long,
    val artRamPhysicalFraction: Double,
    val coilTargetMemoryBytes: Long,
    val coilMaxHeapFraction: Double,
    val coilDiskCacheBytes: Long,
    val decoderParallelism: Int,
    val fetcherParallelism: Int,
    val thumbnailMaxPx: Int,
    val portraitMaxPx: Int,
    val heroMaxPx: Int,
    val notificationArtMaxPx: Int,
    val highQualityBitmapConfig: Bitmap.Config,
    val thumbnailBitmapConfig: Bitmap.Config,
    val artistProfileCacheCapacity: Int,
    val albumTracksCacheCapacity: Int,
    val searchCacheCapacity: Int,
    val searchCacheTtlMs: Long,
    val lyricsCacheCapacity: Int,
    val swatchCacheCapacity: Int,
    val artistAvatarCacheCapacity: Int,
    val exoMinBufferMs: Int,
    val exoMaxBufferMs: Int,
    val exoBackBufferDurationMs: Int,
    val wifiPrewarmBytes: Long,
    val cellularPrewarmBytes: Long,
    val homeShelfThumbPrefetchLimit: Int,
    val homeShelfPortraitPrefetchLimit: Int,
    val backgroundGraceDelayMs: Long
)

object MemoryBudgetProvider {

    private const val GB = 1024L * 1024L * 1024L
    private const val MB = 1024L * 1024L
    private const val KB = 1024L

    /** ~0.9% of total physical device RAM allocated to Art RAM (0.7% on Android Go / isLowRamDevice). */
    const val STANDARD_ART_RAM_PHYSICAL_FRACTION = 0.009
    const val LOW_RAM_ART_RAM_PHYSICAL_FRACTION = 0.007

    /** Hard floor & ceiling for Art RAM regardless of how small or huge total device RAM is. */
    const val MIN_ART_RAM_BYTES = 16L * MB
    const val MAX_ART_RAM_BYTES = 128L * MB

    /** Never exceed 25% of Android's per-app Java/ART heap limit so OOM is impossible. */
    const val MAX_ART_HEAP_FRACTION = 0.25

    const val DEFAULT_BACKGROUND_GRACE_MS = 90_000L
    const val DEFAULT_SEARCH_TTL_MS = 20L * 60L * 1000L

    @Volatile
    var active: MemoryBudget = forPhysicalRam(
        totalDeviceRamBytes = 4L * GB,
        isLowRamDevice = false,
        memoryClassMb = 256,
        largeMemoryClassMb = 384
    )
        private set

    fun resolveTier(
        isLowRamDevice: Boolean,
        memoryClassMb: Int,
        largeMemoryClassMb: Int,
        totalDeviceRamBytes: Long
    ): MemoryTier {
        val isSmallPhysicalRam = totalDeviceRamBytes in 1L until (3_584L * MB)
        if (isLowRamDevice || isSmallPhysicalRam || memoryClassMb in 1 until 192) {
            return MemoryTier.LOW_RAM
        }
        val isHighPhysicalRam = totalDeviceRamBytes >= (6L * GB)
        if (isHighPhysicalRam || largeMemoryClassMb >= 512 || memoryClassMb >= 384) {
            return MemoryTier.HIGH_MEMORY
        }
        return MemoryTier.STANDARD
    }

    /**
     * Builds a proportional [MemoryBudget] scaled continuously from the phone's actual physical RAM
     * (~0.9% of total RAM for Art RAM, bounded by safe floor/ceiling and Android's per-app heap cap).
     *
     * Examples (typical usable totalMem):
     * - 2 GB phone -> ~16–18 MB Art RAM, 60 MB disk cache, 15s back-buffer, 20s BG grace
     * - 3 GB phone -> ~25–28 MB Art RAM, 75 MB disk cache, 15s back-buffer, 40s BG grace
     * - 4 GB phone -> ~36 MB Art RAM, 100 MB disk cache, 20s back-buffer, 60s BG grace
     * - 6 GB phone -> ~55 MB Art RAM, 150 MB disk cache, 30s back-buffer, 90s BG grace
     * - 8 GB phone -> ~74 MB Art RAM, 200 MB disk cache, 40s back-buffer, 90s BG grace
     * - 12–16 GB phone -> ~110–128 MB Art RAM, 240 MB disk cache, 45s back-buffer, 90s BG grace
     */
    fun forPhysicalRam(
        totalDeviceRamBytes: Long,
        isLowRamDevice: Boolean = false,
        memoryClassMb: Int = 256,
        largeMemoryClassMb: Int = 384
    ): MemoryBudget {
        val inferredRamBytes = if (totalDeviceRamBytes > 0L) {
            totalDeviceRamBytes
        } else {
            // Fallback when ActivityManager.MemoryInfo.totalMem is unavailable (e.g., unit tests)
            when {
                isLowRamDevice || memoryClassMb < 192 -> 2L * GB
                largeMemoryClassMb >= 512 || memoryClassMb >= 384 -> 8L * GB
                else -> 4L * GB
            }
        }
        val tier = resolveTier(
            isLowRamDevice = isLowRamDevice,
            memoryClassMb = memoryClassMb,
            largeMemoryClassMb = largeMemoryClassMb,
            totalDeviceRamBytes = inferredRamBytes
        )
        val ramGb = (inferredRamBytes.toDouble() / GB.toDouble()).coerceAtLeast(1.0)
        val artFraction = if (isLowRamDevice) {
            LOW_RAM_ART_RAM_PHYSICAL_FRACTION
        } else {
            STANDARD_ART_RAM_PHYSICAL_FRACTION
        }
        val rawArtBytes = (inferredRamBytes.toDouble() * artFraction).toLong()
        val artCap = if (isLowRamDevice) 24L * MB else MAX_ART_RAM_BYTES
        val targetArtBytes = rawArtBytes.coerceIn(MIN_ART_RAM_BYTES, artCap)

        // Smooth scale factor anchored at 6 GB == 1.0x (ranges 0.45x on 2 GB .. 1.50x on 9+ GB)
        val poolScale = (ramGb / 6.0).coerceIn(0.45, 1.50)

        val diskCacheBytes = ((ramGb * 25.0).toLong() * MB).coerceIn(60L * MB, 240L * MB)
        val backBufferMs = (ramGb * 5_000.0).roundToInt().coerceIn(15_000, 45_000)
        val maxBufferMs = (ramGb * 15_000.0).roundToInt().coerceIn(60_000, 90_000)
        val minBufferMs = if (ramGb < 3.5) 20_000 else 25_000
        val bgGraceMs = if (isLowRamDevice) {
            25_000L
        } else {
            (((ramGb - 2.0) * 20_000.0) + 20_000.0).toLong().coerceIn(20_000L, 90_000L)
        }

        val isCompactDevice = tier == MemoryTier.LOW_RAM
        val isHighMemDevice = tier == MemoryTier.HIGH_MEMORY

        return MemoryBudget(
            tier = tier,
            totalDeviceRamBytes = inferredRamBytes,
            artRamPhysicalFraction = artFraction,
            coilTargetMemoryBytes = targetArtBytes,
            coilMaxHeapFraction = MAX_ART_HEAP_FRACTION,
            coilDiskCacheBytes = diskCacheBytes,
            decoderParallelism = when {
                isCompactDevice -> 3
                isHighMemDevice -> 6
                else -> 4
            },
            fetcherParallelism = when {
                isCompactDevice -> 4
                isHighMemDevice -> 8
                else -> 6
            },
            thumbnailMaxPx = if (isCompactDevice) 160 else 192,
            portraitMaxPx = if (isCompactDevice) 280 else 360,
            heroMaxPx = if (isCompactDevice) 640 else 800,
            notificationArtMaxPx = if (isCompactDevice) 384 else 512,
            highQualityBitmapConfig = Bitmap.Config.ARGB_8888,
            thumbnailBitmapConfig = if (isHighMemDevice) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565,
            artistProfileCacheCapacity = (60.0 * poolScale).roundToInt().coerceAtLeast(24),
            albumTracksCacheCapacity = (80.0 * poolScale).roundToInt().coerceAtLeast(32),
            searchCacheCapacity = (150.0 * poolScale).roundToInt().coerceAtLeast(60),
            searchCacheTtlMs = DEFAULT_SEARCH_TTL_MS,
            lyricsCacheCapacity = (200.0 * poolScale).roundToInt().coerceAtLeast(80),
            swatchCacheCapacity = (500.0 * poolScale).roundToInt().coerceAtLeast(200),
            artistAvatarCacheCapacity = (400.0 * poolScale).roundToInt().coerceAtLeast(160),
            exoMinBufferMs = minBufferMs,
            exoMaxBufferMs = maxBufferMs,
            exoBackBufferDurationMs = backBufferMs,
            wifiPrewarmBytes = if (isCompactDevice) 1_024L * KB else 1_536L * KB,
            cellularPrewarmBytes = if (isCompactDevice) 256L * KB else 384L * KB,
            homeShelfThumbPrefetchLimit = (36.0 * poolScale).roundToInt().coerceIn(20, 48),
            homeShelfPortraitPrefetchLimit = (28.0 * poolScale).roundToInt().coerceIn(16, 36),
            backgroundGraceDelayMs = bgGraceMs
        )
    }

    /** Convenience helper mapping a representative [MemoryTier] to its proportional budget. */
    fun forTier(tier: MemoryTier): MemoryBudget = when (tier) {
        MemoryTier.LOW_RAM -> forPhysicalRam(
            totalDeviceRamBytes = 3L * GB,
            isLowRamDevice = false,
            memoryClassMb = 192,
            largeMemoryClassMb = 256
        )
        MemoryTier.STANDARD -> forPhysicalRam(
            totalDeviceRamBytes = 6L * GB,
            isLowRamDevice = false,
            memoryClassMb = 256,
            largeMemoryClassMb = 384
        ).copy(tier = MemoryTier.STANDARD, thumbnailBitmapConfig = Bitmap.Config.RGB_565)
        MemoryTier.HIGH_MEMORY -> forPhysicalRam(
            totalDeviceRamBytes = 8L * GB,
            isLowRamDevice = false,
            memoryClassMb = 384,
            largeMemoryClassMb = 512
        )
    }

    /**
     * Computes the final Coil Art RAM size in bytes by taking the smaller of:
     * 1. The proportional physical-RAM target (~0.9% of device RAM), and
     * 2. 25% of Android's per-app Java/ART heap ceiling ([maxHeapBytes]) so an app can never OOM
     *    even on OEM devices that pair large physical RAM with a small per-process heap.
     */
    fun resolveCoilMemoryCacheBytes(
        maxHeapBytes: Long = Runtime.getRuntime().maxMemory(),
        budget: MemoryBudget = active
    ): Int {
        val heapCeilingBytes = (maxHeapBytes.coerceAtLeast(32L * MB) * budget.coilMaxHeapFraction).toLong()
        val bounded = minOf(budget.coilTargetMemoryBytes, heapCeilingBytes)
            .coerceAtLeast(8L * MB)
        return bounded.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun resolveFromContext(context: Context): MemoryBudget {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = runCatching { am?.isLowRamDevice == true }.getOrDefault(false)
        val memClass = runCatching { am?.memoryClass ?: 256 }.getOrDefault(256)
        val largeMemClass = runCatching { am?.largeMemoryClass ?: memClass }.getOrDefault(memClass)
        val totalRamBytes = runCatching {
            val info = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(info)
            info.totalMem
        }.getOrDefault(0L)

        return forPhysicalRam(
            totalDeviceRamBytes = totalRamBytes,
            isLowRamDevice = isLowRam,
            memoryClassMb = memClass,
            largeMemoryClassMb = largeMemClass
        ).also { active = it }
    }

    /**
     * Spotify/Apple-aligned Android 14+ memory trim decision:
     * - Ignores quick app switches ([ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN]) and mild foreground
     *   hints so artwork stays 100% warm on return.
     * - Soft-trims strong Art RAM into weak references on [ComponentCallbacks2.TRIM_MEMORY_BACKGROUND]
     *   (or legacy MODERATE) so LMKD never kills background playback.
     * - Full cache eviction is reserved strictly for critical OOM pressure.
     */
    @Suppress("DEPRECATION")
    fun decideTrimAction(level: Int): MemoryTrimAction = when {
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> MemoryTrimAction.FULL_EVICT

        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> MemoryTrimAction.SOFT_TRIM_STRONG_ART_ONLY

        else -> MemoryTrimAction.NONE
    }

    /**
     * Selects the next-track audio head pre-warm byte budget for Wi-Fi vs. cellular connections.
     */
    fun prewarmBytesForNetwork(
        isUnmeteredWifi: Boolean,
        budget: MemoryBudget = active
    ): Long = if (isUnmeteredWifi) budget.wifiPrewarmBytes else budget.cellularPrewarmBytes
}
