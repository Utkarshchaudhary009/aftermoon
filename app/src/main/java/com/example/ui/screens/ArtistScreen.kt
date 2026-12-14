package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.api.ArtistProfileData
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlineTrack
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackEntity
import com.example.playback.ActiveTrackStatus
import com.example.ui.components.ArtistAboutCard
import com.example.ui.components.ArtistAlbumCard
import com.example.ui.components.ArtistHeroHeader
import com.example.ui.components.ArtistLandscapeProfilePane
import com.example.ui.components.ArtistProfileSkeleton
import com.example.ui.components.ArtistTopSongRow
import com.example.ui.components.OfflineNoticeCard
import com.example.ui.components.SimilarArtistCard
import com.example.ui.components.TrackRowItem
import com.example.ui.components.tactilePressScale
import com.example.ui.theme.rememberArtworkDynamicPalette
import com.example.ui.viewmodel.UiLoadState

private enum class DiscographyFilter { ALL, ALBUMS, SINGLES }

@Composable
fun ArtistDetailScreen(
    artistName: String,
    localTracks: List<TrackEntity>,
    allLibraryTracks: List<TrackEntity>,
    profileState: UiLoadState<ArtistProfileData>,
    isOnline: Boolean = true,
    fallbackCoverPath: String?,
    downloadTasks: List<DownloadTaskEntity>,
    activeTrackStatus: ActiveTrackStatus,
    onBack: () -> Unit,
    onRefreshProfile: () -> Unit,
    onOpenInternetSettings: () -> Unit = {},
    onPlayLocalTracks: (List<TrackEntity>, Int, Boolean?) -> Unit,
    onStreamOnlineTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadOnlineTrack: (OnlineTrack) -> Unit,
    onOpenAlbum: (OnlineAlbum) -> Unit,
    onOpenSimilarArtist: (String) -> Unit,
    onOpenDownloadsSheet: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onAddToPlaylist: (TrackEntity) -> Unit,
    onMatchSpotifyCover: (TrackEntity) -> Unit,
    onSearchLyrics: (TrackEntity) -> Unit,
    onEditMetadata: (TrackEntity) -> Unit,
    onDeleteTrack: (TrackEntity) -> Unit,
    bottomInsetPadding: PaddingValues = PaddingValues(bottom = 16.dp)
) {
    BackHandler(onBack = onBack)

    val profile = (profileState as? UiLoadState.Success)?.data
    val isLoadingProfile = isOnline && (profileState is UiLoadState.Loading || profileState is UiLoadState.Idle)
    val displayName = profile?.name?.takeIf { it.isNotBlank() } ?: artistName
    val heroImageUrl = profile?.heroImageUrl
    val dynamicPalette = rememberArtworkDynamicPalette(heroImageUrl ?: fallbackCoverPath)

    var showAllTopSongs by rememberSaveable(artistName) { mutableStateOf(false) }
    var discographyFilterName by rememberSaveable(artistName) { mutableStateOf(DiscographyFilter.ALL.name) }
    val discographyFilter = remember(discographyFilterName) {
        DiscographyFilter.entries.find { it.name == discographyFilterName } ?: DiscographyFilter.ALL
    }

    val libraryByCatalogId = remember(allLibraryTracks) {
        allLibraryTracks.mapNotNull { t -> t.spotifyTrackId?.let { it to t } }.toMap()
    }
    val libraryByKey = remember(allLibraryTracks) {
        allLibraryTracks.associateBy {
            "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}"
        }
    }
    val latestTaskByCatalogId = remember(downloadTasks) {
        downloadTasks
            .filter { !it.spotifyTrackId.isNullOrBlank() }
            .groupBy { it.spotifyTrackId!! }
            .mapValues { (_, list) -> list.maxByOrNull { it.id }!! }
    }

    val topSongs = profile?.topSongs.orEmpty()
    val albums = profile?.albums.orEmpty()
    val singles = profile?.singles.orEmpty()
    val allReleases = remember(albums, singles) { albums + singles }
    val filteredReleases = remember(discographyFilter, allReleases, albums, singles) {
        when (discographyFilter) {
            DiscographyFilter.ALL -> allReleases
            DiscographyFilter.ALBUMS -> albums
            DiscographyFilter.SINGLES -> singles
        }
    }

    val statsLine = remember(localTracks.size, albums.size, singles.size, profile?.careerSpan) {
        buildList {
            if (albums.isNotEmpty()) add("${albums.size} ${if (albums.size == 1) "album" else "albums"}")
            if (singles.isNotEmpty()) add("${singles.size} ${if (singles.size == 1) "single" else "singles"}")
            if (localTracks.isNotEmpty()) add("${localTracks.size} in library")
            profile?.careerSpan?.let { add(it) }
        }.joinToString("  •  ")
    }

    val canPlay = topSongs.isNotEmpty() || localTracks.isNotEmpty()
    val playButtonLabel = stringResource(R.string.action_play_all)

    val onPlayPrimary: () -> Unit = {
        if (topSongs.isNotEmpty()) {
            onStreamOnlineTrack(topSongs.first(), topSongs)
        } else if (localTracks.isNotEmpty()) {
            onPlayLocalTracks(localTracks, 0, false)
        }
    }
    val onShufflePrimary: () -> Unit = {
        if (topSongs.isNotEmpty()) {
            val shuffled = topSongs.shuffled()
            onStreamOnlineTrack(shuffled.first(), shuffled)
        } else if (localTracks.isNotEmpty()) {
            onPlayLocalTracks(localTracks, localTracks.indices.random(), true)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("artist_detail_screen")
    ) {
        val isLandscape = maxWidth > maxHeight && maxWidth >= 600.dp

        if (isLandscape) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ArtistLandscapeProfilePane(
                    artistName = displayName,
                    heroImageUrl = heroImageUrl,
                    fallbackCoverPath = fallbackCoverPath,
                    genres = profile?.genres.orEmpty(),
                    statsLine = statsLine,
                    dynamicPalette = dynamicPalette,
                    isLoadingProfile = isLoadingProfile,
                    canPlay = canPlay,
                    playButtonLabel = playButtonLabel,
                    onBack = onBack,
                    onRefresh = onRefreshProfile,
                    onPlayPrimary = onPlayPrimary,
                    onShufflePrimary = onShufflePrimary,
                    bottomInsetPadding = bottomInsetPadding,
                    modifier = Modifier
                        .weight(0.37f)
                        .widthIn(min = 248.dp, max = 336.dp)
                        .fillMaxHeight()
                )

                LazyColumn(
                    modifier = Modifier
                        .weight(0.63f)
                        .fillMaxHeight()
                        .statusBarsPadding(),
                    contentPadding = PaddingValues(
                        top = 4.dp,
                        bottom = bottomInsetPadding.calculateBottomPadding() + 28.dp
                    )
                ) {
                    artistDetailBodySections(
                        displayName = displayName,
                        heroImageUrl = heroImageUrl,
                        fallbackCoverPath = fallbackCoverPath,
                        profile = profile,
                        isOnline = isOnline,
                        isLoadingProfile = isLoadingProfile,
                        topSongs = topSongs,
                        showAllTopSongs = showAllTopSongs,
                        onToggleShowAllTopSongs = { showAllTopSongs = !showAllTopSongs },
                        albums = albums,
                        singles = singles,
                        allReleases = allReleases,
                        filteredReleases = filteredReleases,
                        discographyFilter = discographyFilter,
                        onSelectDiscographyFilter = { discographyFilterName = it.name },
                        localTracks = localTracks,
                        allLibraryTracks = allLibraryTracks,
                        libraryByCatalogId = libraryByCatalogId,
                        libraryByKey = libraryByKey,
                        latestTaskByCatalogId = latestTaskByCatalogId,
                        activeTrackStatus = activeTrackStatus,
                        onOpenInternetSettings = onOpenInternetSettings,
                        onPlayLocalTracks = onPlayLocalTracks,
                        onStreamOnlineTrack = onStreamOnlineTrack,
                        onDownloadOnlineTrack = onDownloadOnlineTrack,
                        onOpenAlbum = onOpenAlbum,
                        onOpenSimilarArtist = onOpenSimilarArtist,
                        onOpenDownloadsSheet = onOpenDownloadsSheet,
                        onToggleFavorite = onToggleFavorite,
                        onPlayNext = onPlayNext,
                        onAddToQueue = onAddToQueue,
                        onAddToPlaylist = onAddToPlaylist,
                        onMatchSpotifyCover = onMatchSpotifyCover,
                        onSearchLyrics = onSearchLyrics,
                        onEditMetadata = onEditMetadata,
                        onDeleteTrack = onDeleteTrack
                    )
                }
            }
        } else {
            val portraitListState = rememberLazyListState()
            val isHeroCollapsed by remember(portraitListState) {
                derivedStateOf {
                    portraitListState.firstVisibleItemIndex > 0 ||
                        portraitListState.firstVisibleItemScrollOffset > 520
                }
            }
            val topBarScrimAlpha by animateFloatAsState(
                targetValue = if (isHeroCollapsed) 0.96f else 0f,
                animationSpec = tween(durationMillis = 220),
                label = "artist_topbar_scrim"
            )
            val buttonContainerColor by animateColorAsState(
                targetValue = if (isHeroCollapsed) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    Color.Black.copy(alpha = 0.42f)
                },
                animationSpec = tween(220),
                label = "artist_topbar_btn_bg"
            )
            val buttonContentColor by animateColorAsState(
                targetValue = if (isHeroCollapsed) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    Color.White
                },
                animationSpec = tween(220),
                label = "artist_topbar_btn_fg"
            )

            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = portraitListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        bottom = bottomInsetPadding.calculateBottomPadding() + 28.dp
                    )
                ) {
                    item(key = "hero") {
                        ArtistHeroHeader(
                            artistName = displayName,
                            heroImageUrl = heroImageUrl,
                            fallbackCoverPath = fallbackCoverPath,
                            genres = profile?.genres.orEmpty(),
                            statsLine = statsLine,
                            dynamicPalette = dynamicPalette,
                            isLoadingProfile = isLoadingProfile,
                            canPlay = canPlay,
                            playButtonLabel = playButtonLabel,
                            onBack = onBack,
                            onRefresh = onRefreshProfile,
                            onPlayPrimary = onPlayPrimary,
                            onShufflePrimary = onShufflePrimary,
                            scrollOffsetProvider = {
                                if (portraitListState.firstVisibleItemIndex == 0) {
                                    portraitListState.firstVisibleItemScrollOffset.toFloat()
                                } else {
                                    900f
                                }
                            },
                            showTopBarControls = false
                        )
                    }

                    artistDetailBodySections(
                        displayName = displayName,
                        heroImageUrl = heroImageUrl,
                        fallbackCoverPath = fallbackCoverPath,
                        profile = profile,
                        isOnline = isOnline,
                        isLoadingProfile = isLoadingProfile,
                        topSongs = topSongs,
                        showAllTopSongs = showAllTopSongs,
                        onToggleShowAllTopSongs = { showAllTopSongs = !showAllTopSongs },
                        albums = albums,
                        singles = singles,
                        allReleases = allReleases,
                        filteredReleases = filteredReleases,
                        discographyFilter = discographyFilter,
                        onSelectDiscographyFilter = { discographyFilterName = it.name },
                        localTracks = localTracks,
                        allLibraryTracks = allLibraryTracks,
                        libraryByCatalogId = libraryByCatalogId,
                        libraryByKey = libraryByKey,
                        latestTaskByCatalogId = latestTaskByCatalogId,
                        activeTrackStatus = activeTrackStatus,
                        onOpenInternetSettings = onOpenInternetSettings,
                        onPlayLocalTracks = onPlayLocalTracks,
                        onStreamOnlineTrack = onStreamOnlineTrack,
                        onDownloadOnlineTrack = onDownloadOnlineTrack,
                        onOpenAlbum = onOpenAlbum,
                        onOpenSimilarArtist = onOpenSimilarArtist,
                        onOpenDownloadsSheet = onOpenDownloadsSheet,
                        onToggleFavorite = onToggleFavorite,
                        onPlayNext = onPlayNext,
                        onAddToQueue = onAddToQueue,
                        onAddToPlaylist = onAddToPlaylist,
                        onMatchSpotifyCover = onMatchSpotifyCover,
                        onSearchLyrics = onSearchLyrics,
                        onEditMetadata = onEditMetadata,
                        onDeleteTrack = onDeleteTrack
                    )
                }

                // Pinned Collapsing Top Bar Overlay
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(MaterialTheme.colorScheme.background.copy(alpha = topBarScrimAlpha))
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = onBack,
                        shape = CircleShape,
                        color = buttonContainerColor,
                        modifier = Modifier
                            .size(42.dp)
                            .tactilePressScale(pressedScale = 0.92f)
                            .testTag("artist_back_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = buttonContentColor,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = isHeroCollapsed,
                            enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 3 },
                            exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 3 }
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Surface(
                        onClick = onRefreshProfile,
                        shape = CircleShape,
                        color = buttonContainerColor,
                        modifier = Modifier
                            .size(42.dp)
                            .tactilePressScale(pressedScale = 0.92f)
                            .testTag("artist_refresh_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Crossfade(
                                targetState = isLoadingProfile,
                                animationSpec = tween(200),
                                label = "artist_sticky_refresh"
                            ) { loading ->
                                if (loading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = buttonContentColor
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "Refresh artist profile",
                                        tint = buttonContentColor,
                                        modifier = Modifier.size(20.dp)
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

private fun LazyListScope.artistDetailBodySections(
    displayName: String,
    heroImageUrl: String?,
    fallbackCoverPath: String?,
    profile: ArtistProfileData?,
    isOnline: Boolean,
    isLoadingProfile: Boolean,
    topSongs: List<OnlineTrack>,
    showAllTopSongs: Boolean,
    onToggleShowAllTopSongs: () -> Unit,
    albums: List<OnlineAlbum>,
    singles: List<OnlineAlbum>,
    allReleases: List<OnlineAlbum>,
    filteredReleases: List<OnlineAlbum>,
    discographyFilter: DiscographyFilter,
    onSelectDiscographyFilter: (DiscographyFilter) -> Unit,
    localTracks: List<TrackEntity>,
    allLibraryTracks: List<TrackEntity>,
    libraryByCatalogId: Map<String, TrackEntity>,
    libraryByKey: Map<String, TrackEntity>,
    latestTaskByCatalogId: Map<String, DownloadTaskEntity>,
    activeTrackStatus: ActiveTrackStatus,
    onOpenInternetSettings: () -> Unit,
    onPlayLocalTracks: (List<TrackEntity>, Int, Boolean?) -> Unit,
    onStreamOnlineTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadOnlineTrack: (OnlineTrack) -> Unit,
    onOpenAlbum: (OnlineAlbum) -> Unit,
    onOpenSimilarArtist: (String) -> Unit,
    onOpenDownloadsSheet: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onAddToPlaylist: (TrackEntity) -> Unit,
    onMatchSpotifyCover: (TrackEntity) -> Unit,
    onSearchLyrics: (TrackEntity) -> Unit,
    onEditMetadata: (TrackEntity) -> Unit,
    onDeleteTrack: (TrackEntity) -> Unit
) {
    // Offline notice or shimmer skeleton while online artist profile resolves
    if (!isOnline && profile == null) {
        item(key = "profile_offline") {
            OfflineNoticeCard(
                title = "You're offline",
                message = if (localTracks.isNotEmpty()) {
                    "Your downloaded songs are ready below. Turn on internet for top songs, albums, and bio."
                } else {
                    "Turn on Wi-Fi or mobile data to load top songs, albums, and artist bio."
                },
                onOpenInternetSettings = onOpenInternetSettings,
                compact = localTracks.isNotEmpty(),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
            )
        }
    } else if (isLoadingProfile && profile == null) {
        item(key = "profile_loading") {
            ArtistProfileSkeleton()
        }
    }

    // 2. Best Songs (Ranked Top Songs from Afterlife API — Tap to stream or Download)
    if (topSongs.isNotEmpty()) {
        item(key = "best_songs_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.artist_top_songs),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                if (topSongs.size > 5) {
                    TextButton(
                        onClick = onToggleShowAllTopSongs,
                        modifier = Modifier.testTag("artist_toggle_all_songs")
                    ) {
                        Text(if (showAllTopSongs) "Show less" else "See all (${topSongs.size})")
                    }
                }
            }
        }

        val visibleTopSongs = if (showAllTopSongs) topSongs else topSongs.take(5)
        itemsIndexed(
            items = visibleTopSongs,
            key = { idx, song -> "top_${song.id}_$idx" },
            contentType = { _, _ -> "artist_top_song" }
        ) { _, song ->
            val savedTrack = libraryByCatalogId[song.id]
                ?: libraryByKey["${song.title.trim().lowercase()}|${song.artists.trim().lowercase()}"]
            val isCurrent = (savedTrack != null && activeTrackStatus.matchesLocalTrack(savedTrack.id)) ||
                activeTrackStatus.matchesOnlineTrack(song.id, song.title, song.artists)

            Box(
                modifier = Modifier
                    .animateItem()
                    .padding(horizontal = 14.dp)
            ) {
                ArtistTopSongRow(
                    song = song,
                    savedTrack = savedTrack,
                    downloadTask = latestTaskByCatalogId[song.id],
                    isCurrentTrack = isCurrent,
                    isPlaying = isCurrent && activeTrackStatus.isPlaying,
                    isBuffering = isCurrent && activeTrackStatus.isBuffering,
                    onTapRow = {
                        if (savedTrack != null) {
                            val idx = allLibraryTracks.indexOfFirst { it.id == savedTrack.id }
                            if (idx >= 0) {
                                onPlayLocalTracks(allLibraryTracks, idx, null)
                            } else {
                                onPlayLocalTracks(listOf(savedTrack), 0, null)
                            }
                        } else {
                            onStreamOnlineTrack(song, topSongs)
                        }
                    },
                    onDownload = { onDownloadOnlineTrack(song) },
                    onOpenDownloads = onOpenDownloadsSheet
                )
            }
        }
    }

    // 3. Discography — Albums & Singles Carousel (Tap any album for full tracklist)
    if (allReleases.isNotEmpty()) {
        item(key = "discography_section") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 22.dp)
            ) {
                Text(
                    text = stringResource(R.string.artist_albums_singles),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )

                if (albums.isNotEmpty() && singles.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            DiscographyFilter.ALL to "All (${allReleases.size})",
                            DiscographyFilter.ALBUMS to "Albums (${albums.size})",
                            DiscographyFilter.SINGLES to "Singles & EPs (${singles.size})"
                        ).forEach { (tab, label) ->
                            val selected = discographyFilter == tab
                            val chipBg by animateColorAsState(
                                targetValue = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceContainer,
                                animationSpec = tween(200),
                                label = "discog_chip_bg_${tab.name}"
                            )
                            val chipFg by animateColorAsState(
                                targetValue = if (selected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                animationSpec = tween(200),
                                label = "discog_chip_fg_${tab.name}"
                            )
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = chipBg,
                                modifier = Modifier
                                    .tactilePressScale(pressedScale = 0.94f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectDiscographyFilter(tab) }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = chipFg,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                val releasesRowState = rememberLazyListState()
                val releasesFling = rememberSnapFlingBehavior(
                    lazyListState = releasesRowState,
                    snapPosition = SnapPosition.Start
                )
                LazyRow(
                    state = releasesRowState,
                    flingBehavior = releasesFling,
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.testTag("artist_albums_row")
                ) {
                    items(
                        items = filteredReleases,
                        key = { "${it.id}_${it.title}" },
                        contentType = { "artist_album_card" }
                    ) { album ->
                        ArtistAlbumCard(
                            album = album,
                            onClick = { onOpenAlbum(album) },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }

    // 4. In Your Library (Offline & Downloaded tracks by this artist)
    if (localTracks.isNotEmpty()) {
        item(key = "library_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 24.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${stringResource(R.string.artist_in_your_library)} (${localTracks.size})",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { onPlayLocalTracks(localTracks, 0, false) }) {
                    Text("Play")
                }
            }
        }

        itemsIndexed(
            items = localTracks,
            key = { _, track -> "lib_${track.id}" },
            contentType = { _, _ -> "artist_local_track" }
        ) { index, track ->
            Box(
                modifier = Modifier
                    .animateItem()
                    .padding(horizontal = 14.dp)
            ) {
                TrackRowItem(
                    track = track,
                    isCurrentTrack = activeTrackStatus.matchesLocalTrack(track.id),
                    isPlaying = activeTrackStatus.isPlaying,
                    onClick = { onPlayLocalTracks(localTracks, index, null) },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onPlayNext = { onPlayNext(track) },
                    onAddToQueue = { onAddToQueue(track) },
                    onAddToPlaylist = { onAddToPlaylist(track) },
                    onMatchSpotifyCover = { onMatchSpotifyCover(track) },
                    onSearchLyrics = { onSearchLyrics(track) },
                    onEditMetadata = { onEditMetadata(track) },
                    onDelete = { onDeleteTrack(track) }
                )
            }
        }
    }

    // 5. About <Artist> Editorial Biography & Career Stats Card
    if (profile != null) {
        item(key = "about_section") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 26.dp)
            ) {
                Text(
                    text = stringResource(R.string.artist_about),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                ArtistAboutCard(
                    artistName = displayName,
                    heroImageUrl = heroImageUrl,
                    fallbackCoverPath = fallbackCoverPath,
                    bio = profile.bio,
                    genres = profile.genres,
                    careerSpan = profile.careerSpan,
                    albumCount = albums.size,
                    singleCount = singles.size
                )
            }
        }
    }

    // 6. Similar Artists / Fans Also Like Carousel (Interactive navigation!)
    val similarArtists = profile?.similarArtists.orEmpty()
    if (similarArtists.isNotEmpty()) {
        item(key = "similar_artists_section") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 26.dp)
            ) {
                Text(
                    text = stringResource(R.string.artist_related),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)
                )

                val similarRowState = rememberLazyListState()
                val similarFling = rememberSnapFlingBehavior(
                    lazyListState = similarRowState,
                    snapPosition = SnapPosition.Start
                )
                LazyRow(
                    state = similarRowState,
                    flingBehavior = similarFling,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.testTag("artist_similar_row")
                ) {
                    items(
                        items = similarArtists,
                        key = { "${it.id}_${it.name}" },
                        contentType = { "similar_artist_card" }
                    ) { similar ->
                        SimilarArtistCard(
                            artist = similar,
                            onClick = { onOpenSimilarArtist(similar.name) },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }
}
