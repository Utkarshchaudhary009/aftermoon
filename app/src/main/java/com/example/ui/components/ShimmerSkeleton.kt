package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Single app-wide shared shimmer progress clock. Reading its value inside `drawBehind`
 * avoids per-frame recompositions across dozens of loading artwork cards during fast scrolls.
 */
val LocalShimmerProgress = staticCompositionLocalOf<State<Float>?> { null }

@Composable
fun ProvideSharedShimmerClock(content: @Composable () -> Unit) {
    val sharedProgress = rememberShimmerProgress()
    CompositionLocalProvider(LocalShimmerProgress provides sharedProgress) {
        content()
    }
}

/**
 * Shared sweeping shimmer progress (0f..1f) modeled on YouTube / YouTube Music skeleton loaders.
 */
@Composable
fun rememberShimmerProgress(durationMillis: Int = 1250): State<Float> {
    val transition = rememberInfiniteTransition(label = "yt_shimmer")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "yt_shimmer_progress"
    )
}

@Composable
fun ShimmerBlock(
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    baseColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    highlightColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
) {
    val blendedHighlight = Color(
        red = baseColor.red + (highlightColor.red - baseColor.red) * highlightColor.alpha,
        green = baseColor.green + (highlightColor.green - baseColor.green) * highlightColor.alpha,
        blue = baseColor.blue + (highlightColor.blue - baseColor.blue) * highlightColor.alpha,
        alpha = 1f
    )
    Box(
        modifier = modifier
            .clip(shape)
            .drawBehind {
                val progress = progressProvider()
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val bandWidth = (w * 0.75f).coerceAtLeast(180f)
                val travel = w + bandWidth * 2f
                val startX = -bandWidth + travel * progress
                val brush = Brush.linearGradient(
                    colors = listOf(baseColor, blendedHighlight, baseColor),
                    start = Offset(startX, 0f),
                    end = Offset(startX + bandWidth, h * 0.65f)
                )
                drawRect(brush = brush)
            }
    )
}

@Composable
fun ShimmerBlock(
    progress: Float,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    baseColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    highlightColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
) {
    ShimmerBlock(
        progressProvider = { progress },
        modifier = modifier,
        shape = shape,
        baseColor = baseColor,
        highlightColor = highlightColor
    )
}

/**
 * Standalone shimmer surface (for artwork placeholders or single pills).
 * Uses the app-wide shared shimmer clock inside `drawBehind` so loading covers never
 * cause per-frame recompositions while swiping.
 */
@Composable
fun ShimmerSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp)
) {
    val sharedState = LocalShimmerProgress.current ?: rememberShimmerProgress()
    ShimmerBlock(
        progressProvider = { sharedState.value },
        modifier = modifier,
        shape = shape
    )
}

private val TitleWidths = listOf(0.68f, 0.54f, 0.76f, 0.60f, 0.72f, 0.50f, 0.65f)
private val SubtitleWidths = listOf(0.42f, 0.36f, 0.48f, 0.34f, 0.44f, 0.38f, 0.40f)

/**
 * YouTube Music-style song row skeleton list (artwork square + 2 staggered text lines).
 */
@Composable
fun TrackListSkeleton(
    count: Int = 5,
    modifier: Modifier = Modifier,
    artworkSize: Dp = 48.dp,
    artworkCornerRadius: Dp = 11.dp,
    showTrailingDuration: Boolean = false,
    horizontalPadding: Dp = 4.dp
) {
    val progress by rememberShimmerProgress()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("skeleton_track_list"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        repeat(count) { index ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerBlock(
                    progress = progress,
                    modifier = Modifier.size(artworkSize),
                    shape = RoundedCornerShape(artworkCornerRadius)
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier
                            .fillMaxWidth(TitleWidths[index % TitleWidths.size])
                            .height(14.dp),
                        shape = RoundedCornerShape(6.dp)
                    )
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier
                            .fillMaxWidth(SubtitleWidths[index % SubtitleWidths.size])
                            .height(11.dp),
                        shape = RoundedCornerShape(5.dp)
                    )
                }
                if (showTrailingDuration) {
                    Spacer(Modifier.width(12.dp))
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier
                            .width(34.dp)
                            .height(11.dp),
                        shape = RoundedCornerShape(5.dp)
                    )
                }
            }
        }
    }
}

