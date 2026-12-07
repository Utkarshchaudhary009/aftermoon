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
import com.example.data.local.TrackEntity
import com.example.data.spotify.SpotifyTrackItem
import com.example.ui.auth.signOutUser
import com.example.ui.components.AddTrackToPlaylistSheet
import com.example.ui.components.DownloadsModalSheet
import com.example.ui.components.EditTrackMetadataDialog
import com.example.ui.components.FullScreenNowPlayingSheet
import com.example.ui.components.InAppLyricsBrowserOverlay
import com.example.ui.components.InAppWebDownloadBrowserOverlay
import com.example.ui.components.MatchItunesCoverSheet
import com.example.ui.components.MiniPlayerBar
import com.example.ui.screens.ArtistDetailScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlaylistDetailScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.UnifiedSearchOverlay
import com.example.ui.viewmodel.AfterLifeViewModel
import com.example.ui.viewmodel.UiLoadState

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
    val homeFeedState by viewModel.homeFeedState.collectAsStateWithLifecycle()
    val suggestedPlaylists by viewModel.suggestedPlaylists.collectAsStateWithLifecycle()
    val selectedArtistName by viewModel.selectedArtistName.collectAsStateWithLifecycle()
    val selectedArtistTracks by viewModel.selectedArtistTracks.collectAsStateWithLifecycle()
    val artistImageState by viewModel.artistImageState.collectAsStateWithLifecycle()
    val selectedPlaylist by viewModel.selectedPlaylist.collectAsStateWithLifecycle()
    val selectedPlaylistTracks by viewModel.selectedPlaylistTracks.collectAsStateWithLifecycle()

    val unifiedSearchQuery by viewModel.unifiedSearchQuery.collectAsStateWithLifecycle()
    val localSearchMatches by viewModel.localSearchMatches.collectAsStateWithLifecycle()
    val onlineSearchState by viewModel.onlineSearchState.collectAsStateWithLifecycle()

    val cloudProfileState by viewModel.cloudProfileState.collectAsStateWithLifecycle()
    val cloudPlaylistsState by viewModel.cloudPlaylistsState.collectAsStateWithLifecycle()
    val cloudTracksState by viewModel.cloudTracksState.collectAsStateWithLifecycle()
    val isCloudSyncing by viewModel.isCloudSyncing.collectAsStateWithLifecycle()

    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle()

    val matchingTrack by viewModel.matchingTrack.collectAsStateWithLifecycle()
    val spotifyMatchResults by viewModel.spotifyMatchResults.collectAsStateWithLifecycle()
    val lyricsBrowserTarget by viewModel.lyricsBrowserTarget.collectAsStateWithLifecycle()
    val isFetchingLyrics by viewModel.isFetchingLyrics.collectAsStateWithLifecycle()

    val downloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val artistPortraitUrl = (artistImageState as? UiLoadState.Success)?.data?.imageUrl
    val artistPortraitLoading = artistImageState is UiLoadState.Loading
    val artistFallbackCover = remember(selectedArtistTracks) {
        selectedArtistTracks
            .asSequence()
            .mapNotNull { it.coverArtPath?.takeIf(String::isNotBlank) }
            .firstOrNull()
    }

    var isSearchOpen by rememberSaveable { mutableStateOf(false) }
    var isDownloadsSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isSettingsOpen by rememberSaveable { mutableStateOf(false) }
    var webBrowserQuery by rememberSaveable { mutableStateOf<String?>(null) }
    var webBrowserPresetTrack by remember { mutableStateOf<com.example.data.spotify.SpotifyTrackItem?>(null) }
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
                        homeFeedState = homeFeedState,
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
                        onDownloadItunesTrack = viewModel::downloadFromItunesTrack,
                        onOpenSearch = { isSearchOpen = true },
                        onOpenDownloadsSheet = { isDownloadsSheetOpen = true },
                        onOpenSettings = { isSettingsOpen = true },
                        onTriggerDeviceScan = triggerDeviceScan,
                        onScanDeviceAudio = viewModel::scanDeviceAudio,
                        onPlayTrackAt = { list, idx, shuffle ->
                            ensureNotificationPermission()
                            viewModel.playbackController.playTracks(list, idx, shuffle)
                            viewModel.recordTrackPlay()
                        },
                        onToggleFavorite = viewModel::toggleFavorite,
                        onPlayNext = viewModel.playbackController::playNextInQueue,
                        onAddToQueue = viewModel.playbackController::addToQueue,
                        onAddToPlaylist = { trackForPlaylistSheet = it },
                        onMatchSpotifyCover = viewModel::openSpotifyMatcherForTrack,
                        onSearchLyrics = viewModel::openLyricsBrowserForTrack,
                        onEditMetadata = { trackForEditDialog = it },
                        onDeleteTrack = viewModel::deleteTrack,
                        onOpenPlaylist = { id -> viewModel.openPlaylist(id) },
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
                            onBack = { viewModel.openPlaylist(null) },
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
                            onMatchSpotifyCover = viewModel::openSpotifyMatcherForTrack,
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
                            tracks = selectedArtistTracks,
                            remoteImageUrl = artistPortraitUrl,
                            fallbackCoverPath = artistFallbackCover,
                            imageLoading = artistPortraitLoading,
                            playbackState = playbackState,
                            onBack = viewModel::closeArtist,
                            onPlayTracks = { list, idx, shuffle ->
                                ensureNotificationPermission()
                                viewModel.playbackController.playTracks(list, idx, shuffle)
                                viewModel.recordTrackPlay()
                            },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onPlayNext = viewModel.playbackController::playNextInQueue,
                            onAddToQueue = viewModel.playbackController::addToQueue,
                            onAddToPlaylist = { trackForPlaylistSheet = it },
                            onMatchSpotifyCover = viewModel::openSpotifyMatcherForTrack,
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
                        localMatches = localSearchMatches,
                        allLibraryTracks = allTracks,
                        onlineState = onlineSearchState,
                        downloadTasks = downloadTasks,
                        playbackState = playbackState,
                        onQueryChange = viewModel::setUnifiedSearchQuery,
                        onSubmitSearch = viewModel::submitUnifiedSearch,
                        onClearQuery = viewModel::clearUnifiedSearch,
                        onClose = {
                            isSearchOpen = false
                            viewModel.clearUnifiedSearch()
                        },
                        onPlayLocalTracks = { list, idx ->
                            ensureNotificationPermission()
                            viewModel.playbackController.playTracks(list, idx, null)
                            viewModel.recordTrackPlay()
                        },
                        onToggleFavorite = viewModel::toggleFavorite,
                        onPlayNext = viewModel.playbackController::playNextInQueue,
                        onAddToQueue = viewModel.playbackController::addToQueue,
                        onAddToPlaylist = { trackForPlaylistSheet = it },
                        onMatchSpotifyCover = viewModel::openSpotifyMatcherForTrack,
                        onSearchLyrics = viewModel::openLyricsBrowserForTrack,
                        onEditMetadata = { trackForEditDialog = it },
                        onDeleteTrack = viewModel::deleteTrack,
                        onDownloadItunesTrack = viewModel::downloadFromItunesTrack,
                        onOpenDownloadsSheet = { isDownloadsSheetOpen = true },
                        onOpenWebBrowser = { queryText ->
                            webBrowserPresetTrack = null
                            webBrowserQuery = queryText
                        },
                        onOpenWebBrowserForTrack = { itunesTrack ->
                            webBrowserPresetTrack = itunesTrack
                            webBrowserQuery = "${itunesTrack.title} ${itunesTrack.artists}".trim()
                        },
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
                themeMode = appSettings.themeMode,
                sleepTimerRemainingMs = playbackState.sleepTimerRemainingMs,
                gaplessPlayback = playbackState.gaplessPlayback,
                crossfadeSeconds = playbackState.crossfadeSeconds,
                onBack = { isSettingsOpen = false },
                onSyncNow = viewModel::syncLibraryToCloud,
                onRestoreCloudTrack = { cloudTrack ->
                    viewModel.restoreCloudTrack(cloudTrack)
                    isSettingsOpen = false
                    isDownloadsSheetOpen = true
                },
                onSignOut = {
                    signOutUser(credentialManager = credentialManager, scope = scope)
                },
                onThemeModeChange = viewModel::setThemeMode,
                onSetSleepTimer = viewModel.playbackController::setSleepTimerMinutes,
                onGaplessPlaybackChange = viewModel::setGaplessPlayback,
                onCrossfadeSecondsChange = viewModel::setCrossfadeSeconds,
                onScanDeviceAudio = {
                    isSettingsOpen = false
                    triggerDeviceScan()
                },
                onImportFiles = {
                    isSettingsOpen = false
                    filePicker.launch(arrayOf("audio/*"))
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
                    viewModel.openSpotifyMatcherForTrack(track)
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
        val activeWebBrowserQuery = webBrowserQuery
        AnimatedVisibility(
            visible = activeWebBrowserQuery != null,
            enter = slideInVertically(initialOffsetY = { it / 3 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 3 }) + fadeOut()
        ) {
            if (activeWebBrowserQuery != null) {
                InAppWebDownloadBrowserOverlay(
                    initialQuery = activeWebBrowserQuery,
                    presetTrack = webBrowserPresetTrack,
                    activeDownloadCount = activeDownloadCount,
                    onClose = {
                        webBrowserQuery = null
                        webBrowserPresetTrack = null
                    },
                    onOpenDownloadsSheet = { isDownloadsSheetOpen = true },
                    onLookupItunesMatches = viewModel::lookupItunesMatchesForWebDownload,
                    onDownloadWebAudio = { url, title, artist, referer, ua, cookie, mime, preset ->
                        viewModel.downloadFromWebAudioUrl(
                            audioUrl = url,
                            title = title,
                            artist = artist,
                            refererUrl = referer,
                            userAgent = ua,
                            cookieHeader = cookie,
                            mimeType = mime,
                            presetTrack = preset
                        )
                    }
                )
            }
        }
    }

    if (isDownloadsSheetOpen) {
        DownloadsModalSheet(
            tasks = downloadTasks,
            onDismiss = { isDownloadsSheetOpen = false },
            onCancel = viewModel::cancelDownload,
            onRetry = viewModel::retryDownload,
            onDelete = viewModel::deleteDownloadTask,
            onClearCompleted = viewModel::clearCompletedDownloads,
            onAddLyrics = { task ->
                isDownloadsSheetOpen = false
                viewModel.openLyricsBrowserForDownload(task)
            },
            onOpenWebBrowser = {
                isDownloadsSheetOpen = false
                webBrowserPresetTrack = null
                webBrowserQuery = ""
            },
            onBrowseWebForTask = { task ->
                isDownloadsSheetOpen = false
                webBrowserPresetTrack = SpotifyTrackItem(
                    id = task.spotifyTrackId ?: "web_${task.id}",
                    title = task.title,
                    artists = task.artist,
                    primaryArtistId = null,
                    albumId = null,
                    albumName = task.album,
                    releaseYear = task.releaseYear,
                    durationMs = 0L,
                    popularity = 0,
                    explicit = false,
                    coverUrl = task.spotifyCoverUrl ?: task.ytThumbnailUrl,
                    spotifyUrl = null
                )
                webBrowserQuery = "${task.title} ${task.artist}".trim()
            }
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
        MatchItunesCoverSheet(
            track = track,
            matchState = spotifyMatchResults,
            onSearch = viewModel::searchSpotifyMatches,
            onApplyMatch = { candidate -> viewModel.applySpotifyMatchToTrack(track, candidate) },
            onDismiss = viewModel::closeSpotifyMatcher
        )
    }
}
