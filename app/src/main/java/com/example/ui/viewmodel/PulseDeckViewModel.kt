package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistSummary
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.data.spotify.SpotifyAlbumDetail
import com.example.data.spotify.SpotifyArtistProfile
import com.example.data.spotify.SpotifySearchResults
import com.example.data.spotify.SpotifyTrackItem
import com.example.data.youtube.YtSearchResult
import com.example.playback.PlaybackUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibraryFilter {
    ALL,
    DOWNLOADED,
    LOCAL,
    FAVORITES
}

sealed interface UiLoadState<out T> {
    data object Idle : UiLoadState<Nothing>
    data object Loading : UiLoadState<Nothing>
    data class Success<T>(val data: T) : UiLoadState<T>
    data class Error(val message: String) : UiLoadState<Nothing>
}

@OptIn(ExperimentalCoroutinesApi::class)
class PulseDeckViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val musicRepository = container.musicRepository
    private val spotifyRepository = container.spotifyRepository
    private val ytRepository = container.ytRepository
    private val downloadManager = container.downloadManager
    val playbackController = container.playbackController

    val playbackState: StateFlow<PlaybackUiState> = playbackController.uiState

    val allTracks: StateFlow<List<TrackEntity>> = musicRepository.allTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlistSummaries: StateFlow<List<PlaylistSummary>> = musicRepository.playlistSummaries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadTasks: StateFlow<List<DownloadTaskEntity>> = musicRepository.allDownloadTasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    private val _librarySearchQuery = MutableStateFlow("")
    val librarySearchQuery: StateFlow<String> = _librarySearchQuery.asStateFlow()

    val filteredTracks: StateFlow<List<TrackEntity>> = combine(
        allTracks,
        _libraryFilter,
        _librarySearchQuery
    ) { tracks, filter, query ->
        val byFilter = when (filter) {
            LibraryFilter.ALL -> tracks
            LibraryFilter.DOWNLOADED -> tracks.filter { it.sourceType == TrackSourceType.YT_DOWNLOAD }
            LibraryFilter.LOCAL -> tracks.filter { it.sourceType == TrackSourceType.LOCAL_IMPORT }
            LibraryFilter.FAVORITES -> tracks.filter { it.isFavorite }
        }
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            byFilter
        } else {
            byFilter.filter {
                it.title.lowercase().contains(q) ||
                    it.artist.lowercase().contains(q) ||
                    it.album.lowercase().contains(q)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    // Active playlist detail selection
    private val _selectedPlaylistId = MutableStateFlow<Long?>(null)
    val selectedPlaylistId: StateFlow<Long?> = _selectedPlaylistId.asStateFlow()

    val selectedPlaylist: StateFlow<PlaylistEntity?> = _selectedPlaylistId
        .flatMapLatest { id -> if (id == null) flowOf(null) else musicRepository.observePlaylist(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val selectedPlaylistTracks: StateFlow<List<TrackEntity>> = _selectedPlaylistId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else musicRepository.observePlaylistTracks(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Spotify Discovery
    val isSpotifyConfigured: Boolean get() = spotifyRepository.isConfigured()

    private val _spotifyQuery = MutableStateFlow("")
    val spotifyQuery: StateFlow<String> = _spotifyQuery.asStateFlow()

    private val _spotifySearchState = MutableStateFlow<UiLoadState<SpotifySearchResults>>(UiLoadState.Idle)
    val spotifySearchState: StateFlow<UiLoadState<SpotifySearchResults>> = _spotifySearchState.asStateFlow()

    private val _spotifyArtistDetail = MutableStateFlow<UiLoadState<SpotifyArtistProfile>>(UiLoadState.Idle)
    val spotifyArtistDetail: StateFlow<UiLoadState<SpotifyArtistProfile>> = _spotifyArtistDetail.asStateFlow()

    private val _spotifyAlbumDetail = MutableStateFlow<UiLoadState<SpotifyAlbumDetail>>(UiLoadState.Idle)
    val spotifyAlbumDetail: StateFlow<UiLoadState<SpotifyAlbumDetail>> = _spotifyAlbumDetail.asStateFlow()

    // Spotify cover/tag matcher for existing local tracks
    private val _matchingTrack = MutableStateFlow<TrackEntity?>(null)
    val matchingTrack: StateFlow<TrackEntity?> = _matchingTrack.asStateFlow()

    private val _spotifyMatchResults = MutableStateFlow<UiLoadState<List<SpotifyTrackItem>>>(UiLoadState.Idle)
    val spotifyMatchResults: StateFlow<UiLoadState<List<SpotifyTrackItem>>> = _spotifyMatchResults.asStateFlow()

    // YouTube Search & Downloads
    private val _ytQuery = MutableStateFlow("")
    val ytQuery: StateFlow<String> = _ytQuery.asStateFlow()

    private val _ytSearchState = MutableStateFlow<UiLoadState<List<YtSearchResult>>>(UiLoadState.Idle)
    val ytSearchState: StateFlow<UiLoadState<List<YtSearchResult>>> = _ytSearchState.asStateFlow()

    // Snackbar feedback
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    private fun showSnackbar(message: String) {
        _snackbarMessage.value = message
    }

    // --- Library Actions ---

    fun setLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun setLibrarySearchQuery(query: String) {
        _librarySearchQuery.value = query
    }

    fun importLocalFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isImporting.value = true
            val result = musicRepository.importLocalAudioUris(uris)
            _isImporting.value = false
            val msg = buildString {
                if (result.importedCount > 0) append("Imported ${result.importedCount} track(s) with parsed metadata")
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
                    "Scanned folder: imported ${result.importedCount} audio file(s)"
                } else {
                    "No new audio files found in selected folder"
                }
            )
        }
    }

    fun toggleFavorite(track: TrackEntity) {
        viewModelScope.launch {
            musicRepository.toggleFavorite(track)
            playbackController.onTrackUpdated(track.copy(isFavorite = !track.isFavorite))
        }
    }

    fun deleteTrack(track: TrackEntity) {
        viewModelScope.launch {
            musicRepository.deleteTrack(track)
            showSnackbar("Removed \"${track.title}\" from library")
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
                showSnackbar("Updated metadata for \"${updated.title}\"")
            }
        }
    }

    // --- Playlist Actions ---

    fun openPlaylist(playlistId: Long?) {
        _selectedPlaylistId.value = playlistId
    }

    fun createPlaylist(name: String, description: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            musicRepository.createPlaylist(name, description)
            showSnackbar("Created playlist \"${name.trim()}\"")
        }
    }

    fun createPlaylistAndAddTrack(name: String, track: TrackEntity) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val playlistId = musicRepository.createPlaylist(name, "")
            musicRepository.addTrackToPlaylist(playlistId, track.id)
            showSnackbar("Created \"${name.trim()}\" and added \"${track.title}\"")
        }
    }

    fun renamePlaylist(playlistId: Long, name: String, description: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            musicRepository.renamePlaylist(playlistId, name, description)
            showSnackbar("Updated playlist \"${name.trim()}\"")
        }
    }

    fun deletePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            if (_selectedPlaylistId.value == playlist.id) {
                _selectedPlaylistId.value = null
            }
            musicRepository.deletePlaylist(playlist.id)
            showSnackbar("Deleted playlist \"${playlist.name}\"")
        }
    }

    fun addTrackToPlaylist(playlistId: Long, playlistName: String, track: TrackEntity) {
        viewModelScope.launch {
            musicRepository.addTrackToPlaylist(playlistId, track.id)
            showSnackbar("Added \"${track.title}\" to $playlistName")
        }
    }

    fun removeTrackFromPlaylist(playlistId: Long, track: TrackEntity) {
        viewModelScope.launch {
            musicRepository.removeTrackFromPlaylist(playlistId, track.id)
            showSnackbar("Removed \"${track.title}\" from playlist")
        }
    }

    fun movePlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            musicRepository.reorderPlaylistTrack(playlistId, fromIndex, toIndex)
        }
    }

    // --- Spotify Discovery & Local Cover Matcher ---

    fun setSpotifyQuery(query: String) {
        _spotifyQuery.value = query
    }

    fun searchSpotify(query: String = _spotifyQuery.value) {
        val cleaned = query.trim()
        _spotifyQuery.value = cleaned
        if (cleaned.isBlank()) {
            _spotifySearchState.value = UiLoadState.Idle
            return
        }
        viewModelScope.launch {
            _spotifySearchState.value = UiLoadState.Loading
            val result = spotifyRepository.searchCatalog(cleaned)
            _spotifySearchState.value = result.fold(
                onSuccess = { UiLoadState.Success(it) },
                onFailure = { UiLoadState.Error(it.localizedMessage ?: "Spotify search failed") }
            )
        }
    }

    fun openSpotifyArtist(artistId: String) {
        viewModelScope.launch {
            _spotifyAlbumDetail.value = UiLoadState.Idle
            _spotifyArtistDetail.value = UiLoadState.Loading
            val result = spotifyRepository.getArtistProfile(artistId)
            _spotifyArtistDetail.value = result.fold(
                onSuccess = { UiLoadState.Success(it) },
                onFailure = { UiLoadState.Error(it.localizedMessage ?: "Failed loading artist profile") }
            )
        }
    }

    fun openSpotifyAlbum(albumId: String) {
        viewModelScope.launch {
            _spotifyAlbumDetail.value = UiLoadState.Loading
            val result = spotifyRepository.getAlbumDetail(albumId)
            _spotifyAlbumDetail.value = result.fold(
                onSuccess = { UiLoadState.Success(it) },
                onFailure = { UiLoadState.Error(it.localizedMessage ?: "Failed loading album") }
            )
        }
    }

    fun closeSpotifyAlbum() {
        _spotifyAlbumDetail.value = UiLoadState.Idle
    }

    fun closeSpotifyArtist() {
        _spotifyArtistDetail.value = UiLoadState.Idle
    }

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
        if (!isSpotifyConfigured) {
            _spotifyMatchResults.value = UiLoadState.Error(
                "Deploy backend/spotify-proxy and configure SPOTIFY_PROXY_BASE_URL to fetch Spotify covers."
            )
            return
        }
        viewModelScope.launch {
            _spotifyMatchResults.value = UiLoadState.Loading
            val result = spotifyRepository.searchTracksOnly(query, limit = 8)
            _spotifyMatchResults.value = result.fold(
                onSuccess = { UiLoadState.Success(it) },
                onFailure = { UiLoadState.Error(it.localizedMessage ?: "Spotify search failed") }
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
            showSnackbar("Applied Spotify cover art & tags to \"${spotifyTrack.title}\"")
        }
    }

    // --- YouTube Search & Downloads ---

    fun setYtQuery(query: String) {
        _ytQuery.value = query
    }

    fun searchYouTube(query: String = _ytQuery.value) {
        val cleaned = query.trim()
        _ytQuery.value = cleaned
        if (cleaned.isBlank()) {
            _ytSearchState.value = UiLoadState.Idle
            return
        }
        viewModelScope.launch {
            _ytSearchState.value = UiLoadState.Loading
            val result = ytRepository.searchYouTube(cleaned)
            _ytSearchState.value = result.fold(
                onSuccess = { UiLoadState.Success(it) },
                onFailure = { UiLoadState.Error(it.localizedMessage ?: "YouTube search failed") }
            )
        }
    }

    fun downloadFromYouTube(result: YtSearchResult) {
        downloadManager.enqueueFromYouTube(result)
        showSnackbar("Downloading \"${result.title}\" with automatic Spotify cover lookup")
    }

    fun downloadFromSpotifyTrack(track: SpotifyTrackItem) {
        downloadManager.enqueueFromSpotifyTrack(track)
        showSnackbar("Downloading \"${track.title}\" with official Spotify cover art")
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
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return PulseDeckViewModel(container) as T
                }
            }
    }
}
