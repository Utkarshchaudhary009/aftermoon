package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.update.AppReleaseInfo
import com.example.data.update.AppUpdateState
import com.example.ui.theme.MonoNumericStyle
import java.util.Locale

/**
 * Extensible notification feed item so future notification types (e.g., new artist drops,
 * sync summaries, playlist updates) slot directly into the unified Notifications sheet.
 */
sealed interface AppNotificationItem {
    val stableKey: String

    data class AppUpdateAlert(val release: AppReleaseInfo) : AppNotificationItem {
        override val stableKey: String = "update_${release.repo}_${release.buildNumber}_${release.shortCommit}"
    }

    data class DownloadActivity(val task: DownloadTaskEntity) : AppNotificationItem {
        override val stableKey: String = "download_${task.id}"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsModalSheet(
    appUpdateState: AppUpdateState,
    appUpdateInstallState: com.example.data.update.AppUpdateInstallState = com.example.data.update.AppUpdateInstallState.Idle,
    tasks: List<DownloadTaskEntity>,
    downloadDirectoryPath: String = "",
    onDismiss: () -> Unit,
    onCheckForUpdate: () -> Unit,
    onStartInAppUpdate: (AppReleaseInfo) -> Unit = {},
    onCancelInAppUpdate: () -> Unit = {},
    onOpenUnknownSourcesSettings: () -> Unit = {},
    onDownloadAppUpdate: (String) -> Unit,
    onOpenReleasePage: (String) -> Unit,
    onCancelDownload: (Long) -> Unit,
    onRetryDownload: (DownloadTaskEntity) -> Unit,
    onDeleteDownload: (Long) -> Unit,
    onClearCompletedDownloads: () -> Unit,
    onAddLyrics: (DownloadTaskEntity) -> Unit = {},
    onExportCompletedTask: ((DownloadTaskEntity) -> Unit)? = null
) {
    val availableUpdate = (appUpdateState as? AppUpdateState.UpdateAvailable)?.release
    val items = buildList {
        if (availableUpdate != null) {
            add(AppNotificationItem.AppUpdateAlert(availableUpdate))
        }
        tasks.forEach { task ->
            add(AppNotificationItem.DownloadActivity(task))
        }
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
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 20.dp)
                .testTag("notifications_sheet")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.notifications_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (tasks.any { it.status == DownloadStatus.COMPLETED }) {
                        TextButton(
                            onClick = onClearCompletedDownloads,
                            modifier = Modifier.testTag("notifications_clear_done_btn")
                        ) {
                            Text("Clear Done")
                        }
                    }
                }
            }

            if (items.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsNone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "All caught up",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Downloads, app updates, and alerts will show up here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(14.dp))
                    TextButton(
                        onClick = onCheckForUpdate,
                        enabled = appUpdateState !is AppUpdateState.Checking,
                        modifier = Modifier.testTag("notifications_check_updates_btn")
                    ) {
                        if (appUpdateState is AppUpdateState.Checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Checking for updates…")
                        } else {
                            Text(stringResource(R.string.settings_check_updates))
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (availableUpdate != null) {
                        item(key = "notif_update_card") {
                            UpdateAvailableNotificationCard(
                                release = availableUpdate,
                                installState = appUpdateInstallState,
                                onStartInAppUpdate = { onStartInAppUpdate(availableUpdate) },
                                onCancelInAppUpdate = onCancelInAppUpdate,
                                onOpenUnknownSourcesSettings = onOpenUnknownSourcesSettings,
                                onDownloadFallback = { onDownloadAppUpdate(availableUpdate.apkDownloadUrl) },
                                onViewRelease = { onOpenReleasePage(availableUpdate.releasePageUrl) }
                            )
                        }
                    }

                    if (tasks.isNotEmpty() && downloadDirectoryPath.isNotBlank()) {
                        item(key = "notif_downloads_dir") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("downloads_destination_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Downloads",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = downloadDirectoryPath,
                                            style = MonoNumericStyle,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    items(tasks, key = { "download_${it.id}" }) { task ->
                        if (task.status == DownloadStatus.COMPLETED) {
                            var dismissed by remember(task.id) { mutableStateOf(false) }
                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    if (value != SwipeToDismissBoxValue.Settled) {
                                        if (!dismissed) {
                                            dismissed = true
                                            onDeleteDownload(task.id)
                                        }
                                        true
                                    } else {
                                        false
                                    }
                                }
                            )
                            SwipeToDismissBox(
                                state = dismissState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem()
                                    .testTag("completed_download_swipe_${task.id}"),
                                backgroundContent = {
                                    val direction = dismissState.dismissDirection
                                    val bgColor = if (direction == SwipeToDismissBoxValue.Settled) {
                                        Color.Transparent
                                    } else {
                                        MaterialTheme.colorScheme.errorContainer
                                    }
                                    val alignment = if (direction == SwipeToDismissBoxValue.StartToEnd) {
                                        Alignment.CenterStart
                                    } else {
                                        Alignment.CenterEnd
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(bgColor)
                                            .padding(horizontal = 20.dp),
                                        contentAlignment = alignment
                                    ) {
                                        if (direction != SwipeToDismissBoxValue.Settled) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.DeleteOutline,
                                                    contentDescription = stringResource(R.string.action_remove),
                                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Text(
                                                    text = stringResource(R.string.action_remove),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onErrorContainer
                                                )
                                            }
                                        }
                                    }
                                }
                            ) {
                                DownloadTaskRow(
                                    task = task,
                                    onCancel = { onCancelDownload(task.id) },
                                    onRetry = { onRetryDownload(task) },
                                    onDelete = { onDeleteDownload(task.id) }
                                )
                            }
                        } else {
                            DownloadTaskRow(
                                task = task,
                                onCancel = { onCancelDownload(task.id) },
                                onRetry = { onRetryDownload(task) },
                                onDelete = { onDeleteDownload(task.id) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateAvailableNotificationCard(
    release: AppReleaseInfo,
    installState: com.example.data.update.AppUpdateInstallState,
    onStartInAppUpdate: () -> Unit,
    onCancelInAppUpdate: () -> Unit,
    onOpenUnknownSourcesSettings: () -> Unit,
    onDownloadFallback: () -> Unit,
    onViewRelease: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("notification_update_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "New version available",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (release.isBeta) {
                            BetaChannelPill(modifier = Modifier.testTag("notification_update_beta_pill"))
                        }
                    }
                    val sizeLabel = if (release.apkSizeBytes > 0L) {
                        " • " + formatApkSize(release.apkSizeBytes)
                    } else {
                        ""
                    }
                    Text(
                        text = "${release.displayVersion}$sizeLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = onViewRelease,
                    modifier = Modifier.testTag("notification_update_release_btn")
                ) {
                    Text("Notes")
                }
            }

            if (release.changelog.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    release.changelog.take(3).forEach { line ->
                        Text(
                            text = "• $line",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else if (release.releaseNotes.isNotBlank()) {
                Text(
                    text = release.releaseNotes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            InAppUpdateActionBlock(
                release = release,
                installState = installState,
                onStartUpdate = onStartInAppUpdate,
                onCancelUpdate = onCancelInAppUpdate,
                onOpenUnknownSourcesSettings = onOpenUnknownSourcesSettings,
                onOpenInBrowserFallback = onDownloadFallback
            )
        }
    }
}

internal fun formatApkSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
