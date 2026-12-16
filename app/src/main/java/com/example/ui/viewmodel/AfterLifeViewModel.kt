package com.example.ui.viewmodel

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import com.example.AfterLifeApplication
import com.example.AppContainer
import com.example.BuildConfig
import com.example.data.backup.BackupPlaylistRecord
import com.example.data.backup.BackupTrackRecord
import com.example.data.cloud.CloudPlaylist
import com.example.data.cloud.CloudSavedTrack
import com.example.data.cloud.CloudSyncRepository
import com.example.data.cloud.CloudUserProfile
import com.example.data.local.AppThemeMode
import com.example.data.local.AutoDownloadMode
import com.example.data.local.CustomThemePreset
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaybackSettings
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistSummary
import com.example.data.local.RecentStreamedTrack
import com.example.data.local.SavedPlaybackSession
import com.example.data.local.StreamingQualityMode
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.data.api.ArtistProfileData
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlinePlaylist
import com.example.data.api.OnlineTrack
import com.example.data.api.SearchCatalogResults
import com.example.data.api.SimilarArtistItem
import com.example.data.discovery.HomeDiscoveryBundle
import com.example.data.discovery.HomeDiscoveryShelf
import com.example.data.discovery.InsightsTimeframe
import com.example.data.discovery.ListeningInsightsEngine
import com.example.data.discovery.ListeningInsightsSnapshot
import com.example.data.discovery.OnboardingArtistCatalog
import com.example.data.discovery.OnboardingRegionFilter
import com.example.data.discovery.OnlineMixItem
import com.example.data.discovery.RecommendedArtistItem
import com.example.data.discovery.RecommendedPlaylistItem
import com.example.data.discovery.SuggestedPlaylist
import com.example.data.discovery.UserTasteProfile
import com.example.data.download.PublicMusicExporter
import com.example.data.lyrics.LyricsParser
import com.example.data.sync.LocalSyncStatus
import com.example.data.update.AppUpdateChannel
import com.example.data.update.AppUpdateState
import com.example.data.update.GitHubAppUpdateChecker
import com.example.playback.ActiveTrackStatus
import com.example.playback.AudioOutputUiState
import com.example.playback.PlaybackUiState
import com.example.playback.StreamCacheManager
import com.example.playback.toActiveTrackStatus
import com.example.ui.components.ArtworkTier
import com.example.ui.components.PromptVisualItem
import com.example.ui.components.SignInMilestone
import com.example.ui.components.SignInMilestonePrompt
import com.example.ui.components.formatByteSize
import com.example.ui.components.prefetchArtworkUrls
import com.example.ui.theme.ArtworkSwatchCache
import com.example.ui.theme.preloadArtworkPalette
import com.example.util.AppMemorySnapshot
import com.example.util.ArtistCreditParser
import com.example.util.MemoryBudgetProvider
import com.example.util.MemoryMonitor
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

enum class LibraryFilter {
    ALL,
    RECENT,
    FRESH,
    PLAYLISTS,
    ARTISTS,
    FAVORITES,
    LOCAL
}

data class ArtistSummary(
    val name: String,
    val trackCount: Int,
    val albumCount: Int,
    val fallbackCoverPath: String?
)

sealed interface UiLoadState<out T> {
    data object Idle : UiLoadState<Nothing>
    data object Loading : UiLoadState<Nothing>
    data class Success<T>(val data: T) : UiLoadState<T>
    data class Error(val message: String) : UiLoadState<Nothing>
}

sealed interface ArtistSpotlightState {
    data object Loading : ArtistSpotlightState
    data class Ready(val summary: String, val tagline: String?) : ArtistSpotlightState
    data object Unavailable : ArtistSpotlightState
}

data class OnboardingArtistSlot(
    val slotId: Int,
    val name: String,
    val imageUrl: String? = null,
    val isSelected: Boolean = false
)

sealed interface LyricsTarget {
    val title: String
    val artist: String
    val existingLyrics: String?

    data class LibraryTrack(val track: TrackEntity) : LyricsTarget {
        override val title: String get() = track.title
        override val artist: String get() = track.artist
        override val existingLyrics: String? get() = track.lyrics
    }

    data class PendingDownload(val task: DownloadTaskEntity) : LyricsTarget {
        override val title: String get() = task.title
        override val artist: String get() = task.artist
        override val existingLyrics: String? get() = null
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AfterLifeViewModel(
    private val container: AppContainer,
    private val currentUserId: String?,
    private val currentUserDisplayName: String
) : ViewModel() {

    private val appContext = container.appContext
    private val musicRepository = container.musicRepository
    private val artworkVaultStore = container.artworkVaultStore
    private val apiRepository = container.afterLifeApiRepository
    private val artistImageRepository = container.artistImageRepository
    private val recommendationRepository = container.recommendationRepository
    private val homeSnapshotCache = container.homeSnapshotCache
    private val downloadManager = container.downloadManager
    private val lyricsRepository = container.lyricsRepository
    private val cloudSyncRepository by lazy { container.cloudSyncRepository }
    private val localSyncService = container.localSyncService
    private val localMediaWatcher = container.localMediaWatcher
    private val playbackPreferences = container.playbackPreferences
    private val appUpdateChecker = container.appUpdateChecker
    private val appUpdateInstaller = container.appUpdateInstaller
    private val connectivityObserver = container.connectivityObserver
    private val localBackupManager = container.localBackupManager
    val playbackController = container.playbackController
    val audioOutputController = container.audioOutputController

    val appUpdateInstallState: StateFlow<com.example.data.update.AppUpdateInstallState> =
        appUpdateInstaller.state

    private val _isBackupBusy = MutableStateFlow(false)
    val isBackupBusy: StateFlow<Boolean> = _isBackupBusy.asStateFlow()

    private val _lastBackupStatus = MutableStateFlow<String?>(null)
    val lastBackupStatus: StateFlow<String?> = _lastBackupStatus.asStateFlow()

    private val _pendingRestoreBackupTracks = MutableStateFlow<List<BackupTrackRecord>>(emptyList())
    val pendingRestoreBackupTracks: StateFlow<List<BackupTrackRecord>> = _pendingRestoreBackupTracks.asStateFlow()

    private val _pendingRestoreBackupPlaylists = MutableStateFlow<List<BackupPlaylistRecord>>(emptyList())

    val audioOutputState: StateFlow<AudioOutputUiState> = audioOutputController.uiState

    private val _insightsTimeframe = MutableStateFlow(InsightsTimeframe.ALL_TIME)
    val insightsTimeframe: StateFlow<InsightsTimeframe> = _insightsTimeframe.asStateFlow()

    val isOnline: StateFlow<Boolean> = connectivityObserver.isOnline

    private val _isRefreshingHomeFeed = MutableStateFlow(false)
    val isRefreshingHomeFeed: StateFlow<Boolean> = _isRefreshingHomeFeed.asStateFlow()

    private var themeCloudSyncJob: Job? = null
    private var onlineQueueResolveJob: Job? = null
    private var nextTrackPrewarmJob: Job? = null
    private var streamCacheWatcherJob: Job? = null
    private var lastActiveOnlineTrack: TrackEntity? = null

    private val _recentlyReconnected = MutableStateFlow(false)
    val recentlyReconnected: StateFlow<Boolean> = _recentlyReconnected.asStateFlow()
    private var reconnectedBannerJob: Job? = null

    val downloadDirectoryPath: String
        get() = downloadManager.downloadDirectoryPath

    val playbackState: StateFlow<PlaybackUiState> = playbackController.uiState

    /**
     * Lightweight, positionMs-free playback status for scrollable lists/grids across the entire app.
     * Prevents 250ms seekbar progress ticks from recomposing Home, Library, Search, Artist, or Playlist lists.
     */
    val activeTrackStatus: StateFlow<ActiveTrackStatus> = playbackState
        .map { it.toActiveTrackStatus() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), ActiveTrackStatus())

