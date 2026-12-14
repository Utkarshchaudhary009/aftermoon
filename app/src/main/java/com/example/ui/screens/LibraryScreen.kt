package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlinePlaylist
import com.example.data.api.OnlineTrack
import com.example.data.discovery.HomeDiscoveryBundle
import com.example.data.discovery.HomeDiscoveryShelf
import com.example.data.discovery.OnlineMixItem
import com.example.data.discovery.RecommendedPlaylistItem
import com.example.data.discovery.SuggestedPlaylist
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaylistEntity
import com.example.data.local.PlaylistSummary
import com.example.data.local.RecentStreamedTrack
import com.example.data.local.TrackEntity
import com.example.playback.ActiveTrackStatus
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.AppSurfaceMode
import com.example.ui.components.ArtworkTier
import com.example.ui.components.ConnectivityStatusBanner
import com.example.ui.components.LibraryProtectionCard
import com.example.ui.components.PulsingLiveDot
import com.example.ui.components.ShimmerSurface
import com.example.ui.components.SlidingSegmentedPillBar
import com.example.ui.components.TrackListSkeleton
import com.example.ui.components.TrackRowItem
import com.example.ui.components.homeEndlessFeedItems
import com.example.ui.components.tactilePressScale
import com.example.ui.viewmodel.ArtistSummary
import com.example.ui.viewmodel.LibraryFilter
import com.example.ui.viewmodel.UiLoadState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

private enum class LibraryTab(val label: String) {
    SONGS("Songs"),
    PLAYLISTS("Playlists"),
    ARTISTS("Artists")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    surfaceMode: AppSurfaceMode,
    allTracks: List<TrackEntity>,
    allTracksCount: Int,
    tracks: List<TrackEntity>,
    playlists: List<PlaylistSummary>,
    recentStreamedTracks: List<RecentStreamedTrack> = emptyList(),
    artists: List<ArtistSummary>,
    artistAvatarUrls: Map<String, String>,
    settledArtistAvatars: Set<String> = emptySet(),
    homeDiscoveryState: UiLoadState<HomeDiscoveryBundle>,
    homeDiscoveryShelves: List<HomeDiscoveryShelf>,
    endlessDiscoveryShelves: List<HomeDiscoveryShelf>,
    isRefreshingHomeFeed: Boolean = false,
    isLoadingMoreFeed: Boolean,
    canLoadMoreFeed: Boolean,
    suggestedPlaylists: List<SuggestedPlaylist>,
    onlineMixes: List<OnlineMixItem>,
    extendingShelfIds: Set<String>,
    pickedArtistNames: List<String>,
    downloadTasks: List<DownloadTaskEntity>,
    filter: LibraryFilter,
    isImporting: Boolean,
    isSignedIn: Boolean,
    userDisplayName: String,
    activeDownloadCount: Int,
    failedDownloadCount: Int,
    hasAppUpdate: Boolean,
    isOnline: Boolean,
    recentlyReconnected: Boolean,
    activeTrackStatus: ActiveTrackStatus,
    onFilterChange: (LibraryFilter) -> Unit,
    onRefreshHomeFeed: () -> Unit,
    onPullRefreshHomeFeed: () -> Unit = onRefreshHomeFeed,
    onLoadMoreFeed: () -> Unit,
    onExtendShelf: (String) -> Unit,
    onOpenInternetSettings: () -> Unit,
    onGoToLibrary: () -> Unit,
    onStreamOnlineTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadOnlineTrack: (OnlineTrack) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenNotificationsSheet: () -> Unit,
    onOpenSettings: () -> Unit,
    onTriggerDeviceScan: () -> Unit,
    onScanDeviceAudio: () -> Unit,
    onPlayTrackAt: (List<TrackEntity>, Int, Boolean?) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onAddToPlaylist: (TrackEntity) -> Unit,
    onMatchSpotifyCover: (TrackEntity) -> Unit,
    onSearchLyrics: (TrackEntity) -> Unit,
    onEditMetadata: (TrackEntity) -> Unit,
    onExportTrackToPublicMusic: (TrackEntity) -> Unit,
    onDeleteTrack: (TrackEntity) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onOpenSuggestedMix: (SuggestedPlaylist) -> Unit,
    onOpenOnlineMix: (OnlineMixItem) -> Unit,
    onOpenRecommendedPlaylist: (RecommendedPlaylistItem) -> Unit,
    onOpenOnlineAlbum: (OnlineAlbum) -> Unit,
    onOpenOnlinePlaylist: (OnlinePlaylist) -> Unit,
    onCreatePlaylist: (String, String) -> Unit,
    onRenamePlaylist: (Long, String, String) -> Unit,
    onDeletePlaylist: (PlaylistEntity) -> Unit,
    onOpenArtist: (String) -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
    showLibraryProtectionCard: Boolean = false,
    onDismissLibraryProtectionCard: () -> Unit = {},
    onLibrarySignInSuccess: () -> Unit = {},
    isJamActive: Boolean = false,
    onOpenJam: () -> Unit = {},
    wrappedHighlight: com.example.data.discovery.WrappedBannerHighlight? = null,
    onOpenWrapped: (com.example.data.discovery.WrappedPeriod) -> Unit = {},
    onDismissWrappedHighlight: (String) -> Unit = {},
    bottomInsetPadding: PaddingValues = PaddingValues(bottom = 16.dp)
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var hasAutoScanned by rememberSaveable { mutableStateOf(false) }

