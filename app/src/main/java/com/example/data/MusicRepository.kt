package com.example.data

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.documentfile.provider.DocumentFile
import java.io.ByteArrayOutputStream
import com.example.data.local.DownloadTaskDao
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaylistDao
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistSummary
import com.example.data.local.PlaylistTrackCrossRef
import com.example.data.local.AfterLifeDatabase
import com.example.data.local.CachedLyricsDao
import com.example.data.local.CachedLyricsEntity
import com.example.data.local.LocalAudioFilterRules
import com.example.data.local.PlaybackPreferences
import com.example.data.local.TrackDao
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.data.metadata.LocalAudioMetadataParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

data class ImportResult(
    val importedCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val filteredCount: Int = 0,
    val removedCount: Int = 0
)

class MusicRepository(
    private val context: Context,
    database: AfterLifeDatabase,
    val metadataParser: LocalAudioMetadataParser,
    private val playbackPreferences: PlaybackPreferences? = null
) {
    private val trackDao: TrackDao = database.trackDao()
    private val playlistDao: PlaylistDao = database.playlistDao()
    private val listeningEventDao = database.listeningEventDao()
    private val wrappedRollupDao = database.wrappedRollupDao()
    private val syncTombstoneDao = database.syncTombstoneDao()
    private val cachedLyricsDao: CachedLyricsDao = database.cachedLyricsDao()
    val downloadTaskDao: DownloadTaskDao = database.downloadTaskDao()

    val allTracks: Flow<List<TrackEntity>> = trackDao.observeAllTracks()
    val allDownloadTasks: Flow<List<DownloadTaskEntity>> = downloadTaskDao.observeAllTasks()
    val recentListeningEvents: Flow<List<com.example.data.local.ListeningEventEntity>> =
        listeningEventDao.observeRecentEvents(500)
    val wrappedMonthlyRollups: Flow<List<com.example.data.local.WrappedMonthlyRollupEntity>> =
        wrappedRollupDao.observeAllRollups()

    val playlistSummaries: Flow<List<PlaylistSummary>> = combine(
        playlistDao.observeAllPlaylists(),
        playlistDao.observeAllCrossRefs(),
        trackDao.observeAllTracks()
    ) { playlists, refs, tracks ->
        val tracksById = tracks.associateBy { it.id }
        val refsByPlaylist = refs.groupBy { it.playlistId }
        playlists.map { playlist ->
            val playlistRefs = refsByPlaylist[playlist.id].orEmpty()
            val covers = playlistRefs
                .mapNotNull { tracksById[it.trackId]?.coverArtPath }
                .distinct()
                .take(4)
            PlaylistSummary(
                playlist = playlist,
                trackCount = playlistRefs.size,
                coverPaths = covers
            )
        }
    }

    fun observePlaylist(playlistId: Long): Flow<PlaylistEntity?> = playlistDao.observePlaylist(playlistId)

    fun observePlaylistTracks(playlistId: Long): Flow<List<TrackEntity>> =
        playlistDao.observeTracksForPlaylist(playlistId)

    suspend fun getAllTracksOnce(): List<TrackEntity> = trackDao.getAllTracksOnce()

    suspend fun getAllTracksWithLyricsOnce(): List<TrackEntity> = trackDao.getAllTracksWithLyricsOnce()

    suspend fun getAllPlaylistsOnce(): List<PlaylistEntity> = playlistDao.getAllPlaylistsOnce()

    suspend fun getTracksForPlaylistOnce(playlistId: Long): List<TrackEntity> =
        playlistDao.getTracksForPlaylistOnce(playlistId)

    suspend fun getTrackById(trackId: Long): TrackEntity? = trackDao.getTrackById(trackId)

    suspend fun importLocalAudioUris(
        uris: List<Uri>,
        applyRecordingFilter: Boolean = false
    ): ImportResult = withContext(Dispatchers.IO) {
        val prefs = playbackPreferences?.settingsFlow?.first()
        val filterRecordings = applyRecordingFilter && (prefs?.filterLocalRecordings ?: true)
        val minDurationSec = if (applyRecordingFilter) (prefs?.minTrackDurationSeconds ?: 30) else 0

        var imported = 0
        var skipped = 0
        var failed = 0
        var filtered = 0

        for (uri in uris) {
            try {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                    // Temporary picker URI if provider doesn't allow persistable grant
                }

                val uriString = uri.toString()
                if (trackDao.getTrackByUri(uriString) != null) {
                    skipped++
                    continue
                }

                val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                val docName = runCatching { DocumentFile.fromSingleUri(context, uri)?.name }.getOrNull()
                if (!LocalAudioFilterRules.isSupportedAudioFile(docName ?: uri.lastPathSegment, mimeType)) {
                    filtered++
                    continue
                }

                val parsed = metadataParser.parseUri(uri)

                if (filterRecordings && LocalAudioFilterRules.isLikelyLocalRecording(
                        displayName = docName ?: uri.lastPathSegment,
                        relativePath = uriString,
                        title = parsed.title,
                        artist = parsed.artist,
                        album = parsed.album,
                        mimeType = mimeType
                    )
                ) {
                    filtered++
                    continue
                }

                if (minDurationSec > 0 && !LocalAudioFilterRules.meetsMinimumDuration(parsed.durationMs, minDurationSec)) {
                    filtered++
                    continue
                }

                trackDao.insertTrack(
                    TrackEntity(
                        title = parsed.title,
                        artist = parsed.artist,
                        album = parsed.album,
                        genre = parsed.genre,
                        releaseYear = parsed.releaseYear,
                        durationMs = parsed.durationMs,
                        audioUri = uriString,
                        coverArtPath = parsed.coverArtPath,
                        sourceType = TrackSourceType.LOCAL_IMPORT,
                        lyrics = parsed.lyrics
                    )
                )
                imported++
            } catch (_: Exception) {
                failed++
            }
        }
        ImportResult(
            importedCount = imported,
            skippedCount = skipped,
            failedCount = failed,
            filteredCount = filtered
        )
    }

    suspend fun importLocalFolder(treeUri: Uri): ImportResult = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
        }

        val rootDir = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext ImportResult(0, 0, 1)

        val prefs = playbackPreferences?.settingsFlow?.first()
        val filterRecordings = prefs?.filterLocalRecordings ?: true

        val audioUris = mutableListOf<Uri>()
        collectAudioDocumentUris(
            dir = rootDir,
            out = audioUris,
            maxDepth = 4,
            skipRecorderFolders = filterRecordings
        )
        importLocalAudioUris(audioUris, applyRecordingFilter = true)
    }

    /**
     * Automatically scans supported music files (FLAC, WAV, AIFF, OPUS, M4A, MP3, OGG, AAC, etc.)
     * indexed across device storage via Android MediaStore.Audio.Media while skipping local
     * voice/call recordings and safely removing previously imported recordings from the library.
     */
    suspend fun scanDeviceMediaStoreAudio(
        addedAfterEpochSeconds: Long? = null,
        filterLocalRecordingsOverride: Boolean? = null,
        minDurationSecondsOverride: Int? = null
    ): ImportResult = withContext(Dispatchers.IO) {
        val prefs = playbackPreferences?.settingsFlow?.first()
        val filterRecordings = filterLocalRecordingsOverride ?: prefs?.filterLocalRecordings ?: true
        val minDurationSec = minDurationSecondsOverride ?: prefs?.minTrackDurationSeconds ?: 30
        val minDurationMs = (minDurationSec * 1000L).coerceAtLeast(5000L)

        var imported = 0
        var skipped = 0
        var failed = 0
        var filtered = 0

        val existingTracks = trackDao.getAllTracksOnce()
        val existingUris = existingTracks.map { it.audioUri }.toHashSet()
        val existingIdentityKeys = existingTracks.mapNotNull { t ->
            val normT = normalizeIdentityToken(t.title)
            val normA = normalizeIdentityToken(t.artist)
            if (normT.isNotBlank() && normA.isNotBlank()) "$normT|$normA" else null
        }.toHashSet()

        val projectionList = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.IS_MUSIC,
            MediaStore.Audio.Media.IS_RINGTONE,
            MediaStore.Audio.Media.IS_ALARM,
            MediaStore.Audio.Media.IS_NOTIFICATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projectionList.add(MediaStore.Audio.Media.RELATIVE_PATH)
        } else {
            @Suppress("DEPRECATION")
            projectionList.add(MediaStore.Audio.Media.DATA)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            projectionList.add(MediaStore.Audio.Media.IS_RECORDING)
        }

        val selection: String
        val selectionArgs: Array<String>
        val effectiveQueryMinMs = if (minDurationSec <= 0) 1000L else minDurationMs
        if (addedAfterEpochSeconds != null && addedAfterEpochSeconds > 0L) {
            selection = "${MediaStore.Audio.Media.DURATION} >= ? AND ${MediaStore.Audio.Media.DATE_ADDED} >= ?"
            selectionArgs = arrayOf(effectiveQueryMinMs.toString(), addedAfterEpochSeconds.toString())
        } else {
            selection = "${MediaStore.Audio.Media.DURATION} >= ?"
            selectionArgs = arrayOf(effectiveQueryMinMs.toString())
        }
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        val cursor = try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projectionList.toTypedArray(),
                selection,
                selectionArgs,
                sortOrder
            )
        } catch (_: SecurityException) {
            return@withContext ImportResult(0, 0, 1)
        }

        cursor?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = c.getColumnIndex(MediaStore.Audio.Media.TITLE)
            val artistCol = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
            val albumCol = c.getColumnIndex(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = c.getColumnIndex(MediaStore.Audio.Media.DURATION)
            val yearCol = c.getColumnIndex(MediaStore.Audio.Media.YEAR)
            val displayNameCol = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
            val mimeTypeCol = c.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
            val isMusicCol = c.getColumnIndex(MediaStore.Audio.Media.IS_MUSIC)
            val isRingtoneCol = c.getColumnIndex(MediaStore.Audio.Media.IS_RINGTONE)
            val isAlarmCol = c.getColumnIndex(MediaStore.Audio.Media.IS_ALARM)
            val isNotificationCol = c.getColumnIndex(MediaStore.Audio.Media.IS_NOTIFICATION)
            val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                c.getColumnIndex(MediaStore.Audio.Media.DATA)
            }
            val isRecordingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                c.getColumnIndex(MediaStore.Audio.Media.IS_RECORDING)
            } else {
                -1
            }

            while (c.moveToNext()) {
                try {
                    val mediaId = c.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        mediaId
                    )
                    val uriString = contentUri.toString()

                    val displayName = if (displayNameCol >= 0) c.getString(displayNameCol).orEmpty() else ""
                    val mimeType = if (mimeTypeCol >= 0) c.getString(mimeTypeCol).orEmpty() else ""
                    val relativePath = if (pathCol >= 0) c.getString(pathCol).orEmpty() else ""
                    val msTitle = if (titleCol >= 0) c.getString(titleCol).orEmpty().trim() else ""
                    val msArtist = if (artistCol >= 0) c.getString(artistCol).orEmpty().trim() else ""
                    val msAlbum = if (albumCol >= 0) c.getString(albumCol).orEmpty().trim() else ""
                    val msAlbumId = if (albumIdCol >= 0) c.getLong(albumIdCol) else 0L
                    val msDuration = if (durationCol >= 0) c.getLong(durationCol) else 0L
                    val msYear = if (yearCol >= 0) c.getInt(yearCol).takeIf { it > 0 }?.toString().orEmpty() else ""
                    val isMusic = isMusicCol >= 0 && c.getInt(isMusicCol) != 0
                    val isRingtone = isRingtoneCol >= 0 && c.getInt(isRingtoneCol) != 0
                    val isAlarm = isAlarmCol >= 0 && c.getInt(isAlarmCol) != 0
                    val isNotification = isNotificationCol >= 0 && c.getInt(isNotificationCol) != 0
                    val isRecording = isRecordingCol >= 0 && c.getInt(isRecordingCol) != 0

                    if (!LocalAudioFilterRules.isSupportedAudioFile(displayName, mimeType)) {
                        filtered++
                        continue
                    }

                    if (filterRecordings && LocalAudioFilterRules.isLikelyLocalRecording(
                            displayName = displayName,
                            relativePath = relativePath,
                            title = msTitle,
                            artist = msArtist,
                            album = msAlbum,
                            mimeType = mimeType,
                            isRecordingFlag = isRecording,
                            isRingtoneFlag = isRingtone,
                            isAlarmFlag = isAlarm,
                            isNotificationFlag = isNotification,
                            isMusicFlag = isMusic
                        )
                    ) {
                        filtered++
                        continue
                    }

                    if (uriString in existingUris) {
                        skipped++
                        continue
                    }
                    existingUris.add(uriString)

                    val parsed = runCatching { metadataParser.parseUri(contentUri) }.getOrNull()

                    var coverPath = parsed?.coverArtPath
                    if (coverPath == null) {
                        coverPath = extractMediaStoreAlbumArt(contentUri, msAlbumId)
                    }

                    val cleanMsArtist = msArtist.takeIf { it.isNotBlank() && !it.equals("<unknown>", ignoreCase = true) }
                    val cleanMsAlbum = msAlbum.takeIf { it.isNotBlank() && !it.equals("<unknown>", ignoreCase = true) }
                    val fallbackTitle = displayName.substringBeforeLast('.').ifBlank { "Untitled Track" }

                    val finalTitle = parsed?.title?.takeIf { it.isNotBlank() && it != "Untitled Track" }
                        ?: msTitle.takeIf { it.isNotBlank() && !it.equals("<unknown>", ignoreCase = true) }
                        ?: fallbackTitle
                    val finalArtist = parsed?.artist?.takeIf { it.isNotBlank() && it != "Unknown Artist" }
                        ?: cleanMsArtist
                        ?: "Unknown Artist"
                    val finalAlbum = parsed?.album?.takeIf { it.isNotBlank() && it != "Local Music" }
                        ?: cleanMsAlbum
                        ?: "Local Music"
                    val finalYear = parsed?.releaseYear?.takeIf { it.isNotBlank() } ?: msYear
                    val finalDuration = (parsed?.durationMs ?: 0L).takeIf { it > 0L } ?: msDuration

                    if (minDurationSec > 0 && !LocalAudioFilterRules.meetsMinimumDuration(finalDuration, minDurationSec)) {
                        filtered++
                        continue
                    }

                    val identityKey = "${normalizeIdentityToken(finalTitle)}|${normalizeIdentityToken(finalArtist)}"
                    if (identityKey != "|" && identityKey in existingIdentityKeys) {
                        skipped++
                        continue
                    }
                    if (identityKey != "|") {
                        existingIdentityKeys.add(identityKey)
                    }

                    trackDao.insertTrack(
                        TrackEntity(
                            title = finalTitle,
                            artist = finalArtist,
                            album = finalAlbum,
                            genre = parsed?.genre.orEmpty(),
                            releaseYear = finalYear,
                            durationMs = finalDuration,
                            audioUri = uriString,
                            coverArtPath = coverPath,
                            sourceType = TrackSourceType.LOCAL_IMPORT,
                            lyrics = parsed?.lyrics
                        )
                    )
                    imported++
                } catch (_: Exception) {
                    failed++
                }
            }
        }

        val removedExisting = if (filterRecordings || minDurationSec > 0) {
            cleanupLocalRecordings(
                filterRecordings = filterRecordings,
                minDurationSeconds = minDurationSec
            )
        } else {
            0
        }

        ImportResult(
            importedCount = imported,
            skippedCount = skipped,
            failedCount = failed,
            filteredCount = filtered,
            removedCount = removedExisting
        )
    }

    /**
     * Safely removes already-imported local voice memos, call recordings, and short clips
     * from the afterlife Room library only — never deletes any audio files from phone storage
     * and never touches downloaded songs.
     */
    suspend fun cleanupLocalRecordings(
        filterRecordings: Boolean = true,
        minDurationSeconds: Int = 30
    ): Int = withContext(Dispatchers.IO) {
        if (!filterRecordings && minDurationSeconds <= 0) return@withContext 0

        val localTracks = trackDao.getAllTracksOnce()
            .filter { it.sourceType == TrackSourceType.LOCAL_IMPORT }
        if (localTracks.isEmpty()) return@withContext 0

        val mediaStoreByUri = queryMediaStoreAudioSignals()
        var removedCount = 0

        for (track in localTracks) {
            val msSignal = mediaStoreByUri[track.audioUri]
            val effectiveDurationMs = track.durationMs.takeIf { it > 0L } ?: (msSignal?.durationMs ?: 0L)

            val shouldRemoveForDuration = minDurationSeconds > 0 &&
                !LocalAudioFilterRules.meetsMinimumDuration(effectiveDurationMs, minDurationSeconds)

            val shouldRemoveAsRecording = filterRecordings && (
                LocalAudioFilterRules.isLikelyLocalRecording(
                    displayName = msSignal?.displayName ?: runCatching { Uri.parse(track.audioUri).lastPathSegment }.getOrNull(),
                    relativePath = msSignal?.relativePath ?: track.audioUri,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    mimeType = msSignal?.mimeType,
                    isRecordingFlag = msSignal?.isRecording == true,
                    isRingtoneFlag = msSignal?.isRingtone == true,
                    isAlarmFlag = msSignal?.isAlarm == true,
                    isNotificationFlag = msSignal?.isNotification == true,
                    isMusicFlag = msSignal?.isMusic == true
                )
            )

            if (shouldRemoveForDuration || shouldRemoveAsRecording) {
                trackDao.deleteTrackById(track.id)
                removedCount++
            }
        }

        removedCount
    }

    private data class MediaStoreAudioSignal(
        val displayName: String,
        val relativePath: String,
        val mimeType: String,
        val durationMs: Long,
        val isMusic: Boolean,
        val isRecording: Boolean,
        val isRingtone: Boolean,
        val isAlarm: Boolean,
        val isNotification: Boolean
    )

    private fun queryMediaStoreAudioSignals(): Map<String, MediaStoreAudioSignal> {
        val result = mutableMapOf<String, MediaStoreAudioSignal>()
        val projectionList = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.IS_MUSIC,
            MediaStore.Audio.Media.IS_RINGTONE,
            MediaStore.Audio.Media.IS_ALARM,
            MediaStore.Audio.Media.IS_NOTIFICATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projectionList.add(MediaStore.Audio.Media.RELATIVE_PATH)
        } else {
            @Suppress("DEPRECATION")
            projectionList.add(MediaStore.Audio.Media.DATA)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            projectionList.add(MediaStore.Audio.Media.IS_RECORDING)
        }

        val cursor = try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projectionList.toTypedArray(),
                null,
                null,
                null
            )
        } catch (_: SecurityException) {
            null
        } ?: return result

        cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val displayNameCol = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
            val mimeTypeCol = c.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
            val durationCol = c.getColumnIndex(MediaStore.Audio.Media.DURATION)
            val isMusicCol = c.getColumnIndex(MediaStore.Audio.Media.IS_MUSIC)
            val isRingtoneCol = c.getColumnIndex(MediaStore.Audio.Media.IS_RINGTONE)
            val isAlarmCol = c.getColumnIndex(MediaStore.Audio.Media.IS_ALARM)
            val isNotificationCol = c.getColumnIndex(MediaStore.Audio.Media.IS_NOTIFICATION)
            val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                c.getColumnIndex(MediaStore.Audio.Media.DATA)
            }
            val isRecordingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                c.getColumnIndex(MediaStore.Audio.Media.IS_RECORDING)
            } else {
                -1
            }

            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val uriString = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    id
                ).toString()
                result[uriString] = MediaStoreAudioSignal(
                    displayName = if (displayNameCol >= 0) c.getString(displayNameCol).orEmpty() else "",
                    relativePath = if (pathCol >= 0) c.getString(pathCol).orEmpty() else "",
                    mimeType = if (mimeTypeCol >= 0) c.getString(mimeTypeCol).orEmpty() else "",
                    durationMs = if (durationCol >= 0) c.getLong(durationCol) else 0L,
                    isMusic = isMusicCol >= 0 && c.getInt(isMusicCol) != 0,
                    isRecording = isRecordingCol >= 0 && c.getInt(isRecordingCol) != 0,
                    isRingtone = isRingtoneCol >= 0 && c.getInt(isRingtoneCol) != 0,
                    isAlarm = isAlarmCol >= 0 && c.getInt(isAlarmCol) != 0,
                    isNotification = isNotificationCol >= 0 && c.getInt(isNotificationCol) != 0
                )
            }
        }
        return result
    }

    private suspend fun extractMediaStoreAlbumArt(contentUri: Uri, albumId: Long): String? {
        val albumKey = if (albumId > 0L) "ms_album_$albumId" else null
        if (albumKey != null) {
            metadataParser.hasCachedCover(albumKey)?.let { return it }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val thumbPath = runCatching {
                val bitmap = context.contentResolver.loadThumbnail(contentUri, Size(320, 320), null)
                val bytes = try {
                    val out = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 84, out)
                    out.toByteArray()
                } finally {
                    bitmap.recycle()
                }
                if (bytes.isNotEmpty()) {
                    val key = albumKey ?: "ms_uri_${contentUri.hashCode()}"
                    metadataParser.saveCoverBytes(bytes, key = key)
                } else {
                    null
                }
            }.getOrNull()
            if (thumbPath != null) return thumbPath
        }
        if (albumId <= 0L) return null
        return try {
            val albumArtUri = ContentUris.withAppendedId(
                Uri.parse("content://media/external/audio/albumart"),
                albumId
            )
            context.contentResolver.openInputStream(albumArtUri)?.use { input ->
                val bytes = input.readBytes()
                if (bytes.isNotEmpty()) {
                    metadataParser.saveCoverBytes(bytes, key = "ms_album_$albumId")
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Recovers cover artwork for already-imported tracks whose coverArtPath is null or missing
     * on disk (e.g., files scanned before Android 10+ loadThumbnail support was added).
     */
    suspend fun repairMissingLocalCovers(): Int = withContext(Dispatchers.IO) {
        var repaired = 0
        val tracks = trackDao.getAllTracksOnce()
        for (track in tracks) {
            val currentPath = track.coverArtPath
            val hasValidFile = !currentPath.isNullOrBlank() && (
                currentPath.startsWith("http://", ignoreCase = true) ||
                    currentPath.startsWith("https://", ignoreCase = true) ||
                    currentPath.startsWith("content://", ignoreCase = true) ||
                    File(currentPath).exists()
                )
            if (hasValidFile) continue

            val recoveredPath = runCatching {
                when {
                    track.audioUri.startsWith("file://") -> {
                        val path = Uri.parse(track.audioUri).path
                        val file = path?.let { File(it) }
                        if (file != null && file.exists()) {
                            metadataParser.parseFile(file, skipCoverExtraction = false).coverArtPath
                        } else null
                    }
                    track.audioUri.startsWith("content://") -> {
                        val uri = Uri.parse(track.audioUri)
                        extractMediaStoreAlbumArt(uri, 0L)
                            ?: metadataParser.parseUri(uri).coverArtPath
                    }
                    else -> null
                }
            }.getOrNull()

            if (!recoveredPath.isNullOrBlank()) {
                trackDao.updateCoverArtPath(track.id, recoveredPath)
                repaired++
            }
        }
        repaired
    }

    private fun collectAudioDocumentUris(
        dir: DocumentFile,
        out: MutableList<Uri>,
        maxDepth: Int,
        skipRecorderFolders: Boolean
    ) {
        if (maxDepth < 0) return
        if (skipRecorderFolders && LocalAudioFilterRules.isRecorderDirectoryPath(dir.name ?: dir.uri.toString())) {
            return
        }
        for (child in dir.listFiles()) {
            if (child.isDirectory) {
                collectAudioDocumentUris(
                    dir = child,
                    out = out,
                    maxDepth = maxDepth - 1,
                    skipRecorderFolders = skipRecorderFolders
                )
            } else if (child.isFile) {
                if (LocalAudioFilterRules.isSupportedAudioFile(child.name, child.type)) {
                    out.add(child.uri)
                }
            }
        }
    }

    suspend fun registerDownloadedTrack(
        audioFile: File,
        title: String,
        artist: String,
        album: String,
        releaseYear: String,
        coverArtPath: String?,
        spotifyTrackId: String?,
        spotifyAlbumId: String?,
        spotifyArtistId: String?,
        lyrics: String? = null,
        remoteCoverUrl: String? = null,
        persistedAudioUri: String? = null
    ): TrackEntity = withContext(Dispatchers.IO) {
        val parsed = metadataParser.parseFile(
            file = audioFile,
            skipCoverExtraction = !coverArtPath.isNullOrBlank()
        )
        val uriString = persistedAudioUri?.takeIf { it.isNotBlank() } ?: Uri.fromFile(audioFile).toString()
        val existing = trackDao.getTrackByUri(uriString)
            ?: spotifyTrackId?.takeIf { it.isNotBlank() }?.let { trackDao.getTrackBySpotifyTrackId(it) }
        val finalLyrics = lyrics?.takeIf { it.isNotBlank() } ?: parsed.lyrics ?: existing?.lyrics
        val resolvedRemoteCover = remoteCoverUrl?.trim()?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: coverArtPath?.trim()?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: existing?.remoteCoverUrl
        val now = System.currentTimeMillis()
        val entity = TrackEntity(
            id = existing?.id ?: 0L,
            title = title.ifBlank { parsed.title },
            artist = artist.ifBlank { parsed.artist },
            album = album.ifBlank { parsed.album },
            genre = parsed.genre.ifBlank { existing?.genre.orEmpty() },
            releaseYear = releaseYear.ifBlank { parsed.releaseYear },
            durationMs = if (parsed.durationMs > 0L) parsed.durationMs else (existing?.durationMs ?: 0L),
            audioUri = uriString,
            coverArtPath = coverArtPath ?: parsed.coverArtPath ?: existing?.coverArtPath,
            remoteCoverUrl = resolvedRemoteCover,
            sourceType = TrackSourceType.YT_DOWNLOAD,
            spotifyTrackId = spotifyTrackId ?: existing?.spotifyTrackId,
            spotifyAlbumId = spotifyAlbumId ?: existing?.spotifyAlbumId,
            spotifyArtistId = spotifyArtistId ?: existing?.spotifyArtistId,
            isFavorite = existing?.isFavorite ?: false,
            playCount = existing?.playCount ?: 0,
            skipCount = existing?.skipCount ?: 0,
            totalListenedMs = existing?.totalListenedMs ?: 0L,
            addedAt = existing?.addedAt ?: now,
            lastPlayedAt = existing?.lastPlayedAt,
            updatedAt = now,
            lyrics = finalLyrics
        )
        val insertedId = trackDao.insertTrack(entity)
        val saved = entity.copy(id = insertedId)
        mergeStreamedHistoryIntoTrack(saved)
    }

    /**
     * Merges any previously recorded online-stream listening events (stored while the track had a
     * synthetic negative ID) into the newly persisted Room track using canonical catalog ID first
     * and cautious normalized title + primary artist + duration tolerance as fallback.
     */
    private suspend fun mergeStreamedHistoryIntoTrack(track: TrackEntity): TrackEntity {
        val unlinked = listeningEventDao.getUnlinkedStreamEvents()
        if (unlinked.isEmpty()) return track

        val catalogId = track.spotifyTrackId?.trim()?.takeIf { it.isNotBlank() }
        val normTitle = normalizeIdentityToken(track.title)
        val primaryArtist = extractPrimaryArtistToken(track.artist)

        val matched = unlinked.filter { ev ->
            val evCatalogId = ev.spotifyTrackId?.trim()?.takeIf { it.isNotBlank() }
            if (catalogId != null && evCatalogId != null) {
                evCatalogId == catalogId
            } else {
                val titleMatches = normTitle.isNotBlank() && normalizeIdentityToken(ev.title) == normTitle
                val artistMatches = primaryArtist.isNotBlank() &&
                    extractPrimaryArtistToken(ev.artist) == primaryArtist
                val durationCompatible = track.durationMs <= 0L || ev.trackDurationMs <= 0L ||
                    kotlin.math.abs(track.durationMs - ev.trackDurationMs) <= 15_000L
                titleMatches && artistMatches && durationCompatible
            }
        }
        if (matched.isEmpty()) return track

        listeningEventDao.relinkEventsToTrack(matched.map { it.id }, track.id)

        val mergedPlays = track.playCount + matched.size
        val mergedSkips = track.skipCount + matched.count { it.wasSkipped }
        val mergedListenedMs = track.totalListenedMs + matched.sumOf { it.listenedMs.coerceAtLeast(0L) }
        val latestEventAt = matched.maxOfOrNull { it.startedAt }
        val mergedLastPlayed = when {
            latestEventAt == null -> track.lastPlayedAt
            track.lastPlayedAt == null -> latestEventAt
            else -> maxOf(track.lastPlayedAt, latestEventAt)
        }
        trackDao.mergeCloudListeningStats(
            trackId = track.id,
            playCount = mergedPlays,
            skipCount = mergedSkips,
            totalListenedMs = mergedListenedMs,
            lastPlayedAt = mergedLastPlayed
        )
        return track.copy(
            playCount = mergedPlays,
            skipCount = mergedSkips,
            totalListenedMs = mergedListenedMs,
            lastPlayedAt = mergedLastPlayed
        )
    }

    private fun normalizeIdentityToken(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun extractPrimaryArtistToken(raw: String): String {
        val primary = raw
            .split(Regex("""(?i)\s*(?:,|&|\bfeat\.?|\bft\.?|\bfeaturing\b|×|\bx\b)\s*"""))
            .firstOrNull()
            .orEmpty()
        return normalizeIdentityToken(primary)
    }

    suspend fun saveTrackLyrics(trackId: Long, lyrics: String?): TrackEntity? = withContext(Dispatchers.IO) {
        val cleaned = lyrics
            ?.replace("\r\n", "\n")
            ?.replace('\r', '\n')
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        trackDao.updateLyrics(trackId, cleaned)
        val updated = trackDao.getTrackById(trackId)
        if (updated != null && updated.audioUri.startsWith("file://")) {
            val filePath = Uri.parse(updated.audioUri).path
            if (filePath != null) {
                metadataParser.embedLyricsOnly(File(filePath), cleaned)
            }
        }
        updated
    }

    suspend fun updateTrackLyricsIfBlank(trackId: Long, lyrics: String?) = withContext(Dispatchers.IO) {
        val cleaned = lyrics
            ?.replace("\r\n", "\n")
            ?.replace('\r', '\n')
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return@withContext
        trackDao.updateLyricsIfBlank(trackId, cleaned)
    }

    suspend fun extractAndCacheEmbeddedLyrics(track: TrackEntity): TrackEntity? = withContext(Dispatchers.IO) {
        if (!track.lyrics.isNullOrBlank()) return@withContext track
        val extracted = metadataParser.extractEmbeddedLyrics(track.audioUri) ?: return@withContext null
        trackDao.updateLyrics(track.id, extracted)
        trackDao.getTrackById(track.id) ?: track.copy(lyrics = extracted)
    }

    fun buildLyricsCacheKey(title: String, artist: String, catalogTrackId: String?): String {
        val cleanCatalog = catalogTrackId?.trim()?.takeIf { it.isNotBlank() }
        if (cleanCatalog != null) {
            return "cid:${cleanCatalog.lowercase()}"
        }
        return "ta:${normalizeIdentityToken(title)}|${normalizeIdentityToken(artist)}"
    }

    suspend fun getCachedLyrics(
        title: String,
        artist: String,
        catalogTrackId: String? = null
    ): CachedLyricsEntity? = withContext(Dispatchers.IO) {
        val cleanCatalog = catalogTrackId?.trim()?.takeIf { it.isNotBlank() }
        if (cleanCatalog != null) {
            cachedLyricsDao.getByKey("cid:${cleanCatalog.lowercase()}")?.let { return@withContext it }
            cachedLyricsDao.getByCatalogId(cleanCatalog)?.let { return@withContext it }
        }
        val fallbackKey = "ta:${normalizeIdentityToken(title)}|${normalizeIdentityToken(artist)}"
        cachedLyricsDao.getByKey(fallbackKey)
    }

    suspend fun saveCachedLyrics(
        title: String,
        artist: String,
        catalogTrackId: String?,
        lyrics: String,
        isSynced: Boolean,
        source: String = "lrclib"
    ) = withContext(Dispatchers.IO) {
        val cleaned = lyrics
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()
        if (cleaned.isBlank()) return@withContext
        val cleanCatalog = catalogTrackId?.trim()?.takeIf { it.isNotBlank() }
        val primaryKey = buildLyricsCacheKey(title, artist, cleanCatalog)
        val now = System.currentTimeMillis()
        val existing = cachedLyricsDao.getByKey(primaryKey)
        // Never downgrade synced cached lyrics to plain text
        if (existing != null && existing.isSynced && !isSynced) return@withContext
        cachedLyricsDao.upsert(
            CachedLyricsEntity(
                cacheKey = primaryKey,
                title = title.trim(),
                artist = artist.trim(),
                catalogTrackId = cleanCatalog,
                lyrics = cleaned,
                isSynced = isSynced,
                source = source,
                fetchedAtMs = now
            )
        )
    }

    suspend fun findTrackByOutputPath(outputFilePath: String?): TrackEntity? = withContext(Dispatchers.IO) {
        if (outputFilePath.isNullOrBlank()) return@withContext null
        val uriString = Uri.fromFile(File(outputFilePath)).toString()
        trackDao.getTrackByUri(uriString)
    }

    suspend fun toggleFavorite(track: TrackEntity) {
        trackDao.setFavorite(track.id, !track.isFavorite)
    }

    suspend fun setFavorite(trackId: Long, isFavorite: Boolean) {
        trackDao.setFavorite(trackId, isFavorite)
    }

    suspend fun recordPlay(trackId: Long) {
        trackDao.recordPlay(trackId)
    }

    suspend fun recordListeningEvent(
        event: com.example.data.local.ListeningEventEntity
    ) = withContext(Dispatchers.IO) {
        val existing = event.sessionKey?.takeIf { it.isNotBlank() }?.let { key ->
            listeningEventDao.getEventBySessionKey(key)
        }
        val toSave = if (existing != null) {
            event.copy(
                id = existing.id,
                listenedMs = maxOf(existing.listenedMs, event.listenedMs),
                wasCompleted = existing.wasCompleted || event.wasCompleted,
                wasSkipped = !existing.wasCompleted && !event.wasCompleted && (existing.wasSkipped || event.wasSkipped)
            )
        } else {
            event
        }
        listeningEventDao.insertEvent(toSave)

        val prevListened = existing?.listenedMs ?: 0L
        val prevCompleted = if (existing?.wasCompleted == true) 1 else 0
        val nextCompleted = if (toSave.wasCompleted) 1 else 0
        val prevSkipped = if (existing?.wasSkipped == true) 1 else 0
        val nextSkipped = if (toSave.wasSkipped) 1 else 0
        val listenedDelta = (toSave.listenedMs - prevListened).coerceAtLeast(0L)
        val completedDelta = (nextCompleted - prevCompleted).coerceAtLeast(0)
        val skipDelta = (nextSkipped - prevSkipped).coerceAtLeast(0)

        if (toSave.trackId > 0L && (listenedDelta > 0L || skipDelta > 0)) {
            trackDao.recordListeningOutcome(
                trackId = toSave.trackId,
                skipDelta = skipDelta,
                listenedDeltaMs = listenedDelta
            )
        }

        // Incrementally update permanent monthly rollup for fast Monthly/Yearly Wrapped & cloud sync
        if (toSave.startedAt > 0L && (existing == null || listenedDelta > 0L || completedDelta > 0 || skipDelta > 0)) {
            val (ym, _, _) = com.example.data.discovery.AfterLifeWrappedEngine.yearMonthFromTimestamp(toSave.startedAt)
            val currentRollup = wrappedRollupDao.getRollupByYearMonth(ym)
            val updatedRollup = com.example.data.discovery.AfterLifeWrappedEngine.applyEventDelta(
                existing = currentRollup,
                event = toSave,
                isNewSession = existing == null,
                listenedDeltaMs = listenedDelta,
                completedDelta = completedDelta,
                skippedDelta = skipDelta
            )
            wrappedRollupDao.upsertRollup(updatedRollup)
        }
    }

    suspend fun getRecentListeningEventsOnce(limit: Int = 1000): List<com.example.data.local.ListeningEventEntity> =
        listeningEventDao.getRecentEventsOnce(limit)

    suspend fun getListeningEventsInRange(
        startMs: Long,
        endMs: Long,
        limit: Int = 5000
    ): List<com.example.data.local.ListeningEventEntity> =
        listeningEventDao.getEventsInRange(startMs = startMs, endMs = endMs, limit = limit)

    suspend fun getListeningEventsPage(
        limit: Int,
        offset: Int
    ): List<com.example.data.local.ListeningEventEntity> =
        listeningEventDao.getEventsPage(limit = limit, offset = offset)

    suspend fun getTotalListeningEventCount(): Int =
        listeningEventDao.getTotalEventCount()

    suspend fun getEarliestListeningEventTimestamp(): Long? =
        listeningEventDao.getEarliestEventTimestamp()

    suspend fun getWrappedRollupsOnce(): List<com.example.data.local.WrappedMonthlyRollupEntity> =
        wrappedRollupDao.getAllRollupsOnce()

    suspend fun mergeWrappedRollups(
        incoming: List<com.example.data.local.WrappedMonthlyRollupEntity>
    ): Int = withContext(Dispatchers.IO) {
        if (incoming.isEmpty()) return@withContext 0
        val existingByYm = wrappedRollupDao.getAllRollupsOnce().associateBy { it.yearMonth }
        val merged = incoming.map { item ->
            com.example.data.discovery.AfterLifeWrappedEngine.mergeRollups(
                local = existingByYm[item.yearMonth],
                incoming = item
            )
        }
        wrappedRollupDao.upsertRollups(merged)
        merged.size
    }

    suspend fun ensureWrappedRollupsBackfilled() = withContext(Dispatchers.IO) {
        if (wrappedRollupDao.getAllRollupsOnce().isNotEmpty()) return@withContext
        reconcileRollupsFromAllEvents()
    }

    /**
     * Pages through every stored listening event across all years, accumulates monthly rollups
     * in a single pass, and merges monotonically into `wrapped_monthly_rollups`.
     */
    suspend fun reconcileRollupsFromAllEvents() = withContext(Dispatchers.IO) {
        val pageSize = 1000
        var offset = 0
        val nowMs = System.currentTimeMillis()
        val byMonth = mutableMapOf<String, com.example.data.discovery.AfterLifeWrappedEngine.ParsedRollup>()
        while (true) {
            val page = listeningEventDao.getEventsPage(limit = pageSize, offset = offset)
            if (page.isEmpty()) break
            for (ev in page) {
                if (ev.startedAt <= 0L) continue
                val (ym, year, month) = com.example.data.discovery.AfterLifeWrappedEngine.yearMonthFromTimestamp(ev.startedAt)
                if (year !in 2000..2100 || month !in 1..12) continue
                val parsed = byMonth.getOrPut(ym) {
                    com.example.data.discovery.AfterLifeWrappedEngine.emptyParsedRollup(year, month, nowMs)
                }
                com.example.data.discovery.AfterLifeWrappedEngine.applyEventDeltaInPlace(
                    parsed = parsed,
                    event = ev,
                    isNewSession = true,
                    listenedDeltaMs = ev.listenedMs.coerceAtLeast(0L),
                    completedDelta = if (ev.wasCompleted) 1 else 0,
                    skippedDelta = if (ev.wasSkipped) 1 else 0,
                    nowMs = nowMs
                )
            }
            if (page.size < pageSize) break
            offset += pageSize
        }
        if (byMonth.isNotEmpty()) {
            val rebuilt = byMonth.values.map { it.toEntity() }.sortedByDescending { it.yearMonth }
            mergeWrappedRollups(rebuilt)
        }
    }

    suspend fun importListeningEvents(
        events: List<com.example.data.local.ListeningEventEntity>,
        updateRollups: Boolean = true
    ): Int = withContext(Dispatchers.IO) {
        if (events.isEmpty()) return@withContext 0
        val existingTracks = trackDao.getAllTracksOnce()
        val trackIdByKey = existingTracks.associate { track ->
            "${normalizeIdentityToken(track.title)}|${extractPrimaryArtistToken(track.artist)}" to track.id
        }
        val trackIdByCatalog = existingTracks.mapNotNull { track ->
            track.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { it to track.id }
        }.toMap()

        val normalized = events.mapNotNull { ev ->
            val cleanTitle = ev.title.trim()
            val cleanArtist = ev.artist.trim().ifBlank { "Unknown Artist" }
            if (cleanTitle.isBlank()) return@mapNotNull null
            val resolvedTrackId = ev.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { trackIdByCatalog[it] }
                ?: trackIdByKey["${normalizeIdentityToken(cleanTitle)}|${extractPrimaryArtistToken(cleanArtist)}"]
                ?: 0L
            val stableSessionKey = ev.sessionKey?.takeIf { it.isNotBlank() }
                ?: "imp_${ev.startedAt}_${normalizeIdentityToken(cleanTitle).take(24)}_${extractPrimaryArtistToken(cleanArtist).take(20)}"
            ev.copy(
                id = 0L,
                trackId = resolvedTrackId,
                title = cleanTitle,
                artist = cleanArtist,
                sessionKey = stableSessionKey
            )
        }
        if (normalized.isEmpty()) return@withContext 0
        val inserted = listeningEventDao.insertEventsIgnoreDuplicates(normalized)
        val newlyInsertedEvents = normalized.filterIndexed { idx, _ -> inserted.getOrElse(idx) { -1L } > 0L }
        if (updateRollups && newlyInsertedEvents.isNotEmpty()) {
            val rollupsFromImport = com.example.data.discovery.AfterLifeWrappedEngine.buildRollupsFromEvents(newlyInsertedEvents)
            mergeWrappedRollups(rollupsFromImport)
        }
        newlyInsertedEvents.size
    }

    suspend fun mergeCloudListeningStats(
        trackId: Long,
        playCount: Int,
        skipCount: Int,
        totalListenedMs: Long,
        lastPlayedAt: Long?
    ) {
        trackDao.mergeCloudListeningStats(
            trackId = trackId,
            playCount = playCount,
            skipCount = skipCount,
            totalListenedMs = totalListenedMs,
            lastPlayedAt = lastPlayedAt
        )
    }

    suspend fun clearListeningHistory() = withContext(Dispatchers.IO) {
        listeningEventDao.clearAll()
        wrappedRollupDao.clearAll()
        trackDao.resetAllTasteSignals()
    }

    suspend fun updateTrackMetadata(
        trackId: Long,
        title: String,
        artist: String,
        album: String,
        releaseYear: String,
        coverArtPath: String?,
        spotifyTrackId: String? = null,
        spotifyAlbumId: String? = null,
        spotifyArtistId: String? = null,
        remoteCoverUrl: String? = null
    ): TrackEntity? = withContext(Dispatchers.IO) {
        trackDao.updateMetadata(
            trackId = trackId,
            title = title.trim().ifBlank { "Untitled Track" },
            artist = artist.trim().ifBlank { "Unknown Artist" },
            album = album.trim(),
            releaseYear = releaseYear.trim().take(4),
            coverArtPath = coverArtPath,
            spotifyTrackId = spotifyTrackId,
            spotifyAlbumId = spotifyAlbumId,
            spotifyArtistId = spotifyArtistId,
            remoteCoverUrl = remoteCoverUrl?.trim()?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }
        )
        val updated = trackDao.getTrackById(trackId)
        if (updated != null && updated.audioUri.startsWith("file://")) {
            val filePath = Uri.parse(updated.audioUri).path
            if (filePath != null) {
                val audioFile = File(filePath)
                val coverFile = updated.coverArtPath?.let { File(it) }
                metadataParser.embedMetadataAndCover(
                    audioFile = audioFile,
                    title = updated.title,
                    artist = updated.artist,
                    album = updated.album,
                    releaseYear = updated.releaseYear,
                    coverImageFile = coverFile
                )
            }
        }
        updated
    }

    suspend fun updateTrackRemoteCoverUrl(trackId: Long, remoteCoverUrl: String?) {
        val cleaned = remoteCoverUrl?.trim()?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: return
        trackDao.updateRemoteCoverUrl(trackId, cleaned)
    }

    /**
     * Migrates previously downloaded songs from Android's private app directory
     * (`/Android/data/<pkg>/files/Music/AfterLife`, which gets wiped on uninstall)
     * into the shared public `Music/AfterLife` folder via MediaStore (API 29+, zero permissions).
     */
    suspend fun migratePrivateDownloadsToPublicMusic(): Int = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext 0
        val privateExternalRoot = context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC)?.absolutePath
        val privateInternalRoot = context.filesDir.absolutePath
        val candidates = trackDao.getAllTracksOnce().filter { track ->
            track.audioUri.startsWith("file://", ignoreCase = true) &&
                track.sourceType == TrackSourceType.YT_DOWNLOAD
        }
        var migrated = 0
        for (track in candidates) {
            val filePath = runCatching { Uri.parse(track.audioUri).path }.getOrNull().orEmpty()
            if (filePath.isBlank()) continue
            val isPrivateAppFile = (privateExternalRoot != null && filePath.startsWith(privateExternalRoot)) ||
                filePath.startsWith(privateInternalRoot)
            if (!isPrivateAppFile) continue
            val file = File(filePath)
            if (!file.exists() || !file.isFile) continue

            val published = com.example.data.download.PublicMusicExporter.publishAudioFileToPublicMusic(
                context = context,
                sourceFile = file,
                title = track.title,
                artist = track.artist,
                album = track.album
            ).getOrNull() ?: continue

            trackDao.updateAudioUri(track.id, published.contentUri)
            runCatching { file.delete() }
            migrated++
        }
        migrated
    }

    suspend fun deleteTrack(track: TrackEntity) = withContext(Dispatchers.IO) {
        trackDao.deleteTrackById(track.id)
        if (track.sourceType == TrackSourceType.YT_DOWNLOAD) {
            if (track.audioUri.startsWith("file://", ignoreCase = true)) {
                Uri.parse(track.audioUri).path?.let { path ->
                    runCatching { File(path).delete() }
                }
            } else if (track.audioUri.startsWith("content://media/", ignoreCase = true)) {
                runCatching {
                    context.contentResolver.delete(Uri.parse(track.audioUri), null, null)
                }
            }
        }
    }

    suspend fun createPlaylist(
        name: String,
        description: String = "",
        cloudId: String = ""
    ): Long {
        val stableCloudId = cloudId.trim().ifBlank {
            "pl_${java.util.UUID.randomUUID().toString().replace("-", "").take(16)}"
        }
        return playlistDao.insertPlaylist(
            PlaylistEntity(
                name = name.trim(),
                description = description.trim(),
                cloudId = stableCloudId
            )
        )
    }

    suspend fun setPlaylistCloudId(playlistId: Long, cloudId: String) {
        if (cloudId.isBlank()) return
        playlistDao.setCloudId(playlistId, cloudId.trim())
    }

    suspend fun getPlaylistByCloudId(cloudId: String): PlaylistEntity? =
        playlistDao.getPlaylistByCloudId(cloudId)

    suspend fun renamePlaylist(playlistId: Long, name: String, description: String = "") {
        playlistDao.renamePlaylist(playlistId, name.trim(), description.trim())
    }

    suspend fun deletePlaylist(playlistId: Long) {
        playlistDao.deletePlaylistById(playlistId)
    }

    suspend fun recordSyncTombstone(entityType: String, entityKey: String) {
        if (entityKey.isBlank()) return
        syncTombstoneDao.upsertTombstone(
            com.example.data.local.SyncTombstoneEntity(
                entityType = entityType,
                entityKey = entityKey.trim(),
                deletedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun getAllSyncTombstones(): List<com.example.data.local.SyncTombstoneEntity> =
        syncTombstoneDao.getAllTombstones()

    suspend fun clearSyncTombstone(entityType: String, entityKey: String) {
        syncTombstoneDao.deleteTombstone(entityType, entityKey)
    }

    suspend fun clearAllSyncTombstones() {
        syncTombstoneDao.clearAll()
    }

    suspend fun addTrackToPlaylist(playlistId: Long, trackId: Long) {
        val nextOrder = playlistDao.getMaxSortOrder(playlistId) + 1
        playlistDao.insertCrossRef(
            PlaylistTrackCrossRef(
                playlistId = playlistId,
                trackId = trackId,
                sortOrder = nextOrder
            )
        )
        playlistDao.touchPlaylist(playlistId)
    }

    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: Long) {
        playlistDao.removeTrackFromPlaylist(playlistId, trackId)
        playlistDao.touchPlaylist(playlistId)
    }

    suspend fun reorderPlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int) {
        playlistDao.reorderTrack(playlistId, fromIndex, toIndex)
    }

    /**
     * Creates or updates a named Wrapped Top Songs playlist with the given ordered local track IDs.
     * Returns a Pair of (playlistId, addedOrTotalTrackCount).
     */
    suspend fun saveWrappedTopSongsPlaylist(
        playlistName: String,
        description: String,
        trackIds: List<Long>
    ): Pair<Long, Int> = withContext(Dispatchers.IO) {
        val cleanName = playlistName.trim().ifBlank { "AfterLife Wrapped" }
        val distinctTrackIds = trackIds.filter { it > 0L }.distinct()
        val existing = playlistDao.getAllPlaylistsOnce()
            .firstOrNull { it.name.trim().equals(cleanName, ignoreCase = true) }
        val playlistId = if (existing != null) {
            playlistDao.renamePlaylist(existing.id, cleanName, description.trim())
            existing.id
        } else {
            createPlaylist(name = cleanName, description = description.trim())
        }
        val existingTrackIds = playlistDao.getTracksForPlaylistOnce(playlistId)
            .map { it.id }
            .toMutableSet()
        var nextOrder = playlistDao.getMaxSortOrder(playlistId) + 1
        for (tid in distinctTrackIds) {
            if (existingTrackIds.add(tid)) {
                playlistDao.insertCrossRef(
                    PlaylistTrackCrossRef(
                        playlistId = playlistId,
                        trackId = tid,
                        sortOrder = nextOrder++
                    )
                )
            }
        }
        playlistDao.touchPlaylist(playlistId)
        playlistId to existingTrackIds.size
    }

    companion object {
        private val AUDIO_FILE_EXTENSIONS = LocalAudioFilterRules.SUPPORTED_MUSIC_EXTENSIONS
    }
}
