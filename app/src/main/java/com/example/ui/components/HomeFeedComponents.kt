package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.api.OnlineTrack
import com.example.data.discovery.SuggestedPlaylist
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackSourceType
import com.example.playback.PlaybackUiState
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
    feedState: UiLoadState<List<OnlineTrack>>,
    suggestedPlaylists: List<SuggestedPlaylist>,
    artists: List<ArtistSummary>,
    artistAvatarUrls: Map<String, String>,
    downloadTasks: List<DownloadTaskEntity>,
    playbackState: PlaybackUiState,
    onRefresh: () -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenSuggestedMix: (SuggestedPlaylist) -> Unit,
    onStreamTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadTrack: (OnlineTrack) -> Unit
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
            .padding(top = 2.dp, bottom = 10.dp)
    ) {
        if (suggestedPlaylists.isNotEmpty()) {
            SectionTitle("Suggested mixes", topPadding = 4.dp)
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 2.dp)
            ) {
                items(suggestedPlaylists, key = { it.id }) { playlist ->
                    SuggestedPlaylistCard(
                        playlist = playlist,
                        onClick = { onOpenSuggestedMix(playlist) }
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
                        val remoteImageUrl = artistAvatarUrls[artist.name]
                        AlbumArtwork(
                            localPath = if (remoteImageUrl.isNullOrBlank()) artist.fallbackCoverPath else null,
                            remoteUrl = remoteImageUrl,
                            size = 62.dp,
                            cornerRadius = 31.dp,
                            tier = ArtworkTier.PORTRAIT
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 4.dp, start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "New for you",
                style = MaterialTheme.typography.titleLarge
            )
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Refresh recommendations",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        when (feedState) {
            is UiLoadState.Loading, UiLoadState.Idle -> {
                TrackListSkeleton(
                    count = 5,
                    artworkSize = 48.dp,
                    artworkCornerRadius = 11.dp,
                    horizontalPadding = 4.dp
                )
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
                    val visibleFeed = items.take(6)
                    Column {
                        visibleFeed.forEach { track ->
                            val current = playbackState.currentTrack
                            val isStreamingThis = current != null &&
                                current.sourceType == TrackSourceType.ONLINE_STREAM &&
                                current.spotifyTrackId == track.id
                            FeedTrackRow(
                                track = track,
                                downloadTask = latestTaskByTrack[track.id],
                                isCurrentTrack = isStreamingThis,
                                isPlaying = isStreamingThis && playbackState.isPlaying,
                                isBuffering = isStreamingThis && playbackState.isBuffering,
                                onStream = { onStreamTrack(track, visibleFeed) },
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
private fun SectionTitle(
    text: String,
    topPadding: androidx.compose.ui.unit.Dp = 18.dp
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = topPadding, bottom = 10.dp, start = 4.dp)
    )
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
    track: OnlineTrack,
    downloadTask: DownloadTaskEntity?,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onStream: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onDownload: () -> Unit
) {
    val isActive = downloadTask != null && downloadTask.status in activeDownloadStatuses
    val primaryArtist = remember(track.artists) {
        track.artists.substringBefore(",").substringBefore("&").trim().ifBlank { track.artists }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (isCurrentTrack) MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.7f)
                else Color.Transparent
            )
            .clickable(onClick = onStream)
            .padding(horizontal = 4.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            AlbumArtwork(
                remoteUrl = track.coverUrl,
                size = 46.dp,
                cornerRadius = 10.dp
            )
            if (isCurrentTrack) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        AnimatedEqualizerBars(isPlaying = isPlaying, color = Color.White)
                    }
                }
            }
        }

        Spacer(Modifier.width(11.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isCurrentTrack) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isCurrentTrack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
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
    }
}