/**
 * Artist vertical list skeleton (circular avatar + name & genre bars).
 */
@Composable
fun ArtistRowListSkeleton(
    count: Int = 6,
    modifier: Modifier = Modifier
) {
    val progress by rememberShimmerProgress()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("skeleton_artist_list"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        repeat(count) { index ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerBlock(
                    progress = progress,
                    modifier = Modifier.size(50.dp),
                    shape = CircleShape
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier
                            .fillMaxWidth(TitleWidths[index % TitleWidths.size] * 0.85f)
                            .height(14.dp),
                        shape = RoundedCornerShape(6.dp)
                    )
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier
                            .fillMaxWidth(SubtitleWidths[index % SubtitleWidths.size] * 0.75f)
                            .height(11.dp),
                        shape = RoundedCornerShape(5.dp)
                    )
                }
            }
        }
    }
}

/**
 * Multi-type search "All" tab skeleton: circular Artists row + square Albums row + Song rows.
 */
@Composable
fun SearchAllSkeleton(modifier: Modifier = Modifier) {
    val progress by rememberShimmerProgress()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("skeleton_search_all"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Artists carousel skeleton
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .width(72.dp)
                    .height(16.dp),
                shape = RoundedCornerShape(6.dp)
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                userScrollEnabled = false
            ) {
                items(4) {
                    Column(
                        modifier = Modifier.width(88.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier.size(76.dp),
                            shape = CircleShape
                        )
                        Spacer(Modifier.height(8.dp))
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .width(64.dp)
                                .height(12.dp),
                            shape = RoundedCornerShape(5.dp)
                        )
                        Spacer(Modifier.height(5.dp))
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .width(42.dp)
                                .height(9.dp),
                            shape = RoundedCornerShape(4.dp)
                        )
                    }
                }
            }
        }

        // Albums / Playlists carousel skeleton
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .width(84.dp)
                    .height(16.dp),
                shape = RoundedCornerShape(6.dp)
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                userScrollEnabled = false
            ) {
                items(3) {
                    Column(modifier = Modifier.width(128.dp)) {
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier.size(128.dp),
                            shape = RoundedCornerShape(14.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .fillMaxWidth(0.82f)
                                .height(13.dp),
                            shape = RoundedCornerShape(5.dp)
                        )
                        Spacer(Modifier.height(5.dp))
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .height(10.dp),
                            shape = RoundedCornerShape(4.dp)
                        )
                    }
                }
            }
        }

        // Songs list skeleton
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .width(64.dp)
                    .height(16.dp),
                shape = RoundedCornerShape(6.dp)
            )
            repeat(4) { index ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(11.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .fillMaxWidth(TitleWidths[index % TitleWidths.size])
                                .height(14.dp),
                            shape = RoundedCornerShape(6.dp)
                        )
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .fillMaxWidth(SubtitleWidths[index % SubtitleWidths.size])
                                .height(11.dp),
                            shape = RoundedCornerShape(5.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Full YouTube Music-style Artist Profile body skeleton:
 * Top Songs rows + Discography square carousel + Similar Artists circles + About bio lines.
 */
@Composable
fun ArtistProfileSkeleton(modifier: Modifier = Modifier) {
    val progress by rememberShimmerProgress()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 18.dp)
            .testTag("skeleton_artist_profile"),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        // Best Songs section skeleton
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .width(116.dp)
                    .height(20.dp),
                shape = RoundedCornerShape(7.dp)
            )
            Spacer(Modifier.height(2.dp))
            repeat(5) { index ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(11.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .fillMaxWidth(TitleWidths[index % TitleWidths.size])
                                .height(14.dp),
                            shape = RoundedCornerShape(6.dp)
                        )
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .fillMaxWidth(SubtitleWidths[index % SubtitleWidths.size])
                                .height(11.dp),
                            shape = RoundedCornerShape(5.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier
                            .width(34.dp)
                            .height(11.dp),
                        shape = RoundedCornerShape(5.dp)
                    )
                }
            }
        }

        // Discography horizontal cards skeleton
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .width(132.dp)
                    .height(20.dp),
                shape = RoundedCornerShape(7.dp)
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                userScrollEnabled = false
            ) {
                items(3) {
                    Column(modifier = Modifier.width(146.dp)) {
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier.size(146.dp),
                            shape = RoundedCornerShape(16.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .fillMaxWidth(0.8f)
                                .height(13.dp),
                            shape = RoundedCornerShape(5.dp)
                        )
                        Spacer(Modifier.height(5.dp))
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .fillMaxWidth(0.5f)
                                .height(10.dp),
                            shape = RoundedCornerShape(4.dp)
                        )
                    }
                }
            }
        }

        // Similar Artists circular skeleton
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .width(138.dp)
                    .height(20.dp),
                shape = RoundedCornerShape(7.dp)
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                userScrollEnabled = false
            ) {
                items(4) {
                    Column(
                        modifier = Modifier.width(96.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier.size(86.dp),
                            shape = CircleShape
                        )
                        Spacer(Modifier.height(8.dp))
                        ShimmerBlock(
                            progress = progress,
                            modifier = Modifier
                                .width(68.dp)
                                .height(12.dp),
                            shape = RoundedCornerShape(5.dp)
                        )
                    }
                }
            }
        }

        // About bio card skeleton
        Column(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .width(86.dp)
                    .height(20.dp),
                shape = RoundedCornerShape(7.dp)
            )
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp),
                shape = RoundedCornerShape(5.dp)
            )
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .height(12.dp),
                shape = RoundedCornerShape(5.dp)
            )
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth(0.68f)
                    .height(12.dp),
                shape = RoundedCornerShape(5.dp)
            )
        }
    }
}

