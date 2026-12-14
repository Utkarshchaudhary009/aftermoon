package com.example.ui.components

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.discovery.WrappedArchiveEntry
import com.example.data.discovery.WrappedArchiveState
import com.example.data.discovery.WrappedBannerHighlight
import com.example.data.discovery.WrappedPeriod
import com.example.ui.theme.MonoNumericStyle

/**
 * Contextual, dismissible Home highlight banner surfaced when a new Monthly or Yearly
 * AfterLife Wrapped recap is ready.
 */
@Composable
fun HomeWrappedHighlightBanner(
    highlight: WrappedBannerHighlight,
    onOpenStory: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = Color(highlight.aura.primaryArgb)
    val secondary = Color(highlight.aura.secondaryArgb)
    val tertiary = Color(highlight.aura.tertiaryArgb)

    Surface(
        onClick = onOpenStory,
        shape = RoundedCornerShape(24.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_wrapped_highlight_banner")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(primary, secondary, tertiary)
                    )
                )
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AlbumArtwork(
                    localPath = highlight.coverArtHint,
                    size = 64.dp,
                    cornerRadius = 16.dp,
                    tier = ArtworkTier.THUMBNAIL
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = highlight.eyebrow,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.9f),
                            letterSpacing = 1.2.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = highlight.headline,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = highlight.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("home_wrapped_dismiss_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Dismiss Wrapped highlight",
                            tint = Color.White.copy(alpha = 0.86f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = CircleShape,
                        color = Color.White,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = "Watch Wrapped story",
                                tint = Color(0xFF0A0C12),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Permanent AfterLife Wrapped Archive inside Listening Insights:
 * displays Yearly hero cards, a Monthly carousel, or an unlock progress indicator
 * before the user's first 3 sessions.
 */
@Composable
fun InsightsWrappedArchiveSection(
    archiveState: WrappedArchiveState,
    onOpenWrappedStory: (WrappedPeriod) -> Unit,
    onOpenWrappedSummary: (WrappedPeriod) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("insights_wrapped_archive_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "AfterLife Wrapped",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            if (archiveState.hasAnyRecap) {
                Text(
                    text = "${archiveState.monthlyEntries.size} month${if (archiveState.monthlyEntries.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!archiveState.hasAnyRecap) {
            val remaining = (archiveState.minSessionsToUnlock - archiveState.currentMonthSessionCount).coerceAtLeast(1)
            val progress = (archiveState.currentMonthSessionCount.toFloat() / archiveState.minSessionsToUnlock.coerceAtLeast(1).toFloat())
                .coerceIn(0f, 1f)
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wrapped_unlock_progress_card")
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Your Monthly & Yearly Wrapped",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Listen to $remaining more song${if (remaining == 1) "" else "s"} this month to unlock your first AfterLife Wrapped story & shareable cards.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                    Text(
                        text = "${archiveState.currentMonthSessionCount} / ${archiveState.minSessionsToUnlock} sessions",
                        style = MonoNumericStyle.copy(
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
            return
        }

        // Yearly Wrapped Hero Cards
        if (archiveState.yearlyEntries.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(end = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wrapped_yearly_archive_row")
            ) {
                items(archiveState.yearlyEntries, key = { it.period.key }) { entry ->
                    YearlyWrappedArchiveCard(
                        entry = entry,
                        onWatchStory = { onOpenWrappedStory(entry.period) },
                        onOpenSummary = { onOpenWrappedSummary(entry.period) },
                        modifier = if (archiveState.yearlyEntries.size == 1) {
                            Modifier.fillParentMaxWidth()
                        } else {
                            Modifier.width(304.dp)
                        }
                    )
                }
            }
        }

        // Monthly Wrapped Carousel
        if (archiveState.monthlyEntries.isNotEmpty()) {
            Text(
                text = "Monthly Recaps",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(end = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wrapped_monthly_archive_row")
            ) {
                items(archiveState.monthlyEntries, key = { it.period.key }) { entry ->
                    MonthlyWrappedArchiveTile(
                        entry = entry,
                        onClick = { onOpenWrappedStory(entry.period) }
                    )
                }
            }
        }
    }
}

@Composable
private fun YearlyWrappedArchiveCard(
    entry: WrappedArchiveEntry,
    onWatchStory: () -> Unit,
    onOpenSummary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = Color(entry.aura.primaryArgb)
    val secondary = Color(entry.aura.secondaryArgb)
    val tertiary = Color(entry.aura.tertiaryArgb)

    Surface(
        onClick = onWatchStory,
        shape = RoundedCornerShape(24.dp),
        color = Color.Transparent,
        modifier = modifier
            .testTag("wrapped_archive_card_${entry.period.key}")
    ) {
        Box(
            modifier = Modifier
                .background(Brush.linearGradient(listOf(primary, secondary, tertiary)))
                .padding(18.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AlbumArtwork(
                        localPath = entry.coverArtHint,
                        size = 58.dp,
                        cornerRadius = 14.dp,
                        tier = ArtworkTier.THUMBNAIL
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (entry.isInProgress) "YEAR IN PROGRESS" else "YEAR IN REVIEW",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.85f),
                            letterSpacing = 1.2.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = entry.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = onWatchStory,
                        shape = CircleShape,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 9.dp, horizontal = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = Color(0xFF0A0C12),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Watch Story",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFF0A0C12),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Surface(
                        onClick = onOpenSummary,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.28f),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 9.dp, horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Summary",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthlyWrappedArchiveTile(
    entry: WrappedArchiveEntry,
    onClick: () -> Unit
) {
    val primary = Color(entry.aura.primaryArgb)
    val secondary = Color(entry.aura.secondaryArgb)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .width(156.dp)
            .testTag("wrapped_archive_card_${entry.period.key}")
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(Brush.linearGradient(listOf(primary, secondary)))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.BottomStart
            ) {
                Text(
                    text = entry.period.shortLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "${entry.totalMinutes} mins",
                    style = MonoNumericStyle.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                )
                Text(
                    text = entry.topArtistName ?: entry.topSongTitle ?: "Tap to replay",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
