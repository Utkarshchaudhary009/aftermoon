package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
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
import com.example.ui.auth.onGoogleSignInClicked
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

enum class SignInMilestone {
    ONBOARDING_TASTE,
    FIRST_PLAYLIST,
    THREE_SONGS_SAVED,
    CUSTOM_THEME_SAVED
}

data class PromptVisualItem(
    val localPath: String?,
    val remoteUrl: String?,
    val seed: String
)

data class SignInMilestonePrompt(
    val milestone: SignInMilestone,
    val badgeText: String,
    val headline: String,
    val body: String,
    val visuals: List<PromptVisualItem> = emptyList(),
    val accentArgb: Long? = null
)

private enum class ConfettiShape { PILL, DOT, SPARKLE }

private data class MilestoneConfettiParticle(
    val angleRad: Float,
    val launchSpeed: Float,
    val driftGravity: Float,
    val swayAmplitude: Float,
    val swayFrequency: Float,
    val initialPhase: Float,
    val spinSpeedDeg: Float,
    val sizeDp: Float,
    val shape: ConfettiShape,
    val colorIndex: Int,
    val spawnDelay: Float
)

@Composable
private fun CelebratoryMilestoneConfetti(
    triggerKey: Any,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val palette = remember(primary, secondary, tertiary) {
        listOf(
            primary,
            secondary,
            tertiary,
            Color(0xFFF5C451), // Warm champagne gold
            Color(0xFFFF85A1), // Soft rose sparkle
            Color.White.copy(alpha = 0.85f)
        )
    }

    val particles = remember(triggerKey) {
        val rng = Random(triggerKey.hashCode())
        List(34) { idx ->
            // Fan upward & outward in an airy halo around the hero covers
            val spreadAngleDeg = -165f + (idx / 33f) * 150f + (rng.nextFloat() - 0.5f) * 14f
            MilestoneConfettiParticle(
                angleRad = (spreadAngleDeg * PI / 180.0).toFloat(),
                launchSpeed = 0.42f + rng.nextFloat() * 0.58f,
                driftGravity = 0.48f + rng.nextFloat() * 0.42f,
                swayAmplitude = 6f + rng.nextFloat() * 14f,
                swayFrequency = 2.0f + rng.nextFloat() * 2.5f,
                initialPhase = rng.nextFloat() * (2f * PI.toFloat()),
                spinSpeedDeg = (if (rng.nextBoolean()) 1f else -1f) * (120f + rng.nextFloat() * 220f),
                sizeDp = 3.2f + rng.nextFloat() * 3.8f,
                shape = when (idx % 5) {
                    0 -> ConfettiShape.SPARKLE
                    1, 2 -> ConfettiShape.PILL
                    else -> ConfettiShape.DOT
                },
                colorIndex = idx % 6,
                spawnDelay = rng.nextFloat() * 0.10f
            )
        }
    }

    val progress = remember(triggerKey) { Animatable(0f) }
    LaunchedEffect(triggerKey) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 2250, easing = LinearEasing)
        )
    }

    val t = progress.value
    if (t >= 0.999f) return

    Canvas(
        modifier = modifier.testTag("milestone_confetti_canvas")
    ) {
        val originX = size.width * 0.5f
        val originY = size.height * 0.42f
        val maxRadiusX = size.width * 0.46f
        val maxRadiusY = size.height * 0.44f

        particles.forEach { p ->
            val localT = ((t - p.spawnDelay) / (1f - p.spawnDelay)).coerceIn(0f, 1f)
            if (localT <= 0f) return@forEach

            // Smooth ease-out burst with gentle gravity settle
            val burstEase = 1f - (1f - localT) * (1f - localT) * (1f - localT)
            val vx = cos(p.angleRad) * p.launchSpeed * maxRadiusX
            val vy = sin(p.angleRad) * p.launchSpeed * maxRadiusY
            val swayX = sin(localT * p.swayFrequency * PI.toFloat() + p.initialPhase) *
                p.swayAmplitude.dp.toPx() * localT
            val gravityY = p.driftGravity * size.height * 0.48f * localT * localT

            val x = originX + vx * burstEase + swayX
            val y = originY + vy * burstEase + gravityY

            // Fade in quickly over first 8%, stay luminous, then melt smoothly away after 58%
            val fadeInAlpha = (localT / 0.08f).coerceIn(0f, 1f)
            val fadeOutAlpha = if (localT > 0.58f) {
                (1f - (localT - 0.58f) / 0.42f).coerceIn(0f, 1f)
            } else {
                1f
            }
            val alpha = (fadeInAlpha * fadeOutAlpha * 0.78f).coerceIn(0f, 1f)
            if (alpha <= 0.01f) return@forEach

            val color = palette[p.colorIndex].copy(alpha = alpha)
            val pxSize = p.sizeDp.dp.toPx() * (0.85f + 0.25f * (1f - localT))
            val rotation = p.spinSpeedDeg * localT

            when (p.shape) {
                ConfettiShape.DOT -> {
                    drawCircle(
                        color = color,
                        radius = pxSize * 0.5f,
                        center = Offset(x, y)
                    )
                }
                ConfettiShape.PILL -> {
                    rotate(degrees = rotation, pivot = Offset(x, y)) {
                        val w = pxSize * 1.45f
                        val h = pxSize * 0.62f
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(x - w / 2f, y - h / 2f),
                            size = Size(w, h),
                            cornerRadius = CornerRadius(h / 2f, h / 2f)
                        )
                    }
                }
                ConfettiShape.SPARKLE -> {
                    rotate(degrees = rotation * 0.6f, pivot = Offset(x, y)) {
                        val r = pxSize * 0.85f
                        val inner = r * 0.28f
                        val sparklePath = Path().apply {
                            moveTo(x, y - r)
                            lineTo(x + inner, y - inner)
                            lineTo(x + r, y)
                            lineTo(x + inner, y + inner)
                            lineTo(x, y + r)
                            lineTo(x - inner, y + inner)
                            lineTo(x - r, y)
                            lineTo(x - inner, y - inner)
                            close()
                        }
                        drawPath(path = sparklePath, color = color)
                    }
                }
            }
        }
    }
}

