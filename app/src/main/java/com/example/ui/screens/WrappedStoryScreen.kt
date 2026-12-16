package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.discovery.WrappedArchiveState
import com.example.data.discovery.WrappedPeriod
import com.example.data.discovery.WrappedReport
import com.example.data.discovery.WrappedSongStat
import com.example.playback.WrappedAudioPreviewPlayer
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.ArtworkTier
import com.example.ui.theme.MonoNumericStyle
import com.example.util.WrappedShareCardKind
import kotlinx.coroutines.delay

enum class WrappedDisplayMode {
    STORY,
    SUMMARY
}

private enum class WrappedSlideKind {
    INTRO,
    TIME_AND_RHYTHM,
    TOP_SONG,
    TOP_SONGS_LIST,
    TOP_ARTISTS,
    SOUND_PALETTE,
    YEARLY_ERAS,
    MILESTONES,
    PERSONA_FINALE
}

/**
 * Full-screen host for AfterLife Wrapped that seamlessly switches between the interactive
 * tap-through Story Reel and the scrollable Summary View, while managing the isolated
 * per-slide background audio preview player.
 */
@Composable
fun WrappedExperienceHost(
    report: WrappedReport,
    archiveState: WrappedArchiveState,
    initialMode: WrappedDisplayMode = WrappedDisplayMode.STORY,
    enablePreviewAudio: Boolean = true,
    onSelectPeriod: (WrappedPeriod) -> Unit,
    onResolvePreviewUrl: suspend (WrappedSongStat) -> String?,
    onShareCard: (WrappedReport, WrappedShareCardKind) -> Unit,
    onSavePlaylist: (WrappedReport) -> Unit,
    onPlaySong: (WrappedSongStat) -> Unit,
    onOpenArtist: (String) -> Unit,
    onClose: () -> Unit,
    artistAvatarUrls: Map<String, String> = emptyMap(),
    settledArtistAvatars: Set<String> = emptySet(),
    onRequestArtistAvatar: (String) -> Unit = {}
) {
    val context = LocalContext.current
    var mode by rememberSaveable(report.period.key) { mutableStateOf(initialMode) }
    var isMuted by rememberSaveable { mutableStateOf(false) }

    val previewPlayer = remember(context, enablePreviewAudio) {
        if (enablePreviewAudio) WrappedAudioPreviewPlayer(context) else null
    }
    DisposableEffect(previewPlayer) {
        onDispose { previewPlayer?.release() }
    }
    LaunchedEffect(isMuted, previewPlayer) {
        previewPlayer?.setMuted(isMuted)
    }
    LaunchedEffect(mode, previewPlayer) {
        if (mode == WrappedDisplayMode.SUMMARY) {
            previewPlayer?.pause()
        }
    }

    BackHandler(onBack = onClose)

    AnimatedContent(
        targetState = mode,
        transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) },
        label = "wrapped_mode_transition"
    ) { activeMode ->
        when (activeMode) {
            WrappedDisplayMode.STORY -> {
                WrappedStoryScreen(
                    report = report,
                    isMuted = isMuted,
                    onToggleMute = { isMuted = !isMuted },
                    onSlideSongChanged = { song ->
                        previewPlayer?.playSlideSong(song, onResolvePreviewUrl)
                    },
                    onHoldPauseChanged = { paused ->
                        previewPlayer?.setHoldPaused(paused)
                    },
                    onOpenSummary = { mode = WrappedDisplayMode.SUMMARY },
                    onShareCard = { kind -> onShareCard(report, kind) },
                    onSavePlaylist = { onSavePlaylist(report) },
                    onClose = onClose,
                    artistAvatarUrls = artistAvatarUrls,
                    settledArtistAvatars = settledArtistAvatars,
                    onRequestArtistAvatar = onRequestArtistAvatar
                )
            }
            WrappedDisplayMode.SUMMARY -> {
                WrappedSummaryView(
                    report = report,
                    archiveState = archiveState,
                    onSelectPeriod = onSelectPeriod,
                    onReplayStory = { mode = WrappedDisplayMode.STORY },
                    onShareCard = { kind -> onShareCard(report, kind) },
                    onSavePlaylist = { onSavePlaylist(report) },
                    onPlaySong = onPlaySong,
                    onOpenArtist = onOpenArtist,
                    onClose = onClose,
                    artistAvatarUrls = artistAvatarUrls,
                    settledArtistAvatars = settledArtistAvatars,
                    onRequestArtistAvatar = onRequestArtistAvatar
                )
            }
        }
    }
}

