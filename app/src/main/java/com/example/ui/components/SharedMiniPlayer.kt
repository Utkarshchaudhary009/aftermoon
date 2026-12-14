package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.TrackEntity
import com.example.playback.PlaybackUiState
import com.example.ui.theme.rememberArtworkDynamicPalette
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Shared mini-player surface used by the Home dock and secondary-screen dock.
 * Features live horizontal swipe-to-skip physics, directional track transitions,
 * spring Play/Pause morph, Favorite heart burst, and smooth progress interpolation.
 */
@Composable
internal fun SharedMiniPlayer(
    playbackState: PlaybackUiState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    shape: Shape,
    applyNavigationBarsPadding: Boolean,
    showBorder: Boolean,
    modifier: Modifier = Modifier
) {
    val track = playbackState.currentTrack ?: return
    val palette = rememberArtworkDynamicPalette(track.coverArtPath)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val rawProgress = if (playbackState.durationMs > 0L) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    // Smoothly interpolate ticks while snapping cleanly on track switch
    var lastProgressTrackId by remember { mutableStateOf(track.id) }
    val smoothProgress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = if (lastProgressTrackId != track.id) {
            tween(durationMillis = 1)
        } else {
            tween(durationMillis = 220, easing = LinearEasing)
        },
        label = "mini_player_progress"
    )
    LaunchedEffect(track.id) {
        lastProgressTrackId = track.id
    }

    // Live swipe-to-skip physics + directional slide cue
    val dragOffsetX = remember { Animatable(0f) }
    var skipDirection by remember { mutableIntStateOf(1) }
    val triggerThresholdPx = remember(density) { with(density) { 58.dp.toPx() } }
    val maxDragPx = remember(density) { with(density) { 88.dp.toPx() } }

    val capsuleInteraction = remember { MutableInteractionSource() }
    val playInteraction = remember { MutableInteractionSource() }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .tactilePressScale(capsuleInteraction, pressedScale = 0.985f)
            .testTag("mini_player_bar")
            .clip(shape)
            .pointerInput(track.id) {
                var crossedDetent = false
                detectHorizontalDragGestures(
                    onDragStart = { crossedDetent = false },
                    onHorizontalDrag = { _, delta ->
                        scope.launch {
                            val current = dragOffsetX.value
                            val resistance = if (abs(current) > triggerThresholdPx) 0.30f else 0.72f
                            val next = (current + delta * resistance).coerceIn(-maxDragPx, maxDragPx)
                            dragOffsetX.snapTo(next)
                            val nowCrossed = abs(next) >= triggerThresholdPx
                            if (nowCrossed && !crossedDetent) {
                                crossedDetent = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else if (!nowCrossed && crossedDetent) {
                                crossedDetent = false
                            }
                        }
                    },
                    onDragEnd = {
                        val finalOffset = dragOffsetX.value
                        when {
                            finalOffset <= -triggerThresholdPx -> {
                                skipDirection = 1
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSkipNext()
                            }
                            finalOffset >= triggerThresholdPx -> {
                                skipDirection = -1
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSkipPrevious()
                            }
                        }
                        scope.launch {
                            dragOffsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            )
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            dragOffsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            )
                        }
                    }
                )
            },
        shape = shape,
        color = palette.miniPlayerContainer.copy(alpha = 1f),
        border = if (showBorder) {
            BorderStroke(0.6.dp, palette.miniPlayerOnContainer.copy(alpha = 0.12f))
        } else {
            null
        },
        shadowElevation = if (showBorder) 12.dp else 10.dp,
        interactionSource = capsuleInteraction,
        onClick = onExpand
    ) {
        val contentModifier = if (applyNavigationBarsPadding) {
            Modifier.navigationBarsPadding()
        } else {
            Modifier
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .then(contentModifier)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val dragRatio = (abs(dragOffsetX.value) / maxDragPx).coerceIn(0f, 1f)
                // Track identity follows horizontal swipe gesture and slides directionally on track change
                AnimatedContent(
                    targetState = track,
                    contentKey = { it.id },
                    transitionSpec = {
                        val dir = skipDirection
                        (slideInHorizontally(
                            animationSpec = tween(240, easing = FastOutSlowInEasing),
                            initialOffsetX = { (it * 0.28f * dir).toInt() }
                        ) + fadeIn(tween(200))) togetherWith (slideOutHorizontally(
                            animationSpec = tween(190, easing = FastOutSlowInEasing),
                            targetOffsetX = { (-it * 0.24f * dir).toInt() }
                        ) + fadeOut(tween(150)))
                    },
                    label = "mini_player_track_slide",
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            translationX = dragOffsetX.value * 0.65f
                            alpha = 1f - dragRatio * 0.22f
                        }
                ) { activeTrack ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AlbumArtwork(
                            localPath = activeTrack.coverArtPath,
                            size = 44.dp,
                            cornerRadius = 12.dp,
                            fallbackSeed = activeTrack.title
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeTrack.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.miniPlayerOnContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = activeTrack.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.miniPlayerMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("mini_player_subtitle")
                            )
                        }
                    }
                }

                FavoriteHeartBurstButton(
                    isFavorite = track.isFavorite,
                    onToggle = { onToggleFavorite(track) },
                    activeTint = MaterialTheme.colorScheme.tertiary,
                    inactiveTint = palette.miniPlayerOnContainer,
                    iconSize = 20.dp,
                    modifier = Modifier.testTag("mini_player_favorite")
                )

                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTogglePlayPause()
                    },
                    shape = CircleShape,
                    color = palette.miniPlayerOnContainer,
                    interactionSource = playInteraction,
                    modifier = Modifier
                        .size(40.dp)
                        .tactilePressScale(playInteraction, pressedScale = 0.89f)
                        .testTag("mini_player_play_pause")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AnimatedPlayPauseIcon(
                            isPlaying = playbackState.isPlaying,
                            isBuffering = playbackState.isBuffering,
                            tint = palette.miniPlayerContainer,
                            iconSize = 22.dp,
                            spinnerSize = 18.dp,
                            strokeWidth = 2.dp
                        )
                    }
                }

                SkipNudgeIconButton(
                    icon = Icons.Filled.SkipNext,
                    contentDescription = stringResource(R.string.cd_next),
                    tint = palette.miniPlayerOnContainer,
                    nudgeDirection = 1f,
                    iconSize = 24.dp,
                    onClick = {
                        skipDirection = 1
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSkipNext()
                    },
                    modifier = Modifier.testTag("mini_player_next")
                )
            }
            LinearProgressIndicator(
                progress = { smoothProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = palette.miniPlayerOnContainer.copy(alpha = 0.88f),
                trackColor = palette.miniPlayerOnContainer.copy(alpha = 0.14f)
            )
        }
    }
}