/**
 * High-conversion, non-pushy Milestone Protection Sheet triggered right after a user
 * invests effort (creating a playlist, saving 3+ songs, or designing a custom theme).
 * Shows the user's own artwork with subtle celebratory confetti for key library milestones
 * and offers 1-tap inline Google Sign-In with an honest "Not now".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudProtectionPromptSheet(
    prompt: SignInMilestonePrompt,
    onDismiss: () -> Unit,
    onSignedInSuccess: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var isSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    val showCelebratoryConfetti = remember(prompt.milestone) {
        prompt.milestone == SignInMilestone.THREE_SONGS_SAVED ||
            prompt.milestone == SignInMilestone.FIRST_PLAYLIST
    }

    LaunchedEffect(prompt.milestone, prompt.headline) {
        if (showCelebratoryConfetti) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (!isSigningIn) onDismiss()
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .testTag("milestone_signin_sheet")
        ) {
            if (showCelebratoryConfetti) {
                CelebratoryMilestoneConfetti(
                    triggerKey = "${prompt.milestone.name}_${prompt.headline}",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .align(Alignment.TopCenter)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Hero Visual — User's Own Music Artwork / Custom Theme Orb
                MilestoneHeroVisual(
                    visuals = prompt.visuals,
                    accentArgb = prompt.accentArgb
                )

                Spacer(Modifier.height(16.dp))

                // Calm "On this phone only" dot pill
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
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
                            text = prompt.badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

            Text(
                text = prompt.headline,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = prompt.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 6.dp)
            )

            Spacer(Modifier.height(16.dp))

            // Scannable 3-pillar trust row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrustMicroChip(text = stringResource(R.string.signin_chip_one_tap))
                TrustMicroChip(text = stringResource(R.string.signin_chip_free))
                TrustMicroChip(text = stringResource(R.string.signin_chip_restore))
            }

            if (!authError.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = authError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(20.dp))

            Button(
                onClick = {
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
                        onAuthCancelled = {
                            isSigningIn = false
                        }
                    )
                },
                enabled = !isSigningIn,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("milestone_signin_google_btn")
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
                        text = stringResource(R.string.signin_continue_google),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            TextButton(
                onClick = onDismiss,
                enabled = !isSigningIn,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("milestone_signin_not_now_btn")
            ) {
                Text(
                    text = stringResource(R.string.signin_not_now),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            }
        }
    }
}

@Composable
private fun MilestoneHeroVisual(
    visuals: List<PromptVisualItem>,
    accentArgb: Long?
) {
    when {
        visuals.isNotEmpty() -> {
            val display = visuals.take(3)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp),
                contentAlignment = Alignment.Center
            ) {
                if (display.size == 1) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.surfaceContainer),
                        shadowElevation = 6.dp
                    ) {
                        AlbumArtwork(
                            localPath = display[0].localPath,
                            remoteUrl = display[0].remoteUrl,
                            size = 78.dp,
                            cornerRadius = 16.dp,
                            fallbackSeed = display[0].seed
                        )
                    }
                } else {
                    // Left tilted cover
                    if (display.size >= 2) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(2.dp, MaterialTheme.colorScheme.surfaceContainer),
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .offset(x = (-42).dp, y = 4.dp)
                                .graphicsLayer { rotationZ = -9f }
                        ) {
                            AlbumArtwork(
                                localPath = display[1].localPath,
                                remoteUrl = display[1].remoteUrl,
                                size = 64.dp,
                                cornerRadius = 14.dp,
                                fallbackSeed = display[1].seed
                            )
                        }
                    }
                    // Right tilted cover
                    if (display.size >= 3) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(2.dp, MaterialTheme.colorScheme.surfaceContainer),
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .offset(x = 42.dp, y = 4.dp)
                                .graphicsLayer { rotationZ = 9f }
                        ) {
                            AlbumArtwork(
                                localPath = display[2].localPath,
                                remoteUrl = display[2].remoteUrl,
                                size = 64.dp,
                                cornerRadius = 14.dp,
                                fallbackSeed = display[2].seed
                            )
                        }
                    }
                    // Center hero cover on top
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.surfaceContainer),
                        shadowElevation = 8.dp
                    ) {
                        AlbumArtwork(
                            localPath = display[0].localPath,
                            remoteUrl = display[0].remoteUrl,
                            size = 78.dp,
                            cornerRadius = 16.dp,
                            fallbackSeed = display[0].seed
                        )
                    }
                }
            }
        }

        accentArgb != null -> {
            val swatchColor = Color(accentArgb.toInt())
            Box(
                modifier = Modifier.size(78.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(78.dp)
                        .clip(CircleShape)
                        .background(swatchColor.copy(alpha = 0.22f))
                )
                Surface(
                    shape = CircleShape,
                    color = swatchColor,
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Palette,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
        }

        else -> {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(68.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.CloudDone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TrustMicroChip(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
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
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

/**
 * Calm, dismissible inline protection card shown inside Library ONLY when the user
 * is signed out, online, has invested real content (songs or playlists), and hasn't
 * snoozed the card within the last 7 days. Launches 1-tap Google Sign-In directly inline.
 */
