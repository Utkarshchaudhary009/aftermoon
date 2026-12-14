package com.example.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.example.data.api.AfterLifeApiRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Process-wide Media3 LRU disk cache (250 MB) for online audio streams.
 *
 * Benefits:
 * 1. Seeking backward, repeating, or replaying recent songs is 0 ms from local disk
 *    instead of incurring another Range round-trip.
 * 2. Predictive next-track pre-warming fetches the first ~1 MB of the upcoming track
 *    into the exact same cache ExoPlayer reads from.
 * 3. Zero-duplicate stream saving: [SongDownloadManager] inspects and harvests already-streamed
 *    bytes directly from [SimpleCache], using [CacheWriter] to fetch ONLY missing byte ranges
 *    (or exporting with 0 extra network bytes once 100% buffered).
 */
@OptIn(UnstableApi::class)
object StreamCacheManager {

    private const val TAG = "StreamCacheManager"
    private const val CACHE_DIR_NAME = "media_stream_cache"
    private const val MAX_CACHE_BYTES = 250L * 1024L * 1024L
    private const val MIN_WARMED_BYTES = 256L * 1024L
    const val DEFAULT_PREWARM_BYTES = 1_536L * 1024L
    const val CELLULAR_PREWARM_BYTES = 384L * 1024L

    /** Auto-save threshold: if a user skips a streaming song, complete only if strictly > 40% is cached. */
    const val AUTO_SAVE_CACHE_THRESHOLD = 0.40f

