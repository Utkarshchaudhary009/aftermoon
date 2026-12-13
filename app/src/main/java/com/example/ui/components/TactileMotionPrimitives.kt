package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
private enum class SwipeConfirmationType {
    PLAY_NEXT,
    FAVORITED,
    UNFAVORITED
}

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

    val latestIsFavorite by rememberUpdatedState(isFavorite)
    val latestOnPlayNext by rememberUpdatedState(onSwipePlayNext)
    val latestOnToggleFavorite by rememberUpdatedState(onSwipeToggleFavorite)

    val thresholdPx = remember(density) { with(density) { 74.dp.toPx() } }
    val maxOffsetPx = remember(density) { with(density) { 108.dp.toPx() } }

    val offsetX = remember { Animatable(0f) }
    var crossedDetent by remember { mutableStateOf(false) }

    // Decoupled visibility vs. frozen confirmation payload so exit animations
    // ALWAYS keep the exact triggered label, icon, and color while sliding away.
    var displayedConfirmation by remember { mutableStateOf<SwipeConfirmationType?>(null) }
    var isConfirmationVisible by remember { mutableStateOf(false) }
    var confirmationNonce by remember { mutableIntStateOf(0) }
    var confirmationJob by remember { mutableStateOf<Job?>(null) }

    val badgePopScale = remember { Animatable(1f) }
    LaunchedEffect(confirmationNonce) {
        if (confirmationNonce > 0) {
            badgePopScale.snapTo(0.72f)
            badgePopScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
    }

    fun triggerConfirmation(type: SwipeConfirmationType) {
        confirmationJob?.cancel()
        displayedConfirmation = type
        isConfirmationVisible = true
        confirmationNonce++
        confirmationJob = scope.launch {
            delay(950L)
            isConfirmationVisible = false
        }
    }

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
    val isArmed = abs(currentOffset) >= thresholdPx

    val queueRevealBg = if (isArmed) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f + 0.55f * progress)
    }
    val queueRevealFg = if (isArmed) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val favRevealBg = when {
        isArmed && latestIsFavorite -> MaterialTheme.colorScheme.inverseSurface
        isArmed -> MaterialTheme.colorScheme.tertiary
        latestIsFavorite -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f + 0.45f * progress)
        else -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f + 0.55f * progress)
    }
    val favRevealFg = when {
        isArmed && latestIsFavorite -> MaterialTheme.colorScheme.inverseOnSurface
        isArmed -> MaterialTheme.colorScheme.onTertiary
        latestIsFavorite -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.tertiary
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
    ) {
        // Layer 1 (Back): Underlying elastic action reveal while dragging
        if (abs(currentOffset) > 2f) {
            val bgColor = if (isSwipingRight) queueRevealBg else favRevealBg
            val fgColor = if (isSwipingRight) queueRevealFg else favRevealFg
            val iconScale = if (isArmed) 1.08f else (0.82f + 0.22f * progress)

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
                            imageVector = if (isArmed) Icons.Filled.Check else Icons.AutoMirrored.Filled.QueueMusic,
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
                                if (latestIsFavorite) R.string.swipe_unfavorite else R.string.swipe_favorite
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = fgColor
                        )
                        Icon(
                            imageVector = when {
                                isArmed && !latestIsFavorite -> Icons.Filled.Favorite
                                latestIsFavorite -> Icons.Filled.FavoriteBorder
                                else -> Icons.Filled.Favorite
                            },
                            contentDescription = null,
                            tint = fgColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // Layer 2 (Middle): Song row content with elastic horizontal drag & spring-back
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
                        val wasFavorite = latestIsFavorite
                        crossedDetent = false
                        if (triggeredRight) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnPlayNext()
                            triggerConfirmation(SwipeConfirmationType.PLAY_NEXT)
                        } else if (triggeredLeft) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnToggleFavorite()
                            triggerConfirmation(
                                if (wasFavorite) SwipeConfirmationType.UNFAVORITED
                                else SwipeConfirmationType.FAVORITED
                            )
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

        // Layer 3 (Front): Full-row directional colored sweep banner that slides cleanly away
        val frozenConfirmation = displayedConfirmation
        val isRightSweep = frozenConfirmation == SwipeConfirmationType.PLAY_NEXT

        AnimatedVisibility(
            visible = isConfirmationVisible && frozenConfirmation != null,
            enter = slideInHorizontally(
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                initialOffsetX = { fullWidth -> if (isRightSweep) -fullWidth else fullWidth }
            ) + fadeIn(animationSpec = tween(durationMillis = 140)),
            exit = slideOutHorizontally(
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                targetOffsetX = { fullWidth -> if (isRightSweep) fullWidth else -fullWidth }
            ) + fadeOut(animationSpec = tween(durationMillis = 200)),
            modifier = Modifier
                .matchParentSize()
                .testTag("swipe_action_confirmation_overlay")
        ) {
            val confirmation = frozenConfirmation ?: return@AnimatedVisibility
            val bannerStartColor = when (confirmation) {
                SwipeConfirmationType.PLAY_NEXT -> MaterialTheme.colorScheme.primary
                SwipeConfirmationType.FAVORITED -> MaterialTheme.colorScheme.tertiary
                SwipeConfirmationType.UNFAVORITED -> MaterialTheme.colorScheme.inverseSurface
            }
            val bannerEndColor = when (confirmation) {
                SwipeConfirmationType.PLAY_NEXT -> MaterialTheme.colorScheme.primary.copy(alpha = 0.86f)
                SwipeConfirmationType.FAVORITED -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.86f)
                SwipeConfirmationType.UNFAVORITED -> MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.90f)
            }
            val bannerFg = when (confirmation) {
                SwipeConfirmationType.PLAY_NEXT -> MaterialTheme.colorScheme.onPrimary
                SwipeConfirmationType.FAVORITED -> MaterialTheme.colorScheme.onTertiary
                SwipeConfirmationType.UNFAVORITED -> MaterialTheme.colorScheme.inverseOnSurface
            }
            val badgeIcon = when (confirmation) {
                SwipeConfirmationType.PLAY_NEXT -> Icons.Filled.Check
                SwipeConfirmationType.FAVORITED -> Icons.Filled.Favorite
                SwipeConfirmationType.UNFAVORITED -> Icons.Filled.FavoriteBorder
            }
            val badgeText = when (confirmation) {
                SwipeConfirmationType.PLAY_NEXT -> stringResource(R.string.swipe_queued_next_done)
                SwipeConfirmationType.FAVORITED -> stringResource(R.string.swipe_favorited_done)
                SwipeConfirmationType.UNFAVORITED -> stringResource(R.string.swipe_unfavorited_done)
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = if (isRightSweep) {
                                listOf(bannerStartColor, bannerEndColor)
                            } else {
                                listOf(bannerEndColor, bannerStartColor)
                            }
                        )
                    )
                    .padding(horizontal = 18.dp)
                    .testTag("swipe_confirm_banner"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .graphicsLayer {
                                scaleX = badgePopScale.value
                                scaleY = badgePopScale.value
                            }
                            .clip(CircleShape)
                            .background(bannerFg.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = null,
                            tint = bannerFg,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = bannerFg,
                        maxLines = 1
                    )
                }
            }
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
