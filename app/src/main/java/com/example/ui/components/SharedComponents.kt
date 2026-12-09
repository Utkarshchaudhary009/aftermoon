package com.example.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import android.content.Context
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.example.R
import com.example.data.local.TrackEntity
import com.example.ui.theme.MonoNumericStyle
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

/**
 * Resolution tiers for the progressive low-memory cover-art engine.
 * Keeps off-screen and list artwork tiny in RGB_565 (~32–50 KB each) while progressively
 * upgrading active hero artwork from the cached thumbnail on demand.
 */
enum class ArtworkTier(val maxPx: Int) {
    MOSAIC_TILE(96),
    THUMBNAIL(128),
    PORTRAIT(160),
    HERO(512)
}

/**
 * Speculatively pre-warms upcoming remote artwork URLs into Coil's disk + RAM caches
 * with the exact same cache key & RGB_565 dimensions used by [AlbumArtwork].
 */
fun prefetchArtworkUrls(
    context: Context,
    urls: Collection<String?>,
    tier: ArtworkTier = ArtworkTier.THUMBNAIL
) {
    if (urls.isEmpty()) return
    val loader = context.imageLoader
    val memCache = loader.memoryCache
    for (raw in urls) {
        val url = raw?.trim().orEmpty()
        if (url.isEmpty()) continue
        val cacheKey = "${url}_${tier.name}"
        if (memCache?.get(MemoryCache.Key(cacheKey)) != null) continue
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(tier.maxPx, tier.maxPx)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .memoryCacheKey(cacheKey)
            .build()
        loader.enqueue(request)
    }
}

