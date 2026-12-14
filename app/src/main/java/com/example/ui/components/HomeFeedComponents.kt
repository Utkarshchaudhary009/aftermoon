package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlinePlaylist
import com.example.data.api.OnlineTrack
import com.example.data.discovery.HomeDiscoveryBundle
import com.example.data.discovery.HomeDiscoveryShelf
import com.example.data.discovery.OnlineMixItem
import com.example.data.discovery.RecommendedPlaylistItem
import com.example.data.discovery.SuggestedPlaylist
import com.example.data.discovery.WrappedBannerHighlight
import com.example.data.discovery.WrappedPeriod
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.playback.ActiveTrackStatus
import com.example.ui.theme.MonoNumericStyle
import com.example.ui.viewmodel.ArtistSummary
import com.example.ui.viewmodel.UiLoadState
import kotlinx.coroutines.flow.distinctUntilChanged

private val activeDownloadStatuses = setOf(
    DownloadStatus.QUEUED,
    DownloadStatus.RESOLVING,
    DownloadStatus.DOWNLOADING,
    DownloadStatus.TAGGING
)

/**
 * Editorial, multi-format discovery Home feed modeled after Apple Music, Spotify, and YouTube Music:
 *  - Clean top start: Your Artists rail → Unified Mixes rail (Always-Available Personal Mixes + Online Discovery Mixes)
 *  - Snapping, auto-extending horizontal shelves (Quick Picks, Album Rails, Artist Rails, Curated Playlists)
 *  - Double-buffered endless themed chapters on vertical scroll with 0ms pop latency
 *  - Position-free [ActiveTrackStatus] so 250ms playback ticks never recompose feed lists
 */
