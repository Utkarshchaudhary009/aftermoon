package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.discovery.SuggestedPlaylist
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackEntity
import com.example.data.spotify.SpotifyTrackItem
import com.example.ui.viewmodel.ArtistSummary
import com.example.ui.viewmodel.UiLoadState

private val activeDownloadStatuses = setOf(
    DownloadStatus.QUEUED,
    DownloadStatus.RESOLVING,
    DownloadStatus.DOWNLOADING,
    DownloadStatus.TAGGING
)

@Composable
fun HomeForYouSection(
    feedState: UiLoadState<List<SpotifyTrackItem>>,
    suggestedPlaylists: List<SuggestedPlaylist>,
    artists: List<ArtistSummary>,
    artistAvatarUrls: Map<String, String>,
    downloadTasks: List<DownloadTaskEntity>,
    onRefresh: () -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenArtists: () -> Unit,
    onOpenFavorites: () -> Unit,
    onPlaySuggestedPlaylist: (List<TrackEntity>, Int) -> Unit,
    onDownloadTrack: (SpotifyTrackItem) -> Unit
) {
    val latestTaskByTrack = remember(downloadTasks) {
        downloadTasks
            .filter { !it.spotifyTrackId.isNullOrBlank() }
            .groupBy { it.spotifyTrackId!! }
            .mapValues { (_, tasks) -> tasks.maxByOrNull { it.id } }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "For you",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = "Downloadable picks based on your listening",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Refresh recommendations",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickLink(
                icon = Icons.Filled.Person,
                label = "Artists",
                onClick = onOpenArtists
            )
            QuickLink(
                icon = Icons.Filled.Favorite,
                label = "Favorites",
                onClick = onOpenFavorites
            )
        }

        if (suggestedPlaylists.isNotEmpty()) {
            SectionTitle("Suggested mixes")
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 2.dp)
            ) {
                items(suggestedPlaylists, key = { it.id }) { playlist ->
                    SuggestedPlaylistCard(
                        playlist = playlist,
                        onClick = { onPlaySuggestedPlaylist(playlist.tracks, 0) }
                    )
                }
            }
        }

        if (artists.isNotEmpty()) {
            SectionTitle("Artists you play")
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(horizontal = 2.dp)
            ) {
                items(artists.take(10), key = { it.name }) { artist ->
                    LaunchedEffect(artist.name) {
                        onResolveArtistAvatar(artist.name)
                    }
                    Column(
                        modifier = Modifier
                            .width(78.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onOpenArtist(artist.name) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AlbumArtwork(
                            localPath = artist.fallbackCoverPath,
                            remoteUrl = artistAvatarUrls[artist.name],
                            size = 62.dp,
                            cornerRadius = 31.dp
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = artist.name,
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        SectionTitle("New for you")

        when (feedState) {
            is UiLoadState.Loading, UiLoadState.Idle -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Finding songs you might like…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            is UiLoadState.Error -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Couldn't load your feed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onRefresh) { Text("Retry") }
                }
            }

            is UiLoadState.Success -> {
                val items = feedState.data
                if (items.isEmpty()) {
                    Text(
                        text = "Play and favorite a few songs and new picks will show up here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                } else {
                    Column {
                        items.take(6).forEach { track ->
                            FeedTrackRow(
                                track = track,
                                downloadTask = latestTaskByTrack[track.id],
                                onOpenArtist = onOpenArtist,
                                onDownload = { onDownloadTrack(track) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp, start = 4.dp)
    )
}

@Composable
private fun QuickLink(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(text = label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun SuggestedPlaylistCard(
    playlist: SuggestedPlaylist,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(148.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(2.dp)
    ) {
        PlaylistMosaicArtwork(
            coverPaths = playlist.tracks
                .mapNotNull { it.coverArtPath }
                .distinct(),
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 16.dp
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = playlist.title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = playlist.subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FeedTrackRow(
    track: SpotifyTrackItem,
    downloadTask: DownloadTaskEntity?,
    onOpenArtist: (String) -> Unit,
    onDownload: () -> Unit
) {
    val isActive = downloadTask != null && downloadTask.status in activeDownloadStatuses
    val primaryArtist = remember(track.artists) {
        track.artists.substringBefore(",").trim().ifBlank { track.artists }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !isActive) { onOpenArtist(primaryArtist) }
            .padding(horizontal = 4.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AlbumArtwork(
            remoteUrl = track.coverUrl,
            size = 46.dp,
            cornerRadius = 10.dp
        )

        Spacer(Modifier.width(11.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.size(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = primaryArtist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clickable { onOpenArtist(primaryArtist) }
                )
                if (track.durationMs > 0L) {
                    Text(
                        text = "  •  ${formatDuration(track.durationMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.width(8.dp))

        when {
            isActive -> {
                val progress = downloadTask.progressPercent / 100f
                if (downloadTask.progressPercent in 10..95) {
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            else -> {
                Surface(
                    onClick = onDownload,
                    shape = CircleShape,
                    color = if (downloadTask?.status == DownloadStatus.FAILED) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (downloadTask?.status == DownloadStatus.FAILED) {
                                Icons.Filled.Refresh
                            } else {
                                Icons.Filled.Download
                            },
                            contentDescription = "Download ${track.title}",
                            tint = if (downloadTask?.status == DownloadStatus.FAILED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onPrimary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
