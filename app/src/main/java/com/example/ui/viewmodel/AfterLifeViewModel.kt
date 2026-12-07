package com.example.ui.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.cloud.CloudPlaylist
import com.example.data.cloud.CloudSavedTrack
import com.example.data.cloud.CloudUserProfile
import com.example.data.local.AppThemeMode
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaybackSettings
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistSummary
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.data.artist.ArtistImageInfo
import com.example.data.discovery.SuggestedPlaylist
import com.example.data.spotify.SpotifyTrackItem
import com.example.playback.PlaybackUiState
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibraryFilter {
    ALL,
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

    private val musicRepository = container.musicRepository
    private val spotifyRepository = container.spotifyRepository
    private val artistImageRepository = container.artistImageRepository
    private val recommendationRepository = container.recommendationRepository
    private val downloadManager = container.downloadManager
    private val lyricsRepository = container.lyricsRepository
    private val cloudSyncRepository by lazy { container.cloudSyncRepository }
    private val localSyncService = container.localSyncService
    private val localMediaWatcher = container.localMediaWatcher
    private val playbackPreferences = container.playbackPreferences
    val playbackController = container.playbackController

    val playbackState: StateFlow<PlaybackUiState> = playbackController.uiState

    val appSettings: StateFlow<PlaybackSettings> = playbackPreferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), PlaybackSettings())

    // Fast, offline-first local SQLite (Room) streams — always active with or without login
    val allTracks: StateFlow<List<TrackEntity>> = musicRepository.allTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val playlistSummaries: StateFlow<List<PlaylistSummary>> = musicRepository.playlistSummaries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val downloadTasks: StateFlow<List<DownloadTaskEntity>> = musicRepository.allDownloadTasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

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

    val isCloudSyncing: StateFlow<Boolean> = localSyncService.syncStatus
        .map { it.isSyncing }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    val filteredTracks: StateFlow<List<TrackEntity>> = combine(
        allTracks,
        _libraryFilter
    ) { tracks, filter ->
        when (filter) {
            LibraryFilter.ALL -> tracks
            LibraryFilter.PLAYLISTS -> tracks
            LibraryFilter.ARTISTS -> tracks
            LibraryFilter.LOCAL -> tracks.filter { it.sourceType == TrackSourceType.LOCAL_IMPORT }
            LibraryFilter.FAVORITES -> tracks.filter { it.isFavorite }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val libraryArtists: StateFlow<List<ArtistSummary>> = allTracks
        .map { tracks ->
            tracks
                .filter {
                    it.artist.isNotBlank() &&
                        !it.artist.equals("Unknown Artist", ignoreCase = true)
                }
                .groupBy { it.artist.trim() }
                .map { (name, artistTracks) ->
                    ArtistSummary(
                        name = name,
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
                }
                .sortedWith(
                    compareByDescending<ArtistSummary> { it.trackCount }
                        .thenBy { it.name.lowercase() }
                )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val suggestedPlaylists: StateFlow<List<SuggestedPlaylist>> = allTracks
        .map { tracks -> recommendationRepository.buildSuggestedPlaylists(tracks) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _selectedArtistName = MutableStateFlow<String?>(null)
    val selectedArtistName: StateFlow<String?> = _selectedArtistName.asStateFlow()

    val selectedArtistTracks: StateFlow<List<TrackEntity>> = combine(
        allTracks,
        _selectedArtistName
    ) { tracks, name ->
        if (name.isNullOrBlank()) {
            emptyList()
        } else {
            tracks
                .filter { it.artist.trim().equals(name, ignoreCase = true) }
                .sortedWith(
                    compareBy<TrackEntity> { it.album.trim().lowercase() }
                        .thenBy { it.title.trim().lowercase() }
                )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _artistImageState =
        MutableStateFlow<UiLoadState<ArtistImageInfo?>>(UiLoadState.Idle)
    val artistImageState: StateFlow<UiLoadState<ArtistImageInfo?>> =
        _artistImageState.asStateFlow()

    private val _artistAvatarUrls = MutableStateFlow<Map<String, String>>(emptyMap())
    val artistAvatarUrls: StateFlow<Map<String, String>> = _artistAvatarUrls.asStateFlow()

    private var artistImageJob: Job? = null
    private val artistAvatarJobs = mutableMapOf<String, Job>()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _selectedPlaylistId = MutableStateFlow<Long?>(null)
    val selectedPlaylistId: StateFlow<Long?> = _selectedPlaylistId.asStateFlow()

    val selectedPlaylist: StateFlow<PlaylistEntity?> = _selectedPlaylistId
        .flatMapLatest { id -> if (id == null) flowOf(null) else musicRepository.observePlaylist(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val selectedPlaylistTracks: StateFlow<List<TrackEntity>> = _selectedPlaylistId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else musicRepository.observePlaylistTracks(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // Unified Search (local SQLite library + Apple iTunes online catalog together)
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

    private val _onlineSearchState =
        MutableStateFlow<UiLoadState<List<SpotifyTrackItem>>>(UiLoadState.Idle)
    val onlineSearchState: StateFlow<UiLoadState<List<SpotifyTrackItem>>> =
        _onlineSearchState.asStateFlow()

    private var onlineSearchJob: Job? = null

    private val _matchingTrack = MutableStateFlow<TrackEntity?>(null)
    val matchingTrack: StateFlow<TrackEntity?> = _matchingTrack.asStateFlow()

    private val _spotifyMatchResults =
        MutableStateFlow<UiLoadState<List<SpotifyTrackItem>>>(UiLoadState.Idle)
    val spotifyMatchResults: StateFlow<UiLoadState<List<SpotifyTrackItem>>> =
        _spotifyMatchResults.asStateFlow()

    private val _lyricsBrowserTarget = MutableStateFlow<LyricsTarget?>(null)
    val lyricsBrowserTarget: StateFlow<LyricsTarget?> = _lyricsBrowserTarget.asStateFlow()

    private val _isFetchingLyrics = MutableStateFlow(false)
    val isFetchingLyrics: StateFlow<Boolean> = _isFetchingLyrics.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _homeFeedState =
        MutableStateFlow<UiLoadState<List<SpotifyTrackItem>>>(UiLoadState.Idle)
    val homeFeedState: StateFlow<UiLoadState<List<SpotifyTrackItem>>> = _homeFeedState.asStateFlow()
    private var homeFeedJob: Job? = null
    private var homeFeedKey: String = ""

    init {
        viewModelScope.launch {
            runCatching { musicRepository.repairMissingLocalCovers() }
        }
        viewModelScope.launch {
            localMediaWatcher.newlyDetectedTracks.collect { count ->
                if (count > 0) {
                    showSnackbar("Detected $count new song(s) added on your phone")
                }
            }
        }
        viewModelScope.launch {
            allTracks.collect { tracks ->
                val key = tracks.joinToString("|") {
                    "${it.id}:${it.playCount}:${it.isFavorite}"
                }
                if (key == homeFeedKey) return@collect
                homeFeedKey = key
                loadHomeFeed(tracks)
            }
        }
    }

    fun refreshHomeFeed() {
        homeFeedJob?.cancel()
        homeFeedJob = viewModelScope.launch {
            loadHomeFeed(allTracks.value, forceLoading = true)
        }
    }

    private suspend fun loadHomeFeed(
        tracks: List<TrackEntity>,
        forceLoading: Boolean = false
    ) {
        if (tracks.isEmpty()) {
            _homeFeedState.value = UiLoadState.Success(emptyList())
            return
        }
        if (forceLoading || _homeFeedState.value !is UiLoadState.Success) {
            _homeFeedState.value = UiLoadState.Loading
        }
        val result = runCatching { recommendationRepository.recommendTracks(tracks) }
        _homeFeedState.value = result.fold(
            onSuccess = { UiLoadState.Success(it) },
            onFailure = { UiLoadState.Error(it.message ?: "Could not refresh your feed") }
        )
    }

    fun smartShufflePlaylist(playlistId: Long, tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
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

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    private fun showSnackbar(message: String) {
        _snackbarMessage.value = message
    }

    // --- App & Playback Settings ---

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            playbackPreferences.setThemeMode(mode)
        }
    }

    fun setGaplessPlayback(enabled: Boolean) {
        playbackController.setGaplessPlayback(enabled)
    }

    fun setCrossfadeSeconds(seconds: Int) {
        playbackController.setCrossfadeSeconds(seconds)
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
        localSyncService.triggerManualSync()
        showSnackbar("Background sync started to Firebase Cloud")
    }

    fun restoreCloudTrack(cloudTrack: CloudSavedTrack) {
        val item = SpotifyTrackItem(
            id = cloudTrack.itunesTrackId ?: cloudTrack.id,
            title = cloudTrack.title,
            artists = cloudTrack.artist,
            primaryArtistId = null,
            albumId = null,
            albumName = cloudTrack.album.orEmpty(),
            releaseYear = cloudTrack.releaseYear.orEmpty(),
            durationMs = cloudTrack.durationMs,
            popularity = 0,
            explicit = false,
            coverUrl = cloudTrack.coverUrl,
            spotifyUrl = null
        )
        downloadManager.enqueueFromSpotifyTrack(item)
        showSnackbar("Restoring \"${cloudTrack.title}\" to your phone")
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
            showSnackbar(
                if (result.importedCount > 0) {
                    "Imported ${result.importedCount} audio file(s)"
                } else {
                    "No new audio files found in folder"
                }
            )
        }
    }

    fun scanDeviceAudio() {
        localMediaWatcher.ensureWatching(runCatchUpScan = false)
        viewModelScope.launch {
            _isImporting.value = true
            val result = musicRepository.scanDeviceMediaStoreAudio()
            _isImporting.value = false
            val msg = when {
                result.importedCount > 0 ->
                    "Found and imported ${result.importedCount} song(s) from your phone"
                result.skippedCount > 0 ->
                    "Library is up to date (${result.skippedCount} song(s) found)"
                else ->
                    "No MP3 or audio files found on this device"
            }
            showSnackbar(msg)
        }
    }

    fun notifyAudioPermissionDenied() {
        showSnackbar("Audio permission denied. You can still pick audio files or a folder.")
    }

    fun toggleFavorite(track: TrackEntity) {
        viewModelScope.launch {
            musicRepository.toggleFavorite(track)
            val newFavorite = !track.isFavorite
            playbackController.onTrackUpdated(track.copy(isFavorite = newFavorite))
            val uid = currentUserId ?: return@launch
            cloudSyncRepository.upsertCloudSavedTrack(
                userId = uid,
                title = track.title,
                artist = track.artist,
                album = track.album,
                releaseYear = track.releaseYear,
                durationMs = track.durationMs,
                coverUrl = null,
                itunesTrackId = track.spotifyTrackId,
                favorite = newFavorite
            )
        }
    }

    fun deleteTrack(track: TrackEntity) {
        viewModelScope.launch {
            musicRepository.deleteTrack(track)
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
                showSnackbar("Updated \"${updated.title}\"")
            }
        }
    }

    // --- Playlist Actions (Local SQLite First + Auto-Sync When Signed In) ---

    fun openPlaylist(playlistId: Long?) {
        _selectedPlaylistId.value = playlistId
    }

    // --- Artist Profile Actions (Keyless Deezer portraits with local album-art fallback) ---

    fun openArtist(artistName: String) {
        val cleaned = artistName.trim()
        if (cleaned.isBlank()) return
        _selectedArtistName.value = cleaned
        ensureArtistAvatar(cleaned)
        loadArtistImage(cleaned)
    }

    fun closeArtist() {
        _selectedArtistName.value = null
        artistImageJob?.cancel()
        artistImageJob = null
        _artistImageState.value = UiLoadState.Idle
    }

    fun ensureArtistAvatar(artistName: String) {
        val key = artistName.trim()
        if (key.isBlank()) return
        if (_artistAvatarUrls.value.containsKey(key) || artistAvatarJobs.containsKey(key)) return

        artistAvatarJobs[key] = viewModelScope.launch {
            val info = artistImageRepository.lookup(key)
            val url = info?.imageUrl
            if (!url.isNullOrBlank()) {
                _artistAvatarUrls.value = _artistAvatarUrls.value + (key to url)
            }
            artistAvatarJobs.remove(key)
        }
    }

    private fun loadArtistImage(artistName: String) {
        artistImageJob?.cancel()
        _artistImageState.value = UiLoadState.Loading
        artistImageJob = viewModelScope.launch {
            val info = artistImageRepository.lookup(artistName)
            _artistImageState.value = UiLoadState.Success(info)
        }
    }

    fun createPlaylist(name: String, description: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val newId = musicRepository.createPlaylist(name, description)
            currentUserId?.let { uid ->
                cloudSyncRepository.upsertCloudPlaylist(
                    userId = uid,
                    playlistDocId = "pl_$newId",
                    name = name,
                    description = description,
                    trackKeys = emptyList()
                )
            }
            showSnackbar("Created playlist \"${name.trim()}\"")
        }
    }

    fun createPlaylistAndAddTrack(name: String, track: TrackEntity) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val playlistId = musicRepository.createPlaylist(name, "")
            musicRepository.addTrackToPlaylist(playlistId, track.id)
            currentUserId?.let { uid ->
                cloudSyncRepository.upsertCloudPlaylist(
                    userId = uid,
                    playlistDocId = "pl_$playlistId",
                    name = name,
                    description = null,
                    trackKeys = listOf("${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}")
                )
            }
            showSnackbar("Added \"${track.title}\" to \"${name.trim()}\"")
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
                cloudSyncRepository.deleteCloudPlaylist(uid, "pl_${playlist.id}")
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
        val tracksInPlaylist = runCatching {
            musicRepository.observePlaylistTracks(playlistId).first()
        }.getOrDefault(emptyList())
        val keys = tracksInPlaylist.map {
            "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}"
        }
        cloudSyncRepository.upsertCloudPlaylist(
            userId = uid,
            playlistDocId = "pl_$playlistId",
            name = name,
            description = description,
            trackKeys = keys
        )
    }

    // --- Unified Search (Local SQLite + Apple iTunes) ---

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
        onlineSearchJob = viewModelScope.launch {
            executeOnlineSearch(cleaned)
        }
    }

    fun clearUnifiedSearch() {
        onlineSearchJob?.cancel()
        _unifiedSearchQuery.value = ""
        _onlineSearchState.value = UiLoadState.Idle
    }

    private suspend fun executeOnlineSearch(query: String) {
        _onlineSearchState.value = UiLoadState.Loading
        val result = spotifyRepository.searchTracksOnly(query, limit = 20)
        _onlineSearchState.value = result.fold(
            onSuccess = { UiLoadState.Success(it) },
            onFailure = { UiLoadState.Error(it.localizedMessage ?: "Couldn't reach iTunes catalog") }
        )
    }

    // --- Cover / Tag Matcher for Existing Local Tracks ---

    fun openSpotifyMatcherForTrack(track: TrackEntity) {
        _matchingTrack.value = track
        val query = listOf(track.title, track.artist)
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
            .joinToString(" ")
        searchSpotifyMatches(query)
    }

    fun closeSpotifyMatcher() {
        _matchingTrack.value = null
        _spotifyMatchResults.value = UiLoadState.Idle
    }

    fun searchSpotifyMatches(query: String) {
        viewModelScope.launch {
            _spotifyMatchResults.value = UiLoadState.Loading
            val result = spotifyRepository.searchTracksOnly(query, limit = 10)
            _spotifyMatchResults.value = result.fold(
                onSuccess = { UiLoadState.Success(it) },
                onFailure = { UiLoadState.Error(it.localizedMessage ?: "iTunes search failed") }
            )
        }
    }

    fun applySpotifyMatchToTrack(target: TrackEntity, spotifyTrack: SpotifyTrackItem) {
        viewModelScope.launch {
            val coverPath = spotifyRepository.downloadCoverArtToLocal(
                coverUrl = spotifyTrack.coverUrl,
                cacheKey = "sp_${spotifyTrack.id}_${target.id}"
            )
            val updated = musicRepository.updateTrackMetadata(
                trackId = target.id,
                title = spotifyTrack.title,
                artist = spotifyTrack.artists,
                album = spotifyTrack.albumName.ifBlank { target.album },
                releaseYear = spotifyTrack.releaseYear.ifBlank { target.releaseYear },
                coverArtPath = coverPath,
                spotifyTrackId = spotifyTrack.id,
                spotifyAlbumId = spotifyTrack.albumId,
                spotifyArtistId = spotifyTrack.primaryArtistId
            )
            if (updated != null) {
                playbackController.onTrackUpdated(updated)
            }
            closeSpotifyMatcher()
            showSnackbar("Updated cover & tags for \"${spotifyTrack.title}\"")
        }
    }

    // --- Exact-Match Offline Downloads + Optional Cloud Backup ---

    fun downloadFromItunesTrack(track: SpotifyTrackItem) {
        downloadManager.enqueueFromSpotifyTrack(track)
        currentUserId?.let { uid ->
            viewModelScope.launch {
                cloudSyncRepository.upsertCloudSavedTrack(
                    userId = uid,
                    title = track.title,
                    artist = track.artists,
                    album = track.albumName,
                    releaseYear = track.releaseYear,
                    durationMs = track.durationMs,
                    coverUrl = track.coverUrl,
                    itunesTrackId = track.id,
                    favorite = false
                )
            }
        }
        showSnackbar("Downloading \"${track.title}\" by ${track.artists}")
    }

    suspend fun lookupItunesMatchesForWebDownload(query: String): List<SpotifyTrackItem> {
        val cleaned = com.example.data.download.WebAudioTitleSanitizer.sanitizeWebText(query).trim()
        if (cleaned.length < 2 || com.example.data.download.WebAudioTitleSanitizer.isGenericOrObfuscatedName(cleaned)) {
            return emptyList()
        }
        return spotifyRepository.searchTracksOnly(cleaned, limit = 4)
            .getOrDefault(emptyList())
    }

    fun downloadFromWebAudioUrl(
        audioUrl: String,
        title: String,
        artist: String,
        refererUrl: String?,
        userAgent: String?,
        cookieHeader: String?,
        mimeType: String?,
        presetTrack: SpotifyTrackItem? = null
    ) {
        downloadManager.enqueueFromWebAudioUrl(
            audioUrl = audioUrl,
            suggestedTitle = title,
            suggestedArtist = artist,
            refererUrl = refererUrl,
            userAgent = userAgent,
            cookieHeader = cookieHeader,
            mimeType = mimeType,
            presetTrack = presetTrack
        )
        showSnackbar("Downloading \"$title\" from web")
    }

    fun cancelDownload(taskId: Long) {
        downloadManager.cancelDownload(taskId)
    }

    fun retryDownload(task: DownloadTaskEntity) {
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
        if (!track.lyrics.isNullOrBlank()) return
        viewModelScope.launch {
            val extracted = musicRepository.extractAndCacheEmbeddedLyrics(track)
            if (extracted != null && !extracted.lyrics.isNullOrBlank()) {
                playbackController.onTrackUpdated(extracted)
            }
        }
    }

    fun autoFetchLyricsForTrack(track: TrackEntity) {
        if (_isFetchingLyrics.value) return
        viewModelScope.launch {
            _isFetchingLyrics.value = true
            try {
                // First check embedded ID3 tags / sidecar .lrc in case track was modified on disk
                val embedded = musicRepository.extractAndCacheEmbeddedLyrics(track)
                if (embedded != null && !embedded.lyrics.isNullOrBlank()) {
                    playbackController.onTrackUpdated(embedded)
                    showSnackbar("Loaded embedded lyrics from file tags")
                    return@launch
                }

                val fetched = lyricsRepository.fetchBestLyrics(
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs
                )
                if (fetched != null) {
                    val updated = musicRepository.saveTrackLyrics(track.id, fetched.lyrics)
                    if (updated != null) {
                        playbackController.onTrackUpdated(updated)
                    }
                    val modeLabel = if (fetched.isSynced) "synced lyrics" else "lyrics"
                    showSnackbar("Saved $modeLabel for \"${track.title}\"")
                } else {
                    showSnackbar("No auto-match found — try Search Google to grab lyrics")
                }
            } finally {
                _isFetchingLyrics.value = false
            }
        }
    }

    fun openLyricsBrowserForTrack(track: TrackEntity) {
        _lyricsBrowserTarget.value = LyricsTarget.LibraryTrack(track)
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
            val updated = musicRepository.saveTrackLyrics(track.id, lyricsText)
            if (updated != null) {
                playbackController.onTrackUpdated(updated)
                val msg = if (updated.lyrics.isNullOrBlank()) {
                    "Cleared lyrics for \"${track.title}\""
                } else {
                    "Saved lyrics to \"${track.title}\""
                }
                showSnackbar(msg)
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
                            val updated = musicRepository.saveTrackLyrics(target.track.id, fetched.lyrics)
                            if (updated != null) {
                                playbackController.onTrackUpdated(updated)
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

    companion object {
        private const val TAG = "AfterLifeVM"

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
