package com.example.data.download

import android.content.Context
import android.os.Environment
import android.util.Log
import com.example.data.MusicRepository
import com.example.data.api.AfterLifeApiRepository
import com.example.data.api.OnlineTrack
import com.example.data.local.DownloadFormatOption
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaybackPreferences
import com.example.data.local.TrackEntity
import com.example.data.lyrics.LyricsParser
import com.example.data.lyrics.LyricsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Single-layer download manager powered exclusively by the Afterlife OpenAPI backend:
 * https://tubelens-neon.vercel.app/afterlife/api/v1/track/download
 */
class SongDownloadManager(
    private val context: Context,
    baseOkHttpClient: OkHttpClient,
    private val musicRepository: MusicRepository,
    private val apiRepository: AfterLifeApiRepository,
    private val lyricsRepository: LyricsRepository,
    private val playbackPreferences: PlaybackPreferences? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val pendingTaskLyrics = ConcurrentHashMap<Long, String>()
    private val pendingFavoriteKeys = ConcurrentHashMap<String, Boolean>()
    private val downloadSemaphore = Semaphore(permits = 2)
    private val inflightTrackKeys = ConcurrentHashMap.newKeySet<String>()

    private val _completedTracks = MutableSharedFlow<TrackEntity>(extraBufferCapacity = 16)
    val completedTracks: SharedFlow<TrackEntity> = _completedTracks.asSharedFlow()

    // Long read timeout so the server's first cold-fetch of an uncached lossless track succeeds cleanly.
    private val downloadClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(150, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val downloadDir: File by lazy {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            ?: File(context.filesDir, "music")
        File(base, "AfterLife").apply { if (!exists()) mkdirs() }
    }

    val downloadDirectoryPath: String
        get() = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            "Music/AfterLife"
        } else {
            downloadDir.absolutePath
        }

    fun attachLyricsToPendingTask(taskId: Long, lyrics: String) {
        val cleaned = lyrics.trim()
        if (cleaned.isNotEmpty()) {
            pendingTaskLyrics[taskId] = cleaned
        }
    }

    fun enqueueOnlineTrack(
        track: OnlineTrack,
        preloadedLyrics: String? = null
    ) {
        scope.launch {
            enqueueOnlineTrackInternal(
                track = track,
                preloadedLyrics = preloadedLyrics,
                skipIfAlreadyInLibrary = false
            )
        }
    }

    fun markPendingFavorite(track: OnlineTrack, isFavorite: Boolean) {
        pendingFavoriteKeys[buildDedupKey(track)] = isFavorite
    }

    /**
     * Automatically downloads a streamed track in full in the background so it persists offline
     * with all metadata, cover art, and synced lyrics — even if the user switches songs right away.
     * Runs entirely inside [SongDownloadManager]'s independent SupervisorJob scope.
     */
    fun enqueueStreamAutoDownload(
        track: OnlineTrack,
        preloadedLyrics: String? = null,
        initialDelayMs: Long = 1_200L
    ) {
        scope.launch {
            if (initialDelayMs > 0L) {
                delay(initialDelayMs)
            }
            enqueueOnlineTrackInternal(
                track = track,
                preloadedLyrics = preloadedLyrics,
                skipIfAlreadyInLibrary = true
            )
        }
    }

    private suspend fun enqueueOnlineTrackInternal(
        track: OnlineTrack,
        preloadedLyrics: String?,
        skipIfAlreadyInLibrary: Boolean
    ) {
        val dedupKey = buildDedupKey(track)
        if (!inflightTrackKeys.add(dedupKey)) return

        var launched = false
        try {
            if (skipIfAlreadyInLibrary && isAlreadyInLocalLibrary(track)) {
                return
            }

            val existingActive = musicRepository.downloadTaskDao.getAllTasksOnce().any { task ->
                val isActive = task.status in setOf(
                    DownloadStatus.QUEUED,
                    DownloadStatus.RESOLVING,
                    DownloadStatus.DOWNLOADING,
                    DownloadStatus.TAGGING
                )
                if (!isActive) return@any false
                (track.trackUrl.isNotBlank() && task.sourceUrl == track.trackUrl) ||
                    (track.id.isNotBlank() && task.spotifyTrackId == track.id) ||
                    (task.title.equals(track.title, ignoreCase = true) &&
                        task.artist.equals(track.artists, ignoreCase = true))
            }
            if (existingActive) return

            val taskId = musicRepository.downloadTaskDao.insertTask(
                DownloadTaskEntity(
                    sourceUrl = track.trackUrl,
                    title = track.title,
                    artist = track.artists,
                    album = track.albumName,
                    releaseYear = track.releaseYear,
                    spotifyTrackId = track.id,
                    spotifyCoverUrl = track.coverUrl,
                    status = DownloadStatus.QUEUED
                )
            )
            preloadedLyrics?.trim()?.takeIf { it.isNotBlank() }?.let {
                pendingTaskLyrics[taskId] = it
            }
            launchDownloadJob(taskId = taskId, knownTrack = track, dedupKey = dedupKey)
            launched = true
        } finally {
            if (!launched) {
                inflightTrackKeys.remove(dedupKey)
            }
        }
    }

    private suspend fun isAlreadyInLocalLibrary(track: OnlineTrack): Boolean {
        val existing = musicRepository.getAllTracksOnce()
        val normTitle = normalizeMatchKey(track.title)
        val normArtist = normalizeMatchKey(track.artists)
        return existing.any { local ->
            (!local.spotifyTrackId.isNullOrBlank() && local.spotifyTrackId == track.id) ||
                (normalizeMatchKey(local.title) == normTitle &&
                    normalizeMatchKey(local.artist) == normArtist)
        }
    }

    private fun buildDedupKey(track: OnlineTrack): String {
        val urlKey = track.trackUrl.trim().lowercase()
        if (urlKey.isNotBlank()) return urlKey
        return "${normalizeMatchKey(track.title)}|${normalizeMatchKey(track.artists)}"
    }

    private fun normalizeMatchKey(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    fun enqueueRestoreByQuery(
        title: String,
        artist: String,
        album: String = "",
        releaseYear: String = "",
        trackId: String? = null,
        coverUrl: String? = null
    ) {
        val dedupKey = "restore|${normalizeMatchKey(title)}|${normalizeMatchKey(artist)}"
        if (!inflightTrackKeys.add(dedupKey)) return
        scope.launch {
            var launched = false
            try {
                val activeTasks = musicRepository.downloadTaskDao.getAllTasksOnce()
                val alreadyActive = activeTasks.any { existing ->
                    existing.status != DownloadStatus.FAILED &&
                        existing.status != DownloadStatus.COMPLETED &&
                        normalizeMatchKey(existing.title) == normalizeMatchKey(title) &&
                        normalizeMatchKey(existing.artist) == normalizeMatchKey(artist)
                }
                if (alreadyActive) return@launch
                val taskId = musicRepository.downloadTaskDao.insertTask(
                    DownloadTaskEntity(
                        sourceUrl = "",
                        title = title,
                        artist = artist,
                        album = album,
                        releaseYear = releaseYear,
                        spotifyTrackId = trackId,
                        spotifyCoverUrl = coverUrl,
                        status = DownloadStatus.QUEUED
                    )
                )
                launchDownloadJob(taskId = taskId, knownTrack = null, dedupKey = dedupKey)
                launched = true
            } finally {
                if (!launched) {
                    inflightTrackKeys.remove(dedupKey)
                }
            }
        }
    }

    fun retryTask(task: DownloadTaskEntity) {
        scope.launch {
            musicRepository.downloadTaskDao.updateTaskState(
                taskId = task.id,
                status = DownloadStatus.QUEUED,
                progressPercent = 0,
                errorMessage = null
            )
            val preset = if (task.sourceUrl.isNotBlank()) {
                OnlineTrack(
                    id = task.spotifyTrackId ?: task.id.toString(),
                    title = task.title,
                    artists = task.artist,
                    albumName = task.album,
                    releaseYear = task.releaseYear,
                    durationMs = 0L,
                    explicit = false,
                    coverUrl = task.spotifyCoverUrl ?: task.ytThumbnailUrl,
                    trackUrl = task.sourceUrl
                )
            } else {
                null
            }
            launchDownloadJob(taskId = task.id, knownTrack = preset)
        }
    }

    fun cancelDownload(taskId: Long) {
        activeJobs.remove(taskId)?.cancel()
        scope.launch {
            musicRepository.downloadTaskDao.updateTaskState(
                taskId = taskId,
                status = DownloadStatus.FAILED,
                progressPercent = 0,
                errorMessage = "Cancelled by user"
            )
        }
    }

    fun deleteTask(taskId: Long) {
        activeJobs.remove(taskId)?.cancel()
        scope.launch {
            musicRepository.downloadTaskDao.deleteTask(taskId)
        }
    }

    fun clearCompleted() {
        scope.launch {
            musicRepository.downloadTaskDao.clearCompleted()
        }
    }

    private fun launchDownloadJob(
        taskId: Long,
        knownTrack: OnlineTrack?,
        dedupKey: String? = null
    ) {
        activeJobs[taskId]?.cancel()
        val job = scope.launch {
            try {
                downloadSemaphore.withPermit {
                    executeDownload(taskId, knownTrack)
                }
            } catch (_: CancellationException) {
                // Cancellation handled by cancelDownload
            } catch (e: Exception) {
                Log.e(TAG, "Download task $taskId failed: ${e.message}", e)
                musicRepository.downloadTaskDao.updateTaskState(
                    taskId = taskId,
                    status = DownloadStatus.FAILED,
                    progressPercent = 0,
                    errorMessage = e.localizedMessage ?: "Download failed"
                )
            } finally {
                activeJobs.remove(taskId)
                dedupKey?.let { inflightTrackKeys.remove(it) }
            }
        }
        activeJobs[taskId] = job
    }

    private suspend fun executeDownload(taskId: Long, knownTrack: OnlineTrack?) {
        val dao = musicRepository.downloadTaskDao
        val task = dao.getTaskById(taskId) ?: return

        dao.updateTaskState(taskId, DownloadStatus.RESOLVING, progressPercent = 5)

        // Step 1: Ensure we have the exact downloadable track URL from the Afterlife API.
        val resolvedTrack: OnlineTrack? = when {
            knownTrack != null && knownTrack.trackUrl.isNotBlank() && !knownTrack.trackUrl.startsWith("ytm:") ->
                knownTrack
            task.sourceUrl.isNotBlank() && !task.sourceUrl.startsWith("ytm:") -> OnlineTrack(
                id = task.spotifyTrackId ?: task.id.toString(),
                title = task.title,
                artists = task.artist,
                albumName = task.album,
                releaseYear = task.releaseYear,
                durationMs = 0L,
                explicit = false,
                coverUrl = task.spotifyCoverUrl ?: task.ytThumbnailUrl,
                trackUrl = task.sourceUrl
            )
            else -> apiRepository.findBestTrackMatch(task.title, task.artist)
        }

        val trackUrl = resolvedTrack?.trackUrl?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Track not found in Afterlife catalog")

        val preferredFormat = playbackPreferences?.getDownloadFormatOnce() ?: DownloadFormatOption.M4A
        val fallbackExt = when (preferredFormat) {
            DownloadFormatOption.M4A, DownloadFormatOption.ALAC -> "m4a"
            DownloadFormatOption.FLAC -> "flac"
            DownloadFormatOption.MP3 -> "mp3"
        }
        val downloadEndpointUrl = apiRepository.buildAudioEndpointUrl(
            trackUrl = trackUrl,
            format = preferredFormat.apiFormat,
            fetchLyrics = false,
            enrichAlbumData = false
        )
        dao.updateTaskState(taskId, DownloadStatus.DOWNLOADING, progressPercent = 10)

        // Step 2: Stream audio directly from /api/v1/track/download?url=<trackUrl>&format=<fmt>
        val request = Request.Builder()
            .url(downloadEndpointUrl)
            .header("User-Agent", AfterLifeApiRepository.USER_AGENT)
            .get()
            .build()

        val tempFile = File(downloadDir, ".tmp_${taskId}_${System.currentTimeMillis()}.part")
        var detectedExtension = fallbackExt

        try {
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download server returned HTTP ${response.code}")
                }
                val body = response.body ?: throw IllegalStateException("Empty audio stream")
                val totalBytes = body.contentLength()
                val headerExt = extractExtensionFromHeaders(
                    contentDisposition = response.header("Content-Disposition"),
                    contentType = response.header("Content-Type")
                )

                var downloaded = 0L
                var lastReportedPercent = 10
                var sniffedExt: String? = null

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var firstChunk = true
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (firstChunk) {
                                sniffedExt = sniffAudioExtension(buffer, read)
                                firstChunk = false
                            }
                            output.write(buffer, 0, read)
                            downloaded += read

                            val percent = if (totalBytes > 0L) {
                                10 + ((downloaded * 78L) / totalBytes).toInt().coerceIn(0, 78)
                            } else {
                                (lastReportedPercent + 2).coerceAtMost(85)
                            }
                            if (percent >= lastReportedPercent + 3) {
                                lastReportedPercent = percent
                                dao.updateTaskState(
                                    taskId = taskId,
                                    status = DownloadStatus.DOWNLOADING,
                                    progressPercent = percent,
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes.coerceAtLeast(downloaded)
                                )
                            }
                        }
                    }
                }

                if (downloaded < 4_096L) {
                    throw IllegalStateException("Downloaded audio stream was incomplete")
                }
                detectedExtension = headerExt ?: sniffedExt ?: fallbackExt
            }
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        }

        // Step 3: Move to clean filename, fetch metadata/cover/lyrics, embed & register in Room.
        dao.updateTaskState(taskId, DownloadStatus.TAGGING, progressPercent = 90)

        val metaDetails = apiRepository.getTrackMetadata(trackUrl, fetchLyrics = true)

        val finalTitle = metaDetails?.title ?: resolvedTrack.title.ifBlank { task.title }
        val finalArtist = metaDetails?.artist ?: resolvedTrack.artists.ifBlank { task.artist }
        val finalAlbum = metaDetails?.album ?: resolvedTrack.albumName.ifBlank { task.album }
        val finalYear = metaDetails?.releaseYear ?: resolvedTrack.releaseYear.ifBlank { task.releaseYear }
        val finalCoverUrl = metaDetails?.coverUrl ?: resolvedTrack.coverUrl ?: task.spotifyCoverUrl

        val safeBaseName = sanitizeFileName("${finalArtist} - ${finalTitle}")
        val outputFile = uniqueOutputFile(downloadDir, safeBaseName, detectedExtension)
        if (!tempFile.renameTo(outputFile)) {
            tempFile.copyTo(outputFile, overwrite = true)
            tempFile.delete()
        }

        val localCoverPath = apiRepository.downloadCoverArtToLocal(
            coverUrl = finalCoverUrl,
            cacheKey = "dl_${resolvedTrack.id}_$taskId"
        )

        val userQueuedLyrics = pendingTaskLyrics.remove(taskId)
        val finalLyrics = resolveBestDownloadLyrics(
            userQueued = userQueuedLyrics,
            apiLyrics = metaDetails?.lyrics,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            durationMs = metaDetails?.durationMs ?: resolvedTrack.durationMs
        )

        runCatching {
            musicRepository.metadataParser.embedMetadataAndCover(
                audioFile = outputFile,
                title = finalTitle,
                artist = finalArtist,
                album = finalAlbum,
                releaseYear = finalYear,
                coverImageFile = localCoverPath?.let(::File),
                lyrics = finalLyrics
            )
        }

        val publishedPublic = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            PublicMusicExporter.publishAudioFileToPublicMusic(
                context = context,
                sourceFile = outputFile,
                title = finalTitle,
                artist = finalArtist,
                album = finalAlbum,
                extensionOverride = detectedExtension
            ).getOrNull()
        } else {
            null
        }

        val registeredTrack = musicRepository.registerDownloadedTrack(
            audioFile = outputFile,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            releaseYear = finalYear,
            coverArtPath = localCoverPath,
            spotifyTrackId = resolvedTrack.id,
            spotifyAlbumId = null,
            spotifyArtistId = null,
            lyrics = finalLyrics,
            remoteCoverUrl = finalCoverUrl,
            persistedAudioUri = publishedPublic?.contentUri
        )

        if (publishedPublic != null) {
            runCatching { outputFile.delete() }
        }

        val pendingFav = pendingFavoriteKeys.remove(buildDedupKey(resolvedTrack))
        val finalTrack = if (pendingFav == true && !registeredTrack.isFavorite) {
            musicRepository.toggleFavorite(registeredTrack)
            registeredTrack.copy(isFavorite = true)
        } else {
            registeredTrack
        }
        _completedTracks.tryEmit(finalTrack)

        dao.updateTaskState(
            taskId = taskId,
            status = DownloadStatus.COMPLETED,
            progressPercent = 100,
            outputFilePath = publishedPublic?.displayPath ?: outputFile.absolutePath,
            errorMessage = null
        )
    }

    private suspend fun resolveBestDownloadLyrics(
        userQueued: String?,
        apiLyrics: String?,
        title: String,
        artist: String,
        album: String,
        durationMs: Long
    ): String? {
        val cleanQueued = userQueued?.trim()?.takeIf { it.isNotBlank() }
        if (cleanQueued != null && LyricsParser.parse(cleanQueued).isSynced) {
            return cleanQueued
        }
        val cleanApi = apiLyrics?.trim()?.takeIf { it.isNotBlank() }
        if (cleanApi != null && LyricsParser.parse(cleanApi).isSynced) {
            return cleanApi
        }
        val lrcLib = runCatching {
            lyricsRepository.fetchBestLyrics(
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs
            )
        }.getOrNull()
        return when {
            lrcLib != null && lrcLib.isSynced -> lrcLib.lyrics
            cleanQueued != null -> cleanQueued
            cleanApi != null -> cleanApi
            else -> lrcLib?.lyrics
        }
    }

    private fun extractExtensionFromHeaders(
        contentDisposition: String?,
        contentType: String?
    ): String? {
        if (!contentDisposition.isNullOrBlank()) {
            val decoded = runCatching {
                val utf8Match = Regex("""filename\*\s*=\s*utf-8''([^;]+)""", RegexOption.IGNORE_CASE)
                    .find(contentDisposition)?.groupValues?.getOrNull(1)
                val plainMatch = Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)
                    .find(contentDisposition)?.groupValues?.getOrNull(1)
                val raw = utf8Match ?: plainMatch
                raw?.let { URLDecoder.decode(it.trim(), "UTF-8") }
            }.getOrNull()

            val ext = decoded?.substringAfterLast('.', "")?.lowercase()
            if (ext in VALID_AUDIO_EXTENSIONS) return ext
        }

        val ct = contentType?.lowercase().orEmpty()
        return when {
            "flac" in ct -> "flac"
            "mpeg" in ct || "mp3" in ct -> "mp3"
            "mp4" in ct || "m4a" in ct || "aac" in ct -> "m4a"
            "opus" in ct -> "opus"
            "ogg" in ct -> "ogg"
            "wav" in ct -> "wav"
            else -> null
        }
    }

    private fun sniffAudioExtension(bytes: ByteArray, length: Int): String? {
        if (length < 4) return null
        // FLAC: "fLaC"
        if (bytes[0] == 0x66.toByte() && bytes[1] == 0x4C.toByte() &&
            bytes[2] == 0x61.toByte() && bytes[3] == 0x43.toByte()
        ) return "flac"
        // OGG/OPUS: "OggS"
        if (bytes[0] == 0x4F.toByte() && bytes[1] == 0x67.toByte() &&
            bytes[2] == 0x67.toByte() && bytes[3] == 0x53.toByte()
        ) return "ogg"
        // MP3: "ID3" or sync word 0xFF 0xFB / 0xFF 0xF3 / 0xFF 0xF2
        if ((bytes[0] == 0x49.toByte() && bytes[1] == 0x44.toByte() && bytes[2] == 0x33.toByte()) ||
            (bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0)
        ) return "mp3"
        // WAV: "RIFF"
        if (bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte()
        ) return "wav"
        // MP4/M4A: "ftyp" at offset 4
        if (length >= 8 && bytes[4] == 0x66.toByte() && bytes[5] == 0x74.toByte() &&
            bytes[6] == 0x79.toByte() && bytes[7] == 0x70.toByte()
        ) return "m4a"
        return null
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("""[\\/:*?"<>|]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(90)
            .ifBlank { "AfterLife_Track" }
    }

    private fun uniqueOutputFile(dir: File, baseName: String, extension: String): File {
        var candidate = File(dir, "$baseName.$extension")
        var counter = 2
        while (candidate.exists()) {
            candidate = File(dir, "${baseName}_$counter.$extension")
            counter++
        }
        return candidate
    }

    companion object {
        private const val TAG = "SongDownloadManager"
        private val VALID_AUDIO_EXTENSIONS = setOf("flac", "m4a", "mp3", "ogg", "opus", "wav", "aac", "aiff")
    }
}
