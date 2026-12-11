package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.R
import com.example.data.discovery.OnboardingArtistCatalog
import com.example.data.discovery.OnboardingRegionFilter
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.ArtworkTier
import com.example.ui.components.OfflineNoticeCard
import com.example.ui.viewmodel.OnboardingArtistSlot
import kotlin.math.ceil

/**
 * Dedicated full-screen, device-adaptive Artist Taste Picker.
 *
 * - Dynamically measures available container width & height via BoxWithConstraints to choose
 *   column count (3..6) and complete initial rows (e.g. 3x4=12, 3x5=15, 4x4=16, 5x4=20+)
 *   so the viewport launches full with zero partial/orphan rows.
 * - Tapping any artist selects it immediately, morphs nearby unselected 2D neighbors into
 *   related artists with a staggered fade+scale transition, and appends complete rows below.
 * - Anchored by a sticky floating "Done" button over a soft gradient scrim; once tapped,
 *   transitions cleanly to the pure Home feed with zero picker clutter inside Home.
 */
@Composable
fun ArtistOnboardingScreen(
    slots: List<OnboardingArtistSlot>,
    selectedRegion: OnboardingRegionFilter,
    artistAvatarUrls: Map<String, String>,
    settledArtistAvatars: Set<String> = emptySet(),
    isEditMode: Boolean,
    isSignedIn: Boolean = false,
    isOnline: Boolean = true,
    onOpenInternetSettings: () -> Unit = {},
    onConfigureGrid: (columns: Int, initialRows: Int, countryCode: String) -> Unit,
    onSelectRegion: (OnboardingRegionFilter) -> Unit,
    onToggleArtist: (slotId: Int, columns: Int) -> Unit,
    onResolveArtistAvatar: (String) -> Unit,
    onDone: () -> Unit,
    onSkip: () -> Unit,
    onScanPhone: () -> Unit,
    onCancelEdit: () -> Unit,
    onReturningUserSignedIn: () -> Unit = {},
    onOnboardingSignInDismissed: () -> Unit = {}
) {
    var showTasteSignInStep by rememberSaveable { mutableStateOf(false) }

    if (showTasteSignInStep) {
        BackHandler(onBack = { showTasteSignInStep = false })
    } else if (isEditMode) {
        BackHandler(onBack = onCancelEdit)
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var isReturningSigningIn by remember { mutableStateOf(false) }
    val selectedSlots = remember(slots) { slots.filter { it.isSelected } }
    val selectedCount = selectedSlots.size
    val countryCode = remember(context) { OnboardingArtistCatalog.resolveDeviceCountryCode(context) }
    val backgroundColor = MaterialTheme.colorScheme.background

    AnimatedContent(
        targetState = showTasteSignInStep && !isSignedIn && !isEditMode,
        transitionSpec = {
            if (targetState) {
                (slideInHorizontally(initialOffsetX = { it / 3 }) + fadeIn(tween(260))) togetherWith
                    (slideOutHorizontally(targetOffsetX = { -it / 4 }) + fadeOut(tween(180)))
            } else {
                (slideInHorizontally(initialOffsetX = { -it / 3 }) + fadeIn(tween(240))) togetherWith
                    (slideOutHorizontally(targetOffsetX = { it / 4 }) + fadeOut(tween(180)))
            }
        },
        label = "onboarding_step_transition",
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor)
    ) { inLockInStep ->
        if (inLockInStep) {
            OnboardingTasteLockInStep(
                selectedArtistNames = selectedSlots.map { it.name },
                artistAvatarUrls = artistAvatarUrls,
                onBackToPicker = { showTasteSignInStep = false },
                onSignedInAndContinue = {
                    showTasteSignInStep = false
                    onDone()
                },
                onMaybeLater = {
                    showTasteSignInStep = false
                    onOnboardingSignInDismissed()
                    onDone()
                }
            )
            return@AnimatedContent
        }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor)
            .testTag("artist_onboarding_screen")
    ) {
        val isCompactHeight = maxHeight < 500.dp
        val contentMaxWidth = maxWidth.coerceAtMost(960.dp)
        val columns = when {
            maxWidth < 480.dp -> 3
            maxWidth < 700.dp -> 4
            maxWidth < 960.dp -> 5
            else -> 6
        }

        val horizontalPadding = 16.dp
        val columnSpacing = if (columns >= 5) 14.dp else 10.dp
        val gridInnerWidth = (contentMaxWidth - horizontalPadding * 2).coerceAtLeast(240.dp)
        val cellWidth = (gridInnerWidth - columnSpacing * (columns - 1)) / columns
        val ringDiameter = (cellWidth - 10.dp).coerceIn(if (isCompactHeight) 68.dp else 76.dp, 112.dp)
        val estimatedRowHeight = ringDiameter + 54.dp
        // Account for status bar + header + region pills + sticky bottom CTA clearance
        val usableGridHeight = (maxHeight - if (isCompactHeight) 172.dp else 252.dp)
            .coerceAtLeast(if (isCompactHeight) 180.dp else 320.dp)
        val initialRows = ceil(usableGridHeight / estimatedRowHeight)
            .toInt()
            .coerceIn(if (isCompactHeight) 2 else 3, 5)

        LaunchedEffect(columns, initialRows, countryCode) {
            onConfigureGrid(columns, initialRows, countryCode)
        }

        val rows = remember(slots, columns) { slots.chunked(columns) }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 960.dp)
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .testTag("artist_onboarding_grid"),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = horizontalPadding,
                top = if (isCompactHeight) 6.dp else 12.dp,
                bottom = if (isCompactHeight) 96.dp else 132.dp
            )
        ) {
            item(key = "onboarding_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp)
                        .testTag("onboarding_artist_picker_header")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Image(
                                painter = painterResource(R.drawable.afterlife_app_icon),
                                contentDescription = stringResource(R.string.app_name),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                            )
                            Text(
                                text = "Pick artists you like",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (!isEditMode) {
                                if (!isSignedIn && isOnline) {
                                    TextButton(
                                        onClick = {
                                            isReturningSigningIn = true
                                            onGoogleSignInClicked(
                                                context = context,
                                                credentialManager = credentialManager,
                                                onAuthSuccess = {
                                                    isReturningSigningIn = false
                                                    onReturningUserSignedIn()
                                                },
                                                onAuthError = {
                                                    isReturningSigningIn = false
                                                },
                                                scope = scope,
                                                onAuthCancelled = {
                                                    isReturningSigningIn = false
                                                }
                                            )
                                        },
                                        enabled = !isReturningSigningIn,
                                        modifier = Modifier.testTag("onboarding_returning_signin_btn")
                                    ) {
                                        if (isReturningSigningIn) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Text(
                                                text = stringResource(R.string.signin_returning_cta),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                                TextButton(
                                    onClick = onScanPhone,
                                    modifier = Modifier.testTag("onboarding_scan_phone_btn")
                                ) {
                                    Text(
                                        text = "Scan",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                                TextButton(
                                    onClick = onSkip,
                                    modifier = Modifier.testTag("onboarding_skip_btn")
                                ) {
                                    Text(
                                        text = "Skip",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                TextButton(
                                    onClick = onCancelEdit,
                                    modifier = Modifier.testTag("onboarding_cancel_edit_btn")
                                ) {
                                    Text(
                                        text = "Cancel",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    Text(
                        text = if (selectedCount == 0) {
                            "Tap a few artists — nearby suggestions adapt as you pick."
                        } else {
                            "$selectedCount selected • Keep tapping to refine, then tap Done."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(Modifier.height(12.dp))

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("onboarding_region_chips_row")
                    ) {
                        items(OnboardingRegionFilter.entries, key = { it.name }) { region ->
                            val isSelectedRegion = region == selectedRegion
                            Surface(
                                onClick = { onSelectRegion(region) },
                                shape = CircleShape,
                                color = if (isSelectedRegion) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                border = if (isSelectedRegion) {
                                    null
                                } else {
                                    BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                },
                                modifier = Modifier
                                    .height(36.dp)
                                    .testTag("onboarding_region_${region.name.lowercase()}")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                ) {
                                    Text(
                                        text = region.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isSelectedRegion) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelectedRegion) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (!isOnline) {
                        Spacer(Modifier.height(12.dp))
                        OfflineNoticeCard(
                            title = "You're offline",
                            message = "Turn on internet for artist photos and live suggestions, or tap Scan for local music.",
                            onOpenInternetSettings = onOpenInternetSettings,
                            compact = true
                        )
                    }
                }
            }

            items(
                items = rows.indices.toList(),
                key = { rowIdx -> "onboarding_row_$rowIdx" }
            ) { rowIdx ->
                val rowSlots = rows[rowIdx]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(columnSpacing)
                ) {
                    rowSlots.forEach { slot ->
                        val resolvedUrl = slot.imageUrl ?: artistAvatarUrls[slot.name]
                        val isPendingAvatar = isOnline &&
                            resolvedUrl.isNullOrBlank() &&
                            slot.name.trim() !in settledArtistAvatars
                        OnboardingArtistTile(
                            slot = slot,
                            remoteImageUrl = resolvedUrl,
                            isOnline = isOnline,
                            isPendingAvatar = isPendingAvatar,
                            ringDiameter = ringDiameter,
                            onResolveAvatar = { onResolveArtistAvatar(slot.name) },
                            onClick = { onToggleArtist(slot.slotId, columns) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat((columns - rowSlots.size).coerceAtLeast(0)) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // Sticky Floating Bottom CTA over a soft gradient scrim (respects system gesture bar)
        val canFinish = selectedCount > 0 || isEditMode
        val buttonContainerColor by animateColorAsState(
            targetValue = if (canFinish) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            animationSpec = tween(220),
            label = "onboarding_done_container"
        )
        val buttonContentColor by animateColorAsState(
            targetValue = if (canFinish) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            animationSpec = tween(220),
            label = "onboarding_done_content"
        )

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.38f to backgroundColor.copy(alpha = 0.88f),
                            0.78f to backgroundColor,
                            1.0f to backgroundColor
                        )
                    )
                )
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 20.dp, vertical = if (isCompactHeight) 8.dp else 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Button(
                onClick = {
                    if (!isEditMode && !isSignedIn && isOnline && selectedCount > 0) {
                        showTasteSignInStep = true
                    } else {
                        onDone()
                    }
                },
                enabled = canFinish,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = buttonContainerColor,
                    contentColor = buttonContentColor,
                    disabledContainerColor = buttonContainerColor,
                    disabledContentColor = buttonContentColor
                ),
                elevation = ButtonDefaults.buttonElevation(
                    defaultElevation = if (canFinish) 4.dp else 0.dp,
                    pressedElevation = 1.dp
                ),
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .height(if (isCompactHeight) 48.dp else 54.dp)
                    .testTag("onboarding_done_button")
            ) {
                if (canFinish) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = when {
                        selectedCount > 0 -> "Done  •  $selectedCount selected"
                        isEditMode -> "Done"
                        else -> "Pick at least 1 artist"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
    }
}

/**
 * Step 2 of initial onboarding: leverages the IKEA & Endowment Effect right after the user
 * picks their favorite artists, displaying their own chosen artist portraits and offering
 * 1-tap inline Google Sign-In with a calm, respectful "Maybe later" skip.
 */
@Composable
private fun OnboardingTasteLockInStep(
    selectedArtistNames: List<String>,
    artistAvatarUrls: Map<String, String>,
    onBackToPicker: () -> Unit,
    onSignedInAndContinue: () -> Unit,
    onMaybeLater: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var isSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    val spotlightArtists = remember(selectedArtistNames) { selectedArtistNames.take(4) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .testTag("onboarding_taste_signin_step"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .padding(horizontal = 24.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBackToPicker,
                    enabled = !isSigningIn,
                    modifier = Modifier.testTag("onboarding_signin_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Overlapping portraits of the user's hand-picked artists
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val offsets = when (spotlightArtists.size) {
                        1 -> listOf(0.dp)
                        2 -> listOf((-28).dp, 28.dp)
                        3 -> listOf((-52).dp, 0.dp, 52.dp)
                        else -> listOf((-72).dp, (-24).dp, 24.dp, 72.dp)
                    }
                    spotlightArtists.forEachIndexed { idx, artistName ->
                        val isCenter = idx == spotlightArtists.size / 2
                        val size = if (isCenter) 84.dp else 72.dp
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(3.dp, MaterialTheme.colorScheme.background),
                            shadowElevation = if (isCenter) 8.dp else 3.dp,
                            modifier = Modifier
                                .offset(x = offsets.getOrElse(idx) { 0.dp })
                                .size(size)
                        ) {
                            AlbumArtwork(
                                localPath = null,
                                remoteUrl = artistAvatarUrls[artistName],
                                size = size,
                                cornerRadius = size / 2,
                                tier = ArtworkTier.PORTRAIT,
                                fallbackSeed = artistName
                            )
                        }
                    }
                }

                Spacer(Modifier.height(22.dp))

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Text(
                            text = "${selectedArtistNames.size} artist${if (selectedArtistNames.size == 1) "" else "s"} picked",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = stringResource(R.string.signin_onboarding_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(10.dp))

                Text(
                    text = stringResource(
                        R.string.signin_onboarding_subtitle,
                        selectedArtistNames.size
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )

                Spacer(Modifier.height(20.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        stringResource(R.string.signin_chip_one_tap),
                        stringResource(R.string.signin_chip_free),
                        stringResource(R.string.signin_chip_restore)
                    ).forEach { chipLabel ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = chipLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (!authError.isNullOrBlank()) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = authError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Button(
                    onClick = {
                        authError = null
                        isSigningIn = true
                        onGoogleSignInClicked(
                            context = context,
                            credentialManager = credentialManager,
                            onAuthSuccess = {
                                isSigningIn = false
                                onSignedInAndContinue()
                            },
                            onAuthError = { msg ->
                                isSigningIn = false
                                authError = msg
                            },
                            scope = scope,
                            onAuthCancelled = {
                                isSigningIn = false
                            }
                        )
                    },
                    enabled = !isSigningIn,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("onboarding_signin_google_btn")
                ) {
                    if (isSigningIn) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Filled.CloudDone, null, Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.signin_continue_google),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                TextButton(
                    onClick = onMaybeLater,
                    enabled = !isSigningIn,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .testTag("onboarding_signin_maybe_later_btn")
                ) {
                    Text(
                        text = stringResource(R.string.signin_maybe_later),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingArtistTile(
    slot: OnboardingArtistSlot,
    remoteImageUrl: String?,
    isOnline: Boolean,
    isPendingAvatar: Boolean,
    ringDiameter: Dp,
    onResolveAvatar: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (slot.isSelected) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "onboarding_tile_scale"
    )
    val artworkSize = (ringDiameter - 8.dp).coerceAtLeast(64.dp)

    LaunchedEffect(slot.name, isOnline) {
        if (isOnline && remoteImageUrl.isNullOrBlank()) {
            onResolveAvatar()
        }
    }

    AnimatedContent(
        targetState = slot.name,
        transitionSpec = {
            (fadeIn(tween(340)) + scaleIn(initialScale = 0.86f, animationSpec = tween(340))) togetherWith
                (fadeOut(tween(220)) + scaleOut(targetScale = 0.90f, animationSpec = tween(220)))
        },
        label = "onboarding_slot_morph_${slot.slotId}",
        modifier = modifier
    ) { displayName ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(18.dp))
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
                .padding(vertical = 4.dp, horizontal = 2.dp)
                .testTag("onboarding_artist_${slot.slotId}"),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(contentAlignment = Alignment.Center) {
                Surface(
                    shape = CircleShape,
                    color = Color.Transparent,
                    border = BorderStroke(
                        width = if (slot.isSelected) 2.5.dp else 1.dp,
                        color = if (slot.isSelected) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier.size(ringDiameter)
                ) {
                    Box(
                        modifier = Modifier.padding(4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        AlbumArtwork(
                            localPath = null,
                            remoteUrl = remoteImageUrl,
                            size = artworkSize,
                            cornerRadius = artworkSize / 2,
                            tier = ArtworkTier.PORTRAIT,
                            isPendingSource = isPendingAvatar,
                            fallbackSeed = displayName
                        )
                    }
                }

                if (slot.isSelected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.tertiary,
                        shadowElevation = 3.dp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(2.dp)
                            .size(24.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(7.dp))

            Text(
                text = displayName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (slot.isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (slot.isSelected) {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
