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
    FAVORITES,
    LOCAL
}

sealed interface UiLoadState<out T> {
    data object Idle : UiLoadState<Nothing>
    data object Loading : UiLoadState<Nothing>
    data class Success<T>(val data: T) : UiLoadState<T>
    data class Error(val message: String) : UiLoadState<Nothing>
}

@OptIn(ExperimentalCoroutinesApi::class)
class PulseDeckViewModel(
    private val container: AppContainer,
    private val currentUserId: String?,
    private val currentUserDisplayName: String
) : ViewModel() {

    private val musicRepository = container.musicRepository
    private val spotifyRepository = container.spotifyRepository
    private val downloadManager = container.downloadManager
    private val cloudSyncRepository = container.cloudSyncRepository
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
            LibraryFilter.LOCAL -> tracks.filter { it.sourceType == TrackSourceType.LOCAL_IMPORT }
            LibraryFilter.FAVORITES -> tracks.filter { it.isFavorite }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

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

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    init {
        viewModelScope.launch {
            localMediaWatcher.newlyDetectedTracks.collect { count ->
                if (count > 0) {
                    showSnackbar("Detected $count new song(s) added on your phone")
                }
            }
        }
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
        // Ensure both live ContentObserver and background WorkManager MediaStore watcher are armed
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

    companion object {
        private const val TAG = "PulseDeckVM"

        fun factory(
            container: AppContainer,
            currentUserId: String?,
            currentUserDisplayName: String
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return PulseDeckViewModel(
                        container = container,
                        currentUserId = currentUserId,
                        currentUserDisplayName = currentUserDisplayName
                    ) as T
                }
            }
    }
}
