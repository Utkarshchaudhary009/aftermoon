package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.SlateMuted

@Composable
internal fun DownloadTaskRow(
    task: DownloadTaskEntity,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onAddLyrics: () -> Unit,
    onExport: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val isActive = task.status in setOf(
        DownloadStatus.QUEUED,
        DownloadStatus.RESOLVING,
        DownloadStatus.DOWNLOADING,
        DownloadStatus.TAGGING
    )
    val animatedProgress by animateFloatAsState(
        targetValue = (task.progressPercent / 100f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 260),
        label = "download_progress_${task.id}"
    )

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag("download_task_${task.id}")
    ) {
        Column(
            modifier = Modifier
                .padding(12.dp)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = 0.85f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AlbumArtwork(
                    localPath = null,
                    remoteUrl = task.spotifyCoverUrl ?: task.ytThumbnailUrl,
                    size = 44.dp,
                    cornerRadius = 10.dp,
                    fallbackSeed = task.title
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when (task.status) {
                            DownloadStatus.QUEUED -> "Queued…"
                            DownloadStatus.RESOLVING -> "Preparing audio stream…"
                            DownloadStatus.DOWNLOADING -> "Downloading  •  ${task.progressPercent}%"
                            DownloadStatus.TAGGING -> "Embedding cover art, tags & lyrics…"
                            DownloadStatus.COMPLETED -> "Saved to library"
                            DownloadStatus.FAILED -> task.errorMessage ?: "Download failed"
                            else -> "Processing…"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.status == DownloadStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val trailingMode = when {
                    isActive -> 0
                    task.status == DownloadStatus.FAILED -> 1
                    task.status == DownloadStatus.COMPLETED -> 2
                    else -> 3
                }
                AnimatedContent(
                    targetState = trailingMode,
                    transitionSpec = {
                        (scaleIn(
                            initialScale = 0.70f,
                            animationSpec = spring(
                                dampingRatio = 0.56f,
                                stiffness = Spring.StiffnessMedium
                            )
                        ) + fadeIn(tween(180))) togetherWith (scaleOut(
                            targetScale = 0.80f,
                            animationSpec = tween(120)
                        ) + fadeOut(tween(120)))
                    },
                    label = "download_trailing_mode_${task.id}"
                ) { mode ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when (mode) {
                            0 -> {
                                IconButton(
                                    onClick = onAddLyrics,
                                    modifier = Modifier.testTag("download_lyrics_${task.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Lyrics,
                                        contentDescription = stringResource(R.string.lyrics_search_google),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(onClick = onCancel) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Cancel download",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            1 -> {
                                IconButton(
                                    onClick = onRetry,
                                    modifier = Modifier.testTag("download_retry_${task.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "Retry download",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = onDelete,
                                    modifier = Modifier.testTag("download_delete_${task.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = "Remove",
                                        tint = SlateMuted,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }

                            2 -> {
                                if (onExport != null) {
                                    IconButton(
                                        onClick = onExport,
                                        modifier = Modifier.testTag("download_export_${task.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.DriveFileMove,
                                            contentDescription = "Export to Public Music",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = onAddLyrics,
                                    modifier = Modifier.testTag("download_lyrics_${task.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Lyrics,
                                        contentDescription = stringResource(R.string.lyrics_search_google),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = "Completed",
                                    tint = CharcoalInk,
                                    modifier = Modifier
                                        .padding(end = 6.dp)
                                        .size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = isActive,
                enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
            ) {
                Column {
                    Spacer(Modifier.height(10.dp))
                    if (task.status == DownloadStatus.DOWNLOADING) {
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.outlineVariant
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                }
            }
        }
    }
}
