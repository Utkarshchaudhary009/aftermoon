package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.DownloadStatus
import com.example.data.local.PlaylistEntity
import com.example.data.local.TrackEntity
import com.example.data.update.AppUpdateState
import com.example.ui.auth.signOutUser
import com.example.ui.components.AddTrackToPlaylistSheet
import com.example.ui.components.AppSurfaceMode
import com.example.ui.components.EditTrackMetadataDialog
import com.example.ui.components.FloatingAcousticDock
import com.example.ui.components.FullScreenNowPlayingSheet
import com.example.ui.components.InAppLyricsBrowserOverlay
import com.example.ui.components.LandscapeFloatingMiniPlayerBar
import com.example.ui.components.LandscapeNavigationRail
import com.example.ui.components.LocalArtworkRetryEpoch
import com.example.ui.components.MatchCoverSheet
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.NotificationsModalSheet
import com.example.ui.components.OnlineCollectionDetailScreen
import com.example.ui.components.ProvideSharedShimmerClock
import com.example.ui.screens.ArtistDetailScreen
import com.example.ui.screens.ArtistOnboardingScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlaylistDetailScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.UnifiedSearchOverlay
import com.example.ui.viewmodel.AfterLifeViewModel
import com.example.util.ConnectivityObserver
import kotlinx.coroutines.launch

