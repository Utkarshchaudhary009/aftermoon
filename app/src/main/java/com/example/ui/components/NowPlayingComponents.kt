package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.RepeatModeState
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.data.lyrics.LyricsParser
import com.example.playback.PlaybackUiState
import com.example.ui.theme.MonoNumericStyle
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.rememberArtworkDynamicPalette
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Signature dark-charcoal docked mini-player bar inspired by the reference design:
 * deep charcoal container with top rounded corners, crisp white title, heart toggle,
 * and a pure-white rounded-square Play/Pause button.
 */
@Composable
fun MiniPlayerBar(
    playbackState: PlaybackUiState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit = {},
    onToggleFavorite: (TrackEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val track = playbackState.currentTrack ?: return
    val dynamicPalette = rememberArtworkDynamicPalette(track.coverArtPath)
    val haptic = LocalHapticFeedback.current
    val progress = if (playbackState.durationMs > 0L) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("mini_player_bar")
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .pointerInput(track.id) {
                var totalDragX = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDragX = 0f },
                    onHorizontalDrag = { _, dragAmount -> totalDragX += dragAmount },
                    onDragEnd = {
                        if (totalDragX < -64f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSkipNext()
                        } else if (totalDragX > 64f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSkipPrevious()
                        }
                    }
                )
            }
            .clickable(onClick = onExpand),
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        color = dynamicPalette.miniPlayerContainer.copy(alpha = 1f),
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 11.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlbumArtwork(
                    localPath = track.coverArtPath,
                    size = 44.dp,
                    cornerRadius = 12.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = dynamicPalette.miniPlayerOnContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = dynamicPalette.miniPlayerMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleFavorite(track)
                    },
                    modifier = Modifier.testTag("mini_player_favorite")
                ) {
                    Icon(
                        imageVector = if (track.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(R.string.cd_favorite),
                        tint = dynamicPalette.miniPlayerOnContainer,
                        modifier = Modifier.size(21.dp)
                    )
                }

                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTogglePlayPause()
                    },
                    shape = RoundedCornerShape(13.dp),
                    color = dynamicPalette.miniPlayerOnContainer,
                    modifier = Modifier
                        .size(42.dp)
                        .testTag("mini_player_play_pause")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (playbackState.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.2.dp,
                                color = dynamicPalette.miniPlayerContainer
                            )
                        } else {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = stringResource(
                                    if (playbackState.isPlaying) R.string.cd_pause else R.string.cd_play
                                ),
                                tint = dynamicPalette.miniPlayerContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSkipNext()
                    },
                    modifier = Modifier.testTag("mini_player_next")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = stringResource(R.string.cd_next),
                        tint = dynamicPalette.miniPlayerOnContainer,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = dynamicPalette.miniPlayerOnContainer.copy(alpha = 0.88f),
                trackColor = dynamicPalette.miniPlayerOnContainer.copy(alpha = 0.16f)
            )
        }
    }
}

/**
 * Interactive symmetric audio waveform scrubber matching the reference Now Playing screen.
 * Supports tap-to-seek and smooth horizontal drag scrubbing.
 */
