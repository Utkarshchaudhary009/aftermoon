package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.data.local.DownloadTaskDao
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaylistDao
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistSummary
import com.example.data.local.PlaylistTrackCrossRef
import com.example.data.local.PulseDeckDatabase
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
    database: PulseDeckDatabase,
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
                        sourceType = TrackSourceType.LOCAL_IMPORT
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
        spotifyArtistId: String?
    ): TrackEntity = withContext(Dispatchers.IO) {
        val parsed = metadataParser.parseFile(audioFile)
        val uriString = Uri.fromFile(audioFile).toString()
        val existing = trackDao.getTrackByUri(uriString)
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
            spotifyArtistId = spotifyArtistId
        )
        val insertedId = trackDao.insertTrack(entity)
        entity.copy(id = insertedId)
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
