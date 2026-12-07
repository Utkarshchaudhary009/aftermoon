package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackEntity
import com.example.data.spotify.SpotifyTrackItem
import com.example.playback.PlaybackUiState
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.TrackRowItem
import com.example.ui.components.formatDuration
import com.example.ui.viewmodel.UiLoadState

@Composable
fun UnifiedSearchOverlay(
    query: String,
    localMatches: List<TrackEntity>,
    allLibraryTracks: List<TrackEntity>,
    onlineState: UiLoadState<List<SpotifyTrackItem>>,
    downloadTasks: List<DownloadTaskEntity>,
    playbackState: PlaybackUiState,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onClearQuery: () -> Unit,
    onClose: () -> Unit,
    onPlayLocalTracks: (List<TrackEntity>, Int) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onAddToPlaylist: (TrackEntity) -> Unit,
    onMatchSpotifyCover: (TrackEntity) -> Unit,
    onSearchLyrics: (TrackEntity) -> Unit,
    onEditMetadata: (TrackEntity) -> Unit,
    onDeleteTrack: (TrackEntity) -> Unit,
    onDownloadItunesTrack: (SpotifyTrackItem) -> Unit,
    onOpenDownloadsSheet: () -> Unit,
    onOpenWebBrowser: (String) -> Unit,
    onOpenWebBrowserForTrack: (SpotifyTrackItem) -> Unit,
    bottomInsetPadding: PaddingValues = PaddingValues(bottom = 16.dp)
) {
    BackHandler(onBack = onClose)

    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    // Index existing library tracks & active/failed downloads for instant row status badges
    val libraryByItunesId = remember(allLibraryTracks) {
        allLibraryTracks.mapNotNull { t -> t.spotifyTrackId?.let { it to t } }.toMap()
    }
    val libraryByKey = remember(allLibraryTracks) {
        allLibraryTracks.associateBy {
            "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}"
        }
    }
    val latestTaskByItunesId = remember(downloadTasks) {
        downloadTasks
            .filter { !it.spotifyTrackId.isNullOrBlank() }
            .groupBy { it.spotifyTrackId!! }
            .mapValues { (_, list) -> list.maxByOrNull { it.id }!! }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .imePadding()
            .testTag("unified_search_screen")
    ) {
        // Minimal Search Header: Back + Quiet Mist Search Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("search_back_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }

            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource(R.string.unified_search_hint)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent
                ),
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = onClearQuery,
                            modifier = Modifier.testTag("search_clear_btn")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        keyboard?.hide()
                        onSubmitSearch()
                    }
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .testTag("unified_search_input")
            )
        }

        if (query.isBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.size(68.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Find any song",
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Matches your offline library and Apple iTunes together. Tap Download to save the exact song with cover art, or browse sites directly.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(22.dp))
                    FilledTonalButton(
                        onClick = {
                            keyboard?.hide()
                            onOpenWebBrowser("")
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("search_open_web_browser_btn")
                    ) {
                        Icon(Icons.Filled.Language, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_browse_web))
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = bottomInsetPadding.calculateBottomPadding() + 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // Section 1: Matching songs already in your Library
                if (localMatches.isNotEmpty()) {
                    item {
                        Text(
                            text = "In Your Library",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 6.dp, top = 8.dp, bottom = 6.dp)
                        )
                    }
                    itemsIndexed(localMatches, key = { _, t -> "local_${t.id}" }) { index, track ->
                        TrackRowItem(
                            track = track,
                            isCurrentTrack = playbackState.currentTrack?.id == track.id,
                            isPlaying = playbackState.isPlaying,
                            onClick = {
                                keyboard?.hide()
                                onPlayLocalTracks(localMatches, index)
                            },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onMatchSpotifyCover = { onMatchSpotifyCover(track) },
                            onSearchLyrics = { onSearchLyrics(track) },
                            onEditMetadata = { onEditMetadata(track) },
                            onDelete = { onDeleteTrack(track) }
                        )
                    }
                    item { Spacer(Modifier.height(10.dp)) }
                }

                // Quick Web Sites Search Row (Google MP3 / Archive / Music Sites)
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                keyboard?.hide()
                                onOpenWebBrowser(query.trim())
                            }
                            .testTag("search_web_for_query_row")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Language,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Browse web sites for \"${query.trim()}\"",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Open in-app browser to download directly from sites",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Section 2: Apple iTunes Online Results -> One-tap Exact Download
                item {
                    Text(
                        text = "Online  •  iTunes",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, top = 6.dp, bottom = 6.dp)
                    )
                }

                when (onlineState) {
                    is UiLoadState.Idle -> {
                        if (query.trim().length < 2) {
                            item {
                                Text(
                                    text = "Keep typing to search iTunes…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }

                    is UiLoadState.Loading -> {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(26.dp),
                                    strokeWidth = 2.5.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    is UiLoadState.Error -> {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = onlineState.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = onSubmitSearch) {
                                        Text("Retry")
                                    }
                                }
                            }
                        }
                    }

                    is UiLoadState.Success -> {
                        if (onlineState.data.isEmpty()) {
                            item {
                                Text(
                                    text = "No online songs found for \"$query\".",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 16.dp)
                                )
                            }
                        } else {
                            items(onlineState.data, key = { "itunes_${it.id}" }) { song ->
                                val savedTrack = libraryByItunesId[song.id]
                                    ?: libraryByKey["${song.title.trim().lowercase()}|${song.artists.trim().lowercase()}"]
                                val activeTask = latestTaskByItunesId[song.id]
                                val isDownloading = activeTask != null && activeTask.status in setOf(
                                    DownloadStatus.QUEUED,
                                    DownloadStatus.RESOLVING,
                                    DownloadStatus.DOWNLOADING,
                                    DownloadStatus.TAGGING
                                )
                                val isFailed = activeTask?.status == DownloadStatus.FAILED

                                ItunesOnlineSongRow(
                                    song = song,
                                    savedTrack = savedTrack,
                                    isDownloading = isDownloading,
                                    downloadProgress = activeTask?.progressPercent ?: 0,
                                    isFailed = isFailed,
                                    onPlaySaved = { track ->
                                        keyboard?.hide()
                                        val idx = allLibraryTracks.indexOfFirst { it.id == track.id }
                                        if (idx >= 0) {
                                            onPlayLocalTracks(allLibraryTracks, idx)
                                        } else {
                                            onPlayLocalTracks(listOf(track), 0)
                                        }
                                    },
                                    onDownload = {
                                        keyboard?.hide()
                                        onDownloadItunesTrack(song)
                                    },
                                    onBrowseWeb = {
                                        keyboard?.hide()
                                        onOpenWebBrowserForTrack(song)
                                    },
                                    onOpenDownloads = onOpenDownloadsSheet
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
private fun ItunesOnlineSongRow(
    song: SpotifyTrackItem,
    savedTrack: TrackEntity?,
    isDownloading: Boolean,
    downloadProgress: Int,
    isFailed: Boolean,
    onPlaySaved: (TrackEntity) -> Unit,
    onDownload: () -> Unit,
    onBrowseWeb: () -> Unit,
    onOpenDownloads: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable {
                when {
                    savedTrack != null -> onPlaySaved(savedTrack)
                    isDownloading -> onOpenDownloads()
                    else -> onDownload()
                }
            }
            .padding(horizontal = 6.dp, vertical = 9.dp)
            .testTag("itunes_result_${song.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AlbumArtwork(
            localPath = null,
            remoteUrl = song.coverUrl,
            size = 48.dp,
            cornerRadius = 11.dp
        )

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    append(song.artists)
                    if (song.durationMs > 0L) {
                        append("  •  ")
                        append(formatDuration(song.durationMs))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(8.dp))

        if (savedTrack == null && !isDownloading) {
            IconButton(
                onClick = onBrowseWeb,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("itunes_web_${song.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.Language,
                    contentDescription = "Search web sites for ${song.title}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
        }

        when {
            savedTrack != null -> {
                Surface(
                    onClick = { onPlaySaved(savedTrack) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "Saved in library",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            isDownloading -> {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenDownloads),
                    contentAlignment = Alignment.Center
                ) {
                    if (downloadProgress in 10..95) {
                        CircularProgressIndicator(
                            progress = { downloadProgress / 100f },
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainer
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            isFailed -> {
                Surface(
                    onClick = onDownload,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("itunes_retry_${song.id}")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Retry download",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            else -> {
                Surface(
                    onClick = onDownload,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("itunes_download_${song.id}")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = stringResource(R.string.action_download),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}
