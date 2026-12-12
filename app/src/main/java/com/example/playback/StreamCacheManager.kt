package com.example.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.example.data.api.AfterLifeApiRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Process-wide Media3 LRU disk cache (250 MB) for online audio streams.
 *
 * Benefits:
 * 1. Seeking backward, repeating, or replaying recent songs is 0 ms from local disk
 *    instead of incurring another 3–4 second Range round-trip.
 * 2. Predictive next-track pre-warming fetches the first ~1 MB of the upcoming track
 *    into the exact same cache ExoPlayer reads from, turning 15-second cold starts into
 *    near-instant transitions.
 */
@OptIn(UnstableApi::class)
object StreamCacheManager {

    private const val TAG = "StreamCacheManager"
    private const val CACHE_DIR_NAME = "media_stream_cache"
    private const val MAX_CACHE_BYTES = 250L * 1024L * 1024L
    private const val MIN_WARMED_BYTES = 256L * 1024L
    const val DEFAULT_PREWARM_BYTES = 1_024L * 1024L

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
     * Silently pre-caches the head of an upcoming HTTP audio stream into [SimpleCache].
     * Cancels cleanly if the user switches tracks before pre-warming completes.
     */
    suspend fun prewarmTrackHead(
        context: Context,
        audioUrl: String,
        maxBytes: Long = DEFAULT_PREWARM_BYTES
    ) = withContext(Dispatchers.IO) {
        if (!audioUrl.startsWith("http://", ignoreCase = true) &&
            !audioUrl.startsWith("https://", ignoreCase = true)
        ) {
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
        try {
            writer.cache()
            Log.d(TAG, "Pre-warmed ${maxBytes / 1024} KB for next stream track")
        } catch (e: CancellationException) {
            writer.cancel()
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Stream pre-warm skipped: ${e.message}")
        }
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
