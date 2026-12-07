package com.example.data.download

import android.content.Context
import android.os.Environment
import android.util.Log
import com.example.data.MusicRepository
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.lyrics.LyricsRepository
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
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

private data class DirectWebDownloadMeta(
    val refererUrl: String?,
    val userAgent: String?,
    val cookieHeader: String?,
    val mimeType: String?,
    val presetTrack: SpotifyTrackItem? = null
)

class SongDownloadManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val musicRepository: MusicRepository,
    private val spotifyRepository: SpotifyRepository,
    private val ytRepository: YouTubeExtractorRepository,
    private val lyricsRepository: LyricsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val pendingTaskLyrics = ConcurrentHashMap<Long, String>()
    private val directWebMetaMap = ConcurrentHashMap<Long, DirectWebDownloadMeta>()

    fun attachLyricsToPendingTask(taskId: Long, lyrics: String) {
        val cleaned = lyrics.trim()
        if (cleaned.isNotEmpty()) {
            pendingTaskLyrics[taskId] = cleaned
        }
    }

    private val downloadDir: File by lazy {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(context.filesDir, "music")
        File(base, "AfterLife").apply { if (!exists()) mkdirs() }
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

    fun enqueueFromWebAudioUrl(
        audioUrl: String,
        suggestedTitle: String,
        suggestedArtist: String = "",
        refererUrl: String? = null,
        userAgent: String? = null,
        cookieHeader: String? = null,
        mimeType: String? = null,
        presetTrack: SpotifyTrackItem? = null
    ) {
        val parsed = audioUrl.toHttpUrlOrNull() ?: return
        if (!parsed.isHttps) return

        val cleanTitle = presetTrack?.title?.takeIf { it.isNotBlank() }
            ?: WebAudioTitleSanitizer.sanitizeWebText(suggestedTitle).takeIf { it.isNotBlank() }
            ?: WebAudioTitleSanitizer.sanitizeWebText(deriveTitleFromUrl(parsed)).ifBlank { "Audio Track" }
        val cleanArtist = presetTrack?.artists?.takeIf { it.isNotBlank() }
            ?: WebAudioTitleSanitizer.sanitizeWebText(suggestedArtist).takeIf {
                it.isNotBlank() && !WebAudioTitleSanitizer.isGenericOrObfuscatedName(it)
            }
            ?: "Web Download"

        scope.launch {
            if (!isSafePublicHttpsUrl(parsed)) return@launch
            val taskId = musicRepository.downloadTaskDao.insertTask(
                DownloadTaskEntity(
                    sourceUrl = audioUrl,
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = presetTrack?.albumName?.ifBlank { "Downloads" } ?: "Downloads",
                    releaseYear = presetTrack?.releaseYear.orEmpty(),
                    spotifyTrackId = presetTrack?.id,
                    spotifyCoverUrl = presetTrack?.coverUrl,
                    status = DownloadStatus.QUEUED
                )
            )
            directWebMetaMap[taskId] = DirectWebDownloadMeta(
                refererUrl = refererUrl,
                userAgent = userAgent,
                cookieHeader = cookieHeader,
                mimeType = mimeType,
                presetTrack = presetTrack
            )
            launchDownloadJob(taskId = taskId, knownSpotifyTrack = presetTrack)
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

        if (isDirectWebAudioTask(task, taskId)) {
            executeDirectWebAudioDownload(taskId, task)
            return
        }

        dao.updateTaskState(taskId, DownloadStatus.RESOLVING, progressPercent = 5)

        // Step 1: Resolve exact-match audio URL using full iTunes song title, artist & duration
        // If YouTube search is blocked/empty on this network, pass "" so Tier 4 Web Search runs!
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
                ytRepository.searchYouTube(fallbackQuery).getOrElse { emptyList() }
            }

            val bestMatch = selectBestYouTubeMatch(
                candidates = candidates,
                targetTitle = fullTitle,
                targetArtist = fullArtist,
                expectedDurationSec = expectedDurationSec
            )

            if (bestMatch != null) {
                Log.i(
                    TAG,
                    "Selected exact match for '$fullTitle - $fullArtist': '${bestMatch.title}' (${bestMatch.uploader}, ${bestMatch.durationSeconds}s)"
                )
                bestMatch.videoUrl
            } else {
                Log.w(TAG, "YouTube search yielded no match for '$fullTitle - $fullArtist'; proceeding to web search tier")
                ""
            }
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

        // Use user-attached lyrics from in-app browser if added mid-download, otherwise auto-fetch synced LRC
        val manualLyrics = pendingTaskLyrics.remove(taskId)
        val finalLyrics = manualLyrics ?: runCatching {
            lyricsRepository.fetchBestLyrics(
                title = finalTitle,
                artist = finalArtist,
                album = finalAlbum,
                durationMs = spotifyMatch?.durationMs ?: 0L
            )?.lyrics
        }.getOrNull()

        musicRepository.metadataParser.embedMetadataAndCover(
            audioFile = outFile,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            releaseYear = finalYear,
            coverImageFile = coverFile,
            lyrics = finalLyrics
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
            spotifyArtistId = spotifyMatch?.primaryArtistId,
            lyrics = finalLyrics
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

    private fun isDirectWebAudioTask(task: DownloadTaskEntity, taskId: Long): Boolean {
        if (directWebMetaMap.containsKey(taskId)) return true
        val url = task.sourceUrl.trim()
        if (url.isBlank()) return false
        val parsed = url.toHttpUrlOrNull() ?: return false
        val host = parsed.host.lowercase()
        val isYouTube = host == "youtu.be" || host.endsWith(".youtube.com") || host == "youtube.com"
        return !isYouTube
    }

    private suspend fun executeDirectWebAudioDownload(taskId: Long, task: DownloadTaskEntity) {
        val dao = musicRepository.downloadTaskDao
        val meta = directWebMetaMap.remove(taskId)

        dao.updateTaskState(taskId, DownloadStatus.DOWNLOADING, progressPercent = 8)

        val parsedUrl = task.sourceUrl.toHttpUrlOrNull()
            ?: throw IllegalStateException("Invalid audio download URL.")
        if (!isSafePublicHttpsUrl(parsedUrl)) {
            throw IllegalStateException("Only secure public HTTPS audio links are allowed.")
        }

        val requestBuilder = Request.Builder()
            .url(parsedUrl)
            .header(
                "User-Agent",
                meta?.userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_WEB_USER_AGENT
            )
            .get()
        meta?.refererUrl?.toHttpUrlOrNull()?.takeIf { it.isHttps }?.let { ref ->
            requestBuilder.header("Referer", ref.toString())
        }
        meta?.cookieHeader?.takeIf { it.isNotBlank() }?.let { cookie ->
            requestBuilder.header("Cookie", cookie)
        }

        val baseDirCanonical = downloadDir.canonicalFile
        var outFile: File? = null
        var resolvedExtension = "mp3"
        var dispositionFileName: String? = null

        okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Site returned HTTP ${response.code} for audio link.")
            }
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("text/html") || contentType.contains("application/xhtml")) {
                throw IllegalStateException("Link returned a webpage instead of an audio file.")
            }
            val disposition = response.header("Content-Disposition").orEmpty()
            dispositionFileName = extractDispositionFilename(disposition)
            resolvedExtension = resolveAudioExtension(
                url = parsedUrl,
                contentDisposition = disposition,
                contentType = contentType.ifBlank { meta?.mimeType.orEmpty().lowercase() }
            )

            // Download first to a temporary file inside downloadDir, then rename cleanly after metadata resolution
            val destFile = File(
                baseDirCanonical,
                "tmp_web_${taskId}_${System.currentTimeMillis() % 100000}.$resolvedExtension"
            ).canonicalFile
            require(destFile.path.startsWith(baseDirCanonical.path + File.separator)) {
                "Resolved download destination escaped target directory."
            }

            val body = response.body ?: throw IllegalStateException("Empty audio response from site.")
            val totalBytes = body.contentLength()
            var downloaded = 0L
            var lastUpdateMs = 0L

            try {
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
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
                                    (10 + ((downloaded * 78L) / totalBytes).toInt()).coerceIn(10, 88)
                                } else {
                                    50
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
            } catch (e: Exception) {
                destFile.delete()
                throw e
            }

            if (!destFile.exists() || destFile.length() <= 1024L) {
                destFile.delete()
                throw IllegalStateException("Downloaded file was empty or too small.")
            }
            outFile = destFile
        }

        val downloadedFile = outFile ?: throw IllegalStateException("Audio download failed.")

        // Step 2: Parse embedded tags, strip site spam/domains, match official iTunes metadata & rename cleanly
        dao.updateTaskState(
            taskId = taskId,
            status = DownloadStatus.TAGGING,
            progressPercent = 92,
            outputFilePath = downloadedFile.absolutePath
        )

        val parsed = musicRepository.metadataParser.parseFile(downloadedFile)
        val preset = meta?.presetTrack

        val taskTitleClean = WebAudioTitleSanitizer.sanitizeWebText(task.title)
            .takeIf { !WebAudioTitleSanitizer.isGenericOrObfuscatedName(it) }
        val taskArtistClean = WebAudioTitleSanitizer.sanitizeWebText(task.artist)
            .takeIf { !WebAudioTitleSanitizer.isGenericOrObfuscatedName(it) }
        val parsedTitleClean = WebAudioTitleSanitizer.sanitizeEmbeddedTag(parsed.title)
        val parsedArtistClean = WebAudioTitleSanitizer.sanitizeEmbeddedTag(parsed.artist)
        val parsedAlbumClean = WebAudioTitleSanitizer.sanitizeEmbeddedTag(parsed.album)
            ?.takeIf { !it.equals("Downloads", ignoreCase = true) }
        val dispositionResolved = dispositionFileName?.let { dispName ->
            val cleaned = WebAudioTitleSanitizer.sanitizeWebText(dispName.substringBeforeLast('.'))
            if (!WebAudioTitleSanitizer.isGenericOrObfuscatedName(cleaned)) {
                WebAudioTitleSanitizer.splitTitleAndArtist(cleaned)
            } else null
        }

        val lookupTitle = preset?.title?.takeIf { it.isNotBlank() }
            ?: taskTitleClean
            ?: parsedTitleClean
            ?: dispositionResolved?.title
            ?: ""
        val lookupArtist = preset?.artists?.takeIf { it.isNotBlank() }
            ?: taskArtistClean
            ?: parsedArtistClean
            ?: dispositionResolved?.artist
            ?: ""

        // If the user explicitly selected a catalog match in the browser dialog, always trust it.
        // Otherwise auto-search Apple iTunes and verify relevance so unrelated tracks never overwrite clean titles.
        val verifiedItunesMatch = preset ?: if (lookupTitle.isNotBlank()) {
            runCatching {
                spotifyRepository.searchBestTrackMatch(
                    rawTitle = lookupTitle,
                    rawArtist = lookupArtist
                )
            }.getOrNull()?.takeIf { candidate ->
                WebAudioTitleSanitizer.isPlausibleCatalogMatch(
                    lookupTitle = lookupTitle,
                    lookupArtist = lookupArtist,
                    candidateTitle = candidate.title,
                    candidateArtist = candidate.artists
                )
            }
        } else null

        val finalTitle = preset?.title?.takeIf { it.isNotBlank() }
            ?: verifiedItunesMatch?.title?.takeIf { it.isNotBlank() }
            ?: taskTitleClean
            ?: parsedTitleClean
            ?: dispositionResolved?.title
            ?: WebAudioTitleSanitizer.sanitizeWebText(task.title).ifBlank { "Audio Track" }

        val finalArtist = preset?.artists?.takeIf { it.isNotBlank() }
            ?: verifiedItunesMatch?.artists?.takeIf { it.isNotBlank() }
            ?: taskArtistClean
            ?: parsedArtistClean
            ?: dispositionResolved?.artist
            ?: "Unknown Artist"

        val finalAlbum = preset?.albumName?.takeIf { it.isNotBlank() }
            ?: verifiedItunesMatch?.albumName?.takeIf { it.isNotBlank() }
            ?: parsedAlbumClean
            ?: "Downloads"

        val finalYear = preset?.releaseYear?.takeIf { it.isNotBlank() }
            ?: verifiedItunesMatch?.releaseYear?.takeIf { it.isNotBlank() }
            ?: parsed.releaseYear.takeIf { it.matches(Regex("^\\d{4}$")) }.orEmpty()

        // Rename file on disk to clean "Artist - Title.ext" instead of random numbers/tmp names
        val cleanTargetFile = WebAudioTitleSanitizer.createCleanUniqueAudioFile(
            baseDirCanonical = baseDirCanonical,
            artist = finalArtist,
            title = finalTitle,
            extension = resolvedExtension,
            fallbackId = taskId
        )
        val audioFile = if (downloadedFile.canonicalFile != cleanTargetFile && downloadedFile.renameTo(cleanTargetFile)) {
            cleanTargetFile
        } else {
            downloadedFile
        }

        // Prefer verified official 600x600 cover art (overwriting spammy site promo images embedded in MP3s)
        val localCoverPath = verifiedItunesMatch?.coverUrl?.let { url ->
            spotifyRepository.downloadCoverArtToLocal(
                coverUrl = url,
                cacheKey = verifiedItunesMatch.id
            )
        } ?: parsed.coverArtPath
        val coverFile = localCoverPath?.let { File(it) }

        val manualLyrics = pendingTaskLyrics.remove(taskId)
        val finalLyrics = manualLyrics ?: parsed.lyrics ?: runCatching {
            lyricsRepository.fetchBestLyrics(
                title = finalTitle,
                artist = finalArtist,
                album = finalAlbum,
                durationMs = parsed.durationMs.takeIf { it > 0L } ?: (verifiedItunesMatch?.durationMs ?: 0L)
            )?.lyrics
        }.getOrNull()

        musicRepository.metadataParser.embedMetadataAndCover(
            audioFile = audioFile,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            releaseYear = finalYear,
            coverImageFile = coverFile,
            lyrics = finalLyrics
        )

        musicRepository.registerDownloadedTrack(
            audioFile = audioFile,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            releaseYear = finalYear,
            coverArtPath = localCoverPath,
            spotifyTrackId = verifiedItunesMatch?.id,
            spotifyAlbumId = verifiedItunesMatch?.albumId,
            spotifyArtistId = verifiedItunesMatch?.primaryArtistId,
            lyrics = finalLyrics
        )

        dao.updateTaskMetadata(
            taskId = taskId,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            releaseYear = finalYear,
            spotifyTrackId = verifiedItunesMatch?.id,
            spotifyCoverUrl = verifiedItunesMatch?.coverUrl
        )

        dao.updateTaskState(
            taskId = taskId,
            status = DownloadStatus.COMPLETED,
            progressPercent = 100,
            spotifyCoverUrl = verifiedItunesMatch?.coverUrl,
            outputFilePath = audioFile.absolutePath,
            errorMessage = null
        )
    }

    private fun extractDispositionFilename(contentDisposition: String): String? {
        if (contentDisposition.isBlank()) return null
        val match = Regex("""filename\*?=(?:UTF-8''|")?([^";\r\n]+)""", RegexOption.IGNORE_CASE)
            .find(contentDisposition)
        val raw = match?.groupValues?.getOrNull(1)?.trim('"', ' ')?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }

    private fun resolveAudioExtension(
        url: HttpUrl,
        contentDisposition: String,
        contentType: String
    ): String {
        val dispMatch = Regex("""filename\*?=(?:UTF-8''|")?([^";\r\n]+)""", RegexOption.IGNORE_CASE)
            .find(contentDisposition)
        val dispExt = dispMatch?.groupValues?.getOrNull(1)
            ?.trim('"', ' ')
            ?.substringAfterLast('.', "")
            ?.lowercase()
        if (!dispExt.isNullOrBlank() && dispExt in ALLOWED_AUDIO_EXTENSIONS) {
            return dispExt
        }

        val urlExt = url.pathSegments.lastOrNull()
            ?.substringAfterLast('.', "")
            ?.lowercase()
        if (!urlExt.isNullOrBlank() && urlExt in ALLOWED_AUDIO_EXTENSIONS) {
            return urlExt
        }

        return when {
            contentType.contains("mpeg") || contentType.contains("mp3") -> "mp3"
            contentType.contains("mp4") || contentType.contains("m4a") || contentType.contains("aac") -> "m4a"
            contentType.contains("flac") -> "flac"
            contentType.contains("ogg") || contentType.contains("opus") -> "ogg"
            contentType.contains("wav") -> "wav"
            contentType.contains("webm") -> "webm"
            else -> "mp3"
        }
    }

    private fun deriveTitleFromUrl(url: HttpUrl): String {
        val raw = url.pathSegments.lastOrNull { it.isNotBlank() }.orEmpty()
        return raw.substringBeforeLast('.')
            .replace(Regex("[-_+]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { url.host }
    }

    private fun isSafePublicHttpsUrl(url: HttpUrl): Boolean {
        if (!url.isHttps) return false
        val host = url.host.lowercase()
        if (host.isBlank() || host == "localhost" || host.endsWith(".local")) return false
        val ipCheck = runCatching {
            val addr = InetAddress.getByName(host)
            addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
        }.getOrDefault(false)
        return !ipCheck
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
            if (parsedStreamUrl == null || !isSafePublicHttpsUrl(parsedStreamUrl)) continue

            val reqBuilder = Request.Builder()
                .url(parsedStreamUrl)
                .header("User-Agent", candidate.userAgent)
                .get()
            candidate.refererUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }?.let { ref ->
                reqBuilder.header("Referer", ref)
            }
            val request = reqBuilder.build()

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
        private const val DEFAULT_WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private val ALLOWED_AUDIO_EXTENSIONS = setOf("mp3", "m4a", "webm", "opus", "mp3", "ogg", "aac", "flac", "wav")
    }
}