@Composable
fun AlbumArtwork(
    localPath: String? = null,
    remoteUrl: String? = null,
    size: Dp = 56.dp,
    cornerRadius: Dp = 14.dp,
    modifier: Modifier = Modifier,
    tier: ArtworkTier = ArtworkTier.THUMBNAIL
) {
    val context = LocalContext.current
    val model: Any = remember(localPath, remoteUrl) {
        resolveArtworkModel(localPath, remoteUrl)
    }
    val modelKey = remember(localPath, remoteUrl) {
        localPath?.trim()?.takeIf { it.isNotEmpty() }
            ?: remoteUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: "default_art"
    }
    val isRemoteLoad = remember(localPath, remoteUrl) {
        localPath.isNullOrBlank() && !remoteUrl.isNullOrBlank()
    }
    val isAlreadyInMemoryCache = remember(context, modelKey, tier) {
        context.imageLoader.memoryCache?.get(MemoryCache.Key("${modelKey}_${tier.name}")) != null
    }
    val request = remember(context, model, modelKey, tier, remoteUrl, isAlreadyInMemoryCache) {
        ImageRequest.Builder(context)
            .data(model)
            .size(tier.maxPx, tier.maxPx)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .memoryCacheKey("${modelKey}_${tier.name}")
            .apply {
                when (tier) {
                    ArtworkTier.HERO -> {
                        val previewTier = if (!remoteUrl.isNullOrBlank()) {
                            ArtworkTier.PORTRAIT
                        } else {
                            ArtworkTier.THUMBNAIL
                        }
                        placeholderMemoryCacheKey("${modelKey}_${previewTier.name}")
                        // Stream hero into view without evicting thumbnails from the tiny RAM cache
                        memoryCachePolicy(CachePolicy.READ_ONLY)
                        crossfade(if (isAlreadyInMemoryCache) 0 else 160)
                    }
                    ArtworkTier.MOSAIC_TILE -> {
                        crossfade(false)
                    }
                    ArtworkTier.THUMBNAIL, ArtworkTier.PORTRAIT -> {
                        crossfade(if (isAlreadyInMemoryCache) 0 else 120)
                    }
                }
            }
            .build()
    }

    var isImageLoading by remember(modelKey, isAlreadyInMemoryCache) {
        mutableStateOf(isRemoteLoad && !isAlreadyInMemoryCache)
    }

    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(cornerRadius),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (isImageLoading) {
                ShimmerSurface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(cornerRadius)
                )
            }
            AsyncImage(
                model = request,
                placeholder = if (isRemoteLoad) null else painterResource(R.drawable.img_default_album_art_1796642456981),
                error = painterResource(R.drawable.img_default_album_art_1796642456981),
                contentDescription = stringResource(R.string.cd_album_art),
                contentScale = ContentScale.Crop,
                onLoading = { if (!isAlreadyInMemoryCache) isImageLoading = true },
                onSuccess = { isImageLoading = false },
                onError = { isImageLoading = false },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun PlaylistMosaicArtwork(
    coverPaths: List<String>,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp
) {
    val context = LocalContext.current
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
            MosaicTile(validPaths.first(), Modifier.fillMaxSize(), maxPx = ArtworkTier.THUMBNAIL.maxPx)
        } else {
            val defaultRequest = remember(context) {
                ImageRequest.Builder(context)
                    .data(R.drawable.img_default_album_art_1796642456981)
                    .size(ArtworkTier.THUMBNAIL.maxPx, ArtworkTier.THUMBNAIL.maxPx)
                    .precision(Precision.INEXACT)
                    .bitmapConfig(Bitmap.Config.RGB_565)
                    .memoryCacheKey("default_mosaic_art")
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = defaultRequest,
                contentDescription = stringResource(R.string.cd_album_art),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun MosaicTile(
    path: String,
    modifier: Modifier,
    maxPx: Int = ArtworkTier.MOSAIC_TILE.maxPx
) {
    val context = LocalContext.current
    val model = remember(path) { resolveArtworkModel(path, null) }
    val request = remember(context, model, path, maxPx) {
        ImageRequest.Builder(context)
            .data(model)
            .size(maxPx, maxPx)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .memoryCacheKey("${path}_MOSAIC_${maxPx}")
            .crossfade(false)
            .build()
    }
    AsyncImage(
        model = request,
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
 * Clean cover-first track row without any number listing:
 * Left: crisp album cover artwork with live equalizer overlay when playing.
 * Center: song title + single muted "Artist • 4:21" line.
 * Right: minimal horizontal ellipsis (...) opening actions cleanly.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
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
    subtitleSuffix: String? = null,
    onSearchLyrics: (() -> Unit)? = null,
    onGoToArtist: (() -> Unit)? = null,
    onExportToPublicMusic: (() -> Unit)? = null,
    extraTrailingContent: (@Composable () -> Unit)? = null
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("track_row_${track.id}")
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (extraTrailingContent == null) {
                    {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        menuExpanded = true
                    }
                } else {
                    null
                }
            ),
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
            // Always show crisp album cover art with live equalizer overlay when playing (zero numbering)
            val artSize = 48.dp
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
            }
        }
    }

    if (menuExpanded && extraTrailingContent == null) {
        ModalBottomSheet(
            onDismissRequest = { menuExpanded = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AlbumArtwork(
                        localPath = track.coverArtPath,
                        size = 48.dp,
                        cornerRadius = 12.dp
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append(track.artist)
                                if (track.album.isNotBlank()) {
                                    append("  •  ")
                                    append(track.album)
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(6.dp))

                TrackSheetActionRow(
                    icon = if (track.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    label = if (track.isFavorite) "Remove Favorite" else "Favorite",
                    tint = if (track.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    onClick = {
                        menuExpanded = false
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleFavorite()
                    }
                )
                TrackSheetActionRow(
                    icon = Icons.Filled.PlayArrow,
                    label = "Play Next",
                    onClick = {
                        menuExpanded = false
                        onPlayNext()
                    }
                )
                TrackSheetActionRow(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    label = "Add to Queue",
                    onClick = {
                        menuExpanded = false
                        onAddToQueue()
                    }
                )
                TrackSheetActionRow(
                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                    label = "Add to Playlist",
                    onClick = {
                        menuExpanded = false
                        onAddToPlaylist()
                    }
                )
                if (onGoToArtist != null &&
                    track.artist.isNotBlank() &&
                    !track.artist.equals("Unknown Artist", ignoreCase = true)
                ) {
                    TrackSheetActionRow(
                        icon = Icons.Filled.Person,
                        label = stringResource(R.string.artist_go_to),
                        onClick = {
                            menuExpanded = false
                            onGoToArtist()
                        }
                    )
                }
                TrackSheetActionRow(
                    icon = Icons.Filled.Album,
                    label = "Fix Cover Art",
                    onClick = {
                        menuExpanded = false
                        onMatchSpotifyCover()
                    }
                )
                TrackSheetActionRow(
                    icon = Icons.Filled.Edit,
                    label = "Edit Info",
                    onClick = {
                        menuExpanded = false
                        onEditMetadata()
                    }
                )
                if (onExportToPublicMusic != null && track.id > 0L) {
                    TrackSheetActionRow(
                        icon = Icons.AutoMirrored.Filled.DriveFileMove,
                        label = "Export to Public Music",
                        onClick = {
                            menuExpanded = false
                            onExportToPublicMusic()
                        }
                    )
                }

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(vertical = 6.dp)
                )

                TrackSheetActionRow(
                    icon = Icons.Filled.DeleteOutline,
                    label = "Delete",
                    tint = MaterialTheme.colorScheme.error,
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    }
                )

                Spacer(Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun TrackSheetActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = tint
        )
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
