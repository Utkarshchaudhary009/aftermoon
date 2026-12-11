package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.cloud.CloudPlaylist
import com.example.data.cloud.CloudSavedTrack
import com.example.data.cloud.CloudUserProfile
import com.example.data.local.CustomThemePreset
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackEntity
import com.example.data.sync.LocalSyncStatus
import com.example.data.sync.SyncPhase
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.TrackListSkeleton
import com.example.ui.viewmodel.UiLoadState
import kotlinx.coroutines.delay

internal fun formatRelativeSyncTime(epochMs: Long?, nowMs: Long): String {
    if (epochMs == null || epochMs <= 0L) return "Not synced yet"
    val diffSec = ((nowMs - epochMs).coerceAtLeast(0L)) / 1000L
    return when {
        diffSec < 45L -> "Just now"
        diffSec < 3600L -> "${diffSec / 60L}m ago"
        diffSec < 86_400L -> "${diffSec / 3600L}h ago"
        diffSec < 172_800L -> "Yesterday"
        else -> "${diffSec / 86_400L}d ago"
    }
}

private enum class CloudLibraryTab {
    READY_TO_RESTORE,
    ON_THIS_DEVICE
}

@Composable
fun CloudSyncHubScreen(
    isSignedIn: Boolean,
    userDisplayName: String,
    userEmail: String?,
    isOnline: Boolean,
    isUnmeteredWifi: Boolean,
    syncStatus: LocalSyncStatus,
    profileState: UiLoadState<CloudUserProfile?>,
    cloudPlaylistsState: UiLoadState<List<CloudPlaylist>>,
    cloudTracksState: UiLoadState<List<CloudSavedTrack>>,
    localTracks: List<TrackEntity>,
    localPlaylistCount: Int,
    customThemes: List<CustomThemePreset>,
    downloadTasks: List<DownloadTaskEntity>,
    autoRestoreCloudOnWifi: Boolean,
    isBackupBusy: Boolean,
    lastBackupStatus: String?,
    pendingBackupMissingCount: Int,
    onBack: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenInternetSettings: () -> Unit,
    onAutoRestoreCloudOnWifiChange: (Boolean) -> Unit,
    onRestoreCloudTrack: (CloudSavedTrack) -> Unit,
    onRestoreAllCloudTracks: (List<CloudSavedTrack>) -> Unit,
    onRemoveCloudTrack: (CloudSavedTrack) -> Unit,
    onExportLocalBackup: () -> Unit,
    onImportLocalBackup: () -> Unit,
    onRestoreMissingBackupTracks: () -> Unit,
    onDismissPendingBackupRestore: () -> Unit,
    onSignOut: () -> Unit
) {
    BackHandler(onBack = onBack)

    // Keep relative timestamps live every 30s without unnecessary recompositions
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val cloudTracks = (cloudTracksState as? UiLoadState.Success)?.data.orEmpty()

    val localKeySet = remember(localTracks) {
        localTracks.map { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }.toSet()
    }
    val localCatalogIds = remember(localTracks) {
        localTracks.mapNotNull { it.spotifyTrackId?.takeIf(String::isNotBlank) }.toSet()
    }
    val localCoverByKey = remember(localTracks) {
        localTracks.associate {
            "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" to it.coverArtPath
        }
    }

    val missingCloudTracks = remember(cloudTracks, localKeySet, localCatalogIds) {
        cloudTracks.filter { cloud ->
            val key = "${cloud.title.trim().lowercase()}|${cloud.artist.trim().lowercase()}"
            key !in localKeySet &&
                (cloud.itunesTrackId.isNullOrBlank() || cloud.itunesTrackId !in localCatalogIds)
        }.sortedByDescending { it.favorite }
    }
    val onDeviceCloudTracks = remember(cloudTracks, localKeySet, localCatalogIds) {
        cloudTracks.filter { cloud ->
            val key = "${cloud.title.trim().lowercase()}|${cloud.artist.trim().lowercase()}"
            key in localKeySet ||
                (!cloud.itunesTrackId.isNullOrBlank() && cloud.itunesTrackId in localCatalogIds)
        }.sortedByDescending { it.favorite }
    }

    val activeDownloadByKey = remember(downloadTasks) {
        downloadTasks
            .filter {
                it.status == DownloadStatus.QUEUED ||
                    it.status == DownloadStatus.RESOLVING ||
                    it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.TAGGING
            }
            .associateBy { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
    }
    val activeRestoringCount = remember(missingCloudTracks, activeDownloadByKey) {
        missingCloudTracks.count { cloud ->
            "${cloud.title.trim().lowercase()}|${cloud.artist.trim().lowercase()}" in activeDownloadByKey
        }
    }

    var selectedTabIndex by rememberSaveable {
        mutableIntStateOf(if (missingCloudTracks.isNotEmpty()) 0 else 1)
    }
    var showAllOnDevice by rememberSaveable { mutableStateOf(false) }

    val selectedTab = if (selectedTabIndex == 0) {
        CloudLibraryTab.READY_TO_RESTORE
    } else {
        CloudLibraryTab.ON_THIS_DEVICE
    }

    val visibleOnDeviceTracks = remember(onDeviceCloudTracks, showAllOnDevice) {
        if (showAllOnDevice || onDeviceCloudTracks.size <= 12) {
            onDeviceCloudTracks
        } else {
            onDeviceCloudTracks.take(12)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .testTag("cloud_sync_hub_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
        ) {
            // Minimal Apple-style Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("sync_hub_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.sync_hub_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                ConnectivityStatusPill(
                    isOnline = isOnline,
                    isUnmeteredWifi = isUnmeteredWifi
                )
                Spacer(Modifier.width(12.dp))
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // 1. HERO SYNC STATUS CARD (When Signed In)
                if (isSignedIn) {
                    item(key = "sync_hero") {
                        SyncHeroCard(
                            syncStatus = syncStatus,
                            isOnline = isOnline,
                            nowMs = nowMs,
                            onSyncNow = onSyncNow,
                            onOpenInternetSettings = onOpenInternetSettings
                        )
                    }

                    // 2. AUTO-RESTORE ON WI-FI CONTROL
                    item(key = "wifi_restore_toggle") {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onAutoRestoreCloudOnWifiChange(!autoRestoreCloudOnWifi) }
                                    .padding(horizontal = 18.dp, vertical = 14.dp)
                                    .testTag("sync_hub_wifi_restore_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Wifi,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.sync_hub_auto_restore_wifi),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = if (autoRestoreCloudOnWifi && isUnmeteredWifi) {
                                            "Connected to Wi-Fi • Missing songs download quietly"
                                        } else {
                                            stringResource(R.string.sync_hub_auto_restore_wifi_desc)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Switch(
                                    checked = autoRestoreCloudOnWifi,
                                    onCheckedChange = onAutoRestoreCloudOnWifiChange,
                                    modifier = Modifier.testTag("sync_hub_wifi_restore_switch")
                                )
                            }
                        }
                    }

                    // 3. CLOUD RESTORE STUDIO (Zero-Confusion, Pure Library Architecture)
                    item(key = "cloud_library_header") {
                        HubSectionLabel(title = stringResource(R.string.sync_hub_cloud_library_section))
                        Spacer(Modifier.height(10.dp))

                        // Apple-style Segmented Control
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                SegmentedTabPill(
                                    label = "Ready to Restore (${missingCloudTracks.size})",
                                    selected = selectedTab == CloudLibraryTab.READY_TO_RESTORE,
                                    onClick = { selectedTabIndex = 0 },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("sync_hub_tab_restore")
                                )
                                SegmentedTabPill(
                                    label = "On This Device (${onDeviceCloudTracks.size})",
                                    selected = selectedTab == CloudLibraryTab.ON_THIS_DEVICE,
                                    onClick = { selectedTabIndex = 1 },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("sync_hub_tab_on_device")
                                )
                            }
                        }
                    }

                    if (cloudTracksState is UiLoadState.Loading && cloudTracks.isEmpty()) {
                        item(key = "cloud_tracks_loading") {
                            TrackListSkeleton(
                                count = 4,
                                artworkSize = 44.dp,
                                artworkCornerRadius = 10.dp,
                                horizontalPadding = 0.dp
                            )
                        }
                    } else if (selectedTab == CloudLibraryTab.READY_TO_RESTORE) {
                        if (missingCloudTracks.isEmpty()) {
                            item(key = "all_downloaded_empty") {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 26.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(34.dp)
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            text = "All Cloud Songs Are on This Phone",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            textAlign = TextAlign.Center
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "Every backed-up track is downloaded and ready for instant offline playback in your Library.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        } else {
                            item(key = "restore_all_banner") {
                                Button(
                                    onClick = { onRestoreAllCloudTracks(missingCloudTracks) },
                                    enabled = isOnline && activeRestoringCount < missingCloudTracks.size,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("sync_hub_restore_all_btn")
                                ) {
                                    if (activeRestoringCount > 0) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Downloading $activeRestoringCount of ${missingCloudTracks.size}...",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    } else {
                                        Icon(Icons.Filled.CloudDownload, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = if (isOnline) {
                                                "Restore All ${missingCloudTracks.size} Song${if (missingCloudTracks.size == 1) "" else "s"}"
                                            } else {
                                                "Connect to Internet to Restore"
                                            },
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                            }

                            items(
                                items = missingCloudTracks,
                                key = { "missing_${it.id}_${it.title}_${it.artist}" }
                            ) { cloudTrack ->
                                val trackKey = "${cloudTrack.title.trim().lowercase()}|${cloudTrack.artist.trim().lowercase()}"
                                val activeTask = activeDownloadByKey[trackKey]
                                CloudRestoreTrackRow(
                                    cloudTrack = cloudTrack,
                                    localCoverPath = null,
                                    isOnDevice = false,
                                    activeDownload = activeTask,
                                    isOnline = isOnline,
                                    onRestore = { onRestoreCloudTrack(cloudTrack) },
                                    onRemoveFromCloud = { onRemoveCloudTrack(cloudTrack) }
                                )
                            }
                        }
                    } else {
                        if (onDeviceCloudTracks.isEmpty()) {
                            item(key = "on_device_empty") {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = "No Synced Songs on This Device Yet",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "Tap Sync Now above to back up your downloaded songs, or restore from the Ready to Restore tab.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        } else {
                            items(
                                items = visibleOnDeviceTracks,
                                key = { "device_${it.id}_${it.title}_${it.artist}" }
                            ) { cloudTrack ->
                                val trackKey = "${cloudTrack.title.trim().lowercase()}|${cloudTrack.artist.trim().lowercase()}"
                                CloudRestoreTrackRow(
                                    cloudTrack = cloudTrack,
                                    localCoverPath = localCoverByKey[trackKey],
                                    isOnDevice = true,
                                    activeDownload = null,
                                    isOnline = isOnline,
                                    onRestore = {},
                                    onRemoveFromCloud = { onRemoveCloudTrack(cloudTrack) }
                                )
                            }

                            if (onDeviceCloudTracks.size > 12) {
                                item(key = "toggle_show_all_on_device") {
                                    TextButton(
                                        onClick = { showAllOnDevice = !showAllOnDevice },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = if (showAllOnDevice) {
                                                "Show Less"
                                            } else {
                                                "Show All ${onDeviceCloudTracks.size} Synced Songs"
                                            },
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. OFFLINE BACKUP & RESTORE FILE (Always Available, Even Signed Out)
                item(key = "offline_backup_file") {
                    HubSectionLabel(title = stringResource(R.string.settings_backup_section))
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sync_hub_local_backup_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Backup,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_backup_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(R.string.settings_backup_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (!lastBackupStatus.isNullOrBlank()) {
                                Text(
                                    text = lastBackupStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.testTag("sync_hub_backup_status")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = onExportLocalBackup,
                                    enabled = !isBackupBusy,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .testTag("settings_export_backup_btn")
                                ) {
                                    if (isBackupBusy) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(Icons.Filled.Backup, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.settings_backup_export),
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                FilledTonalButton(
                                    onClick = onImportLocalBackup,
                                    enabled = !isBackupBusy,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surface,
                                        contentColor = MaterialTheme.colorScheme.onSurface
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .testTag("settings_import_backup_btn")
                                ) {
                                    Icon(Icons.Filled.Restore, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.settings_backup_import),
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (pendingBackupMissingCount > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilledTonalButton(
                                        onClick = onRestoreMissingBackupTracks,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .testTag("settings_restore_backup_tracks_btn")
                                    ) {
                                        Icon(Icons.Filled.Download, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(
                                                R.string.settings_backup_redownload_missing,
                                                pendingBackupMissingCount
                                            ),
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = onDismissPendingBackupRestore,
                                        modifier = Modifier.testTag("settings_dismiss_backup_restore_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = stringResource(R.string.cd_dismiss_backup_restore),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncHeroCard(
    syncStatus: LocalSyncStatus,
    isOnline: Boolean,
    nowMs: Long,
    onSyncNow: () -> Unit,
    onOpenInternetSettings: () -> Unit
) {
    val effectivePhase = when {
        syncStatus.isSyncing -> syncStatus.phase
        !isOnline -> SyncPhase.WAITING_FOR_NETWORK
        else -> syncStatus.phase
    }

    val accentColor by animateColorAsState(
        targetValue = when (effectivePhase) {
            SyncPhase.ERROR -> MaterialTheme.colorScheme.error
            SyncPhase.WAITING_FOR_NETWORK -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(350),
        label = "syncHeroAccent"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "syncOrbAnim")
    val sweepAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "syncOrbSweep"
    )
    val calmPulse by infiniteTransition.animateFloat(
        initialValue = 0.10f,
        targetValue = 0.22f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "syncOrbPulse"
    )

    val animatedProgress by animateFloatAsState(
        targetValue = if (syncStatus.progressTotal > 0) {
            (syncStatus.progressCurrent.toFloat() / syncStatus.progressTotal.toFloat()).coerceIn(0.12f, 1f)
        } else {
            0.25f
        },
        animationSpec = tween(420, easing = FastOutSlowInEasing),
        label = "syncProgressFraction"
    )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sync_hub_hero_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Tactile Animated Sync Orb
            Box(
                modifier = Modifier.size(82.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokePx = 3.dp.toPx()
                    val diameter = size.minDimension - strokePx
                    val topLeft = Offset(strokePx / 2f, strokePx / 2f)

                    // Soft ambient halo
                    drawCircle(
                        color = accentColor.copy(alpha = if (syncStatus.isSyncing) 0.14f else calmPulse),
                        radius = size.minDimension / 2f
                    )

                    // Subtle base ring
                    drawArc(
                        color = accentColor.copy(alpha = 0.18f),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = Size(diameter, diameter),
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )

                    // Active sweeping arc while syncing
                    if (syncStatus.isSyncing) {
                        drawArc(
                            color = accentColor,
                            startAngle = sweepAngle,
                            sweepAngle = 110f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = Size(diameter, diameter),
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    } else if (effectivePhase == SyncPhase.UP_TO_DATE) {
                        drawArc(
                            color = accentColor.copy(alpha = 0.72f),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = Size(diameter, diameter),
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.size(62.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val heroIcon = when {
                            syncStatus.isSyncing -> Icons.Filled.CloudSync
                            effectivePhase == SyncPhase.WAITING_FOR_NETWORK -> Icons.Filled.CloudOff
                            effectivePhase == SyncPhase.ERROR -> Icons.Filled.SyncProblem
                            else -> Icons.Filled.CloudDone
                        }
                        Icon(
                            imageVector = heroIcon,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            AnimatedContent(
                targetState = syncStatus.statusHeadline,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                label = "syncHeadline"
            ) { headline ->
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(4.dp))

            val subline = when {
                syncStatus.isSyncing && syncStatus.statusDetail.isNotBlank() -> syncStatus.statusDetail
                effectivePhase == SyncPhase.WAITING_FOR_NETWORK ->
                    syncStatus.statusDetail.ifBlank { "Changes are safe on your phone and will sync automatically" }
                effectivePhase == SyncPhase.ERROR ->
                    syncStatus.statusDetail.ifBlank { "Some items couldn't sync. Check your connection and retry." }
                syncStatus.lastSyncEpochMs != null -> {
                    val rel = formatRelativeSyncTime(syncStatus.lastSyncEpochMs, nowMs)
                    val extra = syncStatus.statusDetail.takeIf { it.isNotBlank() && it != "All changes up to date" }
                    if (extra != null) "Updated $rel • $extra" else "Updated $rel"
                }
                else -> "Songs, playlists, themes, and listening insights stay in sync"
            }

            Text(
                text = subline,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            if (syncStatus.isSyncing) {
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape),
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.16f)
                )
            }

            Spacer(Modifier.height(18.dp))

            Button(
                onClick = if (isOnline) onSyncNow else onOpenInternetSettings,
                enabled = !syncStatus.isSyncing,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isOnline) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (isOnline) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("sync_hub_sync_now_btn")
            ) {
                when {
                    syncStatus.isSyncing -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Syncing...", style = MaterialTheme.typography.labelLarge)
                    }

                    !isOnline -> {
                        Icon(Icons.Filled.CloudOff, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Open Internet Settings", style = MaterialTheme.typography.labelLarge)
                    }

                    effectivePhase == SyncPhase.ERROR -> {
                        Icon(Icons.Filled.CloudSync, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Retry Sync", style = MaterialTheme.typography.labelLarge)
                    }

                    else -> {
                        Icon(Icons.Filled.CloudSync, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Sync Now", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectivityStatusPill(
    isOnline: Boolean,
    isUnmeteredWifi: Boolean
) {
    val pillColor = if (isOnline) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val textColor = if (isOnline) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = CircleShape,
        color = pillColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(textColor)
            )
            Text(
                text = when {
                    !isOnline -> "Offline"
                    isUnmeteredWifi -> "Wi-Fi"
                    else -> "Online"
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = textColor
            )
        }
    }
}

@Composable
private fun SegmentedTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(11.dp),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        tonalElevation = if (selected) 1.dp else 0.dp,
        modifier = modifier.height(38.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CloudRestoreTrackRow(
    cloudTrack: CloudSavedTrack,
    localCoverPath: String?,
    isOnDevice: Boolean,
    activeDownload: DownloadTaskEntity?,
    isOnline: Boolean,
    onRestore: () -> Unit,
    onRemoveFromCloud: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumArtwork(
                localPath = localCoverPath,
                remoteUrl = cloudTrack.coverUrl,
                size = 46.dp,
                cornerRadius = 10.dp,
                fallbackSeed = cloudTrack.title
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = cloudTrack.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (cloudTrack.favorite) {
                        Icon(
                            imageVector = Icons.Filled.Favorite,
                            contentDescription = "Favorite",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                val metaLine = buildString {
                    append(cloudTrack.artist)
                    if (activeDownload != null) {
                        append(" • ")
                        append(
                            when (activeDownload.status) {
                                DownloadStatus.QUEUED -> "Queued"
                                DownloadStatus.RESOLVING -> "Preparing..."
                                DownloadStatus.TAGGING -> "Saving..."
                                else -> "${activeDownload.progressPercent}%"
                            }
                        )
                    } else if (cloudTrack.playCount > 0L) {
                        append(" • ${cloudTrack.playCount} play${if (cloudTrack.playCount == 1L) "" else "s"}")
                    }
                }
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(8.dp))

            when {
                isOnDevice -> {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "On this device",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }

                activeDownload != null -> {
                    Box(
                        modifier = Modifier.size(36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (activeDownload.progressPercent > 0) {
                            CircularProgressIndicator(
                                progress = { (activeDownload.progressPercent / 100f).coerceIn(0.05f, 1f) },
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                else -> {
                    Surface(
                        onClick = onRestore,
                        enabled = isOnline,
                        shape = CircleShape,
                        color = if (isOnline) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("restore_cloud_track_${cloudTrack.id}")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = "Download to Library",
                                tint = if (isOnline) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "More options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    if (!isOnDevice && activeDownload == null) {
                        DropdownMenuItem(
                            text = { Text("Download to Library") },
                            leadingIcon = { Icon(Icons.Filled.Download, null) },
                            enabled = isOnline,
                            onClick = {
                                menuExpanded = false
                                onRestore()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Remove from Cloud Backup") },
                        leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) },
                        onClick = {
                            menuExpanded = false
                            onRemoveFromCloud()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HubSectionLabel(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