/**
 * Full-screen Album / Online Playlist / Online Mix tracklist skeleton (artwork-first, zero numbering).
 */
@Composable
fun AlbumTracklistSkeleton(
    count: Int = 7,
    modifier: Modifier = Modifier
) {
    val progress by rememberShimmerProgress()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("skeleton_album_tracklist"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        repeat(count) { index ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShimmerBlock(
                    progress = progress,
                    modifier = Modifier.size(48.dp),
                    shape = RoundedCornerShape(11.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier
                            .fillMaxWidth(TitleWidths[index % TitleWidths.size])
                            .height(14.dp),
                        shape = RoundedCornerShape(6.dp)
                    )
                    ShimmerBlock(
                        progress = progress,
                        modifier = Modifier
                            .fillMaxWidth(SubtitleWidths[index % SubtitleWidths.size])
                            .height(10.dp),
                        shape = RoundedCornerShape(5.dp)
                    )
                }
            }
        }
    }
}

private val LyricLineWidths = listOf(0.76f, 0.62f, 0.88f, 0.54f, 0.82f, 0.68f, 0.90f, 0.58f, 0.74f)

/**
 * Staggered shimmering lyric lines placeholder while synced lyrics are loading.
 */
@Composable
fun LyricsSkeleton(modifier: Modifier = Modifier) {
    val progress by rememberShimmerProgress()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 22.dp)
            .testTag("skeleton_lyrics"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        LyricLineWidths.forEachIndexed { idx, fraction ->
            if (idx == 4) {
                Spacer(Modifier.height(8.dp))
            }
            ShimmerBlock(
                progress = progress,
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(if (idx == 0 || idx == 5) 22.dp else 18.dp),
                shape = RoundedCornerShape(8.dp)
            )
        }
    }
}

/**
 * Settings Cloud stats bar skeleton while cloud profile / playlists / tracks load.
 */
@Composable
fun CloudStatsSkeleton(modifier: Modifier = Modifier) {
    val progress by rememberShimmerProgress()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp, horizontal = 12.dp)
            .testTag("skeleton_cloud_stats"),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        repeat(3) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ShimmerBlock(
                    progress = progress,
                    modifier = Modifier
                        .width(36.dp)
                        .height(18.dp),
                    shape = RoundedCornerShape(6.dp)
                )
                ShimmerBlock(
                    progress = progress,
                    modifier = Modifier
                        .width(52.dp)
                        .height(10.dp),
                    shape = RoundedCornerShape(4.dp)
                )
            }
        }
    }
}
