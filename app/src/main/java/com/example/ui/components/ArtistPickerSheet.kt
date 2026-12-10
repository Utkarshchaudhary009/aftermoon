package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Minimal, clean bottom sheet for choosing an individual artist when a track credits
 * multiple singers. Shows only each artist's circular photo (with shimmer loading) and name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistPickerBottomSheet(
    artists: List<String>,
    artistAvatarUrls: Map<String, String>,
    settledArtistAvatars: Set<String>,
    onResolveArtistAvatar: (String) -> Unit,
    onSelectArtist: (String) -> Unit,
    onDismiss: () -> Unit
) {
    LaunchedEffect(artists) {
        artists.forEach { name ->
            if (!artistAvatarUrls.containsKey(name) && name !in settledArtistAvatars) {
                onResolveArtistAvatar(name)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentWindowInsets = { WindowInsets(0) },
        modifier = Modifier.testTag("artist_picker_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Artists",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 10.dp)
            )

            artists.forEachIndexed { index, artistName ->
                val avatarUrl = artistAvatarUrls[artistName]
                val isResolving = avatarUrl.isNullOrBlank() && artistName !in settledArtistAvatars

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectArtist(artistName) }
                        .padding(horizontal = 6.dp, vertical = 10.dp)
                        .testTag("artist_picker_row_$index"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AlbumArtwork(
                        localPath = null,
                        remoteUrl = avatarUrl,
                        size = 46.dp,
                        cornerRadius = 23.dp,
                        tier = ArtworkTier.PORTRAIT,
                        fallbackSeed = artistName,
                        isPendingSource = isResolving
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = artistName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Open $artistName",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}
