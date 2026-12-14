package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.imageLoader
import coil.memory.MemoryCache
import com.example.data.MusicRepository
import com.example.data.api.AfterLifeApiRepository
import com.example.data.artist.ArtistImageRepository
import com.example.data.discovery.RecommendationRepository
import com.example.data.discovery.RecommendationsBackendClient
import com.example.data.download.SongDownloadManager
import com.example.data.local.AfterLifeDatabase
import com.example.data.local.PlaybackPreferences
import com.example.data.lyrics.LyricsRepository
import com.example.data.metadata.LocalAudioMetadataParser
import com.example.data.sync.LocalMediaWatcher
import com.example.data.sync.LocalSyncService
import com.example.data.update.GitHubAppUpdateChecker
import com.example.playback.PlaybackController
import com.example.ui.theme.ArtworkSwatchCache
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    val appContext: Context = application.applicationContext
    private val context = appContext

    /**
     * Dedicated interactive API client (search, Home feed, artist portrait lookups, metadata, lyrics).
     * Completely isolated Dispatcher & ConnectionPool so background downloads never block API calls.
     */
    val apiOkHttpClient: OkHttpClient = createApiOkHttpClient(context.cacheDir)

    /** Backwards-compatible alias pointing to the interactive API client. */
    val okHttpClient: OkHttpClient
        get() = apiOkHttpClient

    /**
     * Dedicated cover artwork client used exclusively by Coil and local cover embedding fallback.
     * Owns its own Dispatcher & ConnectionPool so artwork never waits behind audio downloads or API calls.
     */
    val coverOkHttpClient: OkHttpClient = createCoverOkHttpClient()

    /**
     * Strictly isolated client for background/manual audio file downloads.
     * Owns a bounded Dispatcher & ConnectionPool with no shared HTTP cache.
     */
    val downloadOkHttpClient: OkHttpClient = createDownloadOkHttpClient()

    companion object {
        fun createApiOkHttpClient(cacheDir: File): OkHttpClient = OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 8
            })
            .cache(Cache(File(cacheDir, "http_cache"), 20L * 1024L * 1024L))
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        fun createCoverOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 10
            })
            .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        fun createDownloadOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply {
                maxRequests = 4
                maxRequestsPerHost = 2
            })
            .connectionPool(ConnectionPool(2, 2, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(150, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    val database: AfterLifeDatabase = AfterLifeDatabase.getInstance(context)
    val firestore: com.google.firebase.firestore.FirebaseFirestore by lazy {
        com.google.firebase.firestore.FirebaseFirestore.getInstance(
            context.getString(R.string.firestore_database_id)
        )
    }
    val cloudSyncRepository: com.example.data.cloud.CloudSyncRepository by lazy {
        com.example.data.cloud.CloudSyncRepository(firestore)
    }
    val jamRepository: com.example.data.jam.JamRepository by lazy {
        com.example.data.jam.JamRepository(firestore)
    }
    val nearbyJamDiscoveryManager: com.example.data.jam.NearbyJamDiscoveryManager by lazy {
        com.example.data.jam.NearbyJamDiscoveryManager(context)
    }
    val playbackPreferences: PlaybackPreferences = PlaybackPreferences(context)
    val metadataParser: LocalAudioMetadataParser = LocalAudioMetadataParser(context)
    val musicRepository: MusicRepository = MusicRepository(
        context = context,
        database = database,
        metadataParser = metadataParser,
        playbackPreferences = playbackPreferences
    )
    val afterLifeApiRepository: AfterLifeApiRepository = AfterLifeApiRepository(
        okHttpClient = apiOkHttpClient,
        moshi = moshi,
        metadataParser = metadataParser,
        coverOkHttpClient = coverOkHttpClient,
        appContext = context
    )
    val artistImageRepository: ArtistImageRepository =
        ArtistImageRepository(afterLifeApiRepository)
    val recommendationsBackendClient: RecommendationsBackendClient =
        RecommendationsBackendClient(apiOkHttpClient)
    val recommendationRepository: RecommendationRepository =
        RecommendationRepository(afterLifeApiRepository, recommendationsBackendClient)
    val lyricsRepository: LyricsRepository = LyricsRepository(apiOkHttpClient)
    val downloadManager: SongDownloadManager = SongDownloadManager(
        context = context,
        downloadOkHttpClient = downloadOkHttpClient,
        musicRepository = musicRepository,
        apiRepository = afterLifeApiRepository,
        lyricsRepository = lyricsRepository,
        playbackPreferences = playbackPreferences
    )
    val playbackController: PlaybackController = PlaybackController(
        context = context,
        repository = musicRepository,
        preferences = playbackPreferences
    )
    val audioOutputController: com.example.playback.AudioOutputController =
        com.example.playback.AudioOutputController(
            context = context,
            preferences = playbackPreferences
        )
    val connectivityObserver: com.example.util.ConnectivityObserver =
        com.example.util.ConnectivityObserver(context)
    val localSyncService: LocalSyncService = LocalSyncService(
        context = context,
        playbackPreferences = playbackPreferences,
        connectivityObserver = connectivityObserver
    )
    val localMediaWatcher: LocalMediaWatcher = LocalMediaWatcher(context, musicRepository)
    val appUpdateChecker: GitHubAppUpdateChecker = GitHubAppUpdateChecker(okHttpClient)
    val appUpdateInstaller: com.example.data.update.AppUpdateInstaller =
        com.example.data.update.AppUpdateInstaller(context, okHttpClient)
    val homeSnapshotCache: com.example.data.discovery.HomeSnapshotCache =
        com.example.data.discovery.HomeSnapshotCache(context)
    val localBackupManager: com.example.data.backup.LocalBackupManager =
        com.example.data.backup.LocalBackupManager(
            context = context,
            musicRepository = musicRepository,
            playbackPreferences = playbackPreferences
        )
}

class AfterLifeApplication : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.localSyncService.start()
        container.localMediaWatcher.ensureWatching(runCatchUpScan = false)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun newImageLoader(): ImageLoader {
        val imageHttpClient = if (::container.isInitialized) {
            container.coverOkHttpClient
        } else {
            OkHttpClient.Builder()
                .dispatcher(Dispatcher().apply {
                    maxRequests = 32
                    maxRequestsPerHost = 10
                })
                .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
                .retryOnConnectionFailure(true)
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .build()
        }
        return ImageLoader.Builder(this)
            .okHttpClient(imageHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.15)
                    .strongReferencesEnabled(true)
                    .weakReferencesEnabled(false)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, ARTWORK_DISK_CACHE_DIR))
                    .maxSizeBytes(45L * 1024L * 1024L)
                    .build()
            }
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(true)
            .crossfade(180)
            .decoderDispatcher(Dispatchers.IO.limitedParallelism(4))
            .fetcherDispatcher(Dispatchers.IO.limitedParallelism(5))
            .respectCacheHeaders(false)
            .build()
    }

    fun trimAllMemoryCaches() {
        imageLoader.memoryCache?.clear()
        ArtworkSwatchCache.clear()
        if (::container.isInitialized) {
            container.artistImageRepository.clearMemoryCache()
            container.afterLifeApiRepository.clearMemoryCaches()
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            trimAllMemoryCaches()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        trimAllMemoryCaches()
    }

    companion object {
        const val ARTWORK_DISK_CACHE_DIR = "artwork_cache"
    }
}
