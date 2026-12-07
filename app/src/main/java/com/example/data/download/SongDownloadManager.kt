package com.example.data.download

import android.content.Context
import android.os.Environment
import android.util.Log
import com.example.data.MusicRepository
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.spotify.SpotifyRepository
import com.example.data.spotify.SpotifyTrackItem
import com.example.data.youtube.YouTubeExtractorRepository
import com.example.data.youtube.YtAudioCandidate
import com.example.data.youtube.YtSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

class SongDownloadManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val musicRepository: MusicRepository,
    private val spotifyRepository: SpotifyRepository,
    private val ytRepository: YouTubeExtractorRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()

    private val downloadDir: File by lazy {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(context.filesDir, "music")
        File(base, "PulseDeck").apply { if (!exists()) mkdirs() }
    }

    fun enqueueFromYouTube(result: YtSearchResult) {
        scope.launch {
            val taskId = musicRepository.downloadTaskDao.insertTask(
                DownloadTaskEntity(
                    sourceUrl = result.videoUrl,
                    title = result.title,
                    artist = result.uploader,
                    ytThumbnailUrl = result.thumbnailUrl,
                    status = DownloadStatus.QUEUED
                )
            )
            launchDownloadJob(taskId = taskId, knownSpotifyTrack = null)
        }
    }

    fun enqueueFromSpotifyTrack(track: SpotifyTrackItem) {
        scope.launch {
            val taskId = musicRepository.downloadTaskDao.insertTask(
                DownloadTaskEntity(
                    sourceUrl = "",
                    title = track.title,
                    artist = track.artists,
                    album = track.albumName,
                    releaseYear = track.releaseYear,
                    spotifyTrackId = track.id,
                    spotifyCoverUrl = track.coverUrl,
                    status = DownloadStatus.QUEUED
                )
            )
            launchDownloadJob(taskId = taskId, knownSpotifyTrack = track)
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
            val presetSpotify = if (task.spotifyTrackId != null) {
                SpotifyTrackItem(
                    id = task.spotifyTrackId,
                    title = task.title,
                    artists = task.artist,
                    primaryArtistId = null,
                    albumId = null,
                    albumName = task.album,
                    releaseYear = task.releaseYear,
                    durationMs = 0L,
                    popularity = 0,
                    explicit = false,
                    coverUrl = task.spotifyCoverUrl,
                    spotifyUrl = null
                )
            } else null
            launchDownloadJob(taskId = task.id, knownSpotifyTrack = presetSpotify)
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

    private fun launchDownloadJob(taskId: Long, knownSpotifyTrack: SpotifyTrackItem?) {
        activeJobs[taskId]?.cancel()
        val job = scope.launch {
            try {
                executeDownload(taskId, knownSpotifyTrack)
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
            }
        }
        activeJobs[taskId] = job
    }

    private suspend fun executeDownload(taskId: Long, knownSpotifyTrack: SpotifyTrackItem?) {
        val dao = musicRepository.downloadTaskDao
        val task = dao.getTaskById(taskId) ?: return

        dao.updateTaskState(taskId, DownloadStatus.RESOLVING, progressPercent = 5)

        // Step 1: Resolve exact-match audio URL using full iTunes song title, artist & duration
        val targetVideoUrl = if (task.sourceUrl.isNotBlank()) {
            task.sourceUrl
        } else {
            val expectedDurationSec = (knownSpotifyTrack?.durationMs ?: 0L) / 1000L
            val fullTitle = task.title.trim()
            val fullArtist = task.artist.trim()
            val primaryQuery = listOf(fullTitle, fullArtist, "official audio")
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val fallbackQuery = listOf(fullArtist, fullTitle)
                .filter { it.isNotBlank() }
                .joinToString(" ")

            val primaryMatches = ytRepository.searchYouTube(primaryQuery).getOrElse { emptyList() }
            val candidates = if (primaryMatches.isNotEmpty()) {
                primaryMatches
            } else {
                ytRepository.searchYouTube(fallbackQuery).getOrThrow()
            }

            val bestMatch = selectBestYouTubeMatch(
                candidates = candidates,
                targetTitle = fullTitle,
                targetArtist = fullArtist,
                expectedDurationSec = expectedDurationSec
            ) ?: throw IllegalStateException("No matching audio found for \"$fullTitle\" by $fullArtist")

            Log.i(
                TAG,
                "Selected exact match for '$fullTitle - $fullArtist': '${bestMatch.title}' (${bestMatch.uploader}, ${bestMatch.durationSeconds}s)"
            )
            bestMatch.videoUrl
        }

        // Step 2: Resolve best downloadable audio stream (YT tiers -> SoundCloud -> Audius fallbacks)
        val resolved = ytRepository.resolveBestAudioStream(
            videoUrl = targetVideoUrl,
            fallbackTitle = task.title,
            fallbackArtist = task.artist
        ).getOrThrow()

        // Step 3: Automatically look up official Spotify track & 640x640 cover art if not provided
        val spotifyMatch = knownSpotifyTrack
            ?: spotifyRepository.searchBestTrackMatch(
                rawTitle = task.title.ifBlank { resolved.title },
                rawArtist = task.artist.ifBlank { resolved.uploader }
            )

        val finalTitle = spotifyMatch?.title ?: task.title.ifBlank { resolved.title }
        val finalArtist = spotifyMatch?.artists ?: task.artist.ifBlank { resolved.uploader }
        val finalAlbum = spotifyMatch?.albumName?.ifBlank { "Downloads" } ?: task.album.ifBlank { "Downloads" }
        val finalYear = spotifyMatch?.releaseYear ?: task.releaseYear
        val coverUrlToFetch = spotifyMatch?.coverUrl ?: task.spotifyCoverUrl ?: resolved.thumbnailUrl

        dao.updateTaskState(
            taskId = taskId,
            status = DownloadStatus.DOWNLOADING,
            progressPercent = 10,
            spotifyCoverUrl = spotifyMatch?.coverUrl ?: task.spotifyCoverUrl
        )

        // Step 4: Stream audio file directly to local device offline storage with candidate failover
        val sanitizedBase = "${finalArtist}_${finalTitle}"
            .replace(Regex("[^a-zA-Z0-9_\\- ]"), "")
            .replace(Regex("\\s+"), "_")
            .take(64)
            .ifBlank { "track_$taskId" }
        val baseDirCanonical = downloadDir.canonicalFile

        var lastStreamError: Exception? = null
        var downloadedFile = downloadFirstWorkingCandidate(
            candidates = resolved.candidates,
            baseDirCanonical = baseDirCanonical,
            sanitizedBase = sanitizedBase,
            taskId = taskId,
            onError = { lastStreamError = it }
        )

        // If all primary stream URLs failed (e.g., YouTube CDN returned HTTP 403 on cloud IP),
        // automatically recover via SoundCloud / Audius open audio streams.
        if (downloadedFile == null) {
            val fallbackCandidates = ytRepository.resolveFallbackAudioStreams(
                title = finalTitle,
                artist = finalArtist
            ).filter { fb -> resolved.candidates.none { it.streamUrl == fb.streamUrl } }

            if (fallbackCandidates.isNotEmpty()) {
                Log.i(TAG, "Primary streams failed; attempting ${fallbackCandidates.size} fallback stream(s)")
                downloadedFile = downloadFirstWorkingCandidate(
                    candidates = fallbackCandidates,
                    baseDirCanonical = baseDirCanonical,
                    sanitizedBase = sanitizedBase,
                    taskId = taskId,
                    onError = { lastStreamError = it }
                )
            }
        }

        val outFile = downloadedFile
            ?: throw (lastStreamError ?: IllegalStateException("All resolved audio streams failed to download."))

        // Step 5: Download Spotify 640x640 cover art locally & embed tags + cover into audio file
        dao.updateTaskState(
            taskId = taskId,
            status = DownloadStatus.TAGGING,
            progressPercent = 90,
            outputFilePath = outFile.absolutePath
        )

        val localCoverPath = spotifyRepository.downloadCoverArtToLocal(
            coverUrl = coverUrlToFetch,
            cacheKey = spotifyMatch?.id ?: outFile.absolutePath
        )
        val coverFile = localCoverPath?.let { File(it) }

        musicRepository.metadataParser.embedMetadataAndCover(
            audioFile = outFile,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            releaseYear = finalYear,
            coverImageFile = coverFile
        )

        // Step 6: Save into offline Room library for immediate playback
        musicRepository.registerDownloadedTrack(
            audioFile = outFile,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            releaseYear = finalYear,
            coverArtPath = localCoverPath,
            spotifyTrackId = spotifyMatch?.id ?: task.spotifyTrackId,
            spotifyAlbumId = spotifyMatch?.albumId,
            spotifyArtistId = spotifyMatch?.primaryArtistId
        )

        dao.updateTaskState(
            taskId = taskId,
            status = DownloadStatus.COMPLETED,
            progressPercent = 100,
            spotifyCoverUrl = spotifyMatch?.coverUrl ?: task.spotifyCoverUrl,
            outputFilePath = outFile.absolutePath,
            errorMessage = null
        )
    }

    private suspend fun downloadFirstWorkingCandidate(
        candidates: List<YtAudioCandidate>,
        baseDirCanonical: File,
        sanitizedBase: String,
        taskId: Long,
        onError: (Exception) -> Unit
    ): File? {
        val dao = musicRepository.downloadTaskDao
        for (candidate in candidates) {
            val safeExtension = candidate.fileExtension.lowercase()
                .takeIf { it in ALLOWED_AUDIO_EXTENSIONS } ?: "m4a"
            val candidateFile = File(
                baseDirCanonical,
                "${sanitizedBase}_${System.currentTimeMillis() % 100000}.$safeExtension"
            ).canonicalFile
            require(candidateFile.path.startsWith(baseDirCanonical.path + File.separator)) {
                "Resolved download destination escaped target directory."
            }

            val parsedStreamUrl = candidate.streamUrl.toHttpUrlOrNull()
            if (parsedStreamUrl == null || !parsedStreamUrl.isHttps) continue

            val request = Request.Builder()
                .url(parsedStreamUrl)
                .header("User-Agent", candidate.userAgent)
                .get()
                .build()

            try {
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Stream server returned HTTP ${response.code} (${candidate.sourceLabel})")
                    }
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("text/html") || contentType.contains("mpegurl")) {
                        throw IllegalStateException("Non-audio response ($contentType) from ${candidate.sourceLabel}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty audio stream response")
                    val totalBytes = body.contentLength()
                    var downloaded = 0L
                    var lastUpdateMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(candidateFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                if (now - lastUpdateMs >= 250L) {
                                    lastUpdateMs = now
                                    val pct = if (totalBytes > 0L) {
                                        (10 + ((downloaded * 75L) / totalBytes).toInt()).coerceIn(10, 85)
                                    } else {
                                        45
                                    }
                                    dao.updateTaskState(
                                        taskId = taskId,
                                        status = DownloadStatus.DOWNLOADING,
                                        progressPercent = pct,
                                        bytesDownloaded = downloaded,
                                        totalBytes = totalBytes.coerceAtLeast(0L)
                                    )
                                }
                            }
                            output.flush()
                        }
                    }
                }
                if (candidateFile.exists() && candidateFile.length() > 1024L) {
                    return candidateFile
                } else {
                    candidateFile.delete()
                }
            } catch (e: Exception) {
                candidateFile.delete()
                onError(e)
                Log.w(TAG, "Candidate stream failed (${candidate.sourceLabel}): ${e.message}")
            }
        }
        return null
    }

    private fun selectBestYouTubeMatch(
        candidates: List<YtSearchResult>,
        targetTitle: String,
        targetArtist: String,
        expectedDurationSec: Long
    ): YtSearchResult? {
        if (candidates.isEmpty()) return null
        val normTitle = normalizeSearchText(targetTitle)
        val normArtist = normalizeSearchText(targetArtist)
        val titleTokens = normTitle.split(" ").filter { it.length >= 2 }
        val artistTokens = normArtist.split(" ").filter { it.length >= 2 }

        val unwantedKeywords = listOf(
            "karaoke", "instrumental", "slowed", "reverb", "8d audio",
            "sped up", "nightcore", "1 hour", "10 hours", "reaction",
            "tutorial", "piano cover", "guitar cover", "drum cover",
            "cover by", "remix", "mashup", "ringtone", "shorts"
        )

        return candidates.maxByOrNull { item ->
            val candTitle = normalizeSearchText(item.title)
            val candUploader = normalizeSearchText(item.uploader)
            val combined = "$candTitle $candUploader"
            var score = 0

            // Title match accuracy
            if (normTitle.isNotBlank() && candTitle.contains(normTitle)) {
                score += 45
            } else if (titleTokens.isNotEmpty()) {
                val matched = titleTokens.count { candTitle.contains(it) }
                score += ((matched.toFloat() / titleTokens.size) * 38f).toInt()
            }

            // Artist match accuracy (in title or channel/uploader name)
            if (normArtist.isNotBlank() && (candTitle.contains(normArtist) || candUploader.contains(normArtist))) {
                score += 32
            } else if (artistTokens.isNotEmpty()) {
                val matched = artistTokens.count { combined.contains(it) }
                score += ((matched.toFloat() / artistTokens.size) * 26f).toInt()
            }

            // Official studio audio signals (YouTube Music "- Topic" channels & "official audio")
            if (item.uploader.contains("- topic", ignoreCase = true)) {
                score += 26
            }
            if (candTitle.contains("official audio") || candTitle.contains("provided to youtube")) {
                score += 18
            } else if (candTitle.contains("official video") || candTitle.contains("audio")) {
                score += 8
            }

            // Duration proximity to exact iTunes track length
            if (expectedDurationSec > 0L && item.durationSeconds > 0L) {
                val diff = kotlin.math.abs(item.durationSeconds - expectedDurationSec)
                score += when {
                    diff <= 5L -> 35
                    diff <= 15L -> 22
                    diff <= 30L -> 10
                    diff <= 60L -> -5
                    diff <= 120L -> -20
                    else -> -45
                }
            } else if (item.durationSeconds in 60L..480L) {
                score += 6
            } else if (item.durationSeconds > 900L) {
                score -= 40
            }

            // Penalize unwanted variants unless the user's iTunes song title explicitly asks for them
            for (bad in unwantedKeywords) {
                if (candTitle.contains(bad) && !normTitle.contains(bad)) {
                    score -= 32
                }
            }
            if (candTitle.contains("live") && !normTitle.contains("live")) {
                score -= 18
            }
            if (candTitle.contains("lyrics") && !normTitle.contains("lyrics")) {
                score -= 4
            }

            score
        }
    }

    private fun normalizeSearchText(raw: String): String =
        raw.lowercase()
            .replace(Regex("\\([^)]*feat\\.?[^)]*\\)"), " ")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    companion object {
        private const val TAG = "SongDownloadManager"
        private val ALLOWED_AUDIO_EXTENSIONS = setOf("m4a", "webm", "opus", "mp3", "ogg", "aac")
    }
}
