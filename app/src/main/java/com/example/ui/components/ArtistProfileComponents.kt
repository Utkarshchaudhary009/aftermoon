package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.R
import com.example.data.api.ArtistBio
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlineTrack
import com.example.data.api.SimilarArtistItem
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.playback.PlaybackUiState
import com.example.ui.theme.ArtworkDynamicPalette
import com.example.ui.viewmodel.UiLoadState
import java.io.File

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
    onShufflePrimary: () -> Unit
) {
    val context = LocalContext.current
    val bgColor = MaterialTheme.colorScheme.background

    val heroModel = remember(heroImageUrl, fallbackCoverPath) {
        when {
            !heroImageUrl.isNullOrBlank() -> heroImageUrl
            !fallbackCoverPath.isNullOrBlank() && fallbackCoverPath.startsWith("http", ignoreCase = true) -> fallbackCoverPath
            !fallbackCoverPath.isNullOrBlank() -> File(fallbackCoverPath).takeIf { it.exists() }
            else -> R.drawable.img_default_album_art_1796642456981
        }
    }
    val heroRequest = remember(context, heroModel) {
        ImageRequest.Builder(context)
            .data(heroModel)
            .size(700, 700)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(200)
            .build()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(310.dp)
                .testTag("artist_hero_image")
        ) {
            AsyncImage(
                model = heroRequest,
                placeholder = painterResource(R.drawable.img_default_album_art_1796642456981),
                error = painterResource(R.drawable.img_default_album_art_1796642456981),
                contentDescription = artistName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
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

            // Top Floating Navigation Bar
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
                        .testTag("artist_refresh_btn")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isLoadingProfile) {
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
                    .testTag("artist_shuffle_btn")
            ) {
                Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text(text = stringResource(R.string.action_shuffle), maxLines = 1)
            }
        }
    }
}