@Composable
fun WrappedStoryScreen(
    report: WrappedReport,
    isMuted: Boolean,
    onToggleMute: () -> Unit,
    onSlideSongChanged: (WrappedSongStat?) -> Unit,
    onHoldPauseChanged: (Boolean) -> Unit,
    onOpenSummary: () -> Unit,
    onShareCard: (WrappedShareCardKind) -> Unit,
    onSavePlaylist: () -> Unit,
    onClose: () -> Unit,
    artistAvatarUrls: Map<String, String> = emptyMap(),
    settledArtistAvatars: Set<String> = emptySet(),
    onRequestArtistAvatar: (String) -> Unit = {}
) {
    val slides = remember(report) {
        buildList {
            add(WrappedSlideKind.INTRO)
            add(WrappedSlideKind.TIME_AND_RHYTHM)
            if (report.topSongs.isNotEmpty()) {
                add(WrappedSlideKind.TOP_SONG)
                if (report.topSongs.size >= 2) add(WrappedSlideKind.TOP_SONGS_LIST)
            }
            if (report.topArtists.isNotEmpty()) {
                add(WrappedSlideKind.TOP_ARTISTS)
            }
            add(WrappedSlideKind.SOUND_PALETTE)
            if (report.isYearly && report.monthlyEras.any { it.sessionCount > 0 }) {
                add(WrappedSlideKind.YEARLY_ERAS)
            }
            if (report.isYearly && report.milestones.isNotEmpty()) {
                add(WrappedSlideKind.MILESTONES)
            }
            add(WrappedSlideKind.PERSONA_FINALE)
        }
    }

    var currentIndex by remember(report.period.key) { mutableIntStateOf(0) }
    var slideProgress by remember(report.period.key) { mutableFloatStateOf(0f) }
    var isHolding by remember { mutableStateOf(false) }

    val activeSlide = slides.getOrElse(currentIndex) { WrappedSlideKind.INTRO }
    val featuredSong = remember(report, activeSlide) {
        val songs = report.topSongs
        when (activeSlide) {
            WrappedSlideKind.INTRO, WrappedSlideKind.TIME_AND_RHYTHM, WrappedSlideKind.TOP_SONG ->
                songs.firstOrNull()
            WrappedSlideKind.TOP_SONGS_LIST ->
                songs.getOrNull(1) ?: songs.firstOrNull()
            WrappedSlideKind.TOP_ARTISTS -> {
                val leadArtist = report.topArtists.firstOrNull()?.name
                songs.firstOrNull { !leadArtist.isNullOrBlank() && it.artist.contains(leadArtist, ignoreCase = true) }
                    ?: songs.firstOrNull()
            }
            WrappedSlideKind.SOUND_PALETTE ->
                songs.getOrNull(2) ?: songs.firstOrNull()
            WrappedSlideKind.YEARLY_ERAS ->
                songs.getOrNull(3) ?: songs.firstOrNull()
            WrappedSlideKind.MILESTONES, WrappedSlideKind.PERSONA_FINALE ->
                songs.firstOrNull()
        }
    }

    LaunchedEffect(featuredSong?.key) {
        onSlideSongChanged(featuredSong)
    }

    LaunchedEffect(isHolding) {
        onHoldPauseChanged(isHolding)
    }

    // Auto-advance timer (pauses on press-and-hold or on final slide)
    LaunchedEffect(currentIndex, slides.size, isHolding) {
        slideProgress = 0f
        if (currentIndex >= slides.lastIndex) {
            slideProgress = 1f
            return@LaunchedEffect
        }
        val tickMs = 50L
        val durationMs = 6_800L
        var elapsed = 0L
        while (elapsed < durationMs) {
            delay(tickMs)
            if (!isHolding) {
                elapsed += tickMs
                slideProgress = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            }
        }
        if (currentIndex < slides.lastIndex) {
            currentIndex += 1
        }
    }

    val auraPrimary = Color(report.aura.primaryArgb)
    val auraSecondary = Color(report.aura.secondaryArgb)
    val auraTertiary = Color(report.aura.tertiaryArgb)

    val infiniteTransition = rememberInfiniteTransition(label = "wrapped_aura_motion")
    val drift by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(9000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "aura_drift"
    )

    var dragAccumulator by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0C12))
            .testTag("wrapped_story_root")
            .pointerInput(slides.size) {
                detectTapGestures(
                    onPress = {
                        isHolding = true
                        tryAwaitRelease()
                        isHolding = false
                    },
                    onTap = { offset ->
                        if (offset.x < size.width * 0.34f) {
                            if (currentIndex > 0) currentIndex -= 1
                        } else {
                            if (currentIndex < slides.lastIndex) currentIndex += 1
                        }
                    }
                )
            }
            .pointerInput(slides.size) {
                detectHorizontalDragGestures(
                    onDragStart = { dragAccumulator = 0f },
                    onHorizontalDrag = { _, dragAmount -> dragAccumulator += dragAmount },
                    onDragEnd = {
                        when {
                            dragAccumulator < -72f && currentIndex < slides.lastIndex -> currentIndex += 1
                            dragAccumulator > 72f && currentIndex > 0 -> currentIndex -= 1
                        }
                        dragAccumulator = 0f
                    }
                )
            }
    ) {
        // Animated Audio Aura Canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            val shiftX = (drift - 0.5f) * size.width * 0.16f
            val shiftY = (0.5f - drift) * size.height * 0.10f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(auraPrimary.copy(alpha = 0.62f), Color.Transparent),
                    center = Offset(size.width * 0.22f + shiftX, size.height * 0.20f + shiftY),
                    radius = size.maxDimension * 0.68f
                ),
                radius = size.maxDimension * 0.68f,
                center = Offset(size.width * 0.22f + shiftX, size.height * 0.20f + shiftY)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(auraSecondary.copy(alpha = 0.52f), Color.Transparent),
                    center = Offset(size.width * 0.84f - shiftX, size.height * 0.48f - shiftY),
                    radius = size.maxDimension * 0.60f
                ),
                radius = size.maxDimension * 0.60f,
                center = Offset(size.width * 0.84f - shiftX, size.height * 0.48f - shiftY)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(auraTertiary.copy(alpha = 0.48f), Color.Transparent),
                    center = Offset(size.width * 0.36f + shiftX * 0.6f, size.height * 0.88f),
                    radius = size.maxDimension * 0.62f
                ),
                radius = size.maxDimension * 0.62f,
                center = Offset(size.width * 0.36f + shiftX * 0.6f, size.height * 0.88f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .widthIn(max = 640.dp)
                .align(Alignment.Center)
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            // Segmented Story Progress Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wrapped_story_progress_bars"),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                slides.indices.forEach { idx ->
                    val fill = when {
                        idx < currentIndex -> 1f
                        idx == currentIndex -> slideProgress
                        else -> 0f
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(3.5.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.26f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fill)
                                .clip(CircleShape)
                                .background(Color.White)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Top Action Bar (Period badge, Mute/Unmute, Summary View, Close)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AFTERLIFE WRAPPED",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                        letterSpacing = 1.6.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = report.period.shortLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("wrapped_mute_button")
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = if (isMuted) "Unmute Wrapped audio" else "Mute Wrapped audio",
                        tint = Color.White
                    )
                }

                Surface(
                    onClick = onOpenSummary,
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("wrapped_summary_toggle_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Dashboard,
                            contentDescription = "Open Wrapped summary view",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Summary",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("wrapped_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close Wrapped",
                        tint = Color.White
                    )
                }
            }

            // Slide Content Body
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = activeSlide,
                    transitionSpec = {
                        (fadeIn(tween(260)) + slideInHorizontally(tween(260)) { it / 6 })
                            .togetherWith(fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 8 })
                    },
                    label = "wrapped_slide_transition"
                ) { slide ->
                    when (slide) {
                        WrappedSlideKind.INTRO -> IntroStorySlide(report)
                        WrappedSlideKind.TIME_AND_RHYTHM -> TimeAndRhythmStorySlide(report)
                        WrappedSlideKind.TOP_SONG -> TopSongStorySlide(report, onShareTopSong = {
                            onShareCard(WrappedShareCardKind.TOP_SONG)
                        })
                        WrappedSlideKind.TOP_SONGS_LIST -> TopSongsListStorySlide(report)
                        WrappedSlideKind.TOP_ARTISTS -> TopArtistsStorySlide(
                            report = report,
                            artistAvatarUrls = artistAvatarUrls,
                            settledArtistAvatars = settledArtistAvatars,
                            onRequestArtistAvatar = onRequestArtistAvatar,
                            onShareTopArtist = {
                                onShareCard(WrappedShareCardKind.TOP_ARTIST)
                            }
                        )
                        WrappedSlideKind.SOUND_PALETTE -> SoundPaletteStorySlide(report)
                        WrappedSlideKind.YEARLY_ERAS -> YearlyErasStorySlide(report)
                        WrappedSlideKind.MILESTONES -> MilestonesStorySlide(report)
                        WrappedSlideKind.PERSONA_FINALE -> PersonaFinaleStorySlide(
                            report = report,
                            onShareCard = { onShareCard(WrappedShareCardKind.SUMMARY_POSTER) },
                            onSavePlaylist = onSavePlaylist,
                            onOpenSummary = onOpenSummary
                        )
                    }
                }
            }

            // Footer: Now-Playing Preview Pill + Slide Navigation Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (featuredSong != null) {
                    Surface(
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MusicNote,
                                contentDescription = null,
                                tint = if (isMuted) Color.White.copy(alpha = 0.5f) else Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (isMuted) {
                                    "Muted • ${featuredSong.title}"
                                } else {
                                    "${featuredSong.title} • ${featuredSong.artist}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.9f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                }

                Spacer(modifier = Modifier.width(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (currentIndex > 0) {
                        Surface(
                            onClick = { currentIndex -= 1 },
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.16f),
                            modifier = Modifier
                                .height(40.dp)
                                .testTag("wrapped_prev_slide_button")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Back", style = MaterialTheme.typography.labelMedium, color = Color.White)
                            }
                        }
                    }
                    if (currentIndex < slides.lastIndex) {
                        Surface(
                            onClick = { currentIndex += 1 },
                            shape = CircleShape,
                            color = Color.White,
                            modifier = Modifier
                                .height(40.dp)
                                .testTag("wrapped_next_slide_button")
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Next",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color(0xFF0A0C12),
                                    fontWeight = FontWeight.Bold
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
private fun IntroStorySlide(report: WrappedReport) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wrapped_slide_intro"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = CircleShape,
            color = Color.White.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = report.aura.moodTitle.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = report.title,
            style = MaterialTheme.typography.displaySmall,
            color = Color.White,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = report.subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.84f),
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(32.dp))
        val leadCover = report.topSongs.firstOrNull()?.coverArtPath
            ?: report.topArtists.firstOrNull()?.coverArtHint
        AlbumArtwork(
            localPath = leadCover,
            size = 192.dp,
            cornerRadius = 32.dp,
            tier = ArtworkTier.HERO
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "Tap right to advance  •  Hold to pause",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.64f)
        )
    }
}

