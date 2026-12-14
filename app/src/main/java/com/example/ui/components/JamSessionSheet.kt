package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.R
import com.example.data.api.OnlineTrack
import com.example.data.jam.JamParticipant
import com.example.data.jam.JamSession
import com.example.data.jam.JamTrackItem
import com.example.data.jam.JamUiState
import com.example.data.jam.NearbyJamBeacon
import com.example.data.local.TrackEntity
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.viewmodel.UiLoadState

/**
 * Apple SharePlay x Spotify Jam modal hub:
 * - Signed-out users get a clean inline 1-tap Google Sign-In gate (driving organic sign-ins).
 * - Lobby offers 4 effortless ways to connect: Nearby Wi-Fi auto-discovery, 1-tap shareable link,
 *   rounded QR card, and 6-char code with smart clipboard paste detection.
 * - Active Jam shows synced Now Playing, shared attributed queue, Add Songs picker, and
 *   authentic Spotify Jam host/guest playback governance.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JamSessionSheet(
    jamState: JamUiState,
    isSignedIn: Boolean,
    currentUserId: String?,
    isOnline: Boolean,
    pendingDeepLinkCode: String?,
    localTracks: List<TrackEntity>,
    jamOnlineSearchState: UiLoadState<List<OnlineTrack>>,
    onClearPendingDeepLink: () -> Unit,
    onSignedInSuccess: () -> Unit,
    onStartNearbyScan: () -> Unit,
    onStopNearbyScan: () -> Unit,
    onStartJam: () -> Unit,
    onJoinJam: (String) -> Unit,
    onLeaveOrEndJam: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onPlayQueueItemNow: (JamTrackItem) -> Unit,
    onRemoveQueueItem: (String) -> Unit,
    onToggleGuestControls: (Boolean) -> Unit,
    onRemoveParticipant: (String) -> Unit,
    onSearchOnlineForJam: (String) -> Unit,
    onAddOnlineTrackToJam: (OnlineTrack) -> Unit,
    onAddLocalTrackToJam: (TrackEntity) -> Unit,
    onClearError: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var showQrCard by remember { mutableStateOf(false) }
    var showAddSongPicker by remember { mutableStateOf(false) }
    var joinCodeInput by remember { mutableStateOf("") }
    var clipboardSuggestion by remember { mutableStateOf<String?>(null) }
    var isSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    var copiedFeedback by remember { mutableStateOf(false) }

    // Auto-start zero-permission Wi-Fi Nearby discovery while lobby is open
    DisposableEffect(isSignedIn, jamState.isInJam) {
        if (isSignedIn && !jamState.isInJam) {
            onStartNearbyScan()
        }
        onDispose {
            onStopNearbyScan()
        }
    }

    // Smart clipboard code detection when opening the lobby
    LaunchedEffect(isSignedIn, jamState.isInJam) {
        if (isSignedIn && !jamState.isInJam) {
            clipboardSuggestion = readClipboardJamCode(context)
        }
    }

    // Auto-join when arriving via afterlife://jam/CODE deep link once signed in
    LaunchedEffect(isSignedIn, pendingDeepLinkCode) {
        val deepCode = pendingDeepLinkCode?.takeIf { it.length == 6 }
        if (isSignedIn && deepCode != null) {
            onClearPendingDeepLink()
            onJoinJam(deepCode)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 24.dp)
                .testTag("jam_session_sheet")
        ) {
            when {
                !isSignedIn -> {
                    JamSignInGateContent(
                        pendingCode = pendingDeepLinkCode,
                        isSigningIn = isSigningIn,
                        authError = authError,
                        onSignInClick = {
                            authError = null
                            isSigningIn = true
                            onGoogleSignInClicked(
                                context = context,
                                credentialManager = credentialManager,
                                onAuthSuccess = {
                                    isSigningIn = false
                                    onSignedInSuccess()
                                },
                                onAuthError = { msg ->
                                    isSigningIn = false
                                    authError = msg
                                },
                                scope = scope,
                                onAuthCancelled = { isSigningIn = false }
                            )
                        },
                        onClose = onDismiss
                    )
                }

                jamState.activeSession != null && jamState.activeSession.isActive -> {
                    val session = jamState.activeSession
                    val isHost = session.isHost(currentUserId)
                    val canControl = session.canControlPlayback(currentUserId)

                    JamActiveRoomContent(
                        session = session,
                        isHost = isHost,
                        canControl = canControl,
                        isSyncingAudio = jamState.isSyncingAudio,
                        isBroadcastingNearby = jamState.isBroadcastingNearby,
                        isBusy = jamState.isBusy,
                        showQrCard = showQrCard,
                        copiedFeedback = copiedFeedback,
                        onToggleQr = { showQrCard = !showQrCard },
                        onShareInvite = {
                            shareJamInvite(context, session)
                        },
                        onCopyCode = {
                            copyCodeToClipboard(context, session.jamCode)
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            copiedFeedback = true
                        },
                        onTogglePlayPause = onTogglePlayPause,
                        onSkipNext = onSkipNext,
                        onOpenAddSongs = { showAddSongPicker = true },
                        onPlayQueueItemNow = onPlayQueueItemNow,
                        onRemoveQueueItem = onRemoveQueueItem,
                        onToggleGuestControls = onToggleGuestControls,
                        onRemoveParticipant = onRemoveParticipant,
                        onLeaveOrEnd = onLeaveOrEndJam
                    )
                }

                else -> {
                    JamLobbyContent(
                        jamState = jamState,
                        isOnline = isOnline,
                        joinCodeInput = joinCodeInput,
                        clipboardSuggestion = clipboardSuggestion,
                        onCodeChange = { raw ->
                            onClearError()
                            joinCodeInput = raw.filter { it.isLetterOrDigit() }.uppercase().take(6)
                        },
                        onStartJam = onStartJam,
                        onJoinCode = { code ->
                            onClearError()
                            onJoinJam(code)
                        },
                        onClose = onDismiss
                    )
                }
            }
        }
    }

    if (showAddSongPicker && jamState.isInJam) {
        JamAddSongSheet(
            localTracks = localTracks,
            onlineSearchState = jamOnlineSearchState,
            isOnline = isOnline,
            onSearchOnline = onSearchOnlineForJam,
            onAddOnlineTrack = onAddOnlineTrackToJam,
            onAddLocalTrack = onAddLocalTrackToJam,
            onDismiss = { showAddSongPicker = false }
        )
    }
}

@Composable
private fun JamSignInGateContent(
    pendingCode: String?,
    isSigningIn: Boolean,
    authError: String?,
    onSignInClick: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(64.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.Groups,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp)
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        if (!pendingCode.isNullOrBlank()) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = "Joining Jam ${pendingCode.take(3)}-${pendingCode.drop(3)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        Text(
            text = "Listen together in real time",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = "Start a live Jam, share one link or tap nearby on Wi-Fi, and build a synced queue with friends. Sign in with Google so everyone sees who added each song.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        if (!authError.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = authError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center
            )
        }

        Spacer(Modifier.height(20.dp))

        Button(
            onClick = onSignInClick,
            enabled = !isSigningIn,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("jam_signin_google_btn")
        ) {
            if (isSigningIn) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp
                )
            } else {
                Text(
                    text = stringResource(R.string.signin_continue_google),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.signin_not_now),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun JamLobbyContent(
    jamState: JamUiState,
    isOnline: Boolean,
    joinCodeInput: String,
    clipboardSuggestion: String?,
    onCodeChange: (String) -> Unit,
    onStartJam: () -> Unit,
    onJoinCode: (String) -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = stringResource(R.string.jam_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Synced playback & shared queue on every phone",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close))
        }
    }

    Spacer(Modifier.height(16.dp))

    // 1. Nearby Wi-Fi Auto-Discovery (Apple SharePlay / AirDrop feel)
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Wifi,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.jam_nearby_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(8.dp))
            if (jamState.nearbyJams.isEmpty()) {
                Text(
                    text = if (jamState.isScanningNearby) {
                        stringResource(R.string.jam_nearby_scanning)
                    } else {
                        "Friends hosting on the same Wi-Fi appear here automatically."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    jamState.nearbyJams.forEach { beacon ->
                        NearbyBeaconCard(
                            beacon = beacon,
                            enabled = !jamState.isBusy,
                            onJoin = { onJoinCode(beacon.jamCode) }
                        )
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(14.dp))

    // 2. Start a Jam Hero CTA
    Button(
        onClick = onStartJam,
        enabled = !jamState.isBusy && isOnline,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .testTag("jam_start_btn")
    ) {
        if (jamState.isBusy) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = 2.dp
            )
        } else {
            Icon(Icons.Filled.Groups, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.jam_start_cta),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }

    Spacer(Modifier.height(18.dp))

    // 3. Join via 6-Character Code + Smart Clipboard Paste Chip
    Text(
        text = "Join with a 6-character code",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface
    )

    if (!clipboardSuggestion.isNullOrBlank() && joinCodeInput != clipboardSuggestion) {
        Spacer(Modifier.height(8.dp))
        Surface(
            onClick = { onJoinCode(clipboardSuggestion) },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.testTag("jam_clipboard_paste_chip")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentPaste,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Join copied code ${clipboardSuggestion.take(3)}-${clipboardSuggestion.drop(3)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }

    Spacer(Modifier.height(8.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedTextField(
            value = joinCodeInput,
            onValueChange = onCodeChange,
            placeholder = { Text("AB49K2") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface
            ),
            modifier = Modifier
                .weight(1f)
                .testTag("jam_code_input")
        )
        FilledTonalButton(
            onClick = { onJoinCode(joinCodeInput) },
            enabled = joinCodeInput.length == 6 && !jamState.isBusy && isOnline,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .height(54.dp)
                .testTag("jam_join_btn")
        ) {
            Text(
                text = stringResource(R.string.jam_join_cta),
                fontWeight = FontWeight.Bold
            )
        }
    }

    if (!jamState.errorMessage.isNullOrBlank()) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = jamState.errorMessage,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun NearbyBeaconCard(
    beacon: NearbyJamBeacon,
    enabled: Boolean,
    onJoin: () -> Unit
) {
    Surface(
        onClick = onJoin,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale(pressedScale = 0.965f)
            .testTag("jam_nearby_beacon_${beacon.jamCode}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                ParticipantInitialBubble(name = beacon.hostName, isHost = true)
                Column {
                    Text(
                        text = "${beacon.hostName}'s Jam",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Tap to join instantly • ${beacon.jamCode.take(3)}-${beacon.jamCode.drop(3)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = "Join",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun JamActiveRoomContent(
    session: JamSession,
    isHost: Boolean,
    canControl: Boolean,
    isSyncingAudio: Boolean,
    isBroadcastingNearby: Boolean,
    isBusy: Boolean,
    showQrCard: Boolean,
    copiedFeedback: Boolean,
    onToggleQr: () -> Unit,
    onShareInvite: () -> Unit,
    onCopyCode: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onOpenAddSongs: () -> Unit,
    onPlayQueueItemNow: (JamTrackItem) -> Unit,
    onRemoveQueueItem: (String) -> Unit,
    onToggleGuestControls: (Boolean) -> Unit,
    onRemoveParticipant: (String) -> Unit,
    onLeaveOrEnd: () -> Unit
) {
    // Header: Room name, live roster avatar stack, End / Leave button
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PulsingLiveDot(
                    isPulsing = true,
                    color = MaterialTheme.colorScheme.primary,
                    dotSize = 8.dp
                )
                Text(
                    text = if (isHost) "Your Jam" else "${session.hostName}'s Jam",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(
                    targetState = session.participants.size,
                    transitionSpec = {
                        val up = targetState >= initialState
                        (slideInVertically(tween(220)) { if (up) it else -it } + fadeIn(tween(180)))
                            .togetherWith(
                                slideOutVertically(tween(180)) { if (up) -it else it } + fadeOut(tween(150))
                            )
                    },
                    label = "jam_listener_count"
                ) { count ->
                    Text(
                        text = "$count",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                val suffix = buildString {
                    append(" listening • ")
                    append(session.formattedCode())
                    if (isHost && isBroadcastingNearby) append(" • Wi-Fi Nearby")
                }
                Text(
                    text = suffix,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        FilledTonalButton(
            onClick = onLeaveOrEnd,
            enabled = !isBusy,
            shape = CircleShape,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            modifier = Modifier.testTag("jam_leave_end_btn")
        ) {
            Text(
                text = stringResource(if (isHost) R.string.jam_end_cta else R.string.jam_leave_cta),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
        }
    }

    Spacer(Modifier.height(12.dp))

    // Overlapping participant avatars strip
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box {
            session.participants.take(5).forEachIndexed { idx, member ->
                Box(modifier = Modifier.offset(x = (idx * 22).dp)) {
                    ParticipantInitialBubble(
                        name = member.displayName,
                        isHost = member.isHost
                    )
                }
            }
        }
        Spacer(Modifier.width(((session.participants.take(5).size - 1).coerceAtLeast(0) * 22).dp))
        Text(
            text = session.participants.take(3).joinToString(", ") { it.displayName } +
                if (session.participants.size > 3) " +${session.participants.size - 3}" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }

    Spacer(Modifier.height(14.dp))

    // 3-Button Connection Strip: Share Link | QR Code | Copy Code
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        JamQuickActionChip(
            icon = Icons.Filled.Share,
            label = stringResource(R.string.jam_share_link),
            onClick = onShareInvite,
            modifier = Modifier
                .weight(1f)
                .testTag("jam_share_link_btn")
        )
        JamQuickActionChip(
            icon = Icons.Filled.QrCode2,
            label = if (showQrCard) "Hide QR" else stringResource(R.string.jam_show_qr),
            highlighted = showQrCard,
            onClick = onToggleQr,
            modifier = Modifier
                .weight(1f)
                .testTag("jam_qr_toggle_btn")
        )
        JamQuickActionChip(
            icon = Icons.Filled.ContentCopy,
            label = if (copiedFeedback) "Copied" else session.formattedCode(),
            onClick = onCopyCode,
            modifier = Modifier
                .weight(1f)
                .testTag("jam_copy_code_btn")
        )
    }

    AnimatedVisibility(
        visible = showQrCard,
        enter = expandVertically(tween(240)) + fadeIn(tween(220)),
        exit = shrinkVertically(tween(200)) + fadeOut(tween(160))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            AppleRoundedQrCard(
                payload = session.inviteDeepLink(),
                formattedCode = session.formattedCode()
            )
        }
    }

    Spacer(Modifier.height(16.dp))

    // Synced Now Playing Card
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        val track = session.currentTrack
        if (track == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Nothing playing yet",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Tap Add Songs to start the Jam",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlbumArtwork(
                    localPath = null,
                    remoteUrl = track.coverUrl,
                    size = 56.dp,
                    cornerRadius = 12.dp,
                    fallbackSeed = track.title
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (isSyncingAudio) "Syncing stream…" else "Added by ${track.addedByName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (canControl) {
                    IconButton(
                        onClick = onTogglePlayPause,
                        modifier = Modifier
                            .tactilePressScale(pressedScale = 0.88f)
                            .testTag("jam_play_pause_btn")
                    ) {
                        AnimatedPlayPauseIcon(
                            isPlaying = session.playing,
                            isBuffering = isSyncingAudio,
                            tint = MaterialTheme.colorScheme.primary,
                            iconSize = 28.dp
                        )
                    }
                    SkipNudgeIconButton(
                        icon = Icons.Filled.SkipNext,
                        contentDescription = stringResource(R.string.cd_next),
                        nudgeDirection = 1f,
                        tint = MaterialTheme.colorScheme.onSurface,
                        iconSize = 24.dp,
                        onClick = onSkipNext,
                        modifier = Modifier.testTag("jam_skip_next_btn")
                    )
                } else {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Host",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(18.dp))

    // Shared Queue Header + Add Songs Button
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "Up Next (${session.queue.size})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Button(
            onClick = onOpenAddSongs,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            modifier = Modifier
                .height(36.dp)
                .testTag("jam_add_songs_btn")
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.jam_add_songs),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    if (session.queue.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Queue is open — everyone in the Jam can add songs here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(vertical = 22.dp, horizontal = 16.dp)
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            session.queue.forEach { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable(enabled = canControl) { onPlayQueueItemNow(item) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AlbumArtwork(
                        localPath = null,
                        remoteUrl = item.coverUrl,
                        size = 44.dp,
                        cornerRadius = 10.dp,
                        fallbackSeed = item.title
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${item.artist} • Added by ${item.addedByName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (canControl) {
                        IconButton(
                            onClick = { onRemoveQueueItem(item.itemId) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.cd_remove_queue_item),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // Host Governance Card (Spotify Jam authentic controls)
    if (isHost) {
        Spacer(Modifier.height(18.dp))
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.jam_guest_controls_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.jam_guest_controls_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = session.guestsCanControl,
                        onCheckedChange = onToggleGuestControls,
                        modifier = Modifier.testTag("jam_guest_controls_switch")
                    )
                }

                val guests = session.participants.filterNot { it.isHost }
                if (guests.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Guests (${guests.size})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    guests.forEach { guest ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ParticipantInitialBubble(name = guest.displayName, isHost = false)
                                Text(
                                    text = guest.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            IconButton(
                                onClick = { onRemoveParticipant(guest.uid) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PersonRemove,
                                    contentDescription = stringResource(R.string.cd_remove_participant),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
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

@Composable
private fun ParticipantInitialBubble(
    name: String,
    isHost: Boolean
) {
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "L"
    Surface(
        shape = CircleShape,
        color = if (isHost) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.size(30.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = initial,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (isHost) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun JamQuickActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = if (highlighted) null else BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.height(44.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun shareJamInvite(context: Context, session: JamSession) {
    val shareText = "Join my After Life Jam (${session.formattedCode()}) and add your songs to our live queue!\n${session.inviteDeepLink()}"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "${session.hostName}'s After Life Jam")
        putExtra(Intent.EXTRA_TEXT, shareText)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Invite friends to Jam"))
    }
}

private fun copyCodeToClipboard(context: Context, code: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("After Life Jam Code", code))
    }
}

private fun readClipboardJamCode(context: Context): String? {
    return runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
            ?: return null
        val extracted = when {
            text.contains("afterlife://jam/", ignoreCase = true) -> {
                text.substringAfter("afterlife://jam/", "").takeWhile { it.isLetterOrDigit() }
            }
            text.length in 6..7 -> text.filter { it.isLetterOrDigit() }
            else -> ""
        }.uppercase()
        extracted.takeIf { Regex("^[A-Z0-9]{6}$").matches(it) }
    }.getOrNull()
}
