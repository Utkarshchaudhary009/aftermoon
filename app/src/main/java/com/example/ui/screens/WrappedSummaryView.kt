package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.discovery.WrappedArchiveState
import com.example.data.discovery.WrappedPeriod
import com.example.data.discovery.WrappedReport
import com.example.data.discovery.WrappedSongStat
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.ArtworkTier
import com.example.ui.theme.MonoNumericStyle
import com.example.util.WrappedShareCardKind

/**
 * Scrollable Material 3 Summary View for any Monthly or Yearly AfterLife Wrapped report.
 * Includes an inline Period Switcher, shareable card style picker, Save Top Songs playlist CTA,
 * playable Top Songs list, clickable Top Artists, 12-Month Eras chart (Yearly), and Sound Palette.
 */
@Composable
fun WrappedSummaryView(
    report: WrappedReport,
    archiveState: WrappedArchiveState,
    onSelectPeriod: (WrappedPeriod) -> Unit,
    onReplayStory: () -> Unit,
    onShareCard: (WrappedShareCardKind) -> Unit,
    onSavePlaylist: () -> Unit,
    onPlaySong: (WrappedSongStat) -> Unit,
    onOpenArtist: (String) -> Unit,
    onClose: () -> Unit,
    artistAvatarUrls: Map<String, String> = emptyMap(),
    settledArtistAvatars: Set<String> = emptySet(),
    onRequestArtistAvatar: (String) -> Unit = {}
) {
    var selectedCardKind by remember(report.period.key) { mutableStateOf(WrappedShareCardKind.SUMMARY_POSTER) }
    val allPeriods = remember(archiveState) {
        (archiveState.yearlyEntries + archiveState.monthlyEntries).map { it.period }
    }
    val auraPrimary = Color(report.aura.primaryArgb)
    val auraSecondary = Color(report.aura.secondaryArgb)
    val auraTertiary = Color(report.aura.tertiaryArgb)

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("wrapped_summary_root"),
        color = MaterialTheme.colorScheme.background
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            val isWide = maxWidth >= 720.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 880.dp)
                    .align(Alignment.TopCenter)
            ) {
                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("wrapped_summary_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Close Wrapped summary"
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AfterLife Wrapped",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = report.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilledTonalButton(
                        onClick = onReplayStory,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("wrapped_replay_story_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Watch Story")
                    }
                }

                // Inline Period Switcher
                if (allPeriods.size > 1) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wrapped_period_switcher")
                    ) {
                        items(allPeriods, key = { it.key }) { period ->
                            val isSelected = period.key == report.period.key
                            FilterChip(
                                selected = isSelected,
                                onClick = { onSelectPeriod(period) },
                                label = {
                                    Text(
                                        text = if (period is WrappedPeriod.Yearly) "${period.year} Year" else period.shortLabel,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                modifier = Modifier.testTag("wrapped_period_chip_${period.key}")
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Hero Aura Summary Card + Save/Share Actions
                    item(key = "hero_card") {
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = Color.Transparent,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(auraPrimary, auraSecondary, auraTertiary)
                                        )
                                    )
                                    .padding(20.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        val artPath = report.topSongs.firstOrNull()?.coverArtPath
                                            ?: report.topArtists.firstOrNull()?.coverArtHint
                                        AlbumArtwork(
                                            localPath = artPath,
                                            size = 84.dp,
                                            cornerRadius = 18.dp,
                                            tier = ArtworkTier.PORTRAIT
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = report.aura.moodTitle.uppercase(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White.copy(alpha = 0.85f),
                                                letterSpacing = 1.4.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = report.title,
                                                style = MaterialTheme.typography.headlineSmall,
                                                color = Color.White,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                            Text(
                                                text = "${report.formattedDuration} • ${report.uniqueSongCount} songs • ${report.uniqueArtistCount} artists",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color.White.copy(alpha = 0.9f)
                                            )
                                        }
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = Color.Black.copy(alpha = 0.24f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.AutoAwesome,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Column {
                                                Text(
                                                    text = report.archetype.title,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = report.archetypeProof,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = Color.White.copy(alpha = 0.85f)
                                                )
                                            }
                                        }
                                    }

                                    // Card style picker for sharing
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        items(WrappedShareCardKind.entries) { kind ->
                                            val chosen = selectedCardKind == kind
                                            Surface(
                                                onClick = { selectedCardKind = kind },
                                                shape = CircleShape,
                                                color = if (chosen) Color.White else Color.White.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = kind.label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (chosen) Color(0xFF0A0C12) else Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Button(
                                            onClick = { onShareCard(selectedCardKind) },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = Color.White,
                                                contentColor = Color(0xFF0A0C12)
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("wrapped_share_card_button")
                                        ) {
                                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Share Card", fontWeight = FontWeight.Bold, maxLines = 1)
                                        }
                                        Button(
                                            onClick = onSavePlaylist,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = Color.Black.copy(alpha = 0.34f),
                                                contentColor = Color.White
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("wrapped_save_playlist_button")
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Save Playlist", fontWeight = FontWeight.Bold, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Key Metrics Grid
                    item(key = "metrics_row") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SummaryMetricCard(
                                label = "Minutes",
                                value = "%,d".format(report.totalMinutes),
                                modifier = Modifier.weight(1f)
                            )
                            SummaryMetricCard(
                                label = "Active Days",
                                value = "${report.activeDays}",
                                modifier = Modifier.weight(1f)
                            )
                            SummaryMetricCard(
                                label = "Best Streak",
                                value = "${report.longestStreakDays}d",
                                modifier = Modifier.weight(1f)
                            )
                            if (isWide) {
                                SummaryMetricCard(
                                    label = "Completion",
                                    value = "${report.completionRatePercent}%",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // Top Artists Section
                    if (report.topArtists.isNotEmpty()) {
                        item(key = "top_artists_section") {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = "Top Artists",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    report.topArtists.take(8).forEachIndexed { idx, artist ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable { onOpenArtist(artist.name) }
                                                .padding(vertical = 6.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Text(
                                                text = "${idx + 1}",
                                                style = MonoNumericStyle.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary
                                                ),
                                                modifier = Modifier.width(24.dp)
                                            )
                                            com.example.ui.components.ArtistPortraitAvatar(
                                                artistName = artist.name,
                                                artistAvatarUrl = artistAvatarUrls[artist.name],
                                                isAvatarSettled = artist.name.trim() in settledArtistAvatars,
                                                fallbackCoverArt = artist.coverArtHint,
                                                onRequestArtistAvatar = onRequestArtistAvatar,
                                                size = 44.dp,
                                                tier = ArtworkTier.THUMBNAIL
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = artist.name,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${artist.playCount} plays • ${artist.sharePercent}% share",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = "${artist.listenMinutes}m",
                                                style = MonoNumericStyle.copy(
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Top Songs Section (playable)
                    if (report.topSongs.isNotEmpty()) {
                        item(key = "top_songs_section") {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "Top Songs",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    report.topSongs.take(15).forEachIndexed { idx, song ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable { onPlaySong(song) }
                                                .padding(vertical = 6.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Text(
                                                text = "${idx + 1}",
                                                style = MonoNumericStyle.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary
                                                ),
                                                modifier = Modifier.width(24.dp)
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
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = song.artist,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text(
                                                    text = "${song.playCount}x",
                                                    style = MonoNumericStyle.copy(
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                )
                                                Text(
                                                    text = "${song.listenMinutes}m",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Yearly 12-Month Musical Eras Section
                    if (report.isYearly && report.monthlyEras.any { it.sessionCount > 0 }) {
                        item(key = "yearly_eras_section") {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = "${report.period.year} Month by Month",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val maxEraMins = (report.monthlyEras.maxOfOrNull { it.listenMinutes } ?: 1L).coerceAtLeast(1L)
                                    report.monthlyEras.filter { it.sessionCount > 0 }.forEach { era ->
                                        val frac = (era.listenMinutes.toFloat() / maxEraMins.toFloat()).coerceIn(0.08f, 1f)
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "${era.monthShortLabel} — ${era.topArtist ?: era.seasonLabel}",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "${era.listenMinutes}m",
                                                    style = MonoNumericStyle.copy(
                                                        fontSize = 12.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(7.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxHeight()
                                                        .fillMaxWidth(frac)
                                                        .clip(CircleShape)
                                                        .background(Color(era.auraArgb))
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Sound Palette & Hourly Rhythm Section
                    item(key = "rhythm_section") {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "Listening Rhythm",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Peak window: ${report.peakTimeSlot.label} (${formatWrappedHour(report.peakHour)})" +
                                        (report.peakDayLabel?.let { " • Biggest day: $it (${report.peakDayMinutes}m)" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val primaryBar = MaterialTheme.colorScheme.primary
                                val mutedBar = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(80.dp)
                                ) {
                                    val values = if (report.hourlyMinutes.size == 24) report.hourlyMinutes else List(24) { 0f }
                                    val maxVal = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
                                    val gap = 3.dp.toPx()
                                    val barW = ((size.width - gap * 23) / 24f).coerceAtLeast(2f)
                                    values.forEachIndexed { h, v ->
                                        val ratio = (v / maxVal).coerceIn(0f, 1f)
                                        val barH = (size.height * (0.12f + 0.88f * ratio)).coerceAtLeast(3.dp.toPx())
                                        drawRoundRect(
                                            color = if (h == report.peakHour) primaryBar else mutedBar,
                                            topLeft = Offset(h * (barW + gap), size.height - barH),
                                            size = Size(barW, barH),
                                            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                                        )
                                    }
                                }
                                if (report.topGenres.isNotEmpty()) {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(report.topGenres.take(6)) { g ->
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Text(
                                                    text = "${g.name} • ${g.percent}%",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item { Spacer(modifier = Modifier.height(24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun SummaryMetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MonoNumericStyle.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