@Composable
private fun TimeAndRhythmStorySlide(report: WrappedReport) {
    val animatedMinutes by animateIntAsState(
        targetValue = report.totalMinutes.toInt().coerceAtLeast(0),
        animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
        label = "wrapped_minutes_count"
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wrapped_slide_time"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "YOUR SOUNDTRACK BY THE NUMBERS",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.78f),
            letterSpacing = 1.5.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "%,d".format(animatedMinutes),
            style = MonoNumericStyle.copy(
                fontSize = 68.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White
            )
        )
        Text(
            text = "minutes listening (${report.formattedDuration})",
            style = MaterialTheme.typography.titleMedium,
            color = Color.White.copy(alpha = 0.86f)
        )
        Spacer(modifier = Modifier.height(28.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StoryStatTile(
                label = "Active Days",
                value = "${report.activeDays}",
                modifier = Modifier.weight(1f)
            )
            StoryStatTile(
                label = "Best Streak",
                value = "${report.longestStreakDays}d",
                modifier = Modifier.weight(1f)
            )
            StoryStatTile(
                label = "Completed",
                value = "${report.completionRatePercent}%",
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color.White.copy(alpha = 0.14f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.LocalFireDepartment,
                    contentDescription = null,
                    tint = Color(report.aura.secondaryArgb),
                    modifier = Modifier.size(28.dp)
                )
                Column {
                    Text(
                        text = "Peak ritual: ${report.peakTimeSlot.label}",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    val peakDayText = report.peakDayLabel?.let {
                        "Biggest day: $it (${report.peakDayMinutes} mins)"
                    } ?: "${report.uniqueSongCount} distinct tracks explored"
                    Text(
                        text = peakDayText,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.82f)
                    )
                }
            }
        }
    }
}

