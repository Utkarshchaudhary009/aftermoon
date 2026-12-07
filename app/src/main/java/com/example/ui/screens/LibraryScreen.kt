package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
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
import com.example.data.local.PlaylistEntity
import com.example.data.discovery.SuggestedPlaylist
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaylistSummary
import com.example.data.local.TrackEntity
import com.example.data.spotify.SpotifyTrackItem
import com.example.playback.PlaybackUiState
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.HomeForYouSection
import com.example.ui.components.TrackRowItem
import com.example.ui.viewmodel.ArtistSummary
import com.example.ui.viewmodel.LibraryFilter
import com.example.ui.viewmodel.UiLoadState

@Composable
fun LibraryScreen(
    allTracksCount: Int,
    tracks: List<TrackEntity>,
    playlists: List<PlaylistSummary>,
    artists: List<ArtistSummary>,
    artistAvatarUrls: Map<String, String>,
    homeFeedState: UiLoadState<List<SpotifyTrackItem>>,
    suggestedPlaylists: List<SuggestedPlaylist>,
    downloadTasks: List<DownloadTaskEntity>,
    filter: LibraryFilter,
    isImporting: Boolean,
    isSignedIn: Boolean,
    userDisplayName: String,
    activeDownloadCount: Int,
    failedDownloadCount: Int,
    playbackState: PlaybackUiState,
    onFilterChange: (LibraryFilter) -> Unit,
    onRefreshHomeFeed: () -> Unit,
    onDownloadItunesTrack: (SpotifyTrackItem) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDownloadsSheet: () -> Unit,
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
    onDeleteTrack: (TrackEntity) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onCreatePlaylist: (String, String) -> Unit,
    onRenamePlaylist: (Long, String, String) -> Unit,
    onDeletePlaylist: (PlaylistEntity) -> Unit,
    onOpenArtist: (String) -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
    bottomInsetPadding: PaddingValues = PaddingValues(bottom = 16.dp)
) {
    val context = LocalContext.current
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("library_screen")
    ) {
        // Ultra-Minimal Top Bar: AfterLife  [Downloads] [Search] [More]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(R.drawable.afterlife_app_icon),
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                )
                Text(
                    text = stringResource(R.string.library_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onOpenDownloadsSheet,
                    modifier = Modifier.testTag("topbar_downloads_btn")
                ) {
                    if (activeDownloadCount > 0) {
                        BadgedBox(
                            badge = {
                                Badge(containerColor = MaterialTheme.colorScheme.primary) {
                                    Text(
                                        text = activeDownloadCount.toString(),
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = stringResource(R.string.downloads_title),
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    } else if (failedDownloadCount > 0) {
                        BadgedBox(
                            badge = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                )
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = stringResource(R.string.downloads_title),
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = stringResource(R.string.downloads_title),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier.testTag("topbar_search_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = "Search songs",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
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
                        size = 32.dp,
                        initial = avatarInitial
                    )
                }
            }
        }

        // Single Horizontal Filter Strip: All · Playlists · Favorites · Local
        val chips = listOf(
            LibraryFilter.ALL to R.string.filter_all,
            LibraryFilter.PLAYLISTS to R.string.filter_playlists,
            LibraryFilter.ARTISTS to R.string.filter_artists,
            LibraryFilter.FAVORITES to R.string.filter_favorites,
            LibraryFilter.LOCAL to R.string.filter_local
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(chips) { (itemFilter, labelRes) ->
                val selected = filter == itemFilter
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onFilterChange(itemFilter) }
                        .testTag("filter_chip_${itemFilter.name.lowercase()}")
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // Subtle Scanning / Importing Banner
        AnimatedVisibility(visible = isImporting) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Scanning songs & artwork…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Body Content: Inline Playlists OR Minimal Track List
        if (filter == LibraryFilter.PLAYLISTS) {
            PlaylistsInlineSection(
                playlists = playlists,
                onOpenPlaylist = onOpenPlaylist,
                onCreatePlaylist = onCreatePlaylist,
                onRenamePlaylist = onRenamePlaylist,
                onDeletePlaylist = onDeletePlaylist,
                bottomInsetPadding = bottomInsetPadding
            )
        } else if (allTracksCount == 0) {
            // Serene First-Launch Empty State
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
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.size(84.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.MusicNote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Text(
                        text = stringResource(R.string.empty_library_title),
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.empty_library_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(26.dp))
                    Button(
                        onClick = onOpenSearch,
                        shape = RoundedCornerShape(14.dp),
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
                        Text("Find & Download Music")
                    }
                    Spacer(Modifier.height(10.dp))
                    FilledTonalButton(
                        onClick = onTriggerDeviceScan,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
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
        } else if (filter == LibraryFilter.ARTISTS) {
            ArtistGridSection(
                artists = artists,
                avatarUrls = artistAvatarUrls,
                onOpenArtist = onOpenArtist,
                onResolveArtistAvatar = onResolveArtistAvatar,
                bottomInsetPadding = bottomInsetPadding
            )
        } else if (tracks.isEmpty()) {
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
                    text = when (filter) {
                        LibraryFilter.FAVORITES -> "No favorite songs yet.\nTap the heart icon on any track."
                        LibraryFilter.LOCAL -> "No local audio files imported yet.\nOpen Settings to scan your phone."
                        else -> "No songs found."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (filter == LibraryFilter.ALL) {
                    item {
                        HomeForYouSection(
                            feedState = homeFeedState,
                            suggestedPlaylists = suggestedPlaylists,
                            artists = artists,
                            artistAvatarUrls = artistAvatarUrls,
                            downloadTasks = downloadTasks,
                            onRefresh = onRefreshHomeFeed,
                            onResolveArtistAvatar = onResolveArtistAvatar,
                            onOpenArtist = onOpenArtist,
                            onOpenArtists = { onFilterChange(LibraryFilter.ARTISTS) },
                            onOpenFavorites = { onFilterChange(LibraryFilter.FAVORITES) },
                            onPlaySuggestedPlaylist = { playlistTracks, index ->
                                onPlayTrackAt(playlistTracks, index, false)
                            },
                            onDownloadTrack = onDownloadItunesTrack
                        )
                    }
                }

                // Compact Play / Shuffle Row (zero bulky hero card)
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onPlayTrackAt(tracks, 0, false) },
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("library_play_all_btn")
                        ) {
                            Icon(Icons.Outlined.PlayCircle, null, Modifier.size(19.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_play_all),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        FilledTonalButton(
                            onClick = { onPlayTrackAt(tracks, tracks.indices.random(), true) },
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("library_shuffle_btn")
                        ) {
                            Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_shuffle),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }

                    Text(
                        text = "${tracks.size} ${if (tracks.size == 1) "song" else "songs"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 6.dp)
                    )
                }

                itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                    TrackRowItem(
                        track = track,
                        isCurrentTrack = playbackState.currentTrack?.id == track.id,
                        isPlaying = playbackState.isPlaying,
                        onClick = { onPlayTrackAt(tracks, index, null) },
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
    }
}

@Composable
private fun ArtistGridSection(
    artists: List<ArtistSummary>,
    avatarUrls: Map<String, String>,
    onOpenArtist: (String) -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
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
                text = "No artists yet.\nScan your phone or download songs to build your artist library.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("artist_grid"),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 8.dp,
            bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        gridItems(artists, key = { it.name }) { artist ->
            LaunchedEffect(artist.name) {
                onResolveArtistAvatar(artist.name)
            }
            val remoteImageUrl = avatarUrls[artist.name]
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onOpenArtist(artist.name) }
                    .padding(vertical = 6.dp)
                    .testTag("artist_card_${artist.name}"),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AlbumArtwork(
                    localPath = if (remoteImageUrl.isNullOrBlank()) artist.fallbackCoverPath else null,
                    remoteUrl = remoteImageUrl,
                    size = 86.dp,
                    cornerRadius = 43.dp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = artist.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${artist.trackCount} ${if (artist.trackCount == 1) "song" else "songs"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}
