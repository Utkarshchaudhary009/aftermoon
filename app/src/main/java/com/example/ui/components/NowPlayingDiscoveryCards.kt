package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.ui.theme.ArtworkDynamicPalette
import com.example.ui.theme.MonoNumericStyle
import com.example.ui.viewmodel.ArtistSpotlightState

/**
 * Spotify-style scrollable below-the-fold discovery cards inside Full-Screen Now Playing:
 * 1. Artists on This Track (every individual parsed singer, circular photo + name + tap to profile)
 * 2. About the Artist (editorial hero banner, multi-singer switcher pills, Wikipedia bio excerpt, CTA)
 * 3. About This Song (album, duration, source badge, play count, quick lyrics preview jump)
 */
@Composable
fun NowPlayingDiscoverySection(
    track: TrackEntity,
    parsedArtists: List<String>,
    artistAvatarUrls: Map<String, String>,
    settledArtistAvatars: Set<String>,
    artistSpotlights: Map<String, ArtistSpotlightState>,
    dynamicPalette: ArtworkDynamicPalette,
    activeLyricsPreview: String?,
    onOpenIndividualArtist: (String) -> Unit,
    onEnsureArtistSpotlight: (String) -> Unit,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedArtistIndex by remember(track.id) { mutableIntStateOf(0) }
    val safeIndex = selectedArtistIndex.coerceIn(0, (parsedArtists.size - 1).coerceAtLeast(0))
    val activeArtist = parsedArtists.getOrNull(safeIndex)

    // Pre-resolve avatars for all credited artists, and fetch bio for the active spotlight artist
    LaunchedEffect(track.id, parsedArtists, activeArtist) {
        if (!activeArtist.isNullOrBlank()) {
            onEnsureArtistSpotlight(activeArtist)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 28.dp)
            .testTag("now_playing_discovery_section"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. ARTISTS ON THIS TRACK (CREDITS)
        if (parsedArtists.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = dynamicPalette.surfaceCard,
                border = BorderStroke(0.6.dp, dynamicPalette.onBackground.copy(alpha = 0.10f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("now_playing_artists_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (parsedArtists.size > 1) {
                                "Artists on This Track"
                            } else {
                                "Artist"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = dynamicPalette.onBackground
                        )
                        if (parsedArtists.size > 1) {
                            Surface(
                                shape = CircleShape,
                                color = dynamicPalette.onBackground.copy(alpha = 0.10f)
                            ) {
                                Text(
                                    text = "${parsedArtists.size}",
                                    style = MonoNumericStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                                    color = dynamicPalette.onBackground,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(2.dp))

                    parsedArtists.forEachIndexed { index, artistName ->
                        val avatarUrl = artistAvatarUrls[artistName]
                        val isResolving = avatarUrl.isNullOrBlank() && artistName !in settledArtistAvatars

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onOpenIndividualArtist(artistName) }
                                .padding(horizontal = 4.dp, vertical = 8.dp)
                                .testTag("now_playing_credit_artist_$index"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AlbumArtwork(
                                localPath = null,
                                remoteUrl = avatarUrl,
                                size = 44.dp,
                                cornerRadius = 22.dp,
                                tier = ArtworkTier.PORTRAIT,
                                fallbackSeed = artistName,
                                isPendingSource = isResolving
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = artistName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = dynamicPalette.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Open $artistName",
                                tint = dynamicPalette.onBackgroundMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        // 2. ABOUT THE ARTIST (SPOTIFY SIGNATURE CARD WITH MULTI-SINGER SWITCHER)
        if (!activeArtist.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = dynamicPalette.surfaceCard,
                border = BorderStroke(0.6.dp, dynamicPalette.onBackground.copy(alpha = 0.10f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("now_playing_about_artist_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (parsedArtists.size > 1) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            itemsIndexed(parsedArtists) { index, name ->
                                val isSelected = index == safeIndex
                                Surface(
                                    onClick = { selectedArtistIndex = index },
                                    shape = CircleShape,
                                    color = if (isSelected) {
                                        dynamicPalette.accent
                                    } else {
                                        dynamicPalette.onBackground.copy(alpha = 0.10f)
                                    },
                                    modifier = Modifier.testTag("now_playing_spotlight_tab_$index")
                                ) {
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) {
                                            dynamicPalette.onAccent
                                        } else {
                                            dynamicPalette.onBackground
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }

                    AnimatedContent(
                        targetState = activeArtist,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "about_artist_switcher"
                    ) { artistName ->
                        val avatarUrl = artistAvatarUrls[artistName]
                        val isResolvingAvatar = avatarUrl.isNullOrBlank() && artistName !in settledArtistAvatars
                        val spotlight = artistSpotlights[artistName]

                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Editorial Hero Banner
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(190.dp)
                                    .clickable { onOpenIndividualArtist(artistName) }
                            ) {
                                AlbumArtwork(
                                    localPath = null,
                                    remoteUrl = avatarUrl,
                                    size = 340.dp,
                                    cornerRadius = 0.dp,
                                    tier = ArtworkTier.HERO,
                                    fallbackSeed = artistName,
                                    isPendingSource = isResolvingAvatar,
                                    modifier = Modifier.fillMaxSize()
                                )

                                // Top & Bottom Editorial Scrim
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                colorStops = arrayOf(
                                                    0.0f to Color.Black.copy(alpha = 0.48f),
                                                    0.42f to Color.Transparent,
                                                    1.0f to Color.Black.copy(alpha = 0.78f)
                                                )
                                            )
                                        )
                                )

                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.42f),
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(14.dp)
                                ) {
                                    Text(
                                        text = "About the Artist",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }

                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                ) {
                                    Text(
                                        text = artistName,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val tagline = (spotlight as? ArtistSpotlightState.Ready)?.tagline
                                    if (!tagline.isNullOrBlank()) {
                                        Text(
                                            text = tagline,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White.copy(alpha = 0.80f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                when (spotlight) {
                                    null, ArtistSpotlightState.Loading -> {
                                        val shimmerProgress = rememberShimmerProgress()
                                        val shimmerBase = dynamicPalette.onBackground.copy(alpha = 0.10f)
                                        val shimmerHighlight = dynamicPalette.onBackground.copy(alpha = 0.20f)
                                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                            ShimmerBlock(
                                                progressProvider = { shimmerProgress.value },
                                                baseColor = shimmerBase,
                                                highlightColor = shimmerHighlight,
                                                shape = RoundedCornerShape(6.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(12.dp)
                                            )
                                            ShimmerBlock(
                                                progressProvider = { shimmerProgress.value },
                                                baseColor = shimmerBase,
                                                highlightColor = shimmerHighlight,
                                                shape = RoundedCornerShape(6.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth(0.92f)
                                                    .height(12.dp)
                                            )
                                            ShimmerBlock(
                                                progressProvider = { shimmerProgress.value },
                                                baseColor = shimmerBase,
                                                highlightColor = shimmerHighlight,
                                                shape = RoundedCornerShape(6.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth(0.68f)
                                                    .height(12.dp)
                                            )
                                        }
                                    }

                                    is ArtistSpotlightState.Ready -> {
                                        Text(
                                            text = spotlight.summary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = dynamicPalette.onBackgroundMuted,
                                            maxLines = 4,
                                            overflow = TextOverflow.Ellipsis,
                                            lineHeight = 20.sp
                                        )
                                    }

                                    ArtistSpotlightState.Unavailable -> {
                                        Text(
                                            text = "Explore top songs, albums, and discography for $artistName.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = dynamicPalette.onBackgroundMuted,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Button(
                                    onClick = { onOpenIndividualArtist(artistName) },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = dynamicPalette.accent,
                                        contentColor = dynamicPalette.onAccent
                                    ),
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .testTag("now_playing_view_artist_cta")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Person,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "View Artist",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. ABOUT THIS SONG CARD
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = dynamicPalette.surfaceCard,
            border = BorderStroke(0.6.dp, dynamicPalette.onBackground.copy(alpha = 0.10f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("now_playing_about_song_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "About This Song",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = dynamicPalette.onBackground
                )

                val isOnlineStream = track.sourceType == TrackSourceType.ONLINE_STREAM
                if (track.album.isNotBlank() && !track.album.equals("Unknown Album", ignoreCase = true)) {
                    SongMetadataRow(
                        icon = Icons.Filled.Album,
                        label = "Album",
                        value = track.album,
                        palette = dynamicPalette
                    )
                }
                SongMetadataRow(
                    icon = Icons.Filled.Schedule,
                    label = "Duration",
                    value = formatDuration(track.durationMs.coerceAtLeast(0L)),
                    palette = dynamicPalette,
                    isNumeric = true
                )
                SongMetadataRow(
                    icon = if (isOnlineStream) Icons.Filled.CloudQueue else Icons.Filled.PhoneAndroid,
                    label = "Source",
                    value = if (isOnlineStream) "Online Stream" else "On-Device Audio",
                    palette = dynamicPalette
                )
                if (track.playCount > 0) {
                    SongMetadataRow(
                        icon = Icons.Filled.GraphicEq,
                        label = "Your Plays",
                        value = if (track.playCount == 1) "1 play" else "${track.playCount} plays",
                        palette = dynamicPalette,
                        isNumeric = true
                    )
                }

                HorizontalDivider(color = dynamicPalette.onBackground.copy(alpha = 0.10f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenLyrics)
                        .padding(vertical = 6.dp, horizontal = 4.dp)
                        .testTag("now_playing_song_card_lyrics"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lyrics,
                        contentDescription = null,
                        tint = dynamicPalette.accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Lyrics",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = dynamicPalette.onBackground
                        )
                        Text(
                            text = activeLyricsPreview?.takeIf { it.isNotBlank() }
                                ?: "Tap to view or fetch synced lyrics",
                            style = MaterialTheme.typography.bodySmall,
                            color = dynamicPalette.onBackgroundMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Open lyrics",
                        tint = dynamicPalette.onBackgroundMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SongMetadataRow(
    icon: ImageVector,
    label: String,
    value: String,
    palette: ArtworkDynamicPalette,
    isNumeric: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.onBackgroundMuted,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.onBackgroundMuted,
            modifier = Modifier.width(86.dp)
        )
        Text(
            text = value,
            style = if (isNumeric) MonoNumericStyle else MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = palette.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
