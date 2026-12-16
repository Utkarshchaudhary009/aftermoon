package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.discovery.GenreShareStat
import com.example.data.discovery.InsightArtistStat
import com.example.data.discovery.InsightSongStat
import com.example.data.discovery.InsightsTimeframe
import com.example.data.discovery.ListeningInsightsSnapshot
import com.example.data.discovery.TimeOfDaySlot
import com.example.data.discovery.WrappedArchiveState
import com.example.data.discovery.WrappedPeriod
import com.example.data.local.TrackEntity
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.ArtistPortraitAvatar
import com.example.ui.components.ArtworkTier
import com.example.ui.components.InsightsWrappedArchiveSection
import com.example.ui.theme.GenreSpectrumPalette
import com.example.ui.theme.MonoNumericStyle
import kotlin.math.roundToInt

/**
 * Compact 24-hour Canvas sparkline rendered inside the Settings "Your Taste Profile" gateway card.
 */
@Composable
fun MiniHourlySparkline(
    hourlyMinutes: List<Float>,
    peakHour: Int,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.24f)
    Canvas(modifier = modifier) {
        val values = if (hourlyMinutes.size == 24) hourlyMinutes else List(24) { 0f }
        val maxVal = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
        val count = values.size
        val gap = 3.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        values.forEachIndexed { idx, value ->
            val ratio = (value / maxVal).coerceIn(0f, 1f)
            val barH = (size.height * (0.14f + 0.86f * ratio)).coerceAtLeast(3.dp.toPx())
            val left = idx * (barWidth + gap)
            val top = size.height - barH
            val isPeak = idx == peakHour && value > 0f
            drawRoundRect(
                color = when {
                    isPeak -> accent
                    value > 0f -> accent.copy(alpha = 0.42f + 0.38f * ratio)
                    else -> muted
                },
                topLeft = Offset(left, top),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListeningInsightsScreen(
    insights: ListeningInsightsSnapshot,
    selectedTimeframe: InsightsTimeframe,
    onSelectTimeframe: (InsightsTimeframe) -> Unit,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onPlayTrack: (TrackEntity) -> Unit,
    onSearchAndPlaySong: (title: String, artist: String) -> Unit,
    onEditTasteArtists: () -> Unit,
    onResetTasteHistory: () -> Unit,
    wrappedArchiveState: WrappedArchiveState = WrappedArchiveState(),
    onOpenWrappedStory: (WrappedPeriod) -> Unit = {},
    onOpenWrappedSummary: (WrappedPeriod) -> Unit = {},
    artistAvatarUrls: Map<String, String> = emptyMap(),
    settledArtistAvatars: Set<String> = emptySet(),
    onRequestArtistAvatar: (String) -> Unit = {},
    bottomContentPadding: Dp = 96.dp
) {
    BackHandler(onBack = onBack)

    // Proactively warm portraits for Top Artists (#1, #2, #3 and runners-up)
    androidx.compose.runtime.LaunchedEffect(insights.topArtists) {
        insights.topArtists.take(10).forEach { artist ->
            val key = artist.name.trim()
            if (key.isNotEmpty() && !artistAvatarUrls.containsKey(key) && key !in settledArtistAvatars) {
                onRequestArtistAvatar(key)
            }
        }
    }

    var showAllArtistsSheet by remember { mutableStateOf(false) }
    var showAllSongsSheet by remember { mutableStateOf(false) }
    var selectedHourIndex by remember(selectedTimeframe) { mutableStateOf<Int?>(null) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    ) {
        val isWide = maxWidth >= 680.dp

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = if (isWide) 24.dp else 18.dp,
                end = if (isWide) 24.dp else 18.dp,
                top = 8.dp,
                bottom = bottomContentPadding + 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Editorial Header
            item(key = "insights_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("insights_back_btn")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to Settings",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Listening Insights",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }

                    Surface(
                        onClick = onEditTasteArtists,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.testTag("insights_edit_taste_btn")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Taste",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Permanent AfterLife Wrapped Archive (Yearly + Monthly Story & Summary)
            item(key = "insights_wrapped_archive") {
                InsightsWrappedArchiveSection(
                    archiveState = wrappedArchiveState,
                    onOpenWrappedStory = onOpenWrappedStory,
                    onOpenWrappedSummary = onOpenWrappedSummary
                )
            }

            // Segmented Timeframe Pill Switcher
            item(key = "insights_timeframe") {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        InsightsTimeframe.entries.forEach { tf ->
                            val selected = tf == selectedTimeframe
                            Surface(
                                onClick = { onSelectTimeframe(tf) },
                                shape = CircleShape,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                                    .testTag("insights_tf_${tf.name.lowercase()}")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = tf.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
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
            }

            if (!insights.hasData) {
                item(key = "insights_empty") {
                    InsightsEmptyPoster(
                        onEditTasteArtists = onEditTasteArtists
                    )
                }
            } else {
                // Bento Grid Top: Hero Card + 24-Hour Rhythm
                if (isWide) {
                    item(key = "insights_bento_top") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            InsightsHeroPosterCard(
                                insights = insights,
                                modifier = Modifier.weight(1f)
                            )
                            HourlyRhythmCard(
                                insights = insights,
                                selectedHour = selectedHourIndex,
                                onSelectHour = { selectedHourIndex = it },
                                modifier = Modifier.weight(1.2f)
                            )
                        }
                    }
                } else {
                    item(key = "insights_hero") {
                        InsightsHeroPosterCard(insights = insights)
                    }
                    item(key = "insights_hourly") {
                        HourlyRhythmCard(
                            insights = insights,
                            selectedHour = selectedHourIndex,
                            onSelectHour = { selectedHourIndex = it }
                        )
                    }
                }

                // Top Artists Podium + Ranked Preview
                if (insights.topArtists.isNotEmpty()) {
                    item(key = "insights_top_artists") {
                        TopArtistsVisualCard(
                            artists = insights.topArtists,
                            artistAvatarUrls = artistAvatarUrls,
                            settledArtistAvatars = settledArtistAvatars,
                            onRequestArtistAvatar = onRequestArtistAvatar,
                            onOpenArtist = onOpenArtist,
                            onOpenMore = { showAllArtistsSheet = true }
                        )
                    }
                }

                // Top Songs with Exact Play Counts & Proportional Bars
                if (insights.topSongs.isNotEmpty()) {
                    item(key = "insights_top_songs") {
                        TopSongsVisualCard(
                            songs = insights.topSongs,
                            onSongClick = { song ->
                                if (song.trackEntity != null) {
                                    onPlayTrack(song.trackEntity)
                                } else {
                                    onSearchAndPlaySong(song.title, song.artist)
                                }
                            },
                            onOpenMore = { showAllSongsSheet = true }
                        )
                    }
                }

                // Weekly Pulse + Sound DNA Side-by-Side
                item(key = "insights_pulse_and_dna") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        WeeklyPulseCard(
                            weekdayMinutes = insights.weekdayMinutes,
                            peakWeekdayIndex = insights.peakWeekdayIndex,
                            modifier = Modifier.weight(1f)
                        )
                        SoundDnaCard(
                            genres = insights.genreShares,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Subtle Footer Reset Action
                item(key = "insights_reset_footer") {
                    Spacer(Modifier.height(4.dp))
                    FilledTonalButton(
                        onClick = onResetTasteHistory,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .testTag("insights_reset_history_btn")
                    ) {
                        Icon(Icons.Filled.DeleteOutline, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Reset Listening History", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }

    // "More ›" Full Ranked Artists Sheet
    if (showAllArtistsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAllArtistsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0) }
        ) {
            val maxPlays = (insights.topArtists.firstOrNull()?.playCount ?: 1).coerceAtLeast(1)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp)
            ) {
                Text(
                    text = "Top Artists · ${selectedTimeframe.label}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(insights.topArtists, key = { _, a -> a.name }) { idx, artist ->
                        ArtistRankRow(
                            rank = idx + 1,
                            artist = artist,
                            maxPlays = maxPlays,
                            artistAvatarUrl = artistAvatarUrls[artist.name],
                            isAvatarSettled = artist.name.trim() in settledArtistAvatars,
                            onRequestArtistAvatar = onRequestArtistAvatar,
                            onClick = {
                                showAllArtistsSheet = false
                                onOpenArtist(artist.name)
                            }
                        )
                    }
                }
            }
        }
    }

    // "More ›" Full Ranked Top Songs Sheet
    if (showAllSongsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAllSongsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0) }
        ) {
            val maxPlays = (insights.topSongs.firstOrNull()?.playCount ?: 1).coerceAtLeast(1)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp)
            ) {
                Text(
                    text = "Top Songs · ${selectedTimeframe.label}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(440.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(insights.topSongs, key = { _, s -> s.key }) { idx, song ->
                        SongRankRow(
                            rank = idx + 1,
                            song = song,
                            maxPlays = maxPlays,
                            onClick = {
                                showAllSongsSheet = false
                                if (song.trackEntity != null) {
                                    onPlayTrack(song.trackEntity)
                                } else {
                                    onSearchAndPlaySong(song.title, song.artist)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InsightsHeroPosterCard(
    insights: ListeningInsightsSnapshot,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val container = MaterialTheme.colorScheme.primaryContainer
    val surfaceHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    val animatedCompletion by animateFloatAsState(
        targetValue = insights.completionRatePercent / 100f,
        animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing),
        label = "completion_ring_sweep"
    )

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = surfaceHigh,
        border = BorderStroke(0.75.dp, primary.copy(alpha = 0.25f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("insights_hero_card")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            container.copy(alpha = 0.85f),
                            surfaceHigh
                        )
                    )
                )
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "TIME LISTENED",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        AnimatedContent(
                            targetState = insights.formattedListenTime,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "listen_time_hero"
                        ) { timeLabel ->
                            Text(
                                text = timeLabel,
                                style = MonoNumericStyle.copy(
                                    fontSize = 40.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = (-1.2).sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                        Text(
                            text = "${insights.totalSessions} plays",
                            style = MonoNumericStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Apple Fitness-style Completion Rate Gauge
                    Box(
                        modifier = Modifier.size(86.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val trackBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val strokeW = 9.dp.toPx()
                            val inset = strokeW / 2f
                            val arcSize = Size(size.width - strokeW, size.height - strokeW)
                            drawArc(
                                color = trackBg,
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = arcSize,
                                style = Stroke(width = strokeW, cap = StrokeCap.Round)
                            )
                            drawArc(
                                color = primary,
                                startAngle = -90f,
                                sweepAngle = (animatedCompletion * 360f).coerceAtLeast(if (insights.totalSessions > 0) 10f else 0f),
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = arcSize,
                                style = Stroke(width = strokeW, cap = StrokeCap.Round)
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${insights.completionRatePercent}%",
                                style = MonoNumericStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Finished",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Iconic Visual Badges (Streak + Peak Vibe)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.LocalFireDepartment,
                                contentDescription = null,
                                tint = primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (insights.currentStreakDays > 0) {
                                    "${insights.currentStreakDays}d Streak"
                                } else {
                                    "Start Streak"
                                },
                                style = MonoNumericStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            val isNightVibe = insights.peakTimeSlot == TimeOfDaySlot.LATE_NIGHT ||
                                insights.peakTimeSlot == TimeOfDaySlot.EVENING
                            Icon(
                                imageVector = if (isNightVibe) Icons.Filled.Bedtime else Icons.Filled.WbSunny,
                                contentDescription = null,
                                tint = primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = insights.peakTimeSlot.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HourlyRhythmCard(
    insights: ListeningInsightsSnapshot,
    selectedHour: Int?,
    onSelectHour: (Int?) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val primary = MaterialTheme.colorScheme.primary
    val inactiveBar = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f)
    val guideLine = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    val inspectedHour = selectedHour ?: insights.peakHour
    val inspectedMinutes = insights.hourlyMinutes.getOrElse(inspectedHour) { 0f }
    val inspectedPlays = insights.hourlySessions.getOrElse(inspectedHour) { 0 }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .testTag("insights_hourly_chart_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "RHYTHM BY HOUR",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Live Peak / Tapped Hour Readout Pill
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    val minsText = if (inspectedMinutes >= 1f) {
                        "${inspectedMinutes.roundToInt()}m"
                    } else if (inspectedPlays > 0) {
                        "<1m"
                    } else {
                        "0m"
                    }
                    Text(
                        text = "${formatHourShort(inspectedHour)} · $minsText · ${inspectedPlays}×",
                        style = MonoNumericStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Interactive 24-Bar Canvas Chart
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .pointerInput(insights.hourlyMinutes) {
                        detectTapGestures { offset ->
                            val idx = ((offset.x / size.width.coerceAtLeast(1)) * 24f)
                                .toInt()
                                .coerceIn(0, 23)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectHour(if (selectedHour == idx) null else idx)
                        }
                    }
            ) {
                val values = if (insights.hourlyMinutes.size == 24) insights.hourlyMinutes else List(24) { 0f }
                val maxVal = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
                val barGap = 4.dp.toPx()
                val barW = ((size.width - barGap * 23f) / 24f).coerceAtLeast(3f)

                // Subtle horizontal baseline & mid-guide
                drawLine(
                    color = guideLine,
                    start = Offset(0f, size.height * 0.5f),
                    end = Offset(size.width, size.height * 0.5f),
                    strokeWidth = 0.75.dp.toPx()
                )
                drawLine(
                    color = guideLine,
                    start = Offset(0f, size.height - 1f),
                    end = Offset(size.width, size.height - 1f),
                    strokeWidth = 1.dp.toPx()
                )

                values.forEachIndexed { hour, mins ->
                    val ratio = (mins / maxVal).coerceIn(0f, 1f)
                    val barH = if (mins > 0f) {
                        (size.height * (0.14f + 0.84f * ratio)).coerceAtLeast(8.dp.toPx())
                    } else {
                        5.dp.toPx()
                    }
                    val left = hour * (barW + barGap)
                    val top = size.height - barH
                    val isSelected = hour == inspectedHour
                    val isPeak = hour == insights.peakHour && mins > 0f

                    if (isSelected && mins > 0f) {
                        drawRoundRect(
                            color = primary.copy(alpha = 0.18f),
                            topLeft = Offset(left - 2.dp.toPx(), top - 4.dp.toPx()),
                            size = Size(barW + 4.dp.toPx(), barH + 4.dp.toPx()),
                            cornerRadius = CornerRadius(barW)
                        )
                    }

                    val fillColor = when {
                        isSelected -> primary
                        isPeak -> primary.copy(alpha = 0.88f)
                        mins > 0f -> primary.copy(alpha = 0.32f + 0.45f * ratio)
                        else -> inactiveBar
                    }
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset(left, top),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f)
                    )
                }
            }

            // Clean Horizon Time Labels
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("12a", "6a", "12p", "6p", "11p").forEach { label ->
                    Text(
                        text = label,
                        style = MonoNumericStyle.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TopArtistsVisualCard(
    artists: List<InsightArtistStat>,
    artistAvatarUrls: Map<String, String>,
    settledArtistAvatars: Set<String>,
    onRequestArtistAvatar: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenMore: () -> Unit
) {
    val maxPlays = (artists.firstOrNull()?.playCount ?: 1).coerceAtLeast(1)
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("insights_top_artists_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TOP ARTISTS",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (artists.size > 3) {
                    TextButton(
                        onClick = onOpenMore,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("insights_artists_more_btn")
                    ) {
                        Text(
                            text = "More",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "See all top artists",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Apple-Style Circular Podium (#2 - #1 - #3) with real artist portraits
            val podium = artists.take(3)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Bottom
            ) {
                if (podium.size >= 2) {
                    val second = podium[1]
                    ArtistPodiumSlot(
                        rank = 2,
                        artist = second,
                        avatarSize = 68.dp,
                        isCrown = false,
                        artistAvatarUrl = artistAvatarUrls[second.name],
                        isAvatarSettled = second.name.trim() in settledArtistAvatars,
                        onRequestArtistAvatar = onRequestArtistAvatar,
                        onClick = { onOpenArtist(second.name) },
                        modifier = Modifier.weight(1f)
                    )
                }
                val first = podium[0]
                ArtistPodiumSlot(
                    rank = 1,
                    artist = first,
                    avatarSize = 86.dp,
                    isCrown = true,
                    artistAvatarUrl = artistAvatarUrls[first.name],
                    isAvatarSettled = first.name.trim() in settledArtistAvatars,
                    onRequestArtistAvatar = onRequestArtistAvatar,
                    onClick = { onOpenArtist(first.name) },
                    modifier = Modifier.weight(1.15f)
                )
                if (podium.size >= 3) {
                    val third = podium[2]
                    ArtistPodiumSlot(
                        rank = 3,
                        artist = third,
                        avatarSize = 64.dp,
                        isCrown = false,
                        artistAvatarUrl = artistAvatarUrls[third.name],
                        isAvatarSettled = third.name.trim() in settledArtistAvatars,
                        onRequestArtistAvatar = onRequestArtistAvatar,
                        onClick = { onOpenArtist(third.name) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Ranks #4 & #5 with Proportional Mini Bars
            val runnersUp = artists.drop(3).take(2)
            if (runnersUp.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    runnersUp.forEachIndexed { idx, artist ->
                        ArtistRankRow(
                            rank = idx + 4,
                            artist = artist,
                            maxPlays = maxPlays,
                            artistAvatarUrl = artistAvatarUrls[artist.name],
                            isAvatarSettled = artist.name.trim() in settledArtistAvatars,
                            onRequestArtistAvatar = onRequestArtistAvatar,
                            onClick = { onOpenArtist(artist.name) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistPodiumSlot(
    rank: Int,
    artist: InsightArtistStat,
    avatarSize: Dp,
    isCrown: Boolean,
    artistAvatarUrl: String?,
    isAvatarSettled: Boolean,
    onRequestArtistAvatar: (String) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp)
            .testTag("insights_podium_artist_$rank"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Box(
                modifier = Modifier
                    .size(avatarSize)
                    .clip(CircleShape)
                    .border(
                        width = if (isCrown) 2.5.dp else 1.2.dp,
                        color = if (isCrown) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        shape = CircleShape
                    )
                    .padding(if (isCrown) 3.dp else 0.dp)
            ) {
                ArtistPortraitAvatar(
                    artistName = artist.name,
                    artistAvatarUrl = artistAvatarUrl,
                    isAvatarSettled = isAvatarSettled,
                    fallbackCoverArt = artist.coverArtHint,
                    onRequestArtistAvatar = onRequestArtistAvatar,
                    size = avatarSize,
                    tier = ArtworkTier.PORTRAIT,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Surface(
                shape = CircleShape,
                color = if (isCrown) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.size(24.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "$rank",
                        style = MonoNumericStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Black),
                        color = if (isCrown) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Text(
            text = artist.name,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (isCrown) FontWeight.Bold else FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )

        Surface(
            shape = CircleShape,
            color = if (isCrown) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        ) {
            Text(
                text = "${artist.playCount}×",
                style = MonoNumericStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (isCrown) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun ArtistRankRow(
    rank: Int,
    artist: InsightArtistStat,
    maxPlays: Int,
    artistAvatarUrl: String?,
    isAvatarSettled: Boolean,
    onRequestArtistAvatar: (String) -> Unit,
    onClick: () -> Unit
) {
    val ratio = (artist.playCount.toFloat() / maxPlays.coerceAtLeast(1).toFloat()).coerceIn(0.08f, 1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$rank",
            style = MonoNumericStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(24.dp)
        )
        ArtistPortraitAvatar(
            artistName = artist.name,
            artistAvatarUrl = artistAvatarUrl,
            isAvatarSettled = isAvatarSettled,
            fallbackCoverArt = artist.coverArtHint,
            onRequestArtistAvatar = onRequestArtistAvatar,
            size = 40.dp,
            tier = ArtworkTier.THUMBNAIL
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = artist.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(ratio)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "${artist.playCount}×",
            style = MonoNumericStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun TopSongsVisualCard(
    songs: List<InsightSongStat>,
    onSongClick: (InsightSongStat) -> Unit,
    onOpenMore: () -> Unit
) {
    val maxPlays = (songs.firstOrNull()?.playCount ?: 1).coerceAtLeast(1)
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("insights_top_songs_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TOP SONGS",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (songs.size > 5) {
                    TextButton(
                        onClick = onOpenMore,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("insights_songs_more_btn")
                    ) {
                        Text(
                            text = "More",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "See all top songs",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            songs.take(5).forEachIndexed { idx, song ->
                SongRankRow(
                    rank = idx + 1,
                    song = song,
                    maxPlays = maxPlays,
                    onClick = { onSongClick(song) }
                )
            }
        }
    }
}

@Composable
private fun SongRankRow(
    rank: Int,
    song: InsightSongStat,
    maxPlays: Int,
    onClick: () -> Unit
) {
    val ratio = (song.playCount.toFloat() / maxPlays.coerceAtLeast(1).toFloat()).coerceIn(0.08f, 1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp)
            .testTag("insights_song_row_$rank"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$rank",
            style = MonoNumericStyle.copy(
                fontSize = 14.sp,
                fontWeight = if (rank == 1) FontWeight.Black else FontWeight.Bold
            ),
            color = if (rank == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(24.dp)
        )
        Box(contentAlignment = Alignment.Center) {
            AlbumArtwork(
                localPath = song.coverArtPath,
                size = 46.dp,
                cornerRadius = 11.dp,
                tier = ArtworkTier.THUMBNAIL,
                fallbackSeed = song.title
            )
            if (rank == 1) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.88f),
                    modifier = Modifier.size(20.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = song.artist,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(ratio)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(
                            if (rank == 1) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                        )
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Surface(
            shape = CircleShape,
            color = if (rank == 1) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        ) {
            Text(
                text = "${song.playCount}×",
                style = MonoNumericStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                color = if (rank == 1) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun WeeklyPulseCard(
    weekdayMinutes: List<Float>,
    peakWeekdayIndex: Int,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f)
    val dayLetters = listOf("M", "T", "W", "T", "F", "S", "S")
    val dayNames = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.testTag("insights_weekly_pulse_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "WEEKLY PULSE",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp)
            ) {
                val vals = if (weekdayMinutes.size == 7) weekdayMinutes else List(7) { 0f }
                val maxV = (vals.maxOrNull() ?: 0f).coerceAtLeast(1f)
                val gap = 7.dp.toPx()
                val w = ((size.width - gap * 6f) / 7f).coerceAtLeast(6f)
                vals.forEachIndexed { idx, mins ->
                    val ratio = (mins / maxV).coerceIn(0f, 1f)
                    val h = if (mins > 0f) {
                        (size.height * (0.18f + 0.82f * ratio)).coerceAtLeast(8.dp.toPx())
                    } else {
                        6.dp.toPx()
                    }
                    val left = idx * (w + gap)
                    drawRoundRect(
                        color = when {
                            idx == peakWeekdayIndex && mins > 0f -> primary
                            mins > 0f -> primary.copy(alpha = 0.45f)
                            else -> muted
                        },
                        topLeft = Offset(left, size.height - h),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(w / 2f)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                dayLetters.forEachIndexed { idx, letter ->
                    Text(
                        text = letter,
                        style = MonoNumericStyle.copy(
                            fontSize = 11.sp,
                            fontWeight = if (idx == peakWeekdayIndex) FontWeight.Bold else FontWeight.Normal
                        ),
                        color = if (idx == peakWeekdayIndex) primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = "Peak · ${dayNames.getOrElse(peakWeekdayIndex) { "Fri" }}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun SoundDnaCard(
    genres: List<GenreShareStat>,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.testTag("insights_sound_dna_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "SOUND DNA",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (genres.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(98.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Play more tracks to reveal your genre mix",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                // Stacked Proportional Color Spectrum Capsule
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(CircleShape),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    genres.forEachIndexed { idx, g ->
                        Box(
                            modifier = Modifier
                                .weight(g.share.coerceAtLeast(0.08f))
                                .fillMaxHeight()
                                .background(GenreSpectrumPalette[idx % GenreSpectrumPalette.size])
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    genres.take(4).forEachIndexed { idx, g ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(GenreSpectrumPalette[idx % GenreSpectrumPalette.size])
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = g.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "${g.percent}%",
                                style = MonoNumericStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InsightsEmptyPoster(
    onEditTasteArtists: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
            Text(
                text = "Your Listening Story Starts Here",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Play a few songs to unlock your 24-hour rhythm, artist podium, and top play counts.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            FilledTonalButton(
                onClick = onEditTasteArtists,
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text("Pick Favorite Artists")
            }
        }
    }
}

private fun formatHourShort(hour24: Int): String {
    val h = hour24.coerceIn(0, 23)
    return when {
        h == 0 -> "12 AM"
        h < 12 -> "$h AM"
        h == 12 -> "12 PM"
        else -> "${h - 12} PM"
    }
}
