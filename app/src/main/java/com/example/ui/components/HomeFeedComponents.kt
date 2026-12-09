package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import com.example.data.discovery.HomeMoodFilter
import com.example.data.discovery.RecommendedPlaylistItem
import com.example.data.discovery.SuggestedPlaylist
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackSourceType
import com.example.playback.PlaybackUiState
import com.example.ui.theme.MonoNumericStyle
import com.example.ui.viewmodel.ArtistSummary
import com.example.ui.viewmodel.UiLoadState

private val activeDownloadStatuses = setOf(
    DownloadStatus.QUEUED,
    DownloadStatus.RESOLVING,
    DownloadStatus.DOWNLOADING,
    DownloadStatus.TAGGING
)

/**
 * Editorial, multi-format discovery Home feed modeled after Apple Music "Listen Now",
 * Spotify Home, and YouTube Music Quick Picks:
 *  - Top mood/vibe chips (All, Discover, Chill, Late Night, Focus, Workout, Romance, Party)
 *  - Your Artists rail at the top + 4-cover collage Mixes right below (in All mode)
 *  - Varied discovery shelves: Quick Picks swipeable 3-row columns, Hero Editorial Spotlights,
 *    Square Album Rails, Curated Playlists, New Voices Artist Rails, and Focused Discovery Decks
 *  - Endless themed chapters on scroll — never repeating "Keep listening"
 */
