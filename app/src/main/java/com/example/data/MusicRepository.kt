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
import com.example.data.local.TrackDao
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.data.metadata.LocalAudioMetadataParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.io.File

data class ImportResult(
    val importedCount: Int,
    val skippedCount: Int,
    val failedCount: Int
)

class MusicRepository(
    private val context: Context,
    database: AfterLifeDatabase,
    val metadataParser: LocalAudioMetadataParser
) {
    private val trackDao: TrackDao = database.trackDao()
    private val playlistDao: PlaylistDao = database.playlistDao()
    val downloadTaskDao: DownloadTaskDao = database.downloadTaskDao()

    val allTracks: Flow<List<TrackEntity>> = trackDao.observeAllTracks()
    val allDownloadTasks: Flow<List<DownloadTaskEntity>> = downloadTaskDao.observeAllTasks()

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

    suspend fun getAllPlaylistsOnce(): List<PlaylistEntity> = playlistDao.getAllPlaylistsOnce()

    suspend fun getTracksForPlaylistOnce(playlistId: Long): List<TrackEntity> =
        playlistDao.getTracksForPlaylistOnce(playlistId)

    suspend fun getTrackById(trackId: Long): TrackEntity? = trackDao.getTrackById(trackId)

    suspend fun importLocalAudioUris(uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0
        var skipped = 0
        var failed = 0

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

                val parsed = metadataParser.parseUri(uri)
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
        ImportResult(imported, skipped, failed)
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

        val audioUris = mutableListOf<Uri>()
        collectAudioDocumentUris(rootDir, audioUris, maxDepth = 4)
        importLocalAudioUris(audioUris)
    }

    /**
     * Automatically scans all MP3 and audio files indexed across device storage via
     * Android MediaStore.Audio.Media — no manual folder selection required.
     */
    suspend fun scanDeviceMediaStoreAudio(
        addedAfterEpochSeconds: Long? = null
    ): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0
        var skipped = 0
        var failed = 0

        val existingUris = trackDao.getAllAudioUris().toHashSet()

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.DISPLAY_NAME
        )

        val selection: String
        val selectionArgs: Array<String>
        if (addedAfterEpochSeconds != null && addedAfterEpochSeconds > 0L) {
            selection = "${MediaStore.Audio.Media.DURATION} >= ? AND ${MediaStore.Audio.Media.DATE_ADDED} >= ?"
            selectionArgs = arrayOf("5000", addedAfterEpochSeconds.toString())
        } else {
            selection = "${MediaStore.Audio.Media.DURATION} >= ?"
            selectionArgs = arrayOf("5000")
        }
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        val cursor = try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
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

            while (c.moveToNext()) {
                try {
                    val mediaId = c.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        mediaId
                    )
                    val uriString = contentUri.toString()
                    if (uriString in existingUris) {
                        skipped++
                        continue
                    }
                    existingUris.add(uriString)

                    val displayName = if (displayNameCol >= 0) c.getString(displayNameCol).orEmpty() else ""
                    val msTitle = if (titleCol >= 0) c.getString(titleCol).orEmpty().trim() else ""
                    val msArtist = if (artistCol >= 0) c.getString(artistCol).orEmpty().trim() else ""
                    val msAlbum = if (albumCol >= 0) c.getString(albumCol).orEmpty().trim() else ""
                    val msAlbumId = if (albumIdCol >= 0) c.getLong(albumIdCol) else 0L
                    val msDuration = if (durationCol >= 0) c.getLong(durationCol) else 0L
                    val msYear = if (yearCol >= 0) c.getInt(yearCol).takeIf { it > 0 }?.toString().orEmpty() else ""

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

        ImportResult(imported, skipped, failed)
    }

    private suspend fun extractMediaStoreAlbumArt(contentUri: Uri, albumId: Long): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val thumbPath = runCatching {
                val bitmap = context.contentResolver.loadThumbnail(contentUri, Size(512, 512), null)
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                bitmap.recycle()
                val bytes = out.toByteArray()
                if (bytes.isNotEmpty()) {
                    val key = if (albumId > 0L) "ms_album_$albumId" else "ms_uri_${contentUri.hashCode()}"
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
        maxDepth: Int
    ) {
        if (maxDepth < 0) return
        for (child in dir.listFiles()) {
            if (child.isDirectory) {
                collectAudioDocumentUris(child, out, maxDepth - 1)
            } else if (child.isFile) {
                val mime = child.type.orEmpty()
                val ext = child.name.orEmpty().substringAfterLast('.', "").lowercase()
                if (mime.startsWith("audio/") || ext in AUDIO_FILE_EXTENSIONS) {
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
        lyrics: String? = null
    ): TrackEntity = withContext(Dispatchers.IO) {
        val parsed = metadataParser.parseFile(
            file = audioFile,
            skipCoverExtraction = !coverArtPath.isNullOrBlank()
        )
        val uriString = Uri.fromFile(audioFile).toString()
        val existing = trackDao.getTrackByUri(uriString)
        val finalLyrics = lyrics?.takeIf { it.isNotBlank() } ?: parsed.lyrics ?: existing?.lyrics
        val entity = TrackEntity(
            id = existing?.id ?: 0L,
            title = title.ifBlank { parsed.title },
            artist = artist.ifBlank { parsed.artist },
            album = album.ifBlank { parsed.album },
            genre = parsed.genre,
            releaseYear = releaseYear.ifBlank { parsed.releaseYear },
            durationMs = parsed.durationMs,
            audioUri = uriString,
            coverArtPath = coverArtPath ?: parsed.coverArtPath,
            sourceType = TrackSourceType.YT_DOWNLOAD,
            spotifyTrackId = spotifyTrackId,
            spotifyAlbumId = spotifyAlbumId,
            spotifyArtistId = spotifyArtistId,
            lyrics = finalLyrics
        )
        val insertedId = trackDao.insertTrack(entity)
        entity.copy(id = insertedId)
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

    suspend fun extractAndCacheEmbeddedLyrics(track: TrackEntity): TrackEntity? = withContext(Dispatchers.IO) {
        if (!track.lyrics.isNullOrBlank()) return@withContext track
        val extracted = metadataParser.extractEmbeddedLyrics(track.audioUri) ?: return@withContext null
        trackDao.updateLyrics(track.id, extracted)
        trackDao.getTrackById(track.id) ?: track.copy(lyrics = extracted)
    }

    suspend fun findTrackByOutputPath(outputFilePath: String?): TrackEntity? = withContext(Dispatchers.IO) {
        if (outputFilePath.isNullOrBlank()) return@withContext null
        val uriString = Uri.fromFile(File(outputFilePath)).toString()
        trackDao.getTrackByUri(uriString)
    }

    suspend fun toggleFavorite(track: TrackEntity) {
        trackDao.setFavorite(track.id, !track.isFavorite)
    }

    suspend fun recordPlay(trackId: Long) {
        trackDao.recordPlay(trackId)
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
        spotifyArtistId: String? = null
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
            spotifyArtistId = spotifyArtistId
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

    suspend fun deleteTrack(track: TrackEntity) = withContext(Dispatchers.IO) {
        trackDao.deleteTrackById(track.id)
        if (track.sourceType == TrackSourceType.YT_DOWNLOAD && track.audioUri.startsWith("file://")) {
            Uri.parse(track.audioUri).path?.let { path ->
                runCatching { File(path).delete() }
            }
        }
    }

    suspend fun createPlaylist(name: String, description: String = ""): Long {
        return playlistDao.insertPlaylist(
            PlaylistEntity(name = name.trim(), description = description.trim())
        )
    }

    suspend fun renamePlaylist(playlistId: Long, name: String, description: String = "") {
        playlistDao.renamePlaylist(playlistId, name.trim(), description.trim())
    }

    suspend fun deletePlaylist(playlistId: Long) {
        playlistDao.deletePlaylistById(playlistId)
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

    companion object {
        private val AUDIO_FILE_EXTENSIONS = setOf(
            "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "webm", "wma", "amr"
        )
    }
}