@Composable
fun LibraryProtectionCard(
    songCount: Int,
    playlistCount: Int,
    onDismiss: () -> Unit,
    onSignedInSuccess: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var isSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    val headline = remember(songCount, playlistCount) {
        when {
            songCount > 0 && playlistCount > 0 -> {
                val songLabel = if (songCount == 1) "1 song" else "$songCount songs"
                val plLabel = if (playlistCount == 1) "1 playlist" else "$playlistCount playlists"
                "Protect your $songLabel & $plLabel"
            }
            playlistCount > 0 -> {
                val plLabel = if (playlistCount == 1) "playlist" else "$playlistCount playlists"
                "Protect your $plLabel"
            }
            else -> {
                val songLabel = if (songCount == 1) "1 song" else "$songCount songs"
                "Protect your $songLabel"
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .testTag("library_protection_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Text(
                        text = stringResource(R.string.signin_badge_phone_only),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    enabled = !isSigningIn,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("library_protection_dismiss_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.cd_dismiss_protection_card),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(Modifier.height(2.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.signin_library_card_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = {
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
                            onAuthCancelled = {
                                isSigningIn = false
                            }
                        )
                    },
                    enabled = !isSigningIn,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("library_protection_backup_btn")
                ) {
                    if (isSigningIn) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.CloudDone,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.signin_backup_cta),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (!authError.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = authError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
        }
    }
}
