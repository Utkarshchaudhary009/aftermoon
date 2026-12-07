package com.example.ui.components

import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.TrackEntity
import com.example.ui.theme.SlateMuted
import java.io.File
import java.util.Locale

private fun resolveArtworkModel(localPath: String?, remoteUrl: String?): Any {
    val trimmedLocal = localPath?.trim().orEmpty()
    if (trimmedLocal.isNotEmpty()) {
        when {
            trimmedLocal.startsWith("http://", ignoreCase = true) ||
                trimmedLocal.startsWith("https://", ignoreCase = true) -> return trimmedLocal
            trimmedLocal.startsWith("content://", ignoreCase = true) -> return Uri.parse(trimmedLocal)
            trimmedLocal.startsWith("file://", ignoreCase = true) -> {
                val path = Uri.parse(trimmedLocal).path
                if (!path.isNullOrBlank() && File(path).exists()) return File(path)
            }
            else -> {
                val file = File(trimmedLocal)
                if (file.exists()) return file
            }
        }
    }
    val trimmedRemote = remoteUrl?.trim().orEmpty()
    if (trimmedRemote.isNotEmpty()) return trimmedRemote
    return R.drawable.img_default_album_art_1796642456981
}

private fun isUsableArtworkPath(path: String): Boolean {
    val trimmed = path.trim()
    if (trimmed.isEmpty()) return false
    return when {
        trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("content://", ignoreCase = true) -> true
        trimmed.startsWith("file://", ignoreCase = true) -> {
            val filePath = Uri.parse(trimmed).path
            !filePath.isNullOrBlank() && File(filePath).exists()
        }
        else -> File(trimmed).exists()
    }
}

