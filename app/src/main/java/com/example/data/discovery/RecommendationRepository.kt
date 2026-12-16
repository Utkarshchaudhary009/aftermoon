package com.example.data.discovery

import com.example.data.api.AfterLifeApiRepository
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlinePlaylist
import com.example.data.api.OnlineTrack
import com.example.data.api.SimilarArtistItem
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

data class SuggestedPlaylist(
    val id: String,
    val title: String,
    val subtitle: String,
    val tracks: List<TrackEntity>
)

/**
 * Session-scoped discovery pool holding already-fetched related artists and surplus tracks/albums/playlists
 * so horizontal shelf extensions (Quick Picks, Album/Artist/Playlist rails) and vertical endless chapters
 * can drain in 0ms or perform a single fast 1-hop fetch instead of repeating 2-hop waterfalls.
 */
private class DiscoverySessionPool {
    val relatedArtists = mutableListOf<SimilarArtistItem>()
    val spareTracks = ArrayDeque<OnlineTrack>()
    val spareAlbums = ArrayDeque<OnlineAlbum>()
    val sparePlaylists = ArrayDeque<OnlinePlaylist>()
    var nextArtistCursor: Int = 0

    @Synchronized
    fun clear() {
        relatedArtists.clear()
        spareTracks.clear()
        spareAlbums.clear()
        sparePlaylists.clear()
        nextArtistCursor = 0
    }

    @Synchronized
    fun addRelatedArtists(items: List<SimilarArtistItem>) {
        val existing = relatedArtists.map { it.name.trim().lowercase() }.toMutableSet()
        for (item in items) {
            val norm = item.name.trim().lowercase()
            if (norm.isNotBlank() && existing.add(norm)) {
                relatedArtists += item
            }
        }
    }

    @Synchronized
    fun nextArtistBatch(count: Int, excludeLower: Set<String>): List<SimilarArtistItem> {
        val out = mutableListOf<SimilarArtistItem>()
        while (nextArtistCursor < relatedArtists.size && out.size < count) {
            val candidate = relatedArtists[nextArtistCursor++]
            if (candidate.name.trim().lowercase() !in excludeLower) {
                out += candidate
            }
        }
        return out
    }

    @Synchronized
    fun snapshotRelatedArtists(): List<SimilarArtistItem> = relatedArtists.toList()

    @Synchronized
    fun offerTracks(items: List<OnlineTrack>) {
        if (spareTracks.size >= 80) return
        val seen = spareTracks.map { it.id }.toMutableSet()
        for (item in items) {
            if (spareTracks.size >= 80) break
            if (seen.add(item.id)) spareTracks.addLast(item)
        }
    }

    @Synchronized
    fun drainTracks(count: Int, excludeTrackKeys: Set<String>, ownedKeys: Set<String>, skippedKeys: Set<String>, skippedArtists: Set<String>): List<OnlineTrack> {
        val out = mutableListOf<OnlineTrack>()
        val perArtist = mutableMapOf<String, Int>()
        val remaining = ArrayDeque<OnlineTrack>()
        while (spareTracks.isNotEmpty()) {
            val t = spareTracks.removeFirst()
            if (out.size >= count) {
                remaining.addLast(t)
                continue
            }
            val key = "${t.title.trim().lowercase()}|${t.artists.trim().lowercase()}"
            val artistNorm = t.artists.split(",", "&", "feat.", "ft.").firstOrNull()?.trim()?.lowercase().orEmpty()
            if (key in excludeTrackKeys || key in ownedKeys || key in skippedKeys || artistNorm in skippedArtists) {
                continue
            }
            val c = perArtist[artistNorm] ?: 0
            if (c >= 1) {
                remaining.addLast(t)
                continue
            }
            perArtist[artistNorm] = c + 1
            out += t
        }
        while (remaining.isNotEmpty()) spareTracks.addLast(remaining.removeFirst())
        return out
    }

    @Synchronized
    fun offerAlbums(items: List<OnlineAlbum>) {
        if (spareAlbums.size >= 40) return
        val seen = spareAlbums.map { it.id }.toMutableSet()
        for (item in items) {
            if (spareAlbums.size >= 40) break
            if (seen.add(item.id)) spareAlbums.addLast(item)
        }
    }

    @Synchronized
    fun drainAlbums(count: Int, excludeIds: Set<String>): List<OnlineAlbum> {
        val out = mutableListOf<OnlineAlbum>()
        while (spareAlbums.isNotEmpty() && out.size < count) {
            val a = spareAlbums.removeFirst()
            if (a.id !in excludeIds && !a.artworkUrl.isNullOrBlank()) out += a
        }
        return out
    }

    @Synchronized
    fun offerPlaylists(items: List<OnlinePlaylist>) {
        if (sparePlaylists.size >= 30) return
        val seen = sparePlaylists.map { it.id }.toMutableSet()
        for (item in items) {
            if (sparePlaylists.size >= 30) break
            if (seen.add(item.id)) sparePlaylists.addLast(item)
        }
    }

    @Synchronized
    fun drainPlaylists(count: Int, excludeIds: Set<String>): List<OnlinePlaylist> {
        val out = mutableListOf<OnlinePlaylist>()
        while (sparePlaylists.isNotEmpty() && out.size < count) {
            val p = sparePlaylists.removeFirst()
            if (p.id !in excludeIds && p.title.isNotBlank()) out += p
        }
        return out
    }
}

/**
 * High-speed recommendation & discovery engine with session artist-graph pooling,
 * progressive Home feed streaming, 0ms horizontal shelf extensions, and unified
 * Personal (always available online + offline) and Online Discovery mixes.
 */