    val appSettings: StateFlow<PlaybackSettings> = playbackPreferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), PlaybackSettings())

    // Fast, offline-first local SQLite (Room) streams — always active with or without login
    val allTracks: StateFlow<List<TrackEntity>> = musicRepository.allTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val playlistSummaries: StateFlow<List<PlaylistSummary>> = musicRepository.playlistSummaries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val downloadTasks: StateFlow<List<DownloadTaskEntity>> = musicRepository.allDownloadTasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    /**
     * Status-only projection of [downloadTasks] that ignores percentage/byte progress ticks.
     * Passed to Home, Library, Search, and Collection screens so active downloads never trigger
     * unnecessary recompositions while browsing and decoding cover art.
     */
    val browsingDownloadTasks: StateFlow<List<DownloadTaskEntity>> = musicRepository.allDownloadTasks
        .distinctUntilChanged { old, new ->
            old.size == new.size && old.indices.all { idx ->
                val a = old[idx]
                val b = new[idx]
                a.id == b.id &&
                    a.status == b.status &&
                    a.spotifyTrackId == b.spotifyTrackId &&
                    a.sourceUrl == b.sourceUrl
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // --- Real-Time Collaborative Jam Session Coordinator ---
    private val jamCoordinator: com.example.data.jam.JamSessionCoordinator =
        com.example.data.jam.JamSessionCoordinator(
            scope = viewModelScope,
            currentUserId = currentUserId,
            currentUserDisplayName = currentUserDisplayName,
            jamRepository = container.jamRepository,
            nearbyDiscovery = container.nearbyJamDiscoveryManager,
            playbackController = playbackController,
            apiRepository = apiRepository,
            getLocalLibrary = { allTracks.value },
            isCurrentlyOnline = { connectivityObserver.isCurrentlyOnline() },
            onShowMessage = { msg -> showSnackbar(msg) }
        )

    val jamState: StateFlow<com.example.data.jam.JamUiState> = jamCoordinator.uiState

    private val _jamOnlineSearchState =
        MutableStateFlow<UiLoadState<List<OnlineTrack>>>(UiLoadState.Idle)
    val jamOnlineSearchState: StateFlow<UiLoadState<List<OnlineTrack>>> =
        _jamOnlineSearchState.asStateFlow()
    private var jamOnlineSearchJob: Job? = null

    // --- Real-Time Firestore Cloud Sync Streams (Strictly Gated: Never queried when signed out) ---

    val cloudProfileState: StateFlow<UiLoadState<CloudUserProfile?>> =
        if (currentUserId.isNullOrBlank()) {
            MutableStateFlow(UiLoadState.Idle)
        } else {
            cloudSyncRepository.observeUserProfile(currentUserId)
                .map<CloudUserProfile?, UiLoadState<CloudUserProfile?>> { UiLoadState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing cloud profile", rootError)
                    emit(UiLoadState.Error(rootError.message ?: "Failed to sync profile"))
                }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiLoadState.Loading)
        }

    val cloudPlaylistsState: StateFlow<UiLoadState<List<CloudPlaylist>>> =
        if (currentUserId.isNullOrBlank()) {
            MutableStateFlow(UiLoadState.Idle)
        } else {
            cloudSyncRepository.observeCloudPlaylists(currentUserId)
                .map<List<CloudPlaylist>, UiLoadState<List<CloudPlaylist>>> { UiLoadState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing cloud playlists", rootError)
                    emit(UiLoadState.Error(rootError.message ?: "Failed to sync playlists"))
                }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiLoadState.Loading)
        }

    val cloudTracksState: StateFlow<UiLoadState<List<CloudSavedTrack>>> =
        if (currentUserId.isNullOrBlank()) {
            MutableStateFlow(UiLoadState.Idle)
        } else {
            cloudSyncRepository.observeCloudSavedTracks(currentUserId)
                .map<List<CloudSavedTrack>, UiLoadState<List<CloudSavedTrack>>> { UiLoadState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing cloud saved tracks", rootError)
                    emit(UiLoadState.Error(rootError.message ?: "Failed to sync saved tracks"))
                }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiLoadState.Loading)
        }

    val cloudSyncStatus: StateFlow<LocalSyncStatus> = localSyncService.syncStatus

    val isCloudSyncing: StateFlow<Boolean> = localSyncService.syncStatus
        .map { it.isSyncing }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    val isUnmeteredWifi: StateFlow<Boolean> = connectivityObserver.isUnmeteredWifi

    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    val filteredTracks: StateFlow<List<TrackEntity>> = combine(
        allTracks,
        _libraryFilter
    ) { tracks, filter ->
        when (filter) {
            LibraryFilter.ALL -> tracks
            LibraryFilter.RECENT -> tracks
                .filter { it.lastPlayedAt != null || it.playCount > 0 }
                .sortedByDescending { it.lastPlayedAt ?: 0L }
            LibraryFilter.FRESH -> tracks
                .filter { it.sourceType == TrackSourceType.YT_DOWNLOAD }
                .sortedByDescending { it.addedAt }
            LibraryFilter.PLAYLISTS -> tracks
            LibraryFilter.ARTISTS -> tracks
            LibraryFilter.FAVORITES -> tracks.filter { it.isFavorite }
            LibraryFilter.LOCAL -> tracks.filter { it.sourceType == TrackSourceType.LOCAL_IMPORT }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val libraryArtists: StateFlow<List<ArtistSummary>> = combine(
        allTracks,
        appSettings.map { it.selectedOnboardingArtists }.distinctUntilChanged()
    ) { tracks, pickedArtists ->
        val byNorm = LinkedHashMap<String, MutableList<TrackEntity>>()
        val displayNames = HashMap<String, String>()

        for (track in tracks) {
            val raw = track.artist.trim()
            if (raw.isBlank() || raw.equals("Unknown Artist", ignoreCase = true)) continue
            val credits = raw
                .split(",", "feat.", "ft.", "featuring", "×", ignoreCase = true)
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
                .ifEmpty { listOf(raw) }
            for (artistName in credits) {
                val norm = artistName.lowercase()
                displayNames.putIfAbsent(norm, artistName)
                byNorm.getOrPut(norm) { mutableListOf() }.add(track)
            }
        }

        val downloadedArtists = byNorm.map { (norm, artistTracks) ->
            ArtistSummary(
                name = displayNames[norm] ?: norm,
                trackCount = artistTracks.size,
                albumCount = artistTracks
                    .map { it.album.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .size,
                fallbackCoverPath = artistTracks
                    .asSequence()
                    .mapNotNull { it.coverArtPath?.takeIf(String::isNotBlank) }
                    .firstOrNull()
            )
        }.sortedWith(
            compareByDescending<ArtistSummary> { it.trackCount }
                .thenBy { it.name.lowercase() }
        )

        val seenNorms = byNorm.keys.toMutableSet()
        val pickedOnlyArtists = pickedArtists
            .map { it.trim() }
            .filter { name ->
                name.isNotBlank() &&
                    !name.equals("Unknown Artist", ignoreCase = true) &&
                    seenNorms.add(name.lowercase())
            }
            .map { name ->
                ArtistSummary(
                    name = name,
                    trackCount = 0,
                    albumCount = 0,
                    fallbackCoverPath = null
                )
            }

        downloadedArtists + pickedOnlyArtists
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val userTasteProfile: StateFlow<UserTasteProfile> = combine(
        allTracks,
        musicRepository.recentListeningEvents,
        appSettings.map { it.recentSearches }.distinctUntilChanged(),
        appSettings.map { it.selectedOnboardingArtists }.distinctUntilChanged()
    ) { tracks, events, recentSearches, onboardingArtists ->
        UserTasteProfile.build(
            tracks = tracks,
            events = events,
            recentSearches = recentSearches,
            onboardingArtists = onboardingArtists
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UserTasteProfile())

    val listeningInsights: StateFlow<ListeningInsightsSnapshot> = combine(
        allTracks,
        musicRepository.recentListeningEvents,
        _insightsTimeframe
    ) { tracks, events, timeframe ->
        ListeningInsightsEngine.build(
            tracks = tracks,
            events = events,
            timeframe = timeframe
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), ListeningInsightsSnapshot())

    private val _activeWrappedPeriod = MutableStateFlow<com.example.data.discovery.WrappedPeriod?>(null)
    private val _activeWrappedInitialMode = MutableStateFlow(com.example.ui.screens.WrappedDisplayMode.STORY)
    val activeWrappedInitialMode: StateFlow<com.example.ui.screens.WrappedDisplayMode> =
        _activeWrappedInitialMode.asStateFlow()

    val wrappedArchiveState: StateFlow<com.example.data.discovery.WrappedArchiveState> = combine(
        musicRepository.wrappedMonthlyRollups,
        allTracks,
        appSettings.map { it.dismissedWrappedBannerKey }.distinctUntilChanged()
    ) { rollups, tracks, dismissedKey ->
        com.example.data.discovery.AfterLifeWrappedEngine.buildArchiveState(
            rollups = rollups,
            tracks = tracks,
            dismissedBannerKey = dismissedKey
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000L),
        com.example.data.discovery.WrappedArchiveState()
    )

    val activeWrappedReport: StateFlow<com.example.data.discovery.WrappedReport?> = combine(
        _activeWrappedPeriod,
        musicRepository.wrappedMonthlyRollups,
        allTracks
    ) { period, rollups, tracks ->
        when (period) {
            null -> null
            is com.example.data.discovery.WrappedPeriod.Monthly -> {
                val rollup = rollups.firstOrNull { it.yearMonth == period.yearMonth } ?: return@combine null
                com.example.data.discovery.AfterLifeWrappedEngine.buildMonthlyReport(rollup, tracks)
            }
            is com.example.data.discovery.WrappedPeriod.Yearly -> {
                val yearRollups = rollups.filter { it.year == period.year }
                if (yearRollups.isEmpty()) return@combine null
                com.example.data.discovery.AfterLifeWrappedEngine.buildYearlyReport(period.year, yearRollups, tracks)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val suggestedPlaylists: StateFlow<List<SuggestedPlaylist>> = combine(
        allTracks,
        userTasteProfile
    ) { tracks, taste ->
        recommendationRepository.buildSuggestedPlaylists(tracks, taste)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _selectedArtistName = MutableStateFlow<String?>(null)
    val selectedArtistName: StateFlow<String?> = _selectedArtistName.asStateFlow()

    val selectedArtistTracks: StateFlow<List<TrackEntity>> = combine(
        allTracks,
        _selectedArtistName
    ) { tracks, name ->
        if (name.isNullOrBlank()) {
            emptyList()
        } else {
            val target = name.trim()
            tracks
                .filter { track ->
                    val raw = track.artist.trim()
                    raw.equals(target, ignoreCase = true) ||
                        raw.split(",", "&", "feat.", "ft.", "featuring", "×", ignoreCase = true)
                            .any { part -> part.trim().equals(target, ignoreCase = true) }
                }
                .sortedWith(
                    compareBy<TrackEntity> { it.album.trim().lowercase() }
                        .thenBy { it.title.trim().lowercase() }
                )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val artistBackStack = ArrayDeque<String>()

    private val _artistProfileState =
        MutableStateFlow<UiLoadState<ArtistProfileData>>(UiLoadState.Idle)
    val artistProfileState: StateFlow<UiLoadState<ArtistProfileData>> =
        _artistProfileState.asStateFlow()

    private val _selectedAlbum = MutableStateFlow<OnlineAlbum?>(null)
    val selectedAlbum: StateFlow<OnlineAlbum?> = _selectedAlbum.asStateFlow()

    private val _albumTracksState =
        MutableStateFlow<UiLoadState<List<OnlineTrack>>>(UiLoadState.Idle)
    val albumTracksState: StateFlow<UiLoadState<List<OnlineTrack>>> =
        _albumTracksState.asStateFlow()

    private val _artistAvatarUrls = MutableStateFlow<Map<String, String>>(emptyMap())
    val artistAvatarUrls: StateFlow<Map<String, String>> = _artistAvatarUrls.asStateFlow()

    private val _settledArtistAvatars = MutableStateFlow<Set<String>>(emptySet())
    val settledArtistAvatars: StateFlow<Set<String>> = _settledArtistAvatars.asStateFlow()

    private val _artistSpotlights = MutableStateFlow<Map<String, ArtistSpotlightState>>(emptyMap())
    val artistSpotlights: StateFlow<Map<String, ArtistSpotlightState>> = _artistSpotlights.asStateFlow()

    private val _pendingArtistPicker = MutableStateFlow<List<String>?>(null)
    val pendingArtistPicker: StateFlow<List<String>?> = _pendingArtistPicker.asStateFlow()

    private var artistProfileJob: Job? = null
    private var albumTracksJob: Job? = null
    private val artistAvatarJobs = mutableMapOf<String, Job>()
    private val attemptedArtistAvatars = mutableSetOf<String>()
    private val offlineOnlyArtistAvatars = mutableSetOf<String>()
    private val artistAvatarSemaphore = Semaphore(permits = 2)
    private val artistSpotlightJobs = mutableMapOf<String, Job>()
    private val artistSpotlightSemaphore = Semaphore(permits = 2)

    private val _imageCacheSizeLabel = MutableStateFlow("0 KB")
    val imageCacheSizeLabel: StateFlow<String> = _imageCacheSizeLabel.asStateFlow()

    private val _memorySnapshot = MutableStateFlow(AppMemorySnapshot())
    val memorySnapshot: StateFlow<AppMemorySnapshot> = _memorySnapshot.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _activeSignInPrompt = MutableStateFlow<SignInMilestonePrompt?>(null)
    val activeSignInPrompt: StateFlow<SignInMilestonePrompt?> = _activeSignInPrompt.asStateFlow()
    private var signInPromptJob: Job? = null

    val showLibraryProtectionCard: StateFlow<Boolean> = combine(
        appSettings,
        allTracks,
        playlistSummaries,
        connectivityObserver.isOnline
    ) { settings, tracks, pls, online ->
        if (!currentUserId.isNullOrBlank() || !online) return@combine false
        val hasInvestedContent = tracks.size >= 2 || pls.isNotEmpty()
        if (!hasInvestedContent) return@combine false
        val elapsedSinceDismiss = System.currentTimeMillis() - settings.libraryProtectionCardDismissedAtMs
        elapsedSinceDismiss >= LIBRARY_PROTECTION_CARD_SNOOZE_MS
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    private val _selectedPlaylistId = MutableStateFlow<Long?>(null)
    val selectedPlaylistId: StateFlow<Long?> = _selectedPlaylistId.asStateFlow()

    private val _selectedSuggestedPlaylistId = MutableStateFlow<String?>(null)
    val selectedSuggestedPlaylist: StateFlow<SuggestedPlaylist?> = combine(
        suggestedPlaylists,
        _selectedSuggestedPlaylistId
    ) { mixes, selectedId ->
        if (selectedId == null) null else mixes.firstOrNull { it.id == selectedId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val selectedPlaylist: StateFlow<PlaylistEntity?> = _selectedPlaylistId
        .flatMapLatest { id -> if (id == null) flowOf(null) else musicRepository.observePlaylist(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val selectedPlaylistTracks: StateFlow<List<TrackEntity>> = _selectedPlaylistId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else musicRepository.observePlaylistTracks(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // Unified Search (local SQLite library + Afterlife OpenAPI catalog together)
    private val _unifiedSearchQuery = MutableStateFlow("")
    val unifiedSearchQuery: StateFlow<String> = _unifiedSearchQuery.asStateFlow()

    val localSearchMatches: StateFlow<List<TrackEntity>> = combine(
        allTracks,
        _unifiedSearchQuery
    ) { tracks, query ->
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            emptyList()
        } else {
            tracks.filter {
                it.title.lowercase().contains(q) ||
                    it.artist.lowercase().contains(q) ||
                    it.album.lowercase().contains(q)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val localPlaylistSearchMatches: StateFlow<List<PlaylistSummary>> = combine(
        playlistSummaries,
        _unifiedSearchQuery
    ) { summaries, query ->
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            emptyList()
        } else {
            summaries.filter {
                it.playlist.name.lowercase().contains(q) ||
                    it.playlist.description.lowercase().contains(q)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val localArtistSearchMatches: StateFlow<List<ArtistSummary>> = combine(
        libraryArtists,
        _unifiedSearchQuery
    ) { artists, query ->
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            emptyList()
        } else {
            artists.filter { it.name.lowercase().contains(q) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _onlineSearchState =
        MutableStateFlow<UiLoadState<SearchCatalogResults>>(UiLoadState.Idle)
    val onlineSearchState: StateFlow<UiLoadState<SearchCatalogResults>> =
        _onlineSearchState.asStateFlow()

    private var onlineSearchJob: Job? = null

    private val _matchingTrack = MutableStateFlow<TrackEntity?>(null)
    val matchingTrack: StateFlow<TrackEntity?> = _matchingTrack.asStateFlow()

    private val _coverMatchResults =
        MutableStateFlow<UiLoadState<List<OnlineTrack>>>(UiLoadState.Idle)
    val coverMatchResults: StateFlow<UiLoadState<List<OnlineTrack>>> =
        _coverMatchResults.asStateFlow()

    private val _lyricsBrowserTarget = MutableStateFlow<LyricsTarget?>(null)
    val lyricsBrowserTarget: StateFlow<LyricsTarget?> = _lyricsBrowserTarget.asStateFlow()

    private val _isFetchingLyrics = MutableStateFlow(false)
    val isFetchingLyrics: StateFlow<Boolean> = _isFetchingLyrics.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _snackbarHasInternetAction = MutableStateFlow(false)
    val snackbarHasInternetAction: StateFlow<Boolean> = _snackbarHasInternetAction.asStateFlow()

    private val _homeDiscoveryState =
        MutableStateFlow<UiLoadState<HomeDiscoveryBundle>>(UiLoadState.Idle)
    val homeDiscoveryState: StateFlow<UiLoadState<HomeDiscoveryBundle>> =
        _homeDiscoveryState.asStateFlow()

    private val _homeDiscoveryShelves = MutableStateFlow<List<HomeDiscoveryShelf>>(emptyList())
    val homeDiscoveryShelves: StateFlow<List<HomeDiscoveryShelf>> =
        _homeDiscoveryShelves.asStateFlow()

    private val _endlessDiscoveryShelves = MutableStateFlow<List<HomeDiscoveryShelf>>(emptyList())
    val endlessDiscoveryShelves: StateFlow<List<HomeDiscoveryShelf>> =
        _endlessDiscoveryShelves.asStateFlow()

    private val _onlineMixes = MutableStateFlow<List<OnlineMixItem>>(emptyList())
    val onlineMixes: StateFlow<List<OnlineMixItem>> = _onlineMixes.asStateFlow()

    private val _extendingShelfIds = MutableStateFlow<Set<String>>(emptySet())
    val extendingShelfIds: StateFlow<Set<String>> = _extendingShelfIds.asStateFlow()

    private var loadedDiscoveryChapterCount: Int = 0
    private var nextChapterPageToPrefetch: Int = 1
    private val prefetchedChapters = ArrayDeque<List<HomeDiscoveryShelf>>()
    private var chapterPrefetchJob: Job? = null
    private val shelfExtensionJobs = mutableMapOf<String, Job>()

    private val _isLoadingMoreFeed = MutableStateFlow(false)
    val isLoadingMoreFeed: StateFlow<Boolean> = _isLoadingMoreFeed.asStateFlow()

    private val _canLoadMoreFeed = MutableStateFlow(true)
    val canLoadMoreFeed: StateFlow<Boolean> = _canLoadMoreFeed.asStateFlow()

    private var homeFeedJob: Job? = null
    private var loadMoreFeedJob: Job? = null
    private var homeFeedKey: String = ""

    private val _appUpdateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val appUpdateState: StateFlow<AppUpdateState> = _appUpdateState.asStateFlow()
    private var appUpdateCheckJob: Job? = null
    private var hasAutoCheckedUpdate: Boolean = false

    private val _isOnboardingReady = MutableStateFlow(false)
    val isOnboardingReady: StateFlow<Boolean> = _isOnboardingReady.asStateFlow()

    private val _isEditingTasteArtists = MutableStateFlow(false)
    val isEditingTasteArtists: StateFlow<Boolean> = _isEditingTasteArtists.asStateFlow()

    private val _selectedOnboardingRegion = MutableStateFlow(OnboardingRegionFilter.FOR_YOU)
    val selectedOnboardingRegion: StateFlow<OnboardingRegionFilter> =
        _selectedOnboardingRegion.asStateFlow()

    private val _onboardingArtistSlots = MutableStateFlow<List<OnboardingArtistSlot>>(emptyList())
    val onboardingArtistSlots: StateFlow<List<OnboardingArtistSlot>> =
        _onboardingArtistSlots.asStateFlow()
    private var nextOnboardingSlotId = 0
    private var activeOnboardingColumns = 3
    private var activeOnboardingRows = 4
    private var detectedOnboardingCountryCode = Locale.getDefault().country.orEmpty()
    private var configuredOnboardingKey: String? = null
    private val onboardingMorphJobs = mutableMapOf<Int, Job>()
    private val pendingOnboardingRowBuffer = mutableListOf<SimilarArtistItem>()

    // Maps synthetic negative IDs of directly-streamed online tracks back to their OnlineTrack metadata
    private val streamingTracksById = mutableMapOf<Long, OnlineTrack>()
    private val streamLyricsCache = LruCache<Long, String>(
        container.memoryBudget.lyricsCacheCapacity.coerceAtLeast(64)
    )
    private val attemptedSyncedLyricsKeys = mutableSetOf<String>()
    private var syncedLyricsJob: Job? = null

    private fun getStreamLyrics(trackId: Long): String? =
        synchronized(streamLyricsCache) { streamLyricsCache.get(trackId) }

    private fun putStreamLyrics(trackId: Long, lyrics: String) {
        synchronized(streamLyricsCache) { streamLyricsCache.put(trackId, lyrics) }
    }

    private fun clearStreamLyrics() {
        synchronized(streamLyricsCache) { streamLyricsCache.evictAll() }
    }

    init {
        playbackController.onResumeOnlineSessionRequested = { session ->
            resumeSavedOnlineSession(session)
        }
        viewModelScope.launch {
            runCatching { musicRepository.repairMissingLocalCovers() }
        }
        viewModelScope.launch {
            runCatching { musicRepository.ensureWrappedRollupsBackfilled() }
        }
        // Hydrate persisted artist portraits from the durable Artwork Vault on startup (0ms offline portraits)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val persisted = artworkVaultStore.getAllArtistPortraits()
                if (persisted.isNotEmpty()) {
                    val mapUpdates = buildMap {
                        persisted.values.forEach { rec ->
                            put(rec.displayName, rec.portraitUrl)
                            put(rec.normalizedArtist, rec.portraitUrl)
                        }
                    }
                    _artistAvatarUrls.update { mapUpdates + it }
                    _settledArtistAvatars.update { it + mapUpdates.keys }
                }
            }
        }
        // Keep Bucket A (Protected Library Vault) pinned in sync with every Library song & credited artist
        viewModelScope.launch(Dispatchers.IO) {
            allTracks.collect { tracks ->
                runCatching { artworkVaultStore.reconcileLibraryPins(tracks) }
            }
        }
        // Auto-upgrade any artist avatars that fell back while offline the moment connectivity returns
        viewModelScope.launch {
            connectivityObserver.isOnline.collect { online ->
                if (online && offlineOnlyArtistAvatars.isNotEmpty()) {
                    val toRetry = offlineOnlyArtistAvatars.toList()
                    offlineOnlyArtistAvatars.clear()
                    _settledArtistAvatars.update { it - toRetry.toSet() }
                    toRetry.take(12).forEach { ensureArtistAvatar(it) }
                }
            }
        }
        // Stale-While-Revalidate (0ms startup): instantly paint the last cached Home feed & Online Mixes
        viewModelScope.launch {
            val cached = runCatching { homeSnapshotCache.load() }.getOrNull()
            if (cached != null && _homeDiscoveryShelves.value.isEmpty()) {
                if (cached.shelves.isNotEmpty()) {
                    _homeDiscoveryShelves.value = cached.shelves
                    _homeDiscoveryState.value = UiLoadState.Success(HomeDiscoveryBundle())
                    prefetchShelvesArtwork(cached.shelves.take(3))
                }
                if (cached.onlineMixes.isNotEmpty() && _onlineMixes.value.isEmpty()) {
                    _onlineMixes.value = cached.onlineMixes
                    prefetchArtworkUrls(
                        appContext,
                        cached.onlineMixes.flatMap { it.coverUrls }.take(16),
                        ArtworkTier.MOSAIC_TILE
                    )
                }
            }
        }
        viewModelScope.launch {
            localMediaWatcher.newlyDetectedTracks.collect { count ->
                if (count > 0) {
                    showSnackbar("Detected $count new song(s) added on your phone")
                }
            }
        }
        // Wait for first real DataStore + Room emissions so existing users never see an onboarding flash
        viewModelScope.launch {
            val initialSettings = playbackPreferences.settingsFlow.first()
            val initialTracks = musicRepository.allTracks.first()
            if (initialTracks.isNotEmpty() && !initialSettings.hasCompletedArtistOnboarding) {
                playbackPreferences.setHasCompletedArtistOnboarding(true)
            }
            _isOnboardingReady.value = true
        }
        viewModelScope.launch {
            combine(
                allTracks,
                appSettings.map { it.selectedOnboardingArtists }.distinctUntilChanged()
            ) { tracks, onboardingArtists -> tracks to onboardingArtists }
                .collect { (tracks, onboardingArtists) ->
                    val key = onboardingArtists.joinToString(",") + "||" + tracks.joinToString("|") {
                        "${it.id}:${it.playCount}:${it.skipCount}:${it.isFavorite}"
                    }
                    if (key == homeFeedKey) return@collect
                    homeFeedKey = key
                    homeFeedJob?.cancel()
                    homeFeedJob = viewModelScope.launch {
                        loadHomeFeed(tracks, onboardingArtists = onboardingArtists)
                    }
                }
        }
        // Automatically fetch/upgrade synced lyrics (for missing OR plain-text lyrics on both
        // local & streamed songs), record streamed tracks for Home 2x3 Quick Resume, AND
        // save streamed tracks directly from ExoPlayer's SimpleCache without duplicate bandwidth:
        // • While playing: export with 0 extra bytes as soon as 100% is buffered.
        // • On track leave/skip: if > 40% is cached, fetch only the missing tail; else ignore.
        viewModelScope.launch {
            playbackState
                .map { it.currentTrack }
                .distinctUntilChangedBy { it?.id }
                .collect { activeTrack ->
                    val previousOnline = lastActiveOnlineTrack
                    if (previousOnline != null && previousOnline.id != activeTrack?.id) {
                        evaluateStreamAutoSaveOnTrackLeave(previousOnline)
                    }
                    streamCacheWatcherJob?.cancel()
                    streamCacheWatcherJob = null

                    if (activeTrack == null) {
                        lastActiveOnlineTrack = null
                        return@collect
                    }
                    ensureSyncedLyricsForTrack(activeTrack, force = false)
                    if (activeTrack.sourceType == TrackSourceType.ONLINE_STREAM) {
                        lastActiveOnlineTrack = activeTrack
                        recordRecentStreamedTrackForHome(activeTrack)
                        startActiveStreamCacheWatcher(activeTrack)
                    } else {
                        lastActiveOnlineTrack = null
                    }
                }
        }
        // Predictive next-track preloader (Wi-Fi AND cellular):
        // Once the active track settles cleanly for 2.5 seconds, concurrently warms:
        // 1. Next 2 tracks' crisp Hero artwork in Art RAM + dynamic palettes in ArtworkSwatchCache.
        // 2. Next track's synced lyrics in LRU cache so lyrics appear with zero spinner on skip.
        // 3. Next track's opening audio chunks in Media3 SimpleCache (1.5 MB Wi-Fi / 384 KB cellular).
        viewModelScope.launch {
            playbackState
                .map { state ->
                    val nextTrack = state.queue.getOrNull(state.currentIndex + 1)
                    val secondNextTrack = state.queue.getOrNull(state.currentIndex + 2)
                    Triple(
                        state.currentTrack?.id,
                        Pair(nextTrack, secondNextTrack),
                        state.isPlaying && !state.isBuffering
                    )
                }
                .distinctUntilChangedBy { (currentId, upcoming, isSteady) ->
                    Triple(
                        currentId,
                        Pair(upcoming.first?.id, upcoming.second?.id),
                        isSteady
                    )
                }
                .collect { (_, upcoming, isPlayingSteady) ->
                    nextTrackPrewarmJob?.cancel()
                    val nextTrack = upcoming.first
                    val secondNextTrack = upcoming.second
                    if (!isPlayingSteady || (nextTrack == null && secondNextTrack == null)) return@collect

                    nextTrackPrewarmJob = viewModelScope.launch {
                        delay(2_500L)
                        val upcomingTracks = listOfNotNull(nextTrack, secondNextTrack)
                        val upcomingCovers = upcomingTracks.mapNotNull { t ->
                            t.coverArtPath?.trim()?.takeIf { it.isNotEmpty() }
                                ?: t.remoteCoverUrl?.trim()?.takeIf { it.isNotEmpty() }
                        }

                        // 1. Warm Hero covers in Art RAM immediately (works offline for local art & online for remote art)
                        if (upcomingCovers.isNotEmpty()) {
                            prefetchArtworkUrls(appContext, upcomingCovers, ArtworkTier.HERO)
                        }

                        coroutineScope {
                            // 2. Warm dynamic palettes for next 2 tracks in ArtworkSwatchCache
                            upcomingCovers.forEach { coverPath ->
                                launch {
                                    runCatching { preloadArtworkPalette(appContext, coverPath) }
                                }
                            }

                            // 3. Warm next track's synced lyrics (online & local missing lyrics)
                            if (nextTrack != null && connectivityObserver.isCurrentlyOnline()) {
                                launch {
                                    preloadNextTrackLyrics(nextTrack)
                                }
                            }

                            // 4. Warm next track's streaming audio head on BOTH Wi-Fi and cellular
                            val nextStreamUrl = nextTrack?.audioUri?.takeIf {
                                it.startsWith("http://", ignoreCase = true) ||
                                    it.startsWith("https://", ignoreCase = true)
                            }
                            if (!nextStreamUrl.isNullOrBlank() && connectivityObserver.isCurrentlyOnline()) {
                                launch {
                                    val isWifi = connectivityObserver.isCurrentlyOnUnmeteredWifi()
                                    val prewarmBytes = MemoryBudgetProvider.prewarmBytesForNetwork(
                                        isUnmeteredWifi = isWifi,
                                        budget = container.memoryBudget
                                    )
                                    StreamCacheManager.prewarmTrackHead(
                                        context = appContext,
                                        audioUrl = nextStreamUrl,
                                        maxBytes = prewarmBytes
                                    )
                                }
                            }
                        }
                    }
                }
        }
        viewModelScope.launch {
            downloadManager.completedTracks.collect { savedTrack ->
                val relinked = relinkCompletedTrackWithSavedMetadata(savedTrack)
                playbackController.upgradeQueuedStreamTrack(relinked)
                currentUserId?.let { uid ->
                    cloudSyncRepository.upsertCloudSavedTrack(
                        userId = uid,
                        title = relinked.title,
                        artist = relinked.artist,
                        album = relinked.album,
                        releaseYear = relinked.releaseYear,
                        durationMs = relinked.durationMs,
                        coverUrl = relinked.remoteCoverUrl,
                        itunesTrackId = relinked.spotifyTrackId,
                        favorite = relinked.isFavorite,
                        genre = relinked.genre,
                        playCount = relinked.playCount,
                        skipCount = relinked.skipCount,
                        totalListenedMs = relinked.totalListenedMs,
                        lastPlayedAt = relinked.lastPlayedAt,
                        lyrics = relinked.lyrics,
                        clientUpdatedAt = relinked.updatedAt,
                        preserveExistingFavorite = true
                    )
                    localSyncService.scheduleSyncAfterLocalChange()
                }
            }
        }
        // Calm background Auto-Restore on Wi-Fi: downloads missing cloud-only songs silently without
        // ever cluttering the Library tab with unplayable ghost rows.
        viewModelScope.launch {
            combine(
                appSettings.map { it.autoRestoreCloudOnWifi }.distinctUntilChanged(),
                connectivityObserver.isUnmeteredWifi,
                cloudTracksState
            ) { autoRestore, onWifi, cloudState ->
                Triple(autoRestore, onWifi, cloudState)
            }.collect { (autoRestore, onWifi, cloudState) ->
                if (!autoRestore || !onWifi || currentUserId.isNullOrBlank()) return@collect
                val cloudTracks = (cloudState as? UiLoadState.Success)?.data ?: return@collect
                if (cloudTracks.isEmpty()) return@collect
                val localTracks = allTracks.value
                val localKeys = localTracks
                    .map { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
                    .toSet()
                val localCatalogIds = localTracks.mapNotNull { it.spotifyTrackId }.toSet()
                val missing = cloudTracks.filter { cloud ->
                    val key = "${cloud.title.trim().lowercase()}|${cloud.artist.trim().lowercase()}"
                    key !in localKeys &&
                        (cloud.itunesTrackId.isNullOrBlank() || cloud.itunesTrackId !in localCatalogIds)
                }
                missing.forEach { cloud ->
                    downloadManager.enqueueRestoreByQuery(
                        title = cloud.title,
                        artist = cloud.artist,
                        album = cloud.album.orEmpty(),
                        releaseYear = cloud.releaseYear.orEmpty(),
                        trackId = cloud.itunesTrackId ?: cloud.id,
                        coverUrl = cloud.coverUrl
                    )
                }
            }
        }
        // Behavioral growth milestone: once a signed-out user saves/downloads 3+ songs (or 3+ favorites),
        // gently invite 1-tap Google backup with their actual song covers (fires at most once ever).
        viewModelScope.launch {
            combine(
                allTracks,
                appSettings,
                _isImporting,
                connectivityObserver.isOnline
            ) { tracks, settings, importing, online ->
                Triple(tracks, settings, !importing && online)
            }.collect { (tracks, settings, eligibleEnv) ->
                if (!currentUserId.isNullOrBlank() || !eligibleEnv) return@collect
                if (!settings.hasCompletedArtistOnboarding) return@collect
                val favCount = tracks.count { it.isFavorite }
                if (tracks.size < 3 && favCount < 3) return@collect
                if (SignInMilestone.THREE_SONGS_SAVED.name in settings.seenSignInMilestones) return@collect

                val visuals = tracks
                    .sortedByDescending { it.isFavorite }
                    .take(3)
                    .map {
                        PromptVisualItem(
                            localPath = it.coverArtPath,
                            remoteUrl = it.remoteCoverUrl,
                            seed = it.title
                        )
                    }
                val countLabel = if (tracks.size >= 3) {
                    "${tracks.size} songs"
                } else {
                    "$favCount favorite songs"
                }
                evaluateMilestonePrompt(
                    milestone = SignInMilestone.THREE_SONGS_SAVED,
                    headline = "Keep your $countLabel safe",
                    body = "Right now your library lives on this phone only. Back it up free with Google so it restores anytime you switch phones.",
                    visuals = visuals,
                    delayMs = 1200L
                )
            }
        }
        // Silently migrate any legacy private-folder downloads into uninstall-proof Music/AfterLife
        viewModelScope.launch {
            runCatching { musicRepository.migratePrivateDownloadsToPublicMusic() }
        }
        viewModelScope.launch {
            appSettings.collect { settings ->
                if (!hasAutoCheckedUpdate && settings.autoCheckAppUpdates) {
                    if (connectivityObserver.isCurrentlyOnline()) {
                        hasAutoCheckedUpdate = true
                        checkForAppUpdate(silent = true)
                    }
                }
            }
        }
        // Live connectivity observer: show calm "Back online" confirmation & auto-recover waiting online surfaces
        viewModelScope.launch {
            var wasOffline = !connectivityObserver.isCurrentlyOnline()
            connectivityObserver.isOnline.collect { online ->
                if (!online) {
                    wasOffline = true
                    reconnectedBannerJob?.cancel()
                    _recentlyReconnected.value = false
                } else if (wasOffline) {
                    wasOffline = false
                    reconnectedBannerJob?.cancel()
                    _recentlyReconnected.value = true
                    reconnectedBannerJob = viewModelScope.launch {
                        delay(2_400L)
                        _recentlyReconnected.value = false
                    }
                    // Silently auto-recover any online surface that was waiting for connection
                    if (_homeDiscoveryShelves.value.isEmpty() ||
                        _homeDiscoveryState.value !is UiLoadState.Success ||
                        _onlineMixes.value.isEmpty()
                    ) {
                        refreshHomeFeed()
                    } else {
                        ensureChapterBufferWarmed()
                    }
                    if (_selectedArtistName.value != null &&
                        _artistProfileState.value !is UiLoadState.Success
                    ) {
                        refreshArtistProfile()
                    }
                    if (_selectedAlbum.value != null &&
                        _albumTracksState.value !is UiLoadState.Success
                    ) {
                        retrySelectedAlbum()
                    }
                    if (_unifiedSearchQuery.value.trim().length >= 2 &&
                        _onlineSearchState.value !is UiLoadState.Success
                    ) {
                        submitUnifiedSearch()
                    }
                    if (!hasAutoCheckedUpdate && appSettings.value.autoCheckAppUpdates) {
                        hasAutoCheckedUpdate = true
                        checkForAppUpdate(silent = true)
                    }
                }
            }
        }
    }

    fun effectiveRecommendationApiBaseUrl(): String {
        val fromBuild = BuildConfig.RECOMMENDATIONS_API_URL.trim()
        if (fromBuild.isNotBlank() && !fromBuild.equals("UNCONFIGURED", ignoreCase = true)) {
            return fromBuild
        }
        return HARDCODED_RECOMMENDATIONS_API_URL
    }

    fun effectiveGithubUpdateRepo(): String {
        return BuildConfig.GITHUB_UPDATE_REPO.trim()
            .ifBlank { GitHubAppUpdateChecker.DEFAULT_GITHUB_REPO }
    }

    fun checkForAppUpdate(
        silent: Boolean = false,
        channelOverride: AppUpdateChannel? = null
    ) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            _appUpdateState.value = AppUpdateState.Idle
            if (!silent) {
                showOfflineNotice("check for updates")
            }
            return
        }
        val repo = effectiveGithubUpdateRepo()
        appUpdateCheckJob?.cancel()
        appUpdateCheckJob = viewModelScope.launch {
            val targetChannel = channelOverride ?: playbackPreferences.getAppUpdateChannelOnce()
            _appUpdateState.value = AppUpdateState.Checking
            val state = appUpdateChecker.checkLatestRelease(repo, targetChannel)
            _appUpdateState.value = state
            if (!silent) {
                when (state) {
                    is AppUpdateState.UpdateAvailable -> {
                        val prefix = if (state.release.isBeta) "Beta update" else "Update"
                        showSnackbar("$prefix available: ${state.release.displayVersion}")
                    }
                    is AppUpdateState.UpToDate -> {
                        val message = if (state.awaitingNextStable) {
                            "Ahead on Beta — you'll get the next Stable build automatically"
                        } else {
                            "You're on the latest ${state.channel.label} build"
                        }
                        showSnackbar(message)
                    }
                    is AppUpdateState.Error ->
                        showSnackbar(state.message)
                    else -> Unit
                }
            }
        }
    }

    fun setAutoCheckAppUpdates(enabled: Boolean) {
        viewModelScope.launch {
            playbackPreferences.setAutoCheckAppUpdates(enabled)
        }
    }

    fun setAppUpdateChannel(channel: AppUpdateChannel) {
        viewModelScope.launch {
            playbackPreferences.setAppUpdateChannel(channel)
            checkForAppUpdate(silent = false, channelOverride = channel)
        }
    }

    fun startInAppUpdate(release: com.example.data.update.AppReleaseInfo) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("download the update")
            return
        }
        appUpdateInstaller.startUpdate(release)
    }

    fun cancelInAppUpdate() {
        appUpdateInstaller.cancelUpdate()
    }

    fun resumePendingUpdateInstall() {
        appUpdateInstaller.resumeIfPermissionGranted()
    }

    fun buildManageUnknownSourcesIntent(): android.content.Intent =
        appUpdateInstaller.buildManageUnknownSourcesIntent()

    fun dismissUpdatePrompt(buildNumber: Int) {
        if (buildNumber > 0) {
            viewModelScope.launch {
                playbackPreferences.setDismissedUpdateBuildNumber(buildNumber)
            }
        }
    }

    fun markAutoAudioPermissionPrompted() {
        viewModelScope.launch {
            playbackPreferences.markAutoAudioPermissionPrompted()
        }
    }

    /**
     * Sizes the artist onboarding grid to the device's actual viewport in complete rows
     * (e.g. 3x4=12 or 3x5=15 on phones, 4x4=16 or 4x5=20 on foldables, 5x4=20+ on tablets)
     * using a region-weighted + global multi-genre starter pool with zero orphan trailing slots.
     */
    fun configureOnboardingGrid(
        columns: Int,
        initialRows: Int,
        countryCode: String = Locale.getDefault().country
    ) {
        val safeCols = columns.coerceIn(3, 6)
        val safeRows = initialRows.coerceIn(3, 5)
        val normalizedCountry = countryCode.trim().uppercase(Locale.US)
        val regionFilter = _selectedOnboardingRegion.value
        val targetMinSlots = safeCols * safeRows
        val gridKey = "$safeCols:$safeRows:$normalizedCountry:${regionFilter.name}"

        activeOnboardingColumns = safeCols
        activeOnboardingRows = safeRows
        detectedOnboardingCountryCode = normalizedCountry

        val current = _onboardingArtistSlots.value
        if (configuredOnboardingKey == gridKey &&
            current.size >= targetMinSlots &&
            current.size % safeCols == 0
        ) {
            return
        }
        configuredOnboardingKey = gridKey

        val savedArtists = appSettings.value.selectedOnboardingArtists
        val savedLower = savedArtists.map { it.trim().lowercase() }.toSet()

        _onboardingArtistSlots.update { existing ->
            val working = if (existing.isEmpty()) {
                val seeded = mutableListOf<OnboardingArtistSlot>()
                val usedLower = mutableSetOf<String>()
                // Keep any previously saved taste artists pre-selected first
                savedArtists.forEach { name ->
                    val norm = name.trim().lowercase()
                    if (norm.isNotBlank() && usedLower.add(norm)) {
                        seeded += OnboardingArtistSlot(
                            slotId = nextOnboardingSlotId++,
                            name = name.trim(),
                            imageUrl = _artistAvatarUrls.value[name.trim()],
                            isSelected = true
                        )
                    }
                }
                val desiredTotal = maxOf(
                    targetMinSlots,
                    ((seeded.size + safeCols - 1) / safeCols) * safeCols
                )
                val needed = (desiredTotal - seeded.size).coerceAtLeast(0)
                if (needed > 0) {
                    val starters = OnboardingArtistCatalog.buildStarterArtists(
                        countryCode = normalizedCountry,
                        regionFilter = regionFilter,
                        targetCount = needed,
                        excludeLowercase = usedLower
                    )
                    starters.forEach { artistName ->
                        seeded += OnboardingArtistSlot(
                            slotId = nextOnboardingSlotId++,
                            name = artistName,
                            imageUrl = _artistAvatarUrls.value[artistName],
                            isSelected = false
                        )
                    }
                }
                seeded
            } else {
                // Preserve existing slots & selection state, syncing saved picks and aligning to full rows
                val synced = existing.map { slot ->
                    if (slot.name.trim().lowercase() in savedLower) {
                        slot.copy(isSelected = true)
                    } else {
                        slot
                    }
                }.toMutableList()
                val usedLower = synced.map { it.name.trim().lowercase() }.toMutableSet()
                savedArtists.forEach { name ->
                    val norm = name.trim().lowercase()
                    if (norm.isNotBlank() && usedLower.add(norm)) {
                        synced += OnboardingArtistSlot(
                            slotId = nextOnboardingSlotId++,
                            name = name.trim(),
                            imageUrl = _artistAvatarUrls.value[name.trim()],
                            isSelected = true
                        )
                    }
                }
                val alignedCount = maxOf(
                    targetMinSlots,
                    ((synced.size + safeCols - 1) / safeCols) * safeCols
                )
                val extraNeeded = (alignedCount - synced.size).coerceAtLeast(0)
                if (extraNeeded > 0) {
                    val extras = OnboardingArtistCatalog.buildStarterArtists(
                        countryCode = normalizedCountry,
                        regionFilter = regionFilter,
                        targetCount = extraNeeded,
                        excludeLowercase = usedLower
                    )
                    extras.forEach { artistName ->
                        synced += OnboardingArtistSlot(
                            slotId = nextOnboardingSlotId++,
                            name = artistName,
                            imageUrl = _artistAvatarUrls.value[artistName],
                            isSelected = false
                        )
                    }
                }
                synced
            }
            working
        }
    }

    /**
     * Switches the regional artist pool in-place: preserves all currently selected artists and
     * smoothly morphs unselected slots into artists from the chosen region/scene while keeping
     * exact complete rows.
     */
    fun selectOnboardingRegion(region: OnboardingRegionFilter) {
        if (_selectedOnboardingRegion.value == region) return
        _selectedOnboardingRegion.value = region
        pendingOnboardingRowBuffer.clear()
        onboardingMorphJobs.values.forEach { it.cancel() }
        onboardingMorphJobs.clear()

        val safeCols = activeOnboardingColumns.coerceIn(3, 6)
        val minSlots = safeCols * activeOnboardingRows.coerceIn(3, 5)
        configuredOnboardingKey = "$safeCols:$activeOnboardingRows:$detectedOnboardingCountryCode:${region.name}"

        _onboardingArtistSlots.update { live ->
            val selectedLower = live.filter { it.isSelected }
                .map { it.name.trim().lowercase() }
                .toMutableSet()
            val targetTotal = maxOf(minSlots, ((live.size + safeCols - 1) / safeCols) * safeCols)
            val unselectedCount = (targetTotal - live.count { it.isSelected }).coerceAtLeast(0)
            val freshPool = ArrayDeque(
                OnboardingArtistCatalog.buildStarterArtists(
                    countryCode = detectedOnboardingCountryCode,
                    regionFilter = region,
                    targetCount = unselectedCount,
                    excludeLowercase = selectedLower
                )
            )
            val updated = live.map { slot ->
                if (slot.isSelected) {
                    slot
                } else {
                    val replacement = freshPool.removeFirstOrNull()
                    if (replacement != null) {
                        slot.copy(
                            name = replacement,
                            imageUrl = _artistAvatarUrls.value[replacement],
                            isSelected = false
                        )
                    } else {
                        slot
                    }
                }
            }.toMutableList()
            while (updated.size < targetTotal && freshPool.isNotEmpty()) {
                val nextName = freshPool.removeFirst()
                updated += OnboardingArtistSlot(
                    slotId = nextOnboardingSlotId++,
                    name = nextName,
                    imageUrl = _artistAvatarUrls.value[nextName],
                    isSelected = false
                )
            }
            updated
        }
    }

    /**
     * Dedicated full-screen artist picker interaction:
     * - Immediately selects/deselects & auto-persists so Home feed pre-warms in the background.
     * - Fetches related artists and slowly morphs up to 3 unselected 2D grid neighbors
     *   (left, right, directly above, directly below) one-by-one.
     * - Buffers overflow related artists and appends strictly in COMPLETE ROWS (+columns)
     *   so the grid never displays orphan gaps at the bottom.
     */
    fun toggleOnboardingArtist(slotId: Int, columns: Int = activeOnboardingColumns) {
        val safeCols = columns.coerceIn(3, 6)
        activeOnboardingColumns = safeCols

        val snapshot = _onboardingArtistSlots.value
        val tappedIdx = snapshot.indexOfFirst { it.slotId == slotId }
        if (tappedIdx < 0) return

        val tappedSlot = snapshot[tappedIdx]
        val nowSelected = !tappedSlot.isSelected
        val updatedSlots = snapshot.toMutableList().apply {
            this[tappedIdx] = tappedSlot.copy(isSelected = nowSelected)
        }
        _onboardingArtistSlots.value = updatedSlots

        val selectedNames = updatedSlots.filter { it.isSelected }.map { it.name }
        viewModelScope.launch {
            playbackPreferences.setSelectedOnboardingArtists(selectedNames)
        }

        if (!nowSelected) return

        onboardingMorphJobs[slotId]?.cancel()
        onboardingMorphJobs[slotId] = viewModelScope.launch {
            val related = runCatching {
                apiRepository.fetchRelatedArtistsForOnboarding(tappedSlot.name)
            }.getOrDefault(emptyList())
            if (related.isEmpty()) return@launch

            val freshAvatars = related.mapNotNull { item ->
                item.artworkUrl?.takeIf { it.isNotBlank() }?.let { item.name to it }
            }
            if (freshAvatars.isNotEmpty()) {
                _artistAvatarUrls.update { it + freshAvatars.toMap() }
                _settledArtistAvatars.update { it + freshAvatars.map { pair -> pair.first.trim() } }
            }

            // Compute true 2D visual neighbors around tappedIdx for the active column grid
            val tappedRow = tappedIdx / safeCols
            val tappedCol = tappedIdx % safeCols
            val neighborIndices = buildList {
                if (tappedCol > 0) add(tappedIdx - 1) // left
                if (tappedCol + 1 < safeCols) add(tappedIdx + 1) // right
                if (tappedRow > 0) add(tappedIdx - safeCols) // above
                add(tappedIdx + safeCols) // below
                if (tappedCol >= 2) add(tappedIdx - 2) // 2 left same row
                if (tappedCol + 2 < safeCols) add(tappedIdx + 2) // 2 right same row
                if (tappedRow > 0 && tappedCol > 0) add(tappedIdx - safeCols - 1)
                if (tappedRow > 0 && tappedCol + 1 < safeCols) add(tappedIdx - safeCols + 1)
                if (tappedCol > 0) add(tappedIdx + safeCols - 1)
                if (tappedCol + 1 < safeCols) add(tappedIdx + safeCols + 1)
            }

            val candidateQueue = ArrayDeque(related)
            var morphedCount = 0

            for (targetIndex in neighborIndices) {
                if (morphedCount >= 3) break
                val currentList = _onboardingArtistSlots.value
                if (targetIndex !in currentList.indices) continue
                val targetSlot = currentList[targetIndex]
                if (targetSlot.isSelected) continue

                val existingLower = currentList.map { it.name.trim().lowercase() }.toSet()
                var nextRelated: SimilarArtistItem? = null
                while (candidateQueue.isNotEmpty()) {
                    val cand = candidateQueue.removeFirst()
                    val norm = cand.name.trim().lowercase()
                    if (norm.isNotBlank() && norm !in existingLower) {
                        nextRelated = cand
                        break
                    }
                }
                val replacement = nextRelated ?: break

                delay(if (morphedCount == 0) 280L else 360L)

                _onboardingArtistSlots.update { live ->
                    if (targetIndex !in live.indices || live[targetIndex].isSelected) {
                        live
                    } else {
                        val liveNames = live.map { it.name.trim().lowercase() }.toSet()
                        if (replacement.name.trim().lowercase() in liveNames) {
                            live
                        } else {
                            live.toMutableList().apply {
                                this[targetIndex] = live[targetIndex].copy(
                                    name = replacement.name,
                                    imageUrl = replacement.artworkUrl ?: _artistAvatarUrls.value[replacement.name],
                                    isSelected = false
                                )
                            }
                        }
                    }
                }
                morphedCount++
            }

            // Buffer remaining related artists and append STRICTLY in full rows (+safeCols)
            val maxSlots = (safeCols * 10).coerceAtMost(48)
            val liveLower = _onboardingArtistSlots.value.map { it.name.trim().lowercase() }.toMutableSet()
            val bufferedLower = pendingOnboardingRowBuffer.map { it.name.trim().lowercase() }.toMutableSet()
            while (candidateQueue.isNotEmpty()) {
                val cand = candidateQueue.removeFirst()
                val norm = cand.name.trim().lowercase()
                if (norm.isNotBlank() && norm !in liveLower && bufferedLower.add(norm)) {
                    pendingOnboardingRowBuffer += cand
                }
            }

            // Flush at most 1 complete row per tap so growth feels smooth and balanced
            val validBuffered = pendingOnboardingRowBuffer.filter {
                it.name.trim().lowercase() !in liveLower
            }
            if (validBuffered.size >= safeCols &&
                _onboardingArtistSlots.value.size + safeCols <= maxSlots
            ) {
                val fullRowBatch = validBuffered.take(safeCols)
                val consumedLower = fullRowBatch.map { it.name.trim().lowercase() }.toSet()
                pendingOnboardingRowBuffer.removeAll { it.name.trim().lowercase() in consumedLower }

                delay(240L)
                _onboardingArtistSlots.update { live ->
                    if (live.size + safeCols > maxSlots) {
                        live
                    } else {
                        val currentLower = live.map { it.name.trim().lowercase() }.toSet()
                        val uniqueRow = fullRowBatch.filter { it.name.trim().lowercase() !in currentLower }
                        if (uniqueRow.size == safeCols) {
                            live + uniqueRow.map { item ->
                                OnboardingArtistSlot(
                                    slotId = nextOnboardingSlotId++,
                                    name = item.name,
                                    imageUrl = item.artworkUrl ?: _artistAvatarUrls.value[item.name],
                                    isSelected = false
                                )
                            }
                        } else {
                            live
                        }
                    }
                }
            }
        }
    }

    fun completeArtistOnboarding() {
        val selectedNames = _onboardingArtistSlots.value
            .filter { it.isSelected }
            .map { it.name }
        _isEditingTasteArtists.value = false
        viewModelScope.launch {
            if (selectedNames.isNotEmpty()) {
                playbackPreferences.setSelectedOnboardingArtists(selectedNames)
            }
            playbackPreferences.setHasCompletedArtistOnboarding(true)
            if (!currentUserId.isNullOrBlank()) {
                localSyncService.scheduleSyncAfterLocalChange()
            }
            loadHomeFeed(
                tracks = allTracks.value,
                onboardingArtists = selectedNames.ifEmpty { appSettings.value.selectedOnboardingArtists },
                forceLoading = false
            )
        }
    }

    fun reopenArtistOnboarding() {
        val savedLower = appSettings.value.selectedOnboardingArtists
            .map { it.trim().lowercase() }
            .toSet()
        _onboardingArtistSlots.update { live ->
            live.map { slot ->
                slot.copy(isSelected = slot.name.trim().lowercase() in savedLower)
            }
        }
        _isEditingTasteArtists.value = true
    }

    fun closeArtistOnboardingEditor() {
        _isEditingTasteArtists.value = false
    }

    fun refreshHomeFeed(fromPullGesture: Boolean = false) {
        homeFeedJob?.cancel()
        loadMoreFeedJob?.cancel()
        chapterPrefetchJob?.cancel()
        shelfExtensionJobs.values.forEach { it.cancel() }
        shelfExtensionJobs.clear()
        _extendingShelfIds.value = emptySet()

        if (!connectivityObserver.isCurrentlyOnline()) {
            _isRefreshingHomeFeed.value = false
            if (_homeDiscoveryShelves.value.isEmpty()) {
                _homeDiscoveryState.value = UiLoadState.Idle
            }
            _isLoadingMoreFeed.value = false
            if (fromPullGesture) {
                showOfflineNotice("refresh your feed")
            }
            return
        }
        prefetchedChapters.clear()
        nextChapterPageToPrefetch = 1
        loadedDiscoveryChapterCount = 0
        _isLoadingMoreFeed.value = false
        _canLoadMoreFeed.value = true
        if (fromPullGesture) {
            _isRefreshingHomeFeed.value = true
        }
        homeFeedJob = viewModelScope.launch {
            try {
                loadHomeFeed(
                    tracks = allTracks.value,
                    onboardingArtists = appSettings.value.selectedOnboardingArtists,
                    forceLoading = _homeDiscoveryShelves.value.isEmpty(),
                    fromPullGesture = fromPullGesture
                )
            } finally {
                _isRefreshingHomeFeed.value = false
            }
        }
    }

    private suspend fun loadHomeFeed(
        tracks: List<TrackEntity>,
        onboardingArtists: List<String> = appSettings.value.selectedOnboardingArtists,
        forceLoading: Boolean = false,
        fromPullGesture: Boolean = false
    ) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            if (_homeDiscoveryShelves.value.isEmpty()) {
                _homeDiscoveryState.value = UiLoadState.Idle
            }
            return
        }
        val backendUrl = effectiveRecommendationApiBaseUrl()
        val effectiveTaste = if (onboardingArtists.isNotEmpty() && userTasteProfile.value.topArtists.isEmpty()) {
            UserTasteProfile.build(
                tracks = tracks,
                events = emptyList(),
                recentSearches = appSettings.value.recentSearches,
                onboardingArtists = onboardingArtists
            )
        } else {
            userTasteProfile.value
        }
        val deviceCountry = OnboardingArtistCatalog.resolveDeviceCountryCode(appContext)
        if ((forceLoading || _homeDiscoveryState.value !is UiLoadState.Success) &&
            _homeDiscoveryShelves.value.isEmpty()
        ) {
            _homeDiscoveryState.value = UiLoadState.Loading
        }

        chapterPrefetchJob?.cancel()
        prefetchedChapters.clear()
        nextChapterPageToPrefetch = 1
        loadedDiscoveryChapterCount = 0
        _canLoadMoreFeed.value = true

        try {
            var latestShelves: List<HomeDiscoveryShelf> = _homeDiscoveryShelves.value
            var latestMixes: List<OnlineMixItem> = _onlineMixes.value
            var receivedFreshUpdate = false

            recommendationRepository.streamRichHomeFeed(
                tracks = tracks,
                tasteProfile = effectiveTaste,
                backendBaseUrl = backendUrl,
                countryCode = deviceCountry,
                slowNetworkMode = false
            ).collect { update ->
                if (update.shelves.isNotEmpty()) {
                    if (!receivedFreshUpdate) {
                        // Stale-while-revalidate: only replace old endless chapters once fresh shelves arrive
                        _endlessDiscoveryShelves.value = emptyList()
                        receivedFreshUpdate = true
                        if (fromPullGesture) {
                            _isRefreshingHomeFeed.value = false
                        }
                    }
                    latestShelves = update.shelves
                    _homeDiscoveryShelves.value = update.shelves
                    prefetchShelvesArtwork(update.shelves)
                }
                if (update.onlineMixes.isNotEmpty()) {
                    latestMixes = update.onlineMixes
                    _onlineMixes.value = update.onlineMixes
                    prefetchArtworkUrls(
                        appContext,
                        update.onlineMixes.flatMap { it.coverUrls }.take(24),
                        ArtworkTier.MOSAIC_TILE
                    )
                }
                if (update.shelves.isNotEmpty() || update.onlineMixes.isNotEmpty() || _homeDiscoveryShelves.value.isNotEmpty()) {
                    _homeDiscoveryState.value = UiLoadState.Success(update.legacyBundle)
                }

                if (update.isComplete) {
                    if (latestShelves.isNotEmpty() || latestMixes.isNotEmpty()) {
                        viewModelScope.launch {
                            homeSnapshotCache.save(latestShelves, latestMixes)
                        }
                    }
                    if (!receivedFreshUpdate && fromPullGesture) {
                        showSnackbar("Couldn't load fresh picks right now")
                    }
                    ensureChapterBufferWarmed()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (_homeDiscoveryShelves.value.isEmpty()) {
                _homeDiscoveryState.value = if (!connectivityObserver.isCurrentlyOnline()) {
                    UiLoadState.Idle
                } else {
                    UiLoadState.Error(e.message ?: "Could not refresh your feed")
                }
            } else if (fromPullGesture) {
                showSnackbar("Connection is slow — showing cached feed")
            }
        }
    }

    /**
     * Double-buffered vertical endless scroll (depth = 2):
     * Silently pre-fetches the next 1–2 discovery chapters in the background AND pre-warms
     * their Coil cover artwork so scrolling down pops ready chapters in 0ms!
     */
    private fun ensureChapterBufferWarmed() {
        if (!connectivityObserver.isCurrentlyOnline()) return
        if (prefetchedChapters.size >= CHAPTER_PREFETCH_BUFFER_DEPTH) return
        if (nextChapterPageToPrefetch > MAX_ENDLESS_FEED_PAGES) return
        if (chapterPrefetchJob?.isActive == true) return

        val pageToFetch = nextChapterPageToPrefetch
        val exclusions = collectAllFeedExclusions()
        val tracks = allTracks.value
        val taste = userTasteProfile.value
        val deviceCountry = OnboardingArtistCatalog.resolveDeviceCountryCode(appContext)

        chapterPrefetchJob = viewModelScope.launch {
            val result = runCatching {
                recommendationRepository.fetchDiscoveryChapter(
                    pageIndex = pageToFetch,
                    tracks = tracks,
                    tasteProfile = taste,
                    countryCode = deviceCountry,
                    excludeTrackKeys = exclusions.trackKeys,
                    excludeAlbumIds = exclusions.albumIds,
                    excludePlaylistIds = exclusions.playlistIds,
                    excludeArtistNames = exclusions.artistNames
                )
            }
            result.onSuccess { newShelves ->
                nextChapterPageToPrefetch = pageToFetch + 1
                if (newShelves.isNotEmpty()) {
                    prefetchedChapters.addLast(newShelves)
                    prefetchShelvesArtwork(newShelves)
                }
                if (prefetchedChapters.size < CHAPTER_PREFETCH_BUFFER_DEPTH &&
                    nextChapterPageToPrefetch <= MAX_ENDLESS_FEED_PAGES
                ) {
                    chapterPrefetchJob = null
                    ensureChapterBufferWarmed()
                }
            }
        }
    }

    fun loadNextHomeFeedPage() {
        if (!connectivityObserver.isCurrentlyOnline()) return
        if (!_canLoadMoreFeed.value) return
        if (_homeDiscoveryState.value !is UiLoadState.Success) return
        if (loadedDiscoveryChapterCount >= MAX_ENDLESS_FEED_PAGES) {
            _canLoadMoreFeed.value = false
            return
        }

        // Fast 0ms path: pop a pre-fetched chapter directly from the double buffer!
        if (prefetchedChapters.isNotEmpty()) {
            val readyShelves = prefetchedChapters.removeFirst()
            loadedDiscoveryChapterCount++
            if (readyShelves.isNotEmpty()) {
                _endlessDiscoveryShelves.update { it + readyShelves }
            }
            if (loadedDiscoveryChapterCount >= MAX_ENDLESS_FEED_PAGES) {
                _canLoadMoreFeed.value = false
            } else {
                ensureChapterBufferWarmed()
            }
            return
        }

        // Fallback when user scrolls faster than network: await in-flight prefetch or fetch directly
        if (_isLoadingMoreFeed.value) return
        loadMoreFeedJob?.cancel()
        loadMoreFeedJob = viewModelScope.launch {
            _isLoadingMoreFeed.value = true
            try {
                // If background prefetch is already running, let it finish instead of duplicating requests
                chapterPrefetchJob?.join()
                if (prefetchedChapters.isNotEmpty()) {
                    val readyShelves = prefetchedChapters.removeFirst()
                    loadedDiscoveryChapterCount++
                    if (readyShelves.isNotEmpty()) {
                        _endlessDiscoveryShelves.update { it + readyShelves }
                    }
                } else {
                    val nextChapterIndex = maxOf(loadedDiscoveryChapterCount + 1, nextChapterPageToPrefetch)
                    if (nextChapterIndex <= MAX_ENDLESS_FEED_PAGES) {
                        val exclusions = collectAllFeedExclusions()
                        val deviceCountry = OnboardingArtistCatalog.resolveDeviceCountryCode(appContext)
                        val newShelves = runCatching {
                            recommendationRepository.fetchDiscoveryChapter(
                                pageIndex = nextChapterIndex,
                                tracks = allTracks.value,
                                tasteProfile = userTasteProfile.value,
                                countryCode = deviceCountry,
                                excludeTrackKeys = exclusions.trackKeys,
                                excludeAlbumIds = exclusions.albumIds,
                                excludePlaylistIds = exclusions.playlistIds,
                                excludeArtistNames = exclusions.artistNames
                            )
                        }.getOrDefault(emptyList())
                        loadedDiscoveryChapterCount = nextChapterIndex
                        nextChapterPageToPrefetch = nextChapterIndex + 1
                        if (newShelves.isNotEmpty()) {
                            prefetchShelvesArtwork(newShelves)
                            _endlessDiscoveryShelves.update { it + newShelves }
                        }
                    }
                }
                if (loadedDiscoveryChapterCount >= MAX_ENDLESS_FEED_PAGES) {
                    _canLoadMoreFeed.value = false
                } else {
                    ensureChapterBufferWarmed()
                }
            } finally {
                _isLoadingMoreFeed.value = false
            }
        }
    }

    /**
     * Seamless horizontal shelf extension:
     * When the user swipes near the end of Quick Picks, Album Rail, Artist Rail, or Curated Playlists,
     * appends fresh items from the warm Session Pool in 0ms (or via a single 1-hop refill) and pre-warms covers.
     */
    fun extendHorizontalShelf(shelfId: String) {
        if (!connectivityObserver.isCurrentlyOnline()) return
        if (shelfId in _extendingShelfIds.value) return

        val primaryMatch = _homeDiscoveryShelves.value.firstOrNull { it.id == shelfId }
        val endlessMatch = _endlessDiscoveryShelves.value.firstOrNull { it.id == shelfId }
        val targetShelf = primaryMatch ?: endlessMatch ?: return
        val inPrimary = primaryMatch != null

        val canExtendNow = when (targetShelf) {
            is HomeDiscoveryShelf.QuickPicks -> targetShelf.canExtend && targetShelf.tracks.size < MAX_QUICK_PICKS_TRACKS
            is HomeDiscoveryShelf.AlbumRail -> targetShelf.canExtend && targetShelf.albums.size < MAX_RAIL_ITEMS
            is HomeDiscoveryShelf.ArtistRail -> targetShelf.canExtend && targetShelf.artists.size < MAX_RAIL_ITEMS
            is HomeDiscoveryShelf.CuratedPlaylists -> targetShelf.canExtend && targetShelf.playlists.size < MAX_PLAYLIST_RAIL_ITEMS
            else -> false
        }
        if (!canExtendNow) return

        _extendingShelfIds.update { it + shelfId }
        shelfExtensionJobs[shelfId]?.cancel()
        shelfExtensionJobs[shelfId] = viewModelScope.launch {
            try {
                val deviceCountry = OnboardingArtistCatalog.resolveDeviceCountryCode(appContext)
                val exclusions = collectAllFeedExclusions()
                val updatedShelf: HomeDiscoveryShelf = when (targetShelf) {
                    is HomeDiscoveryShelf.QuickPicks -> {
                        val extra = recommendationRepository.extendQuickPicksTracks(
                            tracks = allTracks.value,
                            tasteProfile = userTasteProfile.value,
                            countryCode = deviceCountry,
                            excludeTrackKeys = exclusions.trackKeys,
                            desiredCount = 9
                        )
                        if (extra.isNotEmpty()) {
                            prefetchArtworkUrls(appContext, extra.map { it.coverUrl }, ArtworkTier.THUMBNAIL)
                        }
                        val merged = (targetShelf.tracks + extra).take(MAX_QUICK_PICKS_TRACKS)
                        targetShelf.copy(
                            tracks = merged,
                            canExtend = extra.size >= 3 && merged.size < MAX_QUICK_PICKS_TRACKS
                        )
                    }
                    is HomeDiscoveryShelf.AlbumRail -> {
                        val extra = recommendationRepository.extendAlbumRail(
                            countryCode = deviceCountry,
                            excludeAlbumIds = exclusions.albumIds,
                            desiredCount = 8
                        )
                        if (extra.isNotEmpty()) {
                            prefetchArtworkUrls(appContext, extra.map { it.artworkUrl }, ArtworkTier.PORTRAIT)
                        }
                        val merged = (targetShelf.albums + extra).distinctBy { it.id }.take(MAX_RAIL_ITEMS)
                        targetShelf.copy(
                            albums = merged,
                            canExtend = extra.isNotEmpty() && merged.size < MAX_RAIL_ITEMS
                        )
                    }
                    is HomeDiscoveryShelf.ArtistRail -> {
                        val extra = recommendationRepository.extendArtistRail(
                            countryCode = deviceCountry,
                            excludeArtistNamesLower = exclusions.artistNames,
                            desiredCount = 8
                        )
                        if (extra.isNotEmpty()) {
                            prefetchArtworkUrls(appContext, extra.map { it.imageUrl }, ArtworkTier.PORTRAIT)
                        }
                        val merged = (targetShelf.artists + extra)
                            .distinctBy { it.name.trim().lowercase() }
                            .take(MAX_RAIL_ITEMS)
                        targetShelf.copy(
                            artists = merged,
                            canExtend = extra.isNotEmpty() && merged.size < MAX_RAIL_ITEMS
                        )
                    }
                    is HomeDiscoveryShelf.CuratedPlaylists -> {
                        val extra = recommendationRepository.extendPlaylistRail(
                            countryCode = deviceCountry,
                            excludePlaylistIds = exclusions.playlistIds,
                            desiredCount = 8
                        )
                        if (extra.isNotEmpty()) {
                            prefetchArtworkUrls(appContext, extra.map { it.artworkUrl }, ArtworkTier.PORTRAIT)
                        }
                        val merged = (targetShelf.playlists + extra)
                            .distinctBy { it.id }
                            .take(MAX_PLAYLIST_RAIL_ITEMS)
                        targetShelf.copy(
                            playlists = merged,
                            canExtend = extra.isNotEmpty() && merged.size < MAX_PLAYLIST_RAIL_ITEMS
                        )
                    }
                    else -> targetShelf
                }

                if (inPrimary) {
                    _homeDiscoveryShelves.update { list ->
                        list.map { if (it.id == shelfId) updatedShelf else it }
                    }
                } else {
                    _endlessDiscoveryShelves.update { list ->
                        list.map { if (it.id == shelfId) updatedShelf else it }
                    }
                }
            } finally {
                _extendingShelfIds.update { it - shelfId }
                shelfExtensionJobs.remove(shelfId)
            }
        }
    }

    private data class FeedExclusions(
        val trackKeys: Set<String>,
        val albumIds: Set<String>,
        val playlistIds: Set<String>,
        val artistNames: Set<String>
    )

    private fun collectAllFeedExclusions(): FeedExclusions {
        val seenTrackKeys = mutableSetOf<String>()
        val seenAlbumIds = mutableSetOf<String>()
        val seenPlaylistIds = mutableSetOf<String>()
        val seenArtistNames = mutableSetOf<String>()

        fun collectShelf(shelf: HomeDiscoveryShelf) {
            when (shelf) {
                is HomeDiscoveryShelf.HeroSpotlight -> {
                    shelf.track?.let {
                        seenTrackKeys += "${it.title.trim().lowercase()}|${it.artists.trim().lowercase()}"
                    }
                    shelf.album?.let { seenAlbumIds += it.id }
                }
                is HomeDiscoveryShelf.QuickPicks -> shelf.tracks.forEach {
                    seenTrackKeys += "${it.title.trim().lowercase()}|${it.artists.trim().lowercase()}"
                }
                is HomeDiscoveryShelf.AlbumRail -> shelf.albums.forEach { seenAlbumIds += it.id }
                is HomeDiscoveryShelf.CuratedPlaylists -> shelf.playlists.forEach { seenPlaylistIds += it.id }
                is HomeDiscoveryShelf.ArtistRail -> shelf.artists.forEach {
                    seenArtistNames += it.name.trim().lowercase()
                }
                is HomeDiscoveryShelf.TrackDeck -> shelf.tracks.forEach {
                    seenTrackKeys += "${it.title.trim().lowercase()}|${it.artists.trim().lowercase()}"
                }
            }
        }

        _homeDiscoveryShelves.value.forEach(::collectShelf)
        _endlessDiscoveryShelves.value.forEach(::collectShelf)
        prefetchedChapters.forEach { chapter -> chapter.forEach(::collectShelf) }

        return FeedExclusions(
            trackKeys = seenTrackKeys,
            albumIds = seenAlbumIds,
            playlistIds = seenPlaylistIds,
            artistNames = seenArtistNames
        )
    }

    private fun prefetchShelvesArtwork(shelves: List<HomeDiscoveryShelf>) {
        val thumbUrls = mutableListOf<String>()
        val portraitUrls = mutableListOf<String>()
        shelves.forEach { shelf ->
            when (shelf) {
                is HomeDiscoveryShelf.QuickPicks -> thumbUrls += shelf.tracks.take(16).mapNotNull { it.coverUrl }
                is HomeDiscoveryShelf.TrackDeck -> thumbUrls += shelf.tracks.take(10).mapNotNull { it.coverUrl }
                is HomeDiscoveryShelf.HeroSpotlight -> shelf.artworkUrl?.let { portraitUrls += it }
                is HomeDiscoveryShelf.AlbumRail -> portraitUrls += shelf.albums.take(12).mapNotNull { it.artworkUrl }
                is HomeDiscoveryShelf.ArtistRail -> portraitUrls += shelf.artists.take(12).mapNotNull { it.imageUrl }
                is HomeDiscoveryShelf.CuratedPlaylists -> portraitUrls += shelf.playlists.take(12).mapNotNull { it.artworkUrl }
            }
        }
        val budget = container.memoryBudget
        if (thumbUrls.isNotEmpty()) {
            prefetchArtworkUrls(
                appContext,
                thumbUrls.take(budget.homeShelfThumbPrefetchLimit),
                ArtworkTier.THUMBNAIL
            )
        }
        if (portraitUrls.isNotEmpty()) {
            prefetchArtworkUrls(
                appContext,
                portraitUrls.take(budget.homeShelfPortraitPrefetchLimit),
                ArtworkTier.PORTRAIT
            )
        }
    }

    fun smartShufflePlaylist(playlistId: Long, tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        playbackController.setPlaybackSourceContext("smart_shuffle")
        playbackController.playSmartShuffled(tracks = tracks, playlistId = playlistId)
        recordTrackPlay()
        val summary = com.example.playback.SmartShuffler.analyze(tracks)
        val msg = when {
            summary.unplayedCount > 0 ->
                "Smart Shuffle • Prioritizing ${summary.unplayedCount} unplayed ${if (summary.unplayedCount == 1) "song" else "songs"}"
            else ->
                "Smart Shuffle • Prioritizing least-played tracks for variety"
        }
        showSnackbar(msg)
    }

    fun resetTasteHistory() {
        viewModelScope.launch {
            musicRepository.clearListeningHistory()
            recommendationRepository.clear()
            homeSnapshotCache.clear()
            _homeDiscoveryShelves.value = emptyList()
            _onlineMixes.value = emptyList()
            homeFeedKey = ""
            refreshHomeFeed()
            if (!currentUserId.isNullOrBlank()) {
                localSyncService.scheduleSyncAfterLocalChange()
            }
            showSnackbar("Listening history & taste profile reset")
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
        _snackbarHasInternetAction.value = false
    }

    fun showSnackbar(message: String) {
        _snackbarHasInternetAction.value = false
        _snackbarMessage.value = message
    }

    fun showOfflineNotice(actionPhrase: String) {
        _snackbarHasInternetAction.value = true
        _snackbarMessage.value = "You're offline — turn on internet to $actionPhrase"
    }

    // --- App & Playback Settings ---

    private fun syncThemeToCloudNow() {
        val uid = currentUserId?.takeIf { it.isNotBlank() } ?: return
        themeCloudSyncJob?.cancel()
        themeCloudSyncJob = viewModelScope.launch {
            val latest = playbackPreferences.settingsFlow.first()
            val encodedThemes = com.example.data.local.PlaybackPreferences.encodeCustomThemes(latest.customThemes)
            if (connectivityObserver.isCurrentlyOnline()) {
                val res = cloudSyncRepository.syncThemePreferencesDirect(
                    userId = uid,
                    displayName = currentUserDisplayName,
                    themeMode = latest.themeMode.value,
                    activeCustomThemeId = latest.activeCustomThemeId,
                    customThemesJson = encodedThemes
                )
                if (res.isFailure) {
                    localSyncService.scheduleSyncAfterLocalChange()
                }
            } else {
                localSyncService.scheduleSyncAfterLocalChange()
            }
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            playbackPreferences.setThemeMode(mode)
            syncThemeToCloudNow()
        }
    }

    fun selectCustomTheme(themeId: String?) {
        viewModelScope.launch {
            playbackPreferences.selectCustomTheme(themeId)
            syncThemeToCloudNow()
        }
    }

    fun saveCustomTheme(preset: CustomThemePreset) {
        viewModelScope.launch {
            playbackPreferences.saveCustomTheme(preset, applyImmediately = true)
            if (!currentUserId.isNullOrBlank()) {
                syncThemeToCloudNow()
            } else {
                evaluateMilestonePrompt(
                    milestone = SignInMilestone.CUSTOM_THEME_SAVED,
                    headline = "Save your \"${preset.name}\" theme",
                    body = "Keep your custom colors and look backed up with Google so every new phone feels like yours instantly.",
                    visuals = emptyList(),
                    accentArgb = preset.accentArgb,
                    delayMs = 900L
                )
            }
            showSnackbar("Applied theme \"${preset.name}\"")
        }
    }

    fun evaluateMilestonePrompt(
        milestone: SignInMilestone,
        headline: String,
        body: String,
        visuals: List<PromptVisualItem>,
        accentArgb: Long? = null,
        delayMs: Long = 850L
    ) {
        if (!currentUserId.isNullOrBlank()) return
        if (!connectivityObserver.isCurrentlyOnline()) return
        if (_activeSignInPrompt.value != null) return
        val settings = appSettings.value
        if (milestone.name in settings.seenSignInMilestones) return
        val now = System.currentTimeMillis()
        if (settings.lastSignInSheetPromptAtMs > 0L &&
            (now - settings.lastSignInSheetPromptAtMs) < SIGN_IN_SHEET_COOLDOWN_MS
        ) {
            return
        }
        signInPromptJob?.cancel()
        signInPromptJob = viewModelScope.launch {
            delay(delayMs)
            if (!currentUserId.isNullOrBlank()) return@launch
            if (!connectivityObserver.isCurrentlyOnline()) return@launch
            if (_activeSignInPrompt.value != null) return@launch
            val fresh = appSettings.value
            if (milestone.name in fresh.seenSignInMilestones) return@launch
            val checkNow = System.currentTimeMillis()
            if (fresh.lastSignInSheetPromptAtMs > 0L &&
                (checkNow - fresh.lastSignInSheetPromptAtMs) < SIGN_IN_SHEET_COOLDOWN_MS
            ) {
                return@launch
            }
            _activeSignInPrompt.value = SignInMilestonePrompt(
                milestone = milestone,
                badgeText = "On this phone only",
                headline = headline,
                body = body,
                visuals = visuals,
                accentArgb = accentArgb
            )
        }
    }

    fun dismissSignInPrompt() {
        val active = _activeSignInPrompt.value ?: return
        _activeSignInPrompt.value = null
        viewModelScope.launch {
            playbackPreferences.markSignInMilestoneSeen(
                milestoneKey = active.milestone.name,
                recordSheetTimestamp = true
            )
        }
    }

    fun onMilestoneSignInSuccess() {
        val active = _activeSignInPrompt.value
        _activeSignInPrompt.value = null
        viewModelScope.launch {
            if (active != null) {
                playbackPreferences.markSignInMilestoneSeen(
                    milestoneKey = active.milestone.name,
                    recordSheetTimestamp = true
                )
            }
        }
        showSnackbar("Backed up! Syncing your library now.")
    }

    fun onOnboardingSignInDismissed() {
        viewModelScope.launch {
            playbackPreferences.markSignInMilestoneSeen(
                milestoneKey = SignInMilestone.ONBOARDING_TASTE.name,
                recordSheetTimestamp = false
            )
        }
    }

    fun dismissLibraryProtectionCard() {
        viewModelScope.launch {
            playbackPreferences.dismissLibraryProtectionCard()
        }
    }

    fun onInlineSignInSuccess() {
        showSnackbar("Signed in! Protecting and syncing your music.")
    }

    fun deleteCustomTheme(themeId: String) {
        viewModelScope.launch {
            playbackPreferences.deleteCustomTheme(themeId)
            syncThemeToCloudNow()
            showSnackbar("Custom theme deleted")
        }
    }

    fun setInsightsTimeframe(timeframe: InsightsTimeframe) {
        _insightsTimeframe.value = timeframe
    }

    fun openWrapped(
        period: com.example.data.discovery.WrappedPeriod,
        initialMode: com.example.ui.screens.WrappedDisplayMode = com.example.ui.screens.WrappedDisplayMode.STORY
    ) {
        if (playbackState.value.isPlaying) {
            playbackController.togglePlayPause()
        }
        _activeWrappedInitialMode.value = initialMode
        _activeWrappedPeriod.value = period
    }

    fun selectWrappedPeriod(period: com.example.data.discovery.WrappedPeriod) {
        _activeWrappedPeriod.value = period
    }

    fun closeWrapped() {
        _activeWrappedPeriod.value = null
    }

    fun dismissWrappedHomeBanner(bannerKey: String) {
        viewModelScope.launch {
            playbackPreferences.setDismissedWrappedBannerKey(bannerKey)
        }
    }

    fun saveWrappedTopSongsPlaylist(report: com.example.data.discovery.WrappedReport) {
        viewModelScope.launch {
            val localTracks = allTracks.value
            val matchedIds = report.topSongs.take(25).mapNotNull { song ->
                song.trackEntity?.id?.takeIf { it > 0L }
                    ?: localTracks.firstOrNull { local ->
                        (!song.spotifyTrackId.isNullOrBlank() && local.spotifyTrackId == song.spotifyTrackId) ||
                            (normalizeTrackKey(local.title) == normalizeTrackKey(song.title) &&
                                normalizeTrackKey(local.artist) == normalizeTrackKey(song.artist))
                    }?.id
            }.distinct()
            if (matchedIds.isEmpty()) {
                showSnackbar("Import or download your top songs to save this Wrapped playlist")
                return@launch
            }
            val description = "Your top songs from ${report.title} • ${report.archetype.title}"
            val (_, totalCount) = musicRepository.saveWrappedTopSongsPlaylist(
                playlistName = report.period.playlistTitle,
                description = description,
                trackIds = matchedIds
            )
            if (!currentUserId.isNullOrBlank()) {
                localSyncService.scheduleSyncAfterLocalChange()
            }
            showSnackbar("Saved \"${report.period.playlistTitle}\" ($totalCount song${if (totalCount == 1) "" else "s"})")
        }
    }

    suspend fun resolveWrappedPreviewUrl(song: com.example.data.discovery.WrappedSongStat): String? {
        song.trackEntity?.audioUri?.takeIf { it.isNotBlank() }?.let { return it }
        val localMatch = allTracks.value.firstOrNull { local ->
            (!song.spotifyTrackId.isNullOrBlank() && local.spotifyTrackId == song.spotifyTrackId) ||
                (normalizeTrackKey(local.title) == normalizeTrackKey(song.title) &&
                    normalizeTrackKey(local.artist) == normalizeTrackKey(song.artist))
        }
        if (localMatch != null && localMatch.audioUri.isNotBlank()) {
            return localMatch.audioUri
        }
        if (!connectivityObserver.isCurrentlyOnline()) return null
        val matched = runCatching {
            apiRepository.findBestTrackMatch(song.title, song.artist)
        }.getOrNull() ?: return null
        if (matched.trackUrl.isBlank()) return null
        return apiRepository.buildAudioEndpointUrl(
            trackUrl = matched.trackUrl,
            format = selectedStreamFormat(),
            fetchLyrics = false,
            enrichAlbumData = false
        )
    }

    fun setRememberBluetoothVolume(enabled: Boolean) {
        viewModelScope.launch {
            playbackPreferences.setRememberBluetoothVolume(enabled)
            if (!currentUserId.isNullOrBlank()) {
                localSyncService.scheduleSyncAfterLocalChange()
            }
        }
    }

    fun setPauseOnHeadsetDisconnect(enabled: Boolean) {
        viewModelScope.launch {
            playbackPreferences.setPauseOnHeadsetDisconnect(enabled)
            if (!currentUserId.isNullOrBlank()) {
                localSyncService.scheduleSyncAfterLocalChange()
            }
        }
    }

    fun setAudioVolumePercent(percent: Int) {
        audioOutputController.setVolumePercent(percent)
    }

    fun toggleAudioMute() {
        audioOutputController.toggleMute()
    }

    fun onBluetoothPermissionResult() {
        audioOutputController.onPermissionResult()
    }

    fun playInsightSongByTitleAndArtist(title: String, artist: String) {
        val local = allTracks.value.firstOrNull {
            normalizeTrackKey(it.title) == normalizeTrackKey(title) &&
                normalizeTrackKey(it.artist) == normalizeTrackKey(artist)
        }
        if (local != null) {
            playbackController.setPlaybackSourceContext("insights")
            playbackController.playTracks(listOf(local), 0, shuffle = false)
            recordTrackPlay()
            return
        }
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("play \"$title\"")
            return
        }
        viewModelScope.launch {
            val matched = runCatching { apiRepository.findBestTrackMatch(title, artist) }.getOrNull()
            if (matched != null) {
                streamOnlineTrack(matched)
            } else {
                showSnackbar("Could not find stream for \"$title\"")
            }
        }
    }

    private fun resumeSavedOnlineSession(session: SavedPlaybackSession) {
        viewModelScope.launch {
            val snap = session.currentTrack
            val localMatch = allTracks.value.firstOrNull { local ->
                (!snap.spotifyTrackId.isNullOrBlank() && local.spotifyTrackId == snap.spotifyTrackId) ||
                    (normalizeTrackKey(local.title) == normalizeTrackKey(snap.title) &&
                        normalizeTrackKey(local.artist) == normalizeTrackKey(snap.artist))
            }
            if (localMatch != null) {
                playbackController.setPlaybackSourceContext("library")
                playbackController.playTracks(
                    tracks = listOf(localMatch),
                    startIndex = 0,
                    shuffle = false,
                    startPositionMs = session.positionMs
                )
                return@launch
            }
            if (!connectivityObserver.isCurrentlyOnline()) {
                playbackController.setBufferingForOnlineResume(false)
                showOfflineNotice("resume \"${snap.title}\"")
                return@launch
            }

            // Re-resolve a fresh playable stream URL if needed, falling back to saved endpoint URI
            val resolvedMatch = runCatching {
                apiRepository.findBestTrackMatch(snap.title, snap.artist)
            }.getOrNull()

            val targetEntity = if (resolvedMatch != null) {
                val syntheticId = syntheticStreamId(resolvedMatch)
                streamingTracksById[syntheticId] = resolvedMatch
                TrackEntity(
                    id = syntheticId,
                    title = resolvedMatch.title,
                    artist = resolvedMatch.artists,
                    album = resolvedMatch.albumName.ifBlank { snap.album },
                    releaseYear = resolvedMatch.releaseYear.ifBlank { snap.releaseYear },
                    durationMs = resolvedMatch.durationMs.takeIf { it > 0L } ?: snap.durationMs,
                    audioUri = apiRepository.buildAudioEndpointUrl(
                        trackUrl = resolvedMatch.trackUrl,
                        format = selectedStreamFormat(),
                        fetchLyrics = false,
                        enrichAlbumData = false
                    ),
                    coverArtPath = resolvedMatch.coverUrl ?: snap.coverArtPath,
                    sourceType = TrackSourceType.ONLINE_STREAM,
                    spotifyTrackId = resolvedMatch.id
                )
            } else if (snap.audioUri.startsWith("http", ignoreCase = true)) {
                snap.toTrackEntity()
            } else {
                null
            }

            if (targetEntity == null) {
                playbackController.setBufferingForOnlineResume(
                    buffering = false,
                    error = "Could not resume \"${snap.title}\""
                )
                return@launch
            }

            val restoredQueue = session.queueSnapshots.mapIndexed { idx, item ->
                if (idx == session.queueIndex) targetEntity else item.toTrackEntity()
            }.ifEmpty { listOf(targetEntity) }
            val safeIdx = session.queueIndex.coerceIn(0, restoredQueue.lastIndex)

            playbackController.setPlaybackSourceContext("stream")
            playbackController.playTracks(
                tracks = restoredQueue,
                startIndex = safeIdx,
                shuffle = false,
                startPositionMs = session.positionMs
            )
        }
    }

    fun setGaplessPlayback(enabled: Boolean) {
        playbackController.setGaplessPlayback(enabled)
        if (!currentUserId.isNullOrBlank()) {
            localSyncService.scheduleSyncAfterLocalChange()
        }
    }

    fun setCrossfadeSeconds(seconds: Int) {
        playbackController.setCrossfadeSeconds(seconds)
        if (!currentUserId.isNullOrBlank()) {
            localSyncService.scheduleSyncAfterLocalChange()
        }
    }

    fun setFilterLocalRecordings(enabled: Boolean) {
        viewModelScope.launch {
            playbackPreferences.setFilterLocalRecordings(enabled)
            if (enabled) {
                val removed = musicRepository.cleanupLocalRecordings(
                    filterRecordings = true,
                    minDurationSeconds = appSettings.value.minTrackDurationSeconds
                )
                if (removed > 0) {
                    showSnackbar("Filter enabled • Removed $removed recording(s) from library")
                } else {
                    showSnackbar("Voice & call recording filter enabled")
                }
            } else {
                showSnackbar("Recording filter off • Rescan to include all local audio")
            }
        }
    }

    fun setMinTrackDurationSeconds(seconds: Int) {
        viewModelScope.launch {
            playbackPreferences.setMinTrackDurationSeconds(seconds)
            if (seconds > 0) {
                val removed = musicRepository.cleanupLocalRecordings(
                    filterRecordings = appSettings.value.filterLocalRecordings,
                    minDurationSeconds = seconds
                )
                if (removed > 0) {
                    showSnackbar("Minimum ${seconds}s • Removed $removed short clip(s) from library")
                }
            }
        }
    }

    fun setAutoDownloadMode(mode: AutoDownloadMode) {
        viewModelScope.launch {
            playbackPreferences.setAutoDownloadMode(mode)
            val description = when (mode) {
                AutoDownloadMode.ALWAYS -> "Auto-save streamed songs: Always"
                AutoDownloadMode.WIFI_ONLY -> "Auto-save streamed songs: Wi-Fi Only"
                AutoDownloadMode.OFF -> "Auto-save streamed songs: Off"
            }
            showSnackbar(description)
        }
    }

    fun setStreamingQualityMode(mode: StreamingQualityMode) {
        viewModelScope.launch {
            playbackPreferences.setStreamingQualityMode(mode)
            showSnackbar("Audio quality set to ${mode.label} (streaming & saving)")
        }
    }

    fun exportTrackToPublicMusic(track: TrackEntity) {
        viewModelScope.launch {
            val result = PublicMusicExporter.exportTrack(appContext, track)
            result.fold(
                onSuccess = { exportedPath ->
                    showSnackbar("Exported to $exportedPath")
                },
                onFailure = { error ->
                    showSnackbar(error.message ?: "Could not export song to Music folder")
                }
            )
        }
    }

    fun exportDownloadTaskToPublicMusic(task: DownloadTaskEntity) {
        viewModelScope.launch {
            val existingTrack = musicRepository.findTrackByOutputPath(task.outputFilePath)
            val targetTrack = existingTrack ?: task.outputFilePath?.takeIf { it.isNotBlank() }?.let { path ->
                TrackEntity(
                    id = 0L,
                    title = task.title,
                    artist = task.artist,
                    album = task.album,
                    releaseYear = task.releaseYear,
                    audioUri = path
                )
            }
            if (targetTrack == null) {
                showSnackbar("Downloaded file not found")
                return@launch
            }
            exportTrackToPublicMusic(targetTrack)
        }
    }

    fun cleanupLocalRecordingsNow() {
        viewModelScope.launch {
            _isImporting.value = true
            val settings = appSettings.value
            val removed = musicRepository.cleanupLocalRecordings(
                filterRecordings = settings.filterLocalRecordings,
                minDurationSeconds = settings.minTrackDurationSeconds
            )
            _isImporting.value = false
            showSnackbar(
                if (removed > 0) {
                    "Removed $removed recording(s) from library (files kept on phone)"
                } else {
                    "Your library is already clean"
                }
            )
        }
    }

    fun refreshImageCacheSize() {
        viewModelScope.launch {
            val totalBytes = withContext(Dispatchers.IO) { computeImageCacheBytes() }
            _imageCacheSizeLabel.value = if (totalBytes <= 0L) "0 KB" else formatByteSize(totalBytes)
            _memorySnapshot.value = withContext(Dispatchers.IO) { MemoryMonitor.capture(appContext) }
        }
    }

    fun refreshMemorySnapshot() {
        viewModelScope.launch {
            _memorySnapshot.value = withContext(Dispatchers.IO) { MemoryMonitor.capture(appContext) }
        }
    }

    fun trimMemoryCaches() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                (appContext as? AfterLifeApplication)?.trimAllMemoryCaches()
                    ?: run {
                        runCatching { appContext.imageLoader.memoryCache?.clear() }
                        ArtworkSwatchCache.clear()
                        artistImageRepository.clearMemoryCache()
                        apiRepository.clearMemoryCaches()
                        lyricsRepository.clearMemoryCache()
                    }
            }
            clearStreamLyrics()
            attemptedSyncedLyricsKeys.clear()
            val remainingBytes = withContext(Dispatchers.IO) { computeImageCacheBytes() }
            _imageCacheSizeLabel.value = if (remainingBytes <= 0L) "0 KB" else formatByteSize(remainingBytes)
            _memorySnapshot.value = withContext(Dispatchers.IO) { MemoryMonitor.capture(appContext) }
            showSnackbar("Memory caches trimmed")
        }
    }

    fun clearImageCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { appContext.imageLoader.memoryCache?.clear() }
                runCatching { artworkVaultStore.clearDiscoveryCache() }
                ArtworkSwatchCache.clear()
                artistImageRepository.clearMemoryCache()
                StreamCacheManager.clearCache(appContext)
            }
            val remainingBytes = withContext(Dispatchers.IO) { computeImageCacheBytes() }
            _imageCacheSizeLabel.value = if (remainingBytes <= 0L) "0 KB" else formatByteSize(remainingBytes)
            _memorySnapshot.value = withContext(Dispatchers.IO) { MemoryMonitor.capture(appContext) }
            showSnackbar("Discovery & stream cache cleared · Library art preserved")
        }
    }

    private fun computeImageCacheBytes(): Long {
        val diskBytes = runCatching {
            artworkVaultStore.discoveryCacheBytes()
        }.getOrDefault(0L)
        val memBytes = runCatching {
            appContext.imageLoader.memoryCache?.size?.toLong() ?: 0L
        }.getOrDefault(0L)
        val streamBytes = StreamCacheManager.cacheSizeBytes(appContext)
        return (diskBytes + memBytes + streamBytes).coerceAtLeast(0L)
    }

    // --- Cloud Sync Actions (Managed by LocalSyncService + WorkManager) ---

    fun recordTrackPlay() {
        val uid = currentUserId ?: return
        viewModelScope.launch {
            cloudSyncRepository.incrementTotalPlays(uid)
        }
    }

    fun syncLibraryToCloud() {
        if (currentUserId.isNullOrBlank()) return
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("sync with cloud")
            return
        }
        localSyncService.triggerManualSync()
    }

    fun setAutoRestoreCloudOnWifi(enabled: Boolean) {
        viewModelScope.launch {
            playbackPreferences.setAutoRestoreCloudOnWifi(enabled)
        }
    }

    fun removeTrackFromCloud(cloudTrack: CloudSavedTrack) {
        val uid = currentUserId ?: return
        viewModelScope.launch {
            val docId = cloudTrack.id.ifBlank {
                CloudSyncRepository.buildTrackDocId(
                    title = cloudTrack.title,
                    artist = cloudTrack.artist,
                    itunesTrackId = cloudTrack.itunesTrackId
                )
            }
            musicRepository.recordSyncTombstone(com.example.data.local.SyncEntityType.TRACK, docId)
            val result = if (connectivityObserver.isCurrentlyOnline()) {
                cloudSyncRepository.deleteCloudSavedTrack(uid, docId)
            } else {
                Result.failure(IllegalStateException("Offline"))
            }
            if (result.isSuccess) {
                musicRepository.clearSyncTombstone(com.example.data.local.SyncEntityType.TRACK, docId)
                showSnackbar("Removed \"${cloudTrack.title}\" from cloud backup")
            } else {
                localSyncService.scheduleSyncAfterLocalChange()
                showSnackbar("Will remove \"${cloudTrack.title}\" from cloud when back online")
            }
        }
    }

    fun restoreCloudTrack(cloudTrack: CloudSavedTrack) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("restore songs from cloud")
            return
        }
        downloadManager.enqueueRestoreByQuery(
            title = cloudTrack.title,
            artist = cloudTrack.artist,
            album = cloudTrack.album.orEmpty(),
            releaseYear = cloudTrack.releaseYear.orEmpty(),
            trackId = cloudTrack.itunesTrackId ?: cloudTrack.id,
            coverUrl = cloudTrack.coverUrl
        )
        showSnackbar("Downloading \"${cloudTrack.title}\" to your Library")
    }

    fun restoreAllMissingCloudTracks(cloudTracks: List<CloudSavedTrack>) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("restore songs from cloud")
            return
        }
        val localTracks = allTracks.value
        val localKeySet = localTracks
            .map { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
            .toSet()
        val localCatalogIds = localTracks.mapNotNull { it.spotifyTrackId }.toSet()

        val missing = cloudTracks.filter { cloud ->
            val key = "${cloud.title.trim().lowercase()}|${cloud.artist.trim().lowercase()}"
            key !in localKeySet &&
                (cloud.itunesTrackId.isNullOrBlank() || cloud.itunesTrackId !in localCatalogIds)
        }
        if (missing.isEmpty()) {
            showSnackbar("All cloud tracks are already on this device")
            return
        }
        missing.forEach { cloud ->
            downloadManager.enqueueRestoreByQuery(
                title = cloud.title,
                artist = cloud.artist,
                album = cloud.album.orEmpty(),
                releaseYear = cloud.releaseYear.orEmpty(),
                trackId = cloud.itunesTrackId ?: cloud.id,
                coverUrl = cloud.coverUrl
            )
        }
        showSnackbar("Downloading ${missing.size} song${if (missing.size == 1) "" else "s"} to your Library")
    }

    // --- Offline Local Backup & Restore (SAF Zero-Permission) ---

    fun suggestBackupFilename(): String = localBackupManager.suggestBackupFilename()

    fun exportLocalBackup(uri: Uri) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            val result = localBackupManager.exportToUri(uri)
            _isBackupBusy.value = false
            result.onSuccess { summary ->
                val status = "Exported ${summary.tracksCount} tracks, ${summary.playlistsCount} playlists, ${summary.themesCount} themes"
                _lastBackupStatus.value = status
                showSnackbar("Backup saved successfully")
            }.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "Backup export failed"
                _lastBackupStatus.value = msg
                showSnackbar(msg)
            }
        }
    }

    fun importLocalBackup(uri: Uri) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            val result = localBackupManager.importFromUri(uri)
            _isBackupBusy.value = false
            result.onSuccess { summary ->
                _pendingRestoreBackupTracks.value = summary.missingDownloadTracks
                _pendingRestoreBackupPlaylists.value = summary.importedPlaylists
                val missingText = if (summary.missingDownloadTracks.isNotEmpty()) {
                    " • ${summary.missingDownloadTracks.size} ready to re-download"
                } else {
                    ""
                }
                val status = "Restored ${summary.playlistsCount} playlists, ${summary.themesCount} themes, ${summary.eventsCount} plays$missingText"
                _lastBackupStatus.value = status
                showSnackbar("Backup restored successfully")
                if (!currentUserId.isNullOrBlank()) {
                    localSyncService.scheduleSyncAfterLocalChange()
                }
            }.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "Could not read backup file"
                _lastBackupStatus.value = msg
                showSnackbar(msg)
            }
        }
    }

    fun restoreMissingBackupTracks() {
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("re-download songs from backup")
            return
        }
        val localTracks = allTracks.value
        val localKeySet = localTracks
            .map { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
            .toSet()
        val localCatalogIds = localTracks.mapNotNull { it.spotifyTrackId }.toSet()

        val missing = _pendingRestoreBackupTracks.value.filter { rec ->
            val key = "${rec.title.trim().lowercase()}|${rec.artist.trim().lowercase()}"
            key !in localKeySet &&
                (rec.itunesTrackId.isNullOrBlank() || rec.itunesTrackId !in localCatalogIds)
        }
        if (missing.isEmpty()) {
            _pendingRestoreBackupTracks.value = emptyList()
            showSnackbar("All backed-up songs are already on this device")
            return
        }
        missing.forEach { rec ->
            downloadManager.enqueueRestoreByQuery(
                title = rec.title,
                artist = rec.artist,
                album = rec.album,
                releaseYear = rec.releaseYear,
                trackId = rec.itunesTrackId,
                coverUrl = rec.coverUrl
            )
        }
        showSnackbar("Re-downloading ${missing.size} song(s) from backup")
    }

    fun dismissPendingBackupRestore() {
        _pendingRestoreBackupTracks.value = emptyList()
    }

    /**
     * Immediately relinks a newly finished download with any matching Cloud or imported local-backup
     * favorite flag, play/skip/listen stats, lyrics, and playlist memberships so re-downloaded songs
     * seamlessly regain their full history without waiting for the next background sync cycle.
     */
    private suspend fun relinkCompletedTrackWithSavedMetadata(savedTrack: TrackEntity): TrackEntity {
        val trackKey = "${savedTrack.title.trim().lowercase()}|${savedTrack.artist.trim().lowercase()}"
        val catalogId = savedTrack.spotifyTrackId?.takeIf { it.isNotBlank() }

        var isFav = savedTrack.isFavorite
        var playCount = savedTrack.playCount
        var skipCount = savedTrack.skipCount
        var totalListenedMs = savedTrack.totalListenedMs
        var lastPlayedAt = savedTrack.lastPlayedAt
        var lyrics = savedTrack.lyrics

        // 1. Match against Cloud saved tracks
        val cloudTracks = (cloudTracksState.value as? UiLoadState.Success)?.data.orEmpty()
        val cloudMatch = cloudTracks.firstOrNull { ct ->
            (!catalogId.isNullOrBlank() && ct.itunesTrackId == catalogId) ||
                "${ct.title.trim().lowercase()}|${ct.artist.trim().lowercase()}" == trackKey
        }
        if (cloudMatch != null) {
            if (cloudMatch.favorite) isFav = true
            playCount = maxOf(playCount, cloudMatch.playCount.toInt().coerceAtLeast(0))
            skipCount = maxOf(skipCount, cloudMatch.skipCount.toInt().coerceAtLeast(0))
            totalListenedMs = maxOf(totalListenedMs, cloudMatch.totalListenedMs.coerceAtLeast(0L))
            val cLast = cloudMatch.lastPlayedAt
            if (cLast != null && (lastPlayedAt == null || cLast > lastPlayedAt)) {
                lastPlayedAt = cLast
            }
            if (lyrics.isNullOrBlank() && !cloudMatch.lyrics.isNullOrBlank()) {
                lyrics = cloudMatch.lyrics
            }
        }

        // 2. Match against imported Local Backup tracks
        val backupMatch = _pendingRestoreBackupTracks.value.firstOrNull { bt ->
            (!catalogId.isNullOrBlank() && bt.itunesTrackId == catalogId) ||
                "${bt.title.trim().lowercase()}|${bt.artist.trim().lowercase()}" == trackKey
        }
        if (backupMatch != null) {
            if (backupMatch.favorite) isFav = true
            playCount = maxOf(playCount, backupMatch.playCount.coerceAtLeast(0))
            skipCount = maxOf(skipCount, backupMatch.skipCount.coerceAtLeast(0))
            totalListenedMs = maxOf(totalListenedMs, backupMatch.totalListenedMs.coerceAtLeast(0L))
            val bLast = backupMatch.lastPlayedAt
            if (bLast != null && (lastPlayedAt == null || bLast > lastPlayedAt)) {
                lastPlayedAt = bLast
            }
            if (lyrics.isNullOrBlank() && !backupMatch.lyrics.isNullOrBlank()) {
                lyrics = backupMatch.lyrics
            }
            _pendingRestoreBackupTracks.update { pending ->
                pending.filterNot { bt ->
                    (!catalogId.isNullOrBlank() && bt.itunesTrackId == catalogId) ||
                        "${bt.title.trim().lowercase()}|${bt.artist.trim().lowercase()}" == trackKey
                }
            }
        }

        // Apply recovered metadata to Room
        if (isFav && !savedTrack.isFavorite) {
            musicRepository.setFavorite(savedTrack.id, true)
        }
        if (playCount > savedTrack.playCount ||
            skipCount > savedTrack.skipCount ||
            totalListenedMs > savedTrack.totalListenedMs
        ) {
            musicRepository.mergeCloudListeningStats(
                trackId = savedTrack.id,
                playCount = playCount,
                skipCount = skipCount,
                totalListenedMs = totalListenedMs,
                lastPlayedAt = lastPlayedAt
            )
        }
        if (!lyrics.isNullOrBlank() && savedTrack.lyrics.isNullOrBlank()) {
            musicRepository.updateTrackLyricsIfBlank(savedTrack.id, lyrics)
        }

        // 3. Auto-relink into matching Cloud and Local Backup playlists
        val targetPlaylistSpecs = buildList {
            val cloudPlaylists = (cloudPlaylistsState.value as? UiLoadState.Success)?.data.orEmpty()
            cloudPlaylists.forEach { cp ->
                if (cp.trackKeys.any { it.trim().lowercase() == trackKey }) {
                    add(cp.name.trim() to cp.description.orEmpty())
                }
            }
            _pendingRestoreBackupPlaylists.value.forEach { bp ->
                if (bp.trackKeys.any { it.trim().lowercase() == trackKey }) {
                    add(bp.name.trim() to bp.description)
                }
            }
        }.filter { it.first.isNotBlank() }.distinctBy { it.first.lowercase() }

        if (targetPlaylistSpecs.isNotEmpty()) {
            val existingLocalPlaylists = musicRepository.getAllPlaylistsOnce()
            val byNormName = existingLocalPlaylists.associateBy { it.name.trim().lowercase() }
            for ((plName, plDesc) in targetPlaylistSpecs) {
                val targetId = byNormName[plName.lowercase()]?.id
                    ?: musicRepository.createPlaylist(name = plName, description = plDesc)
                musicRepository.addTrackToPlaylist(targetId, savedTrack.id)
            }
        }

        return savedTrack.copy(
            isFavorite = isFav,
            playCount = playCount,
            skipCount = skipCount,
            totalListenedMs = totalListenedMs,
            lastPlayedAt = lastPlayedAt,
            lyrics = lyrics
        )
    }

    // --- Library & Filter Actions (Local SQLite First) ---

    fun setLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
        if (filter != LibraryFilter.PLAYLISTS) {
            _selectedPlaylistId.value = null
        }
    }

    fun importLocalFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isImporting.value = true
            val result = musicRepository.importLocalAudioUris(uris)
            _isImporting.value = false
            val msg = buildString {
                if (result.importedCount > 0) append("Imported ${result.importedCount} song(s)")
                if (result.skippedCount > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("${result.skippedCount} already in library")
                }
                if (result.failedCount > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("${result.failedCount} could not be read")
                }
                if (isEmpty()) append("No new audio files found")
            }
            showSnackbar(msg)
        }
    }

    fun importLocalFolder(treeUri: Uri?) {
        if (treeUri == null) return
        viewModelScope.launch {
            _isImporting.value = true
            val result = musicRepository.importLocalFolder(treeUri)
            _isImporting.value = false
            val msg = buildString {
                if (result.importedCount > 0) {
                    append("Imported ${result.importedCount} music file(s)")
                } else {
                    append("No new music files found in folder")
                }
                if (result.filteredCount > 0) {
                    append(" • Skipped ${result.filteredCount} recording/short clip(s)")
                }
            }
            showSnackbar(msg)
        }
    }

    fun scanDeviceAudio(silent: Boolean = false) {
        localMediaWatcher.ensureWatching(runCatchUpScan = false)
        viewModelScope.launch {
            if (!silent) {
                _isImporting.value = true
            }
            val result = musicRepository.scanDeviceMediaStoreAudio()
            if (!silent) {
                _isImporting.value = false
            }
            if (silent && result.importedCount == 0) {
                return@launch
            }
            val msg = buildString {
                when {
                    result.importedCount > 0 ->
                        append("Imported ${result.importedCount} song(s) from your phone")
                    result.removedCount > 0 ->
                        append("Cleaned ${result.removedCount} recording(s) from library")
                    result.skippedCount > 0 ->
                        append("Library is up to date (${result.skippedCount} song(s) found)")
                    else ->
                        append("No supported music files found on this device")
                }
                if (result.importedCount > 0 && result.removedCount > 0) {
                    append(" • Removed ${result.removedCount} recording(s)")
                } else if (result.filteredCount > 0 && result.removedCount == 0) {
                    append(" • Skipped ${result.filteredCount} recording(s)")
                }
            }
            showSnackbar(msg)
        }
    }

    fun notifyAudioPermissionDenied() {
        showSnackbar("Audio permission denied. You can still pick audio files or a folder.")
    }

    fun toggleFavorite(track: TrackEntity) {
        if (track.id <= 0L) {
            val newFavorite = !track.isFavorite
            playbackController.onTrackUpdated(track.copy(isFavorite = newFavorite))
            val online = streamingTracksById[track.id]
            if (online != null) {
                val existingLocal = findMatchingLocalTrack(online, allTracks.value)
                if (existingLocal != null) {
                    viewModelScope.launch {
                        if (existingLocal.isFavorite != newFavorite) {
                            musicRepository.toggleFavorite(existingLocal)
                        }
                    }
                } else {
                    downloadManager.markPendingFavorite(online, newFavorite)
                    downloadManager.enqueueStreamAutoDownload(
                        track = online,
                        preloadedLyrics = getStreamLyrics(track.id) ?: track.lyrics,
                        initialDelayMs = 0L,
                        streamAudioUrl = track.audioUri
                    )
                }
            }
            return
        }
        viewModelScope.launch {
            musicRepository.toggleFavorite(track)
            val newFavorite = !track.isFavorite
            val now = System.currentTimeMillis()
            playbackController.onTrackUpdated(track.copy(isFavorite = newFavorite, updatedAt = now))
            val uid = currentUserId ?: return@launch
            val docId = CloudSyncRepository.buildTrackDocId(
                title = track.title,
                artist = track.artist,
                itunesTrackId = track.spotifyTrackId
            )
            musicRepository.clearSyncTombstone(com.example.data.local.SyncEntityType.TRACK, docId)
            val pushRes = if (connectivityObserver.isCurrentlyOnline()) {
                cloudSyncRepository.upsertCloudSavedTrack(
                    userId = uid,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    releaseYear = track.releaseYear,
                    durationMs = track.durationMs,
                    coverUrl = track.remoteCoverUrl,
                    itunesTrackId = track.spotifyTrackId,
                    favorite = newFavorite,
                    clientUpdatedAt = now
                )
            } else {
                Result.failure(IllegalStateException("Offline"))
            }
            if (pushRes.isFailure) {
                localSyncService.scheduleSyncAfterLocalChange()
            }
        }
    }

    fun deleteTrack(track: TrackEntity) {
        viewModelScope.launch {
            musicRepository.deleteTrack(track)
            val uid = currentUserId
            if (!uid.isNullOrBlank()) {
                val docId = CloudSyncRepository.buildTrackDocId(
                    title = track.title,
                    artist = track.artist,
                    itunesTrackId = track.spotifyTrackId
                )
                musicRepository.recordSyncTombstone(com.example.data.local.SyncEntityType.TRACK, docId)
                val deletedOnline = if (connectivityObserver.isCurrentlyOnline()) {
                    cloudSyncRepository.deleteCloudSavedTrack(uid, docId).isSuccess
                } else {
                    false
                }
                if (deletedOnline) {
                    musicRepository.clearSyncTombstone(com.example.data.local.SyncEntityType.TRACK, docId)
                } else {
                    localSyncService.scheduleSyncAfterLocalChange()
                }
            }
            showSnackbar("Removed \"${track.title}\"")
        }
    }

    fun updateTrackDetails(
        track: TrackEntity,
        title: String,
        artist: String,
        album: String,
        releaseYear: String
    ) {
        viewModelScope.launch {
            val updated = musicRepository.updateTrackMetadata(
                trackId = track.id,
                title = title,
                artist = artist,
                album = album,
                releaseYear = releaseYear,
                coverArtPath = null
            )
            if (updated != null) {
                playbackController.onTrackUpdated(updated)
                if (!currentUserId.isNullOrBlank()) {
                    localSyncService.scheduleSyncAfterLocalChange()
                }
                showSnackbar("Updated \"${updated.title}\"")
            }
        }
    }

    // --- Playlist & Mix Actions (Local SQLite First + Auto-Sync When Signed In) ---

    fun openPlaylist(playlistId: Long?, playRandomTrack: Boolean = false) {
        _selectedSuggestedPlaylistId.value = null
        _selectedPlaylistId.value = playlistId
        // Only play when explicitly requested; browsing a playlist while paused must never auto-start audio.
        if (playlistId != null && playRandomTrack && !playbackState.value.isPlaying) {
            viewModelScope.launch {
                val tracks = runCatching {
                    musicRepository.observePlaylistTracks(playlistId).first()
                }.getOrDefault(emptyList())
                if (tracks.isNotEmpty() && !playbackState.value.isPlaying) {
                    val randomIndex = tracks.indices.random()
                    playbackController.setPlaybackSourceContext("playlist")
                    playbackController.playTracks(tracks, randomIndex, shuffle = false)
                    recordTrackPlay()
                }
            }
        }
    }

    fun openSuggestedMix(mix: SuggestedPlaylist) {
        _selectedPlaylistId.value = null
        _selectedSuggestedPlaylistId.value = mix.id
    }

    fun closeSuggestedMix() {
        _selectedSuggestedPlaylistId.value = null
    }

    // --- Artist Profile & Album Discography (Afterlife API + Wikipedia Bio) ---

    /**
     * Unified artist navigation entry point across the entire app (Player, song menus,
     * Library, Search). Parses multi-singer credits:
     * - 1 singer -> navigates directly to their Artist Profile and returns `true`.
     * - 2+ singers -> opens the minimal Artist Picker bottom sheet and returns `false`.
     */
    fun requestOpenArtist(artistRaw: String, titleRaw: String? = null): Boolean {
        val candidates = ArtistCreditParser.parseArtists(artistRaw, titleRaw)
        if (candidates.isEmpty()) return false
        if (candidates.size == 1) {
            _pendingArtistPicker.value = null
            openArtist(candidates.first())
            return true
        }
        candidates.forEach { ensureArtistAvatar(it) }
        _pendingArtistPicker.value = candidates
        return false
    }

    fun dismissArtistPicker() {
        _pendingArtistPicker.value = null
    }

    fun selectArtistFromPicker(artistName: String) {
        _pendingArtistPicker.value = null
        openArtist(artistName)
    }

    fun openArtist(artistName: String) {
        val cleaned = artistName.trim()
        if (cleaned.isBlank()) return
        val current = _selectedArtistName.value
        if (!current.isNullOrBlank() && !current.equals(cleaned, ignoreCase = true)) {
            artistBackStack.addLast(current)
            if (artistBackStack.size > 12) {
                artistBackStack.removeFirst()
            }
        }
        closeAlbum()
        _selectedArtistName.value = cleaned
        ensureArtistAvatar(cleaned)
        loadArtistProfile(cleaned, forceRefresh = false)
    }

    fun refreshArtistProfile() {
        val current = _selectedArtistName.value ?: return
        loadArtistProfile(current, forceRefresh = true)
    }

    fun closeArtist() {
        closeAlbum()
        if (artistBackStack.isNotEmpty()) {
            val previous = artistBackStack.removeLast()
            _selectedArtistName.value = previous
            loadArtistProfile(previous, forceRefresh = false)
            return
        }
        _selectedArtistName.value = null
        artistProfileJob?.cancel()
        artistProfileJob = null
        _artistProfileState.value = UiLoadState.Idle
    }

    fun openAlbum(album: OnlineAlbum) {
        _selectedAlbum.value = album
        loadAlbumTracks(album)
    }

    fun openOnlineMix(mix: OnlineMixItem) {
        if (mix.tracks.isEmpty()) return
        albumTracksJob?.cancel()
        albumTracksJob = null
        _selectedAlbum.value = OnlineAlbum(
            id = mix.id,
            title = mix.title,
            artist = mix.subtitle,
            type = "mix",
            year = null,
            trackCount = mix.tracks.size,
            artworkUrl = mix.coverUrls.firstOrNull(),
            albumUrl = "$ONLINE_MIX_URL_PREFIX${mix.id}"
        )
        _albumTracksState.value = UiLoadState.Success(mix.tracks)
    }

    fun openOnlinePlaylist(playlist: OnlinePlaylist) {
        openAlbum(playlist.toOnlineAlbum())
    }

    fun openRecommendedPlaylist(item: RecommendedPlaylistItem) {
        openAlbum(
            OnlineAlbum(
                id = item.playlistId,
                title = item.title,
                artist = item.matchReason.ifBlank { item.author },
                type = "playlist",
                year = null,
                trackCount = item.trackCount,
                artworkUrl = item.coverUrl,
                albumUrl = "$YTM_PLAYLIST_URL_PREFIX${item.playlistId}"
            )
        )
    }

    fun retrySelectedAlbum() {
        val album = _selectedAlbum.value ?: return
        if (album.albumUrl.startsWith(ONLINE_MIX_URL_PREFIX)) return
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("load this tracklist")
            return
        }
        loadAlbumTracks(album)
    }

    fun closeAlbum() {
        albumTracksJob?.cancel()
        albumTracksJob = null
        _selectedAlbum.value = null
        _albumTracksState.value = UiLoadState.Idle
    }

    private fun loadAlbumTracks(album: OnlineAlbum) {
        albumTracksJob?.cancel()
        if (!connectivityObserver.isCurrentlyOnline()) {
            _albumTracksState.value = UiLoadState.Idle
            return
        }
        _albumTracksState.value = UiLoadState.Loading
        albumTracksJob = viewModelScope.launch {
            val result = if (album.albumUrl.startsWith(YTM_PLAYLIST_URL_PREFIX)) {
                val playlistId = album.albumUrl.removePrefix(YTM_PLAYLIST_URL_PREFIX)
                recommendationRepository.fetchRecommendedPlaylistTracks(
                    playlistId = playlistId,
                    backendBaseUrl = effectiveRecommendationApiBaseUrl()
                )
            } else {
                apiRepository.getAlbumTracks(album)
            }
            result
                .onSuccess { tracks ->
                    _albumTracksState.value = UiLoadState.Success(tracks)
                }
                .onFailure { error ->
                    _albumTracksState.value = if (!connectivityObserver.isCurrentlyOnline()) {
                        UiLoadState.Idle
                    } else {
                        UiLoadState.Error(error.message ?: "Unable to load tracklist.")
                    }
                }
        }
    }

    fun ensureArtistAvatar(artistName: String) {
        val key = artistName.trim()
        if (key.isBlank()) return
        if (_artistAvatarUrls.value.containsKey(key) ||
            artistAvatarJobs.containsKey(key) ||
            key in attemptedArtistAvatars
        ) {
            return
        }

        // Fast path: check persistent Vault artist-portrait map even when offline (0ms offline portraits)
        val cachedRecord = artworkVaultStore.peekArtistPortrait(key)
        if (cachedRecord != null && cachedRecord.portraitUrl.isNotBlank()) {
            _artistAvatarUrls.update { it + (key to cachedRecord.portraitUrl) }
            _settledArtistAvatars.update { it + key }
            return
        }

        if (!connectivityObserver.isCurrentlyOnline()) {
            // Check async disk index once before marking offline-settled so persisted portraits still load offline
            artistAvatarJobs[key] = viewModelScope.launch {
                try {
                    val persisted = artistImageRepository.lookupCachedOnly(key)
                    val url = persisted?.imageUrl
                    if (!url.isNullOrBlank()) {
                        _artistAvatarUrls.update { it + (key to url) }
                        _settledArtistAvatars.update { it + key }
                    } else {
                        offlineOnlyArtistAvatars.add(key)
                        _settledArtistAvatars.update { it + key }
                    }
                } finally {
                    artistAvatarJobs.remove(key)
                }
            }
            return
        }

        artistAvatarJobs[key] = viewModelScope.launch {
            try {
                val info = artistAvatarSemaphore.withPermit {
                    artistImageRepository.lookup(key)
                }
                attemptedArtistAvatars.add(key)
                offlineOnlyArtistAvatars.remove(key)
                val url = info?.imageUrl
                if (!url.isNullOrBlank()) {
                    _artistAvatarUrls.update { it + (key to url) }
                }
                _settledArtistAvatars.update { it + key }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                attemptedArtistAvatars.add(key)
                _settledArtistAvatars.update { it + key }
            } finally {
                artistAvatarJobs.remove(key)
            }
        }
    }

    fun ensureArtistSpotlight(artistName: String) {
        val key = artistName.trim()
        if (key.isBlank()) return
        ensureArtistAvatar(key)
        if (!connectivityObserver.isCurrentlyOnline()) {
            if (_artistSpotlights.value[key] == null) {
                _artistSpotlights.update { it + (key to ArtistSpotlightState.Unavailable) }
            }
            return
        }
        val existing = _artistSpotlights.value[key]
        if (existing is ArtistSpotlightState.Ready ||
            existing is ArtistSpotlightState.Unavailable ||
            artistSpotlightJobs.containsKey(key)
        ) {
            return
        }
        _artistSpotlights.update { it + (key to ArtistSpotlightState.Loading) }
        artistSpotlightJobs[key] = viewModelScope.launch {
            try {
                val bio = artistSpotlightSemaphore.withPermit {
                    apiRepository.fetchArtistSpotlightBio(key)
                }
                val state = if (bio != null && bio.summary.isNotBlank()) {
                    ArtistSpotlightState.Ready(summary = bio.summary, tagline = bio.tagline)
                } else {
                    ArtistSpotlightState.Unavailable
                }
                _artistSpotlights.update { it + (key to state) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _artistSpotlights.update { it + (key to ArtistSpotlightState.Unavailable) }
            } finally {
                artistSpotlightJobs.remove(key)
            }
        }
    }

    private fun loadArtistProfile(artistName: String, forceRefresh: Boolean) {
        artistProfileJob?.cancel()
        if (!connectivityObserver.isCurrentlyOnline()) {
            _artistProfileState.value = UiLoadState.Idle
            return
        }
        _artistProfileState.value = UiLoadState.Loading
        artistProfileJob = viewModelScope.launch {
            try {
                val profile = apiRepository.fetchFullArtistProfile(
                    artistName = artistName,
                    forceRefresh = forceRefresh
                )
                _artistProfileState.value = UiLoadState.Success(profile)
                val portrait = profile.heroImageUrl
                if (!portrait.isNullOrBlank()) {
                    _artistAvatarUrls.value = _artistAvatarUrls.value +
                        (artistName to portrait) +
                        (profile.name to portrait)
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching {
                            artworkVaultStore.recordArtistPortrait(artistName, portrait)
                            artworkVaultStore.recordArtistPortrait(profile.name, portrait)
                        }
                    }
                }
                profile.bio?.let { bio ->
                    val ready = ArtistSpotlightState.Ready(bio.summary, bio.tagline)
                    _artistSpotlights.update {
                        it + (artistName.trim() to ready) + (profile.name.trim() to ready)
                    }
                }
                _settledArtistAvatars.update { it + artistName.trim() + profile.name.trim() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _artistProfileState.value = if (!connectivityObserver.isCurrentlyOnline()) {
                    UiLoadState.Idle
                } else {
                    UiLoadState.Error(e.message ?: "Unable to load artist profile.")
                }
            }
        }
    }

    fun createPlaylist(name: String, description: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val playlistId = musicRepository.createPlaylist(name, description)
            val created = musicRepository.observePlaylist(playlistId).first()
            val stableDocId = created?.cloudId?.takeIf { it.isNotBlank() }
                ?: CloudSyncRepository.buildPlaylistDocId(name)
            currentUserId?.let { uid ->
                val res = if (connectivityObserver.isCurrentlyOnline()) {
                    cloudSyncRepository.upsertCloudPlaylist(
                        userId = uid,
                        playlistDocId = stableDocId,
                        name = name,
                        description = description,
                        trackKeys = emptyList(),
                        clientUpdatedAt = created?.updatedAt ?: System.currentTimeMillis()
                    )
                } else {
                    Result.failure(IllegalStateException("Offline"))
                }
                if (res.isFailure) {
                    localSyncService.scheduleSyncAfterLocalChange()
                }
            }
            showSnackbar("Created playlist \"${name.trim()}\"")
            if (currentUserId.isNullOrBlank()) {
                val visuals = allTracks.value.take(3).map {
                    PromptVisualItem(it.coverArtPath, it.remoteCoverUrl, it.title)
                }
                evaluateMilestonePrompt(
                    milestone = SignInMilestone.FIRST_PLAYLIST,
                    headline = "Don't lose \"${name.trim()}\"",
                    body = "Your new playlist only lives on this phone right now. Back it up free with Google so it stays safe forever.",
                    visuals = visuals,
                    delayMs = 950L
                )
            }
        }
    }

    fun createPlaylistAndAddTrack(name: String, track: TrackEntity) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val playlistId = musicRepository.createPlaylist(name, "")
            musicRepository.addTrackToPlaylist(playlistId, track.id)
            val created = musicRepository.observePlaylist(playlistId).first()
            val stableDocId = created?.cloudId?.takeIf { it.isNotBlank() }
                ?: CloudSyncRepository.buildPlaylistDocId(name)
            currentUserId?.let { uid ->
                val res = if (connectivityObserver.isCurrentlyOnline()) {
                    cloudSyncRepository.upsertCloudPlaylist(
                        userId = uid,
                        playlistDocId = stableDocId,
                        name = name,
                        description = null,
                        trackKeys = listOf("${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}"),
                        clientUpdatedAt = System.currentTimeMillis()
                    )
                } else {
                    Result.failure(IllegalStateException("Offline"))
                }
                if (res.isFailure) {
                    localSyncService.scheduleSyncAfterLocalChange()
                }
            }
            showSnackbar("Added \"${track.title}\" to \"${name.trim()}\"")
            if (currentUserId.isNullOrBlank()) {
                val visuals = listOf(
                    PromptVisualItem(track.coverArtPath, track.remoteCoverUrl, track.title)
                ) + allTracks.value
                    .filter { it.id != track.id }
                    .take(2)
                    .map { PromptVisualItem(it.coverArtPath, it.remoteCoverUrl, it.title) }
                evaluateMilestonePrompt(
                    milestone = SignInMilestone.FIRST_PLAYLIST,
                    headline = "Don't lose \"${name.trim()}\"",
                    body = "Your new playlist only lives on this phone right now. Back it up free with Google so it stays safe forever.",
                    visuals = visuals,
                    delayMs = 950L
                )
            }
        }
    }

    fun renamePlaylist(playlistId: Long, name: String, description: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            musicRepository.renamePlaylist(playlistId, name, description)
            syncSinglePlaylistToCloudIfSignedIn(playlistId, name, description)
            showSnackbar("Updated playlist \"${name.trim()}\"")
        }
    }

    fun deletePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            if (_selectedPlaylistId.value == playlist.id) {
                _selectedPlaylistId.value = null
            }
            musicRepository.deletePlaylist(playlist.id)
            currentUserId?.let { uid ->
                val candidateDocIds = buildSet {
                    playlist.cloudId.trim().takeIf { it.isNotBlank() }?.let(::add)
                    add(CloudSyncRepository.buildPlaylistDocId(playlist.name))
                    add("pl_${playlist.id}")
                }
                candidateDocIds.forEach { docId ->
                    musicRepository.recordSyncTombstone(com.example.data.local.SyncEntityType.PLAYLIST, docId)
                }
                val deletedOnline = if (connectivityObserver.isCurrentlyOnline()) {
                    cloudSyncRepository.batchDeleteDocs(uid, "playlists", candidateDocIds.toList()).isSuccess
                } else {
                    false
                }
                if (deletedOnline) {
                    candidateDocIds.forEach { docId ->
                        musicRepository.clearSyncTombstone(com.example.data.local.SyncEntityType.PLAYLIST, docId)
                    }
                } else {
                    localSyncService.scheduleSyncAfterLocalChange()
                }
            }
            showSnackbar("Deleted playlist \"${playlist.name}\"")
        }
    }

    fun addTrackToPlaylist(playlistId: Long, playlistName: String, track: TrackEntity) {
        viewModelScope.launch {
            musicRepository.addTrackToPlaylist(playlistId, track.id)
            syncSinglePlaylistToCloudIfSignedIn(playlistId, playlistName, null)
            showSnackbar("Added \"${track.title}\" to $playlistName")
        }
    }

    fun removeTrackFromPlaylist(playlistId: Long, track: TrackEntity) {
        viewModelScope.launch {
            musicRepository.removeTrackFromPlaylist(playlistId, track.id)
            val pl = musicRepository.observePlaylist(playlistId).first()
            if (pl != null) {
                syncSinglePlaylistToCloudIfSignedIn(playlistId, pl.name, pl.description)
            }
            showSnackbar("Removed \"${track.title}\" from playlist")
        }
    }

    fun movePlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            musicRepository.reorderPlaylistTrack(playlistId, fromIndex, toIndex)
            val pl = musicRepository.observePlaylist(playlistId).first()
            if (pl != null) {
                syncSinglePlaylistToCloudIfSignedIn(playlistId, pl.name, pl.description)
            }
        }
    }

    private suspend fun syncSinglePlaylistToCloudIfSignedIn(
        playlistId: Long,
        name: String,
        description: String?
    ) {
        val uid = currentUserId ?: return
        val playlist = musicRepository.observePlaylist(playlistId).first()
        val stableDocId = playlist?.cloudId?.takeIf { it.isNotBlank() }
            ?: CloudSyncRepository.buildPlaylistDocId(name)
        val tracksInPlaylist = runCatching {
            musicRepository.observePlaylistTracks(playlistId).first()
        }.getOrDefault(emptyList())
        val keys = tracksInPlaylist.map {
            "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}"
        }
        val res = if (connectivityObserver.isCurrentlyOnline()) {
            cloudSyncRepository.upsertCloudPlaylist(
                userId = uid,
                playlistDocId = stableDocId,
                name = name,
                description = description ?: playlist?.description,
                trackKeys = keys,
                clientUpdatedAt = playlist?.updatedAt ?: System.currentTimeMillis()
            )
        } else {
            Result.failure(IllegalStateException("Offline"))
        }
        if (res.isFailure) {
            localSyncService.scheduleSyncAfterLocalChange()
        }
    }

    // --- Unified Search (Local SQLite + Afterlife OpenAPI) ---

    fun setUnifiedSearchQuery(query: String) {
        _unifiedSearchQuery.value = query
        onlineSearchJob?.cancel()
        val cleaned = query.trim()
        if (cleaned.length < 2) {
            _onlineSearchState.value = UiLoadState.Idle
            return
        }
        onlineSearchJob = viewModelScope.launch {
            delay(380L)
            executeOnlineSearch(cleaned)
        }
    }

    fun submitUnifiedSearch() {
        val cleaned = _unifiedSearchQuery.value.trim()
        onlineSearchJob?.cancel()
        if (cleaned.isBlank()) {
            _onlineSearchState.value = UiLoadState.Idle
            return
        }
        recordRecentSearch(cleaned)
        onlineSearchJob = viewModelScope.launch {
            executeOnlineSearch(cleaned)
        }
    }

    fun selectSearchSuggestion(query: String) {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return
        _unifiedSearchQuery.value = cleaned
        onlineSearchJob?.cancel()
        recordRecentSearch(cleaned)
        onlineSearchJob = viewModelScope.launch {
            executeOnlineSearch(cleaned)
        }
    }

    fun recordRecentSearch(query: String) {
        val cleaned = query.trim()
        if (cleaned.length < 2) return
        viewModelScope.launch {
            playbackPreferences.addRecentSearch(cleaned)
            if (!currentUserId.isNullOrBlank()) {
                localSyncService.scheduleSyncAfterLocalChange()
            }
        }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch {
            playbackPreferences.removeRecentSearch(query)
            if (!currentUserId.isNullOrBlank()) {
                localSyncService.scheduleSyncAfterLocalChange()
            }
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch {
            playbackPreferences.clearRecentSearches()
            if (!currentUserId.isNullOrBlank()) {
                localSyncService.scheduleSyncAfterLocalChange()
            }
        }
    }

    fun clearUnifiedSearch() {
        onlineSearchJob?.cancel()
        _unifiedSearchQuery.value = ""
        _onlineSearchState.value = UiLoadState.Idle
    }

    private suspend fun executeOnlineSearch(query: String) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            _onlineSearchState.value = UiLoadState.Idle
            return
        }
        _onlineSearchState.value = UiLoadState.Loading
        val result = apiRepository.searchAllCatalog(query)
        _onlineSearchState.value = result.fold(
            onSuccess = { UiLoadState.Success(it) },
            onFailure = {
                if (!connectivityObserver.isCurrentlyOnline()) {
                    UiLoadState.Idle
                } else {
                    UiLoadState.Error(it.localizedMessage ?: "Couldn't reach Afterlife catalog")
                }
            }
        )
    }

    // --- Direct Online Streaming (Adaptive quality + instant start + SimpleCache + deferred auto-save) ---

    private fun recordRecentStreamedTrackForHome(activeTrack: TrackEntity) {
        val online = streamingTracksById[activeTrack.id]
        val entry = RecentStreamedTrack(
            id = online?.id ?: activeTrack.spotifyTrackId ?: activeTrack.id.toString(),
            title = online?.title?.takeIf { it.isNotBlank() } ?: activeTrack.title,
            artists = online?.artists?.takeIf { it.isNotBlank() } ?: activeTrack.artist,
            albumName = online?.albumName?.ifBlank { activeTrack.album } ?: activeTrack.album,
            releaseYear = online?.releaseYear?.ifBlank { activeTrack.releaseYear } ?: activeTrack.releaseYear,
            durationMs = online?.durationMs?.takeIf { it > 0L } ?: activeTrack.durationMs,
            coverUrl = online?.coverUrl ?: activeTrack.coverArtPath,
            trackUrl = online?.trackUrl.orEmpty(),
            playedAtMs = System.currentTimeMillis()
        )
        viewModelScope.launch {
            runCatching { playbackPreferences.recordRecentStreamedTrack(entry) }
        }
    }

    private fun selectedStreamFormat(): String =
        appSettings.value.streamingQualityMode.apiFormat

    private fun buildStreamTrackEntity(
        item: OnlineTrack,
        localLibrary: List<TrackEntity>,
        streamFormat: String
    ): TrackEntity {
        val existingLocal = findMatchingLocalTrack(item, localLibrary)
        if (existingLocal != null) return existingLocal
        val syntheticId = syntheticStreamId(item)
        streamingTracksById[syntheticId] = item
        return TrackEntity(
            id = syntheticId,
            title = item.title,
            artist = item.artists,
            album = item.albumName,
            releaseYear = item.releaseYear,
            durationMs = item.durationMs,
            audioUri = apiRepository.buildAudioEndpointUrl(
                trackUrl = item.trackUrl,
                format = streamFormat,
                fetchLyrics = false,
                enrichAlbumData = false
            ),
            coverArtPath = item.coverUrl,
            sourceType = TrackSourceType.ONLINE_STREAM,
            spotifyTrackId = item.id,
            lyrics = getStreamLyrics(syntheticId)
        )
    }

    fun streamOnlineTrack(
        track: OnlineTrack,
        queue: List<OnlineTrack> = listOf(track)
    ) {
        onlineQueueResolveJob?.cancel()
        val localLibrary = allTracks.value
        val clickedLocal = findMatchingLocalTrack(track, localLibrary)
        if (!connectivityObserver.isCurrentlyOnline()) {
            if (clickedLocal != null) {
                playbackController.setPlaybackSourceContext("library")
                playbackController.playTracks(listOf(clickedLocal), 0, shuffle = false)
                recordTrackPlay()
            } else {
                showOfflineNotice("stream \"${track.title}\"")
            }
            return
        }

        val effectiveQueue = if (queue.any { it.id == track.id }) queue else listOf(track) + queue
        val needsResolution = effectiveQueue.any {
            it.trackUrl.isBlank() || it.trackUrl.startsWith("ytm:")
        }

        if (!needsResolution) {
            playResolvedOnlineQueue(track, effectiveQueue)
            return
        }

        val streamFormat = selectedStreamFormat()
        val targetIdx = effectiveQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        val upcomingCandidates = effectiveQueue.drop(targetIdx + 1).take(4)

        // Start the tapped song IMMEDIATELY without waiting for neighboring queue items to resolve,
        // then resolve and append the next 4 tracks in the background.
        if (clickedLocal != null) {
            playbackController.setPlaybackSourceContext("stream")
            playbackController.playTracks(listOf(clickedLocal), 0, shuffle = false)
            recordTrackPlay()
            resolveAndAppendUpcomingQueue(
                leadTrackId = clickedLocal.id,
                candidates = upcomingCandidates,
                streamFormat = streamFormat
            )
            return
        }

        if (track.trackUrl.isNotBlank() && !track.trackUrl.startsWith("ytm:")) {
            val leadEntity = buildStreamTrackEntity(track, localLibrary, streamFormat)
            playbackController.setPlaybackSourceContext("stream")
            playbackController.playTracks(listOf(leadEntity), 0, shuffle = false)
            recordTrackPlay()
            resolveAndAppendUpcomingQueue(
                leadTrackId = leadEntity.id,
                candidates = upcomingCandidates,
                streamFormat = streamFormat
            )
            return
        }

        // Clicked track itself is a ytmusic-api item: resolve ONLY the clicked song first so audio
        // starts as fast as possible, then resolve the next 4 queue tracks in the background.
        onlineQueueResolveJob = viewModelScope.launch {
            val resolvedClicked = resolveOnlineTrackForPlayback(track)
            if (resolvedClicked == null) {
                if (!connectivityObserver.isCurrentlyOnline()) {
                    showOfflineNotice("stream \"${track.title}\"")
                } else {
                    showSnackbar("Could not find a playable stream for \"${track.title}\"")
                }
                return@launch
            }

            val freshLocal = allTracks.value
            val leadEntity = buildStreamTrackEntity(resolvedClicked, freshLocal, streamFormat)
            playbackController.setPlaybackSourceContext("stream")
            playbackController.playTracks(listOf(leadEntity), 0, shuffle = false)
            recordTrackPlay()

            resolveAndAppendUpcomingQueue(
                leadTrackId = leadEntity.id,
                candidates = upcomingCandidates,
                streamFormat = streamFormat
            )
        }
    }

    private fun resolveAndAppendUpcomingQueue(
        leadTrackId: Long,
        candidates: List<OnlineTrack>,
        streamFormat: String
    ) {
        if (candidates.isEmpty()) return
        onlineQueueResolveJob = viewModelScope.launch {
            val localLibrary = allTracks.value
            val resolvedUpcoming = coroutineScope {
                candidates.map { item ->
                    async {
                        val existingLocal = findMatchingLocalTrack(item, localLibrary)
                        if (existingLocal != null) {
                            existingLocal
                        } else {
                            val resolved = resolveOnlineTrackForPlayback(item) ?: return@async null
                            buildStreamTrackEntity(resolved, localLibrary, streamFormat)
                        }
                    }
                }.mapNotNull { it.await() }
            }
            if (resolvedUpcoming.isNotEmpty()) {
                playbackController.appendTracksToActiveQueue(leadTrackId, resolvedUpcoming)
            }
        }
    }

    private suspend fun resolveOnlineTrackForPlayback(item: OnlineTrack): OnlineTrack? {
        if (item.trackUrl.isNotBlank() && !item.trackUrl.startsWith("ytm:")) return item
        val match = runCatching {
            apiRepository.findBestTrackMatch(item.title, item.artists)
        }.getOrNull() ?: return null
        return match.copy(
            coverUrl = match.coverUrl ?: item.coverUrl
        )
    }

    private fun playResolvedOnlineQueue(
        target: OnlineTrack,
        effectiveQueue: List<OnlineTrack>
    ) {
        val localLibrary = allTracks.value
        val streamFormat = selectedStreamFormat()
        val entities = effectiveQueue.map { item ->
            buildStreamTrackEntity(item, localLibrary, streamFormat)
        }
        val startIndex = effectiveQueue.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
        playbackController.setPlaybackSourceContext("stream")
        playbackController.playTracks(entities, startIndex, shuffle = false)
        recordTrackPlay()
    }

    private fun findMatchingLocalTrack(
        online: OnlineTrack,
        library: List<TrackEntity>
    ): TrackEntity? {
        val normTitle = normalizeTrackKey(online.title)
        val normArtist = normalizeTrackKey(online.artists)
        return library.firstOrNull { local ->
            (!local.spotifyTrackId.isNullOrBlank() && local.spotifyTrackId == online.id) ||
                (normalizeTrackKey(local.title) == normTitle &&
                    normalizeTrackKey(local.artist) == normArtist)
        }
    }

    private fun normalizeTrackKey(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun isAutoSaveAllowedBySettings(): Boolean = when (appSettings.value.autoDownloadMode) {
        AutoDownloadMode.OFF -> false
        AutoDownloadMode.WIFI_ONLY -> isOnUnmeteredNetwork()
        AutoDownloadMode.ALWAYS -> true
    }

    /**
     * Watches ExoPlayer's local [StreamCacheManager] progress while [track] streams.
     * Does NOT fire a competing parallel HTTP download — as soon as the track reaches 100%
     * buffered locally, exports it straight to Library with 0 extra network bytes.
     */
    private fun startActiveStreamCacheWatcher(track: TrackEntity) {
        if (!isAutoSaveAllowedBySettings()) return
        val online = streamingTracksById[track.id] ?: return
        if (findMatchingLocalTrack(online, allTracks.value) != null) return
        val audioUrl = track.audioUri
        if (!audioUrl.startsWith("http://", ignoreCase = true) &&
            !audioUrl.startsWith("https://", ignoreCase = true)
        ) {
            return
        }

        streamCacheWatcherJob = viewModelScope.launch {
            while (true) {
                delay(4_000L)
                if (!isAutoSaveAllowedBySettings()) return@launch
                if (findMatchingLocalTrack(online, allTracks.value) != null) return@launch
                val progress = StreamCacheManager.inspectCacheProgress(appContext, audioUrl)
                if (progress.isComplete) {
                    downloadManager.enqueueStreamAutoSave(
                        track = online,
                        streamAudioUrl = audioUrl,
                        preloadedLyrics = getStreamLyrics(track.id) ?: track.lyrics,
                        requireCompleteCache = true
                    )
                    return@launch
                }
            }
        }
    }

    /**
     * Evaluated when playback leaves an online streaming track (finish or user skip):
     * - If 100% cached -> exports from SimpleCache with 0 extra bytes.
     * - If > 40% cached -> fetches ONLY the missing remaining bytes in background.
     * - If <= 40% cached -> ignores completely so skipped tracks waste zero bandwidth.
     */
    private fun evaluateStreamAutoSaveOnTrackLeave(track: TrackEntity) {
        if (!isAutoSaveAllowedBySettings()) return
        val online = streamingTracksById[track.id] ?: return
        if (findMatchingLocalTrack(online, allTracks.value) != null) return
        val audioUrl = track.audioUri
        if (!audioUrl.startsWith("http://", ignoreCase = true) &&
            !audioUrl.startsWith("https://", ignoreCase = true)
        ) {
            return
        }

        downloadManager.enqueueStreamAutoSave(
            track = online,
            streamAudioUrl = audioUrl,
            preloadedLyrics = getStreamLyrics(track.id) ?: track.lyrics,
            requireCompleteCache = false,
            minCacheFraction = StreamCacheManager.AUTO_SAVE_CACHE_THRESHOLD
        )
    }

    private fun isOnUnmeteredNetwork(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /**
     * Unified synced-lyrics pipeline for BOTH local and streamed tracks:
     * - If the track already has time-synced LRC lyrics, does nothing.
     * - If the track has NO lyrics OR only PLAIN unsynced text, fetches synced LRC from LRCLIB
     *   and Afterlife API in parallel and upgrades/replaces plain text with synced lyrics.
     */
    private fun ensureSyncedLyricsForTrack(
        track: TrackEntity,
        force: Boolean = false
    ) {
        val existingParsed = LyricsParser.parse(track.lyrics)
        if (existingParsed.isSynced) {
            if (force) showSnackbar("Already using synced lyrics for \"${track.title}\"")
            return
        }

        val isStream = track.sourceType == TrackSourceType.ONLINE_STREAM || track.id <= 0L
        if (isStream) {
            val cached = getStreamLyrics(track.id)
            if (!cached.isNullOrBlank() && LyricsParser.parse(cached).isSynced) {
                playbackController.onTrackUpdated(track.copy(lyrics = cached))
                return
            }
        }

        val attemptKey = "${track.id}|${track.title.lowercase()}|${track.artist.lowercase()}"
        if (!force && attemptKey in attemptedSyncedLyricsKeys) return
        attemptedSyncedLyricsKeys.add(attemptKey)

        syncedLyricsJob?.cancel()
        syncedLyricsJob = viewModelScope.launch {
            // 0. For local tracks whose list projection omitted lyrics to keep RAM low, hydrate
            // the single active track from Room immediately before hitting disk tags or network.
            var currentTrack = track
            if (!isStream && currentTrack.lyrics == null) {
                val hydrated = musicRepository.getTrackById(currentTrack.id)
                if (hydrated != null && !hydrated.lyrics.isNullOrBlank()) {
                    currentTrack = hydrated
                    playbackController.onTrackUpdated(hydrated)
                    if (LyricsParser.parse(hydrated.lyrics).isSynced) {
                        if (force) showSnackbar("Already using synced lyrics for \"${hydrated.title}\"")
                        return@launch
                    }
                }
            }

            // 0b. Check persistent Room lyrics cache (survives process death for streamed songs)
            if (currentTrack.lyrics.isNullOrBlank() || !LyricsParser.parse(currentTrack.lyrics).isSynced) {
                val persisted = musicRepository.getCachedLyrics(
                    title = currentTrack.title,
                    artist = currentTrack.artist,
                    catalogTrackId = currentTrack.spotifyTrackId
                )
                if (persisted != null && persisted.lyrics.isNotBlank()) {
                    if (persisted.isSynced || currentTrack.lyrics.isNullOrBlank()) {
                        currentTrack = currentTrack.copy(lyrics = persisted.lyrics)
                        if (isStream) {
                            putStreamLyrics(currentTrack.id, persisted.lyrics)
                        }
                        if (playbackState.value.currentTrack?.id == currentTrack.id) {
                            playbackController.onTrackUpdated(currentTrack)
                        }
                    }
                    if (persisted.isSynced) {
                        if (force) showSnackbar("Loaded cached synced lyrics for \"${currentTrack.title}\"")
                        return@launch
                    }
                }
            }

            _isFetchingLyrics.value = true
            try {
                val hadPlainBefore = !currentTrack.lyrics.isNullOrBlank() &&
                    !LyricsParser.parse(currentTrack.lyrics).isSynced

                // 1. For local tracks with no cached lyrics yet, check embedded ID3 / sidecar .lrc first.
                if (!isStream && currentTrack.lyrics.isNullOrBlank()) {
                    val embedded = musicRepository.extractAndCacheEmbeddedLyrics(currentTrack)
                    if (embedded != null && !embedded.lyrics.isNullOrBlank()) {
                        currentTrack = embedded
                        if (playbackState.value.currentTrack?.id == currentTrack.id) {
                            playbackController.onTrackUpdated(embedded)
                        }
                        if (LyricsParser.parse(embedded.lyrics).isSynced) {
                            if (force) showSnackbar("Loaded synced lyrics from file tags")
                            return@launch
                        }
                        // Embedded tags only contained plain text — continue to upgrade to synced LRC!
                    }
                }

                // 2. Fetch from LRCLIB + Afterlife API in parallel, preferring time-synced LRC.
                if (!connectivityObserver.isCurrentlyOnline()) {
                    attemptedSyncedLyricsKeys.remove(attemptKey)
                    if (force) {
                        showOfflineNotice("fetch online lyrics")
                    }
                    return@launch
                }
                val bestOnline = fetchBestLyricsFromAllSources(currentTrack)
                val bestText = bestOnline?.trim()?.takeIf { it.isNotBlank() }
                val bestIsSynced = bestText != null && LyricsParser.parse(bestText).isSynced

                if (bestIsSynced && bestText != null) {
                    musicRepository.saveCachedLyrics(
                        title = currentTrack.title,
                        artist = currentTrack.artist,
                        catalogTrackId = currentTrack.spotifyTrackId,
                        lyrics = bestText,
                        isSynced = true,
                        source = "online"
                    )
                    // Always add OR replace plain text with synced LRC!
                    if (isStream) {
                        putStreamLyrics(currentTrack.id, bestText)
                        if (playbackState.value.currentTrack?.id == currentTrack.id) {
                            playbackController.onTrackUpdated(currentTrack.copy(lyrics = bestText))
                        }
                    } else {
                        val updated = musicRepository.saveTrackLyrics(currentTrack.id, bestText)
                        if (updated != null && playbackState.value.currentTrack?.id == currentTrack.id) {
                            playbackController.onTrackUpdated(updated)
                        }
                    }
                    if (force) {
                        val verb = if (hadPlainBefore || !currentTrack.lyrics.isNullOrBlank()) {
                            "Upgraded to synced lyrics"
                        } else {
                            "Added synced lyrics"
                        }
                        showSnackbar("$verb for \"${currentTrack.title}\"")
                    }
                } else if (bestText != null && currentTrack.lyrics.isNullOrBlank()) {
                    musicRepository.saveCachedLyrics(
                        title = currentTrack.title,
                        artist = currentTrack.artist,
                        catalogTrackId = currentTrack.spotifyTrackId,
                        lyrics = bestText,
                        isSynced = false,
                        source = "online"
                    )
                    // Only save plain lyrics if the song currently has NO lyrics at all
                    if (isStream) {
                        putStreamLyrics(currentTrack.id, bestText)
                        if (playbackState.value.currentTrack?.id == currentTrack.id) {
                            playbackController.onTrackUpdated(currentTrack.copy(lyrics = bestText))
                        }
                    } else {
                        val updated = musicRepository.saveTrackLyrics(currentTrack.id, bestText)
                        if (updated != null && playbackState.value.currentTrack?.id == currentTrack.id) {
                            playbackController.onTrackUpdated(updated)
                        }
                    }
                    if (force) {
                        showSnackbar("Loaded lyrics for \"${currentTrack.title}\" (no synced match yet)")
                    }
                } else if (force) {
                    showSnackbar("No lyrics match found yet")
                }
            } finally {
                _isFetchingLyrics.value = false
            }
        }
    }

    /**
     * Queries LRCLIB (multi-tier synced-first) and Afterlife API metadata in parallel,
     * preferring time-synced LRC lyrics whenever available.
     */
    private suspend fun fetchBestLyricsFromAllSources(track: TrackEntity): String? = coroutineScope {
        val lrcLibDeferred = async {
            runCatching {
                lyricsRepository.fetchBestLyrics(
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs
                )
            }.getOrNull()
        }
        val apiDeferred = async {
            runCatching {
                val knownOnline = streamingTracksById[track.id]
                val trackUrl = knownOnline?.trackUrl
                    ?: apiRepository.findBestTrackMatch(track.title, track.artist)?.trackUrl
                trackUrl?.let { url ->
                    apiRepository.getTrackMetadata(url, fetchLyrics = true)?.lyrics
                }
            }.getOrNull()
        }

        val lrcLibResult = lrcLibDeferred.await()
        if (lrcLibResult != null && lrcLibResult.isSynced) {
            return@coroutineScope lrcLibResult.lyrics
        }
        val apiLyrics = apiDeferred.await()?.trim()?.takeIf { it.isNotBlank() }
        if (apiLyrics != null && LyricsParser.parse(apiLyrics).isSynced) {
            return@coroutineScope apiLyrics
        }
        lrcLibResult?.lyrics ?: apiLyrics
    }

    /**
     * Silently preloads synced lyrics for the upcoming track in the queue so tapping Next
     * displays lyrics on frame 1 without a loading spinner.
     */
    private suspend fun preloadNextTrackLyrics(nextTrack: TrackEntity) {
        if (LyricsParser.parse(nextTrack.lyrics).isSynced) return
        val isStream = nextTrack.sourceType == TrackSourceType.ONLINE_STREAM || nextTrack.id <= 0L
        if (isStream) {
            val cached = getStreamLyrics(nextTrack.id)
            if (!cached.isNullOrBlank() && LyricsParser.parse(cached).isSynced) return
        } else {
            val hydrated = runCatching { musicRepository.getTrackById(nextTrack.id) }.getOrNull()
            if (hydrated != null && LyricsParser.parse(hydrated.lyrics).isSynced) return
        }
        val fetched = runCatching {
            lyricsRepository.fetchBestLyrics(
                title = nextTrack.title,
                artist = nextTrack.artist,
                album = nextTrack.album,
                durationMs = nextTrack.durationMs
            )
        }.getOrNull() ?: return
        val text = fetched.lyrics.trim().takeIf { it.isNotBlank() } ?: return
        if (isStream) {
            putStreamLyrics(nextTrack.id, text)
        } else if (fetched.isSynced) {
            runCatching { musicRepository.saveTrackLyrics(nextTrack.id, text) }
        }
    }

    private fun syntheticStreamId(track: OnlineTrack): Long {
        val rawHash = (track.id + "|" + track.trackUrl).hashCode().toLong()
        val positive = kotlin.math.abs(if (rawHash == Long.MIN_VALUE) 1L else rawHash).coerceAtLeast(1L)
        return -positive
    }

    // --- Cover / Tag Matcher for Existing Local Tracks ---

    fun openCoverMatcherForTrack(track: TrackEntity) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("search online covers & tags")
            return
        }
        _matchingTrack.value = track
        val query = listOf(track.title, track.artist)
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
            .joinToString(" ")
        searchCoverMatches(query)
    }

    fun closeCoverMatcher() {
        _matchingTrack.value = null
        _coverMatchResults.value = UiLoadState.Idle
    }

    fun searchCoverMatches(query: String) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            _coverMatchResults.value = UiLoadState.Error("You're offline. Turn on internet to search covers.")
            showOfflineNotice("search online covers & tags")
            return
        }
        viewModelScope.launch {
            _coverMatchResults.value = UiLoadState.Loading
            val result = apiRepository.searchSongs(query, limit = 10)
            _coverMatchResults.value = result.fold(
                onSuccess = { UiLoadState.Success(it) },
                onFailure = { UiLoadState.Error(it.localizedMessage ?: "Catalog search failed") }
            )
        }
    }

    fun applyCoverMatchToTrack(target: TrackEntity, onlineTrack: OnlineTrack) {
        viewModelScope.launch {
            val coverPath = apiRepository.downloadCoverArtToLocal(
                coverUrl = onlineTrack.coverUrl,
                cacheKey = "af_${onlineTrack.id}_${target.id}"
            )
            val updated = musicRepository.updateTrackMetadata(
                trackId = target.id,
                title = onlineTrack.title,
                artist = onlineTrack.artists,
                album = onlineTrack.albumName.ifBlank { target.album },
                releaseYear = onlineTrack.releaseYear.ifBlank { target.releaseYear },
                coverArtPath = coverPath,
                spotifyTrackId = onlineTrack.id,
                spotifyAlbumId = null,
                spotifyArtistId = null,
                remoteCoverUrl = onlineTrack.coverUrl
            )
            if (updated != null) {
                playbackController.onTrackUpdated(updated)
                if (!currentUserId.isNullOrBlank()) {
                    localSyncService.scheduleSyncAfterLocalChange()
                }
            }
            closeCoverMatcher()
            showSnackbar("Updated cover & tags for \"${onlineTrack.title}\"")
        }
    }

    // --- Single-Layer Offline Downloads via Afterlife OpenAPI + Optional Cloud Backup ---

    fun downloadOnlineTrack(
        track: OnlineTrack,
        preloadedLyrics: String? = null
    ) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("download songs")
            return
        }
        val currentStreamUrl = playbackState.value.currentTrack
            ?.takeIf {
                it.sourceType == TrackSourceType.ONLINE_STREAM &&
                    ((!it.spotifyTrackId.isNullOrBlank() && it.spotifyTrackId == track.id) ||
                        (normalizeTrackKey(it.title) == normalizeTrackKey(track.title) &&
                            normalizeTrackKey(it.artist) == normalizeTrackKey(track.artists)))
            }
            ?.audioUri
        val cachedLyrics = preloadedLyrics ?: playbackState.value.currentTrack
            ?.takeIf { it.audioUri == currentStreamUrl }
            ?.let { getStreamLyrics(it.id) ?: it.lyrics }
        downloadManager.enqueueOnlineTrack(
            track = track,
            preloadedLyrics = cachedLyrics,
            knownStreamUrl = currentStreamUrl
        )
        currentUserId?.let { uid ->
            viewModelScope.launch {
                val docId = CloudSyncRepository.buildTrackDocId(
                    title = track.title,
                    artist = track.artists,
                    itunesTrackId = track.id
                )
                musicRepository.clearSyncTombstone(com.example.data.local.SyncEntityType.TRACK, docId)
                cloudSyncRepository.upsertCloudSavedTrack(
                    userId = uid,
                    title = track.title,
                    artist = track.artists,
                    album = track.albumName,
                    releaseYear = track.releaseYear,
                    durationMs = track.durationMs,
                    coverUrl = track.coverUrl,
                    itunesTrackId = track.id,
                    favorite = false,
                    preserveExistingFavorite = true
                )
            }
        }
        showSnackbar("Downloading \"${track.title}\" by ${track.artists}")
    }

    fun cancelDownload(taskId: Long) {
        downloadManager.cancelDownload(taskId)
    }

    fun retryDownload(task: DownloadTaskEntity) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("retry downloads")
            return
        }
        downloadManager.retryTask(task)
    }

    fun deleteDownloadTask(taskId: Long) {
        downloadManager.deleteTask(taskId)
    }

    fun clearCompletedDownloads() {
        downloadManager.clearCompleted()
    }

    // --- Synced ID3 Lyrics, Auto-Fetch & In-App Google Lyrics Browser (Lark Player Style) ---

    fun ensureEmbeddedLyricsLoaded(track: TrackEntity) {
        ensureSyncedLyricsForTrack(track, force = false)
    }

    fun autoFetchLyricsForTrack(track: TrackEntity) {
        if (_isFetchingLyrics.value) return
        ensureSyncedLyricsForTrack(track, force = true)
    }

    fun openLyricsBrowserForTrack(track: TrackEntity) {
        if (track.lyrics == null && track.id > 0L) {
            viewModelScope.launch {
                val hydrated = musicRepository.getTrackById(track.id) ?: track
                _lyricsBrowserTarget.value = LyricsTarget.LibraryTrack(hydrated)
            }
        } else {
            _lyricsBrowserTarget.value = LyricsTarget.LibraryTrack(track)
        }
    }

    fun openLyricsBrowserForDownload(task: DownloadTaskEntity) {
        viewModelScope.launch {
            val existingTrack = musicRepository.findTrackByOutputPath(task.outputFilePath)
            if (existingTrack != null) {
                _lyricsBrowserTarget.value = LyricsTarget.LibraryTrack(existingTrack)
            } else {
                _lyricsBrowserTarget.value = LyricsTarget.PendingDownload(task)
            }
        }
    }

    fun closeLyricsBrowser() {
        _lyricsBrowserTarget.value = null
    }

    fun saveLyricsForTrack(track: TrackEntity, lyricsText: String?) {
        viewModelScope.launch {
            if (track.id <= 0L) {
                val cleaned = lyricsText?.trim()?.takeIf { it.isNotBlank() }
                playbackController.onTrackUpdated(track.copy(lyrics = cleaned))
                showSnackbar(if (cleaned == null) "Cleared lyrics" else "Loaded lyrics for \"${track.title}\"")
            } else {
                val updated = musicRepository.saveTrackLyrics(track.id, lyricsText)
                if (updated != null) {
                    playbackController.onTrackUpdated(updated)
                    if (!currentUserId.isNullOrBlank()) {
                        localSyncService.scheduleSyncAfterLocalChange()
                    }
                    val msg = if (updated.lyrics.isNullOrBlank()) {
                        "Cleared lyrics for \"${track.title}\""
                    } else {
                        "Saved lyrics to \"${track.title}\""
                    }
                    showSnackbar(msg)
                }
            }
            if ((_lyricsBrowserTarget.value as? LyricsTarget.LibraryTrack)?.track?.id == track.id) {
                _lyricsBrowserTarget.value = null
            }
        }
    }

    fun saveLyricsForTarget(target: LyricsTarget, lyricsText: String) {
        val cleaned = lyricsText.trim()
        if (cleaned.isEmpty()) {
            showSnackbar("No lyrics text to save")
            return
        }
        when (target) {
            is LyricsTarget.LibraryTrack -> saveLyricsForTrack(target.track, cleaned)
            is LyricsTarget.PendingDownload -> {
                viewModelScope.launch {
                    val alreadyCompleted = musicRepository.findTrackByOutputPath(target.task.outputFilePath)
                    if (alreadyCompleted != null) {
                        saveLyricsForTrack(alreadyCompleted, cleaned)
                    } else {
                        downloadManager.attachLyricsToPendingTask(target.task.id, cleaned)
                        showSnackbar("Lyrics queued — will embed into \"${target.task.title}\" when download finishes")
                    }
                    _lyricsBrowserTarget.value = null
                }
            }
        }
    }

    fun autoFetchLyricsForTarget(target: LyricsTarget) {
        if (!connectivityObserver.isCurrentlyOnline()) {
            showOfflineNotice("fetch online lyrics")
            return
        }
        when (target) {
            is LyricsTarget.LibraryTrack -> {
                viewModelScope.launch {
                    _isFetchingLyrics.value = true
                    try {
                        val fetched = lyricsRepository.fetchBestLyrics(
                            title = target.title,
                            artist = target.artist,
                            album = target.track.album,
                            durationMs = target.track.durationMs
                        )
                        if (fetched != null) {
                            if (target.track.id > 0L) {
                                val updated = musicRepository.saveTrackLyrics(target.track.id, fetched.lyrics)
                                if (updated != null) {
                                    playbackController.onTrackUpdated(updated)
                                }
                            } else {
                                putStreamLyrics(target.track.id, fetched.lyrics)
                                playbackController.onTrackUpdated(target.track.copy(lyrics = fetched.lyrics))
                            }
                            showSnackbar("Saved ${if (fetched.isSynced) "synced " else ""}lyrics for \"${target.title}\"")
                            _lyricsBrowserTarget.value = null
                        } else {
                            showSnackbar("No LRCLIB match — copy lyrics from Google below")
                        }
                    } finally {
                        _isFetchingLyrics.value = false
                    }
                }
            }
            is LyricsTarget.PendingDownload -> {
                viewModelScope.launch {
                    _isFetchingLyrics.value = true
                    try {
                        val fetched = lyricsRepository.fetchBestLyrics(
                            title = target.title,
                            artist = target.artist,
                            album = target.task.album,
                            durationMs = 0L
                        )
                        if (fetched != null) {
                            saveLyricsForTarget(target, fetched.lyrics)
                        } else {
                            showSnackbar("No LRCLIB match — copy lyrics from Google below")
                        }
                    } finally {
                        _isFetchingLyrics.value = false
                    }
                }
            }
        }
    }

    // --- Collaborative Jam Actions & Jam-Aware Playback Controls ---

    fun startJamSession() = jamCoordinator.startJam()

    fun joinJamSession(code: String) = jamCoordinator.joinJam(code)

    fun leaveOrEndJamSession() = jamCoordinator.leaveOrEndJam()

    fun toggleJamGuestControls(enabled: Boolean) = jamCoordinator.toggleGuestControls(enabled)

    fun removeJamParticipant(uid: String) = jamCoordinator.removeParticipant(uid)

    fun addOnlineTrackToJam(track: OnlineTrack) = jamCoordinator.addOnlineTrackToJam(track)

    fun addLocalTrackToJam(track: TrackEntity) = jamCoordinator.addLocalTrackToJam(track)

    fun playJamQueueItemNow(item: com.example.data.jam.JamTrackItem) =
        jamCoordinator.playQueueItemNow(item)

    fun removeJamQueueItem(itemId: String) = jamCoordinator.removeQueueItem(itemId)

    fun startJamNearbyScan() = jamCoordinator.startNearbyScanning()

    fun stopJamNearbyScan() = jamCoordinator.stopNearbyScanning()

    fun clearJamError() = jamCoordinator.clearError()

    fun searchOnlineTracksForJam(query: String) {
        val cleaned = query.trim()
        jamOnlineSearchJob?.cancel()
        if (cleaned.length < 2) {
            _jamOnlineSearchState.value = UiLoadState.Idle
            return
        }
        jamOnlineSearchJob = viewModelScope.launch {
            delay(280L)
            _jamOnlineSearchState.value = UiLoadState.Loading
            apiRepository.searchSongs(query = cleaned, limit = 20).fold(
                onSuccess = { songs -> _jamOnlineSearchState.value = UiLoadState.Success(songs) },
                onFailure = { err ->
                    _jamOnlineSearchState.value = UiLoadState.Error(
                        err.localizedMessage ?: "Search failed. Please try again."
                    )
                }
            )
        }
    }

    fun togglePlayPauseOrJam() {
        if (!jamCoordinator.handleTogglePlayPause()) {
            playbackController.togglePlayPause()
        }
    }

    fun skipNextOrJam() {
        if (!jamCoordinator.handleSkipNext()) {
            playbackController.skipToNext()
        }
    }

    fun skipPreviousOrJam() {
        if (!jamCoordinator.handleSkipPrevious()) {
            playbackController.skipToPrevious()
        }
    }

    fun seekToOrJam(positionMs: Long) {
        if (!jamCoordinator.handleSeekTo(positionMs)) {
            playbackController.seekTo(positionMs)
        }
    }

    override fun onCleared() {
        super.onCleared()
        jamCoordinator.release()
    }

    companion object {
        private const val TAG = "AfterLifeVM"
        private const val YTM_PLAYLIST_URL_PREFIX = "ytm_playlist:"
        private const val ONLINE_MIX_URL_PREFIX = "online_mix:"
        private const val MAX_ENDLESS_FEED_PAGES = 12
        private const val CHAPTER_PREFETCH_BUFFER_DEPTH = 2
        private const val MAX_QUICK_PICKS_TRACKS = 36
        private const val MAX_RAIL_ITEMS = 24
        private const val MAX_PLAYLIST_RAIL_ITEMS = 20
        private const val SIGN_IN_SHEET_COOLDOWN_MS = 48L * 60L * 60L * 1000L
        private const val LIBRARY_PROTECTION_CARD_SNOOZE_MS = 7L * 24L * 60L * 60L * 1000L
        // Hardcoded recommendations backend URL fallback when BuildConfig.RECOMMENDATIONS_API_URL is unset
        private const val HARDCODED_RECOMMENDATIONS_API_URL = ""

        fun factory(
            container: AppContainer,
            currentUserId: String?,
            currentUserDisplayName: String
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AfterLifeViewModel(
                        container = container,
                        currentUserId = currentUserId,
                        currentUserDisplayName = currentUserDisplayName
                    ) as T
                }
            }
    }
}
