package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.BuildConfig
import com.example.R
import com.example.data.cloud.CloudPlaylist
import com.example.data.cloud.CloudSavedTrack
import com.example.data.cloud.CloudUserProfile
import com.example.data.discovery.ListeningInsightsSnapshot
import com.example.data.discovery.UserTasteProfile
import com.example.data.local.AppThemeMode
import com.example.data.local.AutoDownloadMode
import com.example.data.local.CustomThemePreset
import com.example.data.local.TrackEntity
import com.example.data.update.AppUpdateState
import com.example.playback.AudioOutputUiState
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.auth.readApkSigningInfo
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.ArtworkTier
import com.example.ui.components.AudioOutputBottomSheet
import com.example.ui.components.CloudStatsSkeleton
import com.example.ui.components.PlaybackSpeedBottomSheet
import com.example.ui.components.SleepTimerBottomSheet
import com.example.ui.components.ThemeStudioBottomSheet
import com.example.ui.components.TrackListSkeleton
import com.example.ui.components.audioOutputIcon
import com.example.ui.components.formatApkSize
import com.example.ui.components.formatDuration
import com.example.ui.components.formatPlaybackSpeed
import com.example.ui.components.formatSleepCountdown
import com.example.ui.theme.AvatarGradientEnd
import com.example.ui.theme.AvatarGradientMid
import com.example.ui.theme.AvatarGradientStart
import com.example.ui.theme.MonoNumericStyle
import com.example.ui.theme.buildCustomColorScheme
import com.example.ui.viewmodel.UiLoadState
import com.example.util.AppMemorySnapshot
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun GradientAvatarCircle(
    size: Dp,
    initial: String?,
    modifier: Modifier = Modifier
) {
    val brush = remember {
        Brush.linearGradient(
            colors = listOf(AvatarGradientStart, AvatarGradientMid, AvatarGradientEnd)
        )
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(brush),
        contentAlignment = Alignment.Center
    ) {
        if (!initial.isNullOrBlank()) {
            Text(
                text = initial,
                style = if (size >= 44.dp) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.labelLarge
                },
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        } else {
            // Luminous minimalist inner sheen when signed out
            Box(
                modifier = Modifier
                    .size(size * 0.44f)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.24f))
            )
        }
    }
}

