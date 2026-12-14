package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlinePlaylist
import com.example.data.api.OnlineTrack
import com.example.data.api.SearchCatalogResults
import com.example.data.discovery.UserTasteProfile
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaylistSummary
import com.example.data.local.TrackEntity
import com.example.playback.ActiveTrackStatus
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.AnimatedEqualizerBars
import com.example.ui.components.ArtistRowListSkeleton
import com.example.ui.components.PlaylistMosaicArtwork
import com.example.ui.components.SearchAllSkeleton
import com.example.ui.components.TrackListSkeleton
import com.example.ui.components.TrackRowItem
import com.example.ui.components.formatDuration
import com.example.ui.components.tactilePressScale
import com.example.ui.viewmodel.ArtistSummary
import com.example.ui.viewmodel.UiLoadState

private enum class SearchFilterTab(val label: String) {
    ALL("All"),
    SONGS("Songs"),
    ARTISTS("Artists"),
    ALBUMS("Albums"),
    PLAYLISTS("Playlists")
}

private sealed interface UnifiedSearchEntry {
    val stableKey: String

    data class LocalEntry(
        val track: TrackEntity,
        val localIndex: Int
    ) : UnifiedSearchEntry {
        override val stableKey: String = "local_${track.id}"
    }

    data class CatalogEntry(
        val song: OnlineTrack
    ) : UnifiedSearchEntry {
        override val stableKey: String = "catalog_${song.id}_${song.trackUrl}"
    }
}

private data class UnifiedArtistEntry(
    val stableKey: String,
    val name: String,
    val subtitle: String,
    val localCoverPath: String?,
    val remoteCoverUrl: String?
)

private sealed interface UnifiedAlbumEntry {
    val stableKey: String
    val title: String
    val subtitle: String

    data class LocalAlbum(
        override val title: String,
        val artist: String,
        val tracks: List<TrackEntity>,
        val coverPath: String?
    ) : UnifiedAlbumEntry {
        override val stableKey: String = "local_album_${title.lowercase()}_${artist.lowercase()}"
        override val subtitle: String = "$artist  •  ${tracks.size} ${if (tracks.size == 1) "song" else "songs"}"
    }

    data class CatalogAlbum(
        val album: OnlineAlbum
    ) : UnifiedAlbumEntry {
        override val stableKey: String = "online_album_${album.id}_${album.albumUrl}"
        override val title: String = album.title
        override val subtitle: String = buildString {
            append(album.artist)
            album.year?.let { append("  •  $it") }
        }
    }
}

private sealed interface UnifiedPlaylistEntry {
    val stableKey: String
    val title: String
    val subtitle: String

    data class LocalPlaylist(
        val summary: PlaylistSummary
    ) : UnifiedPlaylistEntry {
        override val stableKey: String = "local_pl_${summary.playlist.id}"
        override val title: String = summary.playlist.name
        override val subtitle: String = "${summary.trackCount} ${if (summary.trackCount == 1) "song" else "songs"}"
    }

    data class CatalogPlaylist(
        val playlist: OnlinePlaylist
    ) : UnifiedPlaylistEntry {
        override val stableKey: String = "online_pl_${playlist.id}_${playlist.playlistUrl}"
        override val title: String = playlist.title
        override val subtitle: String = buildString {
            append(playlist.curator.ifBlank { "Playlist" })
            if (playlist.trackCount > 0) {
                append("  •  ${playlist.trackCount} songs")
            }
        }
    }
}

private fun normalizeSearchDedupKey(title: String, artist: String): String {
    val t = title.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
    val a = artist.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
    return "$t|$a"
}

