package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.AfterLifeApplication
import com.example.data.local.TrackSourceType
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException

/**
 * WorkManager background task that uploads locally persisted SQLite playlists,
 * favorites, and downloaded catalog tracks to Firestore once the user signs in.
 * Automatically retries with exponential backoff if connectivity drops mid-sync.
 */
class FirestoreSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
        if (currentUser == null) {
            Log.d(TAG, "Skipping Firestore sync: user is in local-only mode.")
            return Result.success(
                workDataOf(
                    KEY_SYNCED_COUNT to 0,
                    KEY_FAILED_COUNT to 0,
                    KEY_SYNCED_AT_MS to System.currentTimeMillis()
                )
            )
        }

        val uid = currentUser.uid
        val displayName = currentUser.displayName?.trim().orEmpty().ifBlank { "Listener" }
        val app = applicationContext as? AfterLifeApplication ?: return Result.failure()
        val musicRepository = app.container.musicRepository
        val cloudSyncRepository = app.container.cloudSyncRepository

        var syncedCount = 0
        var failedCount = 0
        val playlistTrackIds = mutableSetOf<Long>()

        return try {
            // 1. Ensure user profile exists in Firestore
            val profileResult = cloudSyncRepository.ensureUserProfile(uid, displayName)
            if (profileResult.isFailure) {
                failedCount++
            }

            // 2. Upload all local Room SQLite playlists and their ordered track keys
            val playlists = musicRepository.getAllPlaylistsOnce()
            for (playlist in playlists) {
                val tracksInPlaylist = musicRepository.getTracksForPlaylistOnce(playlist.id)
                tracksInPlaylist.forEach { playlistTrackIds.add(it.id) }

                val trackKeys = tracksInPlaylist.map { track ->
                    "${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}"
                }
                val res = cloudSyncRepository.upsertCloudPlaylist(
                    userId = uid,
                    playlistDocId = "pl_${playlist.id}",
                    name = playlist.name,
                    description = playlist.description,
                    trackKeys = trackKeys
                )
                if (res.isSuccess) syncedCount++ else failedCount++
            }

            // 3. Upload local favorites, playlist members, and app-downloaded / iTunes-matched tracks
            val allLocalTracks = musicRepository.getAllTracksOnce()
            val tracksToSync = allLocalTracks.filter { track ->
                track.isFavorite ||
                    track.id in playlistTrackIds ||
                    track.sourceType == TrackSourceType.YT_DOWNLOAD ||
                    !track.spotifyTrackId.isNullOrBlank()
            }

            for (track in tracksToSync) {
                val res = cloudSyncRepository.upsertCloudSavedTrack(
                    userId = uid,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    releaseYear = track.releaseYear,
                    durationMs = track.durationMs,
                    coverUrl = null,
                    itunesTrackId = track.spotifyTrackId,
                    favorite = track.isFavorite
                )
                if (res.isSuccess) syncedCount++ else failedCount++
            }

            if (failedCount > 0 && syncedCount == 0 && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Log.w(TAG, "Sync failed for all $failedCount items; scheduling WorkManager retry.")
                Result.retry()
            } else {
                Log.d(TAG, "Background Firestore sync finished: synced=$syncedCount, failed=$failedCount")
                Result.success(
                    workDataOf(
                        KEY_SYNCED_COUNT to syncedCount,
                        KEY_FAILED_COUNT to failedCount,
                        KEY_SYNCED_AT_MS to System.currentTimeMillis()
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error during background Firestore sync", e)
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "FirestoreSyncWorker"
        private const val MAX_RETRY_ATTEMPTS = 3

        const val KEY_REASON = "sync_reason"
        const val KEY_SYNCED_COUNT = "synced_count"
        const val KEY_FAILED_COUNT = "failed_count"
        const val KEY_SYNCED_AT_MS = "synced_at_ms"
    }
}