    val avatarInitial = remember(isSignedIn, userDisplayName) {
        if (isSignedIn) {
            userDisplayName.trim().firstOrNull()?.uppercaseChar()?.toString()
        } else {
            null
        }
    }

    LaunchedEffect(allTracksCount) {
        if (!hasAutoScanned && allTracksCount == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                hasAutoScanned = true
                onScanDeviceAudio()
            }
        }
    }

    val activeLibraryTab = remember(filter) {
        when (filter) {
            LibraryFilter.PLAYLISTS -> LibraryTab.PLAYLISTS
            LibraryFilter.ARTISTS -> LibraryTab.ARTISTS
            else -> LibraryTab.SONGS
        }
    }

    val hasNotificationBadge = hasAppUpdate || activeDownloadCount > 0 || failedDownloadCount > 0

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("library_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 1040.dp)
        ) {
            // Editorial Top Bar: After Life brand identity on Home / Library title on Library • Jam + Bell + Avatar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AnimatedContent(
                    targetState = surfaceMode,
                    transitionSpec = {
                        val dir = if (targetState == AppSurfaceMode.LIBRARY) 1 else -1
                        (slideInHorizontally(tween(210, easing = FastOutSlowInEasing)) { (it * 0.14f * dir).toInt() } +
                            fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { (-it * 0.12f * dir).toInt() } +
                                fadeOut(tween(130)))
                    },
                    label = "topbar_brand_title",
                    modifier = Modifier.weight(1f)
                ) { mode ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (mode == AppSurfaceMode.LISTEN) {
                            Image(
                                painter = painterResource(R.drawable.afterlife_app_icon),
                                contentDescription = stringResource(R.string.app_name),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                            )
                        }
                        Text(
                            text = if (mode == AppSurfaceMode.LIBRARY) {
                                stringResource(R.string.nav_library)
                            } else {
                                stringResource(R.string.app_name)
                            },
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onOpenJam,
                        modifier = Modifier.testTag("topbar_jam_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Groups,
                                contentDescription = stringResource(R.string.cd_open_jam),
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(23.dp)
                            )
                            if (isJamActive) {
                                PulsingLiveDot(
                                    color = MaterialTheme.colorScheme.primary,
                                    dotSize = 7.dp,
                                    isPulsing = true,
                                    modifier = Modifier.align(Alignment.TopEnd)
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onOpenNotificationsSheet,
                        modifier = Modifier.testTag("topbar_notifications_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (hasNotificationBadge) {
                                    Icons.Filled.Notifications
                                } else {
                                    Icons.Outlined.Notifications
                                },
                                contentDescription = stringResource(R.string.cd_notifications),
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(23.dp)
                            )
                            if (hasNotificationBadge) {
                                PulsingLiveDot(
                                    color = if (failedDownloadCount > 0 && activeDownloadCount == 0 && !hasAppUpdate) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.tertiary
                                    },
                                    dotSize = 8.dp,
                                    isPulsing = activeDownloadCount > 0,
                                    modifier = Modifier.align(Alignment.TopEnd)
                                )
                            }
                        }
                    }

                    val settingsCd = stringResource(R.string.cd_settings)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .semantics {
                                contentDescription = settingsCd
                                role = Role.Button
                            }
                            .clickable(onClick = onOpenSettings)
                            .testTag("topbar_settings_btn"),
                        contentAlignment = Alignment.Center
                    ) {
                        GradientAvatarCircle(
                            size = 34.dp,
                            initial = avatarInitial
                        )
                    }
                }
            }

            // Subtle Shimmering Scanning Indicator
            AnimatedVisibility(visible = isImporting && allTracksCount > 0) {
                ShimmerSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                        .height(3.dp),
                    shape = CircleShape
                )
            }

            // Slim Spotify/Apple-style connectivity status pill
            ConnectivityStatusBanner(
                isOnline = isOnline,
                recentlyReconnected = recentlyReconnected,
                onOpenInternetSettings = onOpenInternetSettings
            )

            val homeListState = rememberLazyListState()
            val librarySongsListState = rememberLazyListState()
            val libraryArtistsGridState = rememberLazyGridState()
            val libraryPlaylistsGridState = rememberLazyGridState()
            val quickResumeItems = remember(allTracks, playlists, recentStreamedTracks) {
                com.example.ui.components.buildQuickResumeItems(
                    allTracks = allTracks,
                    playlists = playlists,
                    recentStreamedTracks = recentStreamedTracks
                )
            }

            AnimatedContent(
                targetState = surfaceMode,
                transitionSpec = {
                    val dir = if (targetState == AppSurfaceMode.LIBRARY) 1 else -1
                    (slideInHorizontally(
                        animationSpec = tween(230, easing = FastOutSlowInEasing),
                        initialOffsetX = { (it * 0.08f * dir).toInt() }
                    ) + fadeIn(tween(200))) togetherWith
                        (slideOutHorizontally(
                            animationSpec = tween(170, easing = FastOutSlowInEasing),
                            targetOffsetX = { (-it * 0.06f * dir).toInt() }
                        ) + fadeOut(tween(150)))
                },
                label = "root_surface_switch",
                modifier = Modifier.weight(1f)
            ) { currentSurfaceMode ->
            Column(modifier = Modifier.fillMaxSize()) {
            when (currentSurfaceMode) {
                AppSurfaceMode.LISTEN -> {
                    if (allTracksCount == 0 && isImporting) {
                        Column(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            com.example.ui.components.QuickResumeGridSkeleton()
                            TrackListSkeleton(
                                count = 5,
                                artworkSize = 48.dp,
                                artworkCornerRadius = 11.dp
                            )
                        }
                    } else {
                        val latestTaskByTrack = remember(downloadTasks) {
                            downloadTasks
                                .filter { !it.spotifyTrackId.isNullOrBlank() }
                                .groupBy { it.spotifyTrackId!! }
                                .mapValues { (_, tasks) -> tasks.maxByOrNull { it.id } }
                        }

                        // Early trigger (total - 5) pops pre-fetched chapters in 0ms before user hits bottom
                        LaunchedEffect(homeListState, canLoadMoreFeed, isLoadingMoreFeed) {
                            snapshotFlow {
                                val info = homeListState.layoutInfo
                                val total = info.totalItemsCount
                                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                                total > 0 && lastVisible >= (total - 5).coerceAtLeast(1)
                            }
                                .distinctUntilChanged()
                                .filter { it }
                                .collect {
                                    if (canLoadMoreFeed && !isLoadingMoreFeed) {
                                        onLoadMoreFeed()
                                    }
                                }
                        }

                        val homePullState = rememberPullToRefreshState()
                        PullToRefreshBox(
                            isRefreshing = isRefreshingHomeFeed,
                            onRefresh = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPullRefreshHomeFeed()
                            },
                            state = homePullState,
                            indicator = {
                                PullToRefreshDefaults.Indicator(
                                    state = homePullState,
                                    isRefreshing = isRefreshingHomeFeed,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.align(Alignment.TopCenter)
                                )
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("home_pull_to_refresh")
                        ) {
                            LazyColumn(
                                state = homeListState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("home_endless_feed_list"),
                                contentPadding = PaddingValues(
                                    start = 18.dp,
                                    end = 18.dp,
                                    top = 4.dp,
                                    bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
                                )
                            ) {
                                homeEndlessFeedItems(
                                    isOnline = isOnline,
                                    discoveryState = homeDiscoveryState,
                                    quickResumeItems = quickResumeItems,
                                    primaryShelves = homeDiscoveryShelves,
                                    endlessShelves = endlessDiscoveryShelves,
                                    isLoadingMore = isLoadingMoreFeed,
                                    suggestedPlaylists = suggestedPlaylists,
                                    onlineMixes = onlineMixes,
                                    extendingShelfIds = extendingShelfIds,
                                    artists = artists,
                                    pickedArtistNames = pickedArtistNames,
                                    artistAvatarUrls = artistAvatarUrls,
                                    settledArtistAvatars = settledArtistAvatars,
                                    latestTaskByTrack = latestTaskByTrack,
                                    activeTrackStatus = activeTrackStatus,
                                    onRefresh = onRefreshHomeFeed,
                                    onOpenInternetSettings = onOpenInternetSettings,
                                    onGoToLibrary = onGoToLibrary,
                                    onOpenLikedSongs = {
                                        onFilterChange(LibraryFilter.FAVORITES)
                                        onGoToLibrary()
                                    },
                                    onPlayQuickResumeTrack = { track ->
                                        val idx = allTracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                                        val queue = if (allTracks.isNotEmpty()) allTracks else listOf(track)
                                        onPlayTrackAt(queue, idx, false)
                                    },
                                    onPlayQuickResumeStreamedTrack = { recent ->
                                        val online = recent.toOnlineTrack()
                                        onStreamOnlineTrack(online, listOf(online))
                                    },
                                    onOpenLocalPlaylist = onOpenPlaylist,
                                    onResolveArtistAvatar = onResolveArtistAvatar,
                                    onOpenArtist = onOpenArtist,
                                    onOpenSuggestedMix = onOpenSuggestedMix,
                                    onOpenOnlineMix = onOpenOnlineMix,
                                    onOpenRecommendedPlaylist = onOpenRecommendedPlaylist,
                                    onOpenOnlineAlbum = onOpenOnlineAlbum,
                                    onOpenOnlinePlaylist = onOpenOnlinePlaylist,
                                    onExtendShelf = onExtendShelf,
                                    onStreamTrack = onStreamOnlineTrack,
                                    onDownloadTrack = onDownloadOnlineTrack,
                                    wrappedHighlight = wrappedHighlight,
                                    onOpenWrappedHighlight = onOpenWrapped,
                                    onDismissWrappedHighlight = onDismissWrappedHighlight
                                )
                            }
                        }
                    }
                }

                AppSurfaceMode.LIBRARY -> {
                    // Sliding spring-thumb 3-Way Segmented Switcher (44dp Fitts's Law targets)
                    SlidingSegmentedPillBar(
                        labels = remember { LibraryTab.entries.map { it.label } },
                        selectedIndex = activeLibraryTab.ordinal,
                        onSelect = { index ->
                            when (LibraryTab.entries[index]) {
                                LibraryTab.SONGS -> {
                                    if (filter == LibraryFilter.PLAYLISTS || filter == LibraryFilter.ARTISTS) {
                                        onFilterChange(LibraryFilter.ALL)
                                    }
                                }
                                LibraryTab.PLAYLISTS -> onFilterChange(LibraryFilter.PLAYLISTS)
                                LibraryTab.ARTISTS -> onFilterChange(LibraryFilter.ARTISTS)
                            }
                        },
                        testTagForIndex = { index ->
                            "library_tab_${LibraryTab.entries[index].name.lowercase()}"
                        },
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 4.dp)
                    )

                    AnimatedVisibility(visible = showLibraryProtectionCard) {
                        LibraryProtectionCard(
                            songCount = allTracksCount,
                            playlistCount = playlists.size,
                            onDismiss = onDismissLibraryProtectionCard,
                            onSignedInSuccess = onLibrarySignInSuccess,
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .widthIn(max = 560.dp)
                                .padding(horizontal = 18.dp, vertical = 6.dp)
                        )
                    }

                    AnimatedContent(
                        targetState = activeLibraryTab,
                        transitionSpec = {
                            val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                            (slideInHorizontally(
                                animationSpec = tween(220, easing = FastOutSlowInEasing),
                                initialOffsetX = { (it * 0.12f * dir).toInt() }
                            ) + fadeIn(tween(180))) togetherWith
                                (slideOutHorizontally(
                                    animationSpec = tween(170, easing = FastOutSlowInEasing),
                                    targetOffsetX = { (-it * 0.10f * dir).toInt() }
                                ) + fadeOut(tween(140)))
                        },
                        label = "library_tab_switch",
                        modifier = Modifier.weight(1f)
                    ) { currentLibTab ->
                    Column(modifier = Modifier.fillMaxSize()) {
                    when (currentLibTab) {
                        LibraryTab.PLAYLISTS -> {
                            PlaylistsInlineSection(
                                playlists = playlists,
                                onOpenPlaylist = onOpenPlaylist,
                                onCreatePlaylist = onCreatePlaylist,
                                onRenamePlaylist = onRenamePlaylist,
                                onDeletePlaylist = onDeletePlaylist,
                                gridState = libraryPlaylistsGridState,
                                bottomInsetPadding = bottomInsetPadding
                            )
                        }

                        LibraryTab.ARTISTS -> {
                            ArtistGridSection(
                                artists = artists,
                                avatarUrls = artistAvatarUrls,
                                settledArtistAvatars = settledArtistAvatars,
                                isOnline = isOnline,
                                onOpenArtist = onOpenArtist,
                                onResolveArtistAvatar = onResolveArtistAvatar,
                                gridState = libraryArtistsGridState,
                                bottomInsetPadding = bottomInsetPadding
                            )
                        }

                        LibraryTab.SONGS -> {
                            val songFilters = listOf(
                                LibraryFilter.ALL to R.string.filter_all,
                                LibraryFilter.RECENT to R.string.filter_recent,
                                LibraryFilter.FAVORITES to R.string.filter_favorites,
                                LibraryFilter.FRESH to R.string.filter_fresh,
                                LibraryFilter.LOCAL to R.string.filter_local
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(songFilters) { (itemFilter, labelRes) ->
                                    val selected = filter == itemFilter
                                    val chipInteraction = remember { MutableInteractionSource() }
                                    val chipBg by animateColorAsState(
                                        targetValue = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerLow
                                        },
                                        animationSpec = tween(180),
                                        label = "song_filter_chip_bg"
                                    )
                                    val chipFg by animateColorAsState(
                                        targetValue = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        animationSpec = tween(180),
                                        label = "song_filter_chip_fg"
                                    )
                                    Surface(
                                        onClick = { onFilterChange(itemFilter) },
                                        shape = CircleShape,
                                        color = chipBg,
                                        interactionSource = chipInteraction,
                                        modifier = Modifier
                                            .height(40.dp)
                                            .tactilePressScale(chipInteraction, pressedScale = 0.94f)
                                            .testTag("filter_chip_${itemFilter.name.lowercase()}")
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 16.dp)
                                        ) {
                                            Text(
                                                text = stringResource(labelRes),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                color = chipFg
                                            )
                                        }
                                    }
                                }
                            }

                            if (allTracksCount == 0 && isImporting) {
                                TrackListSkeleton(
                                    count = 7,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    artworkSize = 48.dp,
                                    artworkCornerRadius = 11.dp
                                )
                            } else if (allTracksCount == 0) {
                                EmptyStageWelcome(
                                    onOpenSearch = onOpenSearch,
                                    onTriggerDeviceScan = onTriggerDeviceScan,
                                    bottomInsetPadding = bottomInsetPadding
                                )
                            } else if (tracks.isEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(
                                            start = 28.dp,
                                            end = 28.dp,
                                            bottom = bottomInsetPadding.calculateBottomPadding() + 24.dp
                                        ),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.size(64.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.MusicNote,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(28.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(14.dp))
                                    Text(
                                        text = when (filter) {
                                            LibraryFilter.RECENT -> "No recently listened songs yet"
                                            LibraryFilter.FRESH -> "No fresh downloads yet"
                                            LibraryFilter.FAVORITES -> "No favorites yet — swipe left on any song"
                                            LibraryFilter.LOCAL -> "No local audio files imported yet"
                                            else -> "No songs found"
                                        },
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            } else {
                                val libraryPullState = rememberPullToRefreshState()
                                PullToRefreshBox(
                                    isRefreshing = isImporting,
                                    onRefresh = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onScanDeviceAudio()
                                    },
                                    state = libraryPullState,
                                    indicator = {
                                        PullToRefreshDefaults.Indicator(
                                            state = libraryPullState,
                                            isRefreshing = isImporting,
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.align(Alignment.TopCenter)
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("library_pull_to_refresh")
                                ) {
                                LazyColumn(
                                    state = librarySongsListState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 2.dp,
                                        bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    item(key = "library_actions", contentType = "library_actions") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 4.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Text(
                                                text = "${tracks.size} ${if (tracks.size == 1) "song" else "songs"}",
                                                style = com.example.ui.theme.MonoNumericStyle,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.weight(1f)
                                            )
                                            FilledTonalButton(
                                                onClick = {
                                                    onPlayTrackAt(tracks, tracks.indices.random(), true)
                                                },
                                                shape = CircleShape,
                                                colors = ButtonDefaults.filledTonalButtonColors(
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                                    contentColor = MaterialTheme.colorScheme.onSurface
                                                ),
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                                modifier = Modifier
                                                    .height(44.dp)
                                                    .testTag("library_shuffle_btn")
                                            ) {
                                                Icon(
                                                    Icons.Filled.Shuffle,
                                                    null,
                                                    tint = MaterialTheme.colorScheme.tertiary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = stringResource(R.string.action_shuffle),
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                            }
                                            Button(
                                                onClick = { onPlayTrackAt(tracks, 0, false) },
                                                shape = CircleShape,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                                ),
                                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                                                modifier = Modifier
                                                    .height(44.dp)
                                                    .testTag("library_play_all_btn")
                                            ) {
                                                Icon(Icons.Outlined.PlayCircle, null, Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = stringResource(R.string.action_play_all),
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                            }
                                        }
                                    }

                                    itemsIndexed(
                                        items = tracks,
                                        key = { _, t -> t.id },
                                        contentType = { _, _ -> "library_track_row" }
                                    ) { index, track ->
                                        TrackRowItem(
                                            track = track,
                                            isCurrentTrack = activeTrackStatus.matchesLocalTrack(track.id),
                                            isPlaying = activeTrackStatus.isPlaying,
                                            onClick = { onPlayTrackAt(tracks, index, null) },
                                            onToggleFavorite = { onToggleFavorite(track) },
                                            onPlayNext = { onPlayNext(track) },
                                            onAddToQueue = { onAddToQueue(track) },
                                            onAddToPlaylist = { onAddToPlaylist(track) },
                                            onMatchSpotifyCover = { onMatchSpotifyCover(track) },
                                            onSearchLyrics = { onSearchLyrics(track) },
                                            onGoToArtist = { onOpenArtist(track.artist) },
                                            onEditMetadata = { onEditMetadata(track) },
                                            onExportToPublicMusic = { onExportTrackToPublicMusic(track) },
                                            onDelete = { onDeleteTrack(track) },
                                            modifier = Modifier.animateItem()
                                        )
                                    }
                                }
                                }
                            }
                        }
                    }
                    }
                    }
                }
            }
            }
            }
        }
    }
}