@Composable
fun AudioWaveformSeekBar(
    seedKey: Long,
    progress: Float,
    onProgressChange: (Float) -> Unit,
    onProgressChangeFinished: (Float) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    inactiveColor: Color = MaterialTheme.colorScheme.outlineVariant
) {
    val barCount = 52
    val amplitudes = remember(seedKey) {
        List(barCount) { idx ->
            val t = idx.toFloat() / (barCount - 1).toFloat()
            // Organic envelope: gentle edges, expressive center peaks
            val envelope = sin(t * Math.PI).toFloat().coerceIn(0.18f, 1f)
            val hash = abs(sin((idx + 1) * 12.9898 + (seedKey % 97) * 78.233) * 43758.5453)
            val noise = (hash - hash.toLong()).toFloat()
            val spike = if (idx % 7 == 3 || idx % 11 == 5) 0.92f else 0.35f + noise * 0.65f
            (0.12f + envelope * spike * 0.88f).coerceIn(0.12f, 1f)
        }
    }

    val haptic = LocalHapticFeedback.current
    var latestDragProgress by remember { mutableFloatStateOf(progress) }
    var lastHapticStep by remember { mutableIntStateOf(-1) }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val fraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onProgressChange(fraction)
                    onProgressChangeFinished(fraction)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val fraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestDragProgress = fraction
                        lastHapticStep = (fraction * 18f).roundToInt()
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onProgressChange(fraction)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val fraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestDragProgress = fraction
                        val step = (fraction * 18f).roundToInt()
                        if (step != lastHapticStep) {
                            lastHapticStep = step
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        onProgressChange(fraction)
                    },
                    onDragEnd = {
                        lastHapticStep = -1
                        onProgressChangeFinished(latestDragProgress)
                    },
                    onDragCancel = {
                        lastHapticStep = -1
                        onProgressChangeFinished(latestDragProgress)
                    }
                )
            }
            .testTag("now_playing_seekbar")
    ) {
        val totalWidth = size.width
        val centerY = size.height / 2f
        val maxBarHeight = size.height * 0.88f
        val slotWidth = totalWidth / barCount
        val barWidth = (slotWidth * 0.44f).coerceIn(2f, 5.5f)
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)

        amplitudes.forEachIndexed { index, amp ->
            val barCenterX = index * slotWidth + slotWidth / 2f
            val barFraction = index.toFloat() / (barCount - 1).toFloat()
            val barHeight = (maxBarHeight * amp).coerceAtLeast(6f)
            val topY = centerY - barHeight / 2f

            drawRoundRect(
                color = if (barFraction <= progress) activeColor else inactiveColor,
                topLeft = Offset(barCenterX - barWidth / 2f, topY),
                size = Size(barWidth, barHeight),
                cornerRadius = radius
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullScreenNowPlayingSheet(
    playbackState: PlaybackUiState,
    isFetchingLyrics: Boolean,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onChangeSpeed: (Float) -> Unit,
    onSetSleepTimer: (Int?) -> Unit,
    onMatchSpotifyCover: (TrackEntity) -> Unit,
    onOpenArtist: (String) -> Unit,
    onEnsureEmbeddedLyrics: (TrackEntity) -> Unit,
    onAutoFetchLyrics: (TrackEntity) -> Unit,
    onOpenLyricsBrowser: (TrackEntity) -> Unit,
    onSaveManualLyrics: (TrackEntity, String?) -> Unit,
    onJumpToQueueIndex: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit
) {
    val track = playbackState.currentTrack ?: return
    val isOnlineStream = track.sourceType == TrackSourceType.ONLINE_STREAM
    val dynamicPalette = rememberArtworkDynamicPalette(track.coverArtPath)

    var showLyricsView by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showMoreOptionsSheet by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var showEditLyricsDialog by remember { mutableStateOf(false) }

    BackHandler {
        if (showLyricsView) {
            showLyricsView = false
        } else {
            onDismiss()
        }
    }

    val parsedLyrics = remember(track.id, track.lyrics) {
        LyricsParser.parse(track.lyrics)
    }

    LaunchedEffect(track.id) {
        if (!parsedLyrics.isSynced) {
            onEnsureEmbeddedLyrics(track)
        }
    }

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosition by remember { mutableFloatStateOf(0f) }

    val durationMs = playbackState.durationMs.coerceAtLeast(1L)
    val displayedPositionMs = if (isScrubbing) {
        (scrubPosition * durationMs).toLong()
    } else {
        playbackState.positionMs.coerceIn(0L, durationMs)
    }
    val sliderValue = if (isScrubbing) {
        scrubPosition
    } else {
        (playbackState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    val lyricsColorScheme = MaterialTheme.colorScheme.copy(
        primary = dynamicPalette.accent,
        onPrimary = dynamicPalette.onAccent,
        surface = dynamicPalette.lyricsBadgeBackground,
        surfaceContainer = dynamicPalette.lyricsCardBackground,
        onSurface = dynamicPalette.onBackground,
        onSurfaceVariant = dynamicPalette.onBackgroundMuted
    )

    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var dismissDragOffsetY by remember { mutableFloatStateOf(0f) }
    var isDraggingDismiss by remember { mutableStateOf(false) }
    val dismissThresholdPx = with(density) { 140.dp.toPx() }
    val animatedDismissOffsetY by animateFloatAsState(
        targetValue = if (isDraggingDismiss) dismissDragOffsetY else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "now_playing_dismiss_offset"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Color.Black.copy(
                    alpha = (1f - (animatedDismissOffsetY / (dismissThresholdPx * 3.5f)).coerceIn(0f, 0.45f))
                )
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = animatedDismissOffsetY
                }
                .background(Color(0xFF0C0C10))
                .pointerInput(showLyricsView) {
                    if (!showLyricsView) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                isDraggingDismiss = true
                                dismissDragOffsetY = 0f
                            },
                            onVerticalDrag = { _, dragAmount ->
                                dismissDragOffsetY = (dismissDragOffsetY + dragAmount).coerceAtLeast(0f)
                            },
                            onDragEnd = {
                                val shouldDismiss = dismissDragOffsetY >= dismissThresholdPx
                                isDraggingDismiss = false
                                dismissDragOffsetY = 0f
                                if (shouldDismiss) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDismiss()
                                }
                            },
                            onDragCancel = {
                                isDraggingDismiss = false
                                dismissDragOffsetY = 0f
                            }
                        )
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .drawBehind {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to dynamicPalette.backgroundTop.copy(alpha = 1f),
                                0.55f to dynamicPalette.backgroundTop.copy(alpha = 1f),
                                1.0f to dynamicPalette.backgroundBottom.copy(alpha = 1f)
                            )
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                dynamicPalette.glowAccent.copy(alpha = 0.28f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.5f, size.height * 0.30f),
                            radius = size.maxDimension * 0.62f
                        )
                    )
                }
                .statusBarsPadding()
                .navigationBarsPadding()
                .testTag("now_playing_screen"),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Minimal Top Header: Collapse • Subtle Mode Label • Queue
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("now_playing_collapse")
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.cd_close),
                        tint = dynamicPalette.onBackground,
                        modifier = Modifier.size(28.dp)
                    )
                }

                if (showLyricsView) {
                    Text(
                        text = stringResource(R.string.lyrics_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = dynamicPalette.onBackgroundMuted
                    )
                } else {
                    Spacer(Modifier.width(1.dp))
                }

                IconButton(
                    onClick = { showQueueSheet = true },
                    modifier = Modifier.testTag("now_playing_queue")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = stringResource(R.string.up_next_queue),
                        tint = dynamicPalette.onBackground,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(Modifier.weight(0.35f))

            // Smooth crossfade between Airy Hero Artwork and Synchronized Lyrics Viewport
            AnimatedContent(
                targetState = showLyricsView,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "artwork_lyrics_switcher",
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(4.2f)
            ) { lyricsVisible ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    if (lyricsVisible) {
                        MaterialTheme(colorScheme = lyricsColorScheme) {
                            SyncedLyricsView(
                                track = track,
                                positionMs = displayedPositionMs,
                                isFetchingLyrics = isFetchingLyrics,
                                onSeekTo = onSeekTo,
                                onAutoFetchLyrics = { onAutoFetchLyrics(track) },
                                onOpenGoogleBrowser = { onOpenLyricsBrowser(track) },
                                onOpenEditLyrics = { showEditLyricsDialog = true },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        val artworkScale by animateFloatAsState(
                            targetValue = if (playbackState.isPlaying) 1f else 0.92f,
                            animationSpec = spring(
                                dampingRatio = 0.74f,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            label = "hero_artwork_scale"
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.84f)
                                .aspectRatio(1f)
                                .graphicsLayer {
                                    scaleX = artworkScale
                                    scaleY = artworkScale
                                }
                                .shadow(
                                    elevation = if (playbackState.isPlaying) 28.dp else 12.dp,
                                    shape = RoundedCornerShape(24.dp),
                                    ambientColor = dynamicPalette.backgroundBottom.copy(alpha = 0.45f),
                                    spotColor = dynamicPalette.glowAccent.copy(alpha = 0.40f)
                                )
                                .clip(RoundedCornerShape(24.dp))
                                .pointerInput(track.id) {
                                    var totalDragX = 0f
                                    detectHorizontalDragGestures(
                                        onDragStart = { totalDragX = 0f },
                                        onHorizontalDrag = { _, dragAmount -> totalDragX += dragAmount },
                                        onDragEnd = {
                                            if (totalDragX < -72f) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSkipNext()
                                            } else if (totalDragX > 72f) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSkipPrevious()
                                            }
                                        }
                                    )
                                }
                                .clickable { showLyricsView = true }
                        ) {
                            AlbumArtwork(
                                localPath = track.coverArtPath,
                                size = 340.dp,
                                cornerRadius = 24.dp,
                                modifier = Modifier.fillMaxSize(),
                                tier = ArtworkTier.HERO
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.weight(0.35f))

            // Centered Title & Artist flanked by Heart (left) and More (right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggleFavorite(track)
                    },
                    modifier = Modifier.testTag("now_playing_favorite")
                ) {
                    Icon(
                        imageVector = if (track.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(R.string.cd_favorite),
                        tint = if (track.isFavorite) dynamicPalette.accent else dynamicPalette.onBackgroundMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineMedium,
                        color = dynamicPalette.onBackground,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodyLarge,
                        color = dynamicPalette.onBackgroundMuted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(
                            enabled = track.artist.isNotBlank() &&
                                !track.artist.equals("Unknown Artist", ignoreCase = true)
                        ) {
                            onOpenArtist(track.artist)
                        }
                    )
                }

                IconButton(
                    onClick = { showMoreOptionsSheet = true },
                    modifier = Modifier.testTag("now_playing_more_options")
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreHoriz,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = dynamicPalette.onBackgroundMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(Modifier.height(26.dp))

            // Interactive Waveform Scrubber
            AudioWaveformSeekBar(
                seedKey = track.id,
                progress = sliderValue,
                activeColor = dynamicPalette.accent,
                inactiveColor = dynamicPalette.waveformInactive,
                onProgressChange = {
                    isScrubbing = true
                    scrubPosition = it
                },
                onProgressChangeFinished = { finalFraction ->
                    onSeekTo((finalFraction * durationMs).toLong())
                    isScrubbing = false
                }
            )

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatDuration(displayedPositionMs),
                    style = MonoNumericStyle,
                    color = dynamicPalette.onBackgroundMuted
                )

                val activeStatusMeta = buildString {
                    if (abs(playbackState.playbackSpeed - 1.0f) > 0.01f) {
                        append("${playbackState.playbackSpeed}×")
                    }
                    if (playbackState.sleepTimerRemainingMs != null) {
                        if (isNotEmpty()) append(" • ")
                        val mins = ((playbackState.sleepTimerRemainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                        append("${mins}m")
                    }
                }
                if (activeStatusMeta.isNotEmpty()) {
                    Text(
                        text = activeStatusMeta,
                        style = MonoNumericStyle,
                        color = dynamicPalette.onBackgroundMuted.copy(alpha = 0.72f)
                    )
                }

                Text(
                    text = formatDuration(playbackState.durationMs),
                    style = MonoNumericStyle,
                    color = dynamicPalette.onBackgroundMuted.copy(alpha = 0.85f)
                )
            }

            Spacer(Modifier.height(26.dp))

            // Primary Transport Row (Shuffle • Previous • Play Circle • Next • Repeat)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleShuffle()
                        },
                        modifier = Modifier.testTag("now_playing_shuffle")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shuffle,
                            contentDescription = stringResource(R.string.cd_shuffle),
                            tint = if (playbackState.shuffleEnabled) {
                                dynamicPalette.accent
                            } else {
                                dynamicPalette.onBackgroundMuted
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(
                                if (playbackState.shuffleEnabled) dynamicPalette.accent
                                else Color.Transparent
                            )
                    )
                }

                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSkipPrevious()
                    },
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("now_playing_previous")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipPrevious,
                        contentDescription = stringResource(R.string.cd_previous),
                        tint = dynamicPalette.onBackground,
                        modifier = Modifier.size(32.dp)
                    )
                }

                // Dynamic Accent Play/Pause Circle
                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onTogglePlayPause()
                    },
                    shape = CircleShape,
                    color = dynamicPalette.accent,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .size(68.dp)
                        .testTag("now_playing_play_pause")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (playbackState.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.8.dp,
                                color = dynamicPalette.onAccent
                            )
                        } else {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = stringResource(
                                    if (playbackState.isPlaying) R.string.cd_pause else R.string.cd_play
                                ),
                                tint = dynamicPalette.onAccent,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }

                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSkipNext()
                    },
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("now_playing_next")
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = stringResource(R.string.cd_next),
                        tint = dynamicPalette.onBackground,
                        modifier = Modifier.size(32.dp)
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCycleRepeat()
                        },
                        modifier = Modifier.testTag("now_playing_repeat")
                    ) {
                        val repeatIcon = if (playbackState.repeatMode == RepeatModeState.ONE) {
                            Icons.Filled.RepeatOne
                        } else {
                            Icons.Filled.Repeat
                        }
                        Icon(
                            imageVector = repeatIcon,
                            contentDescription = stringResource(R.string.cd_repeat),
                            tint = if (playbackState.repeatMode != RepeatModeState.OFF) {
                                dynamicPalette.accent
                            } else {
                                dynamicPalette.onBackgroundMuted
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(
                                if (playbackState.repeatMode != RepeatModeState.OFF) {
                                    dynamicPalette.accent
                                } else {
                                    Color.Transparent
                                }
                            )
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            // Subtle, immediately discoverable Lyrics pill with live synced 1-line preview
            val activePreviewLine = if (parsedLyrics.isSynced) {
                val idx = LyricsParser.findActiveLineIndex(parsedLyrics.lines, displayedPositionMs)
                parsedLyrics.lines.getOrNull(idx)?.text
                    ?: parsedLyrics.lines.firstOrNull()?.text
            } else {
                parsedLyrics.lines.firstOrNull { it.text.isNotBlank() }?.text
            }

            Surface(
                onClick = { showLyricsView = !showLyricsView },
                shape = RoundedCornerShape(14.dp),
                color = if (showLyricsView) {
                    dynamicPalette.accent
                } else {
                    dynamicPalette.surfaceCard
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("now_playing_lyrics_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lyrics,
                        contentDescription = null,
                        tint = if (showLyricsView) {
                            dynamicPalette.onAccent
                        } else {
                            dynamicPalette.accent
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = when {
                            showLyricsView -> "Show Album Cover"
                            !activePreviewLine.isNullOrBlank() -> activePreviewLine
                            track.album.isNotBlank() -> "Lyrics  •  ${track.album}"
                            else -> "Tap to view lyrics"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (showLyricsView) {
                            dynamicPalette.onAccent
                        } else {
                            dynamicPalette.onBackground
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.weight(0.25f))
        }
        }
    }

    // Minimal Options Sheet (Speed, Sleep Timer, Cover Match) — keeps main canvas serene
    if (showMoreOptionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMoreOptionsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track.album.ifBlank { track.artist },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(6.dp))

                MinimalOptionRow(
                    icon = Icons.Filled.Speed,
                    title = "Playback Speed",
                    trailing = "${playbackState.playbackSpeed}x",
                    onClick = {
                        showMoreOptionsSheet = false
                        showSpeedDialog = true
                    },
                    modifier = Modifier.testTag("now_playing_speed")
                )
                val timerRemaining = playbackState.sleepTimerRemainingMs
                MinimalOptionRow(
                    icon = Icons.Filled.Timer,
                    title = "Sleep Timer",
                    trailing = if (timerRemaining != null) formatDuration(timerRemaining) else "Off",
                    onClick = {
                        showMoreOptionsSheet = false
                        showTimerDialog = true
                    },
                    modifier = Modifier.testTag("now_playing_timer")
                )
                MinimalOptionRow(
                    icon = Icons.Filled.Public,
                    title = "Find Lyrics",
                    trailing = "",
                    onClick = {
                        showMoreOptionsSheet = false
                        onOpenLyricsBrowser(track)
                    },
                    modifier = Modifier.testTag("now_playing_search_lyrics")
                )
                if (!isOnlineStream) {
                    MinimalOptionRow(
                        icon = Icons.Filled.Album,
                        title = "Fix Cover Art",
                        trailing = "",
                        onClick = {
                            showMoreOptionsSheet = false
                            onMatchSpotifyCover(track)
                        },
                        modifier = Modifier.testTag("now_playing_match_spotify")
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showEditLyricsDialog) {
        EditLyricsDialog(
            trackTitle = track.title,
            initialLyrics = track.lyrics.orEmpty(),
            onDismiss = { showEditLyricsDialog = false },
            onSave = { updatedLyrics ->
                showEditLyricsDialog = false
                onSaveManualLyrics(track, updatedLyrics)
            },
            onClear = {
                showEditLyricsDialog = false
                onSaveManualLyrics(track, null)
            }
        )
    }

    if (showQueueSheet) {
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.up_next_queue),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = buildString {
                            if (playbackState.shuffleEnabled) append("Shuffle • ")
                            append(
                                when (playbackState.repeatMode) {
                                    RepeatModeState.OFF -> "Repeat Off"
                                    RepeatModeState.ALL -> "Repeat All"
                                    RepeatModeState.ONE -> "Repeat One"
                                }
                            )
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(playbackState.queue) { index, item ->
                        val isActive = index == playbackState.currentIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (isActive) MaterialTheme.colorScheme.surfaceContainer
                                    else Color.Transparent
                                )
                                .clickable { onJumpToQueueIndex(index) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                AlbumArtwork(
                                    localPath = item.coverArtPath,
                                    size = 44.dp,
                                    cornerRadius = 11.dp
                                )
                                if (isActive) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(Color.Black.copy(alpha = 0.52f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AnimatedEqualizerBars(
                                            isPlaying = playbackState.isPlaying,
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!isActive) {
                                IconButton(onClick = { onRemoveFromQueue(index) }) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Remove from queue",
                                        tint = SlateMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSpeedDialog) {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Playback Speed") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    speeds.forEach { speed ->
                        val selected = playbackState.playbackSpeed == speed
                        Surface(
                            onClick = {
                                onChangeSpeed(speed)
                                showSpeedDialog = false
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${speed}x" + if (speed == 1.0f) " (Normal)" else "",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSpeedDialog = false }) { Text("Close") }
            }
        )
    }

    if (showTimerDialog) {
        val options = listOf<Pair<String, Int?>>(
            "Off" to null,
            "15 minutes" to 15,
            "30 minutes" to 30,
            "45 minutes" to 45,
            "60 minutes" to 60
        )
        AlertDialog(
            onDismissRequest = { showTimerDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Sleep Timer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEach { (label, mins) ->
                        Surface(
                            onClick = {
                                onSetSleepTimer(mins)
                                showTimerDialog = false
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTimerDialog = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun MinimalOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    trailing: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (trailing.isNotBlank()) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
