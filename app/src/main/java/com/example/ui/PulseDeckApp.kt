package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.DownloadStatus
import com.example.data.local.TrackEntity
import com.example.ui.components.AddTrackToPlaylistSheet
import com.example.ui.components.EditTrackMetadataDialog
import com.example.ui.components.FullScreenNowPlayingSheet
import com.example.ui.components.MatchSpotifyCoverSheet
import com.example.ui.components.MiniPlayerBar
import com.example.ui.screens.DiscoverScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlaylistsScreen
import com.example.ui.viewmodel.PulseDeckViewModel

private enum class AppDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    LIBRARY("library", R.string.nav_library, Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic),
    PLAYLISTS("playlists", R.string.nav_playlists, Icons.AutoMirrored.Filled.QueueMusic, Icons.AutoMirrored.Outlined.QueueMusic),
    DISCOVER("discover", R.string.nav_discover, Icons.Filled.Explore, Icons.Outlined.Explore),
    DOWNLOADS("downloads", R.string.nav_downloads, Icons.Filled.Download, Icons.Outlined.Download)
}

@Composable
fun PulseDeckApp(
    viewModel: PulseDeckViewModel,
    openNowPlayingOnLaunch: Boolean = false
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val allTracks by viewModel.allTracks.collectAsStateWithLifecycle()
    val filteredTracks by viewModel.filteredTracks.collectAsStateWithLifecycle()
    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()
    val librarySearch by viewModel.librarySearchQuery.collectAsStateWithLifecycle()
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()

    val playlists by viewModel.playlistSummaries.collectAsStateWithLifecycle()
    val selectedPlaylist by viewModel.selectedPlaylist.collectAsStateWithLifecycle()
    val selectedPlaylistTracks by viewModel.selectedPlaylistTracks.collectAsStateWithLifecycle()

    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()

    val spotifyQuery by viewModel.spotifyQuery.collectAsStateWithLifecycle()
    val spotifySearchState by viewModel.spotifySearchState.collectAsStateWithLifecycle()
    val spotifyAlbumDetail by viewModel.spotifyAlbumDetail.collectAsStateWithLifecycle()
    val spotifyArtistDetail by viewModel.spotifyArtistDetail.collectAsStateWithLifecycle()

    val matchingTrack by viewModel.matchingTrack.collectAsStateWithLifecycle()
    val spotifyMatchResults by viewModel.spotifyMatchResults.collectAsStateWithLifecycle()

    val ytQuery by viewModel.ytQuery.collectAsStateWithLifecycle()
    val ytSearchState by viewModel.ytSearchState.collectAsStateWithLifecycle()
    val downloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()

    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    var currentDestination by rememberSaveable { mutableStateOf(AppDestination.LIBRARY) }
    var nowPlayingExpanded by rememberSaveable { mutableStateOf(openNowPlayingOnLaunch) }
    var trackForPlaylistSheet by remember { mutableStateOf<TrackEntity?>(null) }
    var trackForEditDialog by remember { mutableStateOf<TrackEntity?>(null) }

    // Request POST_NOTIFICATIONS runtime permission on Android 13+ so persistent media controls show reliably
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

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val useNavRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavRail) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    AppDestination.entries.forEach { dest ->
                        val selected = currentDestination == dest
                        NavigationRailItem(
                            selected = selected,
                            onClick = { currentDestination = dest },
                            icon = {
                                NavIconWithBadge(
                                    icon = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = stringResource(dest.labelRes),
                                    badgeCount = if (dest == AppDestination.DOWNLOADS) activeDownloadCount else 0
                                )
                            },
                            label = { Text(stringResource(dest.labelRes)) },
                            modifier = Modifier.testTag("nav_${dest.route}")
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                contentWindowInsets = WindowInsets(0),
                bottomBar = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        AnimatedVisibility(visible = playbackState.currentTrack != null) {
                            MiniPlayerBar(
                                playbackState = playbackState,
                                onExpand = { nowPlayingExpanded = true },
                                onTogglePlayPause = {
                                    ensureNotificationPermission()
                                    viewModel.playbackController.togglePlayPause()
                                },
                                onSkipNext = { viewModel.playbackController.skipToNext() },
                                onToggleFavorite = { viewModel.toggleFavorite(it) },
                                modifier = if (useNavRail) Modifier.navigationBarsPadding() else Modifier
                            )
                        }

                        if (!useNavRail) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface,
                                windowInsets = WindowInsets.navigationBars
                            ) {
                                AppDestination.entries.forEach { dest ->
                                    val selected = currentDestination == dest
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { currentDestination = dest },
                                        icon = {
                                            NavIconWithBadge(
                                                icon = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = stringResource(dest.labelRes),
                                                badgeCount = if (dest == AppDestination.DOWNLOADS) activeDownloadCount else 0
                                            )
                                        },
                                        label = { Text(stringResource(dest.labelRes)) },
                                        modifier = Modifier.testTag("nav_${dest.route}")
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(top = innerPadding.calculateTopPadding())
                ) {
                    val contentBottomPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding())
                    when (currentDestination) {
                        AppDestination.LIBRARY -> {
                            LibraryScreen(
                                allTracksCount = allTracks.size,
                                tracks = filteredTracks,
                                filter = libraryFilter,
                                searchQuery = librarySearch,
                                isImporting = isImporting,
                                playbackState = playbackState,
                                onFilterChange = viewModel::setLibraryFilter,
                                onSearchQueryChange = viewModel::setLibrarySearchQuery,
                                onImportFiles = viewModel::importLocalFiles,
                                onImportFolder = viewModel::importLocalFolder,
                                onPlayTrackAt = { list, idx, shuffle ->
                                    ensureNotificationPermission()
                                    viewModel.playbackController.playTracks(list, idx, shuffle)
                                },
                                onToggleFavorite = viewModel::toggleFavorite,
                                onPlayNext = viewModel.playbackController::playNextInQueue,
                                onAddToQueue = viewModel.playbackController::addToQueue,
                                onAddToPlaylist = { trackForPlaylistSheet = it },
                                onMatchSpotifyCover = viewModel::openSpotifyMatcherForTrack,
                                onEditMetadata = { trackForEditDialog = it },
                                onDeleteTrack = viewModel::deleteTrack,
                                onNavigateToDownloads = { currentDestination = AppDestination.DOWNLOADS },
                                bottomInsetPadding = contentBottomPadding
                            )
                        }

                        AppDestination.PLAYLISTS -> {
                            PlaylistsScreen(
                                playlists = playlists,
                                selectedPlaylist = selectedPlaylist,
                                selectedPlaylistTracks = selectedPlaylistTracks,
                                allLibraryTracks = allTracks,
                                playbackState = playbackState,
                                onOpenPlaylist = viewModel::openPlaylist,
                                onCreatePlaylist = viewModel::createPlaylist,
                                onRenamePlaylist = viewModel::renamePlaylist,
                                onDeletePlaylist = viewModel::deletePlaylist,
                                onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                                onRemoveTrackFromPlaylist = viewModel::removeTrackFromPlaylist,
                                onMoveTrack = viewModel::movePlaylistTrack,
                                onPlayTracks = { list, idx, shuffle ->
                                    ensureNotificationPermission()
                                    viewModel.playbackController.playTracks(list, idx, shuffle)
                                },
                                onToggleFavorite = viewModel::toggleFavorite,
                                onMatchSpotifyCover = viewModel::openSpotifyMatcherForTrack,
                                bottomInsetPadding = contentBottomPadding
                            )
                        }

                        AppDestination.DISCOVER -> {
                            DiscoverScreen(
                                isSpotifyConfigured = viewModel.isSpotifyConfigured,
                                query = spotifyQuery,
                                searchState = spotifySearchState,
                                albumDetailState = spotifyAlbumDetail,
                                artistDetailState = spotifyArtistDetail,
                                onQueryChange = viewModel::setSpotifyQuery,
                                onSearch = viewModel::searchSpotify,
                                onOpenAlbum = viewModel::openSpotifyAlbum,
                                onOpenArtist = viewModel::openSpotifyArtist,
                                onCloseAlbum = viewModel::closeSpotifyAlbum,
                                onCloseArtist = viewModel::closeSpotifyArtist,
                                onDownloadSpotifyTrack = { track ->
                                    viewModel.downloadFromSpotifyTrack(track)
                                    currentDestination = AppDestination.DOWNLOADS
                                },
                                onNavigateToDownloads = { currentDestination = AppDestination.DOWNLOADS },
                                bottomInsetPadding = contentBottomPadding
                            )
                        }

                        AppDestination.DOWNLOADS -> {
                            DownloadsScreen(
                                isSpotifyConfigured = viewModel.isSpotifyConfigured,
                                ytQuery = ytQuery,
                                ytSearchState = ytSearchState,
                                downloadTasks = downloadTasks,
                                onYtQueryChange = viewModel::setYtQuery,
                                onSearchYouTube = viewModel::searchYouTube,
                                onDownloadYouTubeResult = viewModel::downloadFromYouTube,
                                onCancelDownload = viewModel::cancelDownload,
                                onRetryDownload = viewModel::retryDownload,
                                onDeleteTask = viewModel::deleteDownloadTask,
                                onClearCompleted = viewModel::clearCompletedDownloads,
                                bottomInsetPadding = contentBottomPadding
                            )
                        }
                    }
                }
            }
        }

        // Full-Screen Now Playing Sheet Overlay
        AnimatedVisibility(
            visible = nowPlayingExpanded && playbackState.currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it })
        ) {
            FullScreenNowPlayingSheet(
                playbackState = playbackState,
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
                onJumpToQueueIndex = viewModel.playbackController::jumpToQueueIndex,
                onRemoveFromQueue = viewModel.playbackController::removeFromQueue
            )
        }
    }

    // Track Action Modals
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
        MatchSpotifyCoverSheet(
            track = track,
            matchState = spotifyMatchResults,
            onSearch = viewModel::searchSpotifyMatches,
            onApplyMatch = { candidate -> viewModel.applySpotifyMatchToTrack(track, candidate) },
            onDismiss = viewModel::closeSpotifyMatcher
        )
    }
}

@Composable
private fun NavIconWithBadge(
    icon: ImageVector,
    contentDescription: String,
    badgeCount: Int
) {
    if (badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge(containerColor = MaterialTheme.colorScheme.primary) {
                    Text(badgeCount.toString(), color = MaterialTheme.colorScheme.onPrimary)
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = contentDescription)
        }
    } else {
        Icon(imageVector = icon, contentDescription = contentDescription)
    }
}
