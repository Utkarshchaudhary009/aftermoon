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

        // Step 1: Resolve YouTube URL if started from Spotify Discovery
        val targetVideoUrl = if (task.sourceUrl.isNotBlank()) {
            task.sourceUrl
        } else {
            val ytQuery = "${task.artist} ${task.title} audio"
            val ytMatches = ytRepository.searchYouTube(ytQuery).getOrThrow()
            ytMatches.firstOrNull()?.videoUrl
                ?: throw IllegalStateException("No matching YouTube audio found for \"${task.title}\"")
        }

        // Step 2: Resolve best downloadable audio stream (M4A preferred)
        val resolved = ytRepository.resolveBestAudioStream(targetVideoUrl).getOrThrow()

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

        var downloadedFile: File? = null
        var lastStreamError: Exception? = null

        for (candidate in resolved.candidates) {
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
                    downloadedFile = candidateFile
                    break
                } else {
                    candidateFile.delete()
                }
            } catch (e: Exception) {
                candidateFile.delete()
                lastStreamError = e
                Log.w(TAG, "Candidate stream failed (${candidate.sourceLabel}): ${e.message}")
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

    companion object {
        private const val TAG = "SongDownloadManager"
        private val ALLOWED_AUDIO_EXTENSIONS = setOf("m4a", "webm", "opus", "mp3", "ogg", "aac")
    }
}