class RecommendationRepository(
    private val apiRepository: AfterLifeApiRepository,
    private val backendClient: RecommendationsBackendClient? = null
) {
    private val sessionPool = DiscoverySessionPool()
    private val onlineMixBuilder = OnlineMixBuilder(apiRepository)

    fun clear() {
        sessionPool.clear()
    }

    suspend fun fetchRecommendedPlaylistTracks(
        playlistId: String,
        backendBaseUrl: String,
        countryCode: String = java.util.Locale.getDefault().country.ifBlank { "US" }
    ): Result<List<OnlineTrack>> {
        val client = backendClient
            ?: return Result.failure(IllegalStateException("Recommendations backend client not initialized"))
        return client.fetchPlaylistTracks(
            baseUrl = backendBaseUrl,
            playlistId = playlistId,
            countryCode = countryCode
        )
    }

    fun topSeedArtists(tracks: List<TrackEntity>, limit: Int = 4): List<String> {
        val now = System.currentTimeMillis()
        return tracks
            .filter {
                it.artist.isNotBlank() &&
                    !it.artist.equals("Unknown Artist", ignoreCase = true)
            }
            .groupBy { it.artist.trim() }
            .map { (artist, artistTracks) ->
                var score = 0.0
                for (track in artistTracks) {
                    score += 1.0
                    score += track.playCount.coerceAtMost(50) * 2.0
                    if (track.isFavorite) score += 8.0
                    val lastPlayed = track.lastPlayedAt
                    if (lastPlayed != null) {
                        val days = ((now - lastPlayed) / DAY_MS).coerceAtLeast(0L)
                        score += 12.0 / (1.0 + days)
                    }
                }
                artist to score
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(limit)
    }

    /**
     * Builds all 12 Always-Available Personal Mixes from the user's library & listening history.
     * Shown BOTH when online (alongside Online Discovery Mixes) AND when offline (100% playable).
     */
    fun buildSuggestedPlaylists(
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile? = null
    ): List<SuggestedPlaylist> {
        if (tracks.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val suggestions = mutableListOf<SuggestedPlaylist>()

        val skippedKeys = tasteProfile?.skippedTrackKeys.orEmpty()
        fun isSuppressed(t: TrackEntity): Boolean =
            !t.isFavorite && trackKey(t.title, t.artist) in skippedKeys

        // 1. Your Favorites (always near the front online & offline)
        val favorites = tracks.filter { it.isFavorite }
        if (favorites.size >= 2) {
            suggestions += SuggestedPlaylist(
                id = "favorites",
                title = "Your Favorites",
                subtitle = "${favorites.size} songs you love",
                tracks = favorites
            )
        }

        // 2. Recent: most recently listened songs
        val recent = tracks
            .filter { it.lastPlayedAt != null || it.playCount > 0 }
            .sortedByDescending { it.lastPlayedAt ?: 0L }
            .take(25)
        if (recent.isNotEmpty()) {
            suggestions += SuggestedPlaylist(
                id = "recent",
                title = "Recent",
                subtitle = "Recently listened",
                tracks = recent
            )
        }

        // 3. Time-of-Day Mix (Morning Boost / Afternoon Flow / Evening Unwind / Late Night Drive)
        if (tasteProfile != null) {
            val slot = tasteProfile.currentTimeSlot
            val slotArtistSet = tasteProfile.currentSlotTopArtists
                .map { it.trim().lowercase() }
                .toSet()
            val slotTracks = tracks
                .filter { !isSuppressed(it) }
                .filter { track ->
                    track.id in tasteProfile.currentSlotTrackIds ||
                        track.artist.trim().lowercase() in slotArtistSet
                }
                .sortedByDescending { track ->
                    val inDirectSlot = if (track.id in tasteProfile.currentSlotTrackIds) 100L else 0L
                    inDirectSlot + track.playCount * 3L + (track.totalListenedMs / 60_000L) - track.skipCount * 4L
                }
                .take(25)
            if (slotTracks.size >= 2) {
                suggestions += SuggestedPlaylist(
                    id = "time_slot_${slot.name.lowercase()}",
                    title = slot.mixTitle,
                    subtitle = "Matched to your ${slot.label.lowercase()} vibe",
                    tracks = slotTracks
                )
            }
        }

        // 4. Heavy Rotation: weighted by plays, listen time, and low skips
        val heavyRotation = tracks
            .filter { (it.playCount > 0 || it.totalListenedMs > 30_000L) && !isSuppressed(it) }
            .sortedByDescending { track ->
                track.playCount * 3L +
                    (track.totalListenedMs / 60_000L) +
                    (if (track.isFavorite) 6L else 0L) -
                    track.skipCount * 4L
            }
            .take(25)
        if (heavyRotation.size >= 3) {
            suggestions += SuggestedPlaylist(
                id = "heavy-rotation",
                title = "Heavy Rotation",
                subtitle = "Your top-listened tracks",
                tracks = heavyRotation
            )
        }

        // 5. Rediscover: loved tracks not played in the last 7 days
        val sevenDaysAgo = now - (7L * DAY_MS)
        val rediscover = tracks
            .filter { track ->
                (track.isFavorite || track.playCount >= 2) &&
                    !isSuppressed(track) &&
                    track.lastPlayedAt != null &&
                    track.lastPlayedAt < sevenDaysAgo
            }
            .sortedByDescending { it.playCount * 2L + (if (it.isFavorite) 8L else 0L) }
            .take(25)
        if (rediscover.size >= 2) {
            suggestions += SuggestedPlaylist(
                id = "rediscover",
                title = "Rediscover",
                subtitle = "Favorites you haven't played lately",
                tracks = rediscover
            )
        }

        // 6. Deep Cuts (Unplayed Gems): songs in library with 0-1 plays so nothing gets forgotten
        val deepCuts = tracks
            .filter { it.playCount <= 1 && !isSuppressed(it) }
            .sortedBy { it.playCount }
            .take(25)
        if (deepCuts.size >= 3) {
            suggestions += SuggestedPlaylist(
                id = "deep-cuts",
                title = "Deep Cuts",
                subtitle = "Unplayed gems in your library",
                tracks = deepCuts
            )
        }

        // 7. Fresh Downloads: newly downloaded songs
        val fresh = tracks
            .filter { it.sourceType == TrackSourceType.YT_DOWNLOAD }
            .sortedByDescending { it.addedAt }
            .take(25)
        if (fresh.isNotEmpty()) {
            suggestions += SuggestedPlaylist(
                id = "fresh",
                title = "Fresh Downloads",
                subtitle = "Newly saved to your phone",
                tracks = fresh
            )
        }

        // 8. Top 2 Local Artist Mixes
        val topArtists = buildList {
            tasteProfile?.topArtistNames?.forEach { add(it) }
            topSeedArtists(tracks, limit = 4).forEach { add(it) }
        }.distinctBy { it.trim().lowercase() }
        var addedArtistMixes = 0
        for (artistSeed in topArtists) {
            if (addedArtistMixes >= 2) break
            val artistTracks = tracks.filter {
                it.artist.trim().equals(artistSeed, ignoreCase = true) && !isSuppressed(it)
            }
            if (artistTracks.size >= 2) {
                suggestions += SuggestedPlaylist(
                    id = "artist:${artistSeed.lowercase()}",
                    title = "$artistSeed Mix",
                    subtitle = "${artistTracks.size} songs in your library",
                    tracks = artistTracks
                )
                addedArtistMixes++
            }
        }

        // 9. Top 2 Local Genre Mixes
        val genreGroups = tracks
            .filter { it.genre.isNotBlank() && !isSuppressed(it) }
            .groupBy { it.genre.trim() }
            .entries
            .filter { it.value.size >= 3 }
            .sortedByDescending { (genre, list) ->
                val tasteBoost = if (tasteProfile?.topGenres?.any { it.equals(genre, ignoreCase = true) } == true) 100 else 0
                tasteBoost + list.size
            }
            .take(2)
        genreGroups.forEach { (genre, genreTracks) ->
            suggestions += SuggestedPlaylist(
                id = "genre:${genre.lowercase()}",
                title = "$genre Mix",
                subtitle = "${genreTracks.size} songs",
                tracks = genreTracks.take(25)
            )
        }

        // 10. Quick Commute: punchy tracks under 3m30s
        val quickCommute = tracks
            .filter { it.durationMs in 45_000L..210_000L && !isSuppressed(it) }
            .sortedByDescending { (if (it.isFavorite) 6L else 0L) + it.playCount * 2L }
            .take(25)
        if (quickCommute.size >= 4) {
            suggestions += SuggestedPlaylist(
                id = "quick-commute",
                title = "Quick Commute",
                subtitle = "Short & punchy tracks under 3.5 min",
                tracks = quickCommute
            )
        }

        // 11. Long Play: extended tracks 4m30s+
        val longPlay = tracks
            .filter { it.durationMs >= 270_000L && !isSuppressed(it) }
            .sortedByDescending { it.durationMs }
            .take(25)
        if (longPlay.size >= 3) {
            suggestions += SuggestedPlaylist(
                id = "long-play",
                title = "Long Play",
                subtitle = "Extended tracks for deep listening",
                tracks = longPlay
            )
        }

        // 12. Era / Decade Mix (from tagged release years)
        val decadeGroup = tracks
            .filter { !isSuppressed(it) }
            .mapNotNull { t ->
                val yr = Regex("(19|20)\\d{2}").find(t.releaseYear)?.value?.toIntOrNull()
                if (yr != null) ((yr / 10) * 10) to t else null
            }
            .groupBy({ it.first }, { it.second })
            .entries
            .filter { it.value.size >= 3 }
            .maxByOrNull { it.value.size }
        if (decadeGroup != null) {
            val decadeLabel = "${decadeGroup.key}s"
            suggestions += SuggestedPlaylist(
                id = "decade_${decadeGroup.key}",
                title = "$decadeLabel Throwback",
                subtitle = "${decadeGroup.value.size} songs from the $decadeLabel",
                tracks = decadeGroup.value.take(25)
            )
        }

        return suggestions.distinctBy { it.id }.take(12)
    }

    /**
     * Progressive streaming Home feed:
     *  - Stage 1: Emits Quick Picks + More Like <Anchor> as soon as the first fast batch resolves
     *             while seeding [sessionPool] with surplus tracks & related artists (for 0ms horizontal swipes).
     *  - Stage 2: Streams Hero Spotlight, Albums to Explore, Curated Playlists, and Breakout Deck.
     *  - Stage 3: Streams all 8 Online Discovery Mixes right alongside Always-Available Personal Mixes.
     */
    fun streamRichHomeFeed(
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile,
        backendBaseUrl: String,
        countryCode: String = Locale.getDefault().country.ifBlank { "US" },
        slowNetworkMode: Boolean = false
    ): Flow<HomeFeedProgressiveUpdate> = flow {
        sessionPool.clear()

        val callTimeoutMs = if (slowNetworkMode) 11_000L else 9_000L
        val backendTimeoutMs = if (slowNetworkMode) 7_500L else 6_500L
        val ownedKeys = tracks.map { trackKey(it.title, it.artist) }.toSet()
        val skippedTrackKeys = tasteProfile.skippedTrackKeys
        val skippedArtists = tasteProfile.skippedArtists.map { it.trim().lowercase() }.toSet()
        val knownArtists = buildKnownSeedPool(tracks, tasteProfile, countryCode)
        val knownArtistLower = (
            tasteProfile.topArtistNames + tracks.map { it.artist }
            ).map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()

        val primaryAnchor = knownArtists.firstOrNull() ?: "Arijit Singh"
        val secondaryAnchor = knownArtists.drop(1).shuffled().firstOrNull() ?: primaryAnchor
        val regionTag = regionalQueryPrefix(countryCode)
        val regionDisplay = regionalDisplayLabel(countryCode)
        val vibeQuery = buildDefaultTimeSlotQuery(tasteProfile, regionTag)

        val usedTrackKeys = mutableSetOf<String>()
        fun filterFreshTracks(
            candidates: List<OnlineTrack>,
            maxPerArtist: Int,
            limit: Int,
            excludeKnownArtists: Boolean = false
        ): List<OnlineTrack> {
            val perArtist = mutableMapOf<String, Int>()
            val out = mutableListOf<OnlineTrack>()
            val leftovers = mutableListOf<OnlineTrack>()
            for (item in candidates) {
                val tKey = trackKey(item.title, item.artists)
                if (tKey in ownedKeys || tKey in skippedTrackKeys || tKey in usedTrackKeys) continue
                val artistNorm = primaryArtistNorm(item.artists)
                if (artistNorm in skippedArtists) continue
                if (excludeKnownArtists && artistNorm in knownArtistLower) continue
                val count = perArtist[artistNorm] ?: 0
                if (out.size >= limit || count >= maxPerArtist) {
                    leftovers += item
                    continue
                }
                perArtist[artistNorm] = count + 1
                usedTrackKeys += tKey
                out += item
            }
            // Save surplus tracks into Session Pool so horizontal Quick Picks extension is 0ms!
            if (leftovers.isNotEmpty()) sessionPool.offerTracks(leftovers)
            return out
        }

        // --- Stage 1 (Fast First Paint): Only wait for fast primary calls before emitting! ---
        val stage1Fast = coroutineScope {
            val backendDeferred = async {
                val cleanedUrl = backendBaseUrl.trim()
                if (cleanedUrl.isNotBlank() && backendClient != null) {
                    withTimeoutOrNull(backendTimeoutMs) {
                        backendClient.fetchHomeDiscovery(
                            baseUrl = cleanedUrl,
                            tasteProfile = tasteProfile,
                            ownedTracks = tracks,
                            countryCode = countryCode
                        ).getOrNull()
                    }
                } else null
            }
            val relatedPrimaryDeferred = async {
                withTimeoutOrNull(callTimeoutMs) {
                    runCatching { apiRepository.fetchRelatedArtistsForOnboarding(primaryAnchor) }
                        .getOrDefault(emptyList())
                }.orEmpty()
            }
            val relatedSecondaryDeferred = async {
                if (!slowNetworkMode && !secondaryAnchor.equals(primaryAnchor, ignoreCase = true)) {
                    withTimeoutOrNull(callTimeoutMs) {
                        runCatching { apiRepository.fetchRelatedArtistsForOnboarding(secondaryAnchor) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }
            val anchorSongsDeferred = async {
                withTimeoutOrNull(callTimeoutMs) {
                    apiRepository.searchSongs(secondaryAnchor, limit = 10).getOrDefault(emptyList())
                }.orEmpty()
            }
            val vibeTracksDeferred = async {
                if (vibeQuery.isNotBlank()) {
                    withTimeoutOrNull(callTimeoutMs) {
                        apiRepository.searchSongs(vibeQuery, limit = 16).getOrDefault(emptyList())
                    }.orEmpty()
                } else emptyList()
            }

            val relatedPrimary = relatedPrimaryDeferred.await()
            val relatedSecondary = relatedSecondaryDeferred.await()
            val brandNewArtists: List<SimilarArtistItem> = (relatedPrimary + relatedSecondary)
                .filter { item ->
                    val norm = item.name.trim().lowercase()
                    norm.isNotBlank() && norm !in knownArtistLower && norm !in skippedArtists
                }
                .distinctBy { it.name.trim().lowercase() }

            // Cache related artist graph in Session Pool so future extensions skip Hop 1!
            sessionPool.addRelatedArtists(brandNewArtists)

            val anchorSongs = anchorSongsDeferred.await()
            val vibeTracks = vibeTracksDeferred.await()
            val remoteBundle = backendDeferred.await()

            val fastQuickPickCandidates = buildList {
                remoteBundle?.suggestedTracks?.let { addAll(it) }
                addAll(anchorSongs.shuffled().take(6))
                addAll(vibeTracks)
            }
            val initialQuickPicks = filterFreshTracks(fastQuickPickCandidates, maxPerArtist = 1, limit = 12)
            val newVoiceItems = brandNewArtists.take(10).map { item ->
                RecommendedArtistItem(
                    artistId = item.id,
                    name = item.name,
                    imageUrl = item.artworkUrl,
                    reason = "Because you like $primaryAnchor"
                )
            }

            val initialShelves = mutableListOf<HomeDiscoveryShelf>()
            if (initialQuickPicks.size >= 3) {
                initialShelves += HomeDiscoveryShelf.QuickPicks(
                    id = "quick_picks_home",
                    title = "Quick picks",
                    subtitle = "Fresh mixes & new voices",
                    tracks = initialQuickPicks,
                    canExtend = true
                )
            }
            if (newVoiceItems.isNotEmpty()) {
                initialShelves += HomeDiscoveryShelf.ArtistRail(
                    id = "new_voices_${primaryAnchor.lowercase()}",
                    title = "More like $primaryAnchor",
                    subtitle = "New artists to discover",
                    artists = newVoiceItems,
                    canExtend = true
                )
            }

            Stage1FastBundle(
                initialShelves = initialShelves,
                initialQuickPicks = initialQuickPicks,
                newVoiceItems = newVoiceItems,
                brandNewArtists = brandNewArtists,
                anchorSongs = anchorSongs,
                vibeTracks = vibeTracks,
                remoteBundle = remoteBundle
            )
        }

        // Emit Stage 1 IMMEDIATELY so the feed appears fast even on slow mobile networks!
        if (stage1Fast.initialShelves.isNotEmpty()) {
            emit(
                HomeFeedProgressiveUpdate(
                    shelves = stage1Fast.initialShelves,
                    onlineMixes = emptyList(),
                    legacyBundle = stage1Fast.remoteBundle ?: HomeDiscoveryBundle(
                        suggestedTracks = stage1Fast.initialQuickPicks,
                        similarArtists = stage1Fast.newVoiceItems,
                        fromBackend = false
                    ),
                    isComplete = false
                )
            )
        }

        // --- Stage 2: Fetch hop-2 discovery songs, albums & curated playlists with bounded fan-out ---
        val hop2Limit = if (slowNetworkMode) 2 else 4
        val albumArtistLimit = if (slowNetworkMode) 2 else 3
        val hop2Artists = stage1Fast.brandNewArtists.shuffled().take(5).map { it.name }.ifEmpty {
            OnboardingArtistCatalog.buildStarterArtists(
                countryCode = countryCode,
                targetCount = 5,
                excludeLowercase = knownArtistLower
            )
        }
        val playlistQuery = "$regionTag ${timeSlotPlaylistQuery(tasteProfile.currentTimeSlot)}".trim()

        val stage2Data = coroutineScope {
            val hop2SongsDeferred = hop2Artists.take(hop2Limit).map { newArtist ->
                async {
                    withTimeoutOrNull(callTimeoutMs) {
                        apiRepository.searchSongs(newArtist, limit = 10).getOrDefault(emptyList())
                    }.orEmpty()
                }
            }
            val albumsDeferred = (hop2Artists.take(albumArtistLimit) + primaryAnchor).distinct().map { artistName ->
                async {
                    withTimeoutOrNull(callTimeoutMs) {
                        apiRepository.searchAlbums(artistName, limit = 8)
                    }.orEmpty()
                }
            }
            val curatedPlaylistsDeferred = async {
                withTimeoutOrNull(callTimeoutMs) {
                    apiRepository.searchPlaylists(playlistQuery, limit = 14)
                }.orEmpty()
            }

            Triple(
                hop2SongsDeferred.awaitAll().flatten(),
                albumsDeferred.awaitAll().flatten(),
                curatedPlaylistsDeferred.await()
            )
        }
        val hop2Songs = stage2Data.first
        val rawAlbums = stage2Data.second
        val curatedPlaylists = stage2Data.third

        val extraQuickPicks = if (stage1Fast.initialQuickPicks.size < 12) {
            filterFreshTracks(
                hop2Songs.shuffled(),
                maxPerArtist = 1,
                limit = (12 - stage1Fast.initialQuickPicks.size).coerceAtLeast(0)
            )
        } else {
            sessionPool.offerTracks(hop2Songs.shuffled())
            emptyList()
        }
        val quickPicks = (stage1Fast.initialQuickPicks + extraQuickPicks).take(12)

        val freshAlbums = rawAlbums
            .filter { it.title.isNotBlank() && !it.artworkUrl.isNullOrBlank() }
            .distinctBy { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
            .sortedByDescending { it.year ?: 0 }

        val spotlightAlbum = freshAlbums.firstOrNull {
            primaryArtistNorm(it.artist) !in knownArtistLower
        } ?: freshAlbums.firstOrNull()

        val spotlightTrack = if (spotlightAlbum == null) {
            filterFreshTracks(hop2Songs, maxPerArtist = 1, limit = 1, excludeKnownArtists = true).firstOrNull()
        } else null

        val fullShelves = mutableListOf<HomeDiscoveryShelf>()
        if (quickPicks.size >= 3) {
            fullShelves += HomeDiscoveryShelf.QuickPicks(
                id = "quick_picks_home",
                title = "Quick picks",
                subtitle = "Fresh mixes & new voices",
                tracks = quickPicks,
                canExtend = true
            )
        }
        if (spotlightAlbum != null) {
            val yearSuffix = spotlightAlbum.year?.let { " • $it" }.orEmpty()
            fullShelves += HomeDiscoveryShelf.HeroSpotlight(
                id = "hero_album_${spotlightAlbum.id}",
                eyebrow = "BECAUSE YOU LIKE ${primaryAnchor.uppercase(Locale.US)}",
                title = spotlightAlbum.title,
                subtitle = "${spotlightAlbum.artist}$yearSuffix",
                artworkUrl = spotlightAlbum.artworkUrl,
                album = spotlightAlbum
            )
        } else if (spotlightTrack != null) {
            fullShelves += HomeDiscoveryShelf.HeroSpotlight(
                id = "hero_track_${spotlightTrack.id}",
                eyebrow = "FRESH DISCOVERY",
                title = spotlightTrack.title,
                subtitle = spotlightTrack.artists,
                artworkUrl = spotlightTrack.coverUrl,
                track = spotlightTrack,
                queueTracks = listOf(spotlightTrack) + quickPicks
            )
        }

        val allNonSpotlightAlbums = freshAlbums.filter { it.id != spotlightAlbum?.id }
        val railAlbums = allNonSpotlightAlbums.take(10)
        if (allNonSpotlightAlbums.size > 10) {
            sessionPool.offerAlbums(allNonSpotlightAlbums.drop(10))
        }
        if (railAlbums.isNotEmpty()) {
            fullShelves += HomeDiscoveryShelf.AlbumRail(
                id = "albums_to_explore_home",
                title = "Albums to explore",
                subtitle = "Full projects beyond your library",
                albums = railAlbums,
                canExtend = true
            )
        }

        if (stage1Fast.newVoiceItems.isNotEmpty()) {
            fullShelves += HomeDiscoveryShelf.ArtistRail(
                id = "new_voices_${primaryAnchor.lowercase()}",
                title = "More like $primaryAnchor",
                subtitle = "New artists to discover",
                artists = stage1Fast.newVoiceItems,
                canExtend = true
            )
        }

        val cleanPlaylists = curatedPlaylists
            .filter { it.title.isNotBlank() }
            .distinctBy { it.id }
        val initialPlaylists = cleanPlaylists.take(10)
        if (cleanPlaylists.size > 10) {
            sessionPool.offerPlaylists(cleanPlaylists.drop(10))
        }
        if (initialPlaylists.isNotEmpty()) {
            fullShelves += HomeDiscoveryShelf.CuratedPlaylists(
                id = "curated_playlists_home",
                title = "${tasteProfile.currentTimeSlot.label} playlists",
                subtitle = "Curated sets to press play on",
                playlists = initialPlaylists,
                canExtend = true
            )
        }

        val breakoutCandidates = buildList {
            addAll(hop2Songs)
            stage1Fast.remoteBundle?.trendingTracks?.let { addAll(it) }
            addAll(stage1Fast.vibeTracks)
        }.shuffled()
        val breakoutTracks = filterFreshTracks(
            breakoutCandidates,
            maxPerArtist = 1,
            limit = 5,
            excludeKnownArtists = true
        )
        if (breakoutTracks.isNotEmpty()) {
            fullShelves += HomeDiscoveryShelf.TrackDeck(
                id = "breakout_tracks_home",
                title = "Fresh outside your bubble",
                subtitle = "Songs from artists you haven't played yet",
                tracks = breakoutTracks
            )
        }

        val legacyBundle = stage1Fast.remoteBundle ?: HomeDiscoveryBundle(
            suggestedTracks = quickPicks,
            trendingTracks = breakoutTracks,
            recommendedPlaylists = emptyList(),
            similarArtists = stage1Fast.newVoiceItems,
            fromBackend = false
        )

        emit(
            HomeFeedProgressiveUpdate(
                shelves = fullShelves,
                onlineMixes = emptyList(),
                legacyBundle = legacyBundle,
                isComplete = false
            )
        )

        // --- Stage 3: Build Online Discovery Mixes with strict timeout so slow networks never stall ---
        val mixesTimeoutMs = if (slowNetworkMode) 15_000L else 22_000L
        val onlineMixes = withTimeoutOrNull(mixesTimeoutMs) {
            runCatching {
                onlineMixBuilder.buildOnlineMixes(
                    tracks = tracks,
                    tasteProfile = tasteProfile,
                    knownAnchors = knownArtists,
                    discoveredRelatedArtists = stage1Fast.brandNewArtists,
                    preloadedDiscoveryTracks = (hop2Songs + stage1Fast.vibeTracks).shuffled(),
                    regionTag = regionTag,
                    regionDisplay = regionDisplay
                )
            }.getOrDefault(emptyList())
        }.orEmpty()

        emit(
            HomeFeedProgressiveUpdate(
                shelves = fullShelves,
                onlineMixes = onlineMixes,
                legacyBundle = legacyBundle,
                isComplete = true
            )
        )
    }.flowOn(Dispatchers.IO)

    private data class Stage1FastBundle(
        val initialShelves: List<HomeDiscoveryShelf>,
        val initialQuickPicks: List<OnlineTrack>,
        val newVoiceItems: List<RecommendedArtistItem>,
        val brandNewArtists: List<SimilarArtistItem>,
        val anchorSongs: List<OnlineTrack>,
        val vibeTracks: List<OnlineTrack>,
        val remoteBundle: HomeDiscoveryBundle?
    )

    /**
     * 0ms-first horizontal extension for Quick Picks shelves:
     * Drains up to 9 fresh tracks (+3 full columns) immediately from [sessionPool],
     * falling back to a single fast 1-hop parallel fetch using already-cached related artists.
     */
    suspend fun extendQuickPicksTracks(
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile,
        countryCode: String,
        excludeTrackKeys: Set<String>,
        desiredCount: Int = 9
    ): List<OnlineTrack> = withContext(Dispatchers.IO) {
        val ownedKeys = tracks.map { trackKey(it.title, it.artist) }.toSet()
        val skippedKeys = tasteProfile.skippedTrackKeys
        val skippedArtists = tasteProfile.skippedArtists.map { it.trim().lowercase() }.toSet()

        // 1. Instant 0ms drain from warm session pool
        val fromPool = sessionPool.drainTracks(
            count = desiredCount,
            excludeTrackKeys = excludeTrackKeys,
            ownedKeys = ownedKeys,
            skippedKeys = skippedKeys,
            skippedArtists = skippedArtists
        )
        if (fromPool.size >= desiredCount) {
            return@withContext fromPool
        }

        // 2. Single fast 1-hop parallel refill using cached related-artist graph (NO Hop-1 waterfall!)
        val seedArtists = sessionPool.nextArtistBatch(count = 3, excludeLower = skippedArtists)
            .map { it.name }
            .ifEmpty {
                val knownLower = (tasteProfile.topArtistNames + tracks.map { it.artist })
                    .map { it.trim().lowercase() }.toSet()
                OnboardingArtistCatalog.buildStarterArtists(
                    countryCode = countryCode,
                    targetCount = 3,
                    excludeLowercase = knownLower + skippedArtists
                )
            }

        val fetched = coroutineScope {
            seedArtists.map { artist ->
                async { apiRepository.searchSongs(artist, limit = 10).getOrDefault(emptyList()) }
            }.awaitAll().flatten().shuffled()
        }

        val seenKeys = (excludeTrackKeys + fromPool.map { trackKey(it.title, it.artists) }).toMutableSet()
        val perArtist = mutableMapOf<String, Int>()
        val result = fromPool.toMutableList()
        val leftovers = mutableListOf<OnlineTrack>()
        for (item in fetched) {
            val k = trackKey(item.title, item.artists)
            if (k in ownedKeys || k in skippedKeys || k in seenKeys) continue
            val a = primaryArtistNorm(item.artists)
            if (a in skippedArtists) continue
            val c = perArtist[a] ?: 0
            if (result.size >= desiredCount || c >= 1) {
                leftovers += item
                continue
            }
            perArtist[a] = c + 1
            seenKeys += k
            result += item
        }
        if (leftovers.isNotEmpty()) sessionPool.offerTracks(leftovers)
        result
    }

    /** Seamless horizontal extension for Album Rails (0ms pool drain + 1-hop fallback). */
    suspend fun extendAlbumRail(
        countryCode: String,
        excludeAlbumIds: Set<String>,
        desiredCount: Int = 8
    ): List<OnlineAlbum> = withContext(Dispatchers.IO) {
        val fromPool = sessionPool.drainAlbums(desiredCount, excludeAlbumIds)
        if (fromPool.size >= desiredCount) return@withContext fromPool

        val seeds = sessionPool.nextArtistBatch(count = 2, excludeLower = emptySet())
            .map { it.name }
            .ifEmpty {
                OnboardingArtistCatalog.buildStarterArtists(countryCode = countryCode, targetCount = 2)
            }
        val fetched = coroutineScope {
            seeds.map { async { apiRepository.searchAlbums(it, limit = 8) } }
                .awaitAll()
                .flatten()
                .filter { it.id !in excludeAlbumIds && !it.artworkUrl.isNullOrBlank() }
                .distinctBy { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
        }
        val combined = (fromPool + fetched).distinctBy { it.id }
        if (combined.size > desiredCount) {
            sessionPool.offerAlbums(combined.drop(desiredCount))
        }
        combined.take(desiredCount)
    }

    /** Seamless horizontal extension for Artist Rails using the cached related-artist graph. */
    suspend fun extendArtistRail(
        countryCode: String,
        excludeArtistNamesLower: Set<String>,
        desiredCount: Int = 8
    ): List<RecommendedArtistItem> = withContext(Dispatchers.IO) {
        val fromPool = sessionPool.snapshotRelatedArtists()
            .filter { it.name.trim().lowercase() !in excludeArtistNamesLower }
            .take(desiredCount)
            .map { RecommendedArtistItem(it.id, it.name, it.artworkUrl, "Suggested for you") }
        if (fromPool.size >= 4) return@withContext fromPool

        val seed = sessionPool.snapshotRelatedArtists().shuffled().firstOrNull()?.name
            ?: OnboardingArtistCatalog.buildStarterArtists(
                countryCode = countryCode,
                targetCount = 2,
                excludeLowercase = excludeArtistNamesLower
            ).firstOrNull()
            ?: return@withContext fromPool
        val more = runCatching { apiRepository.fetchRelatedArtistsForOnboarding(seed) }
            .getOrDefault(emptyList())
        sessionPool.addRelatedArtists(more)
        (fromPool + more
            .filter { it.name.trim().lowercase() !in excludeArtistNamesLower }
            .map { RecommendedArtistItem(it.id, it.name, it.artworkUrl, "Similar to $seed") })
            .distinctBy { it.name.trim().lowercase() }
            .take(desiredCount)
    }

    /** Seamless horizontal extension for Curated Playlists rails. */
    suspend fun extendPlaylistRail(
        countryCode: String,
        excludePlaylistIds: Set<String>,
        desiredCount: Int = 8
    ): List<OnlinePlaylist> = withContext(Dispatchers.IO) {
        val fromPool = sessionPool.drainPlaylists(desiredCount, excludePlaylistIds)
        if (fromPool.size >= desiredCount) return@withContext fromPool

        val regionTag = regionalQueryPrefix(countryCode)
        val queries = listOf(
            "$regionTag chill vibes playlist".trim(),
            "$regionTag indie essentials".trim(),
            "$regionTag top hits mix".trim()
        )
        val fetched = apiRepository.searchPlaylists(queries.random(), limit = 12)
            .filter { it.id !in excludePlaylistIds && it.title.isNotBlank() }
            .distinctBy { it.id }
        val combined = (fromPool + fetched).distinctBy { it.id }
        if (combined.size > desiredCount) {
            sessionPool.offerPlaylists(combined.drop(desiredCount))
        }
        combined.take(desiredCount)
    }

    /**
     * Generates a distinct themed editorial chapter for endless vertical scrolling — reusing the
     * session's cached related-artist graph wherever possible to cut network latency in half.
     */
    suspend fun fetchDiscoveryChapter(
        pageIndex: Int,
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile,
        countryCode: String = Locale.getDefault().country.ifBlank { "US" },
        excludeTrackKeys: Set<String> = emptySet(),
        excludeAlbumIds: Set<String> = emptySet(),
        excludePlaylistIds: Set<String> = emptySet(),
        excludeArtistNames: Set<String> = emptySet()
    ): List<HomeDiscoveryShelf> = withContext(Dispatchers.IO) {
        val ownedKeys = tracks.map { trackKey(it.title, it.artist) }.toSet()
        val skippedTrackKeys = tasteProfile.skippedTrackKeys
        val skippedArtists = tasteProfile.skippedArtists.map { it.trim().lowercase() }.toSet()
        val knownArtists = buildKnownSeedPool(tracks, tasteProfile, countryCode)
        val knownArtistLower = knownArtists.map { it.trim().lowercase() }.toSet()
        val regionTag = regionalQueryPrefix(countryCode)
        val regionDisplay = regionalDisplayLabel(countryCode)

        val usedKeys = excludeTrackKeys.toMutableSet()
        fun takeFresh(candidates: List<OnlineTrack>, maxPerArtist: Int, limit: Int): List<OnlineTrack> {
            val perArtist = mutableMapOf<String, Int>()
            val out = mutableListOf<OnlineTrack>()
            val leftovers = mutableListOf<OnlineTrack>()
            for (t in candidates) {
                val k = trackKey(t.title, t.artists)
                if (k in ownedKeys || k in skippedTrackKeys || k in usedKeys) continue
                val a = primaryArtistNorm(t.artists)
                if (a in skippedArtists) continue
                val c = perArtist[a] ?: 0
                if (out.size >= limit || c >= maxPerArtist) {
                    leftovers += t
                    continue
                }
                perArtist[a] = c + 1
                usedKeys += k
                out += t
            }
            if (leftovers.isNotEmpty()) sessionPool.offerTracks(leftovers)
            return out
        }

        coroutineScope {
            val chapterShelves = mutableListOf<HomeDiscoveryShelf>()
            when (pageIndex % 5) {
                // Chapter 1: 1-Hop "Because you like [Rotating Artist]" (reuses session artist graph!)
                1 -> {
                    val anchor = knownArtists.getOrNull((pageIndex + 1) % knownArtists.size.coerceAtLeast(1))
                        ?: knownArtists.firstOrNull()
                        ?: "Arijit Singh"
                    val cachedRelated = sessionPool.nextArtistBatch(
                        count = 6,
                        excludeLower = knownArtistLower + excludeArtistNames + skippedArtists
                    )
                    val related = cachedRelated.ifEmpty {
                        runCatching { apiRepository.fetchRelatedArtistsForOnboarding(anchor) }
                            .getOrDefault(emptyList())
                            .also { sessionPool.addRelatedArtists(it) }
                            .filter { item ->
                                val norm = item.name.trim().lowercase()
                                norm !in knownArtistLower && norm !in excludeArtistNames && norm !in skippedArtists
                            }
                    }
                    val songBatches = related.take(3).map { artist ->
                        async { apiRepository.searchSongs(artist.name, limit = 8).getOrDefault(emptyList()) }
                    }.awaitAll().flatten().shuffled()
                    val picks = takeFresh(songBatches, maxPerArtist = 1, limit = 9)
                    if (picks.size >= 3) {
                        chapterShelves += HomeDiscoveryShelf.QuickPicks(
                            id = "chapter_${pageIndex}_because_$anchor",
                            title = "Because you like $anchor",
                            subtitle = "New songs from kindred artists",
                            tracks = picks,
                            canExtend = true
                        )
                    }
                    val artistItems = related.take(8).map {
                        RecommendedArtistItem(it.id, it.name, it.artworkUrl, "Similar to $anchor")
                    }
                    if (artistItems.isNotEmpty()) {
                        chapterShelves += HomeDiscoveryShelf.ArtistRail(
                            id = "chapter_${pageIndex}_voices_$anchor",
                            title = "Kindred artists",
                            artists = artistItems,
                            canExtend = true
                        )
                    }
                }

                // Chapter 2: Full Albums Deep Dive (reuses session artist graph — 1-hop!)
                2 -> {
                    val seedArtist = knownArtists.getOrNull((pageIndex + 2) % knownArtists.size.coerceAtLeast(1))
                        ?: knownArtists.firstOrNull()
                        ?: "The Weeknd"
                    val cachedRelated = sessionPool.nextArtistBatch(
                        count = 3,
                        excludeLower = excludeArtistNames + skippedArtists
                    )
                    val related = cachedRelated.ifEmpty {
                        runCatching { apiRepository.fetchRelatedArtistsForOnboarding(seedArtist) }
                            .getOrDefault(emptyList())
                            .also { sessionPool.addRelatedArtists(it) }
                            .filter { it.name.trim().lowercase() !in excludeArtistNames }
                    }
                    val albumSeeds = (related.take(3).map { it.name } + seedArtist).distinct()
                    val albums = albumSeeds.map { name ->
                        async { apiRepository.searchAlbums(name, limit = 6) }
                    }.awaitAll()
                        .flatten()
                        .filter { it.id !in excludeAlbumIds && !it.artworkUrl.isNullOrBlank() }
                        .distinctBy { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
                        .sortedByDescending { it.year ?: 0 }

                    val hero = albums.firstOrNull()
                    if (hero != null) {
                        val yr = hero.year?.let { " • $it" }.orEmpty()
                        chapterShelves += HomeDiscoveryShelf.HeroSpotlight(
                            id = "chapter_${pageIndex}_hero_album_${hero.id}",
                            eyebrow = "ALBUM WORTH PLAYING FRONT TO BACK",
                            title = hero.title,
                            subtitle = "${hero.artist}$yr",
                            artworkUrl = hero.artworkUrl,
                            album = hero
                        )
                    }
                    val rest = albums.drop(1).take(10)
                    if (rest.isNotEmpty()) {
                        chapterShelves += HomeDiscoveryShelf.AlbumRail(
                            id = "chapter_${pageIndex}_albums",
                            title = "Albums you haven't heard",
                            subtitle = "Curated from your taste neighborhood",
                            albums = rest,
                            canExtend = true
                        )
                    }
                }

                // Chapter 3: Curated Scene Switcher (Curated Playlists + 5-song Vibe Deck)
                3 -> {
                    val vibeOptions = listOf(
                        "Midnight Acoustics" to "$regionTag acoustic late night chill",
                        "Indie Hidden Gems" to "$regionTag indie alternative fresh",
                        "Unplugged & Raw" to "$regionTag unplugged live acoustic",
                        "Drive After Dark" to "$regionTag night drive synth chill",
                        "Soul & Lo-Fi Glow" to "$regionTag lo-fi r&b chill"
                    )
                    val (vibeTitle, vibeQuery) =
                        vibeOptions[(pageIndex / 5 + tasteProfile.currentTimeSlot.ordinal) % vibeOptions.size]
                    val playlistsDeferred = async { apiRepository.searchPlaylists(vibeQuery, limit = 10) }
                    val songsDeferred = async { apiRepository.searchSongs(vibeQuery, limit = 14).getOrDefault(emptyList()) }

                    val playlists = playlistsDeferred.await()
                        .filter { it.id !in excludePlaylistIds }
                        .distinctBy { it.id }
                        .take(8)
                    val vibeTracks = takeFresh(songsDeferred.await().shuffled(), maxPerArtist = 1, limit = 5)

                    if (playlists.isNotEmpty()) {
                        chapterShelves += HomeDiscoveryShelf.CuratedPlaylists(
                            id = "chapter_${pageIndex}_vibe_playlists",
                            title = vibeTitle,
                            subtitle = "Switch the mood",
                            playlists = playlists,
                            canExtend = true
                        )
                    }
                    if (vibeTracks.isNotEmpty()) {
                        chapterShelves += HomeDiscoveryShelf.TrackDeck(
                            id = "chapter_${pageIndex}_vibe_tracks",
                            title = "Handpicked for this vibe",
                            tracks = vibeTracks
                        )
                    }
                }

                // Chapter 4: Outside Your Bubble (Serendipity Wildcard — completely fresh regional/global voices!)
                4 -> {
                    val wildcardArtists = OnboardingArtistCatalog.buildStarterArtists(
                        countryCode = countryCode,
                        targetCount = 8,
                        excludeLowercase = knownArtistLower + excludeArtistNames + skippedArtists
                    ).shuffled().take(3)

                    val songBatches = wildcardArtists.map { name ->
                        async { apiRepository.searchSongs(name, limit = 8).getOrDefault(emptyList()) }
                    }.awaitAll().flatten().shuffled()
                    val freshWildcards = takeFresh(songBatches, maxPerArtist = 1, limit = 10)

                    val spotlight = freshWildcards.firstOrNull()
                    if (spotlight != null) {
                        chapterShelves += HomeDiscoveryShelf.HeroSpotlight(
                            id = "chapter_${pageIndex}_wildcard_${spotlight.id}",
                            eyebrow = "OUTSIDE YOUR BUBBLE",
                            title = spotlight.title,
                            subtitle = spotlight.artists,
                            artworkUrl = spotlight.coverUrl,
                            track = spotlight,
                            queueTracks = freshWildcards
                        )
                    }
                    val remaining = freshWildcards.drop(1)
                    if (remaining.size >= 3) {
                        chapterShelves += HomeDiscoveryShelf.QuickPicks(
                            id = "chapter_${pageIndex}_serendipity",
                            title = "Fresh voices to try",
                            subtitle = "Step outside your usual rotation",
                            tracks = remaining,
                            canExtend = true
                        )
                    }
                }

                // Chapter 0 (page 5, 10...): Trending & New Releases in Your Region
                else -> {
                    val chartQuery = if (regionTag.isNotBlank()) {
                        "$regionTag top hits new releases"
                    } else {
                        "new music friday top hits"
                    }
                    val tracksDeferred = async { apiRepository.searchSongs(chartQuery, limit = 15).getOrDefault(emptyList()) }
                    val albumsDeferred = async { apiRepository.searchAlbums(chartQuery, limit = 10) }

                    val trendingTracks = takeFresh(tracksDeferred.await().shuffled(), maxPerArtist = 1, limit = 5)
                    val newAlbums = albumsDeferred.await()
                        .filter { it.id !in excludeAlbumIds && !it.artworkUrl.isNullOrBlank() }
                        .distinctBy { it.id }
                        .sortedByDescending { it.year ?: 0 }
                        .take(8)

                    if (trendingTracks.isNotEmpty()) {
                        chapterShelves += HomeDiscoveryShelf.TrackDeck(
                            id = "chapter_${pageIndex}_region_trending",
                            title = "Buzzing in $regionDisplay",
                            subtitle = "What listeners are discovering right now",
                            tracks = trendingTracks
                        )
                    }
                    if (newAlbums.isNotEmpty()) {
                        chapterShelves += HomeDiscoveryShelf.AlbumRail(
                            id = "chapter_${pageIndex}_region_albums",
                            title = "New releases & EPs",
                            albums = newAlbums,
                            canExtend = true
                        )
                    }
                }
            }
            chapterShelves
        }
    }

    private fun buildKnownSeedPool(
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile,
        countryCode: String
    ): List<String> {
        val skipped = tasteProfile.skippedArtists.map { it.trim().lowercase() }.toSet()
        val combined = buildList {
            tasteProfile.topArtistNames.forEach { if (it.trim().lowercase() !in skipped) add(it.trim()) }
            topSeedArtists(tracks, limit = 15).forEach { if (it.trim().lowercase() !in skipped) add(it.trim()) }
        }.distinctBy { it.lowercase() }.take(15)

        if (combined.isNotEmpty()) {
            val top5 = combined.take(5).shuffled()
            val rest = combined.drop(5).shuffled()
            return buildList {
                top5.firstOrNull()?.let { add(it) }
                addAll(rest.take(3))
                addAll(top5.drop(1))
                addAll(rest.drop(3))
            }.distinctBy { it.lowercase() }
        }
        return OnboardingArtistCatalog.buildStarterArtists(
            countryCode = countryCode,
            targetCount = 8
        )
    }

    private fun buildDefaultTimeSlotQuery(
        tasteProfile: UserTasteProfile,
        regionTag: String
    ): String {
        val topGenre = tasteProfile.topGenres.firstOrNull().orEmpty()
        return listOf(regionTag, topGenre, timeSlotPlaylistQuery(tasteProfile.currentTimeSlot))
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
    }

    private fun timeSlotPlaylistQuery(slot: TimeOfDaySlot): String = when (slot) {
        TimeOfDaySlot.MORNING -> "morning acoustic coffee"
        TimeOfDaySlot.AFTERNOON -> "afternoon feel good indie"
        TimeOfDaySlot.EVENING -> "evening sunset chill"
        TimeOfDaySlot.LATE_NIGHT -> "late night slow vibes"
    }

    private fun regionalQueryPrefix(countryCode: String): String = when (countryCode.trim().uppercase(Locale.US)) {
        "IN", "PK", "BD", "NP", "LK" -> "hindi indie bollywood"
        "KR" -> "k-pop korean"
        "JP" -> "j-pop japanese"
        "BR" -> "brazilian pop mpb"
        "MX", "ES", "CO", "AR", "CL" -> "latin urbano"
        "GB", "IE" -> "uk indie pop"
        "FR" -> "french pop"
        "DE" -> "german pop"
        "NG", "ZA", "GH", "KE" -> "afrobeats"
        else -> ""
    }

    private fun regionalDisplayLabel(countryCode: String): String = when (countryCode.trim().uppercase(Locale.US)) {
        "IN" -> "India"
        "PK" -> "Pakistan"
        "KR" -> "Korea"
        "JP" -> "Japan"
        "BR" -> "Brazil"
        "MX" -> "Mexico"
        "ES" -> "Spain"
        "GB" -> "the UK"
        "FR" -> "France"
        "DE" -> "Germany"
        "NG" -> "Nigeria"
        "ZA" -> "South Africa"
        else -> "your region"
    }

    private fun primaryArtistNorm(artists: String): String =
        artists.split(",", "&", "feat.", "ft.", "x ").firstOrNull()?.trim()?.lowercase().orEmpty()

    private fun trackKey(title: String, artist: String): String =
        "${title.trim().lowercase()}|${artist.trim().lowercase()}"

    companion object {
        private const val DAY_MS = 86_400_000L
    }
}