@Composable
private fun TopSongStorySlide(
    report: WrappedReport,
    onShareTopSong: () -> Unit
) {
    val song = report.topSongs.firstOrNull() ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wrapped_slide_top_song"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "YOUR #1 SONG",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.82f),
            letterSpacing = 1.8.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(20.dp))
        AlbumArtwork(
            localPath = song.coverArtPath,
            size = 228.dp,
            cornerRadius = 30.dp,
            tier = ArtworkTier.HERO
        )
        Spacer(modifier = Modifier.height(22.dp))
        Text(
            text = song.title,
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = song.artist,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White.copy(alpha = 0.82f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(16.dp))
        Surface(
            shape = CircleShape,
            color = Color.White.copy(alpha = 0.16f)
        ) {
            Text(
                text = "${song.playCount} plays  •  ${song.listenMinutes} mins on repeat",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        song.peakDayLabel?.let { peakDay ->
            if (song.peakDayPlays >= 2) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Most replayed on $peakDay (${song.peakDayPlays}x)",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.76f)
                )
            }
        }
        Spacer(modifier = Modifier.height(18.dp))
        OutlinedButton(
            onClick = onShareTopSong,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
        ) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Share #1 Song Card")
        }
    }
}

@Composable
private fun TopSongsListStorySlide(report: WrappedReport) {
    val topFive = report.topSongs.take(5)
    val maxPlays = (topFive.firstOrNull()?.playCount ?: 1).coerceAtLeast(1)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wrapped_slide_top_songs")
    ) {
        Text(
            text = "YOUR TOP 5 SONGS",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.80f),
            letterSpacing = 1.6.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Tracks that defined your rotation",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.ExtraBold
        )
        Spacer(modifier = Modifier.height(18.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            topFive.forEachIndexed { idx, song ->
                val ratio by animateFloatAsState(
                    targetValue = (song.playCount.toFloat() / maxPlays.toFloat()).coerceIn(0.18f, 1f),
                    animationSpec = tween(650 + idx * 90),
                    label = "song_bar_$idx"
                )
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.White.copy(alpha = 0.13f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "${idx + 1}",
                            style = MonoNumericStyle.copy(
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            ),
                            modifier = Modifier.width(22.dp),
                            textAlign = TextAlign.Center
                        )
                        AlbumArtwork(
                            localPath = song.coverArtPath,
                            size = 46.dp,
                            cornerRadius = 10.dp,
                            tier = ArtworkTier.THUMBNAIL
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.76f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.18f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(ratio)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }
                        Text(
                            text = "${song.playCount}x",
                            style = MonoNumericStyle.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopArtistsStorySlide(
    report: WrappedReport,
    artistAvatarUrls: Map<String, String> = emptyMap(),
    settledArtistAvatars: Set<String> = emptySet(),
    onRequestArtistAvatar: (String) -> Unit = {},
    onShareTopArtist: () -> Unit
) {
    val lead = report.topArtists.firstOrNull() ?: return
    val runnersUp = report.topArtists.drop(1).take(4)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wrapped_slide_top_artists"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "YOUR #1 ARTIST",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.80f),
            letterSpacing = 1.6.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(14.dp))
        com.example.ui.components.ArtistPortraitAvatar(
            artistName = lead.name,
            artistAvatarUrl = artistAvatarUrls[lead.name],
            isAvatarSettled = lead.name.trim() in settledArtistAvatars,
            fallbackCoverArt = lead.coverArtHint,
            onRequestArtistAvatar = onRequestArtistAvatar,
            size = 148.dp,
            tier = ArtworkTier.HERO
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = lead.name,
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        val loyaltyLine = buildString {
            append("${lead.listenMinutes} mins  •  ${lead.sharePercent}% of your listening")
            if (report.isYearly && lead.monthsAtNumberOne >= 2) {
                append("  •  #1 for ${lead.monthsAtNumberOne} months")
            }
        }
        Text(
            text = loyaltyLine,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.84f),
            textAlign = TextAlign.Center
        )

        if (runnersUp.isNotEmpty()) {
            Spacer(modifier = Modifier.height(18.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.White.copy(alpha = 0.13f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    runnersUp.forEachIndexed { idx, artist ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "#${idx + 2}",
                                style = MonoNumericStyle.copy(fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.8f)),
                                modifier = Modifier.width(34.dp)
                            )
                            Text(
                                text = artist.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${artist.listenMinutes}m",
                                style = MonoNumericStyle.copy(color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp)
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        OutlinedButton(
            onClick = onShareTopArtist,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
        ) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Share #1 Artist Card")
        }
    }
}

@Composable
private fun SoundPaletteStorySlide(report: WrappedReport) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wrapped_slide_palette")
    ) {
        Text(
            text = "SOUND PALETTE & CLOCK",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.80f),
            letterSpacing = 1.6.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "When and what moved you",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.ExtraBold
        )
        Spacer(modifier = Modifier.height(18.dp))

        if (report.topGenres.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color.White.copy(alpha = 0.13f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "TOP GENRES",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.75f),
                        letterSpacing = 1.2.sp,
                        fontWeight = FontWeight.Bold
                    )
                    report.topGenres.take(5).forEach { g ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = g.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${g.percent}%",
                                    style = MonoNumericStyle.copy(color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.18f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(g.share.coerceIn(0.08f, 1f))
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        // 24-Hour Circadian Sparkline
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color.White.copy(alpha = 0.13f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "24-HOUR LISTENING RHYTHM",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.75f),
                    letterSpacing = 1.2.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Peak window: ${report.peakTimeSlot.label} (${formatWrappedHour(report.peakHour)})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(14.dp))
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(86.dp)
                ) {
                    val values = if (report.hourlyMinutes.size == 24) report.hourlyMinutes else List(24) { 0f }
                    val maxVal = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
                    val gap = 3.dp.toPx()
                    val barW = ((size.width - gap * 23) / 24f).coerceAtLeast(2f)
                    values.forEachIndexed { h, v ->
                        val ratio = (v / maxVal).coerceIn(0f, 1f)
                        val barH = (size.height * (0.12f + 0.88f * ratio)).coerceAtLeast(4.dp.toPx())
                        val x = h * (barW + gap)
                        drawRoundRect(
                            color = if (h == report.peakHour) Color.White else Color.White.copy(alpha = 0.42f),
                            topLeft = Offset(x, size.height - barH),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf("12a", "6a", "12p", "6p", "11p").forEach { label ->
                        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.65f))
                    }
                }
            }
        }
    }
}

