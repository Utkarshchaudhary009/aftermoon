package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.DownloadStatus
import com.example.data.local.PlaylistEntity
import com.example.data.local.TrackEntity
import com.example.ui.auth.signOutUser
import com.example.ui.components.AddTrackToPlaylistSheet
import com.example.ui.components.AlbumTracklistSheet
import com.example.ui.components.DownloadsModalSheet
import com.example.ui.components.EditTrackMetadataDialog
import com.example.ui.components.FullScreenNowPlayingSheet
import com.example.ui.components.InAppLyricsBrowserOverlay
import com.example.ui.components.MatchCoverSheet
import com.example.ui.components.MiniPlayerBar
import com.example.ui.screens.ArtistDetailScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlaylistDetailScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.UnifiedSearchOverlay
import com.example.ui.viewmodel.AfterLifeViewModel

@Composable
fun AfterLifeApp(
    viewModel: AfterLifeViewModel,
    isSignedIn: Boolean,
    userDisplayName: String,
    userEmail: String?,
    openNowPlayingOnLaunch: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val snackbarHostState = remember { SnackbarHostState() }

    val allTracks by viewModel.allTracks.collectAsStateWithLifecycle()
    val filteredTracks by viewModel.filteredTracks.collectAsStateWithLifecycle()
    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()

    val playlists by viewModel.playlistSummaries.collectAsStateWithLifecycle()
    val libraryArtists by viewModel.libraryArtists.collectAsStateWithLifecycle()
    val artistAvatarUrls by viewModel.artistAvatarUrls.collectAsStateWithLifecycle()
    val homeDiscoveryState by viewModel.homeDiscoveryState.collectAsStateWithLifecycle()
    val suggestedPlaylists by viewModel.suggestedPlaylists.collectAsStateWithLifecycle()
    val userTasteProfile by viewModel.userTasteProfile.collectAsStateWithLifecycle()
    val selectedArtistName by viewModel.selectedArtistName.collectAsStateWithLifecycle()
    val selectedArtistTracks by viewModel.selectedArtistTracks.collectAsStateWithLifecycle()
    val artistProfileState by viewModel.artistProfileState.collectAsStateWithLifecycle()
    val selectedAlbum by viewModel.selectedAlbum.collectAsStateWithLifecycle()
    val albumTracksState by viewModel.albumTracksState.collectAsStateWithLifecycle()
    val selectedPlaylist by viewModel.selectedPlaylist.collectAsStateWithLifecycle()
    val selectedPlaylistTracks by viewModel.selectedPlaylistTracks.collectAsStateWithLifecycle()
    val selectedSuggestedPlaylist by viewModel.selectedSuggestedPlaylist.collectAsStateWithLifecycle()

    val unifiedSearchQuery by viewModel.unifiedSearchQuery.collectAsStateWithLifecycle()
    val localSearchMatches by viewModel.localSearchMatches.collectAsStateWithLifecycle()
    val localPlaylistSearchMatches by viewModel.localPlaylistSearchMatches.collectAsStateWithLifecycle()
    val localArtistSearchMatches by viewModel.localArtistSearchMatches.collectAsStateWithLifecycle()
    val onlineSearchState by viewModel.onlineSearchState.collectAsStateWithLifecycle()

    val cloudProfileState by viewModel.cloudProfileState.collectAsStateWithLifecycle()
    val cloudPlaylistsState by viewModel.cloudPlaylistsState.collectAsStateWithLifecycle()
    val cloudTracksState by viewModel.cloudTracksState.collectAsStateWithLifecycle()
    val isCloudSyncing by viewModel.isCloudSyncing.collectAsStateWithLifecycle()
    val cloudSyncStatus by viewModel.cloudSyncStatus.collectAsStateWithLifecycle()

    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle()

    val matchingTrack by viewModel.matchingTrack.collectAsStateWithLifecycle()
    val coverMatchResults by viewModel.coverMatchResults.collectAsStateWithLifecycle()
    val lyricsBrowserTarget by viewModel.lyricsBrowserTarget.collectAsStateWithLifecycle()
    val isFetchingLyrics by viewModel.isFetchingLyrics.collectAsStateWithLifecycle()

    val downloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
    val imageCacheSizeLabel by viewModel.imageCacheSizeLabel.collectAsStateWithLifecycle()
    val memorySnapshot by viewModel.memorySnapshot.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val artistFallbackCover = remember(selectedArtistTracks, selectedArtistName, artistAvatarUrls) {
        selectedArtistName?.let { artistAvatarUrls[it] }
            ?: selectedArtistTracks
                .asSequence()
                .mapNotNull { it.coverArtPath?.takeIf(String::isNotBlank) }
                .firstOrNull()
    }

    var isSearchOpen by rememberSaveable { mutableStateOf(false) }
    var isDownloadsSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isSettingsOpen by rememberSaveable { mutableStateOf(false) }
    var nowPlayingExpanded by rememberSaveable { mutableStateOf(openNowPlayingOnLaunch) }
    var trackForPlaylistSheet by remember { mutableStateOf<TrackEntity?>(null) }
    var trackForEditDialog by remember { mutableStateOf<TrackEntity?>(null) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris -> viewModel.importLocalFiles(uris) }
    )
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri -> viewModel.importLocalFolder(uri) }
    )
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            if (granted) viewModel.scanDeviceAudio() else viewModel.notifyAudioPermissionDenied()
        }
    )
    val triggerDeviceScan: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                viewModel.scanDeviceAudio()
            } else {
                audioPermissionLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO)
            }
        } else {
            folderPicker.launch(null)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { /* Graceful fallback: Media3 playback continues regardless */ }
    )
    val ensureNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(openNowPlayingOnLaunch) {
        if (openNowPlayingOnLaunch && playbackState.currentTrack != null) {
            nowPlayingExpanded = true
        }
    }

    LaunchedEffect(isSettingsOpen) {
        if (isSettingsOpen) {
            viewModel.refreshImageCacheSize()
        }
    }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeSnackbar()
    }

    LaunchedEffect(playbackState.errorMessage) {
        val err = playbackState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(err)
        viewModel.playbackController.clearError()
    }

    val activeDownloadCount = remember(downloadTasks) {
        downloadTasks.count {
            it.status in setOf(
                DownloadStatus.QUEUED,
                DownloadStatus.RESOLVING,
                DownloadStatus.DOWNLOADING,
                DownloadStatus.TAGGING
            )
        }
    }
    val failedDownloadCount = remember(downloadTasks) {
        downloadTasks.count { it.status == DownloadStatus.FAILED }
    }

    val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                AnimatedVisibility(visible = playbackState.currentTrack != null) {
                    MiniPlayerBar(
                        playbackState = playbackState,
                        onExpand = { nowPlayingExpanded = true },
                        onTogglePlayPause = {
                            ensureNotificationPermission()
                            viewModel.playbackController.togglePlayPause()
                        },
                        onSkipNext = { viewModel.playbackController.skipToNext() },
                        onSkipPrevious = { viewModel.playbackController.skipToPrevious() },
                        onToggleFavorite = { viewModel.toggleFavorite(it) }
                    )
                }
            }
        ) { innerPadding ->
            val contentBottomPadding = PaddingValues(
                bottom = if (playbackState.currentTrack != null) {
                    innerPadding.calculateBottomPadding()
                } else {
                    navBarBottomInset
                }
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                ) {
                    LibraryScreen(
                        allTracksCount = allTracks.size,
                        tracks = filteredTracks,
                        playlists = playlists,
                        artists = libraryArtists,
                        artistAvatarUrls = artistAvatarUrls,
                        homeDiscoveryState = homeDiscoveryState,
                        suggestedPlaylists = suggestedPlaylists,
                        downloadTasks = downloadTasks,
                        filter = libraryFilter,
                        isImporting = isImporting,
                        isSignedIn = isSignedIn,
                        userDisplayName = userDisplayName,
                        activeDownloadCount = activeDownloadCount,
                        failedDownloadCount = failedDownloadCount,
                        playbackState = playbackState,
                        onFilterChange = viewModel::setLibraryFilter,
                        onRefreshHomeFeed = viewModel::refreshHomeFeed,
                        onStreamOnlineTrack = { track, queue ->
                            ensureNotificationPermission()
                            viewModel.streamOnlineTrack(track, queue)
                        },
                        onDownloadOnlineTrack = viewModel::downloadOnlineTrack,
                        onOpenSearch = { isSearchOpen = true },
                        onOpenDownloadsSheet = { isDownloadsSheetOpen = true },
                        onOpenSettings = { isSettingsOpen = true },
                        onTriggerDeviceScan = triggerDeviceScan,
                        onScanDeviceAudio = viewModel::scanDeviceAudio,
                        onPlayTrackAt = { list, idx, shuffle ->
                            ensureNotificationPermission()
                            viewModel.playbackController.setPlaybackSourceContext("library")
                            viewModel.playbackController.playTracks(list, idx, shuffle)
                            viewModel.recordTrackPlay()
                        },
                        onToggleFavorite = viewModel::toggleFavorite,
                        onPlayNext = viewModel.playbackController::playNextInQueue,
                        onAddToQueue = viewModel.playbackController::addToQueue,
                        onAddToPlaylist = { trackForPlaylistSheet = it },
                        onMatchSpotifyCover = viewModel::openCoverMatcherForTrack,
                        onSearchLyrics = viewModel::openLyricsBrowserForTrack,
                        onEditMetadata = { trackForEditDialog = it },
                        onExportTrackToPublicMusic = viewModel::exportTrackToPublicMusic,
                        onDeleteTrack = viewModel::deleteTrack,
                        onOpenPlaylist = { id ->
                            ensureNotificationPermission()
                            viewModel.openPlaylist(id, playRandomTrack = true)
                        },
                        onOpenSuggestedMix = { mix ->
                            ensureNotificationPermission()
                            viewModel.openSuggestedMix(mix)
                        },
                        onOpenRecommendedPlaylist = viewModel::openRecommendedPlaylist,
                        onCreatePlaylist = viewModel::createPlaylist,
                        onRenamePlaylist = viewModel::renamePlaylist,
                        onDeletePlaylist = viewModel::deletePlaylist,
                        onOpenArtist = viewModel::openArtist,
                        onResolveArtistAvatar = viewModel::ensureArtistAvatar,
                        bottomInsetPadding = contentBottomPadding
                    )
                }

                val openPlaylist = selectedPlaylist
                AnimatedVisibility(
                    visible = openPlaylist != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    if (openPlaylist != null) {
                        PlaylistDetailScreen(
                            playlist = openPlaylist,
                            tracks = selectedPlaylistTracks,
                            allLibraryTracks = allTracks,
                            playbackState = playbackState,
                            onBack = { viewModel.openPlaylist(null, playRandomTrack = false) },
                            onRenamePlaylist = viewModel::renamePlaylist,
                            onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                            onRemoveTrackFromPlaylist = viewModel::removeTrackFromPlaylist,
                            onMoveTrack = viewModel::movePlaylistTrack,
                            onPlayTracks = { list, idx, shuffle ->
                                ensureNotificationPermission()
                                viewModel.playbackController.playTracks(list, idx, shuffle)
                                viewModel.recordTrackPlay()
                            },
                            onSmartShuffle = { playlistId, list ->
                                ensureNotificationPermission()
                                viewModel.smartShufflePlaylist(playlistId, list)
                            },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onMatchSpotifyCover = viewModel::openCoverMatcherForTrack,
                            bottomInsetPadding = contentBottomPadding
                        )
                    }
                }

                val openMix = selectedSuggestedPlaylist
                AnimatedVisibility(
                    visible = openMix != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    if (openMix != null) {
                        val syntheticMixId = -(kotlin.math.abs(openMix.id.hashCode()).toLong().coerceAtLeast(1L))
                        val mixEntity = remember(openMix.id, openMix.title, openMix.subtitle) {
                            PlaylistEntity(
                                id = syntheticMixId,
                                name = openMix.title,
                                description = openMix.subtitle
                            )
                        }
                        PlaylistDetailScreen(
                            playlist = mixEntity,
                            tracks = openMix.tracks,
                            allLibraryTracks = allTracks,
                            playbackState = playbackState,
                            onBack = viewModel::closeSuggestedMix,
                            onRenamePlaylist = { _, _, _ -> },
                            onAddTrackToPlaylist = { _, _, _ -> },
                            onRemoveTrackFromPlaylist = { _, _ -> },
                            onMoveTrack = { _, _, _ -> },
                            onPlayTracks = { list, idx, shuffle ->
                                ensureNotificationPermission()
                                viewModel.playbackController.playTracks(list, idx, shuffle)
                                viewModel.recordTrackPlay()
                            },
                            onSmartShuffle = { playlistId, list ->
                                ensureNotificationPermission()
                                viewModel.smartShufflePlaylist(playlistId, list)
                            },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onMatchSpotifyCover = viewModel::openCoverMatcherForTrack,
                            isEditable = false,
                            headerLabel = "Mix",
                            bottomInsetPadding = contentBottomPadding
                        )
                    }
                }

                val openArtist = selectedArtistName
                AnimatedVisibility(
                    visible = openArtist != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    if (openArtist != null) {
                        ArtistDetailScreen(
                            artistName = openArtist,
                            localTracks = selectedArtistTracks,
                            allLibraryTracks = allTracks,
                            profileState = artistProfileState,
                            fallbackCoverPath = artistFallbackCover,
                            downloadTasks = downloadTasks,
                            playbackState = playbackState,
                            onBack = viewModel::closeArtist,
                            onRefreshProfile = viewModel::refreshArtistProfile,
                            onPlayLocalTracks = { list, idx, shuffle ->
                                ensureNotificationPermission()
                                viewModel.playbackController.setPlaybackSourceContext("artist")
                                viewModel.playbackController.playTracks(list, idx, shuffle)
                                viewModel.recordTrackPlay()
                            },
                            onStreamOnlineTrack = { track, queue ->
                                ensureNotificationPermission()
                                viewModel.streamOnlineTrack(track, queue)
                            },
                            onDownloadOnlineTrack = viewModel::downloadOnlineTrack,
                            onOpenAlbum = viewModel::openAlbum,
                            onOpenSimilarArtist = viewModel::openArtist,
                            onOpenDownloadsSheet = { isDownloadsSheetOpen = true },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onPlayNext = viewModel.playbackController::playNextInQueue,
                            onAddToQueue = viewModel.playbackController::addToQueue,
                            onAddToPlaylist = { trackForPlaylistSheet = it },
                            onMatchSpotifyCover = viewModel::openCoverMatcherForTrack,
                            onSearchLyrics = viewModel::openLyricsBrowserForTrack,
                            onEditMetadata = { trackForEditDialog = it },
                            onDeleteTrack = viewModel::deleteTrack,
                            bottomInsetPadding = contentBottomPadding
                        )
                    }
                }

                AnimatedVisibility(
                    visible = isSearchOpen,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    UnifiedSearchOverlay(
                        query = unifiedSearchQuery,
                        recentSearches = appSettings.recentSearches,
                        localMatches = localSearchMatches,
                        localPlaylistMatches = localPlaylistSearchMatches,
                        localArtistMatches = localArtistSearchMatches,
                        artistAvatarUrls = artistAvatarUrls,
                        allLibraryTracks = allTracks,
                        onlineState = onlineSearchState,
                        downloadTasks = downloadTasks,
                        playbackState = playbackState,
                        tasteProfile = userTasteProfile,
                        onQueryChange = viewModel::setUnifiedSearchQuery,
                        onSubmitSearch = viewModel::submitUnifiedSearch,
                        onSelectSearchSuggestion = viewModel::selectSearchSuggestion,
                        onRecordRecentSearch = viewModel::recordRecentSearch,
                        onRemoveRecentSearch = viewModel::removeRecentSearch,
                        onClearRecentSearches = viewModel::clearRecentSearches,
                        onClearQuery = viewModel::clearUnifiedSearch,
                        onClose = {
                            isSearchOpen = false
                            viewModel.clearUnifiedSearch()
                        },
                        onPlayLocalTracks = { list, idx ->
                            ensureNotificationPermission()
                            viewModel.playbackController.setPlaybackSourceContext("search")
                            viewModel.playbackController.playTracks(list, idx, null)
                            viewModel.recordTrackPlay()
                        },
                        onStreamOnlineTrack = { track, queue ->
                            ensureNotificationPermission()
                            viewModel.streamOnlineTrack(track, queue)
                        },
                        onToggleFavorite = viewModel::toggleFavorite,
                        onPlayNext = viewModel.playbackController::playNextInQueue,
                        onAddToQueue = viewModel.playbackController::addToQueue,
                        onAddToPlaylist = { trackForPlaylistSheet = it },
                        onMatchSpotifyCover = viewModel::openCoverMatcherForTrack,
                        onSearchLyrics = viewModel::openLyricsBrowserForTrack,
                        onOpenArtist = { artistName ->
                            isSearchOpen = false
                            viewModel.clearUnifiedSearch()
                            viewModel.openArtist(artistName)
                        },
                        onOpenPlaylist = { playlistId ->
                            isSearchOpen = false
                            viewModel.clearUnifiedSearch()
                            ensureNotificationPermission()
                            viewModel.openPlaylist(playlistId, playRandomTrack = true)
                        },
                        onOpenOnlineAlbum = { album ->
                            viewModel.openAlbum(album)
                        },
                        onOpenOnlinePlaylist = { playlist ->
                            viewModel.openOnlinePlaylist(playlist)
                        },
                        onEditMetadata = { trackForEditDialog = it },
                        onDeleteTrack = viewModel::deleteTrack,
                        onDownloadOnlineTrack = viewModel::downloadOnlineTrack,
                        onOpenDownloadsSheet = { isDownloadsSheetOpen = true },
                        bottomInsetPadding = contentBottomPadding
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = isSettingsOpen,
            enter = slideInHorizontally(initialOffsetX = { it / 3 }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it / 3 }) + fadeOut()
        ) {
            SettingsScreen(
                isSignedIn = isSignedIn,
                userDisplayName = userDisplayName,
                userEmail = userEmail,
                profileState = cloudProfileState,
                cloudPlaylistsState = cloudPlaylistsState,
                cloudTracksState = cloudTracksState,
                localTracks = allTracks,
                localPlaylistCount = playlists.size,
                isSyncing = isCloudSyncing,
                syncSummary = cloudSyncStatus.lastSummary,
                themeMode = appSettings.themeMode,
                sleepTimerRemainingMs = playbackState.sleepTimerRemainingMs,
                gaplessPlayback = playbackState.gaplessPlayback,
                crossfadeSeconds = playbackState.crossfadeSeconds,
                autoDownloadMode = appSettings.autoDownloadMode,
                downloadDirectoryPath = viewModel.downloadDirectoryPath,
                recommendationApiBaseUrl = appSettings.recommendationApiBaseUrl,
                filterLocalRecordings = appSettings.filterLocalRecordings,
                minTrackDurationSeconds = appSettings.minTrackDurationSeconds,
                imageCacheSizeLabel = imageCacheSizeLabel,
                memorySnapshot = memorySnapshot,
                tasteProfile = userTasteProfile,
                onBack = { isSettingsOpen = false },
                onSyncNow = viewModel::syncLibraryToCloud,
                onRestoreCloudTrack = { cloudTrack ->
                    viewModel.restoreCloudTrack(cloudTrack)
                    isSettingsOpen = false
                    isDownloadsSheetOpen = true
                },
                onRestoreAllCloudTracks = { missingTracks ->
                    viewModel.restoreAllMissingCloudTracks(missingTracks)
                    isSettingsOpen = false
                    isDownloadsSheetOpen = true
                },
                onSignOut = {
                    signOutUser(credentialManager = credentialManager, scope = scope)
                },
                onOpenArtist = { artistName ->
                    isSettingsOpen = false
                    viewModel.openArtist(artistName)
                },
                onResetTasteHistory = viewModel::resetTasteHistory,
                onThemeModeChange = viewModel::setThemeMode,
                onSetSleepTimer = viewModel.playbackController::setSleepTimerMinutes,
                onGaplessPlaybackChange = viewModel::setGaplessPlayback,
                onCrossfadeSecondsChange = viewModel::setCrossfadeSeconds,
                onAutoDownloadModeChange = viewModel::setAutoDownloadMode,
                onRecommendationApiBaseUrlChange = viewModel::setRecommendationApiBaseUrl,
                onFilterLocalRecordingsChange = viewModel::setFilterLocalRecordings,
                onMinTrackDurationChange = viewModel::setMinTrackDurationSeconds,
                onCleanupRecordings = viewModel::cleanupLocalRecordingsNow,
                onClearImageCache = viewModel::clearImageCache,
                onRefreshMemory = viewModel::refreshMemorySnapshot,
                onTrimMemoryCaches = viewModel::trimMemoryCaches,
                onScanDeviceAudio = {
                    isSettingsOpen = false
                    triggerDeviceScan()
                },
                onImportFiles = {
                    isSettingsOpen = false
                    filePicker.launch(arrayOf("audio/*", "application/ogg", "application/x-flac"))
                },
                onImportFolder = {
                    isSettingsOpen = false
                    folderPicker.launch(null)
                }
            )
        }

        AnimatedVisibility(
            visible = nowPlayingExpanded && playbackState.currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it })
        ) {
            FullScreenNowPlayingSheet(
                playbackState = playbackState,
                isFetchingLyrics = isFetchingLyrics,
                onDismiss = { nowPlayingExpanded = false },
                onTogglePlayPause = {
                    ensureNotificationPermission()
                    viewModel.playbackController.togglePlayPause()
                },
                onSkipNext = viewModel.playbackController::skipToNext,
                onSkipPrevious = viewModel.playbackController::skipToPrevious,
                onSeekTo = viewModel.playbackController::seekTo,
                onToggleShuffle = viewModel.playbackController::toggleShuffle,
                onCycleRepeat = viewModel.playbackController::cycleRepeatMode,
                onToggleFavorite = viewModel::toggleFavorite,
                onChangeSpeed = viewModel.playbackController::setPlaybackSpeed,
                onSetSleepTimer = viewModel.playbackController::setSleepTimerMinutes,
                onMatchSpotifyCover = { track ->
                    viewModel.openCoverMatcherForTrack(track)
                },
                onOpenArtist = { artistName ->
                    nowPlayingExpanded = false
                    viewModel.openArtist(artistName)
                },
                onEnsureEmbeddedLyrics = viewModel::ensureEmbeddedLyricsLoaded,
                onAutoFetchLyrics = viewModel::autoFetchLyricsForTrack,
                onOpenLyricsBrowser = viewModel::openLyricsBrowserForTrack,
                onSaveManualLyrics = viewModel::saveLyricsForTrack,
                onJumpToQueueIndex = viewModel.playbackController::jumpToQueueIndex,
                onRemoveFromQueue = viewModel.playbackController::removeFromQueue
            )
        }

        val activeLyricsTarget = lyricsBrowserTarget
        AnimatedVisibility(
            visible = activeLyricsTarget != null,
            enter = slideInVertically(initialOffsetY = { it / 3 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 3 }) + fadeOut()
        ) {
            if (activeLyricsTarget != null) {
                InAppLyricsBrowserOverlay(
                    target = activeLyricsTarget,
                    isFetchingLyrics = isFetchingLyrics,
                    onClose = viewModel::closeLyricsBrowser,
                    onAutoFetch = { viewModel.autoFetchLyricsForTarget(activeLyricsTarget) },
                    onSaveLyrics = { text -> viewModel.saveLyricsForTarget(activeLyricsTarget, text) }
                )
            }
        }
    }

    if (isDownloadsSheetOpen) {
        DownloadsModalSheet(
            tasks = downloadTasks,
            downloadDirectoryPath = viewModel.downloadDirectoryPath,
            onDismiss = { isDownloadsSheetOpen = false },
            onCancel = viewModel::cancelDownload,
            onRetry = viewModel::retryDownload,
            onDelete = viewModel::deleteDownloadTask,
            onClearCompleted = viewModel::clearCompletedDownloads,
            onAddLyrics = { task ->
                isDownloadsSheetOpen = false
                viewModel.openLyricsBrowserForDownload(task)
            },
            onExportCompletedTask = viewModel::exportDownloadTaskToPublicMusic
        )
    }

    trackForPlaylistSheet?.let { track ->
        AddTrackToPlaylistSheet(
            track = track,
            playlists = playlists,
            onDismiss = { trackForPlaylistSheet = null },
            onSelectPlaylist = { playlistId, playlistName ->
                viewModel.addTrackToPlaylist(playlistId, playlistName, track)
            },
            onCreateAndAdd = { newName ->
                viewModel.createPlaylistAndAddTrack(newName, track)
            }
        )
    }

    trackForEditDialog?.let { track ->
        EditTrackMetadataDialog(
            track = track,
            onDismiss = { trackForEditDialog = null },
            onSave = { title, artist, album, year ->
                viewModel.updateTrackDetails(track, title, artist, album, year)
                trackForEditDialog = null
            }
        )
    }

    matchingTrack?.let { track ->
        MatchCoverSheet(
            track = track,
            matchState = coverMatchResults,
            onSearch = viewModel::searchCoverMatches,
            onApplyMatch = { candidate -> viewModel.applyCoverMatchToTrack(track, candidate) },
            onDismiss = viewModel::closeCoverMatcher
        )
    }

    selectedAlbum?.let { album ->
        AlbumTracklistSheet(
            album = album,
            tracksState = albumTracksState,
            allLibraryTracks = allTracks,
            downloadTasks = downloadTasks,
            playbackState = playbackState,
            onDismiss = viewModel::closeAlbum,
            onRetry = viewModel::retrySelectedAlbum,
            onPlayLocalTrack = { track ->
                ensureNotificationPermission()
                viewModel.playbackController.playTracks(listOf(track), 0, false)
                viewModel.recordTrackPlay()
            },
            onStreamOnlineTrack = { track, queue ->
                ensureNotificationPermission()
                viewModel.streamOnlineTrack(track, queue)
            },
            onDownloadOnlineTrack = viewModel::downloadOnlineTrack,
            onOpenDownloadsSheet = {
                viewModel.closeAlbum()
                isDownloadsSheetOpen = true
            }
        )
    }
}
