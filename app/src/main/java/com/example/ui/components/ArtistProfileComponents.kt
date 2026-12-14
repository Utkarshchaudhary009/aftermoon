package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.api.ArtistBio
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlineTrack
import com.example.data.api.SimilarArtistItem
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackEntity
import com.example.playback.ActiveTrackStatus
import com.example.ui.theme.ArtworkDynamicPalette
import com.example.ui.viewmodel.UiLoadState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArtistHeroHeader(
    artistName: String,
    heroImageUrl: String?,
    fallbackCoverPath: String?,
    genres: List<String>,
    statsLine: String,
    dynamicPalette: ArtworkDynamicPalette,
    isLoadingProfile: Boolean,
    canPlay: Boolean,
    playButtonLabel: String,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onPlayPrimary: () -> Unit,
    onShufflePrimary: () -> Unit,
    scrollOffsetProvider: () -> Float = { 0f },
    showTopBarControls: Boolean = true
) {
    val bgColor = MaterialTheme.colorScheme.background

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(310.dp)
                .clipToBounds()
                .testTag("artist_hero_image")
        ) {
            ArtworkBannerImage(
                imageUrl = heroImageUrl,
                fallbackPath = fallbackCoverPath,
                fallbackSeed = artistName,
                contentDescription = artistName,
                isPendingSource = isLoadingProfile,
                decodeWidthPx = 700,
                decodeHeightPx = 700,
                crossfadeMs = 200,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val scrollPx = scrollOffsetProvider().coerceAtLeast(0f)
                        translationY = scrollPx * 0.42f
                        alpha = (1f - (scrollPx / 920f)).coerceIn(0.45f, 1f)
                    }
            )

            // Top scrim for back & refresh controls
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.56f),
                                Color.Transparent
                            )
                        )
                    )
            )

            // Bottom editorial gradient melting cleanly into app background with dynamic accent tint
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.42f to dynamicPalette.backgroundTop.copy(alpha = 0.58f),
                                0.80f to bgColor.copy(alpha = 0.90f),
                                1.0f to bgColor
                            )
                        )
                    )
            )

            // Top Floating Navigation Bar (rendered inline only when parent doesn't supply sticky overlay)
            if (showTopBarControls) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .align(Alignment.TopCenter),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = onBack,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.42f),
                        modifier = Modifier
                            .size(42.dp)
                            .tactilePressScale(pressedScale = 0.92f)
                            .testTag("artist_back_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = onRefresh,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.42f),
                        modifier = Modifier
                            .size(42.dp)
                            .tactilePressScale(pressedScale = 0.92f)
                            .testTag("artist_refresh_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Crossfade(
                                targetState = isLoadingProfile,
                                animationSpec = tween(200),
                                label = "artist_refresh_icon"
                            ) { loading ->
                                if (loading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "Refresh artist profile",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom-aligned Artist Identity inside hero
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                if (genres.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        genres.take(3).forEach { genre ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f)
                            ) {
                                Text(
                                    text = genre,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                Text(
                    text = artistName,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (statsLine.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = statsLine,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Primary Play / Shuffle Transport Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onPlayPrimary,
                enabled = canPlay,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .tactilePressScale(pressedScale = 0.965f)
                    .testTag("artist_play_all_btn")
            ) {
                Icon(Icons.Outlined.PlayCircle, null, Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text(text = playButtonLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(
                onClick = onShufflePrimary,
                enabled = canPlay,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .tactilePressScale(pressedScale = 0.965f)
                    .testTag("artist_shuffle_btn")
            ) {
                Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text(text = stringResource(R.string.action_shuffle), maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArtistLandscapeProfilePane(
    artistName: String,
    heroImageUrl: String?,
    fallbackCoverPath: String?,
    genres: List<String>,
    statsLine: String,
    dynamicPalette: ArtworkDynamicPalette,
    isLoadingProfile: Boolean,
    canPlay: Boolean,
    playButtonLabel: String,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onPlayPrimary: () -> Unit,
    onShufflePrimary: () -> Unit,
    bottomInsetPadding: PaddingValues = PaddingValues(bottom = 16.dp),
    modifier: Modifier = Modifier
) {
    val bgColor = MaterialTheme.colorScheme.background

    Column(
        modifier = modifier
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 12.dp,
                end = 8.dp,
                top = 8.dp,
                bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
                .clip(RoundedCornerShape(20.dp))
                .testTag("artist_hero_image")
        ) {
            ArtworkBannerImage(
                imageUrl = heroImageUrl,
                fallbackPath = fallbackCoverPath,
                fallbackSeed = artistName,
                contentDescription = artistName,
                isPendingSource = isLoadingProfile,
                decodeWidthPx = 600,
                decodeHeightPx = 600,
                crossfadeMs = 200,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.56f), Color.Transparent)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                dynamicPalette.backgroundTop.copy(alpha = 0.55f),
                                bgColor.copy(alpha = 0.72f)
                            )
                        )
                    )
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp)
                    .align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onBack,
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.45f),
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("artist_back_btn")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Surface(
                    onClick = onRefresh,
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.45f),
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("artist_refresh_btn")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isLoadingProfile) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Refresh artist profile",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (genres.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 6.dp)
            ) {
                genres.take(3).forEach { genre ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        Text(
                            text = genre,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        Text(
            text = artistName,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (statsLine.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = statsLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onPlayPrimary,
                enabled = canPlay,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("artist_play_all_btn")
            ) {
                Icon(Icons.Outlined.PlayCircle, null, Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text(text = playButtonLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(
                onClick = onShufflePrimary,
                enabled = canPlay,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("artist_shuffle_btn")
            ) {
                Icon(Icons.Filled.Shuffle, null, Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
                Text(text = stringResource(R.string.action_shuffle), maxLines = 1)
            }
        }
    }
}

@Composable
fun ArtistTopSongRow(
    song: OnlineTrack,
    savedTrack: TrackEntity?,
    downloadTask: DownloadTaskEntity?,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onTapRow: () -> Unit,
    onDownload: () -> Unit,
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rowBgColor by animateColorAsState(
        targetValue = if (isCurrentTrack) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent,
        animationSpec = tween(220),
        label = "artist_song_bg"
    )
    val rowTitleColor by animateColorAsState(
        targetValue = if (isCurrentTrack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(220),
        label = "artist_song_title"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(rowBgColor)
            .clickable(onClick = onTapRow)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag("artist_top_song_${song.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            AlbumArtwork(
                localPath = savedTrack?.coverArtPath,
                remoteUrl = song.coverUrl,
                size = 48.dp,
                cornerRadius = 11.dp,
                fallbackSeed = song.title
            )
            if (isCurrentTrack) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color.Black.copy(alpha = 0.48f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        AnimatedEqualizerBars(isPlaying = isPlaying, color = Color.White)
                    }
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.SemiBold,
                color = rowTitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    if (song.artists.isNotBlank()) {
                        append(song.artists)
                    } else if (song.albumName.isNotBlank()) {
                        append(song.albumName)
                    }
                    if (song.durationMs > 0L) {
                        if (isNotEmpty()) append("  •  ")
                        append(formatDuration(song.durationMs))
                    } else if (song.releaseYear.isNotBlank()) {
                        if (isNotEmpty()) append("  •  ")
                        append(song.releaseYear)
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(4.dp))

        val isDownloading = downloadTask != null && downloadTask.status in setOf(
            DownloadStatus.QUEUED,
            DownloadStatus.RESOLVING,
            DownloadStatus.DOWNLOADING,
            DownloadStatus.TAGGING
        )
        val actionState = when {
            savedTrack != null -> 2
            isDownloading -> 1
            else -> 0
        }

        AnimatedContent(
            targetState = actionState,
            transitionSpec = {
                (scaleIn(
                    initialScale = 0.72f,
                    animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMedium)
                ) + fadeIn(tween(150))) togetherWith (scaleOut(
                    targetScale = 0.78f,
                    animationSpec = tween(120)
                ) + fadeOut(tween(120)))
            },
            label = "song_download_status_${song.id}"
        ) { state ->
            when (state) {
                2 -> {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("song_saved_${song.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = "Saved offline",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                1 -> {
                    IconButton(
                        onClick = onOpenDownloads,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("song_downloading_${song.id}")
                    ) {
                        val progress = downloadTask?.progressPercent ?: 0
                        if (progress in 1..99) {
                            CircularProgressIndicator(
                                progress = { progress / 100f },
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                else -> {
                    IconButton(
                        onClick = onDownload,
                        modifier = Modifier
                            .size(48.dp)
                            .tactilePressScale(pressedScale = 0.90f)
                            .testTag("song_download_${song.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = "Download ${song.title}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ArtistAlbumCard(
    album: OnlineAlbum,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(148.dp)
            .tactilePressScale(pressedScale = 0.96f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(2.dp)
            .testTag("artist_album_${album.id}")
    ) {
        AlbumArtwork(
            remoteUrl = album.artworkUrl,
            size = 144.dp,
            cornerRadius = 14.dp,
            tier = ArtworkTier.THUMBNAIL,
            fallbackSeed = album.title
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = album.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = buildString {
                album.year?.let { append(it) }
                val typeLabel = when (album.type) {
                    "ep" -> "EP"
                    "single" -> "Single"
                    else -> "Album"
                }
                if (isNotEmpty()) append("  •  ")
                append(typeLabel)
                if (album.trackCount > 1) {
                    append("  •  ${album.trackCount} tracks")
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArtistAboutCard(
    artistName: String,
    heroImageUrl: String?,
    fallbackCoverPath: String?,
    bio: ArtistBio?,
    genres: List<String>,
    careerSpan: String?,
    albumCount: Int,
    singleCount: Int
) {
    var expanded by remember(artistName) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("artist_about_card")
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp)
            ) {
                ArtworkBannerImage(
                    imageUrl = heroImageUrl,
                    fallbackPath = fallbackCoverPath,
                    fallbackSeed = artistName,
                    contentDescription = "About $artistName",
                    decodeWidthPx = 600,
                    decodeHeightPx = 360,
                    crossfadeMs = 0,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.12f),
                                    Color.Black.copy(alpha = 0.78f)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(16.dp)
                ) {
                    Text(
                        text = artistName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!bio?.tagline.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = bio!!.tagline!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.86f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .animateContentSize(
                        animationSpec = spring(
                            dampingRatio = 0.85f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
            ) {
                // Quick Career & Release Stats Pills
                val statChips = buildList {
                    if (!careerSpan.isNullOrBlank()) add("Active $careerSpan")
                    if (albumCount > 0) add("$albumCount ${if (albumCount == 1) "Album" else "Albums"}")
                    if (singleCount > 0) add("$singleCount ${if (singleCount == 1) "Single/EP" else "Singles & EPs"}")
                    genres.take(2).forEach { add(it) }
                }
                if (statChips.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        statChips.forEach { label ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                val summaryText = bio?.summary
                    ?: buildString {
                        append("$artistName")
                        if (genres.isNotEmpty()) {
                            append(" is featured in ${genres.joinToString(", ")}.")
                        } else {
                            append(" — explore their top tracks, albums, and singles right inside afterlife.")
                        }
                    }

                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis
                )

                if (summaryText.length > 180) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
                    ) {
                        Text(if (expanded) "Show less" else "Read more")
                    }
                }
            }
        }
    }
}

@Composable
fun SimilarArtistCard(
    artist: SimilarArtistItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(106.dp)
            .tactilePressScale(pressedScale = 0.95f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .testTag("similar_artist_${artist.name}"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AlbumArtwork(
            remoteUrl = artist.artworkUrl,
            size = 90.dp,
            cornerRadius = 45.dp,
            tier = ArtworkTier.PORTRAIT,
            fallbackSeed = artist.name
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = artist.name,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!artist.primaryGenre.isNullOrBlank()) {
            Text(
                text = artist.primaryGenre,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Full-screen detail UI for Albums, EPs, Singles, Online Playlists, and Online Mixes,
 * unified to match the exact clean full-screen layout of Personal Mixes & Playlists.
 */
@Composable
fun OnlineCollectionDetailScreen(
    album: OnlineAlbum,
    tracksState: UiLoadState<List<OnlineTrack>>,
    isOnline: Boolean = true,
    allLibraryTracks: List<TrackEntity>,
    downloadTasks: List<DownloadTaskEntity>,
    activeTrackStatus: ActiveTrackStatus,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenInternetSettings: () -> Unit = {},
    onPlayLocalTrack: (TrackEntity) -> Unit,
    onStreamOnlineTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadOnlineTrack: (OnlineTrack) -> Unit,
    onOpenDownloadsSheet: () -> Unit,
    bottomInsetPadding: PaddingValues = PaddingValues(bottom = 16.dp)
) {
    BackHandler(onBack = onBack)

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

    val loadedTracks = (tracksState as? UiLoadState.Success)?.data.orEmpty()
    val isCollectionArtLoading = isOnline && (tracksState is UiLoadState.Idle || tracksState is UiLoadState.Loading)
    val displayCount = if (tracksState is UiLoadState.Success) loadedTracks.size else album.trackCount
    val headerLabel = when (album.type.lowercase()) {
        "mix" -> "Mix"
        "playlist" -> "Playlist"
        "ep" -> "EP"
        "single" -> "Single"
        else -> "Album"
    }
    val mosaicCoverUrls = remember(album.type, album.artworkUrl, loadedTracks) {
        val fromTracks = loadedTracks.mapNotNull { it.coverUrl?.takeIf(String::isNotBlank) }.distinct().take(4)
        if (album.type.equals("mix", ignoreCase = true) && fromTracks.isNotEmpty()) {
            fromTracks
        } else if (album.artworkUrl.isNullOrBlank() && fromTracks.isNotEmpty()) {
            fromTracks
        } else {
            emptyList()
        }
    }

    val eyebrowText = remember(headerLabel, album.year, displayCount) {
        buildString {
            append(headerLabel)
            album.year?.let { append("  •  $it") }
            if (displayCount > 0) {
                append("  •  $displayCount ${if (displayCount == 1) "song" else "songs"}")
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .testTag("online_collection_detail_screen")
    ) {
        val isLandscape = maxWidth > maxHeight && maxWidth >= 600.dp

        if (isLandscape) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(0.38f)
                        .widthIn(min = 248.dp, max = 336.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(
                            top = 4.dp,
                            bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
                        )
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("collection_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (mosaicCoverUrls.isNotEmpty()) {
                            PlaylistMosaicArtwork(
                                coverPaths = mosaicCoverUrls,
                                modifier = Modifier.size(92.dp),
                                cornerRadius = 18.dp,
                                isLoading = isCollectionArtLoading,
                                fallbackSeed = album.title
                            )
                        } else {
                            AlbumArtwork(
                                remoteUrl = album.artworkUrl,
                                size = 92.dp,
                                cornerRadius = 18.dp,
                                tier = ArtworkTier.THUMBNAIL,
                                isPendingSource = isCollectionArtLoading && album.artworkUrl.isNullOrBlank(),
                                fallbackSeed = album.title
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = eyebrowText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = album.title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (album.artist.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = album.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                if (loadedTracks.isNotEmpty()) {
                                    onStreamOnlineTrack(loadedTracks.first(), loadedTracks)
                                }
                            },
                            enabled = loadedTracks.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("collection_play_all_btn")
                        ) {
                            Icon(Icons.Outlined.PlayCircle, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.action_play_all),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                if (loadedTracks.isNotEmpty()) {
                                    val shuffled = loadedTracks.shuffled()
                                    onStreamOnlineTrack(shuffled.first(), shuffled)
                                }
                            },
                            enabled = loadedTracks.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("collection_shuffle_btn")
                        ) {
                            Icon(Icons.Filled.Shuffle, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.action_shuffle),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(0.62f)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(
                        top = 12.dp,
                        end = 8.dp,
                        bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    onlineCollectionTrackContent(
                        tracksState = tracksState,
                        isOnline = isOnline,
                        libraryByCatalogId = libraryByCatalogId,
                        libraryByKey = libraryByKey,
                        latestTaskByCatalogId = latestTaskByCatalogId,
                        activeTrackStatus = activeTrackStatus,
                        onRetry = onRetry,
                        onOpenInternetSettings = onOpenInternetSettings,
                        onPlayLocalTrack = onPlayLocalTrack,
                        onStreamOnlineTrack = onStreamOnlineTrack,
                        onDownloadOnlineTrack = onDownloadOnlineTrack,
                        onOpenDownloadsSheet = onOpenDownloadsSheet
                    )
                }
            }
        } else {
            val portraitCollectionState = rememberLazyListState()
            val showCollapsedCollectionTitle by remember(portraitCollectionState) {
                derivedStateOf {
                    portraitCollectionState.firstVisibleItemIndex > 0 ||
                        portraitCollectionState.firstVisibleItemScrollOffset > 220
                }
            }
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("collection_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                    AnimatedVisibility(
                        visible = showCollapsedCollectionTitle,
                        enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 3 },
                        exit = fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 3 }
                    ) {
                        Text(
                            text = album.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 4.dp, end = 12.dp)
                        )
                    }
                }

                LazyColumn(
                    state = portraitCollectionState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    item(key = "collection_header", contentType = "collection_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (mosaicCoverUrls.isNotEmpty()) {
                                PlaylistMosaicArtwork(
                                    coverPaths = mosaicCoverUrls,
                                    modifier = Modifier.size(104.dp),
                                    cornerRadius = 20.dp,
                                    isLoading = isCollectionArtLoading,
                                    fallbackSeed = album.title
                                )
                            } else {
                                AlbumArtwork(
                                    remoteUrl = album.artworkUrl,
                                    size = 104.dp,
                                    cornerRadius = 20.dp,
                                    tier = ArtworkTier.THUMBNAIL,
                                    isPendingSource = isCollectionArtLoading && album.artworkUrl.isNullOrBlank(),
                                    fallbackSeed = album.title
                                )
                            }
                            Spacer(Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = eyebrowText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = album.title,
                                    style = MaterialTheme.typography.headlineMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (album.artist.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = album.artist,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    if (loadedTracks.isNotEmpty()) {
                                        onStreamOnlineTrack(loadedTracks.first(), loadedTracks)
                                    }
                                },
                                enabled = loadedTracks.isNotEmpty(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .tactilePressScale(pressedScale = 0.965f)
                                    .testTag("collection_play_all_btn")
                            ) {
                                Icon(Icons.Outlined.PlayCircle, null, Modifier.size(19.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.action_play_all),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    if (loadedTracks.isNotEmpty()) {
                                        val shuffled = loadedTracks.shuffled()
                                        onStreamOnlineTrack(shuffled.first(), shuffled)
                                    }
                                },
                                enabled = loadedTracks.isNotEmpty(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .tactilePressScale(pressedScale = 0.965f)
                                    .testTag("collection_shuffle_btn")
                            ) {
                                Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.action_shuffle),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                    }

                    onlineCollectionTrackContent(
                        tracksState = tracksState,
                        isOnline = isOnline,
                        libraryByCatalogId = libraryByCatalogId,
                        libraryByKey = libraryByKey,
                        latestTaskByCatalogId = latestTaskByCatalogId,
                        activeTrackStatus = activeTrackStatus,
                        onRetry = onRetry,
                        onOpenInternetSettings = onOpenInternetSettings,
                        onPlayLocalTrack = onPlayLocalTrack,
                        onStreamOnlineTrack = onStreamOnlineTrack,
                        onDownloadOnlineTrack = onDownloadOnlineTrack,
                        onOpenDownloadsSheet = onOpenDownloadsSheet
                    )
                }
            }
        }
    }
}

private fun LazyListScope.onlineCollectionTrackContent(
    tracksState: UiLoadState<List<OnlineTrack>>,
    isOnline: Boolean,
    libraryByCatalogId: Map<String, TrackEntity>,
    libraryByKey: Map<String, TrackEntity>,
    latestTaskByCatalogId: Map<String, DownloadTaskEntity>,
    activeTrackStatus: ActiveTrackStatus,
    onRetry: () -> Unit,
    onOpenInternetSettings: () -> Unit,
    onPlayLocalTrack: (TrackEntity) -> Unit,
    onStreamOnlineTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadOnlineTrack: (OnlineTrack) -> Unit,
    onOpenDownloadsSheet: () -> Unit
) {
    if (!isOnline && tracksState !is UiLoadState.Success) {
        item(key = "collection_offline", contentType = "collection_state") {
            OfflineNoticeCard(
                title = "You're offline",
                message = "Turn on Wi-Fi or mobile data to load this tracklist.",
                onOpenInternetSettings = onOpenInternetSettings,
                secondaryActionLabel = "Retry",
                onSecondaryAction = onRetry,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    } else when (tracksState) {
        is UiLoadState.Idle, UiLoadState.Loading -> {
            item(key = "collection_loading", contentType = "collection_state") {
                AlbumTracklistSkeleton(count = 8)
            }
        }

        is UiLoadState.Error -> {
            item(key = "collection_error", contentType = "collection_state") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tracksState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRetry) { Text("Retry") }
                    }
                }
            }
        }

        is UiLoadState.Success -> {
            val albumTracks = tracksState.data
            if (albumTracks.isEmpty()) {
                item(key = "collection_empty", contentType = "collection_state") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "No songs available yet",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Try refreshing or explore another release.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = albumTracks,
                    key = { idx, t -> "${t.id}_$idx" },
                    contentType = { _, _ -> "collection_track_row" }
                ) { _, track ->
                    val saved = libraryByCatalogId[track.id]
                        ?: libraryByKey["${track.title.trim().lowercase()}|${track.artists.trim().lowercase()}"]
                    val isCurrent = (saved != null && activeTrackStatus.matchesLocalTrack(saved.id)) ||
                        activeTrackStatus.matchesOnlineTrack(track.id, track.title, track.artists)

                    ArtistTopSongRow(
                        song = track,
                        savedTrack = saved,
                        downloadTask = latestTaskByCatalogId[track.id],
                        isCurrentTrack = isCurrent,
                        isPlaying = isCurrent && activeTrackStatus.isPlaying,
                        isBuffering = isCurrent && activeTrackStatus.isBuffering,
                        onTapRow = {
                            if (saved != null) onPlayLocalTrack(saved)
                            else onStreamOnlineTrack(track, albumTracks)
                        },
                        onDownload = { onDownloadOnlineTrack(track) },
                        onOpenDownloads = onOpenDownloadsSheet,
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
    }
}