@Composable
fun ArtistTopSongRow(
    rank: Int,
    song: OnlineTrack,
    savedTrack: TrackEntity?,
    downloadTask: DownloadTaskEntity?,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onTapRow: () -> Unit,
    onDownload: () -> Unit,
    onOpenDownloads: () -> Unit
) {
    val isDownloading = downloadTask != null && downloadTask.status in setOf(
        DownloadStatus.QUEUED,
        DownloadStatus.RESOLVING,
        DownloadStatus.DOWNLOADING,
        DownloadStatus.TAGGING
    )
    val isFailed = downloadTask?.status == DownloadStatus.FAILED

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isCurrentTrack) MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
                else Color.Transparent
            )
            .clickable(onClick = onTapRow)
            .padding(horizontal = 6.dp, vertical = 8.dp)
            .testTag("artist_top_song_${song.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.width(26.dp),
            contentAlignment = Alignment.Center
        ) {
            if (isCurrentTrack && !isBuffering) {
                AnimatedEqualizerBars(isPlaying = isPlaying, color = MaterialTheme.colorScheme.primary)
            } else {
                Text(
                    text = rank.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCurrentTrack) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.width(6.dp))

        Box(contentAlignment = Alignment.Center) {
            AlbumArtwork(
                localPath = savedTrack?.coverArtPath,
                remoteUrl = song.coverUrl,
                size = 48.dp,
                cornerRadius = 10.dp
            )
            if (isCurrentTrack && isBuffering) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.48f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (isCurrentTrack) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isCurrentTrack) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    if (song.albumName.isNotBlank()) {
                        append(song.albumName)
                    } else {
                        append(song.artists)
                    }
                    if (song.releaseYear.isNotBlank()) {
                        append("  •  ")
                        append(song.releaseYear)
                    }
                    if (song.durationMs > 0L) {
                        append("  •  ")
                        append(formatDuration(song.durationMs))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ArtistAlbumCard(
    album: OnlineAlbum,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(148.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(2.dp)
            .testTag("artist_album_${album.id}")
    ) {
        AlbumArtwork(
            remoteUrl = album.artworkUrl,
            size = 144.dp,
            cornerRadius = 14.dp,
            tier = ArtworkTier.THUMBNAIL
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
    val context = LocalContext.current

    val bannerModel = remember(heroImageUrl, fallbackCoverPath) {
        when {
            !heroImageUrl.isNullOrBlank() -> heroImageUrl
            !fallbackCoverPath.isNullOrBlank() -> File(fallbackCoverPath).takeIf { it.exists() }
            else -> R.drawable.img_default_album_art_1796642456981
        }
    }
    val bannerRequest = remember(context, bannerModel) {
        ImageRequest.Builder(context)
            .data(bannerModel)
            .size(600, 360)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .crossfade(false)
            .build()
    }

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
                AsyncImage(
                    model = bannerRequest,
                    placeholder = painterResource(R.drawable.img_default_album_art_1796642456981),
                    error = painterResource(R.drawable.img_default_album_art_1796642456981),
                    contentDescription = "About $artistName",
                    contentScale = ContentScale.Crop,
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

            Column(modifier = Modifier.padding(16.dp)) {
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
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(106.dp)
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
            tier = ArtworkTier.PORTRAIT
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumTracklistSheet(
    album: OnlineAlbum,
    tracksState: UiLoadState<List<OnlineTrack>>,
    isOnline: Boolean = true,
    allLibraryTracks: List<TrackEntity>,
    downloadTasks: List<DownloadTaskEntity>,
    playbackState: PlaybackUiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onOpenInternetSettings: () -> Unit = {},
    onPlayLocalTrack: (TrackEntity) -> Unit,
    onStreamOnlineTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onDownloadOnlineTrack: (OnlineTrack) -> Unit,
    onOpenDownloadsSheet: () -> Unit
) {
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = { WindowInsets(0) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .testTag("album_tracklist_sheet")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlbumArtwork(
                    remoteUrl = album.artworkUrl,
                    size = 76.dp,
                    cornerRadius = 14.dp,
                    tier = ArtworkTier.THUMBNAIL
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = album.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = buildString {
                            append(album.artist)
                            album.year?.let { append("  •  $it") }
                            if (album.trackCount > 0) append("  •  ${album.trackCount} tracks")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            if (!isOnline && tracksState !is UiLoadState.Success) {
                OfflineNoticeCard(
                    title = "You're offline",
                    message = "Turn on Wi-Fi or mobile data to load this tracklist.",
                    onOpenInternetSettings = onOpenInternetSettings,
                    secondaryActionLabel = "Retry",
                    onSecondaryAction = onRetry,
                    modifier = Modifier.padding(top = 6.dp, bottom = 18.dp)
                )
            } else when (tracksState) {
                is UiLoadState.Idle, UiLoadState.Loading -> {
                    AlbumTracklistSkeleton(count = 7)
                }

                is UiLoadState.Error -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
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

                is UiLoadState.Success -> {
                    val albumTracks = tracksState.data
                    if (albumTracks.isEmpty()) {
                        Text(
                            text = "No tracks available for this release.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp)
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onStreamOnlineTrack(albumTracks.first(), albumTracks) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Icon(Icons.Outlined.PlayCircle, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (album.type == "playlist") "Play Playlist" else "Play Album")
                            }
                            FilledTonalButton(
                                onClick = {
                                    val shuffled = albumTracks.shuffled()
                                    onStreamOnlineTrack(shuffled.first(), shuffled)
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                            ) {
                                Icon(Icons.Filled.Shuffle, null, Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Shuffle")
                            }
                        }

                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            itemsIndexed(albumTracks, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                                val saved = libraryByCatalogId[track.id]
                                    ?: libraryByKey["${track.title.trim().lowercase()}|${track.artists.trim().lowercase()}"]
                                val current = playbackState.currentTrack
                                val isCurrent = current != null &&
                                    ((saved != null && current.id == saved.id) ||
                                        (current.sourceType == TrackSourceType.ONLINE_STREAM &&
                                            current.spotifyTrackId == track.id))

                                ArtistTopSongRow(
                                    rank = idx + 1,
                                    song = track,
                                    savedTrack = saved,
                                    downloadTask = latestTaskByCatalogId[track.id],
                                    isCurrentTrack = isCurrent,
                                    isPlaying = isCurrent && playbackState.isPlaying,
                                    isBuffering = isCurrent && playbackState.isBuffering,
                                    onTapRow = {
                                        if (saved != null) onPlayLocalTrack(saved)
                                        else onStreamOnlineTrack(track, albumTracks)
                                    },
                                    onDownload = { onDownloadOnlineTrack(track) },
                                    onOpenDownloads = onOpenDownloadsSheet
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
