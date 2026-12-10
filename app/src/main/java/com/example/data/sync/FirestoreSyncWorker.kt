package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.AfterLifeApplication
import com.example.data.cloud.CloudSyncRepository
import com.example.data.discovery.UserTasteProfile
import com.example.data.local.ListeningEventEntity
import com.example.data.local.PlaybackPreferences
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bidirectional WorkManager background task that synchronizes local Room SQLite,
 * DataStore preferences, custom themes, Bluetooth settings, saved playback sessions,
 * listening history events, track lyrics, playlists, and computed User Taste Profile
 * with Firebase Firestore using non-destructive merges so reinstalls never wipe cloud data.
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
            // 1. PULL PROFILE, PREFERENCES, CUSTOM THEMES, SESSION & LISTENING EVENTS -> LOCAL
            val cloudProfileResult = cloudSyncRepository.fetchUserProfileOnce(uid)
            val cloudProfile = cloudProfileResult.getOrNull()
            if (cloudProfile != null) {
                val hasCloudPrefs = cloudProfile.themeMode != null ||
                    cloudProfile.playbackSpeed != null ||
                    cloudProfile.recentSearches.isNotEmpty() ||
                    cloudProfile.selectedTasteArtists.isNotEmpty() ||
                    cloudProfile.hasCompletedOnboarding == true ||
                    !cloudProfile.customThemesJson.isNullOrBlank() ||
                    !cloudProfile.deviceVolumesJson.isNullOrBlank() ||
                    !cloudProfile.lastPlaybackSessionJson.isNullOrBlank() ||
                    cloudProfile.rememberBluetoothVolume != null ||
                    cloudProfile.pauseOnHeadsetDisconnect != null
                if (hasCloudPrefs) {
                    playbackPreferences.applyCloudPreferences(
                        themeMode = cloudProfile.themeMode,
                        playbackSpeed = cloudProfile.playbackSpeed?.toFloat(),
                        gaplessPlayback = cloudProfile.gaplessPlayback,
                        crossfadeSeconds = cloudProfile.crossfadeSeconds,
                        shuffleEnabled = cloudProfile.shuffleEnabled,
                        repeatMode = cloudProfile.repeatMode,
                        cloudRecentSearches = cloudProfile.recentSearches,
                        selectedTasteArtists = cloudProfile.selectedTasteArtists,
                        hasCompletedOnboarding = cloudProfile.hasCompletedOnboarding,
                        activeCustomThemeId = cloudProfile.activeCustomThemeId,
                        customThemesJson = cloudProfile.customThemesJson,
                        rememberBluetoothVolume = cloudProfile.rememberBluetoothVolume,
                        pauseOnHeadsetDisconnect = cloudProfile.pauseOnHeadsetDisconnect,
                        deviceVolumesJson = cloudProfile.deviceVolumesJson,
                        lastPlaybackSessionJson = cloudProfile.lastPlaybackSessionJson,
                        preferIncomingScalars = false
                    )
                    pulledCount++
                }
                val cloudEvents = decodeListeningEventsJson(cloudProfile.listeningEventsJson.orEmpty())
                if (cloudEvents.isNotEmpty()) {
                    val importedEvents = musicRepository.importListeningEvents(cloudEvents)
                    if (importedEvents > 0) pulledCount += importedEvents
                }
            } else {
                val profileResult = cloudSyncRepository.ensureUserProfile(uid, displayName)
                if (profileResult.isFailure) failedCount++
            }

            // 2. PULL CLOUD TRACKS -> LOCAL ROOM (favorites + merged stats + lyrics)
            val initialLocalTracks = musicRepository.getAllTracksWithLyricsOnce()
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
                    if (!cloudTrack.lyrics.isNullOrBlank() && localMatch.lyrics.isNullOrBlank()) {
                        musicRepository.updateTrackLyricsIfBlank(localMatch.id, cloudTrack.lyrics)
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

            // 5. PUSH LOCAL TRACKS WITH SIGNALS OR LYRICS -> CLOUD
            val allLocalTracks = musicRepository.getAllTracksWithLyricsOnce()
            val tracksToSync = allLocalTracks.filter { track ->
                track.isFavorite ||
                    track.playCount > 0 ||
                    track.skipCount > 0 ||
                    track.totalListenedMs > 0L ||
                    track.id in playlistTrackIds ||
                    track.sourceType == TrackSourceType.YT_DOWNLOAD ||
                    !track.spotifyTrackId.isNullOrBlank() ||
                    !track.lyrics.isNullOrBlank()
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
                    lastPlayedAt = track.lastPlayedAt,
                    lyrics = track.lyrics
                )
                if (res.isSuccess) pushedCount++ else failedCount++
            }

            // 6. PUSH MERGED TASTE PROFILE, PREFERENCES, CUSTOM THEMES, BT, SESSION & EVENTS -> CLOUD
            val currentSettings = playbackPreferences.settingsFlow.first()
            val savedSession = playbackPreferences.getSavedPlaybackSessionOnce()
            val recentEvents = musicRepository.getRecentListeningEventsOnce(1000)
            val tasteProfile = UserTasteProfile.build(
                tracks = allLocalTracks,
                events = recentEvents,
                recentSearches = currentSettings.recentSearches
            )

            val customThemesJson = currentSettings.customThemes
                .takeIf { it.isNotEmpty() }
                ?.let { PlaybackPreferences.encodeCustomThemes(it) }
                ?.takeIf { it.length <= 32768 }
            val deviceVolumesJson = currentSettings.deviceVolumes
                .takeIf { it.isNotEmpty() }
                ?.let { PlaybackPreferences.encodeDeviceVolumes(it) }
                ?.takeIf { it.length <= 8192 }
            val sessionJson = savedSession
                ?.let { PlaybackPreferences.encodeSavedSession(it) }
                ?.takeIf { it.length <= 49152 }
            val eventsJson = encodeListeningEventsForCloud(recentEvents)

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
                repeatMode = currentSettings.repeatMode.value,
                selectedTasteArtists = currentSettings.selectedOnboardingArtists,
                hasCompletedOnboarding = currentSettings.hasCompletedArtistOnboarding,
                activeCustomThemeId = currentSettings.activeCustomThemeId,
                customThemesJson = customThemesJson,
                rememberBluetoothVolume = currentSettings.rememberBluetoothVolume,
                pauseOnHeadsetDisconnect = currentSettings.pauseOnHeadsetDisconnect,
                deviceVolumesJson = deviceVolumesJson,
                lastPlaybackSessionJson = sessionJson,
                listeningEventsJson = eventsJson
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
        private const val MAX_CLOUD_EVENTS_JSON_CHARS = 60_000

        const val KEY_REASON = "sync_reason"
        const val KEY_SYNCED_COUNT = "synced_count"
        const val KEY_PULLED_COUNT = "pulled_count"
        const val KEY_FAILED_COUNT = "failed_count"
        const val KEY_SYNCED_AT_MS = "synced_at_ms"

        fun encodeListeningEventsForCloud(events: List<ListeningEventEntity>): String? {
            if (events.isEmpty()) return null
            val arr = JSONArray()
            var approxChars = 2
            for (ev in events.take(220)) {
                val obj = JSONObject().apply {
                    put("t", ev.title.take(100))
                    put("a", ev.artist.take(100))
                    if (ev.album.isNotBlank()) put("al", ev.album.take(80))
                    if (ev.genre.isNotBlank()) put("g", ev.genre.take(40))
                    if (!ev.spotifyTrackId.isNullOrBlank()) put("sid", ev.spotifyTrackId.take(48))
                    if (!ev.sessionKey.isNullOrBlank()) put("sk", ev.sessionKey.take(80))
                    put("sa", ev.startedAt)
                    put("h", ev.hourOfDay)
                    put("d", ev.dayOfWeek)
                    put("lm", ev.listenedMs)
                    put("dm", ev.trackDurationMs)
                    if (ev.wasCompleted) put("c", 1)
                    if (ev.wasSkipped) put("s", 1)
                    if (ev.sourceContext.isNotBlank()) put("sc", ev.sourceContext.take(24))
                }
                val serializedLen = obj.toString().length + 1
                if (approxChars + serializedLen > MAX_CLOUD_EVENTS_JSON_CHARS) break
                arr.put(obj)
                approxChars += serializedLen
            }
            if (arr.length() == 0) return null
            return arr.toString().takeIf { it.length <= 65536 }
        }

        fun decodeListeningEventsJson(raw: String): List<ListeningEventEntity> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val title = obj.optString("t").ifBlank { obj.optString("title") }.trim()
                        if (title.isBlank()) continue
                        val artist = obj.optString("a").ifBlank { obj.optString("artist", "Unknown Artist") }.trim()
                        val startedAt = obj.optLong("sa", obj.optLong("startedAt", 0L))
                        if (startedAt <= 0L) continue
                        add(
                            ListeningEventEntity(
                                trackId = 0L,
                                title = title,
                                artist = artist.ifBlank { "Unknown Artist" },
                                album = obj.optString("al", obj.optString("album", "")),
                                genre = obj.optString("g", obj.optString("genre", "")),
                                spotifyTrackId = obj.optString("sid", obj.optString("spotifyTrackId")).takeIf { it.isNotBlank() },
                                sessionKey = obj.optString("sk", obj.optString("sessionKey")).takeIf { it.isNotBlank() },
                                startedAt = startedAt,
                                hourOfDay = obj.optInt("h", obj.optInt("hourOfDay", 12)).coerceIn(0, 23),
                                dayOfWeek = obj.optInt("d", obj.optInt("dayOfWeek", 1)).coerceIn(1, 7),
                                listenedMs = obj.optLong("lm", obj.optLong("listenedMs", 0L)).coerceAtLeast(0L),
                                trackDurationMs = obj.optLong("dm", obj.optLong("trackDurationMs", 0L)).coerceAtLeast(0L),
                                wasCompleted = obj.optInt("c", if (obj.optBoolean("wasCompleted", false)) 1 else 0) == 1,
                                wasSkipped = obj.optInt("s", if (obj.optBoolean("wasSkipped", false)) 1 else 0) == 1,
                                sourceContext = obj.optString("sc", obj.optString("sourceContext", "library"))
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
