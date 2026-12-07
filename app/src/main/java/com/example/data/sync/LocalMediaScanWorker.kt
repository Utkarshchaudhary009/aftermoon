package com.example.data.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.PulseDeckApplication
import java.util.concurrent.TimeUnit

/**
 * Background WorkManager task triggered via MediaStore ContentUriTrigger whenever
 * ANY external app (Chrome, Telegram, WhatsApp, Bluetooth, USB transfer, etc.) adds
 * a new audio file to device storage — even while AfterLife is closed.
 */
class LocalMediaScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!hasAudioReadPermission(applicationContext)) {
            return Result.success()
        }

        val app = applicationContext as? PulseDeckApplication ?: return Result.success()
        return try {
            val scanResult = app.container.musicRepository.scanDeviceMediaStoreAudio()
            if (scanResult.importedCount > 0) {
                Log.d(TAG, "Auto-detected ${scanResult.importedCount} new local audio file(s) from disk.")
                app.container.localMediaWatcher.notifyDetected(scanResult.importedCount)
            }
            // Re-arm the ContentUriTrigger so future external downloads are caught automatically
            scheduleContentUriWatch(applicationContext)
            Result.success(workDataOf(KEY_IMPORTED_COUNT to scanResult.importedCount))
        } catch (e: Exception) {
            Log.w(TAG, "Background MediaStore scan failed: ${e.message}", e)
            scheduleContentUriWatch(applicationContext)
            Result.success()
        }
    }

    companion object {
        private const val TAG = "LocalMediaScanWorker"
        private const val UNIQUE_MEDIA_WATCH_WORK = "afterlife_media_store_watch"
        const val KEY_IMPORTED_COUNT = "imported_count"

        fun hasAudioReadPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                // On pre-Android 13 devices without broad storage permission, rely on SAF picker/folder
                false
            }
        }

        fun scheduleContentUriWatch(context: Context) {
            if (!hasAudioReadPermission(context)) return

            val constraints = Constraints.Builder()
                .addContentUriTrigger(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true)
                .setTriggerContentUpdateDelay(2L, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(10L, TimeUnit.SECONDS)
                .build()

            val request = OneTimeWorkRequestBuilder<LocalMediaScanWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_MEDIA_WATCH_WORK,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