private fun normalizeNameKey(name: String): String =
    name.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedSearchOverlay(
    query: String,
    recentSearches: List<String>,
    localMatches: List<TrackEntity>,
    localPlaylistMatches: List<PlaylistSummary>,
    localArtistMatches: List<ArtistSummary>,
    artistAvatarUrls: Map<String, String>,
    settledArtistAvatars: Set<String> = emptySet(),
    allLibraryTracks: List<TrackEntity>,
    onlineState: UiLoadState<SearchCatalogResults>,
    isOnline: Boolean = true,
    downloadTasks: List<DownloadTaskEntity>,
    activeTrackStatus: ActiveTrackStatus,
    tasteProfile: UserTasteProfile = UserTasteProfile(),
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onOpenInternetSettings: () -> Unit = {},
    onSelectSearchSuggestion: (String) -> Unit,
    onRecordRecentSearch: (String) -> Unit,
    onRemoveRecentSearch: (String) -> Unit,
    onClearRecentSearches: () -> Unit,
    onClearQuery: () -> Unit,
    onClose: () -> Unit,
    onPlayLocalTracks: (List<TrackEntity>, Int) -> Unit,
    onStreamOnlineTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onAddToPlaylist: (TrackEntity) -> Unit,
    onMatchSpotifyCover: (TrackEntity) -> Unit,
    onSearchLyrics: (TrackEntity) -> Unit,
    onOpenArtist: (String) -> Unit,
    onResolveArtistAvatar: (String) -> Unit = {},
    onOpenPlaylist: (Long) -> Unit,
    onOpenOnlineAlbum: (OnlineAlbum) -> Unit,
    onOpenOnlinePlaylist: (OnlinePlaylist) -> Unit,
    onEditMetadata: (TrackEntity) -> Unit,
    onDeleteTrack: (TrackEntity) -> Unit,
    onDownloadOnlineTrack: (OnlineTrack) -> Unit,
    onOpenDownloadsSheet: () -> Unit,
    bottomInsetPadding: PaddingValues = PaddingValues(bottom = 16.dp),
    isEmbeddedTab: Boolean = false
) {
    BackHandler(enabled = !isEmbeddedTab || query.isNotBlank()) {
        if (isEmbeddedTab && query.isNotBlank()) {
            onClearQuery()
        } else {
            onClose()
        }
    }

    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var selectedTab by rememberSaveable { mutableStateOf(SearchFilterTab.ALL) }

    LaunchedEffect(isEmbeddedTab) {
        if (!isEmbeddedTab) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    LaunchedEffect(query.isBlank()) {
        if (query.isBlank()) {
            selectedTab = SearchFilterTab.ALL
        }
    }

    val catalog = (onlineState as? UiLoadState.Success)?.data ?: SearchCatalogResults()
    val onlineSongs = catalog.songs

    // 1. Unified Songs (Local + Online deduplicated)
    val unifiedSongs = remember(localMatches, onlineSongs, allLibraryTracks) {
        val libraryByCatalogId = allLibraryTracks
            .mapNotNull { t -> t.spotifyTrackId?.takeIf(String::isNotBlank)?.let { it to t } }
            .toMap()
        val libraryByNormKey = allLibraryTracks.associateBy {
            normalizeSearchDedupKey(it.title, it.artist)
        }

        val entries = mutableListOf<UnifiedSearchEntry>()
        val seenLocalIds = HashSet<Long>()
        val seenNormKeys = HashSet<String>()

        localMatches.forEachIndexed { idx, track ->
            if (seenLocalIds.add(track.id)) {
                seenNormKeys.add(normalizeSearchDedupKey(track.title, track.artist))
                entries += UnifiedSearchEntry.LocalEntry(track = track, localIndex = idx)
            }
        }

        onlineSongs.forEach { song ->
            val normKey = normalizeSearchDedupKey(song.title, song.artists)
            val existingLocal = libraryByCatalogId[song.id] ?: libraryByNormKey[normKey]
            if (existingLocal != null) {
                if (seenLocalIds.add(existingLocal.id)) {
                    seenNormKeys.add(normKey)
                    val localIdx = allLibraryTracks.indexOfFirst { it.id == existingLocal.id }
                    entries += UnifiedSearchEntry.LocalEntry(
                        track = existingLocal,
                        localIndex = localIdx
                    )
                }
            } else if (seenNormKeys.add(normKey)) {
                entries += UnifiedSearchEntry.CatalogEntry(song = song)
            }
        }

        entries
    }

    // 2. Unified Artists (Local + Online deduplicated)
    val unifiedArtists = remember(localArtistMatches, catalog.artists, artistAvatarUrls) {
        val entries = mutableListOf<UnifiedArtistEntry>()
        val seen = HashSet<String>()

        localArtistMatches.forEach { artist ->
            val key = normalizeNameKey(artist.name)
            if (key.isNotBlank() && seen.add(key)) {
                val cachedUrl = artistAvatarUrls[artist.name]
                val cover = artist.fallbackCoverPath
                val isRemote = cover?.startsWith("http", ignoreCase = true) == true
                entries += UnifiedArtistEntry(
                    stableKey = "local_artist_$key",
                    name = artist.name,
                    subtitle = "${artist.trackCount} ${if (artist.trackCount == 1) "song" else "songs"}",
                    localCoverPath = if (!isRemote) cover else null,
                    remoteCoverUrl = cachedUrl ?: if (isRemote) cover else null
                )
            }
        }

        catalog.artists.forEach { artist ->
            val key = normalizeNameKey(artist.name)
            if (key.isNotBlank() && seen.add(key)) {
                entries += UnifiedArtistEntry(
                    stableKey = "online_artist_${artist.id}_$key",
                    name = artist.name,
                    subtitle = artist.primaryGenre?.takeIf(String::isNotBlank) ?: "Artist",
                    localCoverPath = null,
                    remoteCoverUrl = artist.artworkUrl ?: artistAvatarUrls[artist.name]
                )
            }
        }

        entries
    }

    // 3. Unified Albums (Local albums matching query + Online albums)
    val unifiedAlbums = remember(query, allLibraryTracks, catalog.albums) {
        val q = query.trim().lowercase()
        val entries = mutableListOf<UnifiedAlbumEntry>()
        val seen = HashSet<String>()

        if (q.isNotBlank()) {
            allLibraryTracks
                .filter { track ->
                    val albumName = track.album.trim()
                    albumName.isNotBlank() &&
                        !albumName.equals("Unknown Album", ignoreCase = true) &&
                        !albumName.equals("Singles", ignoreCase = true) &&
                        (albumName.lowercase().contains(q) || track.artist.lowercase().contains(q))
                }
                .groupBy { it.album.trim() }
                .forEach { (albumTitle, tracks) ->
                    val primaryArtist = tracks.firstOrNull()?.artist.orEmpty().ifBlank { "Various Artists" }
                    val key = normalizeSearchDedupKey(albumTitle, primaryArtist)
                    if (seen.add(key)) {
                        entries += UnifiedAlbumEntry.LocalAlbum(
                            title = albumTitle,
                            artist = primaryArtist,
                            tracks = tracks,
                            coverPath = tracks.firstNotNullOfOrNull { it.coverArtPath?.takeIf(String::isNotBlank) }
                        )
                    }
                }
        }

        catalog.albums.forEach { album ->
            val key = normalizeSearchDedupKey(album.title, album.artist)
            if (seen.add(key)) {
                entries += UnifiedAlbumEntry.CatalogAlbum(album = album)
            }
        }

        entries
    }

    // 4. Unified Playlists (Local playlists + Online playlists)
    val unifiedPlaylists = remember(localPlaylistMatches, catalog.playlists) {
        val entries = mutableListOf<UnifiedPlaylistEntry>()
        val seen = HashSet<String>()

        localPlaylistMatches.forEach { summary ->
            val key = normalizeNameKey(summary.playlist.name)
            if (key.isNotBlank()) seen.add(key)
            entries += UnifiedPlaylistEntry.LocalPlaylist(summary = summary)
        }

        catalog.playlists.forEach { playlist ->
            val key = normalizeNameKey(playlist.title)
            if (key.isBlank() || seen.add(key)) {
                entries += UnifiedPlaylistEntry.CatalogPlaylist(playlist = playlist)
            }
        }

        entries
    }

    val hasAnyResults = unifiedSongs.isNotEmpty() ||
        unifiedArtists.isNotEmpty() ||
        unifiedAlbums.isNotEmpty() ||
        unifiedPlaylists.isNotEmpty()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .then(
                if (isEmbeddedTab) {
                    Modifier.imePadding()
                } else {
                    Modifier
                        .statusBarsPadding()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .imePadding()
                }
            )
            .testTag("unified_search_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
        ) {
            if (isEmbeddedTab) {
                Text(
                    text = stringResource(R.string.nav_search),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (isEmbeddedTab) 18.dp else 6.dp,
                        end = 18.dp,
                        top = if (isEmbeddedTab) 4.dp else 8.dp,
                        bottom = 8.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isEmbeddedTab) {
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
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text(stringResource(R.string.unified_search_hint)) },
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    trailingIcon = {
                        AnimatedVisibility(
                            visible = query.isNotEmpty(),
                            enter = scaleIn(
                                initialScale = 0.72f,
                                animationSpec = spring(
                                    dampingRatio = 0.65f,
                                    stiffness = Spring.StiffnessMedium
                                )
                            ) + fadeIn(tween(140)),
                            exit = scaleOut(targetScale = 0.75f, animationSpec = tween(120)) +
                                fadeOut(tween(120))
                        ) {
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

        AnimatedContent(
            targetState = query.isBlank(),
            transitionSpec = {
                fadeIn(tween(200)) togetherWith fadeOut(tween(150))
            },
            modifier = Modifier.weight(1f),
            label = "search_idle_vs_results"
        ) { isQueryBlank ->
        if (isQueryBlank) {
            val moodChips = remember {
                listOf(
                    "Chill",
                    "Late Night",
                    "Lo-Fi",
                    "Workout",
                    "Indie",
                    "Hip-Hop",
                    "Acoustic",
                    "Electronic"
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 12.dp,
                    bottom = bottomInsetPadding.calculateBottomPadding() + 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                if (recentSearches.isNotEmpty()) {
                    item(key = "recent_searches_section") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Recent searches",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                TextButton(
                                    onClick = onClearRecentSearches,
                                    modifier = Modifier.testTag("search_clear_history_btn")
                                ) {
                                    Text("Clear")
                                }
                            }
                            recentSearches.forEach { term ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            keyboard?.hide()
                                            onSelectSearchSuggestion(term)
                                        }
                                        .padding(start = 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = term,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onRemoveRecentSearch(term) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Remove recent search",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (tasteProfile.topArtistNames.isNotEmpty() || tasteProfile.topGenres.isNotEmpty()) {
                    item(key = "picked_for_you_section") {
                        val topArtistsForChips = remember(tasteProfile.topArtistNames) {
                            tasteProfile.topArtistNames.take(5)
                        }
                        val topGenresForChips = remember(tasteProfile.topGenres) {
                            tasteProfile.topGenres.take(4)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                                    text = "Picked for you",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                topArtistsForChips.forEach { artist ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier
                                            .tactilePressScale(pressedScale = 0.94f)
                                            .clip(CircleShape)
                                            .clickable {
                                                keyboard?.hide()
                                                onOpenArtist(artist)
                                            }
                                            .testTag("search_picked_artist_${artist.lowercase().replace(" ", "_")}")
                                    ) {
                                        Text(
                                            text = artist,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp)
                                        )
                                    }
                                }
                                topGenresForChips.forEach { genre ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier
                                            .tactilePressScale(pressedScale = 0.94f)
                                            .clip(CircleShape)
                                            .clickable {
                                                keyboard?.hide()
                                                onSelectSearchSuggestion(genre)
                                            }
                                            .testTag("search_picked_genre_${genre.lowercase().replace(" ", "_")}")
                                    ) {
                                        Text(
                                            text = genre,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "mood_chips_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Explore moods",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            moodChips.forEach { mood ->
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier
                                        .tactilePressScale(pressedScale = 0.94f)
                                        .clip(CircleShape)
                                        .clickable {
                                            keyboard?.hide()
                                            onSelectSearchSuggestion(mood)
                                        }
                                        .testTag("search_mood_${mood.lowercase().replace(" ", "_")}")
                                ) {
                                    Text(
                                        text = mood,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
            // Category filter pills: All · Songs · Artists · Albums · Playlists
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(SearchFilterTab.entries, key = { it.name }) { tab ->
                    val selected = selectedTab == tab
                    val pillBg by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        animationSpec = tween(200),
                        label = "search_tab_bg_${tab.name}"
                    )
                    val pillFg by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(200),
                        label = "search_tab_fg_${tab.name}"
                    )
                    Surface(
                        shape = CircleShape,
                        color = pillBg,
                        modifier = Modifier
                            .tactilePressScale(pressedScale = 0.94f)
                            .clip(CircleShape)
                            .clickable { selectedTab = tab }
                            .testTag("search_tab_${tab.name.lowercase()}")
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = pillFg,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val slideDist = 28
                    (slideInHorizontally(tween(220)) { if (forward) slideDist else -slideDist } + fadeIn(tween(200)))
                        .togetherWith(
                            slideOutHorizontally(tween(160)) { if (forward) -slideDist else slideDist } + fadeOut(tween(140))
                        )
                },
                modifier = Modifier.weight(1f),
                label = "search_tab_content"
            ) { activeTab ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = bottomInsetPadding.calculateBottomPadding() + 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                when (activeTab) {
                    SearchFilterTab.ALL -> {
                        if (unifiedArtists.isNotEmpty()) {
                            item(key = "section_artists_carousel", contentType = "search_artists_rail") {
                                val artistsRowState = rememberLazyListState()
                                val artistsFling = rememberSnapFlingBehavior(
                                    lazyListState = artistsRowState,
                                    snapPosition = SnapPosition.Start
                                )
                                Column(
                                    modifier = Modifier.padding(bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SearchSectionHeader(
                                        title = "Artists",
                                        showSeeAll = unifiedArtists.size > 3,
                                        onSeeAll = { selectedTab = SearchFilterTab.ARTISTS }
                                    )
                                    LazyRow(
                                        state = artistsRowState,
                                        flingBehavior = artistsFling,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        items(
                                            items = unifiedArtists.take(10),
                                            key = { it.stableKey },
                                            contentType = { "search_artist_card" }
                                        ) { artist ->
                                            val isPendingAvatar = isOnline &&
                                                artist.remoteCoverUrl.isNullOrBlank() &&
                                                artist.localCoverPath.isNullOrBlank() &&
                                                artist.name.trim() !in settledArtistAvatars
                                            LaunchedEffect(artist.name, isOnline) {
                                                if (isOnline && artist.remoteCoverUrl.isNullOrBlank() && artist.localCoverPath.isNullOrBlank()) {
                                                    onResolveArtistAvatar(artist.name)
                                                }
                                            }
                                            ArtistSearchCircleCard(
                                                artist = artist,
                                                isPendingAvatar = isPendingAvatar,
                                                onClick = {
                                                    keyboard?.hide()
                                                    onRecordRecentSearch(query)
                                                    onOpenArtist(artist.name)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (unifiedAlbums.isNotEmpty()) {
                            item(key = "section_albums_carousel", contentType = "search_albums_rail") {
                                val albumsRowState = rememberLazyListState()
                                val albumsFling = rememberSnapFlingBehavior(
                                    lazyListState = albumsRowState,
                                    snapPosition = SnapPosition.Start
                                )
                                Column(
                                    modifier = Modifier.padding(bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SearchSectionHeader(
                                        title = "Albums",
                                        showSeeAll = unifiedAlbums.size > 3,
                                        onSeeAll = { selectedTab = SearchFilterTab.ALBUMS }
                                    )
                                    LazyRow(
                                        state = albumsRowState,
                                        flingBehavior = albumsFling,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        items(
                                            items = unifiedAlbums.take(10),
                                            key = { it.stableKey },
                                            contentType = { "search_album_card" }
                                        ) { entry ->
                                            AlbumSearchSquareCard(
                                                entry = entry,
                                                onClick = {
                                                    keyboard?.hide()
                                                    onRecordRecentSearch(query)
                                                    when (entry) {
                                                        is UnifiedAlbumEntry.LocalAlbum -> {
                                                            onPlayLocalTracks(entry.tracks, 0)
                                                        }
                                                        is UnifiedAlbumEntry.CatalogAlbum -> {
                                                            onOpenOnlineAlbum(entry.album)
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (unifiedPlaylists.isNotEmpty()) {
                            item(key = "section_playlists_carousel", contentType = "search_playlists_rail") {
                                val playlistsRowState = rememberLazyListState()
                                val playlistsFling = rememberSnapFlingBehavior(
                                    lazyListState = playlistsRowState,
                                    snapPosition = SnapPosition.Start
                                )
                                Column(
                                    modifier = Modifier.padding(bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SearchSectionHeader(
                                        title = "Playlists",
                                        showSeeAll = unifiedPlaylists.size > 3,
                                        onSeeAll = { selectedTab = SearchFilterTab.PLAYLISTS }
                                    )
                                    LazyRow(
                                        state = playlistsRowState,
                                        flingBehavior = playlistsFling,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        items(
                                            items = unifiedPlaylists.take(10),
                                            key = { it.stableKey },
                                            contentType = { "search_playlist_card" }
                                        ) { entry ->
                                            PlaylistSearchSquareCard(
                                                entry = entry,
                                                onClick = {
                                                    keyboard?.hide()
                                                    onRecordRecentSearch(query)
                                                    when (entry) {
                                                        is UnifiedPlaylistEntry.LocalPlaylist -> {
                                                            onOpenPlaylist(entry.summary.playlist.id)
                                                        }
                                                        is UnifiedPlaylistEntry.CatalogPlaylist -> {
                                                            onOpenOnlinePlaylist(entry.playlist)
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (unifiedSongs.isNotEmpty() &&
                            (unifiedArtists.isNotEmpty() || unifiedAlbums.isNotEmpty() || unifiedPlaylists.isNotEmpty())
                        ) {
                            item(key = "section_songs_header", contentType = "section_header") {
                                SearchSectionHeader(
                                    title = "Songs",
                                    showSeeAll = false,
                                    onSeeAll = {}
                                )
                            }
                        }

                        items(
                            items = unifiedSongs,
                            key = { it.stableKey },
                            contentType = { "search_song_row" }
                        ) { entry ->
                            UnifiedSongEntryRow(
                                entry = entry,
                                query = query,
                                localMatches = localMatches,
                                allLibraryTracks = allLibraryTracks,
                                onlineSongs = onlineSongs,
                                activeTrackStatus = activeTrackStatus,
                                onHideKeyboard = { keyboard?.hide() },
                                onRecordRecentSearch = onRecordRecentSearch,
                                onPlayLocalTracks = onPlayLocalTracks,
                                onStreamOnlineTrack = onStreamOnlineTrack,
                                onToggleFavorite = onToggleFavorite,
                                onPlayNext = onPlayNext,
                                onAddToQueue = onAddToQueue,
                                onAddToPlaylist = onAddToPlaylist,
                                onMatchSpotifyCover = onMatchSpotifyCover,
                                onSearchLyrics = onSearchLyrics,
                                onOpenArtist = onOpenArtist,
                                onEditMetadata = onEditMetadata,
                                onDeleteTrack = onDeleteTrack
                            )
                        }
                    }

                    SearchFilterTab.SONGS -> {
                        items(
                            items = unifiedSongs,
                            key = { it.stableKey },
                            contentType = { "search_song_row" }
                        ) { entry ->
                            UnifiedSongEntryRow(
                                entry = entry,
                                query = query,
                                localMatches = localMatches,
                                allLibraryTracks = allLibraryTracks,
                                onlineSongs = onlineSongs,
                                activeTrackStatus = activeTrackStatus,
                                onHideKeyboard = { keyboard?.hide() },
                                onRecordRecentSearch = onRecordRecentSearch,
                                onPlayLocalTracks = onPlayLocalTracks,
                                onStreamOnlineTrack = onStreamOnlineTrack,
                                onToggleFavorite = onToggleFavorite,
                                onPlayNext = onPlayNext,
                                onAddToQueue = onAddToQueue,
                                onAddToPlaylist = onAddToPlaylist,
                                onMatchSpotifyCover = onMatchSpotifyCover,
                                onSearchLyrics = onSearchLyrics,
                                onOpenArtist = onOpenArtist,
                                onEditMetadata = onEditMetadata,
                                onDeleteTrack = onDeleteTrack
                            )
                        }
                        if (unifiedSongs.isEmpty() && onlineState is UiLoadState.Success) {
                            item(key = "songs_empty", contentType = "empty_msg") {
                                SearchEmptyText("No songs found for \"$query\".")
                            }
                        }
                    }

                    SearchFilterTab.ARTISTS -> {
                        items(
                            items = unifiedArtists,
                            key = { it.stableKey },
                            contentType = { "search_artist_row" }
                        ) { artist ->
                            val isPendingAvatar = isOnline &&
                                artist.remoteCoverUrl.isNullOrBlank() &&
                                artist.localCoverPath.isNullOrBlank() &&
                                artist.name.trim() !in settledArtistAvatars
                            LaunchedEffect(artist.name, isOnline) {
                                if (isOnline && artist.remoteCoverUrl.isNullOrBlank() && artist.localCoverPath.isNullOrBlank()) {
                                    onResolveArtistAvatar(artist.name)
                                }
                            }
                            ArtistSearchListRow(
                                artist = artist,
                                isPendingAvatar = isPendingAvatar,
                                onClick = {
                                    keyboard?.hide()
                                    onRecordRecentSearch(query)
                                    onOpenArtist(artist.name)
                                }
                            )
                        }
                        if (unifiedArtists.isEmpty() && onlineState is UiLoadState.Success) {
                            item(key = "artists_empty", contentType = "empty_msg") {
                                SearchEmptyText("No artists found for \"$query\".")
                            }
                        }
                    }

                    SearchFilterTab.ALBUMS -> {
                        items(
                            items = unifiedAlbums,
                            key = { it.stableKey },
                            contentType = { "search_album_row" }
                        ) { entry ->
                            AlbumSearchListRow(
                                entry = entry,
                                onClick = {
                                    keyboard?.hide()
                                    onRecordRecentSearch(query)
                                    when (entry) {
                                        is UnifiedAlbumEntry.LocalAlbum -> onPlayLocalTracks(entry.tracks, 0)
                                        is UnifiedAlbumEntry.CatalogAlbum -> onOpenOnlineAlbum(entry.album)
                                    }
                                }
                            )
                        }
                        if (unifiedAlbums.isEmpty() && onlineState is UiLoadState.Success) {
                            item(key = "albums_empty", contentType = "empty_msg") {
                                SearchEmptyText("No albums found for \"$query\".")
                            }
                        }
                    }

                    SearchFilterTab.PLAYLISTS -> {
                        items(
                            items = unifiedPlaylists,
                            key = { it.stableKey },
                            contentType = { "search_playlist_row" }
                        ) { entry ->
                            PlaylistSearchListRow(
                                entry = entry,
                                onClick = {
                                    keyboard?.hide()
                                    onRecordRecentSearch(query)
                                    when (entry) {
                                        is UnifiedPlaylistEntry.LocalPlaylist -> {
                                            onOpenPlaylist(entry.summary.playlist.id)
                                        }
                                        is UnifiedPlaylistEntry.CatalogPlaylist -> {
                                            onOpenOnlinePlaylist(entry.playlist)
                                        }
                                    }
                                }
                            )
                        }
                        if (unifiedPlaylists.isEmpty() && onlineState is UiLoadState.Success) {
                            item(key = "playlists_empty", contentType = "empty_msg") {
                                SearchEmptyText("No playlists found for \"$query\".")
                            }
                        }
                    }
                }

                if (!isOnline && onlineState !is UiLoadState.Success) {
                    item(key = "search_offline_notice") {
                        com.example.ui.components.OfflineNoticeCard(
                            title = "Online catalog unavailable offline",
                            message = if (hasAnyResults) {
                                "Showing matches from your Library. Turn on internet to search millions of songs."
                            } else {
                                "No local matches found. Turn on internet to search songs, artists, and albums."
                            },
                            onOpenInternetSettings = onOpenInternetSettings,
                            compact = true,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp)
                        )
                    }
                } else when (onlineState) {
                    is UiLoadState.Loading -> {
                        item(key = "search_loading") {
                            Box(modifier = Modifier.padding(top = 6.dp)) {
                                when (activeTab) {
                                    SearchFilterTab.ALL -> {
                                        if (hasAnyResults) {
                                            TrackListSkeleton(count = 4, horizontalPadding = 6.dp)
                                        } else {
                                            SearchAllSkeleton()
                                        }
                                    }
                                    SearchFilterTab.SONGS -> {
                                        TrackListSkeleton(count = 6, horizontalPadding = 6.dp)
                                    }
                                    SearchFilterTab.ARTISTS -> {
                                        ArtistRowListSkeleton(count = 6)
                                    }
                                    SearchFilterTab.ALBUMS, SearchFilterTab.PLAYLISTS -> {
                                        TrackListSkeleton(
                                            count = 6,
                                            artworkSize = 50.dp,
                                            artworkCornerRadius = 11.dp,
                                            horizontalPadding = 6.dp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is UiLoadState.Error -> {
                        if (!hasAnyResults) {
                            item(key = "search_error") {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 10.dp)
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
                    }

                    is UiLoadState.Success -> {
                        if (activeTab == SearchFilterTab.ALL && !hasAnyResults) {
                            item(key = "search_empty") {
                                SearchEmptyText("No results found for \"$query\".")
                            }
                        }
                    }

                    is UiLoadState.Idle -> Unit
                }
            }
            }
            }
        }
        }
        }
    }
}

@Composable
private fun SearchSectionHeader(
    title: String,
    showSeeAll: Boolean,
    onSeeAll: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground
        )
        if (showSeeAll) {
            TextButton(onClick = onSeeAll) {
                Text("See all")
            }
        }
    }
}

@Composable
private fun SearchEmptyText(message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 20.dp)
    )
}

@Composable
private fun ArtistSearchCircleCard(
    artist: UnifiedArtistEntry,
    isPendingAvatar: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(88.dp)
            .tactilePressScale(pressedScale = 0.95f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .testTag("search_artist_card_${artist.name}"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AlbumArtwork(
            localPath = artist.localCoverPath,
            remoteUrl = artist.remoteCoverUrl,
            size = 76.dp,
            cornerRadius = 38.dp,
            isPendingSource = isPendingAvatar,
            fallbackSeed = artist.name
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = artist.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        Text(
            text = artist.subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ArtistSearchListRow(
    artist: UnifiedArtistEntry,
    isPendingAvatar: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp)
            .testTag("search_artist_row_${artist.name}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AlbumArtwork(
            localPath = artist.localCoverPath,
            remoteUrl = artist.remoteCoverUrl,
            size = 50.dp,
            cornerRadius = 25.dp,
            isPendingSource = isPendingAvatar,
            fallbackSeed = artist.name
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = artist.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "Open artist",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AlbumSearchSquareCard(
    entry: UnifiedAlbumEntry,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(128.dp)
            .tactilePressScale(pressedScale = 0.96f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp)
            .testTag("search_album_card_${entry.stableKey}")
    ) {
        when (entry) {
            is UnifiedAlbumEntry.LocalAlbum -> {
                val isRemote = entry.coverPath?.startsWith("http", ignoreCase = true) == true
                AlbumArtwork(
                    localPath = if (!isRemote) entry.coverPath else null,
                    remoteUrl = if (isRemote) entry.coverPath else null,
                    size = 128.dp,
                    cornerRadius = 14.dp,
                    fallbackSeed = entry.title
                )
            }
            is UnifiedAlbumEntry.CatalogAlbum -> {
                AlbumArtwork(
                    remoteUrl = entry.album.artworkUrl,
                    size = 128.dp,
                    cornerRadius = 14.dp,
                    fallbackSeed = entry.album.title
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = entry.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = entry.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AlbumSearchListRow(
    entry: UnifiedAlbumEntry,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp)
            .testTag("search_album_row_${entry.stableKey}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (entry) {
            is UnifiedAlbumEntry.LocalAlbum -> {
                val isRemote = entry.coverPath?.startsWith("http", ignoreCase = true) == true
                AlbumArtwork(
                    localPath = if (!isRemote) entry.coverPath else null,
                    remoteUrl = if (isRemote) entry.coverPath else null,
                    size = 50.dp,
                    cornerRadius = 11.dp,
                    fallbackSeed = entry.title
                )
            }
            is UnifiedAlbumEntry.CatalogAlbum -> {
                AlbumArtwork(
                    remoteUrl = entry.album.artworkUrl,
                    size = 50.dp,
                    cornerRadius = 11.dp,
                    fallbackSeed = entry.album.title
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = entry.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "Open album",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PlaylistSearchSquareCard(
    entry: UnifiedPlaylistEntry,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(128.dp)
            .tactilePressScale(pressedScale = 0.96f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp)
            .testTag("search_playlist_card_${entry.stableKey}")
    ) {
        when (entry) {
            is UnifiedPlaylistEntry.LocalPlaylist -> {
                PlaylistMosaicArtwork(
                    coverPaths = entry.summary.coverPaths,
                    modifier = Modifier.size(128.dp),
                    cornerRadius = 14.dp,
                    fallbackSeed = entry.title
                )
            }
            is UnifiedPlaylistEntry.CatalogPlaylist -> {
                AlbumArtwork(
                    remoteUrl = entry.playlist.artworkUrl,
                    size = 128.dp,
                    cornerRadius = 14.dp,
                    fallbackSeed = entry.playlist.title
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = entry.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = entry.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PlaylistSearchListRow(
    entry: UnifiedPlaylistEntry,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp)
            .testTag("search_playlist_row_${entry.stableKey}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (entry) {
            is UnifiedPlaylistEntry.LocalPlaylist -> {
                PlaylistMosaicArtwork(
                    coverPaths = entry.summary.coverPaths,
                    modifier = Modifier.size(50.dp),
                    cornerRadius = 11.dp,
                    fallbackSeed = entry.title
                )
            }
            is UnifiedPlaylistEntry.CatalogPlaylist -> {
                AlbumArtwork(
                    remoteUrl = entry.playlist.artworkUrl,
                    size = 50.dp,
                    cornerRadius = 11.dp,
                    fallbackSeed = entry.playlist.title
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = entry.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "Open playlist",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun UnifiedSongEntryRow(
    entry: UnifiedSearchEntry,
    query: String,
    localMatches: List<TrackEntity>,
    allLibraryTracks: List<TrackEntity>,
    onlineSongs: List<OnlineTrack>,
    activeTrackStatus: ActiveTrackStatus,
    onHideKeyboard: () -> Unit,
    onRecordRecentSearch: (String) -> Unit,
    onPlayLocalTracks: (List<TrackEntity>, Int) -> Unit,
    onStreamOnlineTrack: (OnlineTrack, List<OnlineTrack>) -> Unit,
    onToggleFavorite: (TrackEntity) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onAddToPlaylist: (TrackEntity) -> Unit,
    onMatchSpotifyCover: (TrackEntity) -> Unit,
    onSearchLyrics: (TrackEntity) -> Unit,
    onOpenArtist: (String) -> Unit,
    onEditMetadata: (TrackEntity) -> Unit,
    onDeleteTrack: (TrackEntity) -> Unit
) {
    when (entry) {
        is UnifiedSearchEntry.LocalEntry -> {
            val track = entry.track
            TrackRowItem(
                track = track,
                isCurrentTrack = activeTrackStatus.matchesLocalTrack(track.id),
                isPlaying = activeTrackStatus.isPlaying,
                onClick = {
                    onHideKeyboard()
                    onRecordRecentSearch(query)
                    val idx = localMatches.indexOfFirst { it.id == track.id }
                    if (idx >= 0) {
                        onPlayLocalTracks(localMatches, idx)
                    } else {
                        val libIdx = allLibraryTracks.indexOfFirst { it.id == track.id }
                        if (libIdx >= 0) {
                            onPlayLocalTracks(allLibraryTracks, libIdx)
                        } else {
                            onPlayLocalTracks(listOf(track), 0)
                        }
                    }
                },
                onToggleFavorite = { onToggleFavorite(track) },
                onPlayNext = { onPlayNext(track) },
                onAddToQueue = { onAddToQueue(track) },
                onAddToPlaylist = { onAddToPlaylist(track) },
                onMatchSpotifyCover = { onMatchSpotifyCover(track) },
                onSearchLyrics = { onSearchLyrics(track) },
                onGoToArtist = {
                    onHideKeyboard()
                    onOpenArtist(track.artist)
                },
                onEditMetadata = { onEditMetadata(track) },
                onDelete = { onDeleteTrack(track) }
            )
        }

        is UnifiedSearchEntry.CatalogEntry -> {
            val song = entry.song
            val isCurrent = activeTrackStatus.matchesOnlineTrack(song.id, song.title, song.artists)

            UnifiedSongSearchRow(
                song = song,
                isCurrentTrack = isCurrent,
                isPlaying = isCurrent && activeTrackStatus.isPlaying,
                isBuffering = isCurrent && activeTrackStatus.isBuffering,
                onTapRow = {
                    onHideKeyboard()
                    onRecordRecentSearch(query)
                    onStreamOnlineTrack(song, onlineSongs)
                }
            )
        }
    }
}

@Composable
private fun UnifiedSongSearchRow(
    song: OnlineTrack,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onTapRow: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isCurrentTrack) MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.7f)
                else Color.Transparent
            )
            .clickable(onClick = onTapRow)
            .padding(horizontal = 6.dp, vertical = 9.dp)
            .testTag("online_result_${song.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            AlbumArtwork(
                remoteUrl = song.coverUrl,
                size = 48.dp,
                cornerRadius = 11.dp,
                fallbackSeed = song.title
            )
            if (isCurrentTrack) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        AnimatedEqualizerBars(isPlaying = isPlaying, color = Color.White)
                    }
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (isCurrentTrack) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isCurrentTrack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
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
    }
}
