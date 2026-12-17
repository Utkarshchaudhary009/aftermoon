package com.example.data.download

import android.content.Context
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import com.example.data.MusicRepository
import com.example.data.SongAvailabilityIndex
import com.example.data.SongIdentity
import com.example.data.SongIdentityMatcher
import com.example.data.api.AfterLifeApiRepository
import com.example.data.api.OnlineTrack
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaybackPreferences
import com.example.data.local.StreamingQualityMode
import com.example.data.local.TrackEntity
import com.example.data.lyrics.LyricsParser
import com.example.data.matchKey
import com.example.data.toSongIdentity
import com.example.data.lyrics.LyricsRepository
import com.example.playback.StreamCacheManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

data class RestoreTrackRequest(
    val title: String,
    val artist: String,
    val album: String = "",
    val releaseYear: String = "",
    val trackId: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long = 0L
)

private fun RestoreTrackRequest.toSongIdentity(): SongIdentity = SongIdentity(
    catalogId = trackId,
    title = title,
    artist = artist,
    durationMs = durationMs
)

/**
 * Single-layer, cache-first download manager powered by the Afterlife OpenAPI backend:
 * https://tubelens-neon.vercel.app/afterlife/api/v1/track/download
 *
 * Key optimizations:
 * - Isolated [downloadOkHttpClient] (never shares Dispatcher/ConnectionPool with Cover Art or API).
 * - Strictly 1 active download at a time ([MAX_CONCURRENT_DOWNLOADS] = 1) so browsing stays snappy.
 * - Unified Audio Quality matching ExoPlayer streaming, enabling direct zero-duplicate harvesting
 *   from [StreamCacheManager] (0 extra network bytes at 100% cached, or missing-range-only completion).
 * - Full on-device cover art (reusing Coil's disk cache) and synced LRC lyrics embedding before
 *   publishing to `Music/AfterLife`.
 */