fun LazyListScope.homeEndlessFeedItems(
    selectedMood: HomeMoodFilter,
    isOnline: Boolean,
    discoveryState: UiLoadState<HomeDiscoveryBundle>,
    primaryShelves: List<HomeDiscoveryShelf>,
    endlessShelves: List<HomeDiscoveryShelf>,
    isLoadingMore: Boolean,
    suggestedPlaylists: List<SuggestedPlaylist>,
    artists: List<ArtistSummary>,
    pickedArtistNames: List<String>,
    artistAvatarUrls: Map<String, String>,
    downloadTasks: List<DownloadTaskEntity>,
    playbackState: PlaybackUiState,
    onSelectMood: (HomeMoodFilter) -> Unit,
    onRefresh: () -> Unit,
    onOpenInternetSettings: () -> Unit,
    onGoToLibrary: () -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenSuggestedMix: (SuggestedPlaylist) -> Unit,
    onOpenRecommendedPlaylist: (RecommendedPlaylistItem) -> Unit,
    onOpenOnlineAlbum: (OnlineAlbum) -> Unit,
    onOpenOnlinePlaylist: (OnlinePlaylist) -> Unit,
    onStreamTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadTrack: (OnlineTrack) -> Unit
) {
    val latestTaskByTrack = downloadTasks
        .filter { !it.spotifyTrackId.isNullOrBlank() }
        .groupBy { it.spotifyTrackId!! }
        .mapValues { (_, tasks) -> tasks.maxByOrNull { it.id } }

    // 0. Mood / Vibe Discovery Filter Pills
    item(key = "home_mood_chips") {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("home_mood_chips_row")
        ) {
            items(HomeMoodFilter.entries, key = { it.name }) { mood ->
                val isSelected = mood == selectedMood
                Surface(
                    onClick = { onSelectMood(mood) },
                    shape = CircleShape,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    border = if (isSelected) {
                        null
                    } else {
                        BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                    },
                    modifier = Modifier
                        .height(36.dp)
                        .testTag("home_mood_${mood.name.lowercase()}")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 15.dp)
                    ) {
                        Text(
                            text = mood.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
    }

    val topArtistsToDisplay: List<ArtistSummary> = if (artists.isNotEmpty()) {
        artists.take(15)
    } else {
        pickedArtistNames.take(15).map { name ->
            ArtistSummary(name = name, trackCount = 0, albumCount = 0, fallbackCoverPath = null)
        }
    }

    // 1. Artists at top (shown in All mode; switching to a Mood jumps straight into fresh discovery)
    if (selectedMood == HomeMoodFilter.ALL && topArtistsToDisplay.isNotEmpty()) {
        item(key = "home_top_artists") {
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
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(horizontal = 2.dp),
                modifier = Modifier.testTag("home_top_artists_row")
            ) {
                items(topArtistsToDisplay, key = { it.name }) { artist ->
                    LaunchedEffect(artist.name) { onResolveArtistAvatar(artist.name) }
                    ArtistPortraitTile(
                        name = artist.name,
                        localFallbackPath = artist.fallbackCoverPath,
                        remoteImageUrl = artistAvatarUrls[artist.name],
                        onClick = { onOpenArtist(artist.name) }
                    )
                }
            }
        }
    }

    // 2. 4-Cover Collage Mixes right below Artists
    if (selectedMood == HomeMoodFilter.ALL && suggestedPlaylists.isNotEmpty()) {
        item(key = "home_mixes_row") {
            CleanSectionHeader(
                title = "Mixes",
                topPadding = if (topArtistsToDisplay.isNotEmpty()) 18.dp else 6.dp
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 2.dp),
                modifier = Modifier.testTag("home_mixes_collage_row")
            ) {
                items(suggestedPlaylists, key = { it.id }) { mix ->
                    FourCoverMixCard(
                        playlist = mix,
                        onClick = { onOpenSuggestedMix(mix) }
                    )
                }
            }
        }
    }

    // 3. Offline / Loading / Error states for primary discovery shelves
    if (!isOnline && primaryShelves.isEmpty()) {
        item(key = "home_discovery_offline") {
            Spacer(Modifier.height(16.dp))
            OfflineNoticeCard(
                title = "You're offline",
                message = "Turn on Wi-Fi or mobile data to discover new songs, albums, and playlists.",
                onOpenInternetSettings = onOpenInternetSettings,
                secondaryActionLabel = "Go to Library",
                onSecondaryAction = onGoToLibrary
            )
        }
    } else when (discoveryState) {
        is UiLoadState.Loading, UiLoadState.Idle -> {
            if (primaryShelves.isEmpty()) {
                item(key = "home_discovery_skeleton") {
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
                item(key = "home_discovery_error") {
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
                item(key = "home_remote_playlists") {
                    CleanSectionHeader(title = "Playlists")
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        modifier = Modifier.testTag("home_recommended_playlists_row")
                    ) {
                        items(remotePlaylists, key = { it.playlistId }) { playlist ->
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

    // 4. Primary Editorial Discovery Shelves + Endless Themed Chapters
    val allShelves = primaryShelves + endlessShelves
    allShelves.forEachIndexed { idx, shelf ->
        discoveryShelfItem(
            shelf = shelf,
            isFirstShelf = idx == 0 && selectedMood != HomeMoodFilter.ALL,
            latestTaskByTrack = latestTaskByTrack,
            playbackState = playbackState,
            onOpenArtist = onOpenArtist,
            onOpenOnlineAlbum = onOpenOnlineAlbum,
            onOpenOnlinePlaylist = onOpenOnlinePlaylist,
            onStreamTrack = onStreamTrack,
            onDownloadTrack = onDownloadTrack
        )
    }

    // 5. Subtle shimmer loader while fetching next themed chapter
    if (isLoadingMore) {
        item(key = "endless_feed_loader") {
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

private fun LazyListScope.discoveryShelfItem(
    shelf: HomeDiscoveryShelf,
    isFirstShelf: Boolean,
    latestTaskByTrack: Map<String, DownloadTaskEntity?>,
    playbackState: PlaybackUiState,
    onOpenArtist: (String) -> Unit,
    onOpenOnlineAlbum: (OnlineAlbum) -> Unit,
    onOpenOnlinePlaylist: (OnlinePlaylist) -> Unit,
    onStreamTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadTrack: (OnlineTrack) -> Unit
) {
    val topGap = if (isFirstShelf) 6.dp else 22.dp

    when (shelf) {
        is HomeDiscoveryShelf.HeroSpotlight -> {
            item(key = "shelf_${shelf.id}") {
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
            item(key = "shelf_${shelf.id}") {
                CleanSectionHeader(
                    title = shelf.title,
                    subtitle = shelf.subtitle,
                    topPadding = topGap
                )
                val columns = remember(shelf.tracks) { shelf.tracks.chunked(3) }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                    modifier = Modifier.testTag("quick_picks_${shelf.id}")
                ) {
                    items(columns.indices.toList(), key = { "${shelf.id}_col_$it" }) { colIdx ->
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
                                playbackState = playbackState,
                                onStreamTrack = onStreamTrack,
                                onOpenArtist = onOpenArtist,
                                onDownloadTrack = onDownloadTrack
                            )
                        }
                    }
                }
            }
        }

        is HomeDiscoveryShelf.AlbumRail -> {
            item(key = "shelf_${shelf.id}") {
                CleanSectionHeader(
                    title = shelf.title,
                    subtitle = shelf.subtitle,
                    topPadding = topGap
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                    modifier = Modifier.testTag("album_rail_${shelf.id}")
                ) {
                    items(shelf.albums, key = { "${shelf.id}_${it.id}" }) { album ->
                        EditorialAlbumCard(
                            album = album,
                            onClick = { onOpenOnlineAlbum(album) }
                        )
                    }
                }
            }
        }

        is HomeDiscoveryShelf.CuratedPlaylists -> {
            item(key = "shelf_${shelf.id}") {
                CleanSectionHeader(
                    title = shelf.title,
                    subtitle = shelf.subtitle,
                    topPadding = topGap
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                    modifier = Modifier.testTag("curated_playlists_${shelf.id}")
                ) {
                    items(shelf.playlists, key = { "${shelf.id}_${it.id}" }) { playlist ->
                        EditorialOnlinePlaylistCard(
                            playlist = playlist,
                            onClick = { onOpenOnlinePlaylist(playlist) }
                        )
                    }
                }
            }
        }

        is HomeDiscoveryShelf.ArtistRail -> {
            item(key = "shelf_${shelf.id}") {
                CleanSectionHeader(
                    title = shelf.title,
                    subtitle = shelf.subtitle,
                    topPadding = topGap
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                    modifier = Modifier.testTag("artist_rail_${shelf.id}")
                ) {
                    items(shelf.artists, key = { "${shelf.id}_${it.artistId}_${it.name}" }) { artist ->
                        ArtistPortraitTile(
                            name = artist.name,
                            localFallbackPath = null,
                            remoteImageUrl = artist.imageUrl,
                            onClick = { onOpenArtist(artist.name) }
                        )
                    }
                }
            }
        }

        is HomeDiscoveryShelf.TrackDeck -> {
            item(key = "shelf_${shelf.id}") {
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
                        playbackState = playbackState,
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
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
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
                tier = ArtworkTier.PORTRAIT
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
    Column(
        modifier = Modifier
            .width(146.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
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
                tier = ArtworkTier.PORTRAIT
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
    Column(
        modifier = Modifier
            .width(146.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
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
                tier = ArtworkTier.PORTRAIT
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
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(80.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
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
                    tier = ArtworkTier.PORTRAIT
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
    Column(
        modifier = Modifier
            .width(148.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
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
                cornerRadius = 20.dp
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
    }
}

@Composable
private fun CleanPlaylistArtworkCard(
    playlist: RecommendedPlaylistItem,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(142.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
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
                tier = ArtworkTier.PORTRAIT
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
    playbackState: PlaybackUiState,
    onStreamTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onOpenArtist: (String) -> Unit,
    onDownloadTrack: (OnlineTrack) -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        tracks.forEachIndexed { idx, track ->
            val current = playbackState.currentTrack
            val isStreamingThis = current != null &&
                current.sourceType == TrackSourceType.ONLINE_STREAM &&
                (current.spotifyTrackId == track.id ||
                    (current.title.equals(track.title, ignoreCase = true) &&
                        current.artist.equals(track.artists, ignoreCase = true)))
            CleanFeedTrackRow(
                track = track,
                downloadTask = latestTaskByTrack[track.id],
                isCurrentTrack = isStreamingThis,
                isPlaying = isStreamingThis && playbackState.isPlaying,
                isBuffering = isStreamingThis && playbackState.isBuffering,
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
    val primaryArtist = remember(track.artists) {
        track.artists.substringBefore(",").substringBefore("&").trim().ifBlank { track.artists }
    }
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
                cornerRadius = 11.dp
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
                    text = primaryArtist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clickable { onOpenArtist(primaryArtist) }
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