@Composable
fun AlbumArtwork(
    localPath: String? = null,
    remoteUrl: String? = null,
    size: Dp = 56.dp,
    cornerRadius: Dp = 14.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val model: Any = remember(localPath, remoteUrl) {
        resolveArtworkModel(localPath, remoteUrl)
    }

    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(cornerRadius),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(model)
                .crossfade(true)
                .build(),
            placeholder = painterResource(R.drawable.img_default_album_art_1796642456981),
            error = painterResource(R.drawable.img_default_album_art_1796642456981),
            contentDescription = stringResource(R.string.cd_album_art),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
fun PlaylistMosaicArtwork(
    coverPaths: List<String>,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp
) {
    val validPaths = remember(coverPaths) {
        coverPaths.filter(::isUsableArtworkPath).take(4)
    }
    Surface(
        modifier = modifier.aspectRatio(1f),
        shape = RoundedCornerShape(cornerRadius),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        if (validPaths.size >= 4) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f)) {
                    MosaicTile(validPaths[0], Modifier.weight(1f).fillMaxSize())
                    MosaicTile(validPaths[1], Modifier.weight(1f).fillMaxSize())
                }
                Row(Modifier.weight(1f)) {
                    MosaicTile(validPaths[2], Modifier.weight(1f).fillMaxSize())
                    MosaicTile(validPaths[3], Modifier.weight(1f).fillMaxSize())
                }
            }
        } else if (validPaths.isNotEmpty()) {
            MosaicTile(validPaths.first(), Modifier.fillMaxSize())
        } else {
            AsyncImage(
                model = R.drawable.img_default_album_art_1796642456981,
                contentDescription = stringResource(R.string.cd_album_art),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun MosaicTile(path: String, modifier: Modifier) {
    val model = remember(path) { resolveArtworkModel(path, null) }
    AsyncImage(
        model = model,
        placeholder = painterResource(R.drawable.img_default_album_art_1796642456981),
        error = painterResource(R.drawable.img_default_album_art_1796642456981),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
    )
}

@Composable
fun AnimatedEqualizerBars(
    isPlaying: Boolean,
    color: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "eq")
    val bar1 by transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
        label = "bar1"
    )
    val bar2 by transition.animateFloat(
        initialValue = 0.95f,
        targetValue = 0.30f,
        animationSpec = infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse),
        label = "bar2"
    )
    val bar3 by transition.animateFloat(
        initialValue = 0.42f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(360, easing = LinearEasing), RepeatMode.Reverse),
        label = "bar3"
    )
    val bar4 by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(460, easing = LinearEasing), RepeatMode.Reverse),
        label = "bar4"
    )

    Row(
        modifier = modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        listOf(
            if (isPlaying) bar1 else 0.40f,
            if (isPlaying) bar2 else 0.75f,
            if (isPlaying) bar3 else 0.55f,
            if (isPlaying) bar4 else 0.35f
        ).forEach { fraction ->
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height((14 * fraction).dp)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

/**
 * Minimalist numbered track row inspired by the reference design:
 * Left: two-digit muted index (01, 02...) or live charcoal equalizer when active.
 * Center: crisp song title + single muted "Artist • 4:21" line (zero noisy badges).
 * Right: minimal horizontal ellipsis (...) opening actions cleanly.
 */
@Composable
fun TrackRowItem(
    track: TrackEntity,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onMatchSpotifyCover: () -> Unit,
    onEditMetadata: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    trackNumber: Int? = null,
    subtitleSuffix: String? = null,
    onSearchLyrics: (() -> Unit)? = null,
    extraTrailingContent: (@Composable () -> Unit)? = null
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("track_row_${track.id}")
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (isCurrentTrack) {
            MaterialTheme.colorScheme.surfaceContainer
        } else {
            Color.Transparent
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (trackNumber != null) {
                Box(
                    modifier = Modifier.width(24.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = String.format(Locale.US, "%02d", trackNumber),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.Medium,
                        color = if (isCurrentTrack) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Spacer(Modifier.width(4.dp))
            }

            // Always show crisp album cover art with live equalizer overlay when playing
            val artSize = if (trackNumber != null) 44.dp else 48.dp
            Box(contentAlignment = Alignment.Center) {
                AlbumArtwork(
                    localPath = track.coverArtPath,
                    size = artSize,
                    cornerRadius = 11.dp
                )
                if (isCurrentTrack) {
                    Box(
                        modifier = Modifier
                            .size(artSize)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedEqualizerBars(isPlaying = isPlaying, color = Color.White)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                val subtitle = buildString {
                    append(track.artist)
                    if (track.durationMs > 0L) {
                        append("  •  ")
                        append(formatDuration(track.durationMs))
                    }
                    if (!subtitleSuffix.isNullOrBlank()) {
                        append("  •  ")
                        append(subtitleSuffix)
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (extraTrailingContent != null) {
                extraTrailingContent()
            } else {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("track_menu_${track.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreHoriz,
                            contentDescription = stringResource(R.string.cd_more_options),
                            tint = SlateMuted
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (track.isFavorite) "Remove Favorite" else "Favorite") },
                            leadingIcon = {
                                Icon(
                                    if (track.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleFavorite()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Play Next") },
                            leadingIcon = { Icon(Icons.Filled.PlayArrow, null) },
                            onClick = {
                                menuExpanded = false
                                onPlayNext()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Add to Queue") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) },
                            onClick = {
                                menuExpanded = false
                                onAddToQueue()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Add to Playlist") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                            onClick = {
                                menuExpanded = false
                                onAddToPlaylist()
                            }
                        )
                        if (onSearchLyrics != null) {
                            DropdownMenuItem(
                                text = { Text("Search / Add Lyrics") },
                                leadingIcon = { Icon(Icons.Filled.Lyrics, null) },
                                onClick = {
                                    menuExpanded = false
                                    onSearchLyrics()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Match iTunes Cover & Tags") },
                            leadingIcon = { Icon(Icons.Filled.Album, null) },
                            onClick = {
                                menuExpanded = false
                                onMatchSpotifyCover()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Edit Track Info") },
                            leadingIcon = { Icon(Icons.Filled.Edit, null) },
                            onClick = {
                                menuExpanded = false
                                onEditMetadata()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Remove Track", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(Icons.Filled.DeleteOutline, null, tint = MaterialTheme.colorScheme.error)
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "0:00"
    val totalSeconds = durationMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun formatDurationSeconds(seconds: Long): String = formatDuration(seconds * 1000L)

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        String.format(Locale.US, "%.0f KB", kb)
    }
}