fun LazyListScope.homeEndlessFeedItems(
    isOnline: Boolean,
    discoveryState: UiLoadState<HomeDiscoveryBundle>,
    quickResumeItems: List<QuickResumeItem>,
    primaryShelves: List<HomeDiscoveryShelf>,
    endlessShelves: List<HomeDiscoveryShelf>,
    isLoadingMore: Boolean,
    suggestedPlaylists: List<SuggestedPlaylist>,
    onlineMixes: List<OnlineMixItem>,
    extendingShelfIds: Set<String>,
    artists: List<ArtistSummary>,
    pickedArtistNames: List<String>,
    artistAvatarUrls: Map<String, String>,
    settledArtistAvatars: Set<String> = emptySet(),
    latestTaskByTrack: Map<String, DownloadTaskEntity?>,
    activeTrackStatus: ActiveTrackStatus,
    onRefresh: () -> Unit,
    onOpenInternetSettings: () -> Unit,
    onGoToLibrary: () -> Unit,
    onOpenLikedSongs: () -> Unit,
    onPlayQuickResumeTrack: (com.example.data.local.TrackEntity) -> Unit,
    onPlayQuickResumeStreamedTrack: (com.example.data.local.RecentStreamedTrack) -> Unit = {},
    onOpenLocalPlaylist: (Long) -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenSuggestedMix: (SuggestedPlaylist) -> Unit,
    onOpenOnlineMix: (OnlineMixItem) -> Unit,
    onOpenRecommendedPlaylist: (RecommendedPlaylistItem) -> Unit,
    onOpenOnlineAlbum: (OnlineAlbum) -> Unit,
    onOpenOnlinePlaylist: (OnlinePlaylist) -> Unit,
    onExtendShelf: (String) -> Unit,
    onStreamTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadTrack: (OnlineTrack) -> Unit,
    wrappedHighlight: WrappedBannerHighlight? = null,
    onOpenWrappedHighlight: (WrappedPeriod) -> Unit = {},
    onDismissWrappedHighlight: (String) -> Unit = {}
) {
    // -1. Contextual Monthly / Yearly AfterLife Wrapped Highlight Banner (dismissible)
    if (wrappedHighlight != null) {
        item(key = "home_wrapped_${wrappedHighlight.bannerKey}", contentType = "wrapped_highlight") {
            Column(modifier = Modifier.animateItem()) {
                Spacer(Modifier.height(6.dp))
                HomeWrappedHighlightBanner(
                    highlight = wrappedHighlight,
                    onOpenStory = { onOpenWrappedHighlight(wrappedHighlight.period) },
                    onDismiss = { onDismissWrappedHighlight(wrappedHighlight.bannerKey) }
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // 0. Personal 2x3 Quick Resume Grid (Liked Songs, Playlists, Recent Local + Streamed Tracks)
    if (quickResumeItems.isNotEmpty()) {
        item(key = "home_quick_resume", contentType = "quick_resume_grid") {
            Spacer(Modifier.height(6.dp))
            QuickResumeGrid(
                items = quickResumeItems,
                activeTrackStatus = activeTrackStatus,
                onOpenLikedSongs = onOpenLikedSongs,
                onPlayTrack = onPlayQuickResumeTrack,
                onPlayStreamedTrack = onPlayQuickResumeStreamedTrack,
                onOpenPlaylist = onOpenLocalPlaylist
            )
            Spacer(Modifier.height(14.dp))
        }
    }

    val topArtistsToDisplay: List<ArtistSummary> = buildList {
        val seen = HashSet<String>()
        for (artist in artists) {
            if (seen.add(artist.name.trim().lowercase())) {
                add(artist)
            }
        }
        for (picked in pickedArtistNames) {
            val cleaned = picked.trim()
            if (cleaned.isNotBlank() && seen.add(cleaned.lowercase())) {
                add(ArtistSummary(name = cleaned, trackCount = 0, albumCount = 0, fallbackCoverPath = null))
            }
        }
    }.take(16)

    // 1. Artists rail (chunked per Miller's Law)
    if (topArtistsToDisplay.isNotEmpty()) {
        item(key = "home_top_artists", contentType = "artists_rail") {
            TopArtistsSnappingRail(
                artists = topArtistsToDisplay,
                artistAvatarUrls = artistAvatarUrls,
                settledArtistAvatars = settledArtistAvatars,
                isOnline = isOnline,
                onRefresh = onRefresh,
                onResolveArtistAvatar = onResolveArtistAvatar,
                onOpenArtist = onOpenArtist
            )
        }
    }

    // 2. Unified Mixes rail: Always-Available Personal Mixes + Bonus Online Discovery Mixes right alongside
    val visibleOnlineMixes = if (isOnline) onlineMixes else emptyList()
    if (suggestedPlaylists.isNotEmpty() || visibleOnlineMixes.isNotEmpty()) {
        item(key = "home_mixes_row", contentType = "mixes_rail") {
            UnifiedMixesSnappingRail(
                personalMixes = suggestedPlaylists,
                onlineMixes = visibleOnlineMixes,
                topPadding = if (topArtistsToDisplay.isNotEmpty()) 22.dp else 8.dp,
                showRefreshAction = topArtistsToDisplay.isEmpty(),
                onRefresh = onRefresh,
                onOpenPersonalMix = onOpenSuggestedMix,
                onOpenOnlineMix = onOpenOnlineMix
            )
        }
    }

    // 3. Offline / Loading / Error states for primary discovery shelves
    if (!isOnline && primaryShelves.isEmpty()) {
        item(key = "home_discovery_offline", contentType = "offline_notice") {
            Spacer(Modifier.height(16.dp))
            OfflineNoticeCard(
                title = "You're offline",
                message = "Turn on Wi-Fi or mobile data to discover new songs, albums, and online mixes.",
                onOpenInternetSettings = onOpenInternetSettings,
                secondaryActionLabel = "Go to Library",
                onSecondaryAction = onGoToLibrary
            )
        }
    } else when (discoveryState) {
        is UiLoadState.Loading, UiLoadState.Idle -> {
            if (primaryShelves.isEmpty()) {
                item(key = "home_discovery_skeleton", contentType = "skeleton") {
                    Spacer(Modifier.height(14.dp))
                    FeedTrackDeckSurface {
                        TrackListSkeleton(
                            count = 5,
                            artworkSize = 48.dp,
                            artworkCornerRadius = 11.dp,
                            horizontalPadding = 8.dp
                        )
                    }
                }
            }
        }

        is UiLoadState.Error -> {
            if (primaryShelves.isEmpty()) {
                item(key = "home_discovery_error", contentType = "error_card") {
                    Spacer(Modifier.height(14.dp))
                    FeedTrackDeckSurface {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Couldn't load fresh discovery right now.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onRefresh) { Text("Retry") }
                        }
                    }
                }
            }
        }

        is UiLoadState.Success -> {
            val remotePlaylists = discoveryState.data.recommendedPlaylists
            if (remotePlaylists.isNotEmpty()) {
                item(key = "home_remote_playlists", contentType = "remote_playlists_rail") {
                    val rowState = rememberLazyListState()
                    val fling = rememberSnapFlingBehavior(
                        lazyListState = rowState,
                        snapPosition = SnapPosition.Start
                    )
                    CleanSectionHeader(title = "Playlists")
                    LazyRow(
                        state = rowState,
                        flingBehavior = fling,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        modifier = Modifier.testTag("home_recommended_playlists_row")
                    ) {
                        items(
                            items = remotePlaylists,
                            key = { it.playlistId },
                            contentType = { "remote_playlist_card" }
                        ) { playlist ->
                            CleanPlaylistArtworkCard(
                                playlist = playlist,
                                onClick = { onOpenRecommendedPlaylist(playlist) }
                            )
                        }
                    }
                }
            }
        }
    }

    // 4. Primary Editorial Discovery Shelves + Double-Buffered Endless Chapters
    val allShelves = primaryShelves + endlessShelves
    allShelves.forEachIndexed { idx, shelf ->
        discoveryShelfItem(
            shelf = shelf,
            isFirstShelf = idx == 0 && topArtistsToDisplay.isEmpty() && suggestedPlaylists.isEmpty() && visibleOnlineMixes.isEmpty(),
            isExtending = shelf.id in extendingShelfIds,
            latestTaskByTrack = latestTaskByTrack,
            activeTrackStatus = activeTrackStatus,
            onOpenArtist = onOpenArtist,
            onOpenOnlineAlbum = onOpenOnlineAlbum,
            onOpenOnlinePlaylist = onOpenOnlinePlaylist,
            onExtendShelf = onExtendShelf,
            onStreamTrack = onStreamTrack,
            onDownloadTrack = onDownloadTrack
        )
    }

    // 5. Subtle shimmer loader only if the user outruns the double-buffered prefetcher
    if (isLoadingMore) {
        item(key = "endless_feed_loader", contentType = "skeleton") {
            Spacer(Modifier.height(16.dp))
            FeedTrackDeckSurface(modifier = Modifier.testTag("endless_feed_loading")) {
                TrackListSkeleton(
                    count = 3,
                    artworkSize = 48.dp,
                    artworkCornerRadius = 11.dp,
                    horizontalPadding = 8.dp
                )
            }
        }
    }
}

@Composable
private fun TopArtistsSnappingRail(
    artists: List<ArtistSummary>,
    artistAvatarUrls: Map<String, String>,
    settledArtistAvatars: Set<String>,
    isOnline: Boolean,
    onRefresh: () -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
    onOpenArtist: (String) -> Unit
) {
    val rowState = rememberLazyListState()
    val fling = rememberSnapFlingBehavior(
        lazyListState = rowState,
        snapPosition = SnapPosition.Start
    )
    CleanSectionHeader(
        title = "Artists",
        topPadding = 6.dp,
        trailingAction = {
            IconButton(
                onClick = onRefresh,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("home_refresh_recommendations_btn")
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Refresh discovery feed",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    )
    LazyRow(
        state = rowState,
        flingBehavior = fling,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
        modifier = Modifier.testTag("home_top_artists_row")
    ) {
        items(
            items = artists,
            key = { it.name },
            contentType = { "artist_tile" }
        ) { artist ->
            val avatarUrl = artistAvatarUrls[artist.name]
            LaunchedEffect(artist.name, isOnline) {
                if (isOnline) {
                    onResolveArtistAvatar(artist.name)
                }
            }
            val isPendingAvatar = isOnline &&
                avatarUrl.isNullOrBlank() &&
                artist.fallbackCoverPath.isNullOrBlank() &&
                artist.name.trim() !in settledArtistAvatars
            ArtistPortraitTile(
                name = artist.name,
                localFallbackPath = artist.fallbackCoverPath,
                remoteImageUrl = avatarUrl,
                isPendingAvatar = isPendingAvatar,
                onClick = { onOpenArtist(artist.name) }
            )
        }
    }
}

@Composable
private fun UnifiedMixesSnappingRail(
    personalMixes: List<SuggestedPlaylist>,
    onlineMixes: List<OnlineMixItem>,
    topPadding: Dp,
    showRefreshAction: Boolean,
    onRefresh: () -> Unit,
    onOpenPersonalMix: (SuggestedPlaylist) -> Unit,
    onOpenOnlineMix: (OnlineMixItem) -> Unit
) {
    val context = LocalContext.current
    val rowState = rememberLazyListState()
    val fling = rememberSnapFlingBehavior(
        lazyListState = rowState,
        snapPosition = SnapPosition.Start
    )

    // Pre-warm upcoming online mix collage covers as user swipes horizontally
    LaunchedEffect(rowState, personalMixes.size, onlineMixes) {
        if (onlineMixes.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            rowState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        }
            .distinctUntilChanged()
            .collect { lastVisible ->
                val startOnlineIdx = (lastVisible - personalMixes.size).coerceAtLeast(0)
                val upcomingUrls = onlineMixes
                    .drop(startOnlineIdx)
                    .take(4)
                    .flatMap { it.coverUrls }
                if (upcomingUrls.isNotEmpty()) {
                    prefetchArtworkUrls(context, upcomingUrls, ArtworkTier.MOSAIC_TILE)
                }
            }
    }

    CleanSectionHeader(
        title = "Mixes",
        topPadding = topPadding,
        trailingAction = if (showRefreshAction) {
            {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("home_refresh_recommendations_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Refresh discovery feed",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        } else null
    )

    LazyRow(
        state = rowState,
        flingBehavior = fling,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
        modifier = Modifier.testTag("home_mixes_collage_row")
    ) {
        // Personal Mixes first (always available offline AND online: Favorites, Recent, Time-of-Day, etc.)
        items(
            items = personalMixes,
            key = { "personal_${it.id}" },
            contentType = { "mix_card" }
        ) { mix ->
            FourCoverMixCard(
                playlist = mix,
                onClick = { onOpenPersonalMix(mix) }
            )
        }
        // Bonus Online Discovery Mixes right alongside whenever online
        items(
            items = onlineMixes,
            key = { "online_${it.id}" },
            contentType = { "online_mix_card" }
        ) { mix ->
            OnlineFourCoverMixCard(
                mix = mix,
                onClick = { onOpenOnlineMix(mix) }
            )
        }
    }
}

private fun LazyListScope.discoveryShelfItem(
    shelf: HomeDiscoveryShelf,
    isFirstShelf: Boolean,
    isExtending: Boolean,
    latestTaskByTrack: Map<String, DownloadTaskEntity?>,
    activeTrackStatus: ActiveTrackStatus,
    onOpenArtist: (String) -> Unit,
    onOpenOnlineAlbum: (OnlineAlbum) -> Unit,
    onOpenOnlinePlaylist: (OnlinePlaylist) -> Unit,
    onExtendShelf: (String) -> Unit,
    onStreamTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadTrack: (OnlineTrack) -> Unit
) {
    val topGap = if (isFirstShelf) 6.dp else 22.dp

    when (shelf) {
        is HomeDiscoveryShelf.HeroSpotlight -> {
            item(key = "shelf_${shelf.id}", contentType = "hero") {
                Spacer(Modifier.height(topGap))
                EditorialHeroSpotlightCard(
                    shelf = shelf,
                    onClick = {
                        when {
                            shelf.album != null -> onOpenOnlineAlbum(shelf.album)
                            shelf.track != null -> onStreamTrack(
                                shelf.track,
                                shelf.queueTracks.ifEmpty { listOf(shelf.track) }
                            )
                        }
                    }
                )
            }
        }

        is HomeDiscoveryShelf.QuickPicks -> {
            item(key = "shelf_${shelf.id}", contentType = "quick_picks") {
                QuickPicksShelfRow(
                    shelf = shelf,
                    topGap = topGap,
                    isExtending = isExtending,
                    latestTaskByTrack = latestTaskByTrack,
                    activeTrackStatus = activeTrackStatus,
                    onExtend = { onExtendShelf(shelf.id) },
                    onStreamTrack = onStreamTrack,
                    onOpenArtist = onOpenArtist,
                    onDownloadTrack = onDownloadTrack
                )
            }
        }

        is HomeDiscoveryShelf.AlbumRail -> {
            item(key = "shelf_${shelf.id}", contentType = "album_rail") {
                AlbumShelfRow(
                    shelf = shelf,
                    topGap = topGap,
                    isExtending = isExtending,
                    onExtend = { onExtendShelf(shelf.id) },
                    onOpenOnlineAlbum = onOpenOnlineAlbum
                )
            }
        }

        is HomeDiscoveryShelf.CuratedPlaylists -> {
            item(key = "shelf_${shelf.id}", contentType = "playlist_rail") {
                CuratedPlaylistsShelfRow(
                    shelf = shelf,
                    topGap = topGap,
                    isExtending = isExtending,
                    onExtend = { onExtendShelf(shelf.id) },
                    onOpenOnlinePlaylist = onOpenOnlinePlaylist
                )
            }
        }

        is HomeDiscoveryShelf.ArtistRail -> {
            item(key = "shelf_${shelf.id}", contentType = "artist_rail") {
                ArtistShelfRow(
                    shelf = shelf,
                    topGap = topGap,
                    isExtending = isExtending,
                    onExtend = { onExtendShelf(shelf.id) },
                    onOpenArtist = onOpenArtist
                )
            }
        }

        is HomeDiscoveryShelf.TrackDeck -> {
            item(key = "shelf_${shelf.id}", contentType = "track_deck") {
                CleanSectionHeader(
                    title = shelf.title,
                    subtitle = shelf.subtitle,
                    topPadding = topGap
                )
                FeedTrackDeckSurface(modifier = Modifier.testTag("track_deck_${shelf.id}")) {
                    TrackCardList(
                        tracks = shelf.tracks,
                        queueTracks = shelf.tracks,
                        latestTaskByTrack = latestTaskByTrack,
                        activeTrackStatus = activeTrackStatus,
                        onStreamTrack = onStreamTrack,
                        onOpenArtist = onOpenArtist,
                        onDownloadTrack = onDownloadTrack
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickPicksShelfRow(
    shelf: HomeDiscoveryShelf.QuickPicks,
    topGap: Dp,
    isExtending: Boolean,
    latestTaskByTrack: Map<String, DownloadTaskEntity?>,
    activeTrackStatus: ActiveTrackStatus,
    onExtend: () -> Unit,
    onStreamTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onOpenArtist: (String) -> Unit,
    onDownloadTrack: (OnlineTrack) -> Unit
) {
    val context = LocalContext.current
    val columns = remember(shelf.tracks) { shelf.tracks.chunked(3) }
    val rowState = rememberLazyListState()
    val fling = rememberSnapFlingBehavior(
        lazyListState = rowState,
        snapPosition = SnapPosition.Start
    )

    // Pre-warm upcoming column covers + trigger seamless horizontal extension at total - 2
    LaunchedEffect(rowState, columns.size, shelf.canExtend, isExtending) {
        snapshotFlow {
            val info = rowState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to total
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                val lookaheadUrls = columns
                    .drop(lastVisible + 1)
                    .take(3)
                    .flatten()
                    .mapNotNull { it.coverUrl }
                if (lookaheadUrls.isNotEmpty()) {
                    prefetchArtworkUrls(context, lookaheadUrls, ArtworkTier.THUMBNAIL)
                }
                if (shelf.canExtend && !isExtending && total > 0 && lastVisible >= total - 2) {
                    onExtend()
                }
            }
    }

    CleanSectionHeader(
        title = shelf.title,
        subtitle = shelf.subtitle,
        topPadding = topGap
    )
    LazyRow(
        state = rowState,
        flingBehavior = fling,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
        modifier = Modifier.testTag("quick_picks_${shelf.id}")
    ) {
        items(
            items = columns.indices.toList(),
            key = { "${shelf.id}_col_$it" },
            contentType = { "quick_picks_col" }
        ) { colIdx ->
            val colTracks = columns[colIdx]
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.65.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.width(304.dp)
            ) {
                TrackCardList(
                    tracks = colTracks,
                    queueTracks = shelf.tracks,
                    latestTaskByTrack = latestTaskByTrack,
                    activeTrackStatus = activeTrackStatus,
                    onStreamTrack = onStreamTrack,
                    onOpenArtist = onOpenArtist,
                    onDownloadTrack = onDownloadTrack
                )
            }
        }
        if (isExtending) {
            item(key = "${shelf.id}_extending", contentType = "quick_picks_skeleton") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.65.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.width(304.dp)
                ) {
                    TrackListSkeleton(
                        count = 3,
                        artworkSize = 48.dp,
                        artworkCornerRadius = 11.dp,
                        horizontalPadding = 8.dp
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumShelfRow(
    shelf: HomeDiscoveryShelf.AlbumRail,
    topGap: Dp,
    isExtending: Boolean,
    onExtend: () -> Unit,
    onOpenOnlineAlbum: (OnlineAlbum) -> Unit
) {
    val context = LocalContext.current
    val rowState = rememberLazyListState()
    val fling = rememberSnapFlingBehavior(
        lazyListState = rowState,
        snapPosition = SnapPosition.Start
    )

    LaunchedEffect(rowState, shelf.albums.size, shelf.canExtend, isExtending) {
        snapshotFlow {
            val info = rowState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to total
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                val lookahead = shelf.albums.drop(lastVisible + 1).take(4).mapNotNull { it.artworkUrl }
                if (lookahead.isNotEmpty()) {
                    prefetchArtworkUrls(context, lookahead, ArtworkTier.PORTRAIT)
                }
                if (shelf.canExtend && !isExtending && total > 0 && lastVisible >= total - 2) {
                    onExtend()
                }
            }
    }

    CleanSectionHeader(
        title = shelf.title,
        subtitle = shelf.subtitle,
        topPadding = topGap
    )
    LazyRow(
        state = rowState,
        flingBehavior = fling,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
        modifier = Modifier.testTag("album_rail_${shelf.id}")
    ) {
        items(
            items = shelf.albums,
            key = { "${shelf.id}_${it.id}" },
            contentType = { "album_card" }
        ) { album ->
            EditorialAlbumCard(
                album = album,
                onClick = { onOpenOnlineAlbum(album) }
            )
        }
    }
}

@Composable
private fun CuratedPlaylistsShelfRow(
    shelf: HomeDiscoveryShelf.CuratedPlaylists,
    topGap: Dp,
    isExtending: Boolean,
    onExtend: () -> Unit,
    onOpenOnlinePlaylist: (OnlinePlaylist) -> Unit
) {
    val context = LocalContext.current
    val rowState = rememberLazyListState()
    val fling = rememberSnapFlingBehavior(
        lazyListState = rowState,
        snapPosition = SnapPosition.Start
    )

    LaunchedEffect(rowState, shelf.playlists.size, shelf.canExtend, isExtending) {
        snapshotFlow {
            val info = rowState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to total
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                val lookahead = shelf.playlists.drop(lastVisible + 1).take(4).mapNotNull { it.artworkUrl }
                if (lookahead.isNotEmpty()) {
                    prefetchArtworkUrls(context, lookahead, ArtworkTier.PORTRAIT)
                }
                if (shelf.canExtend && !isExtending && total > 0 && lastVisible >= total - 2) {
                    onExtend()
                }
            }
    }

    CleanSectionHeader(
        title = shelf.title,
        subtitle = shelf.subtitle,
        topPadding = topGap
    )
    LazyRow(
        state = rowState,
        flingBehavior = fling,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
        modifier = Modifier.testTag("curated_playlists_${shelf.id}")
    ) {
        items(
            items = shelf.playlists,
            key = { "${shelf.id}_${it.id}" },
            contentType = { "playlist_card" }
        ) { playlist ->
            EditorialOnlinePlaylistCard(
                playlist = playlist,
                onClick = { onOpenOnlinePlaylist(playlist) }
            )
        }
    }
}

@Composable
private fun ArtistShelfRow(
    shelf: HomeDiscoveryShelf.ArtistRail,
    topGap: Dp,
    isExtending: Boolean,
    onExtend: () -> Unit,
    onOpenArtist: (String) -> Unit
) {
    val context = LocalContext.current
    val rowState = rememberLazyListState()
    val fling = rememberSnapFlingBehavior(
        lazyListState = rowState,
        snapPosition = SnapPosition.Start
    )

    LaunchedEffect(rowState, shelf.artists.size, shelf.canExtend, isExtending) {
        snapshotFlow {
            val info = rowState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to total
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                val lookahead = shelf.artists.drop(lastVisible + 1).take(5).mapNotNull { it.imageUrl }
                if (lookahead.isNotEmpty()) {
                    prefetchArtworkUrls(context, lookahead, ArtworkTier.PORTRAIT)
                }
                if (shelf.canExtend && !isExtending && total > 0 && lastVisible >= total - 2) {
                    onExtend()
                }
            }
    }

    CleanSectionHeader(
        title = shelf.title,
        subtitle = shelf.subtitle,
        topPadding = topGap
    )
    LazyRow(
        state = rowState,
        flingBehavior = fling,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
        modifier = Modifier.testTag("artist_rail_${shelf.id}")
    ) {
        items(
            items = shelf.artists,
            key = { "${shelf.id}_${it.artistId}_${it.name}" },
            contentType = { "artist_tile" }
        ) { artist ->
            ArtistPortraitTile(
                name = artist.name,
                localFallbackPath = null,
                remoteImageUrl = artist.imageUrl,
                onClick = { onOpenArtist(artist.name) }
            )
        }
    }
}

@Composable
private fun EditorialHeroSpotlightCard(
    shelf: HomeDiscoveryShelf.HeroSpotlight,
    onClick: () -> Unit
) {
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.36f),
            MaterialTheme.colorScheme.surfaceContainer,
            MaterialTheme.colorScheme.surfaceContainerLow
        )
    )
    val spotlightInteraction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
        interactionSource = spotlightInteraction,
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale(spotlightInteraction, pressedScale = 0.97f)
            .testTag("hero_spotlight_${shelf.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradient)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumArtwork(
                remoteUrl = shelf.artworkUrl,
                size = 92.dp,
                cornerRadius = 16.dp,
                tier = ArtworkTier.PORTRAIT,
                fallbackSeed = shelf.title
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = shelf.eyebrow,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.7.sp,
                    color = MaterialTheme.colorScheme.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = shelf.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = shelf.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = "Open ${shelf.title}",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorialAlbumCard(
    album: OnlineAlbum,
    onClick: () -> Unit
) {
    val cardInteraction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .width(146.dp)
            .tactilePressScale(cardInteraction, pressedScale = 0.95f)
            .clip(RoundedCornerShape(18.dp))
            .clickable(interactionSource = cardInteraction, indication = null, onClick = onClick)
            .testTag("discovery_album_${album.id}")
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(146.dp)
        ) {
            AlbumArtwork(
                remoteUrl = album.artworkUrl,
                size = 146.dp,
                cornerRadius = 18.dp,
                tier = ArtworkTier.PORTRAIT,
                fallbackSeed = album.title
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = album.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        val meta = buildString {
            append(album.artist)
            album.year?.let { append(" • $it") }
        }
        Text(
            text = meta,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@Composable
private fun EditorialOnlinePlaylistCard(
    playlist: OnlinePlaylist,
    onClick: () -> Unit
) {
    val cardInteraction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .width(146.dp)
            .tactilePressScale(cardInteraction, pressedScale = 0.95f)
            .clip(RoundedCornerShape(18.dp))
            .clickable(interactionSource = cardInteraction, indication = null, onClick = onClick)
            .testTag("discovery_playlist_${playlist.id}")
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(146.dp)
        ) {
            AlbumArtwork(
                remoteUrl = playlist.artworkUrl,
                size = 146.dp,
                cornerRadius = 18.dp,
                tier = ArtworkTier.PORTRAIT,
                fallbackSeed = playlist.title
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = playlist.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        Text(
            text = playlist.curator.ifBlank { "Curated playlist" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@Composable
private fun ArtistPortraitTile(
    name: String,
    localFallbackPath: String?,
    remoteImageUrl: String?,
    isPendingAvatar: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tileInteraction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .width(80.dp)
            .tactilePressScale(tileInteraction, pressedScale = 0.93f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(interactionSource = tileInteraction, indication = null, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = CircleShape,
            color = Color.Transparent,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(72.dp)
        ) {
            Box(
                modifier = Modifier.padding(3.dp),
                contentAlignment = Alignment.Center
            ) {
                AlbumArtwork(
                    localPath = if (remoteImageUrl.isNullOrBlank()) localFallbackPath else null,
                    remoteUrl = remoteImageUrl,
                    size = 64.dp,
                    cornerRadius = 32.dp,
                    tier = ArtworkTier.PORTRAIT,
                    isPendingSource = isPendingAvatar,
                    fallbackSeed = name
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FourCoverMixCard(
    playlist: SuggestedPlaylist,
    onClick: () -> Unit
) {
    val coverPaths = remember(playlist.id, playlist.tracks) {
        playlist.tracks.mapNotNull { it.coverArtPath }.distinct()
    }
    val mixInteraction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .width(148.dp)
            .tactilePressScale(mixInteraction, pressedScale = 0.95f)
            .clip(RoundedCornerShape(20.dp))
            .clickable(interactionSource = mixInteraction, indication = null, onClick = onClick)
            .testTag("suggested_mix_${playlist.id}")
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(148.dp)
        ) {
            PlaylistMosaicArtwork(
                coverPaths = coverPaths,
                modifier = Modifier.size(148.dp),
                cornerRadius = 20.dp,
                fallbackSeed = playlist.title
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = playlist.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        Text(
            text = playlist.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@Composable
private fun OnlineFourCoverMixCard(
    mix: OnlineMixItem,
    onClick: () -> Unit
) {
    val mixInteraction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .width(148.dp)
            .tactilePressScale(mixInteraction, pressedScale = 0.95f)
            .clip(RoundedCornerShape(20.dp))
            .clickable(interactionSource = mixInteraction, indication = null, onClick = onClick)
            .testTag("online_mix_${mix.id}")
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(148.dp)
        ) {
            PlaylistMosaicArtwork(
                coverPaths = mix.coverUrls,
                modifier = Modifier.size(148.dp),
                cornerRadius = 20.dp,
                fallbackSeed = mix.title
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = mix.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        Text(
            text = mix.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@Composable
private fun CleanPlaylistArtworkCard(
    playlist: RecommendedPlaylistItem,
    onClick: () -> Unit
) {
    val cardInteraction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .width(142.dp)
            .tactilePressScale(cardInteraction, pressedScale = 0.95f)
            .clip(RoundedCornerShape(18.dp))
            .clickable(interactionSource = cardInteraction, indication = null, onClick = onClick)
            .testTag("recommended_playlist_${playlist.playlistId}")
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(142.dp)
        ) {
            AlbumArtwork(
                remoteUrl = playlist.coverUrl,
                size = 142.dp,
                cornerRadius = 18.dp,
                tier = ArtworkTier.PORTRAIT,
                fallbackSeed = playlist.title
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = playlist.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        val sub = playlist.matchReason.ifBlank { playlist.author }
        if (sub.isNotBlank()) {
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
    }
}

@Composable
private fun TrackCardList(
    tracks: List<OnlineTrack>,
    queueTracks: List<OnlineTrack> = tracks,
    latestTaskByTrack: Map<String, DownloadTaskEntity?>,
    activeTrackStatus: ActiveTrackStatus,
    onStreamTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onOpenArtist: (String) -> Unit,
    onDownloadTrack: (OnlineTrack) -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        tracks.forEachIndexed { idx, track ->
            val isStreamingThis = activeTrackStatus.matchesOnlineTrack(
                trackId = track.id,
                title = track.title,
                artists = track.artists
            )
            CleanFeedTrackRow(
                track = track,
                downloadTask = latestTaskByTrack[track.id],
                isCurrentTrack = isStreamingThis,
                isPlaying = isStreamingThis && activeTrackStatus.isPlaying,
                isBuffering = isStreamingThis && activeTrackStatus.isBuffering,
                onStream = { onStreamTrack(track, queueTracks) },
                onOpenArtist = onOpenArtist,
                onDownload = { onDownloadTrack(track) }
            )
            if (idx < tracks.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                )
            }
        }
    }
}

@Composable
private fun FeedTrackDeckSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        content()
    }
}

@Composable
private fun CleanSectionHeader(
    title: String,
    subtitle: String? = null,
    topPadding: Dp = 22.dp,
    trailingAction: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding, bottom = 10.dp, start = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailingAction?.invoke()
    }
}

@Composable
private fun CleanFeedTrackRow(
    track: OnlineTrack,
    downloadTask: DownloadTaskEntity?,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onStream: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onDownload: () -> Unit
) {
    val isDownloading = downloadTask?.status in activeDownloadStatuses

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (isCurrentTrack) MaterialTheme.colorScheme.surfaceContainerLow
                else Color.Transparent
            )
            .clickable(onClick = onStream)
            .padding(start = 12.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            AlbumArtwork(
                remoteUrl = track.coverUrl,
                size = 48.dp,
                cornerRadius = 11.dp,
                fallbackSeed = track.title
            )
            if (isCurrentTrack) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color.Black.copy(alpha = 0.52f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        AnimatedEqualizerBars(
                            isPlaying = isPlaying,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isCurrentTrack) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.artists,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (track.durationMs > 0L) {
                    Text(
                        text = "  •  ${formatDuration(track.durationMs)}",
                        style = MonoNumericStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1
                    )
                }
            }
        }

        IconButton(
            onClick = onDownload,
            enabled = !isDownloading,
            modifier = Modifier.size(40.dp)
        ) {
            if (isDownloading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.tertiary
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = "Download ${track.title}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
