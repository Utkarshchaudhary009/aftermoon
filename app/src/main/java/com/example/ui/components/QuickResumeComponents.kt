package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.PlaylistSummary
import com.example.data.local.RecentStreamedTrack
import com.example.data.local.TrackEntity
import com.example.playback.ActiveTrackStatus

@Immutable
sealed interface QuickResumeItem {
    val stableKey: String
    val title: String

    data class LikedSongsShortcut(
        val trackCount: Int
    ) : QuickResumeItem {
        override val stableKey: String = "qr_liked_songs"
        override val title: String = "Liked Songs"
    }

    data class PlaylistShortcut(
        val summary: PlaylistSummary
    ) : QuickResumeItem {
        override val stableKey: String = "qr_pl_${summary.playlist.id}"
        override val title: String = summary.playlist.name
    }

    data class TrackShortcut(
        val track: TrackEntity
    ) : QuickResumeItem {
        override val stableKey: String = "qr_track_${track.id}"
        override val title: String = track.title
    }

    data class StreamedTrackShortcut(
        val track: RecentStreamedTrack
    ) : QuickResumeItem {
        override val stableKey: String = "qr_stream_${track.id}"
        override val title: String = track.title
    }
}

/**
 * Personal-only Quick Resume curator (Zero Mix Duplication):
 * Surfaces Liked Songs, user Playlists, and Recently Played songs (both local & streamed)
 * sorted chronologically so streamed tracks appear immediately in the 2x3 grid.
 */
fun buildQuickResumeItems(
    allTracks: List<TrackEntity>,
    playlists: List<PlaylistSummary>,
    recentStreamedTracks: List<RecentStreamedTrack> = emptyList()
): List<QuickResumeItem> {
    val result = mutableListOf<QuickResumeItem>()
    val seenTrackIds = HashSet<Long>()
    val seenTitles = HashSet<String>()

    fun normalizeSongKey(title: String, artist: String): String =
        "${title.trim().lowercase()}|${artist.trim().lowercase()}"

    val localByCatalogId = HashMap<String, TrackEntity>(allTracks.size)
    val localBySongKey = HashMap<String, TrackEntity>(allTracks.size)
    for (local in allTracks) {
        local.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { localByCatalogId[it] = local }
        localBySongKey[normalizeSongKey(local.title, local.artist)] = local
    }

    fun addIfUnique(item: QuickResumeItem) {
        if (result.size >= 6) return
        if (item is QuickResumeItem.TrackShortcut && !seenTrackIds.add(item.track.id)) return
        val key = item.title.trim().lowercase()
        if (key.isNotBlank() && seenTitles.add(key)) {
            result += item
        }
    }

    // 1. Liked Songs shortcut (when user has at least 1 favorited track)
    val likedCount = allTracks.count { it.isFavorite }
    if (likedCount > 0) {
        addIfUnique(QuickResumeItem.LikedSongsShortcut(likedCount))
    }

    // 2. Up to 2 user playlists that have songs (leaving room for recent local & streamed songs)
    playlists
        .filter { it.trackCount > 0 }
        .take(2)
        .forEach { addIfUnique(QuickResumeItem.PlaylistShortcut(it)) }

    // 3. Fill remaining slots with merged chronological recents (local played + recently streamed)
    if (result.size < 6) {
        data class RecentEntry(
            val timestampMs: Long,
            val playCount: Int,
            val item: QuickResumeItem
        )
        val mergedRecents = mutableListOf<RecentEntry>()
        allTracks
            .filter { it.lastPlayedAt != null || it.playCount > 0 }
            .forEach { local ->
                mergedRecents += RecentEntry(
                    timestampMs = local.lastPlayedAt ?: 0L,
                    playCount = local.playCount,
                    item = QuickResumeItem.TrackShortcut(local)
                )
            }
        recentStreamedTracks.forEach { streamed ->
            val matchingLocal = localByCatalogId[streamed.id]
                ?: localBySongKey[normalizeSongKey(streamed.title, streamed.artists)]
            if (matchingLocal != null) {
                mergedRecents += RecentEntry(
                    timestampMs = maxOf(streamed.playedAtMs, matchingLocal.lastPlayedAt ?: 0L),
                    playCount = matchingLocal.playCount,
                    item = QuickResumeItem.TrackShortcut(matchingLocal)
                )
            } else {
                mergedRecents += RecentEntry(
                    timestampMs = streamed.playedAtMs,
                    playCount = 1,
                    item = QuickResumeItem.StreamedTrackShortcut(streamed)
                )
            }
        }
        mergedRecents
            .sortedWith(
                compareByDescending<RecentEntry> { it.timestampMs }
                    .thenByDescending { it.playCount }
            )
            .forEach { addIfUnique(it.item) }
    }

    // 4. Fallback to remaining playlists if user has many playlists and few recent plays
    if (result.size < 6) {
        playlists
            .filter { it.trackCount > 0 }
            .forEach { addIfUnique(QuickResumeItem.PlaylistShortcut(it)) }
    }

    // 5. Fallback to most recently added local songs so library listeners always get a balanced grid
    if (result.size < 6) {
        allTracks
            .sortedByDescending { it.addedAt }
            .forEach { addIfUnique(QuickResumeItem.TrackShortcut(it)) }
    }

    return result.take(6)
}