@Composable
private fun YearlyErasStorySlide(report: WrappedReport) {
    val eras = report.monthlyEras
    val maxMins = (eras.maxOfOrNull { it.listenMinutes } ?: 1L).coerceAtLeast(1L)
    val activeEras = eras.filter { it.sessionCount > 0 }.sortedByDescending { it.listenMinutes }.take(4)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wrapped_slide_eras")
    ) {
        Text(
            text = "YOUR ${report.period.year} MUSICAL ERAS",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.80f),
            letterSpacing = 1.6.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "How your sound evolved month by month",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.ExtraBold
        )
        Spacer(modifier = Modifier.height(18.dp))

        // 12-Month Bar Chart
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color.White.copy(alpha = 0.13f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    eras.forEach { era ->
                        val frac = if (era.listenMinutes > 0L) {
                            (era.listenMinutes.toFloat() / maxMins.toFloat()).coerceIn(0.14f, 1f)
                        } else 0.06f
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((84f * frac).dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (era.sessionCount > 0) Color(era.auraArgb)
                                        else Color.White.copy(alpha = 0.16f)
                                    )
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = era.monthShortLabel.take(1),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            activeEras.forEach { era ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White.copy(alpha = 0.13f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(era.auraArgb))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${era.monthShortLabel} • ${era.seasonLabel}",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = era.topArtist?.let { "Led by $it" } ?: "${era.sessionCount} sessions",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "${era.listenMinutes}m",
                            style = MonoNumericStyle.copy(color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MilestonesStorySlide(report: WrappedReport) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wrapped_slide_milestones")
    ) {
        Text(
            text = "YEAR MILESTONES",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.80f),
            letterSpacing = 1.6.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Moments that stood out",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.ExtraBold
        )
        Spacer(modifier = Modifier.height(18.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            report.milestones.take(4).forEach { m ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = m.badgeLabel,
                                style = MonoNumericStyle.copy(
                                    color = Color.White,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.sp
                                ),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = m.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = m.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.80f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonaFinaleStorySlide(
    report: WrappedReport,
    onShareCard: () -> Unit,
    onSavePlaylist: () -> Unit,
    onOpenSummary: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wrapped_slide_persona"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "YOUR LISTENING PERSONA",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.80f),
            letterSpacing = 1.8.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = report.archetype.title,
            style = MaterialTheme.typography.displaySmall,
            color = Color.White,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = report.archetype.tagline,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White.copy(alpha = 0.88f),
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(14.dp))
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color.White.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = report.archetype.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.92f)
                )
                Text(
                    text = report.archetypeProof,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.78f),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Spacer(modifier = Modifier.height(22.dp))
        Button(
            onClick = onShareCard,
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.White,
                contentColor = Color(0xFF0A0C12)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("wrapped_story_share_button")
        ) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Share Wrapped Poster", fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onSavePlaylist,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("wrapped_story_save_playlist_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save Playlist", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = onOpenSummary,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("wrapped_story_open_summary_button")
            ) {
                Icon(Icons.Filled.Dashboard, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Full Summary", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun StoryStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.White.copy(alpha = 0.14f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MonoNumericStyle.copy(
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.76f)
            )
        }
    }
}

internal fun formatWrappedHour(hour: Int): String {
    val h = hour.coerceIn(0, 23)
    return when {
        h == 0 -> "12 AM"
        h < 12 -> "$h AM"
        h == 12 -> "12 PM"
        else -> "${h - 12} PM"
    }
}