    data class StreamCacheProgress(
        val cachedBytes: Long,
        val contentLength: Long,
        val contiguousFromZeroBytes: Long = cachedBytes
    ) {
        val hasKnownLength: Boolean
            get() = contentLength > 0L

        val cachedFraction: Float
            get() = if (contentLength > 0L) {
                (cachedBytes.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }

        val isComplete: Boolean
            get() = contentLength > 0L &&
                cachedBytes >= contentLength &&
                contiguousFromZeroBytes >= contentLength

        /**
         * Returns true when more than [threshold] (default 40%) of the song has already been
         * buffered during streaming so background completion only needs to fetch the remainder.
         */
        fun exceedsAutoSaveThreshold(threshold: Float = AUTO_SAVE_CACHE_THRESHOLD): Boolean {
            return hasKnownLength && cachedFraction > threshold
        }
    }

    data class ExportedStreamResult(
        val bytesWritten: Long,
        val totalBytes: Long,
        val sniffedExtension: String?,
        val usedZeroNetworkBytes: Boolean
    )

    @Volatile
    private var simpleCache: SimpleCache? = null

    private fun getCache(context: Context): SimpleCache {
        return simpleCache ?: synchronized(this) {
            simpleCache ?: run {
                val appContext = context.applicationContext
                val cacheDir = File(appContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
                val databaseProvider = StandaloneDatabaseProvider(appContext)
                SimpleCache(
                    cacheDir,
                    LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
                    databaseProvider
                ).also { simpleCache = it }
            }
        }
    }

    private fun createUpstreamFactory(context: Context): DataSource.Factory {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(90_000)
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(AfterLifeApiRepository.USER_AGENT)
        return DefaultDataSource.Factory(context.applicationContext, httpFactory)
    }

    fun createPlaybackDataSourceFactory(context: Context): DataSource.Factory {
        return CacheDataSource.Factory()
            .setCache(getCache(context))
            .setUpstreamDataSourceFactory(createUpstreamFactory(context))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * Inspects how much of [audioUrl] is already buffered on local disk inside [SimpleCache].
     * Zero network I/O; safe to call periodically while streaming or on track switch.
     */
    fun inspectCacheProgress(context: Context, audioUrl: String): StreamCacheProgress {
        if (!isHttpUrl(audioUrl)) return StreamCacheProgress(0L, C.LENGTH_UNSET.toLong(), 0L)
        return runCatching {
            val cache = getCache(context)
            val contentLength = ContentMetadata.getContentLength(cache.getContentMetadata(audioUrl))
            if (contentLength <= 0L) {
                val partial = cache.getCachedBytes(audioUrl, 0L, Long.MAX_VALUE)
                StreamCacheProgress(
                    cachedBytes = partial,
                    contentLength = C.LENGTH_UNSET.toLong(),
                    contiguousFromZeroBytes = 0L
                )
            } else {
                val totalCached = cache.getCachedBytes(audioUrl, 0L, contentLength)
                    .coerceIn(0L, contentLength)
                val contiguous = cache.getCachedLength(audioUrl, 0L, contentLength)
                    .coerceIn(0L, contentLength)
                StreamCacheProgress(
                    cachedBytes = totalCached,
                    contentLength = contentLength,
                    contiguousFromZeroBytes = contiguous
                )
            }
        }.getOrElse {
            StreamCacheProgress(0L, C.LENGTH_UNSET.toLong(), 0L)
        }
    }

    /**
     * Completes any missing byte spans of [audioUrl] in [SimpleCache] using Media3 [CacheWriter]
     * (never re-downloading bytes already streamed!) and exports the contiguous audio file into
     * [destFile].
     *
     * When the track is already 100% cached, exports straight from disk with 0 network bytes.
     */
    suspend fun completeAndExportToFile(
        context: Context,
        audioUrl: String,
        destFile: File,
        allowNetworkCompletion: Boolean = true,
        onProgress: (cachedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): ExportedStreamResult? = withContext(Dispatchers.IO) {
        if (!isHttpUrl(audioUrl)) return@withContext null

        val cache = getCache(context)
        val initialProgress = inspectCacheProgress(context, audioUrl)
        val alreadyComplete = initialProgress.isComplete

        if (!alreadyComplete) {
            if (!allowNetworkCompletion) return@withContext null

            val cacheDataSource = CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(createUpstreamFactory(context))
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource()

            val dataSpec = DataSpec.Builder()
                .setUri(Uri.parse(audioUrl))
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET.toLong())
                .setKey(audioUrl)
                .build()

            val writer = CacheWriter(
                cacheDataSource,
                dataSpec,
                null
            ) { requestLength, bytesCached, _ ->
                onProgress(bytesCached, requestLength)
            }

            val job = currentCoroutineContext()[Job]
            val cancelHandle = job?.invokeOnCompletion { cause ->
                if (cause != null) {
                    writer.cancel()
                }
            }
            try {
                writer.cache()
            } catch (e: CancellationException) {
                writer.cancel()
                throw e
            } finally {
                cancelHandle?.dispose()
            }
        } else {
            onProgress(initialProgress.cachedBytes, initialProgress.contentLength)
        }

        // Export the now-complete audio stream directly from SimpleCache without touching network.
        val readOnlyCacheDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(null)
            .createDataSource()

        val exportSpec = DataSpec.Builder()
            .setUri(Uri.parse(audioUrl))
            .setPosition(0L)
            .setLength(C.LENGTH_UNSET.toLong())
            .setKey(audioUrl)
            .build()

        var bytesWritten = 0L
        var sniffedExtension: String? = null
        try {
            readOnlyCacheDataSource.open(exportSpec)
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(32 * 1024)
                var firstChunk = true
                while (true) {
                    val read = readOnlyCacheDataSource.read(buffer, 0, buffer.size)
                    if (read == C.RESULT_END_OF_INPUT || read <= 0) break
                    if (firstChunk) {
                        sniffedExtension = sniffAudioExtension(buffer, read)
                        firstChunk = false
                    }
                    output.write(buffer, 0, read)
                    bytesWritten += read
                }
            }
        } finally {
            runCatching { readOnlyCacheDataSource.close() }
        }

        if (bytesWritten < 4_096L) {
            runCatching { destFile.delete() }
            return@withContext null
        }

        val finalLength = ContentMetadata.getContentLength(cache.getContentMetadata(audioUrl))
            .takeIf { it > 0L } ?: bytesWritten

        ExportedStreamResult(
            bytesWritten = bytesWritten,
            totalBytes = finalLength.coerceAtLeast(bytesWritten),
            sniffedExtension = sniffedExtension,
            usedZeroNetworkBytes = alreadyComplete
        )
    }

    /**
     * Silently pre-caches the head of an upcoming HTTP audio stream into [SimpleCache].
     * Cancels cleanly if the user switches tracks before pre-warming completes.
     */
    suspend fun prewarmTrackHead(
        context: Context,
        audioUrl: String,
        maxBytes: Long = DEFAULT_PREWARM_BYTES
    ) = withContext(Dispatchers.IO) {
        if (!isHttpUrl(audioUrl)) {
            return@withContext
        }
        val cache = getCache(context)
        val alreadyCached = runCatching {
            cache.getCachedBytes(audioUrl, 0L, maxBytes)
        }.getOrDefault(0L)
        if (alreadyCached >= MIN_WARMED_BYTES) {
            return@withContext
        }

        val cacheDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(createUpstreamFactory(context))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()

        val dataSpec = DataSpec.Builder()
            .setUri(Uri.parse(audioUrl))
            .setPosition(0L)
            .setLength(maxBytes)
            .setKey(audioUrl)
            .build()

        val writer = CacheWriter(cacheDataSource, dataSpec, null, null)
        val job = currentCoroutineContext()[Job]
        val cancelHandle = job?.invokeOnCompletion { cause ->
            if (cause != null) {
                writer.cancel()
            }
        }
        try {
            writer.cache()
            Log.d(TAG, "Pre-warmed ${maxBytes / 1024} KB for next stream track")
        } catch (e: CancellationException) {
            writer.cancel()
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Stream pre-warm skipped: ${e.message}")
        } finally {
            cancelHandle?.dispose()
        }
    }

    /**
     * Sniffs the container extension from audio header magic bytes.
     * Accurately distinguishes MP4-wrapped AAC (`ftyp` -> "m4a", which supports full embedded cover
     * art & synced lyrics), raw ADTS AAC (`0xFF` + layer bits `00` -> "aac"), MP3 (`ID3` or MPEG
     * sync with non-zero layer bits -> "mp3"), FLAC (`fLaC`), OGG (`OggS`), and WAV (`RIFF`).
     */
    fun sniffAudioExtension(bytes: ByteArray, length: Int = bytes.size): String? {
        if (length < 4) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF

        // FLAC: "fLaC"
        if (b0 == 0x66 && b1 == 0x4C && b2 == 0x61 && b3 == 0x43) return "flac"
        // OGG/OPUS: "OggS"
        if (b0 == 0x4F && b1 == 0x67 && b2 == 0x67 && b3 == 0x53) return "ogg"
        // WAV: "RIFF"
        if (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46) return "wav"
        // MP4/M4A (including MP4-wrapped AAC): "ftyp" at offset 4
        if (length >= 8 &&
            (bytes[4].toInt() and 0xFF) == 0x66 &&
            (bytes[5].toInt() and 0xFF) == 0x74 &&
            (bytes[6].toInt() and 0xFF) == 0x79 &&
            (bytes[7].toInt() and 0xFF) == 0x70
        ) return "m4a"
        // MP3 with ID3v2 header: "ID3"
        if (b0 == 0x49 && b1 == 0x44 && b2 == 0x33) return "mp3"
        // ADTS AAC frame sync: 12 sync bits 0xFFF and 2 layer bits == 00 (0xFF 0xF0/0xF1/0xF8/0xF9)
        if (b0 == 0xFF && (b1 and 0xF6) == 0xF0) return "aac"
        // Raw MPEG Layer I/II/III frame sync: 11 sync bits 0xFFE + non-zero layer bits
        if (b0 == 0xFF && (b1 and 0xE0) == 0xE0 && (b1 and 0x06) != 0x00) return "mp3"
        return null
    }

    private fun isHttpUrl(url: String): Boolean {
        return url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
    }

    fun cacheSizeBytes(context: Context): Long {
        val activeCache = simpleCache
        if (activeCache != null) {
            return runCatching { activeCache.cacheSpace }.getOrDefault(0L)
        }
        return runCatching {
            val cacheDir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
            if (cacheDir.exists()) {
                cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            } else {
                0L
            }
        }.getOrDefault(0L)
    }

    fun clearCache(context: Context) {
        val activeCache = simpleCache
        if (activeCache != null) {
            runCatching {
                val keys = activeCache.keys.toList()
                for (key in keys) {
                    activeCache.removeResource(key)
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed clearing active stream cache: ${e.message}")
            }
        } else {
            runCatching {
                val cacheDir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
                if (cacheDir.exists()) {
                    cacheDir.deleteRecursively()
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed clearing stream cache directory: ${e.message}")
            }
        }
    }
}
