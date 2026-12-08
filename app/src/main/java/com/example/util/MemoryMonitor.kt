package com.example.util

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import coil.imageLoader
import java.util.Locale

data class AppMemorySnapshot(
    val totalPssBytes: Long = 0L,
    val javaHeapUsedBytes: Long = 0L,
    val javaHeapMaxBytes: Long = 1L,
    val nativeHeapUsedBytes: Long = 0L,
    val artworkRamUsedBytes: Long = 0L,
    val artworkRamMaxBytes: Long = 0L,
    val deviceAvailableRamBytes: Long = 0L,
    val deviceTotalRamBytes: Long = 0L,
    val isLowMemory: Boolean = false
) {
    val heapUsageFraction: Float
        get() = if (javaHeapMaxBytes > 0L) {
            (javaHeapUsedBytes.toFloat() / javaHeapMaxBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f

    val totalPssLabel: String get() = formatMb(totalPssBytes)
    val javaHeapLabel: String get() = "${formatMb(javaHeapUsedBytes)} / ${formatMb(javaHeapMaxBytes)}"
    val nativeHeapLabel: String get() = formatMb(nativeHeapUsedBytes)
    val artworkRamLabel: String
        get() = if (artworkRamMaxBytes > 0L) {
            "${formatMb(artworkRamUsedBytes)} / ${formatMb(artworkRamMaxBytes)}"
        } else {
            formatMb(artworkRamUsedBytes)
        }
    val deviceRamLabel: String
        get() = if (deviceTotalRamBytes > 0L) {
            "${formatGb(deviceAvailableRamBytes)} free of ${formatGb(deviceTotalRamBytes)}"
        } else "—"

    companion object {
        private const val MB = 1024.0 * 1024.0
        private const val GB = 1024.0 * 1024.0 * 1024.0

        private fun formatMb(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L)
            return if (safe < 1024L * 1024L) {
                "${safe / 1024L} KB"
            } else {
                String.format(Locale.US, "%.1f MB", safe / MB)
            }
        }

        private fun formatGb(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L)
            return String.format(Locale.US, "%.1f GB", safe / GB)
        }
    }
}

object MemoryMonitor {
    fun capture(context: Context): AppMemorySnapshot {
        val runtime = Runtime.getRuntime()
        val javaHeapUsed = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val javaHeapMax = runtime.maxMemory().coerceAtLeast(1L)
        val nativeHeapUsed = Debug.getNativeHeapAllocatedSize().coerceAtLeast(0L)

        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val totalPssBytes = memInfo.totalPss.toLong().coerceAtLeast(0L) * 1024L

        val coilCache = runCatching { context.imageLoader.memoryCache }.getOrNull()
        val artworkRamUsed = coilCache?.size?.toLong()?.coerceAtLeast(0L) ?: 0L
        val artworkRamMax = coilCache?.maxSize?.toLong()?.coerceAtLeast(0L) ?: 0L

        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val sysMemInfo = ActivityManager.MemoryInfo()
        val hasSysInfo = if (activityManager != null) {
            runCatching {
                activityManager.getMemoryInfo(sysMemInfo)
                true
            }.getOrDefault(false)
        } else false

        return AppMemorySnapshot(
            totalPssBytes = totalPssBytes,
            javaHeapUsedBytes = javaHeapUsed,
            javaHeapMaxBytes = javaHeapMax,
            nativeHeapUsedBytes = nativeHeapUsed,
            artworkRamUsedBytes = artworkRamUsed,
            artworkRamMaxBytes = artworkRamMax,
            deviceAvailableRamBytes = if (hasSysInfo) sysMemInfo.availMem else 0L,
            deviceTotalRamBytes = if (hasSysInfo) sysMemInfo.totalMem else 0L,
            isLowMemory = hasSysInfo && sysMemInfo.lowMemory
        )
    }
}