@Composable
private fun EmptyStageWelcome(
    onOpenSearch: () -> Unit,
    onTriggerDeviceScan: () -> Unit,
    bottomInsetPadding: PaddingValues
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 28.dp,
                end = 28.dp,
                top = 16.dp,
                bottom = bottomInsetPadding.calculateBottomPadding() + 24.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.size(76.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.empty_library_title),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.empty_library_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = onOpenSearch,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("empty_search_music_btn")
            ) {
                Icon(Icons.Filled.Search, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Find Music")
            }
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(
                onClick = onTriggerDeviceScan,
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("empty_scan_device_btn")
            ) {
                Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_scan_device))
            }
        }
    }
}

@Composable
private fun ArtistGridSection(
    artists: List<ArtistSummary>,
    avatarUrls: Map<String, String>,
    settledArtistAvatars: Set<String>,
    isOnline: Boolean,
    onOpenArtist: (String) -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
    gridState: LazyGridState = rememberLazyGridState(),
    bottomInsetPadding: PaddingValues
) {
    if (artists.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = 28.dp,
                    end = 28.dp,
                    bottom = bottomInsetPadding.calculateBottomPadding() + 24.dp
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "No artists yet.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 104.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("artist_grid"),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 10.dp,
            bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        gridItems(
            items = artists,
            key = { it.name },
            contentType = { "artist_grid_card" }
        ) { artist ->
            LaunchedEffect(artist.name, isOnline) {
                if (isOnline) {
                    onResolveArtistAvatar(artist.name)
                }
            }
            val remoteImageUrl = avatarUrls[artist.name]
            val isPendingAvatar = isOnline &&
                remoteImageUrl.isNullOrBlank() &&
                artist.fallbackCoverPath.isNullOrBlank() &&
                artist.name.trim() !in settledArtistAvatars
            val artistInteraction = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateItem()
                    .tactilePressScale(artistInteraction, pressedScale = 0.94f)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(
                        interactionSource = artistInteraction,
                        indication = null
                    ) { onOpenArtist(artist.name) }
                    .padding(vertical = 6.dp)
                    .testTag("artist_card_${artist.name}"),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.size(92.dp)
                ) {
                    Box(
                        modifier = Modifier.padding(3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        AlbumArtwork(
                            localPath = if (remoteImageUrl.isNullOrBlank()) artist.fallbackCoverPath else null,
                            remoteUrl = remoteImageUrl,
                            size = 84.dp,
                            cornerRadius = 42.dp,
                            tier = ArtworkTier.PORTRAIT,
                            isPendingSource = isPendingAvatar,
                            fallbackSeed = artist.name
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = artist.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
