package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.AfterLifeApplication
import com.example.data.cloud.CloudMonthlyHistory
import com.example.data.cloud.CloudPlaylist
import com.example.data.cloud.CloudSavedTrack
import com.example.data.cloud.CloudSyncRepository
import com.example.data.discovery.AfterLifeWrappedEngine
import com.example.data.discovery.UserTasteProfile
import com.example.data.local.ListeningEventEntity
import com.example.data.local.PlaybackPreferences
import com.example.data.local.SyncEntityType
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.data.local.WrappedMonthlyRollupEntity
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * High-speed delta-only bidirectional sync worker.
 *
 * Eliminates N+1 round-trips and conflict bugs via:
 * 1. Tombstone-first deletion sync (deleted tracks/playlists never resurrect from cloud).
 * 2. Single-pass cloud fetch + last-write-wins timestamp reconciliation (unfavorites stay unfavorited).
 * 3. Stable playlist `cloudId` matching (renaming playlists never creates duplicates).
 * 4. Batched Firestore commits (`WriteBatch`) for only dirty/changed tracks and playlists.
 * 5. Live WorkManager progress broadcasts for Apple iCloud-style UI feedback.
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
                    KEY_DELETED_COUNT to 0,
                    KEY_FAILED_COUNT to 0,
                    KEY_SYNCED_AT_MS to System.currentTimeMillis()
                )
            )
        }

        val uid = currentUser.uid
        val displayName = currentUser.displayName?.trim().orEmpty().ifBlank { "Listener" }
        val isManual = inputData.getString(KEY_REASON) == "manual"
        val app = applicationContext as? AfterLifeApplication ?: return Result.failure()
        val musicRepository = app.container.musicRepository
        val cloudSyncRepository = app.container.cloudSyncRepository
        val playbackPreferences = app.container.playbackPreferences

        var pushedCount = 0
        var pulledCount = 0
        var deletedCount = 0
        var failedCount = 0

        return try {
            emitProgress(
                phase = SyncPhase.CHECKING_CLOUD,
                current = 1,
                total = 4,
                headline = "Checking cloud...",
                detail = "Comparing your device with After Life Cloud"
            )

            // 1. APPLY PENDING LOCAL DELETION TOMBSTONES FIRST (Prevents zombie resurrections)
            val allTombstones = musicRepository.getAllSyncTombstones()
            val trackTombstones = allTombstones.filter { it.entityType == SyncEntityType.TRACK }
            val playlistTombstones = allTombstones.filter { it.entityType == SyncEntityType.PLAYLIST }
            val tombstonedTrackDocIds = trackTombstones.map { it.entityKey }.toSet()
            val tombstonedPlaylistDocIds = playlistTombstones.map { it.entityKey }.toSet()

            if (trackTombstones.isNotEmpty()) {
                val res = cloudSyncRepository.batchDeleteDocs(
                    userId = uid,
                    collectionName = "saved_tracks",
                    docIds = trackTombstones.map { it.entityKey }
                )
                if (res.isSuccess) {
                    deletedCount += trackTombstones.size
                    trackTombstones.forEach {
                        musicRepository.clearSyncTombstone(SyncEntityType.TRACK, it.entityKey)
                    }
                } else {
                    failedCount += trackTombstones.size
                }
            }
            if (playlistTombstones.isNotEmpty()) {
                val res = cloudSyncRepository.batchDeleteDocs(
                    userId = uid,
                    collectionName = "playlists",
                    docIds = playlistTombstones.map { it.entityKey }
                )
                if (res.isSuccess) {
                    deletedCount += playlistTombstones.size
                    playlistTombstones.forEach {
                        musicRepository.clearSyncTombstone(SyncEntityType.PLAYLIST, it.entityKey)
                    }
                } else {
                    failedCount += playlistTombstones.size
                }
            }

            // 2. SINGLE-PASS FETCH OF CLOUD SNAPSHOTS (No per-item get() calls anywhere after this!)
            val cloudProfileResult = cloudSyncRepository.fetchUserProfileOnce(uid)
            val cloudTracksResult = cloudSyncRepository.fetchCloudSavedTracksOnce(uid)
            val cloudPlaylistsResult = cloudSyncRepository.fetchCloudPlaylistsOnce(uid)
            val cloudMonthlyHistoryResult = cloudSyncRepository.fetchCloudMonthlyHistoryOnce(uid)

            val cloudProfile = cloudProfileResult.getOrNull()
            if (cloudProfileResult.isFailure) failedCount++

            val cloudTracks = if (cloudTracksResult.isSuccess) {
                cloudTracksResult.getOrDefault(emptyList())
                    .filterNot { it.id in tombstonedTrackDocIds }
            } else {
                failedCount++
                emptyList()
            }

            val cloudPlaylists = if (cloudPlaylistsResult.isSuccess) {
                cloudPlaylistsResult.getOrDefault(emptyList())
                    .filterNot { it.id in tombstonedPlaylistDocIds }
            } else {
                failedCount++
                emptyList()
            }

            val cloudMonthlyHistory = if (cloudMonthlyHistoryResult.isSuccess) {
                cloudMonthlyHistoryResult.getOrDefault(emptyList())
            } else {
                failedCount++
                emptyList()
            }

            // Merge per-month multi-year listening archive from Firestore -> local Room
            if (cloudMonthlyHistory.isNotEmpty()) {
                val incomingRollups = cloudMonthlyHistory.mapNotNull { doc ->
                    val ym = doc.yearMonth.ifBlank { doc.id }
                    if (doc.year !in 2000..2100 || doc.month !in 1..12 || ym.length != 7) return@mapNotNull null
                    WrappedMonthlyRollupEntity(
                        yearMonth = ym,
                        year = doc.year,
                        month = doc.month,
                        totalListenMs = doc.totalListenMs.coerceAtLeast(0L),
                        totalSessions = doc.totalSessions.toInt().coerceAtLeast(0),
                        completedSessions = doc.completedSessions.toInt().coerceAtLeast(0),
                        skippedSessions = doc.skippedSessions.toInt().coerceAtLeast(0),
                        hourlyMsJson = doc.hourlyMsJson,
                        weekdayMsJson = doc.weekdayMsJson,
                        dailyMinutesJson = doc.dailyMinutesJson,
                        songStatsJson = doc.songStatsJson,
                        artistStatsJson = doc.artistStatsJson,
                        genreStatsJson = doc.genreStatsJson,
                        updatedAtMs = doc.clientUpdatedAt.takeIf { it > 0L }
                            ?: doc.updatedAt?.toDate()?.time
                            ?: System.currentTimeMillis()
                    )
                }
                if (incomingRollups.isNotEmpty()) {
                    musicRepository.mergeWrappedRollups(incomingRollups)
                }
            }

            // 3. PULL CLOUD PREFERENCES, CUSTOM THEMES, SESSION & LISTENING EVENTS -> LOCAL
            val hasPendingLocalChanges = playbackPreferences.hasPendingLocalChangesOnce()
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
                        preferIncomingScalars = false,
                        cloudProfileUpdatedAtMs = cloudProfile.updatedAt?.toDate()?.time ?: 0L,
                        allowThemeOverwrite = !hasPendingLocalChanges
                    )
                }
                val rawEventsJson = cloudProfile.listeningEventsJson.orEmpty()
                val cloudEvents = decodeListeningEventsJson(rawEventsJson)
                if (cloudEvents.isNotEmpty()) {
                    val importedEvents = musicRepository.importListeningEvents(cloudEvents)
                    if (importedEvents > 0) pulledCount += importedEvents
                }
                val cloudRollups = decodeWrappedRollupsFromCloudJson(rawEventsJson)
                if (cloudRollups.isNotEmpty()) {
                    musicRepository.mergeWrappedRollups(cloudRollups)
                }
            } else if (cloudProfileResult.isSuccess) {
                val profileResult = cloudSyncRepository.ensureUserProfile(uid, displayName)
                if (profileResult.isFailure) failedCount++
            }

            // 4. BIDIRECTIONAL DELTA SYNC FOR TRACKS (Last-Write-Wins + Batched Writes)
            emitProgress(
                phase = SyncPhase.SYNCING_TRACKS,
                current = 2,
                total = 4,
                headline = "Syncing songs & lyrics...",
                detail = "Checking favorites, stats, and artwork"
            )

            val initialLocalTracks = musicRepository.getAllTracksWithLyricsOnce()
            val localByKey = mutableMapOf<String, TrackEntity>()
            val localByCatalogId = mutableMapOf<String, TrackEntity>()
            initialLocalTracks.forEach { track ->
                localByKey[trackSyncKey(track.title, track.artist)] = track
                track.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { cid ->
                    localByCatalogId[cid] = track
                }
            }

            val cloudTrackByDocId = cloudTracks.associateBy { it.id }
            val cloudTrackByKey = cloudTracks.associateBy { trackSyncKey(it.title, it.artist) }
            val cloudTrackByCatalogId = cloudTracks
                .mapNotNull { t -> t.itunesTrackId?.takeIf { it.isNotBlank() }?.let { it to t } }
                .toMap()

            // 4a. Pull cloud track updates ONLY when cloud is newer or enriches missing local fields
            if (cloudTracksResult.isSuccess) {
                for (cloudTrack in cloudTracks) {
                    val localMatch = cloudTrack.itunesTrackId?.let { localByCatalogId[it] }
                        ?: localByKey[trackSyncKey(cloudTrack.title, cloudTrack.artist)]
                        ?: continue

                    val cloudTs = resolveCloudTrackTimestamp(cloudTrack)
                    val localTs = localMatch.updatedAt

                    // Last-write-wins for favorite flag (prevents zombie re-favoriting!)
                    if (cloudTrack.favorite != localMatch.isFavorite && cloudTs > localTs) {
                        musicRepository.setFavorite(localMatch.id, cloudTrack.favorite)
                        pulledCount++
                    }

                    // Monotonic max merge for listening statistics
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

                    // Restore cloud lyrics when local track has none
                    if (!cloudTrack.lyrics.isNullOrBlank() && localMatch.lyrics.isNullOrBlank()) {
                        musicRepository.updateTrackLyricsIfBlank(localMatch.id, cloudTrack.lyrics)
                        pulledCount++
                    }

                    // Backfill remoteCoverUrl locally if cloud has high-res artwork URL
                    if (localMatch.remoteCoverUrl.isNullOrBlank() && !cloudTrack.coverUrl.isNullOrBlank()) {
                        musicRepository.updateTrackRemoteCoverUrl(localMatch.id, cloudTrack.coverUrl)
                    }
                }
            }

            // 5. BIDIRECTIONAL DELTA SYNC FOR PLAYLISTS (Stable cloudId + Batched Writes)
            emitProgress(
                phase = SyncPhase.SYNCING_PLAYLISTS,
                current = 3,
                total = 4,
                headline = "Syncing playlists...",
                detail = "Merging track order and custom playlists"
            )

            val playlistTrackIds = mutableSetOf<Long>()
            val existingLocalPlaylists = musicRepository.getAllPlaylistsOnce()
            val localByCloudId = existingLocalPlaylists
                .filter { it.cloudId.isNotBlank() }
                .associateBy { it.cloudId }
                .toMutableMap()
            val localByNormName = existingLocalPlaylists
                .associateBy { it.name.trim().lowercase() }
                .toMutableMap()

            // 5a. Pull cloud playlists that are new or newer than local
            if (cloudPlaylistsResult.isSuccess) {
                for (cloudPlaylist in cloudPlaylists) {
                    val cleanName = cloudPlaylist.name.trim()
                    if (cleanName.isBlank()) continue
                    val normName = cleanName.lowercase()
                    val existingLocal = localByCloudId[cloudPlaylist.id] ?: localByNormName[normName]

                    val targetPlaylistId = if (existingLocal != null) {
                        // Adopt the cloud document ID for legacy name-matched playlists so future renames stay 1:1
                        if (existingLocal.cloudId != cloudPlaylist.id && cloudPlaylist.id.isNotBlank()) {
                            musicRepository.setPlaylistCloudId(existingLocal.id, cloudPlaylist.id)
                            localByCloudId[cloudPlaylist.id] = existingLocal.copy(cloudId = cloudPlaylist.id)
                        }
                        val cloudTs = resolveCloudPlaylistTimestamp(cloudPlaylist)
                        if (cloudTs > existingLocal.updatedAt &&
                            (existingLocal.name != cleanName || existingLocal.description != cloudPlaylist.description.orEmpty())
                        ) {
                            musicRepository.renamePlaylist(
                                playlistId = existingLocal.id,
                                name = cleanName,
                                description = cloudPlaylist.description.orEmpty()
                            )
                            pulledCount++
                        }
                        existingLocal.id
                    } else {
                        val createdId = musicRepository.createPlaylist(
                            name = cleanName,
                            description = cloudPlaylist.description.orEmpty(),
                            cloudId = cloudPlaylist.id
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
            }

            // 5b. Compute ONLY dirty playlists to batch-push to Firestore (never push if cloud read failed!)
            val finalLocalPlaylists = musicRepository.getAllPlaylistsOnce()
            if (cloudPlaylistsResult.isSuccess) {
                val cloudPlaylistById = cloudPlaylists.associateBy { it.id }
                val dirtyPlaylistWrites = mutableListOf<CloudSyncRepository.BatchPlaylistWrite>()

                for (playlist in finalLocalPlaylists) {
                    val tracksInPlaylist = musicRepository.getTracksForPlaylistOnce(playlist.id)
                    tracksInPlaylist.forEach { playlistTrackIds.add(it.id) }

                    val stableDocId = playlist.cloudId.trim().ifBlank {
                        val generated = CloudSyncRepository.buildPlaylistDocId(playlist.name)
                        musicRepository.setPlaylistCloudId(playlist.id, generated)
                        generated
                    }
                    val trackKeys = tracksInPlaylist.map { track ->
                        trackSyncKey(track.title, track.artist)
                    }
                    val existingCloud = cloudPlaylistById[stableDocId]
                    val needsPush = if (existingCloud == null) {
                        true
                    } else {
                        val cleanDesc = playlist.description.trim().take(240).ifEmpty { null }
                        val cloudDesc = existingCloud.description?.trim()?.ifEmpty { null }
                        existingCloud.name.trim() != playlist.name.trim() ||
                            cloudDesc != cleanDesc ||
                            existingCloud.trackKeys != trackKeys
                    }

                    if (needsPush) {
                        dirtyPlaylistWrites += CloudSyncRepository.BatchPlaylistWrite(
                            docId = stableDocId,
                            existsInCloud = existingCloud != null,
                            name = playlist.name,
                            description = playlist.description,
                            trackKeys = trackKeys,
                            clientUpdatedAt = playlist.updatedAt
                        )
                    }
                }

                if (dirtyPlaylistWrites.isNotEmpty()) {
                    val res = cloudSyncRepository.batchUpsertPlaylists(uid, dirtyPlaylistWrites)
                    if (res.isSuccess) {
                        pushedCount += res.getOrDefault(dirtyPlaylistWrites.size)
                    } else {
                        failedCount += dirtyPlaylistWrites.size
                    }
                }
            } else {
                // Still collect playlist track IDs locally for track-sync eligibility without pushing playlists.
                for (playlist in finalLocalPlaylists) {
                    musicRepository.getTracksForPlaylistOnce(playlist.id).forEach { playlistTrackIds.add(it.id) }
                }
                Log.w(TAG, "Skipping playlist reconciliation push because cloud playlists read failed.")
            }

            // 4b. Compute ONLY dirty tracks to batch-push to Firestore (never reconcile against an empty list if read failed!)
            val allLocalTracks = musicRepository.getAllTracksWithLyricsOnce()
            if (cloudTracksResult.isSuccess) {
                val tracksToConsider = allLocalTracks.filter { track ->
                    track.isFavorite ||
                        track.playCount > 0 ||
                        track.skipCount > 0 ||
                        track.totalListenedMs > 0L ||
                        track.id in playlistTrackIds ||
                        track.sourceType == TrackSourceType.YT_DOWNLOAD ||
                        !track.spotifyTrackId.isNullOrBlank() ||
                        !track.lyrics.isNullOrBlank()
                }

                val dirtyTrackWrites = mutableListOf<CloudSyncRepository.BatchTrackWrite>()
                for (track in tracksToConsider) {
                    val docId = CloudSyncRepository.buildTrackDocId(
                        title = track.title,
                        artist = track.artist,
                        itunesTrackId = track.spotifyTrackId
                    )
                    if (docId in tombstonedTrackDocIds) continue

                    val existingCloud = cloudTrackByDocId[docId]
                        ?: track.spotifyTrackId?.let { cloudTrackByCatalogId[it] }
                        ?: cloudTrackByKey[trackSyncKey(track.title, track.artist)]

                    val resolvedDocId = existingCloud?.id?.takeIf { it.isNotBlank() } ?: docId
                    val resolvedRemoteCover = track.remoteCoverUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
                        ?: track.coverArtPath?.takeIf { it.startsWith("http", ignoreCase = true) }
                        ?: existingCloud?.coverUrl?.takeIf { it.startsWith("http", ignoreCase = true) }

                    val mergedPlays = maxOf(track.playCount.toLong(), existingCloud?.playCount ?: 0L)
                    val mergedSkips = maxOf(track.skipCount.toLong(), existingCloud?.skipCount ?: 0L)
                    val mergedListened = maxOf(track.totalListenedMs, existingCloud?.totalListenedMs ?: 0L)
                    val mergedLastPlayed = when {
                        track.lastPlayedAt == null -> existingCloud?.lastPlayedAt
                        existingCloud?.lastPlayedAt == null -> track.lastPlayedAt
                        else -> maxOf(track.lastPlayedAt, existingCloud.lastPlayedAt)
                    }
                    val mergedLyrics = track.lyrics?.trim()?.takeIf { it.isNotEmpty() }
                        ?: existingCloud?.lyrics?.trim()?.takeIf { it.isNotEmpty() }

                    val needsPush = existingCloud == null || isTrackDirtyComparedToCloud(
                        local = track,
                        cloud = existingCloud,
                        resolvedCoverUrl = resolvedRemoteCover,
                        mergedPlays = mergedPlays,
                        mergedSkips = mergedSkips,
                        mergedListened = mergedListened,
                        mergedLyrics = mergedLyrics
                    )

                    if (needsPush) {
                        dirtyTrackWrites += CloudSyncRepository.BatchTrackWrite(
                            docId = resolvedDocId,
                            existsInCloud = existingCloud != null,
                            title = track.title,
                            artist = track.artist,
                            album = track.album,
                            genre = track.genre,
                            releaseYear = track.releaseYear,
                            durationMs = track.durationMs,
                            coverUrl = resolvedRemoteCover,
                            itunesTrackId = track.spotifyTrackId ?: existingCloud?.itunesTrackId,
                            favorite = track.isFavorite,
                            playCount = mergedPlays,
                            skipCount = mergedSkips,
                            totalListenedMs = mergedListened,
                            lastPlayedAt = mergedLastPlayed,
                            lyrics = mergedLyrics,
                            clientUpdatedAt = track.updatedAt
                        )
                    }
                }

                if (dirtyTrackWrites.isNotEmpty()) {
                    emitProgress(
                        phase = SyncPhase.SYNCING_TRACKS,
                        current = 3,
                        total = 4,
                        headline = "Backing up ${dirtyTrackWrites.size} song${if (dirtyTrackWrites.size == 1) "" else "s"}...",
                        detail = "Sending batched update to cloud"
                    )
                    val res = cloudSyncRepository.batchUpsertSavedTracks(uid, dirtyTrackWrites)
                    if (res.isSuccess) {
                        pushedCount += res.getOrDefault(dirtyTrackWrites.size)
                    } else {
                        failedCount += dirtyTrackWrites.size
                    }
                }
            } else {
                Log.w(TAG, "Skipping track reconciliation push because cloud tracks read failed.")
            }

            // 6. PUSH PROFILE, THEMES, PREFERENCES, SESSION, EVENTS & RECONCILED PLAYS (Delta-Checked)
            emitProgress(
                phase = SyncPhase.SYNCING_PROFILE,
                current = 4,
                total = 4,
                headline = "Finishing up...",
                detail = "Syncing themes, preferences, and insights"
            )

            val currentSettings = playbackPreferences.settingsFlow.first()
            val savedSession = playbackPreferences.getSavedPlaybackSessionOnce()
            val recentEvents = musicRepository.getRecentListeningEventsOnce(1000)
            val totalEventCount = musicRepository.getTotalListeningEventCount().toLong()
            val wrappedRollups = musicRepository.getWrappedRollupsOnce()

            // Sync all permanent monthly history rollups to users/{uid}/history_months/{yearMonth}
            if (cloudMonthlyHistoryResult.isSuccess && wrappedRollups.isNotEmpty()) {
                val cloudMonthByYm = cloudMonthlyHistory.associateBy { it.yearMonth.ifBlank { it.id } }
                val monthWrites = mutableListOf<CloudSyncRepository.BatchMonthlyHistoryWrite>()
                for (rollup in wrappedRollups) {
                    val trimmed = AfterLifeWrappedEngine.trimRollupForCloudMonthDoc(rollup)
                    val cloudDoc = cloudMonthByYm[trimmed.yearMonth]
                    val isDirty = cloudDoc == null || isMonthlyRollupDirtyComparedToCloud(trimmed, cloudDoc)
                    if (isDirty) {
                        monthWrites.add(
                            CloudSyncRepository.BatchMonthlyHistoryWrite(
                                yearMonth = trimmed.yearMonth,
                                existsInCloud = cloudDoc != null,
                                year = trimmed.year,
                                month = trimmed.month,
                                totalListenMs = trimmed.totalListenMs,
                                totalSessions = trimmed.totalSessions.toLong(),
                                completedSessions = trimmed.completedSessions.toLong(),
                                skippedSessions = trimmed.skippedSessions.toLong(),
                                hourlyMsJson = trimmed.hourlyMsJson,
                                weekdayMsJson = trimmed.weekdayMsJson,
                                dailyMinutesJson = trimmed.dailyMinutesJson,
                                songStatsJson = trimmed.songStatsJson,
                                artistStatsJson = trimmed.artistStatsJson,
                                genreStatsJson = trimmed.genreStatsJson,
                                clientUpdatedAt = trimmed.updatedAtMs.coerceAtLeast(0L)
                            )
                        )
                    }
                }
                if (monthWrites.isNotEmpty()) {
                    val monthsRes = cloudSyncRepository.batchUpsertMonthlyHistory(uid, monthWrites)
                    if (monthsRes.isSuccess) {
                        pushedCount += monthsRes.getOrDefault(0)
                    } else {
                        failedCount += monthWrites.size
                    }
                }
            }

            val tasteProfile = UserTasteProfile.build(
                tracks = allLocalTracks,
                events = recentEvents,
                recentSearches = currentSettings.recentSearches
            )
            val reconciledTotalPlays = maxOf(
                allLocalTracks.sumOf { it.playCount.toLong().coerceAtLeast(0L) },
                totalEventCount,
                wrappedRollups.sumOf { it.totalSessions.toLong().coerceAtLeast(0L) },
                cloudProfile?.totalPlays ?: 0L
            )

            val customThemesJson = PlaybackPreferences.encodeCustomThemes(currentSettings.customThemes)
                .takeIf { it.length <= 32768 }
            val deviceVolumesJson = currentSettings.deviceVolumes
                .takeIf { it.isNotEmpty() }
                ?.let { PlaybackPreferences.encodeDeviceVolumes(it) }
                ?.takeIf { it.length <= 8192 }
            val sessionJson = savedSession
                ?.let { PlaybackPreferences.encodeSavedSession(it) }
                ?.takeIf { it.length <= 49152 }
            val eventsJson = encodeListeningEventsForCloud(recentEvents, wrappedRollups)

            val profileFingerprint = computeProfileFingerprint(
                displayName = displayName,
                totalPlays = reconciledTotalPlays,
                totalListenMs = tasteProfile.totalListenTimeMs,
                topArtists = tasteProfile.topArtistNames,
                topGenres = tasteProfile.topGenres,
                recentSearches = currentSettings.recentSearches,
                tasteArtists = currentSettings.selectedOnboardingArtists,
                themeMode = currentSettings.themeMode.value,
                activeCustomThemeId = currentSettings.activeCustomThemeId,
                customThemesJson = customThemesJson,
                playbackSpeed = currentSettings.playbackSpeed,
                gapless = currentSettings.gaplessPlayback,
                crossfade = currentSettings.crossfadeSeconds,
                shuffle = currentSettings.shuffleEnabled,
                repeat = currentSettings.repeatMode.value,
                btVol = currentSettings.rememberBluetoothVolume,
                pauseDisconnect = currentSettings.pauseOnHeadsetDisconnect,
                deviceVolumesJson = deviceVolumesJson,
                eventsJson = eventsJson
            )
            val previousProfileHash = playbackPreferences.getLastSyncedProfileHashOnce()
            val shouldPushProfile = cloudProfileResult.isSuccess &&
                (isManual || cloudProfile == null || profileFingerprint != previousProfileHash)

            if (shouldPushProfile) {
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
                    listeningEventsJson = eventsJson,
                    totalPlays = reconciledTotalPlays
                )
                if (tasteRes.isSuccess) {
                    if (cloudProfile == null || profileFingerprint != previousProfileHash) {
                        pushedCount++
                    }
                } else {
                    failedCount++
                }
            }

            val syncedAtMs = System.currentTimeMillis()
            if (failedCount == 0) {
                playbackPreferences.recordSuccessfulSync(
                    syncedAtMs = syncedAtMs,
                    profileHash = profileFingerprint,
                    clearPending = true
                )
            }

            if (failedCount > 0 && pushedCount == 0 && pulledCount == 0 && deletedCount == 0 && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Log.w(TAG, "Delta sync failed for all $failedCount items; scheduling WorkManager retry.")
                Result.retry()
            } else {
                Log.d(
                    TAG,
                    "Delta Firestore sync complete: pushed=$pushedCount, pulled=$pulledCount, deleted=$deletedCount, failed=$failedCount"
                )
                Result.success(
                    workDataOf(
                        KEY_SYNCED_COUNT to pushedCount,
                        KEY_PULLED_COUNT to pulledCount,
                        KEY_DELETED_COUNT to deletedCount,
                        KEY_FAILED_COUNT to failedCount,
                        KEY_SYNCED_AT_MS to syncedAtMs
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error during delta Firestore sync", e)
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    private suspend fun emitProgress(
        phase: SyncPhase,
        current: Int,
        total: Int,
        headline: String,
        detail: String
    ) {
        runCatching {
            setProgress(
                workDataOf(
                    KEY_PROGRESS_PHASE to phase.name,
                    KEY_PROGRESS_CURRENT to current,
                    KEY_PROGRESS_TOTAL to total,
                    KEY_PROGRESS_HEADLINE to headline,
                    KEY_PROGRESS_DETAIL to detail
                )
            )
        }
    }

    private fun resolveCloudTrackTimestamp(cloud: CloudSavedTrack): Long {
        if (cloud.clientUpdatedAt > 0L) return cloud.clientUpdatedAt
        return cloud.updatedAt?.toDate()?.time ?: 0L
    }

    private fun resolveCloudPlaylistTimestamp(cloud: CloudPlaylist): Long {
        if (cloud.clientUpdatedAt > 0L) return cloud.clientUpdatedAt
        return cloud.updatedAt?.toDate()?.time ?: 0L
    }

    internal fun isTrackDirtyComparedToCloud(
        local: TrackEntity,
        cloud: CloudSavedTrack,
        resolvedCoverUrl: String?,
        mergedPlays: Long,
        mergedSkips: Long,
        mergedListened: Long,
        mergedLyrics: String?
    ): Boolean {
        if (local.isFavorite != cloud.favorite) return true
        if (local.title.trim() != cloud.title.trim()) return true
        if (local.artist.trim() != cloud.artist.trim()) return true
        if (local.album.trim() != cloud.album.orEmpty().trim()) return true
        if (local.genre.trim() != cloud.genre.orEmpty().trim()) return true
        if (local.releaseYear.trim() != cloud.releaseYear.orEmpty().trim()) return true
        if (local.durationMs > 0L && local.durationMs != cloud.durationMs) return true
        if (!local.spotifyTrackId.isNullOrBlank() && local.spotifyTrackId.trim() != cloud.itunesTrackId?.trim()) return true
        if (!resolvedCoverUrl.isNullOrBlank() && resolvedCoverUrl != cloud.coverUrl) return true
        if (mergedPlays > cloud.playCount) return true
        if (mergedSkips > cloud.skipCount) return true
        if (mergedListened > cloud.totalListenedMs) return true
        if (!mergedLyrics.isNullOrBlank() && mergedLyrics != cloud.lyrics?.trim()) return true
        return false
    }

    private fun isMonthlyRollupDirtyComparedToCloud(
        local: WrappedMonthlyRollupEntity,
        cloud: CloudMonthlyHistory
    ): Boolean {
        if (local.totalListenMs > cloud.totalListenMs) return true
        if (local.totalSessions.toLong() > cloud.totalSessions) return true
        if (local.completedSessions.toLong() > cloud.completedSessions) return true
        if (local.skippedSessions.toLong() > cloud.skippedSessions) return true
        if (local.songStatsJson != cloud.songStatsJson) return true
        if (local.artistStatsJson != cloud.artistStatsJson) return true
        if (local.genreStatsJson != cloud.genreStatsJson) return true
        if (local.hourlyMsJson != cloud.hourlyMsJson) return true
        if (local.weekdayMsJson != cloud.weekdayMsJson) return true
        if (local.dailyMinutesJson != cloud.dailyMinutesJson) return true
        return false
    }

    private fun trackSyncKey(title: String, artist: String): String =
        "${title.trim().lowercase()}|${artist.trim().lowercase()}"

    companion object {
        private const val TAG = "FirestoreSyncWorker"
        private const val MAX_RETRY_ATTEMPTS = 3
        private const val MAX_CLOUD_EVENTS_JSON_CHARS = 60_000

        /**
         * Stable SHA-256 fingerprint of user taste & preferences.
         * Deliberately excludes high-frequency volatile playback session JSON so ordinary
         * play/pause/seek progress never triggers noisy Firestore profile writes.
         */
        internal fun computeProfileFingerprint(
            displayName: String,
            totalPlays: Long,
            totalListenMs: Long,
            topArtists: List<String>,
            topGenres: List<String>,
            recentSearches: List<String>,
            tasteArtists: List<String>,
            themeMode: Int,
            activeCustomThemeId: String?,
            customThemesJson: String?,
            playbackSpeed: Float,
            gapless: Boolean,
            crossfade: Int,
            shuffle: Boolean,
            repeat: Int,
            btVol: Boolean,
            pauseDisconnect: Boolean,
            deviceVolumesJson: String?,
            eventsJson: String?
        ): String {
            val raw = listOf(
                displayName.trim(), totalPlays, totalListenMs,
                topArtists.joinToString(","), topGenres.joinToString(","),
                recentSearches.joinToString(","), tasteArtists.joinToString(","),
                themeMode, activeCustomThemeId.orEmpty(), customThemesJson.orEmpty(),
                playbackSpeed, gapless, crossfade, shuffle, repeat,
                btVol, pauseDisconnect, deviceVolumesJson.orEmpty(),
                eventsJson.orEmpty()
            ).joinToString("|")
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
            return digest.take(16).joinToString("") { "%02x".format(it) }
        }

        const val KEY_REASON = "sync_reason"
        const val KEY_SYNCED_COUNT = "synced_count"
        const val KEY_PULLED_COUNT = "pulled_count"
        const val KEY_DELETED_COUNT = "deleted_count"
        const val KEY_FAILED_COUNT = "failed_count"
        const val KEY_SYNCED_AT_MS = "synced_at_ms"

        const val KEY_PROGRESS_PHASE = "progress_phase"
        const val KEY_PROGRESS_CURRENT = "progress_current"
        const val KEY_PROGRESS_TOTAL = "progress_total"
        const val KEY_PROGRESS_HEADLINE = "progress_headline"
        const val KEY_PROGRESS_DETAIL = "progress_detail"

        fun encodeListeningEventsForCloud(
            events: List<ListeningEventEntity>,
            wrappedRollups: List<WrappedMonthlyRollupEntity> = emptyList()
        ): String? {
            if (events.isEmpty() && wrappedRollups.isEmpty()) return null
            val arr = JSONArray()
            var approxChars = 2

            val rollupEnvelope: JSONObject? = if (wrappedRollups.isNotEmpty()) {
                val encoded = AfterLifeWrappedEngine.encodeRollupsForCloud(wrappedRollups, maxChars = 22_000)
                if (encoded.length() > 0) {
                    JSONObject().apply { put("_wrappedRollups", encoded) }
                } else null
            } else null

            val reservedForRollups = rollupEnvelope?.toString()?.length?.plus(2) ?: 0
            val eventsBudget = (MAX_CLOUD_EVENTS_JSON_CHARS - reservedForRollups).coerceAtLeast(8_000)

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
                if (approxChars + serializedLen > eventsBudget) break
                arr.put(obj)
                approxChars += serializedLen
            }
            if (rollupEnvelope != null && approxChars + reservedForRollups <= MAX_CLOUD_EVENTS_JSON_CHARS) {
                arr.put(rollupEnvelope)
            }
            if (arr.length() == 0) return null
            return arr.toString().takeIf { it.length <= 65536 }
        }

        fun decodeWrappedRollupsFromCloudJson(raw: String): List<WrappedMonthlyRollupEntity> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val rollupsArr = obj.optJSONArray("_wrappedRollups")
                    if (rollupsArr != null) {
                        return@runCatching AfterLifeWrappedEngine.decodeRollupsFromCloud(rollupsArr)
                    }
                }
                emptyList()
            }.getOrDefault(emptyList())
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