@Composable
fun AfterLifeApp(
    viewModel: AfterLifeViewModel,
    isSignedIn: Boolean,
    currentUserId: String? = null,
    userDisplayName: String,
    userEmail: String?,
    openNowPlayingOnLaunch: Boolean = false,
    pendingJamCode: String? = null,
    onConsumePendingJamCode: () -> Unit = {}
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
    val settledArtistAvatars by viewModel.settledArtistAvatars.collectAsStateWithLifecycle()
    val artistSpotlights by viewModel.artistSpotlights.collectAsStateWithLifecycle()
    val pendingArtistPicker by viewModel.pendingArtistPicker.collectAsStateWithLifecycle()
    val homeDiscoveryState by viewModel.homeDiscoveryState.collectAsStateWithLifecycle()
    val homeDiscoveryShelves by viewModel.homeDiscoveryShelves.collectAsStateWithLifecycle()
    val endlessDiscoveryShelves by viewModel.endlessDiscoveryShelves.collectAsStateWithLifecycle()
    val isRefreshingHomeFeed by viewModel.isRefreshingHomeFeed.collectAsStateWithLifecycle()
    val isLoadingMoreFeed by viewModel.isLoadingMoreFeed.collectAsStateWithLifecycle()
    val canLoadMoreFeed by viewModel.canLoadMoreFeed.collectAsStateWithLifecycle()
    val suggestedPlaylists by viewModel.suggestedPlaylists.collectAsStateWithLifecycle()
    val onlineMixes by viewModel.onlineMixes.collectAsStateWithLifecycle()
    val extendingShelfIds by viewModel.extendingShelfIds.collectAsStateWithLifecycle()
    val isOnboardingReady by viewModel.isOnboardingReady.collectAsStateWithLifecycle()
    val isEditingTasteArtists by viewModel.isEditingTasteArtists.collectAsStateWithLifecycle()
    val selectedOnboardingRegion by viewModel.selectedOnboardingRegion.collectAsStateWithLifecycle()
    val onboardingArtistSlots by viewModel.onboardingArtistSlots.collectAsStateWithLifecycle()
    val userTasteProfile by viewModel.userTasteProfile.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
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
    val activeTrackStatus by viewModel.activeTrackStatus.collectAsStateWithLifecycle()
    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle()
    val audioOutputState by viewModel.audioOutputState.collectAsStateWithLifecycle()
    val listeningInsights by viewModel.listeningInsights.collectAsStateWithLifecycle()
    val insightsTimeframe by viewModel.insightsTimeframe.collectAsStateWithLifecycle()

    val matchingTrack by viewModel.matchingTrack.collectAsStateWithLifecycle()
    val coverMatchResults by viewModel.coverMatchResults.collectAsStateWithLifecycle()
    val lyricsBrowserTarget by viewModel.lyricsBrowserTarget.collectAsStateWithLifecycle()
    val isFetchingLyrics by viewModel.isFetchingLyrics.collectAsStateWithLifecycle()

    val browsingDownloadTasks by viewModel.browsingDownloadTasks.collectAsStateWithLifecycle()
    val imageCacheSizeLabel by viewModel.imageCacheSizeLabel.collectAsStateWithLifecycle()
    val memorySnapshot by viewModel.memorySnapshot.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val snackbarHasInternetAction by viewModel.snackbarHasInternetAction.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val isUnmeteredWifi by viewModel.isUnmeteredWifi.collectAsStateWithLifecycle()
    val recentlyReconnected by viewModel.recentlyReconnected.collectAsStateWithLifecycle()
    val isBackupBusy by viewModel.isBackupBusy.collectAsStateWithLifecycle()
    val lastBackupStatus by viewModel.lastBackupStatus.collectAsStateWithLifecycle()
    val pendingRestoreBackupTracks by viewModel.pendingRestoreBackupTracks.collectAsStateWithLifecycle()
    val activeSignInPrompt by viewModel.activeSignInPrompt.collectAsStateWithLifecycle()
    val showLibraryProtectionCard by viewModel.showLibraryProtectionCard.collectAsStateWithLifecycle()
    val jamState by viewModel.jamState.collectAsStateWithLifecycle()
    val jamOnlineSearchState by viewModel.jamOnlineSearchState.collectAsStateWithLifecycle()
    val appUpdateInstallState by viewModel.appUpdateInstallState.collectAsStateWithLifecycle()
    val wrappedArchiveState by viewModel.wrappedArchiveState.collectAsStateWithLifecycle()
    val activeWrappedReport by viewModel.activeWrappedReport.collectAsStateWithLifecycle()
    val activeWrappedInitialMode by viewModel.activeWrappedInitialMode.collectAsStateWithLifecycle()

    val artistFallbackCover = remember(selectedArtistTracks, selectedArtistName, artistAvatarUrls) {
        selectedArtistName?.let { artistAvatarUrls[it] }
            ?: selectedArtistTracks
                .asSequence()
                .mapNotNull { it.coverArtPath?.takeIf(String::isNotBlank) }
                .firstOrNull()
    }

    var activeSurfaceMode by rememberSaveable { mutableStateOf(AppSurfaceMode.LISTEN) }
    var isSearchOpen by rememberSaveable { mutableStateOf(false) }
    var isNotificationsSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isSettingsOpen by rememberSaveable { mutableStateOf(false) }
    var isCloudSyncHubOpen by rememberSaveable { mutableStateOf(false) }
    var isListeningInsightsOpen by rememberSaveable { mutableStateOf(false) }
    var isJamSheetOpen by rememberSaveable { mutableStateOf(false) }
    var nowPlayingExpanded by rememberSaveable { mutableStateOf(openNowPlayingOnLaunch) }
    var trackForPlaylistSheet by remember { mutableStateOf<TrackEntity?>(null) }
    var trackForEditDialog by remember { mutableStateOf<TrackEntity?>(null) }

    LaunchedEffect(pendingJamCode) {
        if (!pendingJamCode.isNullOrBlank()) {
            isJamSheetOpen = true
        }
    }

    val openExternalUrl: (String) -> Unit = { rawUrl ->
        val cleaned = rawUrl.trim()
        if (cleaned.startsWith("https://") || cleaned.startsWith("http://")) {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(cleaned)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    val openInternetSettings: () -> Unit = {
        ConnectivityObserver.openInternetSettings(context)
    }

    val openUnknownSourcesSettings: () -> Unit = {
        runCatching {
            context.startActivity(viewModel.buildManageUnknownSourcesIntent())
        }
    }

    // Automatically resume APK install when returning from Android's "Allow from this source" screen
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.resumePendingUpdateInstall()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val showArtistOnboarding = isEditingTasteArtists || (
        isOnboardingReady &&
            allTracks.isEmpty() &&
            !appSettings.hasCompletedArtistOnboarding &&
            !isImporting
        )

    val isOnRootSurface = !showArtistOnboarding &&
        !isSearchOpen &&
        !isSettingsOpen &&
        !isCloudSyncHubOpen &&
        !isListeningInsightsOpen &&
        activeWrappedReport == null &&
        selectedPlaylist == null &&
        selectedSuggestedPlaylist == null &&
        selectedArtistName == null &&
        selectedAlbum == null

    BackHandler(enabled = isOnRootSurface && activeSurfaceMode == AppSurfaceMode.LIBRARY) {
        activeSurfaceMode = AppSurfaceMode.LISTEN
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris -> viewModel.importLocalFiles(uris) }
    )
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri -> viewModel.importLocalFolder(uri) }
    )
    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
        onResult = { uri -> if (uri != null) viewModel.exportLocalBackup(uri) }
    )
    val backupImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> if (uri != null) viewModel.importLocalBackup(uri) }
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

    // Automatic zero-button local audio detection on launch (Android 13+ READ_MEDIA_AUDIO):
    // - If already granted, silently scans on launch to pick up Music/AfterLife & new device songs.
    // - If not yet prompted, asks once cleanly right after onboarding so users never need to hunt for a folder.
    var hasAutoCheckedDeviceAudio by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(isOnboardingReady, showArtistOnboarding, appSettings.hasPromptedAutoAudioPermission) {
        if (!hasAutoCheckedDeviceAudio && isOnboardingReady && !showArtistOnboarding &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            hasAutoCheckedDeviceAudio = true
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                viewModel.scanDeviceAudio(silent = true)
            } else if (!appSettings.hasPromptedAutoAudioPermission) {
                viewModel.markAutoAudioPermissionPrompted()
                audioPermissionLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO)
            }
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

    LaunchedEffect(snackbarMessage, snackbarHasInternetAction) {
        val msg = snackbarMessage ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = msg,
            actionLabel = if (snackbarHasInternetAction) "Turn on" else null,
            duration = if (snackbarHasInternetAction) SnackbarDuration.Long else SnackbarDuration.Short
        )
        if (result == SnackbarResult.ActionPerformed && snackbarHasInternetAction) {
            openInternetSettings()
        }
        viewModel.consumeSnackbar()
    }

    LaunchedEffect(playbackState.errorMessage) {
        val err = playbackState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(err)
        viewModel.playbackController.clearError()
    }

    val activeDownloadCount = remember(browsingDownloadTasks) {
        browsingDownloadTasks.count {
            it.status in setOf(
                DownloadStatus.QUEUED,
                DownloadStatus.RESOLVING,
                DownloadStatus.DOWNLOADING,
                DownloadStatus.TAGGING
            )
        }
    }
    val failedDownloadCount = remember(browsingDownloadTasks) {
        browsingDownloadTasks.count { it.status == DownloadStatus.FAILED }
    }

    var artworkRetryEpoch by remember { mutableIntStateOf(0) }
    var wasOnlinePreviously by remember { mutableStateOf(isOnline) }
    LaunchedEffect(isOnline, recentlyReconnected) {
        if ((isOnline && !wasOnlinePreviously) || recentlyReconnected) {
            artworkRetryEpoch += 1
        }
        wasOnlinePreviously = isOnline
    }

    val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    CompositionLocalProvider(LocalArtworkRetryEpoch provides artworkRetryEpoch) {
    ProvideSharedShimmerClock {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val isLandscapeLayout = maxWidth > maxHeight && maxWidth >= 600.dp

        val backgroundDepthScale by animateFloatAsState(
            targetValue = if (nowPlayingExpanded && playbackState.currentTrack != null) 0.955f else 1f,
            animationSpec = spring(
                dampingRatio = 0.88f,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "root_now_playing_depth_scale"
        )
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = backgroundDepthScale
                    scaleY = backgroundDepthScale
                },
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.padding(
                        bottom = if (isOnRootSurface) {
                            if (isLandscapeLayout) {
                                if (playbackState.currentTrack != null) 78.dp else 12.dp
                            } else {
                                if (playbackState.currentTrack != null) 142.dp else 72.dp
                            }
                        } else {
                            0.dp
                        }
                    )
                )
            },
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                // On secondary/detail screens, show the classic docked mini-player bar
                AnimatedVisibility(visible = !isOnRootSurface && playbackState.currentTrack != null) {
                    MiniPlayerBar(
                        playbackState = playbackState,
                        onExpand = { nowPlayingExpanded = true },
                        onTogglePlayPause = {
                            ensureNotificationPermission()
                            viewModel.togglePlayPauseOrJam()
                        },
                        onSkipNext = { viewModel.skipNextOrJam() },
                        onSkipPrevious = { viewModel.skipPreviousOrJam() },
                        onToggleFavorite = { viewModel.toggleFavorite(it) }
                    )
                }
            }
        ) { innerPadding ->
            val rootBottomPadding = PaddingValues(
                bottom = navBarBottomInset + if (isLandscapeLayout) {
                    if (playbackState.currentTrack != null) 86.dp else 16.dp
                } else {
                    if (playbackState.currentTrack != null) 154.dp else 86.dp
                }
            )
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
                Row(modifier = Modifier.fillMaxSize()) {
                    AnimatedVisibility(visible = isLandscapeLayout && isOnRootSurface) {
                        LandscapeNavigationRail(
                            activeMode = activeSurfaceMode,
                            onSelectMode = { activeSurfaceMode = it },
                            onOpenFind = { isSearchOpen = true }
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(
                                        if (isLandscapeLayout && isOnRootSurface) WindowInsetsSides.End
                                        else WindowInsetsSides.Horizontal
                                    )
                                )
                                .statusBarsPadding()
                        ) {
                            LibraryScreen(
                        surfaceMode = activeSurfaceMode,
                        allTracks = allTracks,
                        allTracksCount = allTracks.size,
                        tracks = filteredTracks,
                        playlists = playlists,
                        recentStreamedTracks = appSettings.recentStreamedTracks,
                        artists = libraryArtists,
                        artistAvatarUrls = artistAvatarUrls,
                        settledArtistAvatars = settledArtistAvatars,
                        homeDiscoveryState = homeDiscoveryState,
                        homeDiscoveryShelves = homeDiscoveryShelves,
                        endlessDiscoveryShelves = endlessDiscoveryShelves,
                        isRefreshingHomeFeed = isRefreshingHomeFeed,
                        isLoadingMoreFeed = isLoadingMoreFeed,
                        canLoadMoreFeed = canLoadMoreFeed,
                        suggestedPlaylists = suggestedPlaylists,
                        onlineMixes = onlineMixes,
                        extendingShelfIds = extendingShelfIds,
                        pickedArtistNames = appSettings.selectedOnboardingArtists,
                        downloadTasks = browsingDownloadTasks,
                        filter = libraryFilter,
                        isImporting = isImporting,
                        isSignedIn = isSignedIn,
                        userDisplayName = userDisplayName,
                        activeDownloadCount = activeDownloadCount,
                        failedDownloadCount = failedDownloadCount,
                        hasAppUpdate = appUpdateState is AppUpdateState.UpdateAvailable,
                        isOnline = isOnline,
                        recentlyReconnected = recentlyReconnected,
                        activeTrackStatus = activeTrackStatus,
                        onFilterChange = viewModel::setLibraryFilter,
                        onRefreshHomeFeed = { viewModel.refreshHomeFeed(fromPullGesture = false) },
                        onPullRefreshHomeFeed = { viewModel.refreshHomeFeed(fromPullGesture = true) },
                        onLoadMoreFeed = viewModel::loadNextHomeFeedPage,
                        onExtendShelf = viewModel::extendHorizontalShelf,
                        onOpenInternetSettings = openInternetSettings,
                        onGoToLibrary = { activeSurfaceMode = AppSurfaceMode.LIBRARY },
                        onStreamOnlineTrack = { track, queue ->
                            ensureNotificationPermission()
                            viewModel.streamOnlineTrack(track, queue)
                        },
                        onDownloadOnlineTrack = viewModel::downloadOnlineTrack,
                        onOpenSearch = { isSearchOpen = true },
                        onOpenNotificationsSheet = { isNotificationsSheetOpen = true },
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
                            viewModel.openPlaylist(id, playRandomTrack = false)
                        },
                        onOpenSuggestedMix = { mix ->
                            ensureNotificationPermission()
                            viewModel.openSuggestedMix(mix)
                        },
                        onOpenOnlineMix = viewModel::openOnlineMix,
                        onOpenRecommendedPlaylist = viewModel::openRecommendedPlaylist,
                        onOpenOnlineAlbum = viewModel::openAlbum,
                        onOpenOnlinePlaylist = viewModel::openOnlinePlaylist,
                        onCreatePlaylist = viewModel::createPlaylist,
                        onRenamePlaylist = viewModel::renamePlaylist,
                        onDeletePlaylist = viewModel::deletePlaylist,
                        onOpenArtist = { artistRaw -> viewModel.requestOpenArtist(artistRaw) },
                        onResolveArtistAvatar = viewModel::ensureArtistAvatar,
                        showLibraryProtectionCard = showLibraryProtectionCard,
                        onDismissLibraryProtectionCard = viewModel::dismissLibraryProtectionCard,
                        onLibrarySignInSuccess = viewModel::onInlineSignInSuccess,
                        isJamActive = jamState.isInJam,
                        onOpenJam = { isJamSheetOpen = true },
                        wrappedHighlight = wrappedArchiveState.homeHighlight,
                        onOpenWrapped = { period ->
                            viewModel.openWrapped(
                                period = period,
                                initialMode = com.example.ui.screens.WrappedDisplayMode.STORY
                            )
                        },
                        onDismissWrappedHighlight = viewModel::dismissWrappedHomeBanner,
                        bottomInsetPadding = rootBottomPadding
                    )
                        }

                        // Portrait: Stacked Floating Acoustic Dock (Mini-Player + Listen / Library / Find)
                        androidx.compose.animation.AnimatedVisibility(
                            visible = isOnRootSurface && !isLandscapeLayout,
                            enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
                            exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
                            modifier = Modifier.align(Alignment.BottomCenter)
                        ) {
                            FloatingAcousticDock(
                                activeMode = activeSurfaceMode,
                                playbackState = playbackState,
                                onSelectMode = { activeSurfaceMode = it },
                                onOpenFind = { isSearchOpen = true },
                                onExpandNowPlaying = { nowPlayingExpanded = true },
                                onTogglePlayPause = {
                                    ensureNotificationPermission()
                                    viewModel.togglePlayPauseOrJam()
                                },
                                onSkipNext = { viewModel.skipNextOrJam() },
                                onSkipPrevious = { viewModel.skipPreviousOrJam() },
                                onToggleFavorite = { viewModel.toggleFavorite(it) }
                            )
                        }

                        // Landscape: Slim bottom-centered floating mini-player paired with the left rail
                        androidx.compose.animation.AnimatedVisibility(
                            visible = isOnRootSurface && isLandscapeLayout && playbackState.currentTrack != null,
                            enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
                            exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                        ) {
                            LandscapeFloatingMiniPlayerBar(
                                playbackState = playbackState,
                                onExpandNowPlaying = { nowPlayingExpanded = true },
                                onTogglePlayPause = {
                                    ensureNotificationPermission()
                                    viewModel.togglePlayPauseOrJam()
                                },
                                onSkipNext = { viewModel.skipNextOrJam() },
                                onSkipPrevious = { viewModel.skipPreviousOrJam() },
                                onToggleFavorite = { viewModel.toggleFavorite(it) }
                            )
                        }
                    }
                }

                val openPlaylist = selectedPlaylist
                AnimatedVisibility(
                    visible = openPlaylist != null,
                    enter = slideInHorizontally(
                        animationSpec = tween(250, easing = FastOutSlowInEasing),
                        initialOffsetX = { it / 5 }
                    ) + fadeIn(tween(210)) + scaleIn(initialScale = 0.97f),
                    exit = slideOutHorizontally(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        targetOffsetX = { it / 5 }
                    ) + fadeOut(tween(170)) + scaleOut(targetScale = 0.97f)
                ) {
                    if (openPlaylist != null) {
                        PlaylistDetailScreen(
                            playlist = openPlaylist,
                            tracks = selectedPlaylistTracks,
                            allLibraryTracks = allTracks,
                            activeTrackStatus = activeTrackStatus,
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
                    enter = slideInHorizontally(
                        animationSpec = tween(250, easing = FastOutSlowInEasing),
                        initialOffsetX = { it / 5 }
                    ) + fadeIn(tween(210)) + scaleIn(initialScale = 0.97f),
                    exit = slideOutHorizontally(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        targetOffsetX = { it / 5 }
                    ) + fadeOut(tween(170)) + scaleOut(targetScale = 0.97f)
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
                            activeTrackStatus = activeTrackStatus,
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
                    enter = slideInHorizontally(
                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                        initialOffsetX = { it / 5 }
                    ) + fadeIn(tween(220)) + scaleIn(initialScale = 0.97f),
                    exit = slideOutHorizontally(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        targetOffsetX = { it / 5 }
                    ) + fadeOut(tween(170)) + scaleOut(targetScale = 0.97f)
                ) {
                    if (openArtist != null) {
                        val liveDownloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
                        ArtistDetailScreen(
                            artistName = openArtist,
                            localTracks = selectedArtistTracks,
                            allLibraryTracks = allTracks,
                            profileState = artistProfileState,
                            isOnline = isOnline,
                            fallbackCoverPath = artistFallbackCover,
                            downloadTasks = liveDownloadTasks,
                            activeTrackStatus = activeTrackStatus,
                            onBack = viewModel::closeArtist,
                            onRefreshProfile = viewModel::refreshArtistProfile,
                            onOpenInternetSettings = openInternetSettings,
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
                            onOpenDownloadsSheet = { isNotificationsSheetOpen = true },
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
                    enter = slideInVertically(
                        animationSpec = tween(230, easing = FastOutSlowInEasing),
                        initialOffsetY = { it / 14 }
                    ) + fadeIn(tween(190)) + scaleIn(initialScale = 0.98f),
                    exit = slideOutVertically(
                        animationSpec = tween(180, easing = FastOutSlowInEasing),
                        targetOffsetY = { it / 16 }
                    ) + fadeOut(tween(150)) + scaleOut(targetScale = 0.98f)
                ) {
                    UnifiedSearchOverlay(
                        query = unifiedSearchQuery,
                        recentSearches = appSettings.recentSearches,
                        localMatches = localSearchMatches,
                        localPlaylistMatches = localPlaylistSearchMatches,
                        localArtistMatches = localArtistSearchMatches,
                        artistAvatarUrls = artistAvatarUrls,
                        settledArtistAvatars = settledArtistAvatars,
                        allLibraryTracks = allTracks,
                        onlineState = onlineSearchState,
                        isOnline = isOnline,
                        downloadTasks = browsingDownloadTasks,
                        activeTrackStatus = activeTrackStatus,
                        tasteProfile = userTasteProfile,
                        onQueryChange = viewModel::setUnifiedSearchQuery,
                        onSubmitSearch = viewModel::submitUnifiedSearch,
                        onOpenInternetSettings = openInternetSettings,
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
                            if (viewModel.requestOpenArtist(artistName)) {
                                isSearchOpen = false
                                viewModel.clearUnifiedSearch()
                            }
                        },
                        onResolveArtistAvatar = viewModel::ensureArtistAvatar,
                        onOpenPlaylist = { playlistId ->
                            isSearchOpen = false
                            viewModel.clearUnifiedSearch()
                            viewModel.openPlaylist(playlistId, playRandomTrack = false)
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
                        onOpenDownloadsSheet = { isNotificationsSheetOpen = true },
                        bottomInsetPadding = contentBottomPadding
                    )
                }

                val openCollection = selectedAlbum
                AnimatedVisibility(
                    visible = openCollection != null,
                    enter = slideInHorizontally(
                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                        initialOffsetX = { it / 5 }
                    ) + fadeIn(tween(220)) + scaleIn(initialScale = 0.97f),
                    exit = slideOutHorizontally(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        targetOffsetX = { it / 5 }
                    ) + fadeOut(tween(170)) + scaleOut(targetScale = 0.97f)
                ) {
                    if (openCollection != null) {
                        OnlineCollectionDetailScreen(
                            album = openCollection,
                            tracksState = albumTracksState,
                            isOnline = isOnline,
                            allLibraryTracks = allTracks,
                            downloadTasks = browsingDownloadTasks,
                            activeTrackStatus = activeTrackStatus,
                            onBack = viewModel::closeAlbum,
                            onRetry = viewModel::retrySelectedAlbum,
                            onOpenInternetSettings = openInternetSettings,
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
                                isNotificationsSheetOpen = true
                            },
                            bottomInsetPadding = contentBottomPadding
                        )
                    }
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
                syncStatus = cloudSyncStatus,
                isOnline = isOnline,
                syncSummary = cloudSyncStatus.lastSummary,
                themeMode = appSettings.themeMode,
                playbackSpeed = playbackState.playbackSpeed,
                sleepTimerRemainingMs = playbackState.sleepTimerRemainingMs,
                sleepTimerTotalMs = playbackState.sleepTimerTotalMs,
                sleepTimerEndOfTrack = playbackState.sleepTimerEndOfTrack,
                currentTrackTitle = playbackState.currentTrack?.title,
                gaplessPlayback = playbackState.gaplessPlayback,
                crossfadeSeconds = playbackState.crossfadeSeconds,
                autoDownloadMode = appSettings.autoDownloadMode,
                streamingQualityMode = appSettings.streamingQualityMode,
                downloadDirectoryPath = viewModel.downloadDirectoryPath,
                filterLocalRecordings = appSettings.filterLocalRecordings,
                minTrackDurationSeconds = appSettings.minTrackDurationSeconds,
                imageCacheSizeLabel = imageCacheSizeLabel,
                memorySnapshot = memorySnapshot,
                tasteProfile = userTasteProfile,
                autoCheckAppUpdates = appSettings.autoCheckAppUpdates,
                appUpdateChannel = appSettings.appUpdateChannel,
                appUpdateState = appUpdateState,
                onBack = { isSettingsOpen = false },
                onOpenCloudSyncHub = { isCloudSyncHubOpen = true },
                onSyncNow = viewModel::syncLibraryToCloud,
                onRestoreCloudTrack = { cloudTrack ->
                    viewModel.restoreCloudTrack(cloudTrack)
                },
                onRestoreAllCloudTracks = { missingTracks ->
                    viewModel.restoreAllMissingCloudTracks(missingTracks)
                },
                onSignOut = {
                    signOutUser(credentialManager = credentialManager, scope = scope)
                },
                onOpenArtist = { artistName ->
                    isSettingsOpen = false
                    viewModel.openArtist(artistName)
                },
                onEditTasteArtists = {
                    isSettingsOpen = false
                    viewModel.reopenArtistOnboarding()
                },
                onResetTasteHistory = viewModel::resetTasteHistory,
                onThemeModeChange = viewModel::setThemeMode,
                onChangeSpeed = viewModel.playbackController::setPlaybackSpeed,
                onSetSleepTimer = viewModel.playbackController::setSleepTimerMinutes,
                onAdjustSleepTimer = viewModel.playbackController::adjustSleepTimerMinutes,
                onSetSleepTimerEndOfTrack = viewModel.playbackController::setSleepTimerEndOfTrack,
                onGaplessPlaybackChange = viewModel::setGaplessPlayback,
                onCrossfadeSecondsChange = viewModel::setCrossfadeSeconds,
                onAutoDownloadModeChange = viewModel::setAutoDownloadMode,
                onStreamingQualityModeChange = viewModel::setStreamingQualityMode,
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
                },
                onAutoCheckAppUpdatesChange = viewModel::setAutoCheckAppUpdates,
                onAppUpdateChannelChange = viewModel::setAppUpdateChannel,
                onCheckForAppUpdate = { viewModel.checkForAppUpdate(silent = false) },
                onOpenUpdateDownloadUrl = openExternalUrl,
                appUpdateInstallState = appUpdateInstallState,
                onStartInAppUpdate = viewModel::startInAppUpdate,
                onCancelInAppUpdate = viewModel::cancelInAppUpdate,
                onOpenUnknownSourcesSettings = openUnknownSourcesSettings,
                activeCustomThemeId = appSettings.activeCustomThemeId,
                customThemes = appSettings.customThemes,
                listeningInsights = listeningInsights,
                artistAvatarUrls = artistAvatarUrls,
                settledArtistAvatars = settledArtistAvatars,
                onRequestArtistAvatar = viewModel::ensureArtistAvatar,
                audioOutputState = audioOutputState,
                rememberBluetoothVolume = appSettings.rememberBluetoothVolume,
                pauseOnHeadsetDisconnect = appSettings.pauseOnHeadsetDisconnect,
                onOpenListeningInsights = { isListeningInsightsOpen = true },
                onSelectCustomTheme = viewModel::selectCustomTheme,
                onSaveCustomTheme = viewModel::saveCustomTheme,
                onDeleteCustomTheme = viewModel::deleteCustomTheme,
                onSetAudioVolumePercent = viewModel::setAudioVolumePercent,
                onToggleAudioMute = viewModel::toggleAudioMute,
                onRememberBluetoothVolumeChange = viewModel::setRememberBluetoothVolume,
                onPauseOnHeadsetDisconnectChange = viewModel::setPauseOnHeadsetDisconnect,
                onBluetoothPermissionResult = viewModel::onBluetoothPermissionResult,
                isBackupBusy = isBackupBusy,
                lastBackupStatus = lastBackupStatus,
                pendingBackupMissingCount = pendingRestoreBackupTracks.size,
                onExportLocalBackup = {
                    backupExportLauncher.launch(viewModel.suggestBackupFilename())
                },
                onImportLocalBackup = {
                    backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                onRestoreMissingBackupTracks = {
                    viewModel.restoreMissingBackupTracks()
                    if (isOnline) {
                        isSettingsOpen = false
                        isNotificationsSheetOpen = true
                    }
                },
                onDismissPendingBackupRestore = viewModel::dismissPendingBackupRestore
            )
        }

        AnimatedVisibility(
            visible = isCloudSyncHubOpen,
            enter = slideInHorizontally(initialOffsetX = { it / 3 }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it / 3 }) + fadeOut()
        ) {
                val liveCloudDownloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
                com.example.ui.screens.CloudSyncHubScreen(
                    isSignedIn = isSignedIn,
                    userDisplayName = userDisplayName,
                    userEmail = userEmail,
                    isOnline = isOnline,
                    isUnmeteredWifi = isUnmeteredWifi,
                    syncStatus = cloudSyncStatus,
                    profileState = cloudProfileState,
                    cloudPlaylistsState = cloudPlaylistsState,
                    cloudTracksState = cloudTracksState,
                    localTracks = allTracks,
                    localPlaylistCount = playlists.size,
                    customThemes = appSettings.customThemes,
                    downloadTasks = liveCloudDownloadTasks,
                autoRestoreCloudOnWifi = appSettings.autoRestoreCloudOnWifi,
                isBackupBusy = isBackupBusy,
                lastBackupStatus = lastBackupStatus,
                pendingBackupMissingCount = pendingRestoreBackupTracks.size,
                onBack = { isCloudSyncHubOpen = false },
                onSyncNow = viewModel::syncLibraryToCloud,
                onOpenInternetSettings = openInternetSettings,
                onAutoRestoreCloudOnWifiChange = viewModel::setAutoRestoreCloudOnWifi,
                onRestoreCloudTrack = viewModel::restoreCloudTrack,
                onRestoreAllCloudTracks = viewModel::restoreAllMissingCloudTracks,
                onRemoveCloudTrack = viewModel::removeTrackFromCloud,
                onExportLocalBackup = {
                    backupExportLauncher.launch(viewModel.suggestBackupFilename())
                },
                onImportLocalBackup = {
                    backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                onRestoreMissingBackupTracks = {
                    viewModel.restoreMissingBackupTracks()
                },
                onDismissPendingBackupRestore = viewModel::dismissPendingBackupRestore,
                onSignOut = {
                    signOutUser(credentialManager = credentialManager, scope = scope)
                }
            )
        }

        AnimatedVisibility(
            visible = isListeningInsightsOpen,
            enter = slideInVertically(initialOffsetY = { it / 6 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 6 }) + fadeOut()
        ) {
            com.example.ui.screens.ListeningInsightsScreen(
                insights = listeningInsights,
                selectedTimeframe = insightsTimeframe,
                onSelectTimeframe = viewModel::setInsightsTimeframe,
                onBack = { isListeningInsightsOpen = false },
                onOpenArtist = { artistName ->
                    isListeningInsightsOpen = false
                    isSettingsOpen = false
                    viewModel.openArtist(artistName)
                },
                onPlayTrack = { track ->
                    ensureNotificationPermission()
                    viewModel.playbackController.playTracks(listOf(track), 0, false)
                },
                onSearchAndPlaySong = { title, artist ->
                    ensureNotificationPermission()
                    viewModel.playInsightSongByTitleAndArtist(title, artist)
                },
                onEditTasteArtists = {
                    isListeningInsightsOpen = false
                    isSettingsOpen = false
                    viewModel.reopenArtistOnboarding()
                },
                onResetTasteHistory = viewModel::resetTasteHistory,
                wrappedArchiveState = wrappedArchiveState,
                onOpenWrappedStory = { period ->
                    viewModel.openWrapped(
                        period = period,
                        initialMode = com.example.ui.screens.WrappedDisplayMode.STORY
                    )
                },
                onOpenWrappedSummary = { period ->
                    viewModel.openWrapped(
                        period = period,
                        initialMode = com.example.ui.screens.WrappedDisplayMode.SUMMARY
                    )
                },
                artistAvatarUrls = artistAvatarUrls,
                settledArtistAvatars = settledArtistAvatars,
                onRequestArtistAvatar = viewModel::ensureArtistAvatar
            )
        }

        AnimatedVisibility(
            visible = activeWrappedReport != null,
            enter = fadeIn(tween(260)) + scaleIn(
                initialScale = 0.94f,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
            ),
            exit = fadeOut(tween(200)) + scaleOut(targetScale = 0.95f)
        ) {
            activeWrappedReport?.let { report ->
                com.example.ui.screens.WrappedExperienceHost(
                    report = report,
                    archiveState = wrappedArchiveState,
                    initialMode = activeWrappedInitialMode,
                    artistAvatarUrls = artistAvatarUrls,
                    settledArtistAvatars = settledArtistAvatars,
                    onRequestArtistAvatar = viewModel::ensureArtistAvatar,
                    onSelectPeriod = viewModel::selectWrappedPeriod,
                    onResolvePreviewUrl = viewModel::resolveWrappedPreviewUrl,
                    onShareCard = { targetReport, cardKind ->
                        scope.launch {
                            val result = com.example.util.WrappedCardImageRenderer.renderAndShareCard(
                                context = context,
                                report = targetReport,
                                kind = cardKind
                            )
                            if (result.isFailure) {
                                viewModel.showSnackbar("Could not prepare Wrapped share card")
                            }
                        }
                    },
                    onSavePlaylist = viewModel::saveWrappedTopSongsPlaylist,
                    onPlaySong = { song ->
                        viewModel.closeWrapped()
                        ensureNotificationPermission()
                        if (song.trackEntity != null) {
                            viewModel.playbackController.setPlaybackSourceContext("wrapped")
                            viewModel.playbackController.playTracks(listOf(song.trackEntity), 0, false)
                            viewModel.recordTrackPlay()
                        } else {
                            viewModel.playInsightSongByTitleAndArtist(song.title, song.artist)
                        }
                    },
                    onOpenArtist = { artistName ->
                        viewModel.closeWrapped()
                        isListeningInsightsOpen = false
                        isSettingsOpen = false
                        viewModel.openArtist(artistName)
                    },
                    onClose = viewModel::closeWrapped
                )
            }
        }

        AnimatedVisibility(
            visible = nowPlayingExpanded && playbackState.currentTrack != null,
            enter = slideInVertically(
                animationSpec = spring(
                    dampingRatio = 0.88f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                initialOffsetY = { it }
            ),
            exit = slideOutVertically(
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                targetOffsetY = { it }
            )
        ) {
            FullScreenNowPlayingSheet(
                playbackState = playbackState,
                isFetchingLyrics = isFetchingLyrics,
                onDismiss = { nowPlayingExpanded = false },
                onTogglePlayPause = {
                    ensureNotificationPermission()
                    viewModel.togglePlayPauseOrJam()
                },
                onSkipNext = viewModel::skipNextOrJam,
                onSkipPrevious = viewModel::skipPreviousOrJam,
                onSeekTo = viewModel::seekToOrJam,
                onToggleShuffle = viewModel.playbackController::toggleShuffle,
                onCycleRepeat = viewModel.playbackController::cycleRepeatMode,
                onToggleFavorite = viewModel::toggleFavorite,
                onChangeSpeed = viewModel.playbackController::setPlaybackSpeed,
                onSetSleepTimer = viewModel.playbackController::setSleepTimerMinutes,
                onAdjustSleepTimer = viewModel.playbackController::adjustSleepTimerMinutes,
                onSetSleepTimerEndOfTrack = viewModel.playbackController::setSleepTimerEndOfTrack,
                onMatchSpotifyCover = { track ->
                    viewModel.openCoverMatcherForTrack(track)
                },
                onOpenArtist = { artistName ->
                    nowPlayingExpanded = false
                    viewModel.openArtist(artistName)
                },
                onRequestOpenArtist = { artistRaw, titleRaw ->
                    if (viewModel.requestOpenArtist(artistRaw, titleRaw)) {
                        nowPlayingExpanded = false
                    }
                },
                artistAvatarUrls = artistAvatarUrls,
                settledArtistAvatars = settledArtistAvatars,
                artistSpotlights = artistSpotlights,
                onResolveArtistAvatar = viewModel::ensureArtistAvatar,
                onEnsureArtistSpotlight = viewModel::ensureArtistSpotlight,
                onEnsureEmbeddedLyrics = viewModel::ensureEmbeddedLyricsLoaded,
                onAutoFetchLyrics = viewModel::autoFetchLyricsForTrack,
                onOpenLyricsBrowser = viewModel::openLyricsBrowserForTrack,
                onSaveManualLyrics = viewModel::saveLyricsForTrack,
                onJumpToQueueIndex = viewModel.playbackController::jumpToQueueIndex,
                onRemoveFromQueue = viewModel.playbackController::removeFromQueue,
                audioOutputState = audioOutputState,
                rememberBluetoothVolume = appSettings.rememberBluetoothVolume,
                pauseOnDisconnect = appSettings.pauseOnHeadsetDisconnect,
                onSetVolumePercent = viewModel::setAudioVolumePercent,
                onToggleMute = viewModel::toggleAudioMute,
                onRememberBluetoothVolumeChange = viewModel::setRememberBluetoothVolume,
                onPauseOnDisconnectChange = viewModel::setPauseOnHeadsetDisconnect,
                onBluetoothPermissionResult = viewModel::onBluetoothPermissionResult,
                isJamActive = jamState.isInJam,
                jamListenerCount = jamState.listenerCount,
                onOpenJam = { isJamSheetOpen = true }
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

        // Dedicated Full-Screen Adaptive Artist Taste Picker (completely separate from Home feed)
        AnimatedVisibility(
            visible = showArtistOnboarding,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            ArtistOnboardingScreen(
                slots = onboardingArtistSlots,
                selectedRegion = selectedOnboardingRegion,
                artistAvatarUrls = artistAvatarUrls,
                settledArtistAvatars = settledArtistAvatars,
                isEditMode = isEditingTasteArtists,
                isSignedIn = isSignedIn,
                isOnline = isOnline,
                onOpenInternetSettings = openInternetSettings,
                onConfigureGrid = viewModel::configureOnboardingGrid,
                onSelectRegion = viewModel::selectOnboardingRegion,
                onToggleArtist = viewModel::toggleOnboardingArtist,
                onResolveArtistAvatar = viewModel::ensureArtistAvatar,
                onDone = viewModel::completeArtistOnboarding,
                onSkip = viewModel::completeArtistOnboarding,
                onScanPhone = {
                    viewModel.completeArtistOnboarding()
                    triggerDeviceScan()
                },
                onCancelEdit = viewModel::closeArtistOnboardingEditor,
                onReturningUserSignedIn = {
                    viewModel.completeArtistOnboarding()
                    viewModel.onInlineSignInSuccess()
                },
                onOnboardingSignInDismissed = viewModel::onOnboardingSignInDismissed
            )
        }
    }

    if (isNotificationsSheetOpen) {
        val liveSheetDownloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
        NotificationsModalSheet(
            appUpdateState = appUpdateState,
            appUpdateInstallState = appUpdateInstallState,
            tasks = liveSheetDownloadTasks,
            downloadDirectoryPath = viewModel.downloadDirectoryPath,
            onDismiss = { isNotificationsSheetOpen = false },
            onCheckForUpdate = { viewModel.checkForAppUpdate(silent = false) },
            onStartInAppUpdate = viewModel::startInAppUpdate,
            onCancelInAppUpdate = viewModel::cancelInAppUpdate,
            onOpenUnknownSourcesSettings = openUnknownSourcesSettings,
            onDownloadAppUpdate = openExternalUrl,
            onOpenReleasePage = openExternalUrl,
            onCancelDownload = viewModel::cancelDownload,
            onRetryDownload = viewModel::retryDownload,
            onDeleteDownload = viewModel::deleteDownloadTask,
            onClearCompletedDownloads = viewModel::clearCompletedDownloads,
            onAddLyrics = { task ->
                isNotificationsSheetOpen = false
                viewModel.openLyricsBrowserForDownload(task)
            },
            onExportCompletedTask = viewModel::exportDownloadTaskToPublicMusic
        )
    }

    // Play-Store-style "What's New" In-App Update Sheet (auto-shown once per build number)
    val availableUpdateRelease = (appUpdateState as? AppUpdateState.UpdateAvailable)?.release
    var dismissedUpdateInSession by rememberSaveable { mutableStateOf(0) }
    val shouldShowAutoUpdateSheet = availableUpdateRelease != null &&
        !showArtistOnboarding &&
        !isSettingsOpen &&
        !isNotificationsSheetOpen &&
        !isJamSheetOpen &&
        availableUpdateRelease.buildNumber > 0 &&
        availableUpdateRelease.buildNumber != appSettings.dismissedUpdateBuildNumber &&
        availableUpdateRelease.buildNumber != dismissedUpdateInSession
    if (shouldShowAutoUpdateSheet && availableUpdateRelease != null) {
        com.example.ui.components.AppUpdateBottomSheet(
            release = availableUpdateRelease,
            installState = appUpdateInstallState,
            onStartUpdate = viewModel::startInAppUpdate,
            onCancelUpdate = viewModel::cancelInAppUpdate,
            onOpenUnknownSourcesSettings = openUnknownSourcesSettings,
            onOpenInBrowserFallback = openExternalUrl,
            onDismiss = {
                dismissedUpdateInSession = availableUpdateRelease.buildNumber
                viewModel.dismissUpdatePrompt(availableUpdateRelease.buildNumber)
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
        MatchCoverSheet(
            track = track,
            matchState = coverMatchResults,
            onSearch = viewModel::searchCoverMatches,
            onApplyMatch = { candidate -> viewModel.applyCoverMatchToTrack(track, candidate) },
            onDismiss = viewModel::closeCoverMatcher
        )
    }

    pendingArtistPicker?.let { candidates ->
        com.example.ui.components.ArtistPickerBottomSheet(
            artists = candidates,
            artistAvatarUrls = artistAvatarUrls,
            settledArtistAvatars = settledArtistAvatars,
            onResolveArtistAvatar = viewModel::ensureArtistAvatar,
            onSelectArtist = { picked ->
                nowPlayingExpanded = false
                if (isSearchOpen) {
                    isSearchOpen = false
                    viewModel.clearUnifiedSearch()
                }
                viewModel.selectArtistFromPicker(picked)
            },
            onDismiss = viewModel::dismissArtistPicker
        )
    }

    val signInPrompt = activeSignInPrompt
    if (signInPrompt != null && !isSignedIn && !showArtistOnboarding) {
        com.example.ui.components.CloudProtectionPromptSheet(
            prompt = signInPrompt,
            onDismiss = viewModel::dismissSignInPrompt,
            onSignedInSuccess = viewModel::onMilestoneSignInSuccess
        )
    }

    if (isJamSheetOpen) {
        com.example.ui.components.JamSessionSheet(
            jamState = jamState,
            isSignedIn = isSignedIn,
            currentUserId = currentUserId,
            isOnline = isOnline,
            pendingDeepLinkCode = pendingJamCode,
            localTracks = allTracks,
            jamOnlineSearchState = jamOnlineSearchState,
            onClearPendingDeepLink = onConsumePendingJamCode,
            onSignedInSuccess = viewModel::onInlineSignInSuccess,
            onStartNearbyScan = viewModel::startJamNearbyScan,
            onStopNearbyScan = viewModel::stopJamNearbyScan,
            onStartJam = {
                ensureNotificationPermission()
                viewModel.startJamSession()
            },
            onJoinJam = { code ->
                ensureNotificationPermission()
                viewModel.joinJamSession(code)
            },
            onLeaveOrEndJam = viewModel::leaveOrEndJamSession,
            onTogglePlayPause = {
                ensureNotificationPermission()
                viewModel.togglePlayPauseOrJam()
            },
            onSkipNext = viewModel::skipNextOrJam,
            onPlayQueueItemNow = { item ->
                ensureNotificationPermission()
                viewModel.playJamQueueItemNow(item)
            },
            onRemoveQueueItem = viewModel::removeJamQueueItem,
            onToggleGuestControls = viewModel::toggleJamGuestControls,
            onRemoveParticipant = viewModel::removeJamParticipant,
            onSearchOnlineForJam = viewModel::searchOnlineTracksForJam,
            onAddOnlineTrackToJam = viewModel::addOnlineTrackToJam,
            onAddLocalTrackToJam = viewModel::addLocalTrackToJam,
            onClearError = viewModel::clearJamError,
            onDismiss = { isJamSheetOpen = false }
        )
    }
    }
    }
}
