package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.AfterLifeApplication
import com.example.data.cloud.CloudSyncRepository
import com.example.data.discovery.UserTasteProfile
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Bidirectional WorkManager background task that synchronizes local Room SQLite,
 * DataStore preferences, and computed User Taste Profile with Firebase Firestore:
 * 1) Pulls cloud preferences, recent searches, cloud playlists, favorites, and listening stats into local Room/DataStore.
 * 2) Pushes computed User Taste Profile (top artists/genres, skipped artists, peak vibe, listen time),
 *    app preferences, playlists, and tracks with user signals up to Firestore.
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
        val playbackPreferences = app.container.playbackPreferences

        var pushedCount = 0
        var pulledCount = 0
        var failedCount = 0
        val playlistTrackIds = mutableSetOf<Long>()

        return try {
            // 1. PULL PROFILE & SYNCED PREFERENCES -> LOCAL DATASTORE
            val cloudProfileResult = cloudSyncRepository.fetchUserProfileOnce(uid)
            val cloudProfile = cloudProfileResult.getOrNull()
            if (cloudProfile != null) {
                val hasCloudPrefs = cloudProfile.themeMode != null ||
                    cloudProfile.playbackSpeed != null ||
                    cloudProfile.recentSearches.isNotEmpty()
                if (hasCloudPrefs) {
                    playbackPreferences.applyCloudPreferences(
                        themeMode = cloudProfile.themeMode,
                        playbackSpeed = cloudProfile.playbackSpeed?.toFloat(),
                        gaplessPlayback = cloudProfile.gaplessPlayback,
                        crossfadeSeconds = cloudProfile.crossfadeSeconds,
                        shuffleEnabled = cloudProfile.shuffleEnabled,
                        repeatMode = cloudProfile.repeatMode,
                        cloudRecentSearches = cloudProfile.recentSearches
                    )
                    pulledCount++
                }
            } else {
                val profileResult = cloudSyncRepository.ensureUserProfile(uid, displayName)
                if (profileResult.isFailure) failedCount++
            }

            // 2. PULL CLOUD TRACKS -> LOCAL ROOM (favorites + merged play/skip/listen-time stats)
            val initialLocalTracks = musicRepository.getAllTracksOnce()
            val localByKey = mutableMapOf<String, TrackEntity>()
            val localByCatalogId = mutableMapOf<String, TrackEntity>()
            initialLocalTracks.forEach { track ->
                localByKey[trackSyncKey(track.title, track.artist)] = track
                track.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { cid ->
                    localByCatalogId[cid] = track
                }
            }

            val cloudTracksResult = cloudSyncRepository.fetchCloudSavedTracksOnce(uid)
            if (cloudTracksResult.isSuccess) {
                val cloudTracks = cloudTracksResult.getOrDefault(emptyList())
                for (cloudTrack in cloudTracks) {
                    val localMatch = cloudTrack.itunesTrackId?.let { localByCatalogId[it] }
                        ?: localByKey[trackSyncKey(cloudTrack.title, cloudTrack.artist)]
                        ?: continue
                    if (cloudTrack.favorite && !localMatch.isFavorite) {
                        musicRepository.setFavorite(localMatch.id, true)
                        pulledCount++
                    }
                    if (cloudTrack.playCount > localMatch.playCount ||
                        cloudTrack.skipCount > localMatch.skipCount ||
                        cloudTrack.totalListenedMs > localMatch.totalListenedMs
                    ) {
                        musicRepository.mergeCloudListeningStats(
                            trackId = localMatch.id,
                            playCount = cloudTrack.playCount.toInt().coerceAtLeast(0),
                            skipCount = cloudTrack.skipCount.toInt().coerceAtLeast(0),
                            totalListenedMs = cloudTrack.totalListenedMs.coerceAtLeast(0L),
                            lastPlayedAt = cloudTrack.lastPlayedAt
                        )
                        pulledCount++
                    }
                }
            } else {
                failedCount++
            }

            // 3. PULL CLOUD PLAYLISTS -> LOCAL ROOM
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

            // 4. PUSH LOCAL PLAYLISTS -> CLOUD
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

            // 5. PUSH LOCAL TRACKS WITH SIGNALS -> CLOUD (favorites, plays, skips, playlists, downloads)
            val allLocalTracks = musicRepository.getAllTracksOnce()
            val tracksToSync = allLocalTracks.filter { track ->
                track.isFavorite ||
                    track.playCount > 0 ||
                    track.skipCount > 0 ||
                    track.totalListenedMs > 0L ||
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
                    favorite = track.isFavorite,
                    genre = track.genre,
                    playCount = track.playCount,
                    skipCount = track.skipCount,
                    totalListenedMs = track.totalListenedMs,
                    lastPlayedAt = track.lastPlayedAt
                )
                if (res.isSuccess) pushedCount++ else failedCount++
            }

            // 6. PUSH COMPUTED TASTE PROFILE & APP PREFERENCES -> CLOUD
            val currentSettings = playbackPreferences.settingsFlow.first()
            val recentEvents = musicRepository.getRecentListeningEventsOnce(1000)
            val tasteProfile = UserTasteProfile.build(
                tracks = allLocalTracks,
                events = recentEvents,
                recentSearches = currentSettings.recentSearches
            )
            val tasteRes = cloudSyncRepository.upsertUserTasteAndPreferences(
                userId = uid,
                displayName = displayName,
                totalListenTimeMs = tasteProfile.totalListenTimeMs,
                topArtists = tasteProfile.topArtistNames,
                topGenres = tasteProfile.topGenres,
                skippedArtists = tasteProfile.skippedArtists.toList(),
                peakListeningSlot = tasteProfile.peakTimeSlot.label,
                recentSearches = currentSettings.recentSearches,
                themeMode = currentSettings.themeMode.value,
                playbackSpeed = currentSettings.playbackSpeed,
                gaplessPlayback = currentSettings.gaplessPlayback,
                crossfadeSeconds = currentSettings.crossfadeSeconds,
                shuffleEnabled = currentSettings.shuffleEnabled,
                repeatMode = currentSettings.repeatMode.value
            )
            if (tasteRes.isSuccess) pushedCount++ else failedCount++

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