class SongDownloadManager(
    private val context: Context,
    private val downloadOkHttpClient: OkHttpClient,
    private val musicRepository: MusicRepository,
    private val apiRepository: AfterLifeApiRepository,
    private val lyricsRepository: LyricsRepository,
    private val playbackPreferences: PlaybackPreferences? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val activeCalls = ConcurrentHashMap<Long, okhttp3.Call>()
    private val pendingTaskLyrics = ConcurrentHashMap<Long, String>()
    private val pendingTaskStreamUrls = ConcurrentHashMap<Long, String>()
    private val pendingFavoriteKeys = ConcurrentHashMap<String, Boolean>()
    private val downloadSemaphore = Semaphore(permits = MAX_CONCURRENT_DOWNLOADS)
    private val enqueueMutex = Mutex()
    private val inflightTrackKeys = ConcurrentHashMap.newKeySet<String>()

    private val _completedTracks = MutableSharedFlow<TrackEntity>(extraBufferCapacity = 16)
    val completedTracks: SharedFlow<TrackEntity> = _completedTracks.asSharedFlow()

    val maxConcurrentDownloads: Int
        get() = MAX_CONCURRENT_DOWNLOADS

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

    /**
     * Manual download triggered by user button tap. Always downloads the full song (unaffected by
     * the 40% stream auto-save threshold), while still reusing any bytes already cached in
     * [StreamCacheManager] for the same unified audio URL.
     */
    fun enqueueOnlineTrack(
        track: OnlineTrack,
        preloadedLyrics: String? = null,
        knownStreamUrl: String? = null
    ) {
        scope.launch {
            enqueueOnlineTrackInternal(
                track = track,
                preloadedLyrics = preloadedLyrics,
                skipIfAlreadyInLibrary = true,
                knownStreamUrl = knownStreamUrl
            )
        }
    }

    fun markPendingFavorite(track: OnlineTrack, isFavorite: Boolean) {
        pendingFavoriteKeys[buildDedupKey(track)] = isFavorite
    }

    /**
     * Saves a streamed track into the local Library by harvesting bytes already cached in
     * [StreamCacheManager].
     *
     * - When [requireCompleteCache] is true: only runs if 100% of the stream is already on disk
     *   (0 extra network bytes).
     * - When [minCacheFraction] is provided (e.g. 0.40f on track skip): only runs if strictly more
     *   than 40% is already cached, fetching ONLY the missing remaining byte ranges.
     * - When both are null/false (e.g. user explicitly favorited the playing song): saves in full
     *   while still reusing all already-cached bytes.
     */
    fun enqueueStreamAutoSave(
        track: OnlineTrack,
        streamAudioUrl: String?,
        preloadedLyrics: String? = null,
        requireCompleteCache: Boolean = false,
        minCacheFraction: Float? = null,
        initialDelayMs: Long = 0L
    ) {
        scope.launch {
            if (initialDelayMs > 0L) {
                delay(initialDelayMs)
            }
            if (!streamAudioUrl.isNullOrBlank()) {
                val progress = StreamCacheManager.inspectCacheProgress(context, streamAudioUrl)
                if (requireCompleteCache && !progress.isComplete) {
                    return@launch
                }
                if (minCacheFraction != null &&
                    !progress.isComplete &&
                    !progress.exceedsAutoSaveThreshold(minCacheFraction)
                ) {
                    return@launch
                }
            } else if (requireCompleteCache || minCacheFraction != null) {
                return@launch
            }

            enqueueOnlineTrackInternal(
                track = track,
                preloadedLyrics = preloadedLyrics,
                skipIfAlreadyInLibrary = true,
                knownStreamUrl = streamAudioUrl
            )
        }
    }

    /**
     * Legacy compatibility entry point for immediate favorite-triggered background saves
     * (reuses any cached bytes in [StreamCacheManager] so nothing is downloaded twice).
     */
    fun enqueueStreamAutoDownload(
        track: OnlineTrack,
        preloadedLyrics: String? = null,
        initialDelayMs: Long = 0L,
        streamAudioUrl: String? = null
    ) {
        enqueueStreamAutoSave(
            track = track,
            streamAudioUrl = streamAudioUrl,
            preloadedLyrics = preloadedLyrics,
            requireCompleteCache = false,
            minCacheFraction = null,
            initialDelayMs = initialDelayMs
        )
    }

    private suspend fun enqueueOnlineTrackInternal(
        track: OnlineTrack,
        preloadedLyrics: String?,
        skipIfAlreadyInLibrary: Boolean,
        knownStreamUrl: String? = null
    ) {
        val dedupKey = buildDedupKey(track)
        if (!inflightTrackKeys.add(dedupKey)) return

        var launched = false
        try {
            val taskId = enqueueMutex.withLock {
                if (skipIfAlreadyInLibrary && isAlreadyInLocalLibrary(track)) {
                    return@withLock null
                }

                val activeTasks = musicRepository.downloadTaskDao.getAllTasksOnce()
                    .filter { it.status in ACTIVE_DOWNLOAD_STATUSES }
                val activeIndex = SongAvailabilityIndex(activeTasks) { it.toSongIdentity() }
                val existingActive = activeIndex.contains(track.toSongIdentity()) ||
                    activeTasks.any { task ->
                        track.trackUrl.isNotBlank() && task.sourceUrl == track.trackUrl
                    }
                if (existingActive) return@withLock null

                val insertedId = musicRepository.downloadTaskDao.insertTask(
                    DownloadTaskEntity(
                        sourceUrl = track.trackUrl,
                        title = track.title,
                        artist = track.artists,
                        album = track.albumName,
                        releaseYear = track.releaseYear,
                        durationMs = track.durationMs.coerceAtLeast(0L),
                        spotifyTrackId = track.id,
                        spotifyCoverUrl = track.coverUrl,
                        status = DownloadStatus.QUEUED
                    )
                )
                preloadedLyrics?.trim()?.takeIf { it.isNotBlank() }?.let {
                    pendingTaskLyrics[insertedId] = it
                }
                knownStreamUrl?.trim()?.takeIf { it.isNotBlank() }?.let {
                    pendingTaskStreamUrls[insertedId] = it
                }
                insertedId
            } ?: return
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
        val index = SongAvailabilityIndex(existing) { it.toSongIdentity() }
        return index.contains(track.toSongIdentity())
    }

    private fun buildDedupKey(track: OnlineTrack): String {
        val urlKey = track.trackUrl.trim().lowercase()
        if (urlKey.isNotBlank()) return urlKey
        return track.toSongIdentity().inflightKey("online")
    }

    private fun SongIdentity.inflightKey(prefix: String): String {
        val cleanCatalogId = catalogId?.trim()?.takeIf { it.isNotBlank() }
        val cleanDurationMs = durationMs.coerceAtLeast(0L)
        return if (cleanCatalogId != null) {
            "$prefix|catalog:$cleanCatalogId|duration:$cleanDurationMs"
        } else {
            "$prefix|meta:${matchKey()}|duration:$cleanDurationMs"
        }
    }

    fun enqueueRestoreByQuery(
        title: String,
        artist: String,
        album: String = "",
        releaseYear: String = "",
        trackId: String? = null,
        coverUrl: String? = null,
        durationMs: Long = 0L
    ) {
        enqueueRestoreRequests(
            listOf(
                RestoreTrackRequest(
                    title = title,
                    artist = artist,
                    album = album,
                    releaseYear = releaseYear,
                    trackId = trackId,
                    coverUrl = coverUrl,
                    durationMs = durationMs
                )
            )
        )
    }

    fun enqueueRestoreRequests(requests: List<RestoreTrackRequest>) {
        if (requests.isEmpty()) return
        val pending = ArrayList<Pair<String, RestoreTrackRequest>>(requests.size)
        for (request in requests) {
            val dedupKey = request.toSongIdentity().inflightKey("restore")
            if (inflightTrackKeys.add(dedupKey)) {
                pending.add(dedupKey to request)
            }
        }
        if (pending.isEmpty()) return

        scope.launch {
            val launchQueue = ArrayList<Pair<Long, String>>(pending.size)
            val launchedKeys = HashSet<String>()
            try {
                enqueueMutex.withLock {
                    val localTracks = musicRepository.getAllTracksOnce()
                    val localIndex = SongAvailabilityIndex(localTracks) { it.toSongIdentity() }
                    val activeTasks = musicRepository.downloadTaskDao.getAllTasksOnce()
                        .filter { it.status in ACTIVE_DOWNLOAD_STATUSES }
                    val activeIndex = SongAvailabilityIndex(activeTasks) { it.toSongIdentity() }
                    val acceptedIdentities = ArrayList<SongIdentity>()

                    for ((dedupKey, request) in pending) {
                        val identity = request.toSongIdentity()
                        if (localIndex.contains(identity) ||
                            activeIndex.contains(identity) ||
                            acceptedIdentities.any { SongIdentityMatcher.matches(it, identity) }
                        ) {
                            continue
                        }
                        val taskId = musicRepository.downloadTaskDao.insertTask(
                            DownloadTaskEntity(
                                sourceUrl = "",
                                title = request.title,
                                artist = request.artist,
                                album = request.album,
                                releaseYear = request.releaseYear,
                                durationMs = request.durationMs.coerceAtLeast(0L),
                                spotifyTrackId = request.trackId,
                                spotifyCoverUrl = request.coverUrl,
                                status = DownloadStatus.QUEUED
                            )
                        )
                        acceptedIdentities.add(identity)
                        launchQueue.add(taskId to dedupKey)
                    }
                }
                for ((taskId, dedupKey) in launchQueue) {
                    launchDownloadJob(taskId = taskId, knownTrack = null, dedupKey = dedupKey)
                    launchedKeys.add(dedupKey)
                }
            } finally {
                for ((dedupKey, _) in pending) {
                    if (dedupKey !in launchedKeys) {
                        inflightTrackKeys.remove(dedupKey)
                    }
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
                bytesDownloaded = 0L,
                totalBytes = 0L,
                errorMessage = null
            )
            val preset = if (task.sourceUrl.isNotBlank()) {
                OnlineTrack(
                    id = task.spotifyTrackId ?: task.id.toString(),
                    title = task.title,
                    artists = task.artist,
                    albumName = task.album,
                    releaseYear = task.releaseYear,
                    durationMs = task.durationMs.coerceAtLeast(0L),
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
        activeCalls.remove(taskId)?.cancel()
        activeJobs.remove(taskId)?.cancel()
        pendingTaskStreamUrls.remove(taskId)
        scope.launch {
            musicRepository.downloadTaskDao.updateTaskStage(
                taskId = taskId,
                status = DownloadStatus.CANCELLED,
                progressPercent = 0,
                errorMessage = "Cancelled by user"
            )
        }
    }

    fun deleteTask(taskId: Long) {
        activeCalls.remove(taskId)?.cancel()
        activeJobs.remove(taskId)?.cancel()
        pendingTaskStreamUrls.remove(taskId)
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
        activeCalls.remove(taskId)?.cancel()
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
                musicRepository.downloadTaskDao.updateTaskStage(
                    taskId = taskId,
                    status = DownloadStatus.FAILED,
                    progressPercent = 0,
                    errorMessage = e.localizedMessage ?: "Download failed"
                )
            } finally {
                activeCalls.remove(taskId)
                activeJobs.remove(taskId)
                pendingTaskStreamUrls.remove(taskId)
                dedupKey?.let { inflightTrackKeys.remove(it) }
            }
        }
        activeJobs[taskId] = job
    }

    private suspend fun executeDownload(taskId: Long, knownTrack: OnlineTrack?) {
        val dao = musicRepository.downloadTaskDao
        val task = dao.getTaskById(taskId) ?: return

        dao.updateTaskStage(taskId, DownloadStatus.RESOLVING, progressPercent = 5)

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
                durationMs = task.durationMs.coerceAtLeast(0L),
                explicit = false,
                coverUrl = task.spotifyCoverUrl ?: task.ytThumbnailUrl,
                trackUrl = task.sourceUrl
            )
            else -> apiRepository.findBestTrackMatch(task.title, task.artist)
        }

        val trackUrl = resolvedTrack?.trackUrl?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Track not found in Afterlife catalog")

        // Single unified Audio Quality shared identically with ExoPlayer streaming.
        val unifiedQuality = playbackPreferences?.getAudioQualityOnce() ?: StreamingQualityMode.M4A
        val fallbackExt = unifiedQuality.fallbackExtension

        // Prefer the exact URL streamed into SimpleCache (if any) so cache keys match 100%.
        val exactStreamUrl = pendingTaskStreamUrls.remove(taskId)
        val downloadEndpointUrl = exactStreamUrl ?: apiRepository.buildAudioEndpointUrl(
            trackUrl = trackUrl,
            format = unifiedQuality.apiFormat,
            fetchLyrics = false,
            enrichAlbumData = false
        )
        dao.updateTaskStage(taskId, DownloadStatus.DOWNLOADING, progressPercent = 10)

        val tempFile = File(downloadDir, ".tmp_${taskId}_${System.currentTimeMillis()}.part")
        var detectedExtension = fallbackExt

        var lastReportedPercent = 10
        var lastReportTimeMs = SystemClock.elapsedRealtime()

        suspend fun reportProgressThrottled(downloaded: Long, totalBytes: Long) {
            val now = SystemClock.elapsedRealtime()
            if (totalBytes > 0L) {
                val percent = 10 + ((downloaded * 78L) / totalBytes).toInt().coerceIn(0, 78)
                val shouldEmit = (percent >= lastReportedPercent + PROGRESS_MIN_PERCENT_DELTA &&
                    now - lastReportTimeMs >= PROGRESS_MIN_INTERVAL_MS) ||
                    (percent >= 88 && percent > lastReportedPercent)
                if (shouldEmit) {
                    lastReportedPercent = percent
                    lastReportTimeMs = now
                    dao.updateTaskState(
                        taskId = taskId,
                        status = DownloadStatus.DOWNLOADING,
                        progressPercent = percent,
                        bytesDownloaded = downloaded,
                        totalBytes = totalBytes.coerceAtLeast(downloaded)
                    )
                }
            } else if (now - lastReportTimeMs >= PROGRESS_MIN_INTERVAL_MS) {
                // Unknown Content-Length: persist real downloaded bytes without fabricating a percentage
                lastReportTimeMs = now
                dao.updateTaskState(
                    taskId = taskId,
                    status = DownloadStatus.DOWNLOADING,
                    progressPercent = 0,
                    bytesDownloaded = downloaded,
                    totalBytes = 0L
                )
            }
        }

        try {
            // Step 2A: Cache-first path — reuse bytes already streamed/pre-warmed in SimpleCache.
            // • 100% cached -> exports directly from disk (0 extra network bytes).
            // • Partially cached (>0%) -> Media3 CacheWriter fetches ONLY the missing byte ranges.
            val cacheProgress = StreamCacheManager.inspectCacheProgress(context, downloadEndpointUrl)
            val exportedFromCache = if (cacheProgress.cachedBytes > 0L) {
                runCatching {
                    StreamCacheManager.completeAndExportToFile(
                        context = context,
                        audioUrl = downloadEndpointUrl,
                        destFile = tempFile,
                        allowNetworkCompletion = true,
                        onProgress = { cachedBytes, totalBytes ->
                            // CacheWriter callback is synchronous; emit throttled Room updates safely.
                            val percent = if (totalBytes > 0L) {
                                10 + ((cachedBytes * 78L) / totalBytes).toInt().coerceIn(0, 78)
                            } else {
                                (lastReportedPercent + 4).coerceAtMost(85)
                            }
                            val now = SystemClock.elapsedRealtime()
                            if (percent >= lastReportedPercent + PROGRESS_MIN_PERCENT_DELTA &&
                                now - lastReportTimeMs >= PROGRESS_MIN_INTERVAL_MS
                            ) {
                                lastReportedPercent = percent
                                lastReportTimeMs = now
                                scope.launch {
                                    runCatching {
                                        dao.updateTaskState(
                                            taskId = taskId,
                                            status = DownloadStatus.DOWNLOADING,
                                            progressPercent = percent,
                                            bytesDownloaded = cachedBytes,
                                            totalBytes = totalBytes.coerceAtLeast(cachedBytes)
                                        )
                                    }
                                }
                            }
                        }
                    )
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "StreamCache export fallback to direct download: ${e.message}")
                    runCatching { tempFile.delete() }
                }.getOrNull()
            } else {
                null
            }

            if (exportedFromCache != null) {
                detectedExtension = exportedFromCache.sniffedExtension ?: fallbackExt
                Log.d(
                    TAG,
                    "Saved '${task.title}' via StreamCache (zeroNetwork=${exportedFromCache.usedZeroNetworkBytes}, ext=$detectedExtension)"
                )
            } else {
                // Step 2B: Cold manual download (nothing in StreamCache yet) using the isolated
                // downloadOkHttpClient so cover art and API traffic are never blocked.
                val request = Request.Builder()
                    .url(downloadEndpointUrl)
                    .header("User-Agent", AfterLifeApiRepository.USER_AGENT)
                    .get()
                    .build()

                val call = downloadOkHttpClient.newCall(request)
                activeCalls[taskId] = call
                try {
                    call.execute().use { response ->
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
                        var sniffedExt: String? = null

                        body.byteStream().use { input ->
                            FileOutputStream(tempFile).use { output ->
                                val buffer = ByteArray(16 * 1024)
                                var firstChunk = true
                                while (true) {
                                    if (call.isCanceled()) throw CancellationException("Cancelled by user")
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    if (firstChunk) {
                                        sniffedExt = StreamCacheManager.sniffAudioExtension(buffer, read)
                                        firstChunk = false
                                    }
                                    output.write(buffer, 0, read)
                                    downloaded += read
                                    reportProgressThrottled(downloaded, totalBytes)
                                }
                            }
                        }

                        if (downloaded < 4_096L) {
                            throw IllegalStateException("Downloaded audio stream was incomplete")
                        }
                        // Persist final verified byte counts before moving to TAGGING stage
                        dao.updateTaskState(
                            taskId = taskId,
                            status = DownloadStatus.DOWNLOADING,
                            progressPercent = 88,
                            bytesDownloaded = downloaded,
                            totalBytes = if (totalBytes > 0L) totalBytes.coerceAtLeast(downloaded) else downloaded
                        )
                        // Prefer magic-byte container detection over ambiguous HTTP headers so
                        // MP4-wrapped AAC stays `.m4a` (full tag embedding) and raw ADTS stays `.aac`.
                        detectedExtension = sniffedExt ?: headerExt ?: fallbackExt
                    }
                } catch (e: java.io.IOException) {
                    if (call.isCanceled()) throw CancellationException("Cancelled by user", e)
                    throw e
                } finally {
                    activeCalls.remove(taskId, call)
                }
            }
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        }

        // Step 3: Move to clean filename, reuse cached cover & synced lyrics when already available,
        // embed tags/cover/lyrics on-device, publish to Music/AfterLife, and register in Room.
        dao.updateTaskStage(taskId, DownloadStatus.TAGGING, progressPercent = 90)

        val userQueuedLyrics = pendingTaskLyrics.remove(taskId)?.trim()?.takeIf { it.isNotBlank() }
        val hasPreloadedSyncedLyrics = userQueuedLyrics != null &&
            LyricsParser.parse(userQueuedLyrics).isSynced
        val hasCoreMetadata = resolvedTrack.title.isNotBlank() &&
            resolvedTrack.artists.isNotBlank() &&
            !resolvedTrack.coverUrl.isNullOrBlank()

        // Skip redundant metadata API round-trip when streaming already resolved core metadata
        // AND time-synced LRC lyrics.
        val metaDetails = if (hasCoreMetadata && hasPreloadedSyncedLyrics) {
            null
        } else {
            apiRepository.getTrackMetadata(trackUrl, fetchLyrics = !hasPreloadedSyncedLyrics)
        }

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

        // Checks Coil's local disk cache first (0 extra network bytes) before falling back to the
        // isolated Cover Art OkHttpClient.
        val localCoverPath = apiRepository.downloadCoverArtToLocal(
            coverUrl = finalCoverUrl,
            cacheKey = "dl_${resolvedTrack.id}_$taskId"
        )

        val finalLyrics = resolveBestDownloadLyrics(
            userQueued = userQueuedLyrics,
            apiLyrics = metaDetails?.lyrics,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            durationMs = metaDetails?.durationMs ?: resolvedTrack.durationMs,
            catalogTrackId = resolvedTrack.id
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

        dao.updateTaskStage(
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
        durationMs: Long,
        catalogTrackId: String? = null
    ): String? {
        val cleanQueued = userQueued?.trim()?.takeIf { it.isNotBlank() }
        if (cleanQueued != null && LyricsParser.parse(cleanQueued).isSynced) {
            return cleanQueued
        }
        val persisted = musicRepository.getCachedLyrics(
            title = title,
            artist = artist,
            catalogTrackId = catalogTrackId
        )
        val cleanPersisted = persisted?.lyrics?.trim()?.takeIf { it.isNotBlank() }
        if (cleanPersisted != null && persisted.isSynced) {
            return cleanPersisted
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
        val chosen = when {
            lrcLib != null && lrcLib.isSynced -> lrcLib.lyrics
            cleanQueued != null -> cleanQueued
            cleanPersisted != null -> cleanPersisted
            cleanApi != null -> cleanApi
            else -> lrcLib?.lyrics
        }
        if (!chosen.isNullOrBlank()) {
            musicRepository.saveCachedLyrics(
                title = title,
                artist = artist,
                catalogTrackId = catalogTrackId,
                lyrics = chosen,
                isSynced = LyricsParser.parse(chosen).isSynced,
                source = "download"
            )
        }
        return chosen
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
            "mp4" in ct || "m4a" in ct -> "m4a"
            "aac" in ct -> "aac"
            "opus" in ct -> "opus"
            "ogg" in ct -> "ogg"
            "wav" in ct -> "wav"
            else -> null
        }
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
        const val MAX_CONCURRENT_DOWNLOADS = 1
        private val ACTIVE_DOWNLOAD_STATUSES = setOf(
            DownloadStatus.QUEUED,
            DownloadStatus.RESOLVING,
            DownloadStatus.DOWNLOADING,
            DownloadStatus.TAGGING
        )
        private const val PROGRESS_MIN_PERCENT_DELTA = 8
        private const val PROGRESS_MIN_INTERVAL_MS = 500L
        private val VALID_AUDIO_EXTENSIONS = setOf("flac", "m4a", "mp3", "ogg", "opus", "wav", "aac", "aiff")
    }
}
