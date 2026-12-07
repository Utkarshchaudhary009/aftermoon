package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.spotify.SpotifyAlbumDetail
import com.example.data.spotify.SpotifyAlbumItem
import com.example.data.spotify.SpotifyArtistItem
import com.example.data.spotify.SpotifyArtistProfile
import com.example.data.spotify.SpotifySearchResults
import com.example.data.spotify.SpotifyTrackItem
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.formatDuration
import com.example.ui.viewmodel.UiLoadState
import java.text.NumberFormat
import java.util.Locale

private enum class DiscoverTab(val label: String) {
    TRACKS("Tracks"),
    ALBUMS("Albums"),
    ARTISTS("Artists")
}

@Composable
fun DiscoverScreen(
    isSpotifyConfigured: Boolean,
    query: String,
    searchState: UiLoadState<SpotifySearchResults>,
    albumDetailState: UiLoadState<SpotifyAlbumDetail>,
    artistDetailState: UiLoadState<SpotifyArtistProfile>,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onCloseAlbum: () -> Unit,
    onCloseArtist: () -> Unit,
    onDownloadSpotifyTrack: (SpotifyTrackItem) -> Unit,
    onNavigateToDownloads: () -> Unit,
    bottomInsetPadding: PaddingValues = PaddingValues(bottom = 16.dp)
) {
    // Album Detail Sub-Screen
    if (albumDetailState !is UiLoadState.Idle) {
        BackHandler { onCloseAlbum() }
        SpotifyAlbumDetailView(
            state = albumDetailState,
            onBack = onCloseAlbum,
            onDownloadTrack = onDownloadSpotifyTrack,
            bottomInsetPadding = bottomInsetPadding
        )
        return
    }

    // Artist Profile Sub-Screen
    if (artistDetailState !is UiLoadState.Idle) {
        BackHandler { onCloseArtist() }
        SpotifyArtistProfileView(
            state = artistDetailState,
            onBack = onCloseArtist,
            onOpenAlbum = onOpenAlbum,
            onDownloadTrack = onDownloadSpotifyTrack,
            bottomInsetPadding = bottomInsetPadding
        )
        return
    }

    var selectedTab by remember { mutableStateOf(DiscoverTab.TRACKS) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("discover_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.discover_title),
                style = MaterialTheme.typography.headlineLarge
            )
            Text(
                text = "Explore tracks, albums & artists — download offline with 640px Spotify covers",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (!isSpotifyConfigured) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.spotify_missing_keys_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.spotify_missing_keys_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(
                        onClick = onNavigateToDownloads,
                        modifier = Modifier.testTag("discover_fallback_downloads_btn")
                    ) {
                        Icon(Icons.Filled.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Search & Download Directly from YT")
                    }
                }
            }
        }

        // Spotify Search Input
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource(R.string.discover_search_hint)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("spotify_search_input")
            )

            Button(
                onClick = { onSearch(query) },
                enabled = query.trim().isNotEmpty(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .height(54.dp)
                    .testTag("spotify_search_btn")
            ) {
                Text("Go")
            }
        }

        // Quick Discovery Chips
        val quickQueries = listOf("Daft Punk", "The Weeknd", "Arijit Singh", "Lo-Fi Beats", "Hans Zimmer")
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(quickQueries) { suggestion ->
                SuggestionChip(
                    onClick = { onSearch(suggestion) },
                    label = { Text(suggestion) }
                )
            }
        }

        when (searchState) {
            UiLoadState.Idle -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Filled.Explore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Search Spotify's Global Catalog",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Browse albums, artist discographies, and download any song offline with its official 640x640 Spotify cover art.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            UiLoadState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }

            is UiLoadState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = searchState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(Modifier.height(12.dp))
                            FilledTonalButton(onClick = { onSearch(query) }) {
                                Text("Retry Search")
                            }
                        }
                    }
                }
            }

            is UiLoadState.Success -> {
                val results = searchState.data
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiscoverTab.entries.forEach { tab ->
                        val count = when (tab) {
                            DiscoverTab.TRACKS -> results.tracks.size
                            DiscoverTab.ALBUMS -> results.albums.size
                            DiscoverTab.ARTISTS -> results.artists.size
                        }
                        FilterChip(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            label = { Text("${tab.label} ($count)") }
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (selectedTab) {
                        DiscoverTab.TRACKS -> {
                            items(results.tracks, key = { it.id }) { track ->
                                SpotifyTrackRow(
                                    track = track,
                                    onDownload = { onDownloadSpotifyTrack(track) },
                                    onOpenAlbum = { track.albumId?.let(onOpenAlbum) }
                                )
                            }
                        }

                        DiscoverTab.ALBUMS -> {
                            items(results.albums, key = { it.id }) { album ->
                                SpotifyAlbumRow(
                                    album = album,
                                    onClick = { onOpenAlbum(album.id) }
                                )
                            }
                        }

                        DiscoverTab.ARTISTS -> {
                            items(results.artists, key = { it.id }) { artist ->
                                SpotifyArtistRow(
                                    artist = artist,
                                    onClick = { onOpenArtist(artist.id) }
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
private fun SpotifyTrackRow(
    track: SpotifyTrackItem,
    onDownload: () -> Unit,
    onOpenAlbum: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpenAlbum)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumArtwork(remoteUrl = track.coverUrl, size = 56.dp, cornerRadius = 12.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${track.artists} • ${track.albumName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (track.releaseYear.isNotBlank()) {
                        Text(
                            text = track.releaseYear,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    if (track.durationMs > 0L) {
                        Text(
                            text = formatDuration(track.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (track.explicit) {
                        Text(
                            text = "EXPLICIT",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            IconButton(
                onClick = onDownload,
                modifier = Modifier.testTag("spotify_download_${track.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = "Download with Spotify cover",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun SpotifyAlbumRow(
    album: SpotifyAlbumItem,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumArtwork(remoteUrl = album.coverUrl, size = 60.dp, cornerRadius = 12.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = album.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = album.artists,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${album.albumType.replaceFirstChar { it.uppercase() }} • ${album.releaseYear} • ${album.totalTracks} tracks",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Icon(Icons.Filled.Album, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SpotifyArtistRow(
    artist: SpotifyArtistItem,
    onClick: () -> Unit
) {
    val followerText = remember(artist.followers) {
        NumberFormat.getIntegerInstance(Locale.US).format(artist.followers)
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumArtwork(remoteUrl = artist.imageUrl, size = 58.dp, cornerRadius = 29.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = artist.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val genres = artist.genres.take(2).joinToString(" • ").ifBlank { "Artist" }
                Text(
                    text = genres,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$followerText followers • Popularity ${artist.popularity}/100",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Icon(Icons.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SpotifyAlbumDetailView(
    state: UiLoadState<SpotifyAlbumDetail>,
    onBack: () -> Unit,
    onDownloadTrack: (SpotifyTrackItem) -> Unit,
    bottomInsetPadding: PaddingValues
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Album Details", style = MaterialTheme.typography.titleLarge)
        }

        when (state) {
            UiLoadState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is UiLoadState.Error -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(state.message, color = MaterialTheme.colorScheme.error)
                }
            }
            is UiLoadState.Success -> {
                val detail = state.data
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AlbumArtwork(remoteUrl = detail.album.coverUrl, size = 120.dp, cornerRadius = 18.dp)
                            Spacer(Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(detail.album.name, style = MaterialTheme.typography.headlineSmall)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    detail.album.artists,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "${detail.album.releaseYear} • ${detail.tracks.size} tracks",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                detail.label?.takeIf { it.isNotBlank() }?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    items(detail.tracks, key = { it.id }) { track ->
                        SpotifyTrackRow(
                            track = track,
                            onDownload = { onDownloadTrack(track) },
                            onOpenAlbum = {}
                        )
                    }
                }
            }
            UiLoadState.Idle -> Unit
        }
    }
}

@Composable
private fun SpotifyArtistProfileView(
    state: UiLoadState<SpotifyArtistProfile>,
    onBack: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onDownloadTrack: (SpotifyTrackItem) -> Unit,
    bottomInsetPadding: PaddingValues
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Artist Profile", style = MaterialTheme.typography.titleLarge)
        }

        when (state) {
            UiLoadState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is UiLoadState.Error -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(state.message, color = MaterialTheme.colorScheme.error)
                }
            }
            is UiLoadState.Success -> {
                val profile = state.data
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = bottomInsetPadding.calculateBottomPadding() + 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AlbumArtwork(
                                remoteUrl = profile.artist.imageUrl,
                                size = 96.dp,
                                cornerRadius = 48.dp,
                                modifier = Modifier.clip(CircleShape)
                            )
                            Spacer(Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(profile.artist.name, style = MaterialTheme.typography.headlineMedium)
                                val genres = profile.artist.genres.take(3).joinToString(" • ")
                                if (genres.isNotBlank()) {
                                    Text(
                                        genres,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Popularity ${profile.artist.popularity}/100",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    if (profile.topTracks.isNotEmpty()) {
                        item {
                            Text(
                                "Popular Tracks",
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        items(profile.topTracks, key = { it.id }) { track ->
                            SpotifyTrackRow(
                                track = track,
                                onDownload = { onDownloadTrack(track) },
                                onOpenAlbum = { track.albumId?.let(onOpenAlbum) }
                            )
                        }
                    }

                    if (profile.albums.isNotEmpty()) {
                        item {
                            Text(
                                "Albums & Singles",
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        }
                        items(profile.albums, key = { it.id }) { album ->
                            SpotifyAlbumRow(
                                album = album,
                                onClick = { onOpenAlbum(album.id) }
                            )
                        }
                    }
                }
            }
            UiLoadState.Idle -> Unit
        }
    }
}
