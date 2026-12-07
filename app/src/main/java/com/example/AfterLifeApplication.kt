package com.example

import android.app.Application
import com.example.data.MusicRepository
import com.example.data.artist.ArtistImageRepository
import com.example.data.discovery.RecommendationRepository
import com.example.data.download.SongDownloadManager
import com.example.data.local.AfterLifeDatabase
import com.example.data.local.PlaybackPreferences
import com.example.data.lyrics.LyricsRepository
import com.example.data.metadata.LocalAudioMetadataParser
import com.example.data.spotify.SpotifyRepository
import com.example.data.sync.LocalMediaWatcher
import com.example.data.sync.LocalSyncService
import com.example.data.youtube.YouTubeExtractorRepository
import com.example.playback.PlaybackController
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    private val context = application.applicationContext

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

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
    val playbackPreferences: PlaybackPreferences = PlaybackPreferences(context)
    val metadataParser: LocalAudioMetadataParser = LocalAudioMetadataParser(context)
    val musicRepository: MusicRepository = MusicRepository(context, database, metadataParser)
    val spotifyRepository: SpotifyRepository = SpotifyRepository(okHttpClient, moshi, metadataParser)
    val artistImageRepository: ArtistImageRepository = ArtistImageRepository(okHttpClient)
    val recommendationRepository: RecommendationRepository =
        RecommendationRepository(spotifyRepository)
    val ytRepository: YouTubeExtractorRepository = YouTubeExtractorRepository(okHttpClient)
    val lyricsRepository: LyricsRepository = LyricsRepository(okHttpClient)
    val downloadManager: SongDownloadManager = SongDownloadManager(
        context = context,
        okHttpClient = okHttpClient,
        musicRepository = musicRepository,
        spotifyRepository = spotifyRepository,
        ytRepository = ytRepository,
        lyricsRepository = lyricsRepository
    )
    val playbackController: PlaybackController = PlaybackController(
        context = context,
        repository = musicRepository,
        preferences = playbackPreferences
    )
    val localSyncService: LocalSyncService = LocalSyncService(context)
    val localMediaWatcher: LocalMediaWatcher = LocalMediaWatcher(context, musicRepository)
}

class AfterLifeApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.localSyncService.start()
        container.localMediaWatcher.ensureWatching(runCatchUpScan = false)
    }
}
