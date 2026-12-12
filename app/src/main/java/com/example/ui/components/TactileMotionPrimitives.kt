package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Doherty Threshold (<16ms visual response): tactile spring compression while pressed.
 */
fun Modifier.tactilePressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier = composed {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "tactile_press_scale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Peak-End Rule tactile Favorite button with spring bounce + subtle radial micro-sparkle burst
 * when transitioning to favorited.
 */
@Composable
fun FavoriteHeartBurstButton(
    isFavorite: Boolean,
    onToggle: () -> Unit,
    activeTint: Color,
    inactiveTint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp,
    contentDescription: String = stringResource(R.string.cd_favorite)
) {
    val haptic = LocalHapticFeedback.current
    val burstProgress = remember { Animatable(0f) }
    val heartScale = remember { Animatable(1f) }
    var previousFavorite by remember { mutableStateOf(isFavorite) }

    LaunchedEffect(isFavorite) {
        if (isFavorite && !previousFavorite) {
            launch {
                heartScale.snapTo(0.74f)
                heartScale.animateTo(
                    targetValue = 1.24f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
                heartScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
            launch {
                burstProgress.snapTo(0.01f)
                burstProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing)
                )
                burstProgress.snapTo(0f)
            }
        } else if (!isFavorite && previousFavorite) {
            heartScale.snapTo(0.86f)
            heartScale.animateTo(1f, spring(stiffness = Spring.StiffnessMedium))
        }
        previousFavorite = isFavorite
    }

    Box(
        modifier = modifier.size(48.dp),
        contentAlignment = Alignment.Center
    ) {
        val progress = burstProgress.value
        if (progress > 0f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxRadius = size.minDimension * 0.48f
                val alpha = (1f - progress).coerceIn(0f, 1f)
                val dotCount = 8
                for (i in 0 until dotCount) {
                    val angle = (i * (360f / dotCount) - 90f) * (PI / 180.0)
                    val radius = maxRadius * (0.35f + 0.65f * progress)
                    val dotX = center.x + (cos(angle) * radius).toFloat()
                    val dotY = center.y + (sin(angle) * radius).toFloat()
                    val dotRadius = (if (i % 2 == 0) 2.6.dp else 1.8.dp).toPx() * (1f - progress * 0.55f)
                    drawCircle(
                        color = activeTint.copy(alpha = alpha * 0.92f),
                        radius = dotRadius.coerceAtLeast(0.5f),
                        center = Offset(dotX, dotY)
                    )
                }
            }
        }

        IconButton(
            onClick = {
                haptic.performHapticFeedback(
                    if (!isFavorite) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove
                )
                onToggle()
            },
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = contentDescription,
                tint = if (isFavorite) activeTint else inactiveTint,
                modifier = Modifier
                    .size(iconSize)
                    .graphicsLayer {
                        scaleX = heartScale.value
                        scaleY = heartScale.value
                    }
            )
        }
    }
}

/**
 * Fitts's Law & Peak-End Rule one-handed horizontal swipe wrapper for track rows:
 * - Swipe Right -> Elastic detent -> Play Next (Queue)
 * - Swipe Left  -> Elastic detent -> Toggle Favorite
 * Always springs back smoothly without deleting or dismissing the row.
 */
@Composable
fun SwipeableTrackContainer(
    isFavorite: Boolean,
    enabled: Boolean = true,
    onSwipePlayNext: () -> Unit,
    onSwipeToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    if (!enabled) {
        Box(modifier = modifier) { content() }
        return
    }

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val thresholdPx = remember(density) { with(density) { 74.dp.toPx() } }
    val maxOffsetPx = remember(density) { with(density) { 108.dp.toPx() } }

    val offsetX = remember { Animatable(0f) }
    var crossedDetent by remember { mutableStateOf(false) }

    val draggableState = rememberDraggableState { delta ->
        scope.launch {
            val current = offsetX.value
            // Apply subtle elastic resistance once past the trigger detent
            val dampedDelta = if (abs(current) > thresholdPx) delta * 0.35f else delta * 0.85f
            val next = (current + dampedDelta).coerceIn(-maxOffsetPx, maxOffsetPx)
            offsetX.snapTo(next)
            val nowCrossed = abs(next) >= thresholdPx
            if (nowCrossed && !crossedDetent) {
                crossedDetent = true
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } else if (!nowCrossed && crossedDetent) {
                crossedDetent = false
            }
        }
    }

    val currentOffset = offsetX.value
    val progress = (abs(currentOffset) / thresholdPx).coerceIn(0f, 1f)
    val isSwipingRight = currentOffset > 0f

    val queueRevealBg = MaterialTheme.colorScheme.primaryContainer
    val queueRevealFg = MaterialTheme.colorScheme.onPrimaryContainer
    val favRevealBg = MaterialTheme.colorScheme.tertiaryContainer
    val favRevealFg = MaterialTheme.colorScheme.tertiary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
    ) {
        // Underlying elastic action reveal layer (only drawn when dragging)
        if (abs(currentOffset) > 2f) {
            val bgColor = if (isSwipingRight) {
                queueRevealBg.copy(alpha = 0.45f + 0.55f * progress)
            } else {
                favRevealBg.copy(alpha = 0.45f + 0.55f * progress)
            }
            val fgColor = if (isSwipingRight) queueRevealFg else favRevealFg
            val iconScale = 0.82f + 0.28f * progress

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(bgColor)
                    .padding(horizontal = 18.dp),
                contentAlignment = if (isSwipingRight) Alignment.CenterStart else Alignment.CenterEnd
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                        alpha = (progress * 1.25f).coerceIn(0.3f, 1f)
                    }
                ) {
                    if (isSwipingRight) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            tint = fgColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(R.string.swipe_play_next),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = fgColor
                        )
                    } else {
                        Text(
                            text = stringResource(
                                if (isFavorite) R.string.swipe_unfavorite else R.string.swipe_favorite
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = fgColor
                        )
                        Icon(
                            imageVector = if (isFavorite) Icons.Filled.FavoriteBorder else Icons.Filled.Favorite,
                            contentDescription = null,
                            tint = fgColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .draggable(
                    state = draggableState,
                    orientation = Orientation.Horizontal,
                    onDragStopped = {
                        val finalOffset = offsetX.value
                        val triggeredRight = finalOffset >= thresholdPx
                        val triggeredLeft = finalOffset <= -thresholdPx
                        crossedDetent = false
                        if (triggeredRight) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSwipePlayNext()
                        } else if (triggeredLeft) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSwipeToggleFavorite()
                        }
                        scope.launch {
                            offsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            )
                        }
                    }
                )
        ) {
            content()
        }
    }
}

/**
 * Geometry-matched 2x3 Quick Resume shimmer skeleton (Doherty Threshold zero-shift loading).
 */
@Composable
fun QuickResumeGridSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        repeat(3) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeat(2) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ShimmerSurface(
                            modifier = Modifier.size(56.dp),
                            shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ShimmerSurface(
                                modifier = Modifier
                                    .fillMaxWidth(0.85f)
                                    .height(11.dp),
                                shape = CircleShape
                            )
                            ShimmerSurface(
                                modifier = Modifier
                                    .fillMaxWidth(0.55f)
                                    .height(9.dp),
                                shape = CircleShape
                            )
                        }
                    }
                }
            }
        }
    }
}
