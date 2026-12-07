package com.example.data.sync

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import com.example.data.MusicRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Dual-layer automatic local audio detector for songs added to disk outside AfterLife
 * (browser downloads, messaging apps, Bluetooth, USB transfer, etc.):
 * 1. Live MediaStore ContentObserver for instant detection while the app is running.
 * 2. WorkManager ContentUriTrigger (LocalMediaScanWorker) for detection while the app is closed.
 */
class LocalMediaWatcher(
    private val context: Context,
    private val musicRepository: MusicRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var debounceScanJob: Job? = null

    private val _newlyDetectedTracks = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val newlyDetectedTracks: SharedFlow<Int> = _newlyDetectedTracks.asSharedFlow()

    @Volatile
    private var observerRegistered = false

    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            super.onChange(selfChange, uri)
            if (!LocalMediaScanWorker.hasAudioReadPermission(context)) return
            scheduleDebouncedScan()
        }
    }

    /**
     * Starts both the live MediaStore ContentObserver and the background WorkManager
     * ContentUriTrigger if audio permission is granted. Safe to call repeatedly (e.g., on
     * app launch, resume, or right after the user grants READ_MEDIA_AUDIO).
     */
    fun ensureWatching(runCatchUpScan: Boolean = false) {
        if (!LocalMediaScanWorker.hasAudioReadPermission(context)) return

        if (!observerRegistered) {
            runCatching {
                context.contentResolver.registerContentObserver(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    true,
                    mediaObserver
                )
                observerRegistered = true
                Log.d(TAG, "Registered live MediaStore ContentObserver for external audio files.")
            }.onFailure {
                Log.w(TAG, "Failed registering MediaStore ContentObserver: ${it.message}")
            }
        }

        // Arm persistent background trigger for when the app process is closed
        LocalMediaScanWorker.scheduleContentUriWatch(context)

        if (runCatchUpScan) {
            scheduleDebouncedScan(delayMs = 300L)
        }
    }

    fun notifyDetected(count: Int) {
        if (count > 0) {
            _newlyDetectedTracks.tryEmit(count)
        }
    }

    private fun scheduleDebouncedScan(delayMs: Long = 1200L) {
        debounceScanJob?.cancel()
        debounceScanJob = scope.launch {
            delay(delayMs)
            val result = musicRepository.scanDeviceMediaStoreAudio()
            if (result.importedCount > 0) {
                Log.d(TAG, "Live MediaStore watcher imported ${result.importedCount} new song(s).")
                _newlyDetectedTracks.emit(result.importedCount)
            }
        }
    }

    companion object {
        private const val TAG = "LocalMediaWatcher"
    }
}
