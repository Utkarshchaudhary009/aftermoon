package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.TrackEntity
import com.example.playback.PlaybackUiState
import com.example.ui.theme.rememberArtworkDynamicPalette

/**
 * Primary spatial modes of AfterLife:
 *  - LISTEN:  Image-led endless discovery feed (Artists, 4-cover Mixes, Playlists, Songs).
 *  - LIBRARY: Personal collection (Songs, Playlists, Artists).
 * (Search/Find lives as a direct one-thumb action in the bottom Acoustic Dock.)
 */
enum class AppSurfaceMode {
    LISTEN,
    LIBRARY
}

/**
 * Unified thumb-zone floating dock combining:
 *  1. An artwork-tinted floating Now Playing capsule (when a track is loaded) with
 *     horizontal swipe-to-skip, hairline progress, and tactile Play/Pause puck.
 *  2. A minimal 3-action thumb capsule (Listen · Library · Find) ergonomically anchored
 *     at the bottom safe area so primary navigation never requires reaching to the top.
 */
@Composable
fun FloatingAcousticDock(
    activeMode: AppSurfaceMode,
    playbackState: PlaybackUiState,
    onSelectMode: (AppSurfaceMode) -> Unit,
    onOpenFind: () -> Unit,
    onExpandNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = MaterialTheme.colorScheme.background

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.38f to bgColor.copy(alpha = 0.88f),
                        1.0f to bgColor
                    )
                )
            )
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AnimatedVisibility(
                visible = playbackState.currentTrack != null,
                enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom)
            ) {
                FloatingMiniPlayerCapsule(
                    playbackState = playbackState,
                    onExpand = onExpandNowPlaying,
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipNext = onSkipNext,
                    onSkipPrevious = onSkipPrevious,
                    onToggleFavorite = onToggleFavorite
                )
            }

            // 3-Action Thumb Navigation Capsule (Listen • Vault • Find)
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("acoustic_mode_dock")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DockModePill(
                        label = "Listen",
                        icon = if (activeMode == AppSurfaceMode.LISTEN) Icons.Filled.GraphicEq else Icons.Outlined.GraphicEq,
                        selected = activeMode == AppSurfaceMode.LISTEN,
                        onClick = { onSelectMode(AppSurfaceMode.LISTEN) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dock_mode_listen")
                    )
                    DockModePill(
                        label = stringResource(R.string.nav_library),
                        icon = if (activeMode == AppSurfaceMode.LIBRARY) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic,
                        selected = activeMode == AppSurfaceMode.LIBRARY,
                        onClick = { onSelectMode(AppSurfaceMode.LIBRARY) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dock_mode_library")
                    )
                    DockModePill(
                        label = "Find",
                        icon = Icons.Filled.Search,
                        selected = false,
                        isAccentAction = true,
                        onClick = onOpenFind,
                        modifier = Modifier
                            .weight(0.88f)
                            .testTag("dock_mode_find")
                    )
                }
            }
        }
    }
}

/**
 * Compact side Navigation Rail for landscape / wide screens.
 * Moves Listen · Library · Find to the left edge (respecting display cutouts & system bars)
 * so vertical browsing space is maximized while keeping primary navigation within thumb reach.
 */
@Composable
fun LandscapeNavigationRail(
    activeMode: AppSurfaceMode,
    onSelectMode: (AppSurfaceMode) -> Unit,
    onOpenFind: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxHeight()
            .testTag("acoustic_mode_rail")
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                .statusBarsPadding()
                .navigationBarsPadding()
                .width(82.dp)
                .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            RailModeItem(
                label = "Listen",
                icon = if (activeMode == AppSurfaceMode.LISTEN) Icons.Filled.GraphicEq else Icons.Outlined.GraphicEq,
                selected = activeMode == AppSurfaceMode.LISTEN,
                onClick = { onSelectMode(AppSurfaceMode.LISTEN) },
                modifier = Modifier.testTag("dock_mode_listen")
            )
            RailModeItem(
                label = stringResource(R.string.nav_library),
                icon = if (activeMode == AppSurfaceMode.LIBRARY) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic,
                selected = activeMode == AppSurfaceMode.LIBRARY,
                onClick = { onSelectMode(AppSurfaceMode.LIBRARY) },
                modifier = Modifier.testTag("dock_mode_library")
            )
            RailModeItem(
                label = "Find",
                icon = Icons.Filled.Search,
                selected = false,
                isAccentAction = true,
                onClick = onOpenFind,
                modifier = Modifier.testTag("dock_mode_find")
            )
        }
    }
}

