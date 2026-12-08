package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.AfterLifeApplication
import com.example.data.cloud.CloudSyncRepository
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException

/**
 * Bidirectional WorkManager background task that synchronizes local Room SQLite data
 * with Firebase Firestore when the user is signed in:
 * 1) Pulls cloud playlists & cloud favorites into local Room (restoring playlists and favorite flags).
 * 2) Pushes local Room playlists, favorites, and catalog/downloaded tracks up to Firestore.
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
                    KEY_PULLED_COUNT to 0,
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

        var pushedCount = 0
        var pulledCount = 0
        var failedCount = 0
        val playlistTrackIds = mutableSetOf<Long>()

        return try {
            // 1. Ensure user profile exists in Firestore
            val profileResult = cloudSyncRepository.ensureUserProfile(uid, displayName)
            if (profileResult.isFailure) {
                failedCount++
            }

            // 2. PULL FROM CLOUD -> LOCAL: Restore cloud favorites & cloud playlists into local Room
            val initialLocalTracks = musicRepository.getAllTracksOnce()
            val localByKey = mutableMapOf<String, TrackEntity>()
            val localByCatalogId = mutableMapOf<String, TrackEntity>()
            initialLocalTracks.forEach { track ->
                localByKey[trackSyncKey(track.title, track.artist)] = track
                track.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { cid ->
                    localByCatalogId[cid] = track
                }
            }

            // 2a. Apply cloud favorites onto matching local tracks
            val cloudTracksResult = cloudSyncRepository.fetchCloudSavedTracksOnce(uid)
            if (cloudTracksResult.isSuccess) {
                val cloudTracks = cloudTracksResult.getOrDefault(emptyList())
                for (cloudTrack in cloudTracks) {
                    if (!cloudTrack.favorite) continue
                    val localMatch = cloudTrack.itunesTrackId?.let { localByCatalogId[it] }
                        ?: localByKey[trackSyncKey(cloudTrack.title, cloudTrack.artist)]
                    if (localMatch != null && !localMatch.isFavorite) {
                        musicRepository.setFavorite(localMatch.id, true)
                        pulledCount++
                    }
                }
            } else {
                failedCount++
            }

            // 2b. Restore cloud playlists into local Room and link matching local songs
            val cloudPlaylistsResult = cloudSyncRepository.fetchCloudPlaylistsOnce(uid)
            if (cloudPlaylistsResult.isSuccess) {
                val cloudPlaylists = cloudPlaylistsResult.getOrDefault(emptyList())
                val existingLocalPlaylists = musicRepository.getAllPlaylistsOnce()
                val localPlaylistByNormName = existingLocalPlaylists
                    .associateBy { it.name.trim().lowercase() }
                    .toMutableMap()

                for (cloudPlaylist in cloudPlaylists) {
                    val cleanName = cloudPlaylist.name.trim()
                    if (cleanName.isBlank()) continue
                    val normName = cleanName.lowercase()
                    val existingLocal = localPlaylistByNormName[normName]

                    val targetPlaylistId = if (existingLocal != null) {
                        existingLocal.id
                    } else {
                        val createdId = musicRepository.createPlaylist(
                            name = cleanName,
                            description = cloudPlaylist.description.orEmpty()
                        )
                        pulledCount++
                        createdId
                    }

                    if (cloudPlaylist.trackKeys.isNotEmpty()) {
                        val existingTrackIds = musicRepository
                            .getTracksForPlaylistOnce(targetPlaylistId)
                            .map { it.id }
                            .toMutableSet()

                        for (rawKey in cloudPlaylist.trackKeys) {
                            val parts = rawKey.split("|", limit = 2)
                            if (parts.size < 2) continue
                            val matchedLocal = localByKey[trackSyncKey(parts[0], parts[1])] ?: continue
                            if (existingTrackIds.add(matchedLocal.id)) {
                                musicRepository.addTrackToPlaylist(targetPlaylistId, matchedLocal.id)
                                pulledCount++
                            }
                        }
                    }
                }
            } else {
                failedCount++
            }

            // 3. PUSH FROM LOCAL -> CLOUD: Upload all local Room playlists & their ordered track keys
            val playlists = musicRepository.getAllPlaylistsOnce()
            for (playlist in playlists) {
                val tracksInPlaylist = musicRepository.getTracksForPlaylistOnce(playlist.id)
                tracksInPlaylist.forEach { playlistTrackIds.add(it.id) }

                val trackKeys = tracksInPlaylist.map { track ->
                    "${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}"
                }
                val res = cloudSyncRepository.upsertCloudPlaylist(
                    userId = uid,
                    playlistDocId = CloudSyncRepository.buildPlaylistDocId(playlist.name),
                    name = playlist.name,
                    description = playlist.description,
                    trackKeys = trackKeys
                )
                if (res.isSuccess) pushedCount++ else failedCount++
            }

            // 4. PUSH FROM LOCAL -> CLOUD: Upload local favorites, playlist members, and downloaded tracks
            val allLocalTracks = musicRepository.getAllTracksOnce()
            val tracksToSync = allLocalTracks.filter { track ->
                track.isFavorite ||
                    track.id in playlistTrackIds ||
                    track.sourceType == TrackSourceType.YT_DOWNLOAD ||
                    !track.spotifyTrackId.isNullOrBlank()
            }

            for (track in tracksToSync) {
                val remoteCoverUrl = track.coverArtPath?.takeIf {
                    it.startsWith("http://", ignoreCase = true) ||
                        it.startsWith("https://", ignoreCase = true)
                }
                val res = cloudSyncRepository.upsertCloudSavedTrack(
                    userId = uid,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    releaseYear = track.releaseYear,
                    durationMs = track.durationMs,
                    coverUrl = remoteCoverUrl,
                    itunesTrackId = track.spotifyTrackId,
                    favorite = track.isFavorite
                )
                if (res.isSuccess) pushedCount++ else failedCount++
            }

            if (failedCount > 0 && pushedCount == 0 && pulledCount == 0 && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Log.w(TAG, "Sync failed for all $failedCount items; scheduling WorkManager retry.")
                Result.retry()
            } else {
                Log.d(TAG, "Bidirectional Firestore sync finished: pushed=$pushedCount, pulled=$pulledCount, failed=$failedCount")
                Result.success(
                    workDataOf(
                        KEY_SYNCED_COUNT to pushedCount,
                        KEY_PULLED_COUNT to pulledCount,
                        KEY_FAILED_COUNT to failedCount,
                        KEY_SYNCED_AT_MS to System.currentTimeMillis()
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error during bidirectional Firestore sync", e)
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    private fun trackSyncKey(title: String, artist: String): String =
        "${title.trim().lowercase()}|${artist.trim().lowercase()}"

    companion object {
        private const val TAG = "FirestoreSyncWorker"
        private const val MAX_RETRY_ATTEMPTS = 3

        const val KEY_REASON = "sync_reason"
        const val KEY_SYNCED_COUNT = "synced_count"
        const val KEY_PULLED_COUNT = "pulled_count"
        const val KEY_FAILED_COUNT = "failed_count"
        const val KEY_SYNCED_AT_MS = "synced_at_ms"
    }
}
