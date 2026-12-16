package com.example

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Bundle
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.imageLoader
import coil.memory.MemoryCache
import com.example.data.MusicRepository
import com.example.data.api.AfterLifeApiRepository
import com.example.data.artist.ArtistImageRepository
import com.example.data.artwork.ArtworkVaultCoordinator
import com.example.data.artwork.ArtworkVaultFetcher
import com.example.data.artwork.ArtworkVaultRegistry
import com.example.data.artwork.ArtworkVaultStore
import com.example.data.artwork.RawUrlToVaultArtworkMapper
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
import com.example.util.MemoryBudget
import com.example.util.MemoryBudgetProvider
import com.example.util.MemoryTrimAction
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(
    application: Application,
    val memoryBudget: MemoryBudget = MemoryBudgetProvider.resolveFromContext(application)
) {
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
    val artworkVaultStore: ArtworkVaultStore = ArtworkVaultStore(context)
    val artworkVaultCoordinator: ArtworkVaultCoordinator = ArtworkVaultCoordinator(
        vaultStore = artworkVaultStore,
        coverOkHttpClient = coverOkHttpClient
    )
    val afterLifeApiRepository: AfterLifeApiRepository = AfterLifeApiRepository(
        okHttpClient = apiOkHttpClient,
        moshi = moshi,
        metadataParser = metadataParser,
        coverOkHttpClient = coverOkHttpClient,
        appContext = context,
        memoryBudget = memoryBudget,
        artworkVaultCoordinator = artworkVaultCoordinator
    )
    val artistImageRepository: ArtistImageRepository =
        ArtistImageRepository(
            apiRepository = afterLifeApiRepository,
            memoryBudget = memoryBudget,
            artworkVaultStore = artworkVaultStore
        )
    val recommendationsBackendClient: RecommendationsBackendClient =
        RecommendationsBackendClient(apiOkHttpClient)
    val recommendationRepository: RecommendationRepository =
        RecommendationRepository(afterLifeApiRepository, recommendationsBackendClient)
    val lyricsRepository: LyricsRepository = LyricsRepository(
        okHttpClient = apiOkHttpClient,
        memoryBudget = memoryBudget
    )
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

    lateinit var memoryBudget: MemoryBudget
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var startedActivityCount = 0
    private var backgroundGraceJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        memoryBudget = MemoryBudgetProvider.resolveFromContext(this)
        ArtworkSwatchCache.configureMaxSize(memoryBudget.swatchCacheCapacity)
        container = AppContainer(this, memoryBudget)
        ArtworkVaultRegistry.install(
            vaultStore = container.artworkVaultStore,
            vaultCoordinator = container.artworkVaultCoordinator
        )
        container.artworkVaultStore.startAsyncInit()
        container.localSyncService.start()
        container.localMediaWatcher.ensureWatching(runCatchUpScan = false)
        registerUiVisibilityGraceCallbacks()
    }

    /**
     * Tracks foreground UI visibility independent of Foreground Service priority.
     * - Quick app switches (< 90s): 100% of Art RAM stays warm for 0 ms resume.
     * - Extended background listening (>= 90s UI hidden): demotes excess strong UI bitmaps into
     *   Coil's weak reference pool so Android GC can reclaim them if Camera/games need memory,
     *   protecting background playback from LMKD kills on Android 14+.
     */
    private fun registerUiVisibilityGraceCallbacks() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivityCount += 1
                if (startedActivityCount == 1) {
                    backgroundGraceJob?.cancel()
                    backgroundGraceJob = null
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (activity.isChangingConfigurations) return
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                if (startedActivityCount == 0) {
                    if (::container.isInitialized) {
                        container.artworkVaultStore.scheduleFlushOnBackground()
                    }
                    scheduleBackgroundArtGraceDemotion()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun scheduleBackgroundArtGraceDemotion() {
        backgroundGraceJob?.cancel()
        val delayMs = if (::memoryBudget.isInitialized) {
            memoryBudget.backgroundGraceDelayMs
        } else {
            MemoryBudgetProvider.DEFAULT_BACKGROUND_GRACE_MS
        }
        backgroundGraceJob = appScope.launch {
            delay(delayMs)
            if (startedActivityCount == 0) {
                softTrimStrongArtRam()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun newImageLoader(): ImageLoader {
        val budget = if (::memoryBudget.isInitialized) {
            memoryBudget
        } else {
            MemoryBudgetProvider.resolveFromContext(this)
        }
        val imageHttpClient = if (::container.isInitialized) {
            container.coverOkHttpClient
        } else {
            AppContainer.createCoverOkHttpClient()
        }
        val vaultCoordinator = if (::container.isInitialized) {
            container.artworkVaultCoordinator
        } else {
            val fallbackStore = ArtworkVaultStore(this).also { it.startAsyncInit() }
            ArtworkVaultCoordinator(fallbackStore, imageHttpClient).also {
                ArtworkVaultRegistry.install(fallbackStore, it)
            }
        }
        return ImageLoader.Builder(this)
            .okHttpClient(imageHttpClient)
            .components {
                add(RawUrlToVaultArtworkMapper())
                add(ArtworkVaultFetcher.Factory(vaultCoordinator))
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizeBytes(
                        MemoryBudgetProvider.resolveCoilMemoryCacheBytes(budget = budget)
                    )
                    .strongReferencesEnabled(true)
                    .weakReferencesEnabled(true)
                    .build()
            }
            // Persistent Artwork Vault in filesDir/artwork_vault replaces Coil's ephemeral temp cacheDir.
            .diskCache(null)
            .bitmapConfig(budget.highQualityBitmapConfig)
            .allowHardware(true)
            .crossfade(160)
            .decoderDispatcher(Dispatchers.IO.limitedParallelism(budget.decoderParallelism))
            .fetcherDispatcher(Dispatchers.IO.limitedParallelism(budget.fetcherParallelism))
            .respectCacheHeaders(false)
            .build()
    }

    /**
     * Demotes strong UI bitmaps into Coil's weak reference safety net without clearing
     * lightweight swatches, artist profiles, albums, lyrics, or disk cache.
     */
    fun softTrimStrongArtRam() {
        runCatching {
            imageLoader.memoryCache?.trimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        }
    }

    fun trimAllMemoryCaches() {
        runCatching { imageLoader.memoryCache?.clear() }
        ArtworkSwatchCache.clear()
        if (::container.isInitialized) {
            container.artistImageRepository.clearMemoryCache()
            container.afterLifeApiRepository.clearMemoryCaches()
            container.lyricsRepository.clearMemoryCache()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when (MemoryBudgetProvider.decideTrimAction(level)) {
            MemoryTrimAction.NONE -> Unit
            MemoryTrimAction.SOFT_TRIM_STRONG_ART_ONLY -> softTrimStrongArtRam()
            MemoryTrimAction.FULL_EVICT -> trimAllMemoryCaches()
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