@Composable
fun SettingsScreen(
    isSignedIn: Boolean,
    userDisplayName: String,
    userEmail: String?,
    profileState: UiLoadState<CloudUserProfile?>,
    cloudPlaylistsState: UiLoadState<List<CloudPlaylist>>,
    cloudTracksState: UiLoadState<List<CloudSavedTrack>>,
    localTracks: List<TrackEntity>,
    localPlaylistCount: Int,
    isSyncing: Boolean,
    syncSummary: String?,
    themeMode: AppThemeMode,
    playbackSpeed: Float = 1.0f,
    sleepTimerRemainingMs: Long?,
    sleepTimerTotalMs: Long? = null,
    sleepTimerEndOfTrack: Boolean = false,
    currentTrackTitle: String? = null,
    gaplessPlayback: Boolean,
    crossfadeSeconds: Int,
    autoDownloadMode: AutoDownloadMode,
    downloadDirectoryPath: String,
    filterLocalRecordings: Boolean,
    minTrackDurationSeconds: Int,
    imageCacheSizeLabel: String,
    memorySnapshot: AppMemorySnapshot,
    tasteProfile: UserTasteProfile,
    autoCheckAppUpdates: Boolean,
    appUpdateState: AppUpdateState,
    onBack: () -> Unit,
    onSyncNow: () -> Unit,
    onRestoreCloudTrack: (CloudSavedTrack) -> Unit,
    onRestoreAllCloudTracks: (List<CloudSavedTrack>) -> Unit,
    onSignOut: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onEditTasteArtists: () -> Unit,
    onResetTasteHistory: () -> Unit,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onChangeSpeed: (Float) -> Unit = {},
    onSetSleepTimer: (Int?) -> Unit,
    onAdjustSleepTimer: (Int) -> Unit = {},
    onSetSleepTimerEndOfTrack: (Boolean) -> Unit = {},
    onGaplessPlaybackChange: (Boolean) -> Unit,
    onCrossfadeSecondsChange: (Int) -> Unit,
    onAutoDownloadModeChange: (AutoDownloadMode) -> Unit,
    onFilterLocalRecordingsChange: (Boolean) -> Unit,
    onMinTrackDurationChange: (Int) -> Unit,
    onCleanupRecordings: () -> Unit,
    onClearImageCache: () -> Unit,
    onRefreshMemory: () -> Unit,
    onTrimMemoryCaches: () -> Unit,
    onScanDeviceAudio: () -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onAutoCheckAppUpdatesChange: (Boolean) -> Unit,
    onCheckForAppUpdate: () -> Unit,
    onOpenUpdateDownloadUrl: (String) -> Unit,
    activeCustomThemeId: String? = null,
    customThemes: List<CustomThemePreset> = emptyList(),
    listeningInsights: ListeningInsightsSnapshot = ListeningInsightsSnapshot(),
    audioOutputState: AudioOutputUiState = AudioOutputUiState(),
    rememberBluetoothVolume: Boolean = false,
    pauseOnHeadsetDisconnect: Boolean = true,
    onOpenListeningInsights: () -> Unit = {},
    onSelectCustomTheme: (String?) -> Unit = {},
    onSaveCustomTheme: (CustomThemePreset) -> Unit = {},
    onDeleteCustomTheme: (String) -> Unit = {},
    onSetAudioVolumePercent: (Int) -> Unit = {},
    onToggleAudioMute: () -> Unit = {},
    onRememberBluetoothVolumeChange: (Boolean) -> Unit = {},
    onPauseOnHeadsetDisconnectChange: (Boolean) -> Unit = {},
    onBluetoothPermissionResult: () -> Unit = {},
    isBackupBusy: Boolean = false,
    lastBackupStatus: String? = null,
    pendingBackupMissingCount: Int = 0,
    onExportLocalBackup: () -> Unit = {},
    onImportLocalBackup: () -> Unit = {},
    onRestoreMissingBackupTracks: () -> Unit = {},
    onDismissPendingBackupRestore: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showThemeStudioSheet by remember { mutableStateOf(false) }
    var editingCustomTheme by remember { mutableStateOf<CustomThemePreset?>(null) }
    var showAudioOutputSheet by remember { mutableStateOf(false) }
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var isSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    var authHint by remember { mutableStateOf<String?>(null) }
    var showSignInTroubleshoot by rememberSaveable { mutableStateOf(false) }
    var copiedStampKey by remember { mutableStateOf<String?>(null) }
    val clipboardManager = LocalClipboardManager.current
    val apkSigningInfo = remember(context) { readApkSigningInfo(context) }
    var showCloudLibrary by rememberSaveable { mutableStateOf(false) }
    var showAdvancedLibraryTools by rememberSaveable { mutableStateOf(false) }

    val profile = (profileState as? UiLoadState.Success)?.data
    val cloudPlaylists = (cloudPlaylistsState as? UiLoadState.Success)?.data.orEmpty()
    val cloudTracks = (cloudTracksState as? UiLoadState.Success)?.data.orEmpty()
    val syncError = (cloudTracksState as? UiLoadState.Error)?.message
        ?: (cloudPlaylistsState as? UiLoadState.Error)?.message
        ?: (profileState as? UiLoadState.Error)?.message

    val localKeySet = remember(localTracks) {
        localTracks.map { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }.toSet()
    }
    val localItunesIds = remember(localTracks) {
        localTracks.mapNotNull { it.spotifyTrackId }.toSet()
    }

    val avatarInitial = remember(isSignedIn, userDisplayName) {
        if (isSignedIn) {
            userDisplayName.trim().firstOrNull()?.uppercaseChar()?.toString()
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .testTag("settings_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
        ) {
            // Minimal Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("settings_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // 1. TOP ACCOUNT CARD — Sign In button OR Signed-In User Name & Cloud Sync
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_account_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                GradientAvatarCircle(
                                    size = 52.dp,
                                    initial = avatarInitial
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isSignedIn) {
                                            userDisplayName.ifBlank { "afterlife listener" }
                                        } else {
                                            "Sign in to afterlife"
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("settings_account_name")
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = if (isSignedIn) {
                                            userEmail ?: "Cloud Sync Active"
                                        } else {
                                            "${localTracks.size} songs • $localPlaylistCount playlists on device"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(Modifier.height(16.dp))

                            if (!isSignedIn) {
                                Button(
                                    onClick = {
                                        authError = null
                                        authHint = null
                                        isSigningIn = true
                                        onGoogleSignInClicked(
                                            context = context,
                                            credentialManager = credentialManager,
                                            onAuthSuccess = {
                                                isSigningIn = false
                                                authHint = null
                                                showSignInTroubleshoot = false
                                            },
                                            onAuthError = { msg ->
                                                isSigningIn = false
                                                authError = msg
                                            },
                                            scope = scope,
                                            onAuthCancelled = { diagnosticHint ->
                                                isSigningIn = false
                                                if (!diagnosticHint.isNullOrBlank()) {
                                                    authHint = diagnosticHint
                                                    showSignInTroubleshoot = true
                                                }
                                            }
                                        )
                                    },
                                    enabled = !isSigningIn,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("settings_google_sign_in_btn")
                                ) {
                                    if (isSigningIn) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(Icons.Filled.CloudDone, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Sign in with Google",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }

                                if (!authError.isNullOrBlank()) {
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = authError!!,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                if (!authHint.isNullOrBlank()) {
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = authHint!!,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("settings_signin_hint")
                                    )
                                }

                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { showSignInTroubleshoot = !showSignInTroubleshoot }
                                        .padding(vertical = 8.dp, horizontal = 4.dp)
                                        .testTag("settings_signin_troubleshoot_toggle"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_signin_troubleshoot),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Icon(
                                        imageVector = if (showSignInTroubleshoot) {
                                            Icons.Filled.KeyboardArrowUp
                                        } else {
                                            Icons.Filled.KeyboardArrowDown
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                if (showSignInTroubleshoot) {
                                    Spacer(Modifier.height(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("settings_signin_troubleshoot_card")
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.settings_signin_troubleshoot_title),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = stringResource(R.string.settings_signin_troubleshoot_body),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )

                                            SigningFingerprintRow(
                                                label = "SHA-1",
                                                value = apkSigningInfo.sha1,
                                                isCopied = copiedStampKey == "SHA-1",
                                                testTag = "settings_copy_sha1_btn",
                                                onCopy = {
                                                    clipboardManager.setText(AnnotatedString(apkSigningInfo.sha1))
                                                    copiedStampKey = "SHA-1"
                                                }
                                            )

                                            SigningFingerprintRow(
                                                label = "SHA-256",
                                                value = apkSigningInfo.sha256,
                                                isCopied = copiedStampKey == "SHA-256",
                                                testTag = "settings_copy_sha256_btn",
                                                onCopy = {
                                                    clipboardManager.setText(AnnotatedString(apkSigningInfo.sha256))
                                                    copiedStampKey = "SHA-256"
                                                }
                                            )

                                            FilledTonalButton(
                                                onClick = {
                                                    onOpenUpdateDownloadUrl(
                                                        "https://console.firebase.google.com/project/gen-lang-client-0029498447/settings/general"
                                                    )
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(44.dp)
                                                    .testTag("settings_open_firebase_console_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = stringResource(R.string.settings_signin_open_firebase),
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                val isCloudInitialLoading =
                                    profileState is UiLoadState.Loading &&
                                        cloudPlaylistsState is UiLoadState.Loading &&
                                        cloudTracksState is UiLoadState.Loading
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (isCloudInitialLoading) {
                                        CloudStatsSkeleton()
                                    } else {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 10.dp, horizontal = 12.dp),
                                            horizontalArrangement = Arrangement.SpaceEvenly
                                        ) {
                                            SettingsStatItem("Plays", (profile?.totalPlays ?: 0L).toString())
                                            SettingsStatItem("Playlists", cloudPlaylists.size.toString())
                                            SettingsStatItem("Backed Up", cloudTracks.size.toString())
                                        }
                                    }
                                }

                                if (!syncSummary.isNullOrBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = syncSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (!syncError.isNullOrBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = syncError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                                Spacer(Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = onSyncNow,
                                        enabled = !isSyncing,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .testTag("settings_sync_now_btn")
                                    ) {
                                        if (isSyncing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Icon(Icons.Filled.CloudSync, null, Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Sync Now", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }

                                    FilledTonalButton(
                                        onClick = onSignOut,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = MaterialTheme.colorScheme.surface,
                                            contentColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        modifier = Modifier
                                            .height(44.dp)
                                            .testTag("settings_sign_out_btn")
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.Logout, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Sign Out", style = MaterialTheme.typography.labelLarge)
                                    }
                                }

                                if (cloudTracksState is UiLoadState.Loading && cloudTracks.isEmpty()) {
                                    Spacer(Modifier.height(12.dp))
                                    TrackListSkeleton(
                                        count = 3,
                                        artworkSize = 42.dp,
                                        artworkCornerRadius = 9.dp,
                                        horizontalPadding = 2.dp
                                    )
                                } else if (cloudTracks.isNotEmpty()) {
                                    val missingCloudCount = remember(cloudTracks, localKeySet, localItunesIds) {
                                        cloudTracks.count { cloud ->
                                            val key = "${cloud.title.trim().lowercase()}|${cloud.artist.trim().lowercase()}"
                                            key !in localKeySet &&
                                                (cloud.itunesTrackId.isNullOrBlank() ||
                                                    cloud.itunesTrackId !in localItunesIds)
                                        }
                                    }
                                    if (missingCloudCount > 0) {
                                        Spacer(Modifier.height(10.dp))
                                        FilledTonalButton(
                                            onClick = { onRestoreAllCloudTracks(cloudTracks) },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(44.dp)
                                                .testTag("settings_restore_all_btn")
                                        ) {
                                            Icon(Icons.Filled.Download, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(
                                                    R.string.settings_cloud_restore_missing,
                                                    missingCloudCount
                                                ),
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { showCloudLibrary = !showCloudLibrary }
                                            .padding(vertical = 6.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Cloud Library (${cloudTracks.size})",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Icon(
                                            imageVector = if (showCloudLibrary) {
                                                Icons.Filled.KeyboardArrowUp
                                            } else {
                                                Icons.Filled.KeyboardArrowDown
                                            },
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (showCloudLibrary) {
                                        Spacer(Modifier.height(8.dp))
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            cloudTracks.forEach { cloudTrack ->
                                                val key = "${cloudTrack.title.trim().lowercase()}|${cloudTrack.artist.trim().lowercase()}"
                                                val isOnDevice = key in localKeySet ||
                                                    (!cloudTrack.itunesTrackId.isNullOrBlank() &&
                                                        cloudTrack.itunesTrackId in localItunesIds)
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    AlbumArtwork(
                                                        localPath = null,
                                                        remoteUrl = cloudTrack.coverUrl,
                                                        size = 38.dp,
                                                        cornerRadius = 9.dp,
                                                        fallbackSeed = cloudTrack.title
                                                    )
                                                    Spacer(Modifier.width(10.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = cloudTrack.title,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = cloudTrack.artist,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    if (isOnDevice) {
                                                        Icon(
                                                            imageVector = Icons.Filled.Check,
                                                            contentDescription = "On this device",
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    } else {
                                                        Surface(
                                                            onClick = { onRestoreCloudTrack(cloudTrack) },
                                                            shape = CircleShape,
                                                            color = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier
                                                                .size(34.dp)
                                                                .testTag("restore_cloud_track_${cloudTrack.id}")
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Icon(
                                                                    imageVector = Icons.Filled.Download,
                                                                    contentDescription = "Restore to phone",
                                                                    tint = MaterialTheme.colorScheme.onPrimary,
                                                                    modifier = Modifier.size(16.dp)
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
                    }
                }

                // 1B. OFFLINE BACKUP & RESTORE — Zero-Permission 1-Tap Export & Import
                item(key = "settings_local_backup") {
                    SettingsSectionHeader(title = stringResource(R.string.settings_backup_section))
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_local_backup_card")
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
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.Backup,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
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
                                    modifier = Modifier.testTag("settings_backup_status")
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

                // 2. YOUR TASTE PROFILE — Compact Gateway Card -> Full Visual Listening Insights Page
                item(key = "settings_taste_profile") {
                    SettingsSectionHeader(title = "Your Taste Profile")
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        onClick = onOpenListeningInsights,
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_taste_profile_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.AutoAwesome,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = "Listening Insights",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (listeningInsights.hasData) {
                                                "${listeningInsights.formattedListenTime} · ${listeningInsights.peakTimeSlot.label}"
                                            } else {
                                                "Tap to view rhythm, top artists & plays"
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = "Open Listening Insights",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (listeningInsights.hasData) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    // Top 3 Artist Circles
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy((-8).dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        listeningInsights.topArtists.take(3).forEach { artist ->
                                            Surface(
                                                shape = CircleShape,
                                                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surfaceContainer),
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                AlbumArtwork(
                                                    localPath = artist.coverArtHint,
                                                    size = 34.dp,
                                                    cornerRadius = 17.dp,
                                                    tier = ArtworkTier.THUMBNAIL,
                                                    fallbackSeed = artist.name
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (listeningInsights.currentStreakDays > 0) {
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.surface
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.LocalFireDepartment,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                    Text(
                                                        text = "${listeningInsights.currentStreakDays}d",
                                                        style = MonoNumericStyle.copy(fontWeight = FontWeight.Bold),
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                            }
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Text(
                                                text = "${listeningInsights.completionRatePercent}% finished",
                                                style = MonoNumericStyle.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }

                                // Live 24-Hour Mini Sparkline Visual Tease
                                MiniHourlySparkline(
                                    hourlyMinutes = listeningInsights.hourlyMinutes,
                                    peakHour = listeningInsights.peakHour,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(28.dp)
                                )
                            }
                        }
                    }
                }

                // 3. APPEARANCE — Built-In Themes + Custom Theme Studio Gallery
                item(key = "settings_appearance") {
                    SettingsSectionHeader(title = stringResource(R.string.settings_appearance))
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Filled.Palette,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = stringResource(R.string.settings_theme),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                TextButton(
                                    onClick = {
                                        editingCustomTheme = null
                                        showThemeStudioSheet = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier.testTag("settings_create_theme_btn")
                                ) {
                                    Icon(Icons.Filled.Add, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Create", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val options = listOf(
                                    AppThemeMode.LIGHT to "Light",
                                    AppThemeMode.DARK to "Dark",
                                    AppThemeMode.AMOLED to "Black",
                                    AppThemeMode.SYSTEM to "System"
                                )
                                options.forEach { (mode, label) ->
                                    val selected = activeCustomThemeId == null && themeMode == mode
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { onThemeModeChange(mode) }
                                            .testTag("theme_mode_${mode.name.lowercase()}")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.onPrimary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            if (customThemes.isNotEmpty()) {
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = "CUSTOM THEMES",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(8.dp))

                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(customThemes, key = { it.id }) { preset ->
                                        val isSelected = activeCustomThemeId == preset.id
                                        val preview = remember(preset) { buildCustomColorScheme(preset) }
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = preview.background,
                                            border = BorderStroke(
                                                width = if (isSelected) 2.dp else 0.75.dp,
                                                color = if (isSelected) preview.primary else MaterialTheme.colorScheme.outlineVariant
                                            ),
                                            modifier = Modifier
                                                .width(126.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable { onSelectCustomTheme(preset.id) }
                                                .testTag("custom_theme_card_${preset.id}")
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(14.dp)
                                                                .clip(CircleShape)
                                                                .background(preview.primary)
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .size(14.dp)
                                                                .clip(CircleShape)
                                                                .background(preview.surfaceContainer)
                                                        )
                                                    }
                                                    Icon(
                                                        imageVector = Icons.Filled.Edit,
                                                        contentDescription = "Edit ${preset.name}",
                                                        tint = preview.onBackground.copy(alpha = 0.75f),
                                                        modifier = Modifier
                                                            .size(16.dp)
                                                            .clickable {
                                                                editingCustomTheme = preset
                                                                showThemeStudioSheet = true
                                                            }
                                                    )
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        text = preset.name,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = preview.onBackground,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    if (isSelected) {
                                                        Icon(
                                                            imageVector = Icons.Filled.Check,
                                                            contentDescription = "Active",
                                                            tint = preview.primary,
                                                            modifier = Modifier.size(15.dp)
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

                // 3.5 AUDIO OUTPUT & BLUETOOTH DEVICES
                item(key = "settings_audio_output") {
                    SettingsSectionHeader(title = "Audio Output & Devices")
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_audio_output_card")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showAudioOutputSheet = true }
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = if (audioOutputState.activeDevice.isExternal) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = audioOutputIcon(audioOutputState.activeDevice.type),
                                            contentDescription = null,
                                            tint = if (audioOutputState.activeDevice.isExternal) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = audioOutputState.activeDevice.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${audioOutputState.activeDevice.routeSubtitle} · Manage devices",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                audioOutputState.activeDevice.batteryPercent?.let { battery ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surface
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.BatteryStd,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = "$battery%",
                                                style = MonoNumericStyle.copy(fontWeight = FontWeight.Bold),
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(6.dp))
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = "Manage Audio Output",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = onToggleAudioMute,
                                    modifier = Modifier.testTag("settings_audio_mute_btn")
                                ) {
                                    Icon(
                                        imageVector = if (audioOutputState.isMuted) {
                                            Icons.AutoMirrored.Filled.VolumeOff
                                        } else {
                                            Icons.AutoMirrored.Filled.VolumeUp
                                        },
                                        contentDescription = if (audioOutputState.isMuted) "Unmute" else "Mute",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Slider(
                                    value = audioOutputState.volumePercent.toFloat(),
                                    onValueChange = { onSetAudioVolumePercent(it.roundToInt()) },
                                    valueRange = 0f..100f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = MaterialTheme.colorScheme.primary,
                                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_audio_volume_slider")
                                )
                                Text(
                                    text = "${audioOutputState.volumePercent}%",
                                    style = MonoNumericStyle.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                            }
                        }
                    }
                }

                // 3. PLAYBACK — Sleep Timer, Gapless Playback, Crossfade
                item {
                    SettingsSectionHeader(title = stringResource(R.string.settings_playback))
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Playback Speed
                            val isCustomSpeed = abs(playbackSpeed - 1.0f) > 0.01f
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showSpeedSheet = true }
                                    .padding(16.dp)
                                    .testTag("settings_playback_speed_row")
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = if (isCustomSpeed) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Filled.Speed,
                                                    contentDescription = null,
                                                    tint = if (isCustomSpeed) {
                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    },
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column {
                                            Text(
                                                text = "Playback Speed",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "Tap for fine control (0.5× – 2.0×)",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = if (isCustomSpeed) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            }
                                        ) {
                                            Text(
                                                text = formatPlaybackSpeed(playbackSpeed),
                                                style = MonoNumericStyle,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isCustomSpeed) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier
                                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                                    .testTag("settings_playback_speed_status")
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = "Open playback speed controls",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                Spacer(Modifier.height(12.dp))

                                val speedPresets = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(speedPresets) { preset ->
                                        val isActive = abs(playbackSpeed - preset) < 0.01f
                                        Surface(
                                            onClick = { onChangeSpeed(preset) },
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isActive) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            modifier = Modifier
                                                .height(40.dp)
                                                .testTag("settings_speed_${(preset * 100).roundToInt()}")
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = formatPlaybackSpeed(preset),
                                                    style = MonoNumericStyle,
                                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (isActive) {
                                                        MaterialTheme.colorScheme.onPrimary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )

                            // Sleep Timer
                            val isTimerRunning = sleepTimerRemainingMs != null || sleepTimerEndOfTrack
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showSleepTimerSheet = true }
                                    .padding(16.dp)
                                    .testTag("settings_sleep_timer_row")
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = if (isTimerRunning) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Filled.Bedtime,
                                                    contentDescription = null,
                                                    tint = if (isTimerRunning) {
                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    },
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column {
                                            Text(
                                                text = stringResource(R.string.settings_sleep_timer),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = when {
                                                    sleepTimerRemainingMs != null -> "Tap to adjust or view countdown"
                                                    sleepTimerEndOfTrack -> "Pauses when current song finishes"
                                                    else -> "Tap for custom timer or track end"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = if (isTimerRunning) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            }
                                        ) {
                                            Text(
                                                text = when {
                                                    sleepTimerRemainingMs != null -> formatSleepCountdown(sleepTimerRemainingMs)
                                                    sleepTimerEndOfTrack -> "Track end"
                                                    else -> "Off"
                                                },
                                                style = MonoNumericStyle,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isTimerRunning) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier
                                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                                    .testTag("settings_sleep_timer_status")
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = "Open sleep timer controls",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                if (sleepTimerRemainingMs != null) {
                                    val total = (sleepTimerTotalMs ?: sleepTimerRemainingMs).coerceAtLeast(1_000L)
                                    val progress = (sleepTimerRemainingMs.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                    Spacer(Modifier.height(10.dp))
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(CircleShape)
                                    )
                                }

                                Spacer(Modifier.height(12.dp))

                                val timerOptions = listOf<Pair<String, Int?>>(
                                    "Off" to null,
                                    "15m" to 15,
                                    "30m" to 30,
                                    "45m" to 45,
                                    "60m" to 60
                                )
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(timerOptions) { (label, mins) ->
                                        val isActiveOption = when {
                                            mins == null -> !isTimerRunning
                                            sleepTimerRemainingMs == null -> false
                                            else -> {
                                                val remainingMins = ((sleepTimerRemainingMs + 59_999L) / 60_000L).toInt()
                                                remainingMins in (mins - 14)..mins
                                            }
                                        }
                                        Surface(
                                            onClick = { onSetSleepTimer(mins) },
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isActiveOption) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            modifier = Modifier
                                                .height(40.dp)
                                                .testTag("sleep_timer_${mins ?: "off"}")
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = if (isActiveOption) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (isActiveOption) {
                                                        MaterialTheme.colorScheme.onPrimary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    item {
                                        Surface(
                                            onClick = { onSetSleepTimerEndOfTrack(!sleepTimerEndOfTrack) },
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (sleepTimerEndOfTrack) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            modifier = Modifier
                                                .height(40.dp)
                                                .testTag("sleep_timer_track_end")
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "Track end",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = if (sleepTimerEndOfTrack) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (sleepTimerEndOfTrack) {
                                                        MaterialTheme.colorScheme.onPrimary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )

                            // Gapless Playback
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onGaplessPlaybackChange(!gaplessPlayback) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_gapless),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_gapless_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Switch(
                                    checked = gaplessPlayback,
                                    onCheckedChange = onGaplessPlaybackChange,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                        checkedTrackColor = MaterialTheme.colorScheme.primary
                                    ),
                                    modifier = Modifier.testTag("settings_gapless_switch")
                                )
                            }

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )

                            // Crossfade
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Filled.Tune,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column {
                                            Text(
                                                text = stringResource(R.string.settings_crossfade),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = stringResource(R.string.settings_crossfade_subtitle),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (crossfadeSeconds == 0) "Off" else "${crossfadeSeconds}s",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (crossfadeSeconds > 0) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.testTag("settings_crossfade_value")
                                    )
                                }

                                Spacer(Modifier.height(6.dp))

                                Slider(
                                    value = crossfadeSeconds.toFloat(),
                                    onValueChange = { onCrossfadeSecondsChange(it.roundToInt()) },
                                    valueRange = 0f..12f,
                                    steps = 11,
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = MaterialTheme.colorScheme.primary,
                                        inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_crossfade_slider")
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Off",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "12s",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // 3.5 DOWNLOADS & DISCOVERY — Auto-Save Mode, Download Path & Recommendations Backend
                item(key = "settings_downloads_discovery") {
                    SettingsSectionHeader(title = "Downloads & Discovery")
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_downloads_discovery_card")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Auto-Save Streamed Songs (Default = Always)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Filled.Download,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Auto-Save Streamed Songs",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Automatically download streamed tracks for offline playback",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    AutoDownloadMode.entries.forEach { mode ->
                                        val selected = autoDownloadMode == mode
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { onAutoDownloadModeChange(mode) }
                                                .testTag("auto_download_mode_${mode.name.lowercase()}")
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = mode.label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                    color = if (selected) {
                                                        MaterialTheme.colorScheme.onPrimary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )

                            // Resolved Download Directory Path
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                                    .testTag("settings_download_folder_row")
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Filled.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = "Download Folder",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = downloadDirectoryPath,
                                        style = MonoNumericStyle,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Use \"Export to Public Music\" on any song or completed download to copy it into Music/AfterLife.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // 4. LIBRARY & STORAGE — Essential controls first, power-user tools cleanly expandable
                item {
                    SettingsSectionHeader(title = stringResource(R.string.settings_local_music))
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SettingsActionRow(
                                icon = Icons.Filled.Refresh,
                                title = stringResource(R.string.action_scan_device),
                                subtitle = stringResource(R.string.settings_supported_formats),
                                onClick = onScanDeviceAudio,
                                modifier = Modifier.testTag("settings_scan_device")
                            )

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )

                            SettingsActionRow(
                                icon = Icons.Filled.Image,
                                title = stringResource(R.string.settings_clear_image_cache),
                                subtitle = stringResource(
                                    R.string.settings_clear_image_cache_subtitle,
                                    imageCacheSizeLabel
                                ),
                                onClick = onClearImageCache,
                                modifier = Modifier.testTag("settings_clear_image_cache")
                            )

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showAdvancedLibraryTools = !showAdvancedLibraryTools }
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                                    .testTag("settings_advanced_tools_toggle"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Advanced Library Tools",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Icon(
                                    imageVector = if (showAdvancedLibraryTools) {
                                        Icons.Filled.KeyboardArrowUp
                                    } else {
                                        Icons.Filled.KeyboardArrowDown
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (showAdvancedLibraryTools) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )

                                // Filter Voice & Call Recordings Switch
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onFilterLocalRecordingsChange(!filterLocalRecordings) }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.MicOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.settings_filter_recordings),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = stringResource(R.string.settings_filter_recordings_subtitle),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Switch(
                                        checked = filterLocalRecordings,
                                        onCheckedChange = onFilterLocalRecordingsChange,
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                            checkedTrackColor = MaterialTheme.colorScheme.primary
                                        ),
                                        modifier = Modifier.testTag("settings_filter_recordings_switch")
                                    )
                                }

                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )

                                // Minimum Song Length Pills (Off / 15s / 30s / 60s)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.HourglassBottom,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Column {
                                                Text(
                                                    text = stringResource(R.string.settings_min_duration),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = stringResource(R.string.settings_min_duration_subtitle),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = if (minTrackDurationSeconds <= 0) "Off" else "${minTrackDurationSeconds}s",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (minTrackDurationSeconds > 0) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    val durationOptions = listOf(
                                        "Off" to 0,
                                        "15s" to 15,
                                        "30s" to 30,
                                        "60s" to 60
                                    )
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(durationOptions) { (label, secs) ->
                                            val isActiveOption = minTrackDurationSeconds == secs
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isActiveOption) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.surface
                                                },
                                                modifier = Modifier
                                                    .height(40.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable { onMinTrackDurationChange(secs) }
                                                    .testTag("min_duration_${secs}")
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 16.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = label,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = if (isActiveOption) {
                                                            MaterialTheme.colorScheme.onPrimary
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )

                                SettingsActionRow(
                                    icon = Icons.Filled.CleaningServices,
                                    title = stringResource(R.string.settings_cleanup_recordings),
                                    subtitle = stringResource(R.string.settings_cleanup_recordings_subtitle),
                                    onClick = onCleanupRecordings,
                                    modifier = Modifier.testTag("settings_cleanup_recordings")
                                )

                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )

                                SettingsActionRow(
                                    icon = Icons.Filled.AudioFile,
                                    title = stringResource(R.string.action_import_files),
                                    onClick = onImportFiles,
                                    modifier = Modifier.testTag("settings_import_files")
                                )

                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )

                                SettingsActionRow(
                                    icon = Icons.Filled.FolderOpen,
                                    title = stringResource(R.string.action_import_folder),
                                    onClick = onImportFolder,
                                    modifier = Modifier.testTag("settings_import_folder")
                                )
                            }
                        }
                    }
                }

                // 5. App Updates (GitHub Releases)
                item(key = "app_updates") {
                    SettingsSectionHeader(stringResource(R.string.settings_app_updates))
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_app_updates_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val currentBuildSummary = remember {
                                buildString {
                                    append("v${BuildConfig.VERSION_NAME}")
                                    if (BuildConfig.BUILD_RUN_NUMBER > 0) {
                                        append(" • Build #${BuildConfig.BUILD_RUN_NUMBER}")
                                    }
                                    if (BuildConfig.BUILD_COMMIT_SHA.isNotBlank()) {
                                        append(" (${BuildConfig.BUILD_COMMIT_SHA.take(7)})")
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SystemUpdate,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "GitHub Release Builds",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Installed: $currentBuildSummary",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Button(
                                onClick = onCheckForAppUpdate,
                                enabled = appUpdateState !is AppUpdateState.Checking,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .testTag("settings_check_updates_btn")
                            ) {
                                if (appUpdateState is AppUpdateState.Checking) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(Icons.Filled.Refresh, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.settings_check_updates),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Auto-check on launch",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Notify when a newer GitHub Actions APK is published",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Switch(
                                    checked = autoCheckAppUpdates,
                                    onCheckedChange = onAutoCheckAppUpdatesChange,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                        checkedTrackColor = MaterialTheme.colorScheme.primary
                                    ),
                                    modifier = Modifier.testTag("settings_auto_update_switch")
                                )
                            }

                            when (appUpdateState) {
                                is AppUpdateState.UpdateAvailable -> {
                                    val rel = appUpdateState.release
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
                                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = "Update ready: ${rel.displayVersion}",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            val meta = buildString {
                                                if (rel.apkSizeBytes > 0L) append(formatApkSize(rel.apkSizeBytes))
                                                if (rel.publishedAt.isNotBlank()) {
                                                    if (isNotEmpty()) append(" • ")
                                                    append(rel.publishedAt.take(10))
                                                }
                                            }
                                            if (meta.isNotBlank()) {
                                                Text(
                                                    text = meta,
                                                    style = MonoNumericStyle,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (rel.releaseNotes.isNotBlank()) {
                                                Text(
                                                    text = rel.releaseNotes,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 3,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Button(
                                                onClick = { onOpenUpdateDownloadUrl(rel.apkDownloadUrl) },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(44.dp)
                                                    .testTag("settings_download_update_btn")
                                            ) {
                                                Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(17.dp))
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = stringResource(R.string.settings_download_update),
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                            }
                                        }
                                    }
                                }

                                is AppUpdateState.UpToDate -> {
                                    Text(
                                        text = "Up to date${appUpdateState.checkedRelease?.displayVersion?.let { " ($it)" } ?: ""}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }

                                is AppUpdateState.Error -> {
                                    Text(
                                        text = appUpdateState.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                                else -> Unit
                            }
                        }
                    }
                }

                // 6. Live Memory Usage Card
                item(key = "memory_usage") {
                    SettingsSectionHeader("Memory Usage")
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_memory_card")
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
                                Icon(
                                    imageVector = Icons.Filled.Memory,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "App RAM: ${memorySnapshot.totalPssLabel}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Device: ${memorySnapshot.deviceRamLabel}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = onRefreshMemory,
                                    modifier = Modifier.testTag("settings_memory_refresh_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "Refresh memory usage",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Java Heap",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = memorySnapshot.javaHeapLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { memorySnapshot.heapUsageFraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape),
                                    color = if (memorySnapshot.heapUsageFraction > 0.8f) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    trackColor = MaterialTheme.colorScheme.surface
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp, horizontal = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    SettingsStatItem("Total PSS", memorySnapshot.totalPssLabel)
                                    SettingsStatItem("Native", memorySnapshot.nativeHeapLabel)
                                    SettingsStatItem("Art RAM", memorySnapshot.artworkRamLabel)
                                }
                            }

                            FilledTonalButton(
                                onClick = onTrimMemoryCaches,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .testTag("settings_trim_memory_btn")
                            ) {
                                Icon(Icons.Filled.CleaningServices, null, Modifier.size(17.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Trim Memory Caches", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSpeedSheet) {
        PlaybackSpeedBottomSheet(
            currentSpeed = playbackSpeed,
            onChangeSpeed = onChangeSpeed,
            onDismiss = { showSpeedSheet = false }
        )
    }

    if (showSleepTimerSheet) {
        SleepTimerBottomSheet(
            remainingMs = sleepTimerRemainingMs,
            totalMs = sleepTimerTotalMs,
            endOfTrackActive = sleepTimerEndOfTrack,
            currentTrackTitle = currentTrackTitle,
            onSetMinutes = onSetSleepTimer,
            onAdjustMinutes = onAdjustSleepTimer,
            onSetEndOfTrack = onSetSleepTimerEndOfTrack,
            onDismiss = { showSleepTimerSheet = false }
        )
    }

    if (showThemeStudioSheet) {
        ThemeStudioBottomSheet(
            editingTheme = editingCustomTheme,
            onSaveTheme = onSaveCustomTheme,
            onDeleteTheme = onDeleteCustomTheme,
            onDismiss = {
                showThemeStudioSheet = false
                editingCustomTheme = null
            }
        )
    }

    if (showAudioOutputSheet) {
        AudioOutputBottomSheet(
            audioState = audioOutputState,
            rememberBluetoothVolume = rememberBluetoothVolume,
            pauseOnDisconnect = pauseOnHeadsetDisconnect,
            onSetVolumePercent = onSetAudioVolumePercent,
            onToggleMute = onToggleAudioMute,
            onRememberBluetoothVolumeChange = onRememberBluetoothVolumeChange,
            onPauseOnDisconnectChange = onPauseOnHeadsetDisconnectChange,
            onPermissionResult = onBluetoothPermissionResult,
            onDismiss = { showAudioOutputSheet = false }
        )
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp)
    )
}

@Composable
private fun SettingsStatItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SigningFingerprintRow(
    label: String,
    value: String,
    isCopied: Boolean,
    testTag: String,
    onCopy: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = value,
                    style = MonoNumericStyle.copy(
                        fontSize = MaterialTheme.typography.labelSmall.fontSize
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = onCopy,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.testTag(testTag)
            ) {
                Icon(
                    imageVector = if (isCopied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                    contentDescription = if (isCopied) {
                        stringResource(R.string.settings_signin_copied)
                    } else {
                        stringResource(R.string.settings_signin_copy)
                    },
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(
                        if (isCopied) R.string.settings_signin_copied else R.string.settings_signin_copy
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

