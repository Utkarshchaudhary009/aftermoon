package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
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
import com.example.ui.viewmodel.ArtistSpotlightState
import com.example.util.ArtistCreditParser
import kotlinx.coroutines.launch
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
    SharedMiniPlayer(
        playbackState = playbackState,
        onExpand = onExpand,
        onTogglePlayPause = onTogglePlayPause,
        onSkipNext = onSkipNext,
        onSkipPrevious = onSkipPrevious,
        onToggleFavorite = onToggleFavorite,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        applyNavigationBarsPadding = true,
        showBorder = false,
        modifier = modifier
    )
}

/**
 * Interactive symmetric audio waveform scrubber matching the reference Now Playing screen.
 * Features smooth track-to-track bar morphing, a gentle living pulse near the playhead while
 * playing, active bar magnification while scrubbing, and haptic scrub detents.
 */
@Composable
fun AudioWaveformSeekBar(
    seedKey: Long,
    progress: Float,
    onProgressChange: (Float) -> Unit,
    onProgressChangeFinished: (Float) -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = false,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    inactiveColor: Color = MaterialTheme.colorScheme.outlineVariant
) {
    val barCount = 52
    val targetAmplitudes = remember(seedKey) {
        List(barCount) { idx ->
            val t = idx.toFloat() / (barCount - 1).toFloat()
            val envelope = sin(t * Math.PI).toFloat().coerceIn(0.18f, 1f)
            val hash = abs(sin((idx + 1) * 12.9898 + (seedKey % 97) * 78.233) * 43758.5453)
            val noise = (hash - hash.toLong()).toFloat()
            val spike = if (idx % 7 == 3 || idx % 11 == 5) 0.92f else 0.35f + noise * 0.65f
            (0.12f + envelope * spike * 0.88f).coerceIn(0.12f, 1f)
        }
    }

    // Smooth bar-height morph when switching songs
    var previousAmplitudes by remember { mutableStateOf(targetAmplitudes) }
    val morphProgress = remember { Animatable(1f) }
    LaunchedEffect(seedKey) {
        morphProgress.snapTo(0f)
        morphProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
        )
        previousAmplitudes = targetAmplitudes
    }

    val haptic = LocalHapticFeedback.current
    var latestDragProgress by remember { mutableFloatStateOf(progress) }
    var isDraggingBar by remember { mutableStateOf(false) }
    var lastHapticStep by remember { mutableIntStateOf(-1) }

    val smoothProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = if (isDraggingBar) tween(1) else tween(200, easing = LinearEasing),
        label = "waveform_progress"
    )
    val scrubLift by animateFloatAsState(
        targetValue = if (isDraggingBar) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "waveform_scrub_lift"
    )

    // Subtle living pulse near playhead ONLY while playing (zero CPU cost when paused)
    val livePhase = if (isPlaying && !isDraggingBar) {
        val transition = rememberInfiniteTransition(label = "waveform_live_pulse")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "waveform_phase"
        ).value
    } else {
        0f
    }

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
                        isDraggingBar = true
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
                        isDraggingBar = false
                        lastHapticStep = -1
                        onProgressChangeFinished(latestDragProgress)
                    },
                    onDragCancel = {
                        isDraggingBar = false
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
        val baseBarWidth = (slotWidth * 0.44f).coerceIn(2f, 5.5f)
        val morph = morphProgress.value
        val activeIndexFloat = smoothProgress * (barCount - 1)

        for (index in 0 until barCount) {
            val prevAmp = previousAmplitudes.getOrElse(index) { targetAmplitudes[index] }
            val nextAmp = targetAmplitudes[index]
            var amp = prevAmp + (nextAmp - prevAmp) * morph

            val distFromHead = abs(index - activeIndexFloat)
            // Organic breathing wave right near the playhead while audio is playing
            if (isPlaying && !isDraggingBar && distFromHead < 4.5f) {
                val falloff = 1f - (distFromHead / 4.5f)
                val wave = sin(livePhase + index * 0.85f).toFloat()
                amp = (amp * (1f + 0.14f * falloff * wave)).coerceIn(0.12f, 1.05f)
            }
            // Magnify bars right beneath the user's thumb while scrubbing
            val scrubProximity = (1f - (distFromHead / 4.2f)).coerceIn(0f, 1f) * scrubLift
            amp = (amp * (1f + 0.24f * scrubProximity)).coerceIn(0.12f, 1.12f)

            val barWidth = baseBarWidth * (1f + 0.28f * scrubProximity)
            val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
            val barCenterX = index * slotWidth + slotWidth / 2f
            val barFraction = index.toFloat() / (barCount - 1).toFloat()
            val barHeight = (maxBarHeight * amp).coerceAtLeast(6f).coerceAtMost(size.height)
            val topY = centerY - barHeight / 2f

            drawRoundRect(
                color = if (barFraction <= smoothProgress) activeColor else inactiveColor,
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
    onAdjustSleepTimer: (Int) -> Unit = {},
    onSetSleepTimerEndOfTrack: (Boolean) -> Unit = {},
    onMatchSpotifyCover: (TrackEntity) -> Unit,
    onOpenArtist: (String) -> Unit,
    onRequestOpenArtist: (String, String?) -> Unit = { artist, _ -> onOpenArtist(artist) },
    artistAvatarUrls: Map<String, String> = emptyMap(),
    settledArtistAvatars: Set<String> = emptySet(),
    artistSpotlights: Map<String, ArtistSpotlightState> = emptyMap(),
    onResolveArtistAvatar: (String) -> Unit = {},
    onEnsureArtistSpotlight: (String) -> Unit = {},
    onEnsureEmbeddedLyrics: (TrackEntity) -> Unit,
    onAutoFetchLyrics: (TrackEntity) -> Unit,
    onOpenLyricsBrowser: (TrackEntity) -> Unit,
    onSaveManualLyrics: (TrackEntity, String?) -> Unit,
    onJumpToQueueIndex: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    audioOutputState: com.example.playback.AudioOutputUiState = com.example.playback.AudioOutputUiState(),
    rememberBluetoothVolume: Boolean = false,
    pauseOnDisconnect: Boolean = true,
    onSetVolumePercent: (Int) -> Unit = {},
    onToggleMute: () -> Unit = {},
    onRememberBluetoothVolumeChange: (Boolean) -> Unit = {},
    onPauseOnDisconnectChange: (Boolean) -> Unit = {},
    onBluetoothPermissionResult: () -> Unit = {},
    isJamActive: Boolean = false,
    jamListenerCount: Int = 0,
    onOpenJam: () -> Unit = {}
) {
    val track = playbackState.currentTrack ?: return
    val isOnlineStream = track.sourceType == TrackSourceType.ONLINE_STREAM
    val dynamicPalette = rememberArtworkDynamicPalette(track.coverArtPath)
    val parsedArtists = remember(track.id, track.artist, track.title) {
        ArtistCreditParser.parseArtists(track.artist, track.title)
    }

    var showLyricsView by rememberSaveable { mutableStateOf(false) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var showMoreOptionsSheet by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var showAudioOutputSheet by remember { mutableStateOf(false) }
    var showEditLyricsDialog by remember { mutableStateOf(false) }

    val portraitScrollState = rememberScrollState()
    val landscapeRightScrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()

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
        portraitScrollState.scrollTo(0)
        landscapeRightScrollState.scrollTo(0)
        if (!parsedLyrics.isSynced) {
            onEnsureEmbeddedLyrics(track)
        }
    }

    LaunchedEffect(track.id, parsedArtists) {
        parsedArtists.forEach { artistName ->
            onResolveArtistAvatar(artistName)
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

    // Scroll-aware pull-down dismiss: allows free vertical scrolling into Spotify-style
    // song & artist cards, and smoothly drags to dismiss once pulled down at scroll top.
    val dismissNestedScrollConnection = remember(showLyricsView, dismissThresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (showLyricsView || source != NestedScrollSource.UserInput) return Offset.Zero
                if (dismissDragOffsetY > 0f && available.y < 0f) {
                    val consumedY = available.y.coerceAtLeast(-dismissDragOffsetY)
                    dismissDragOffsetY = (dismissDragOffsetY + consumedY).coerceAtLeast(0f)
                    if (dismissDragOffsetY <= 0f) isDraggingDismiss = false
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (showLyricsView || source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y > 0f) {
                    isDraggingDismiss = true
                    dismissDragOffsetY = (dismissDragOffsetY + available.y).coerceAtLeast(0f)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dismissDragOffsetY > 0f) {
                    val shouldDismiss = dismissDragOffsetY >= dismissThresholdPx || available.y > 1400f
                    isDraggingDismiss = false
                    dismissDragOffsetY = 0f
                    if (shouldDismiss) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDismiss()
                    }
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    var lastSkipDirection by remember { mutableIntStateOf(1) }
    val heroDragOffsetX = remember { Animatable(0f) }
    val heroDragMaxPx = remember(density) { with(density) { 128.dp.toPx() } }
    val heroSkipThresholdPx = remember(density) { with(density) { 70.dp.toPx() } }

    // Ambient breathing glow (only animates while playing for zero idle battery drain)
    val glowDriftPhase = if (playbackState.isPlaying) {
        val glowTransition = rememberInfiniteTransition(label = "np_ambient_glow")
        glowTransition.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 7600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "np_glow_phase"
        ).value
    } else {
        0f
    }

    val dismissProgress = (animatedDismissOffsetY / (dismissThresholdPx * 2.2f)).coerceIn(0f, 1f)
    val dismissCornerRadius = (28f * dismissProgress).dp
    val dismissScale = 1f - (0.055f * dismissProgress)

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
                    scaleX = dismissScale
                    scaleY = dismissScale
                    if (dismissProgress > 0.002f) {
                        shape = RoundedCornerShape(dismissCornerRadius)
                        clip = true
                    }
                }
                .background(Color(0xFF0C0C10))
                .nestedScroll(dismissNestedScrollConnection)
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
                    val driftX = sin(glowDriftPhase) * 0.06f
                    val driftY = kotlin.math.cos(glowDriftPhase) * 0.035f
                    val glowAlpha = if (playbackState.isPlaying) {
                        0.25f + 0.07f * ((sin(glowDriftPhase) + 1f) * 0.5f)
                    } else {
                        0.24f
                    }
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                dynamicPalette.glowAccent.copy(alpha = glowAlpha),
                                Color.Transparent
                            ),
                            center = Offset(size.width * (0.5f + driftX), size.height * (0.30f + driftY)),
                            radius = size.maxDimension * 0.64f
                        )
                    )
                }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .statusBarsPadding()
                .navigationBarsPadding()
                .testTag("now_playing_screen"),
            contentAlignment = Alignment.TopCenter
        ) {
            val activePreviewLine = if (parsedLyrics.isSynced) {
                val idx = LyricsParser.findActiveLineIndex(parsedLyrics.lines, displayedPositionMs)
                parsedLyrics.lines.getOrNull(idx)?.text
                    ?: parsedLyrics.lines.firstOrNull()?.text
            } else {
                parsedLyrics.lines.firstOrNull { it.text.isNotBlank() }?.text
            }
            val isCustomSpeed = abs(playbackState.playbackSpeed - 1.0f) > 0.01f
            val isSleepTimerActive = playbackState.sleepTimerRemainingMs != null || playbackState.sleepTimerEndOfTrack
            val artworkScale by animateFloatAsState(
                targetValue = if (playbackState.isPlaying) 1f else 0.93f,
                animationSpec = spring(
                    dampingRatio = 0.74f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "hero_artwork_scale"
            )

            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter
            ) {
                val sheetMaxWidth = maxWidth
                val isLandscape = sheetMaxWidth > maxHeight && (sheetMaxWidth >= 540.dp || maxHeight < 520.dp)

                if (isLandscape) {
                    // Two-pane Landscape Now Playing: Artwork (or compact art+controls) left, Controls (or Live Lyrics) right
                    val availableBodyHeight = (maxHeight - 54.dp).coerceAtLeast(180.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 980.dp)
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                    ) {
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
                                    modifier = Modifier.size(26.dp)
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
                                AudioOutputPill(
                                    device = audioOutputState.activeDevice,
                                    onClick = { showAudioOutputSheet = true },
                                    containerColor = dynamicPalette.surfaceCard,
                                    contentColor = dynamicPalette.onBackground,
                                    accentColor = dynamicPalette.accent,
                                    modifier = Modifier.testTag("now_playing_audio_output_pill")
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { showQueueSheet = true },
                                    modifier = Modifier.testTag("now_playing_queue")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                        contentDescription = stringResource(R.string.up_next_queue),
                                        tint = dynamicPalette.onBackground,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (showLyricsView) {
                                // Left pane: compact cover + track info + transport controls while lyrics scroll on right
                                val compactArtSize = (availableBodyHeight * 0.34f).coerceIn(72.dp, 128.dp)
                                Column(
                                    modifier = Modifier
                                        .weight(0.42f)
                                        .fillMaxHeight(),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(compactArtSize)
                                                .clip(RoundedCornerShape(16.dp))
                                                .clickable { showLyricsView = false }
                                        ) {
                                            AlbumArtwork(
                                                localPath = track.coverArtPath,
                                                size = compactArtSize,
                                                cornerRadius = 16.dp,
                                                modifier = Modifier.fillMaxSize(),
                                                tier = ArtworkTier.THUMBNAIL,
                                                fallbackSeed = track.title
                                            )
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = track.title,
                                                style = MaterialTheme.typography.titleLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = dynamicPalette.onBackground,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = track.artist,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = dynamicPalette.onBackgroundMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.clickable(
                                                    enabled = parsedArtists.isNotEmpty()
                                                ) { onRequestOpenArtist(track.artist, track.title) }
                                            )
                                        }
                                    }

                                    Spacer(Modifier.height(12.dp))

                                    AudioWaveformSeekBar(
                                        seedKey = track.id,
                                        progress = sliderValue,
                                        isPlaying = playbackState.isPlaying,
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

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = formatDuration(displayedPositionMs),
                                            style = MonoNumericStyle,
                                            color = dynamicPalette.onBackgroundMuted
                                        )
                                        Text(
                                            text = formatDuration(playbackState.durationMs),
                                            style = MonoNumericStyle,
                                            color = dynamicPalette.onBackgroundMuted.copy(alpha = 0.85f)
                                        )
                                    }

                                    Spacer(Modifier.height(10.dp))

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        SkipNudgeIconButton(
                                            icon = Icons.Filled.SkipPrevious,
                                            contentDescription = stringResource(R.string.cd_previous),
                                            tint = dynamicPalette.onBackground,
                                            nudgeDirection = -1f,
                                            iconSize = 28.dp,
                                            onClick = {
                                                lastSkipDirection = -1
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSkipPrevious()
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("now_playing_previous")
                                        )

                                        val landscapeLyricsPlayInteraction = remember { MutableInteractionSource() }
                                        Surface(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onTogglePlayPause()
                                            },
                                            shape = CircleShape,
                                            color = dynamicPalette.accent,
                                            shadowElevation = 6.dp,
                                            interactionSource = landscapeLyricsPlayInteraction,
                                            modifier = Modifier
                                                .size(56.dp)
                                                .tactilePressScale(landscapeLyricsPlayInteraction, pressedScale = 0.90f)
                                                .testTag("now_playing_play_pause")
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                AnimatedPlayPauseIcon(
                                                    isPlaying = playbackState.isPlaying,
                                                    isBuffering = playbackState.isBuffering,
                                                    tint = dynamicPalette.onAccent,
                                                    iconSize = 28.dp,
                                                    spinnerSize = 24.dp,
                                                    strokeWidth = 2.4.dp
                                                )
                                            }
                                        }

                                        SkipNudgeIconButton(
                                            icon = Icons.Filled.SkipNext,
                                            contentDescription = stringResource(R.string.cd_next),
                                            tint = dynamicPalette.onBackground,
                                            nudgeDirection = 1f,
                                            iconSize = 28.dp,
                                            onClick = {
                                                lastSkipDirection = 1
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSkipNext()
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("now_playing_next")
                                        )
                                    }

                                    Spacer(Modifier.height(10.dp))

                                    Surface(
                                        onClick = { showLyricsView = false },
                                        shape = RoundedCornerShape(14.dp),
                                        color = dynamicPalette.accent,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("now_playing_lyrics_bar")
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Lyrics,
                                                contentDescription = null,
                                                tint = dynamicPalette.onAccent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = "Show Album Cover",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = dynamicPalette.onAccent,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }

                                // Right pane: full-height live synced lyrics
                                Box(
                                    modifier = Modifier
                                        .weight(0.58f)
                                        .fillMaxHeight()
                                ) {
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
                                }
                            } else {
                                // Left pane: height-bounded Hero Artwork with live swipe-to-skip physics
                                val heroArtSize = (availableBodyHeight * 0.88f)
                                    .coerceAtMost((sheetMaxWidth * 0.38f))
                                    .coerceIn(148.dp, 340.dp)
                                Box(
                                    modifier = Modifier
                                        .weight(0.44f)
                                        .fillMaxHeight(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AnimatedContent(
                                        targetState = track,
                                        contentKey = { it.id },
                                        transitionSpec = {
                                            val dir = lastSkipDirection
                                            (slideInHorizontally(
                                                animationSpec = spring(
                                                    dampingRatio = 0.84f,
                                                    stiffness = Spring.StiffnessMediumLow
                                                ),
                                                initialOffsetX = { (it * 0.32f * dir).toInt() }
                                            ) + fadeIn(tween(220)) + scaleIn(initialScale = 0.92f)) togetherWith
                                                (slideOutHorizontally(
                                                    animationSpec = tween(200, easing = FastOutSlowInEasing),
                                                    targetOffsetX = { (-it * 0.28f * dir).toInt() }
                                                ) + fadeOut(tween(170)) + scaleOut(targetScale = 0.92f))
                                        },
                                        label = "landscape_hero_artwork"
                                    ) { activeTrack ->
                                        val dragX = heroDragOffsetX.value
                                        val dragProgress = (abs(dragX) / heroDragMaxPx).coerceIn(0f, 1f)
                                        Box(
                                            modifier = Modifier
                                                .size(heroArtSize)
                                                .graphicsLayer {
                                                    scaleX = artworkScale * (1f - dragProgress * 0.04f)
                                                    scaleY = artworkScale * (1f - dragProgress * 0.04f)
                                                    translationX = dragX
                                                    rotationZ = (dragX / heroDragMaxPx) * 4.5f
                                                    alpha = 1f - dragProgress * 0.16f
                                                }
                                                .shadow(
                                                    elevation = if (playbackState.isPlaying) 24.dp else 10.dp,
                                                    shape = RoundedCornerShape(22.dp),
                                                    ambientColor = dynamicPalette.backgroundBottom.copy(alpha = 0.45f),
                                                    spotColor = dynamicPalette.glowAccent.copy(alpha = 0.40f)
                                                )
                                                .clip(RoundedCornerShape(22.dp))
                                                .pointerInput(activeTrack.id) {
                                                    var crossed = false
                                                    detectHorizontalDragGestures(
                                                        onDragStart = { crossed = false },
                                                        onHorizontalDrag = { _, dragAmount ->
                                                            coroutineScope.launch {
                                                                val cur = heroDragOffsetX.value
                                                                val damp = if (abs(cur) > heroSkipThresholdPx) 0.35f else 0.78f
                                                                val next = (cur + dragAmount * damp).coerceIn(-heroDragMaxPx, heroDragMaxPx)
                                                                heroDragOffsetX.snapTo(next)
                                                                val nowCrossed = abs(next) >= heroSkipThresholdPx
                                                                if (nowCrossed && !crossed) {
                                                                    crossed = true
                                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                } else if (!nowCrossed && crossed) {
                                                                    crossed = false
                                                                }
                                                            }
                                                        },
                                                        onDragEnd = {
                                                            val finalX = heroDragOffsetX.value
                                                            if (finalX <= -heroSkipThresholdPx) {
                                                                lastSkipDirection = 1
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                onSkipNext()
                                                            } else if (finalX >= heroSkipThresholdPx) {
                                                                lastSkipDirection = -1
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                onSkipPrevious()
                                                            }
                                                            coroutineScope.launch {
                                                                heroDragOffsetX.animateTo(
                                                                    0f,
                                                                    spring(
                                                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                                                        stiffness = Spring.StiffnessMedium
                                                                    )
                                                                )
                                                            }
                                                        },
                                                        onDragCancel = {
                                                            coroutineScope.launch {
                                                                heroDragOffsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                                                            }
                                                        }
                                                    )
                                                }
                                                .clickable { showLyricsView = true }
                                        ) {
                                            AlbumArtwork(
                                                localPath = activeTrack.coverArtPath,
                                                size = heroArtSize,
                                                cornerRadius = 22.dp,
                                                modifier = Modifier.fillMaxSize(),
                                                tier = ArtworkTier.HERO,
                                                fallbackSeed = activeTrack.title
                                            )
                                        }
                                    }
                                }

                                // Right pane: Scrollable Controls + Spotify-style Song & Artist Discovery
                                Column(
                                    modifier = Modifier
                                        .weight(0.56f)
                                        .fillMaxHeight()
                                        .verticalScroll(landscapeRightScrollState),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = availableBodyHeight),
                                        verticalArrangement = Arrangement.Center,
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AnimatedContent(
                                            targetState = track,
                                            contentKey = { it.id },
                                            transitionSpec = {
                                                val dir = lastSkipDirection
                                                (slideInHorizontally(
                                                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                                                    initialOffsetX = { (it * 0.16f * dir).toInt() }
                                                ) + fadeIn(tween(180))) togetherWith
                                                    (slideOutHorizontally(
                                                        animationSpec = tween(170, easing = FastOutSlowInEasing),
                                                        targetOffsetX = { (-it * 0.14f * dir).toInt() }
                                                    ) + fadeOut(tween(140)))
                                            },
                                            label = "landscape_track_text",
                                            modifier = Modifier.weight(1f)
                                        ) { activeTrack ->
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Text(
                                                    text = activeTrack.title,
                                                    style = MaterialTheme.typography.headlineSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = dynamicPalette.onBackground,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Spacer(Modifier.height(2.dp))
                                                Text(
                                                    text = activeTrack.artist,
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = dynamicPalette.onBackgroundMuted,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.clickable(
                                                        enabled = parsedArtists.isNotEmpty()
                                                    ) { onRequestOpenArtist(activeTrack.artist, activeTrack.title) }
                                                )
                                            }
                                        }
                                        FavoriteHeartBurstButton(
                                            isFavorite = track.isFavorite,
                                            onToggle = { onToggleFavorite(track) },
                                            activeTint = dynamicPalette.accent,
                                            inactiveTint = dynamicPalette.onBackgroundMuted,
                                            iconSize = 23.dp,
                                            modifier = Modifier.testTag("now_playing_favorite")
                                        )
                                        IconButton(
                                            onClick = { showMoreOptionsSheet = true },
                                            modifier = Modifier.testTag("now_playing_more_options")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.MoreHoriz,
                                                contentDescription = stringResource(R.string.cd_more_options),
                                                tint = dynamicPalette.onBackgroundMuted,
                                                modifier = Modifier.size(23.dp)
                                            )
                                        }
                                    }

                                    Spacer(Modifier.height(14.dp))

                                    AudioWaveformSeekBar(
                                        seedKey = track.id,
                                        progress = sliderValue,
                                        isPlaying = playbackState.isPlaying,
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

                                    Spacer(Modifier.height(4.dp))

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
                                        if (isCustomSpeed || isSleepTimerActive) {
                                            ActivePlaybackStatusPills(
                                                playbackSpeed = playbackState.playbackSpeed,
                                                isCustomSpeed = isCustomSpeed,
                                                sleepTimerRemainingMs = playbackState.sleepTimerRemainingMs,
                                                sleepTimerEndOfTrack = playbackState.sleepTimerEndOfTrack,
                                                contentColor = dynamicPalette.onBackground,
                                                pillContainerColor = dynamicPalette.onBackground.copy(alpha = 0.12f),
                                                onTapSpeed = { showSpeedDialog = true },
                                                onTapTimer = { showTimerDialog = true }
                                            )
                                        }
                                        Text(
                                            text = formatDuration(playbackState.durationMs),
                                            style = MonoNumericStyle,
                                            color = dynamicPalette.onBackgroundMuted.copy(alpha = 0.85f)
                                        )
                                    }

                                    Spacer(Modifier.height(14.dp))

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        NowPlayingToggleModeButton(
                                            icon = Icons.Filled.Shuffle,
                                            contentDescription = stringResource(R.string.cd_shuffle),
                                            isActive = playbackState.shuffleEnabled,
                                            activeTint = dynamicPalette.accent,
                                            inactiveTint = dynamicPalette.onBackgroundMuted,
                                            iconSize = 21.dp,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onToggleShuffle()
                                            },
                                            modifier = Modifier.testTag("now_playing_shuffle")
                                        )

                                        SkipNudgeIconButton(
                                            icon = Icons.Filled.SkipPrevious,
                                            contentDescription = stringResource(R.string.cd_previous),
                                            tint = dynamicPalette.onBackground,
                                            nudgeDirection = -1f,
                                            iconSize = 30.dp,
                                            onClick = {
                                                lastSkipDirection = -1
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSkipPrevious()
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("now_playing_previous")
                                        )

                                        val landscapePlayInteraction = remember { MutableInteractionSource() }
                                        Surface(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onTogglePlayPause()
                                            },
                                            shape = CircleShape,
                                            color = dynamicPalette.accent,
                                            shadowElevation = 8.dp,
                                            interactionSource = landscapePlayInteraction,
                                            modifier = Modifier
                                                .size(60.dp)
                                                .tactilePressScale(landscapePlayInteraction, pressedScale = 0.90f)
                                                .testTag("now_playing_play_pause")
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                AnimatedPlayPauseIcon(
                                                    isPlaying = playbackState.isPlaying,
                                                    isBuffering = playbackState.isBuffering,
                                                    tint = dynamicPalette.onAccent,
                                                    iconSize = 29.dp,
                                                    spinnerSize = 24.dp,
                                                    strokeWidth = 2.6.dp
                                                )
                                            }
                                        }

                                        SkipNudgeIconButton(
                                            icon = Icons.Filled.SkipNext,
                                            contentDescription = stringResource(R.string.cd_next),
                                            tint = dynamicPalette.onBackground,
                                            nudgeDirection = 1f,
                                            iconSize = 30.dp,
                                            onClick = {
                                                lastSkipDirection = 1
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSkipNext()
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("now_playing_next")
                                        )

                                        NowPlayingToggleModeButton(
                                            icon = if (playbackState.repeatMode == RepeatModeState.ONE) {
                                                Icons.Filled.RepeatOne
                                            } else {
                                                Icons.Filled.Repeat
                                            },
                                            contentDescription = stringResource(R.string.cd_repeat),
                                            isActive = playbackState.repeatMode != RepeatModeState.OFF,
                                            activeTint = dynamicPalette.accent,
                                            inactiveTint = dynamicPalette.onBackgroundMuted,
                                            iconSize = 21.dp,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onCycleRepeat()
                                            },
                                            modifier = Modifier.testTag("now_playing_repeat")
                                        )
                                    }

                                    Spacer(Modifier.height(12.dp))

                                    val landscapeLyricsText = when {
                                        !activePreviewLine.isNullOrBlank() -> activePreviewLine
                                        track.album.isNotBlank() -> "Lyrics  •  ${track.album}"
                                        else -> "Tap to view lyrics"
                                    }
                                    Surface(
                                        onClick = { showLyricsView = true },
                                        shape = RoundedCornerShape(14.dp),
                                        color = dynamicPalette.surfaceCard,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("now_playing_lyrics_bar")
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Lyrics,
                                                contentDescription = null,
                                                tint = dynamicPalette.accent,
                                                modifier = Modifier.size(17.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            AnimatedContent(
                                                targetState = landscapeLyricsText,
                                                transitionSpec = {
                                                    (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(180))) togetherWith
                                                        (slideOutVertically(tween(160)) { -it / 2 } + fadeOut(tween(140)))
                                                },
                                                label = "landscape_lyrics_ticker"
                                            ) { labelText ->
                                                Text(
                                                    text = labelText,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = dynamicPalette.onBackground,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    }

                                    NowPlayingDiscoverySection(
                                        track = track,
                                        parsedArtists = parsedArtists,
                                        artistAvatarUrls = artistAvatarUrls,
                                        settledArtistAvatars = settledArtistAvatars,
                                        artistSpotlights = artistSpotlights,
                                        dynamicPalette = dynamicPalette,
                                        activeLyricsPreview = activePreviewLine,
                                        onOpenIndividualArtist = onOpenArtist,
                                        onEnsureArtistSpotlight = onEnsureArtistSpotlight,
                                        onOpenLyrics = {
                                            coroutineScope.launch { landscapeRightScrollState.scrollTo(0) }
                                            showLyricsView = true
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Portrait: Spotify-Style Scrollable Editorial Now Playing
                    val viewportHeight = maxHeight
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (!showLyricsView) Modifier.verticalScroll(portraitScrollState)
                                else Modifier
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(viewportHeight)
                            .widthIn(max = 520.dp)
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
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
                                AudioOutputPill(
                                    device = audioOutputState.activeDevice,
                                    onClick = { showAudioOutputSheet = true },
                                    containerColor = dynamicPalette.surfaceCard,
                                    contentColor = dynamicPalette.onBackground,
                                    accentColor = dynamicPalette.accent,
                                    modifier = Modifier.testTag("now_playing_audio_output_pill")
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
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
                        }

                        Spacer(Modifier.weight(0.35f))

                        AnimatedContent(
                            targetState = showLyricsView,
                            transitionSpec = {
                                (fadeIn(tween(240)) + scaleIn(
                                    initialScale = 0.94f,
                                    animationSpec = spring(
                                        dampingRatio = 0.84f,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )) togetherWith (fadeOut(tween(160)) + scaleOut(targetScale = 0.96f))
                            },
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
                                    AnimatedContent(
                                        targetState = track,
                                        contentKey = { it.id },
                                        transitionSpec = {
                                            val dir = lastSkipDirection
                                            (slideInHorizontally(
                                                animationSpec = spring(
                                                    dampingRatio = 0.84f,
                                                    stiffness = Spring.StiffnessMediumLow
                                                ),
                                                initialOffsetX = { (it * 0.34f * dir).toInt() }
                                            ) + fadeIn(tween(220)) + scaleIn(initialScale = 0.92f)) togetherWith
                                                (slideOutHorizontally(
                                                    animationSpec = tween(200, easing = FastOutSlowInEasing),
                                                    targetOffsetX = { (-it * 0.28f * dir).toInt() }
                                                ) + fadeOut(tween(170)) + scaleOut(targetScale = 0.92f))
                                        },
                                        label = "portrait_hero_artwork"
                                    ) { activeTrack ->
                                        val dragX = heroDragOffsetX.value
                                        val dragProgress = (abs(dragX) / heroDragMaxPx).coerceIn(0f, 1f)
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(0.84f)
                                                .aspectRatio(1f)
                                                .graphicsLayer {
                                                    scaleX = artworkScale * (1f - dragProgress * 0.04f)
                                                    scaleY = artworkScale * (1f - dragProgress * 0.04f)
                                                    translationX = dragX
                                                    rotationZ = (dragX / heroDragMaxPx) * 4.5f
                                                    alpha = 1f - dragProgress * 0.16f
                                                }
                                                .shadow(
                                                    elevation = if (playbackState.isPlaying) 28.dp else 12.dp,
                                                    shape = RoundedCornerShape(24.dp),
                                                    ambientColor = dynamicPalette.backgroundBottom.copy(alpha = 0.45f),
                                                    spotColor = dynamicPalette.glowAccent.copy(alpha = 0.40f)
                                                )
                                                .clip(RoundedCornerShape(24.dp))
                                                .pointerInput(activeTrack.id) {
                                                    var crossed = false
                                                    detectHorizontalDragGestures(
                                                        onDragStart = { crossed = false },
                                                        onHorizontalDrag = { _, dragAmount ->
                                                            coroutineScope.launch {
                                                                val cur = heroDragOffsetX.value
                                                                val damp = if (abs(cur) > heroSkipThresholdPx) 0.35f else 0.78f
                                                                val next = (cur + dragAmount * damp).coerceIn(-heroDragMaxPx, heroDragMaxPx)
                                                                heroDragOffsetX.snapTo(next)
                                                                val nowCrossed = abs(next) >= heroSkipThresholdPx
                                                                if (nowCrossed && !crossed) {
                                                                    crossed = true
                                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                } else if (!nowCrossed && crossed) {
                                                                    crossed = false
                                                                }
                                                            }
                                                        },
                                                        onDragEnd = {
                                                            val finalX = heroDragOffsetX.value
                                                            if (finalX <= -heroSkipThresholdPx) {
                                                                lastSkipDirection = 1
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                onSkipNext()
                                                            } else if (finalX >= heroSkipThresholdPx) {
                                                                lastSkipDirection = -1
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                onSkipPrevious()
                                                            }
                                                            coroutineScope.launch {
                                                                heroDragOffsetX.animateTo(
                                                                    0f,
                                                                    spring(
                                                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                                                        stiffness = Spring.StiffnessMedium
                                                                    )
                                                                )
                                                            }
                                                        },
                                                        onDragCancel = {
                                                            coroutineScope.launch {
                                                                heroDragOffsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                                                            }
                                                        }
                                                    )
                                                }
                                                .clickable { showLyricsView = true }
                                        ) {
                                            AlbumArtwork(
                                                localPath = activeTrack.coverArtPath,
                                                size = 340.dp,
                                                cornerRadius = 24.dp,
                                                modifier = Modifier.fillMaxSize(),
                                                tier = ArtworkTier.HERO,
                                                fallbackSeed = activeTrack.title
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.weight(0.35f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FavoriteHeartBurstButton(
                                isFavorite = track.isFavorite,
                                onToggle = { onToggleFavorite(track) },
                                activeTint = dynamicPalette.accent,
                                inactiveTint = dynamicPalette.onBackgroundMuted,
                                iconSize = 24.dp,
                                modifier = Modifier.testTag("now_playing_favorite")
                            )

                            AnimatedContent(
                                targetState = track,
                                contentKey = { it.id },
                                transitionSpec = {
                                    val dir = lastSkipDirection
                                    (slideInHorizontally(
                                        animationSpec = tween(220, easing = FastOutSlowInEasing),
                                        initialOffsetX = { (it * 0.18f * dir).toInt() }
                                    ) + fadeIn(tween(180))) togetherWith
                                        (slideOutHorizontally(
                                            animationSpec = tween(170, easing = FastOutSlowInEasing),
                                            targetOffsetX = { (-it * 0.15f * dir).toInt() }
                                        ) + fadeOut(tween(140)))
                                },
                                label = "portrait_track_text",
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp)
                            ) { activeTrack ->
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = activeTrack.title,
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = dynamicPalette.onBackground,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = activeTrack.artist,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = dynamicPalette.onBackgroundMuted,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.clickable(
                                            enabled = parsedArtists.isNotEmpty()
                                        ) {
                                            onRequestOpenArtist(activeTrack.artist, activeTrack.title)
                                        }
                                    )
                                }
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

                        AudioWaveformSeekBar(
                            seedKey = track.id,
                            progress = sliderValue,
                            isPlaying = playbackState.isPlaying,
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
                            if (isCustomSpeed || isSleepTimerActive) {
                                ActivePlaybackStatusPills(
                                    playbackSpeed = playbackState.playbackSpeed,
                                    isCustomSpeed = isCustomSpeed,
                                    sleepTimerRemainingMs = playbackState.sleepTimerRemainingMs,
                                    sleepTimerEndOfTrack = playbackState.sleepTimerEndOfTrack,
                                    contentColor = dynamicPalette.onBackground,
                                    pillContainerColor = dynamicPalette.onBackground.copy(alpha = 0.12f),
                                    onTapSpeed = { showSpeedDialog = true },
                                    onTapTimer = { showTimerDialog = true }
                                )
                            }
                            Text(
                                text = formatDuration(playbackState.durationMs),
                                style = MonoNumericStyle,
                                color = dynamicPalette.onBackgroundMuted.copy(alpha = 0.85f)
                            )
                        }

                        Spacer(Modifier.height(26.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            NowPlayingToggleModeButton(
                                icon = Icons.Filled.Shuffle,
                                contentDescription = stringResource(R.string.cd_shuffle),
                                isActive = playbackState.shuffleEnabled,
                                activeTint = dynamicPalette.accent,
                                inactiveTint = dynamicPalette.onBackgroundMuted,
                                iconSize = 22.dp,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleShuffle()
                                },
                                modifier = Modifier.testTag("now_playing_shuffle")
                            )

                            SkipNudgeIconButton(
                                icon = Icons.Filled.SkipPrevious,
                                contentDescription = stringResource(R.string.cd_previous),
                                tint = dynamicPalette.onBackground,
                                nudgeDirection = -1f,
                                iconSize = 32.dp,
                                onClick = {
                                    lastSkipDirection = -1
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSkipPrevious()
                                },
                                modifier = Modifier
                                    .size(52.dp)
                                    .testTag("now_playing_previous")
                            )

                            val portraitPlayInteraction = remember { MutableInteractionSource() }
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onTogglePlayPause()
                                },
                                shape = CircleShape,
                                color = dynamicPalette.accent,
                                shadowElevation = 8.dp,
                                interactionSource = portraitPlayInteraction,
                                modifier = Modifier
                                    .size(68.dp)
                                    .tactilePressScale(portraitPlayInteraction, pressedScale = 0.90f)
                                    .testTag("now_playing_play_pause")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    AnimatedPlayPauseIcon(
                                        isPlaying = playbackState.isPlaying,
                                        isBuffering = playbackState.isBuffering,
                                        tint = dynamicPalette.onAccent,
                                        iconSize = 32.dp,
                                        spinnerSize = 28.dp,
                                        strokeWidth = 2.8.dp
                                    )
                                }
                            }

                            SkipNudgeIconButton(
                                icon = Icons.Filled.SkipNext,
                                contentDescription = stringResource(R.string.cd_next),
                                tint = dynamicPalette.onBackground,
                                nudgeDirection = 1f,
                                iconSize = 32.dp,
                                onClick = {
                                    lastSkipDirection = 1
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSkipNext()
                                },
                                modifier = Modifier
                                    .size(52.dp)
                                    .testTag("now_playing_next")
                            )

                            NowPlayingToggleModeButton(
                                icon = if (playbackState.repeatMode == RepeatModeState.ONE) {
                                    Icons.Filled.RepeatOne
                                } else {
                                    Icons.Filled.Repeat
                                },
                                contentDescription = stringResource(R.string.cd_repeat),
                                isActive = playbackState.repeatMode != RepeatModeState.OFF,
                                activeTint = dynamicPalette.accent,
                                inactiveTint = dynamicPalette.onBackgroundMuted,
                                iconSize = 22.dp,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onCycleRepeat()
                                },
                                modifier = Modifier.testTag("now_playing_repeat")
                            )
                        }

                        Spacer(Modifier.height(22.dp))

                        val lyricsBarBg by animateColorAsState(
                            targetValue = if (showLyricsView) dynamicPalette.accent else dynamicPalette.surfaceCard,
                            animationSpec = tween(240),
                            label = "lyrics_bar_bg"
                        )
                        val lyricsBarIconTint by animateColorAsState(
                            targetValue = if (showLyricsView) dynamicPalette.onAccent else dynamicPalette.accent,
                            animationSpec = tween(240),
                            label = "lyrics_bar_icon"
                        )
                        val lyricsBarTextTint by animateColorAsState(
                            targetValue = if (showLyricsView) dynamicPalette.onAccent else dynamicPalette.onBackground,
                            animationSpec = tween(240),
                            label = "lyrics_bar_text"
                        )
                        val lyricsBarLabel = when {
                            showLyricsView -> "Show Album Cover"
                            !activePreviewLine.isNullOrBlank() -> activePreviewLine
                            track.album.isNotBlank() -> "Lyrics  •  ${track.album}"
                            else -> "Tap to view lyrics"
                        }
                        val lyricsBarInteraction = remember { MutableInteractionSource() }
                        Surface(
                            onClick = { showLyricsView = !showLyricsView },
                            shape = RoundedCornerShape(14.dp),
                            color = lyricsBarBg,
                            interactionSource = lyricsBarInteraction,
                            modifier = Modifier
                                .fillMaxWidth()
                                .tactilePressScale(lyricsBarInteraction, pressedScale = 0.97f)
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
                                    tint = lyricsBarIconTint,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                AnimatedContent(
                                    targetState = lyricsBarLabel,
                                    transitionSpec = {
                                        (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(180))) togetherWith
                                            (slideOutVertically(tween(160)) { -it / 2 } + fadeOut(tween(140)))
                                    },
                                    label = "portrait_lyrics_ticker"
                                ) { labelText ->
                                    Text(
                                        text = labelText,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = lyricsBarTextTint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (!showLyricsView) {
                            Spacer(Modifier.height(10.dp))
                            val cueTransition = rememberInfiniteTransition(label = "explore_cue_float")
                            val chevronOffsetDp by cueTransition.animateFloat(
                                initialValue = 0f,
                                targetValue = 3.5f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
                                    repeatMode = RepeatMode.Reverse
                                ),
                                label = "explore_chevron_offset"
                            )
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        coroutineScope.launch {
                                            val target = with(density) { (viewportHeight * 0.72f).roundToPx() }
                                            portraitScrollState.animateScrollTo(target)
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .testTag("now_playing_scroll_cue"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = if (parsedArtists.size > 1) {
                                        "Explore ${parsedArtists.size} artists & song"
                                    } else {
                                        "Explore artist & song"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = dynamicPalette.onBackgroundMuted.copy(alpha = 0.80f)
                                )
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowDown,
                                    contentDescription = "Scroll for artist and song details",
                                    tint = dynamicPalette.onBackgroundMuted.copy(alpha = 0.80f),
                                    modifier = Modifier
                                        .size(16.dp)
                                        .graphicsLayer {
                                            translationY = chevronOffsetDp.dp.toPx()
                                        }
                                )
                            }
                        }

                        Spacer(Modifier.weight(0.25f))
                    }

                    if (!showLyricsView) {
                        NowPlayingDiscoverySection(
                            track = track,
                            parsedArtists = parsedArtists,
                            artistAvatarUrls = artistAvatarUrls,
                            settledArtistAvatars = settledArtistAvatars,
                            artistSpotlights = artistSpotlights,
                            dynamicPalette = dynamicPalette,
                            activeLyricsPreview = activePreviewLine,
                            onOpenIndividualArtist = onOpenArtist,
                            onEnsureArtistSpotlight = onEnsureArtistSpotlight,
                            onOpenLyrics = {
                                coroutineScope.launch { portraitScrollState.scrollTo(0) }
                                showLyricsView = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 520.dp)
                                .padding(horizontal = 20.dp)
                        )
                    }
                    }
                }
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
                    icon = Icons.Filled.Groups,
                    title = "Listen Together",
                    trailing = if (isJamActive) {
                        "${jamListenerCount.coerceAtLeast(1)} listening"
                    } else {
                        "Start a Jam"
                    },
                    onClick = {
                        showMoreOptionsSheet = false
                        onOpenJam()
                    },
                    modifier = Modifier.testTag("now_playing_jam"),
                    isActive = isJamActive
                )
                if (parsedArtists.isNotEmpty()) {
                    MinimalOptionRow(
                        icon = Icons.Filled.Person,
                        title = if (parsedArtists.size > 1) "View Artists" else "View Artist",
                        trailing = if (parsedArtists.size > 1) "${parsedArtists.size}" else parsedArtists.first(),
                        onClick = {
                            showMoreOptionsSheet = false
                            onRequestOpenArtist(track.artist, track.title)
                        },
                        modifier = Modifier.testTag("now_playing_more_view_artists")
                    )
                }
                val isCustomSpeedOption = kotlin.math.abs(playbackState.playbackSpeed - 1.0f) > 0.01f
                MinimalOptionRow(
                    icon = Icons.Filled.Speed,
                    title = "Playback Speed",
                    trailing = formatPlaybackSpeed(playbackState.playbackSpeed),
                    isActive = isCustomSpeedOption,
                    onClick = {
                        showMoreOptionsSheet = false
                        showSpeedDialog = true
                    },
                    modifier = Modifier.testTag("now_playing_speed")
                )
                val timerRemaining = playbackState.sleepTimerRemainingMs
                val isSleepTimerActiveOption =
                    timerRemaining != null || playbackState.sleepTimerEndOfTrack
                MinimalOptionRow(
                    icon = Icons.Filled.Bedtime,
                    title = "Sleep Timer",
                    trailing = when {
                        timerRemaining != null -> formatSleepCountdown(timerRemaining)
                        playbackState.sleepTimerEndOfTrack -> "Track end"
                        else -> "Off"
                    },
                    isActive = isSleepTimerActiveOption,
                    onClick = {
                        showMoreOptionsSheet = false
                        showTimerDialog = true
                    },
                    modifier = Modifier.testTag("now_playing_timer")
                )
                MinimalOptionRow(
                    icon = audioOutputIcon(audioOutputState.activeDevice.type),
                    title = "Audio Output",
                    trailing = buildString {
                        append(audioOutputState.activeDevice.name)
                        audioOutputState.activeDevice.batteryPercent?.let { append(" · $it%") }
                    },
                    isActive = audioOutputState.activeDevice.isExternal,
                    onClick = {
                        showMoreOptionsSheet = false
                        showAudioOutputSheet = true
                    },
                    modifier = Modifier.testTag("now_playing_more_audio_output")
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

    if (showAudioOutputSheet) {
        AudioOutputBottomSheet(
            audioState = audioOutputState,
            rememberBluetoothVolume = rememberBluetoothVolume,
            pauseOnDisconnect = pauseOnDisconnect,
            onSetVolumePercent = onSetVolumePercent,
            onToggleMute = onToggleMute,
            onRememberBluetoothVolumeChange = onRememberBluetoothVolumeChange,
            onPauseOnDisconnectChange = onPauseOnDisconnectChange,
            onPermissionResult = onBluetoothPermissionResult,
            onDismiss = { showAudioOutputSheet = false }
        )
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

                val safeCurrentIndex = playbackState.currentIndex.coerceIn(
                    0,
                    (playbackState.queue.lastIndex).coerceAtLeast(0)
                )
                val activeQueueTrack = playbackState.queue.getOrNull(safeCurrentIndex)
                val upcomingEntries = remember(playbackState.queue, safeCurrentIndex) {
                    if (playbackState.queue.isEmpty()) emptyList()
                    else ((safeCurrentIndex + 1) until playbackState.queue.size).map { idx ->
                        idx to playbackState.queue[idx]
                    }
                }
                val earlierEntries = remember(playbackState.queue, safeCurrentIndex) {
                    if (playbackState.queue.isEmpty() || safeCurrentIndex <= 0) emptyList()
                    else (0 until safeCurrentIndex).map { idx ->
                        idx to playbackState.queue[idx]
                    }
                }

                if (activeQueueTrack != null) {
                    Text(
                        text = stringResource(R.string.now_playing),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                            .testTag("queue_now_playing_row"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AlbumArtwork(
                                localPath = activeQueueTrack.coverArtPath,
                                size = 44.dp,
                                cornerRadius = 11.dp,
                                fallbackSeed = activeQueueTrack.title
                            )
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
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeQueueTrack.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = activeQueueTrack.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }

                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.testTag("up_next_queue_list")
                ) {
                    if (upcomingEntries.isNotEmpty()) {
                        item(key = "queue_header_next") {
                            Text(
                                text = stringResource(R.string.up_next_queue),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                            )
                        }
                        itemsIndexed(
                            items = upcomingEntries,
                            key = { _, pair -> "queue_next_${pair.first}_${pair.second.id}" }
                        ) { _, (originalIndex, item) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onJumpToQueueIndex(originalIndex) }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AlbumArtwork(
                                    localPath = item.coverArtPath,
                                    size = 44.dp,
                                    cornerRadius = 11.dp,
                                    fallbackSeed = item.title
                                )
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
                                IconButton(onClick = { onRemoveFromQueue(originalIndex) }) {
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

                    if (earlierEntries.isNotEmpty()) {
                        item(key = "queue_header_earlier") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem()
                                    .padding(top = if (upcomingEntries.isNotEmpty()) 10.dp else 0.dp, bottom = 4.dp)
                            ) {
                                if (upcomingEntries.isNotEmpty()) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                        modifier = Modifier.padding(bottom = 10.dp)
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.queue_played_earlier),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                        }
                        itemsIndexed(
                            items = earlierEntries,
                            key = { _, pair -> "queue_earlier_${pair.first}_${pair.second.id}" }
                        ) { _, (originalIndex, item) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onJumpToQueueIndex(originalIndex) }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AlbumArtwork(
                                    localPath = item.coverArtPath,
                                    size = 44.dp,
                                    cornerRadius = 11.dp,
                                    fallbackSeed = item.title
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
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
                                IconButton(onClick = { onRemoveFromQueue(originalIndex) }) {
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

                    if (upcomingEntries.isEmpty() && earlierEntries.isEmpty()) {
                        item(key = "queue_empty_next") {
                            Text(
                                text = stringResource(R.string.queue_empty_next),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSpeedDialog) {
        PlaybackSpeedBottomSheet(
            currentSpeed = playbackState.playbackSpeed,
            onChangeSpeed = onChangeSpeed,
            onDismiss = { showSpeedDialog = false }
        )
    }

    if (showTimerDialog) {
        SleepTimerBottomSheet(
            remainingMs = playbackState.sleepTimerRemainingMs,
            totalMs = playbackState.sleepTimerTotalMs,
            endOfTrackActive = playbackState.sleepTimerEndOfTrack,
            currentTrackTitle = track.title,
            onSetMinutes = onSetSleepTimer,
            onAdjustMinutes = onAdjustSleepTimer,
            onSetEndOfTrack = onSetSleepTimerEndOfTrack,
            onDismiss = { showTimerDialog = false }
        )
    }
}

@Composable
private fun NowPlayingToggleModeButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    isActive: Boolean,
    activeTint: Color,
    inactiveTint: Color,
    iconSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val tint by animateColorAsState(
        targetValue = if (isActive) activeTint else inactiveTint,
        animationSpec = tween(200),
        label = "np_mode_tint"
    )
    val dotScale by animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "np_mode_dot_scale"
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(
            onClick = onClick,
            interactionSource = interactionSource,
            modifier = modifier.tactilePressScale(interactionSource, pressedScale = 0.86f)
        ) {
            AnimatedContent(
                targetState = icon,
                transitionSpec = {
                    (fadeIn(tween(150)) + scaleIn(
                        initialScale = 0.78f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    )) togetherWith (fadeOut(tween(110)) + scaleOut(targetScale = 0.78f))
                },
                label = "np_mode_icon_swap"
            ) { vector ->
                Icon(
                    imageVector = vector,
                    contentDescription = contentDescription,
                    tint = tint,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
        Box(
            modifier = Modifier
                .size(4.dp)
                .graphicsLayer {
                    scaleX = dotScale
                    scaleY = dotScale
                    alpha = dotScale
                }
                .clip(CircleShape)
                .background(activeTint)
        )
    }
}

@Composable
private fun ActivePlaybackStatusPills(
    playbackSpeed: Float,
    isCustomSpeed: Boolean,
    sleepTimerRemainingMs: Long?,
    sleepTimerEndOfTrack: Boolean,
    contentColor: Color,
    pillContainerColor: Color,
    onTapSpeed: () -> Unit,
    onTapTimer: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isCustomSpeed) {
            Surface(
                onClick = onTapSpeed,
                shape = CircleShape,
                color = pillContainerColor,
                modifier = Modifier.testTag("now_playing_speed_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Speed,
                        contentDescription = "Playback speed",
                        tint = contentColor,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = formatPlaybackSpeed(playbackSpeed),
                        style = MonoNumericStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = contentColor
                    )
                }
            }
        }
        if (sleepTimerRemainingMs != null || sleepTimerEndOfTrack) {
            Surface(
                onClick = onTapTimer,
                shape = CircleShape,
                color = pillContainerColor,
                modifier = Modifier.testTag("now_playing_timer_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bedtime,
                        contentDescription = "Sleep timer",
                        tint = contentColor,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = if (sleepTimerRemainingMs != null) {
                            formatSleepCountdown(sleepTimerRemainingMs)
                        } else {
                            "Track end"
                        },
                        style = MonoNumericStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = contentColor
                    )
                }
            }
        }
    }
}

@Composable
private fun MinimalOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    trailing: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isActive: Boolean = false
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
            tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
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
            Surface(
                shape = CircleShape,
                color = if (isActive) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
            ) {
                Text(
                    text = trailing,
                    style = MonoNumericStyle.copy(
                        fontSize = 12.sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}