@Composable
private fun RailModeItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isAccentAction: Boolean = false
) {
    val containerColor by animateColorAsState(
        targetValue = when {
            selected -> MaterialTheme.colorScheme.primary
            isAccentAction -> MaterialTheme.colorScheme.secondaryContainer
            else -> Color.Transparent
        },
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "rail_pill_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            selected -> MaterialTheme.colorScheme.onPrimary
            isAccentAction -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "rail_pill_fg"
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Slim bottom-centered floating mini-player bar used in landscape mode alongside the side rail.
 */
@Composable
fun LandscapeFloatingMiniPlayerBar(
    playbackState: PlaybackUiState,
    onExpandNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    if (playbackState.currentTrack == null) return
    val bgColor = MaterialTheme.colorScheme.background

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.55f to bgColor.copy(alpha = 0.85f),
                        1.0f to bgColor
                    )
                )
            )
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Box(modifier = Modifier.widthIn(max = 560.dp)) {
            FloatingMiniPlayerCapsule(
                playbackState = playbackState,
                onExpand = onExpandNowPlaying,
                onTogglePlayPause = onTogglePlayPause,
                onSkipNext = onSkipNext,
                onSkipPrevious = onSkipPrevious,
                onToggleFavorite = onToggleFavorite
            )
        }
    }
}

@Composable
private fun DockModePill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isAccentAction: Boolean = false
) {
    val containerColor by animateColorAsState(
        targetValue = when {
            selected -> MaterialTheme.colorScheme.primary
            isAccentAction -> MaterialTheme.colorScheme.secondaryContainer
            else -> Color.Transparent
        },
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "dock_pill_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            selected -> MaterialTheme.colorScheme.onPrimary
            isAccentAction -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "dock_pill_fg"
    )

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        modifier = modifier.height(48.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(19.dp)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun FloatingMiniPlayerCapsule(
    playbackState: PlaybackUiState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit
) {
    val track = playbackState.currentTrack ?: return
    val dynamicPalette = rememberArtworkDynamicPalette(track.coverArtPath)
    val haptic = LocalHapticFeedback.current
    val progress = if (playbackState.durationMs > 0L) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mini_player_bar")
            .clip(RoundedCornerShape(22.dp))
            .pointerInput(track.id) {
                var totalDragX = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDragX = 0f },
                    onHorizontalDrag = { _, dragAmount -> totalDragX += dragAmount },
                    onDragEnd = {
                        if (totalDragX < -60f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSkipNext()
                        } else if (totalDragX > 60f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSkipPrevious()
                        }
                    }
                )
            }
            .clickable(onClick = onExpand),
        shape = RoundedCornerShape(22.dp),
        color = dynamicPalette.miniPlayerContainer.copy(alpha = 0.98f),
        border = BorderStroke(0.6.dp, dynamicPalette.miniPlayerOnContainer.copy(alpha = 0.12f)),
        shadowElevation = 12.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlbumArtwork(
                    localPath = track.coverArtPath,
                    size = 44.dp,
                    cornerRadius = 13.dp,
                    fallbackSeed = track.title
                )
                Spacer(Modifier.width(11.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = dynamicPalette.miniPlayerOnContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitleText = if (
                        playbackState.isPendingColdResume &&
                        !playbackState.isPlaying &&
                        playbackState.positionMs > 0L
                    ) {
                        "Resume ${formatDuration(playbackState.positionMs)} • ${track.artist}"
                    } else {
                        track.artist
                    }
                    Text(
                        text = subtitleText,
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
                        tint = if (track.isFavorite) MaterialTheme.colorScheme.tertiary else dynamicPalette.miniPlayerOnContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTogglePlayPause()
                    },
                    shape = CircleShape,
                    color = dynamicPalette.miniPlayerOnContainer,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("mini_player_play_pause")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (playbackState.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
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
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.tertiary,
                trackColor = dynamicPalette.miniPlayerOnContainer.copy(alpha = 0.14f)
            )
        }
    }
}