/**
 * Personal 2x3 Quick Resume Grid (Jakob's Law + Hick's Law + Fitts's Law):
 * Up to 6 borderless tonal 56dp horizontal tiles for instant one-tap personal music resumption.
 */
@Composable
fun QuickResumeGrid(
    items: List<QuickResumeItem>,
    activeTrackStatus: ActiveTrackStatus,
    onOpenLikedSongs: () -> Unit,
    onPlayTrack: (TrackEntity) -> Unit,
    onPlayStreamedTrack: (RecentStreamedTrack) -> Unit = {},
    onOpenPlaylist: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    val rows = remember(items) { items.chunked(2) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_quick_resume_grid"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { item ->
                    val isCurrentlyPlaying = when (item) {
                        is QuickResumeItem.TrackShortcut ->
                            activeTrackStatus.matchesLocalTrack(item.track.id)
                        is QuickResumeItem.StreamedTrackShortcut ->
                            activeTrackStatus.matchesOnlineTrack(
                                item.track.id,
                                item.track.title,
                                item.track.artists
                            )
                        else -> false
                    }
                    QuickResumeTile(
                        item = item,
                        isCurrentlyPlaying = isCurrentlyPlaying,
                        isPlayingAudio = activeTrackStatus.isPlaying,
                        onClick = {
                            when (item) {
                                is QuickResumeItem.LikedSongsShortcut -> onOpenLikedSongs()
                                is QuickResumeItem.PlaylistShortcut -> onOpenPlaylist(item.summary.playlist.id)
                                is QuickResumeItem.TrackShortcut -> onPlayTrack(item.track)
                                is QuickResumeItem.StreamedTrackShortcut -> onPlayStreamedTrack(item.track)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun QuickResumeTile(
    item: QuickResumeItem,
    isCurrentlyPlaying: Boolean,
    isPlayingAudio: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val tileShape = RoundedCornerShape(14.dp)

    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        interactionSource = interactionSource,
        shape = tileShape,
        color = if (isCurrentlyPlaying) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = modifier
            .height(56.dp)
            .tactilePressScale(interactionSource, pressedScale = 0.96f)
            .testTag("quick_resume_${item.stableKey}")
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp))
            ) {
                when (item) {
                    is QuickResumeItem.LikedSongsShortcut -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            MaterialTheme.colorScheme.tertiary,
                                            MaterialTheme.colorScheme.primary
                                        )
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Favorite,
                                contentDescription = stringResource(R.string.quick_resume_liked_songs),
                                tint = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    is QuickResumeItem.TrackShortcut -> {
                        AlbumArtwork(
                            localPath = item.track.coverArtPath,
                            size = 56.dp,
                            cornerRadius = 0.dp,
                            fallbackSeed = item.track.title
                        )
                    }
                    is QuickResumeItem.StreamedTrackShortcut -> {
                        AlbumArtwork(
                            remoteUrl = item.track.coverUrl,
                            size = 56.dp,
                            cornerRadius = 0.dp,
                            fallbackSeed = item.track.title
                        )
                    }
                    is QuickResumeItem.PlaylistShortcut -> {
                        PlaylistMosaicArtwork(
                            coverPaths = item.summary.coverPaths,
                            cornerRadius = 0.dp,
                            fallbackSeed = item.summary.playlist.name,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            Spacer(Modifier.width(10.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = if (isCurrentlyPlaying) 6.dp else 10.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = if (item is QuickResumeItem.LikedSongsShortcut) {
                        stringResource(R.string.quick_resume_liked_songs)
                    } else {
                        item.title
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isCurrentlyPlaying) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isCurrentlyPlaying) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = if (item is QuickResumeItem.LikedSongsShortcut) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (item is QuickResumeItem.LikedSongsShortcut) {
                    Text(
                        text = "${item.trackCount} ${if (item.trackCount == 1) "song" else "songs"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isCurrentlyPlaying) {
                AnimatedEqualizerBars(
                    isPlaying = isPlayingAudio,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(end = 10.dp)
                )
            }
        }
    }
}
