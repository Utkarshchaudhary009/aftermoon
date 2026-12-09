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
import kotlinx.coroutines.withContext
import java.util.Locale

data class SuggestedPlaylist(
    val id: String,
    val title: String,
    val subtitle: String,
    val tracks: List<TrackEntity>
)

/**
 * Lightweight recommendation engine seeded from the local library (top artists by play count,
 * favorites, and recency), expanded exclusively via the Afterlife OpenAPI `/api/v1/search`.
 */
class RecommendationRepository(
    private val apiRepository: AfterLifeApiRepository,
    private val backendClient: RecommendationsBackendClient? = null
) {

    /**
     * Fetches the unified 4-section Home discovery bundle from the `ytmusic-api` backend when
     * [backendBaseUrl] is configured, and falls back gracefully to the on-device Afterlife
     * catalog recommender whenever unconfigured or offline.
     */
    suspend fun fetchHomeDiscoveryBundle(
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile,
        backendBaseUrl: String,
        countryCode: String = java.util.Locale.getDefault().country.ifBlank { "US" },
        excludeVideoIds: Set<String> = emptySet(),
        excludePlaylistIds: Set<String> = emptySet(),
        excludeArtistNames: Set<String> = emptySet(),
        excludeTrackKeys: Set<String> = emptySet()
    ): HomeDiscoveryBundle = withContext(Dispatchers.IO) {
        val cleanedUrl = backendBaseUrl.trim()
        if (cleanedUrl.isNotBlank() && backendClient != null) {
            val remote = backendClient.fetchHomeDiscovery(
                baseUrl = cleanedUrl,
                tasteProfile = tasteProfile,
                ownedTracks = tracks,
                countryCode = countryCode,
                excludeVideoIds = excludeVideoIds,
                excludePlaylistIds = excludePlaylistIds,
                excludeArtistNames = excludeArtistNames
            ).getOrNull()

            if (remote != null && !remote.isEmpty) {
                val suggested = if (remote.suggestedTracks.isNotEmpty()) {
                    remote.suggestedTracks
                } else {
                    recommendTracks(tracks, tasteProfile, excludeTrackKeys = excludeTrackKeys)
                }
                return@withContext remote.copy(suggestedTracks = suggested)
            }
        }

        // Seamless fallback when backend URL is not set or temporarily unreachable
        val hasTasteSeeds = tracks.isNotEmpty() || tasteProfile.topArtists.isNotEmpty()
        val fallbackTracks = if (hasTasteSeeds) {
            recommendTracks(tracks, tasteProfile, excludeTrackKeys = excludeTrackKeys)
        } else {
            emptyList()
        }
        val fallbackSimilarArtists = if (tasteProfile.topArtists.isNotEmpty()) {
            val seedArtist = tasteProfile.topArtists.take(5).shuffled().firstOrNull()?.name
            if (!seedArtist.isNullOrBlank()) {
                val ownedLower = tasteProfile.topArtists.map { it.name.trim().lowercase() }.toSet()
                val excludeLower = excludeArtistNames.map { it.trim().lowercase() }.toSet()
                runCatching {
                    apiRepository.fetchRelatedArtistsForOnboarding(seedArtist)
                }.getOrDefault(emptyList())
                    .filter { cand ->
                        val norm = cand.name.trim().lowercase()
                        norm !in ownedLower && norm !in excludeLower
                    }
                    .take(10)
                    .map { item ->
                        RecommendedArtistItem(
                            artistId = item.id,
                            name = item.name,
                            imageUrl = item.artworkUrl,
                            reason = "Similar to $seedArtist"
                        )
                    }
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }
        HomeDiscoveryBundle(
            suggestedTracks = fallbackTracks,
            trendingTracks = emptyList(),
            recommendedPlaylists = emptyList(),
            similarArtists = fallbackSimilarArtists,
            fromBackend = false
        )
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

    suspend fun recommendTracks(
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile? = null,
        limit: Int = 18,
        excludeTrackKeys: Set<String> = emptySet()
    ): List<OnlineTrack> = withContext(Dispatchers.IO) {
        if (tracks.isEmpty() && tasteProfile?.topArtists.isNullOrEmpty()) return@withContext emptyList()
        val skippedArtistSet = tasteProfile?.skippedArtists
            ?.map { it.trim().lowercase() }
            ?.toSet()
            .orEmpty()
        val skippedTrackKeys = tasteProfile?.skippedTrackKeys.orEmpty()

        val rankedPool = buildList {
            tasteProfile?.topArtistNames?.forEach { artist ->
                if (artist.trim().lowercase() !in skippedArtistSet) add(artist)
            }
            topSeedArtists(tracks, limit = 15).forEach { artist ->
                if (artist.trim().lowercase() !in skippedArtistSet) add(artist)
            }
        }
            .distinctBy { it.trim().lowercase() }
            .take(15)

        val seeds = buildList {
            // 1. One shuffled anchor from Top 5
            val top5 = rankedPool.take(5).shuffled()
            val anchor = top5.firstOrNull()
            if (anchor != null) add(anchor)

            // 2. Two shuffled explorers from ranks 6–15 (falling back to remaining Top 5)
            val explorers = (rankedPool.drop(5).shuffled() + top5.drop(1))
                .filter { cand -> none { it.equals(cand, ignoreCase = true) } }
                .take(2)
            addAll(explorers)

            // 3. Optional time-of-day vibe artist if not already selected
            val slotSeed = tasteProfile?.currentSlotTopArtists
                ?.firstOrNull { cand ->
                    cand.trim().lowercase() !in skippedArtistSet &&
                        none { it.equals(cand, ignoreCase = true) }
                }
            if (slotSeed != null) add(slotSeed)
        }
            .distinctBy { it.trim().lowercase() }
            .take(4)

        if (seeds.isEmpty()) return@withContext emptyList()

        val ownedKeys = tracks.map { trackKey(it.title, it.artist) }.toSet()

        runCatching {
            coroutineScope {
                val batches = seeds.map { seed ->
                    async {
                        seed to apiRepository.searchSongs(seed, limit = 15).getOrDefault(emptyList())
                    }
                }.awaitAll()

                val picks = mutableListOf<OnlineTrack>()
                val seenIds = mutableSetOf<String>()
                val perArtistCount = mutableMapOf<String, Int>()

                for ((seed, items) in batches) {
                    val ranked = items.sortedByDescending { seedMatchScore(seed, it.artists) }
                    var takenFromSeed = 0
                    for (item in ranked) {
                        if (takenFromSeed >= 5) break
                        val idKey = "id:${item.id}"
                        if (idKey in seenIds) continue
                        val tKey = trackKey(item.title, item.artists)
                        if (tKey in ownedKeys || tKey in skippedTrackKeys || tKey in excludeTrackKeys) continue

                        val artistKey = item.artists.trim().lowercase()
                        if (artistKey in skippedArtistSet) continue
                        val artistCount = perArtistCount[artistKey] ?: 0
                        if (artistCount >= 2) continue

                        seenIds += idKey
                        perArtistCount[artistKey] = artistCount + 1
                        picks += item
                        takenFromSeed++
                    }
                }
                picks.take(limit)
            }
        }.getOrElse { emptyList() }
    }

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

        // 1. Time-of-Day Mix (Morning / Afternoon / Evening / Late Night)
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

        // 3. Heavy Rotation: weighted by plays, listen time, and low skips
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

        // 4. Rediscover: loved tracks not played in the last 7 days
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

        // 5. Fresh: newly downloaded songs
        val fresh = tracks
            .filter { it.sourceType == TrackSourceType.YT_DOWNLOAD }
            .sortedByDescending { it.addedAt }
            .take(25)
        if (fresh.isNotEmpty()) {
            suggestions += SuggestedPlaylist(
                id = "fresh",
                title = "Fresh",
                subtitle = "Newly downloaded",
                tracks = fresh
            )
        }

        // 6. Your favorites
        val favorites = tracks.filter { it.isFavorite }
        if (favorites.size >= 2) {
            suggestions += SuggestedPlaylist(
                id = "favorites",
                title = "Your favorites",
                subtitle = "${favorites.size} songs you love",
                tracks = favorites
            )
        }

        // 7. Because you like top artist
        val seed = tasteProfile?.topArtistNames?.firstOrNull()
            ?: topSeedArtists(tracks, limit = 1).firstOrNull()
        if (seed != null) {
            val artistTracks = tracks.filter {
                it.artist.trim().equals(seed, ignoreCase = true) && !isSuppressed(it)
            }
            if (artistTracks.size >= 2) {
                suggestions += SuggestedPlaylist(
                    id = "artist:${seed.lowercase()}",
                    title = "Because you like $seed",
                    subtitle = "${artistTracks.size} songs",
                    tracks = artistTracks
                )
            }
        }

        // 8. Top Genre Mix (prioritizing taste profile's top genre)
        val preferredGenre = tasteProfile?.topGenres?.firstOrNull()
        val preferredGenreTracks = preferredGenre?.let { genre ->
            tracks.filter { it.genre.trim().equals(genre, ignoreCase = true) && !isSuppressed(it) }
        }
        if (preferredGenre != null && preferredGenreTracks != null && preferredGenreTracks.size >= 3) {
            suggestions += SuggestedPlaylist(
                id = "genre:${preferredGenre.lowercase()}",
                title = "$preferredGenre mix",
                subtitle = "${preferredGenreTracks.size} songs",
                tracks = preferredGenreTracks
            )
        } else {
            val genreGroup = tracks
                .filter { it.genre.isNotBlank() && !isSuppressed(it) }
                .groupBy { it.genre.trim() }
                .maxByOrNull { it.value.size }
            if (genreGroup != null && genreGroup.value.size >= 3) {
                suggestions += SuggestedPlaylist(
                    id = "genre:${genreGroup.key.lowercase()}",
                    title = "${genreGroup.key} mix",
                    subtitle = "${genreGroup.value.size} songs",
                    tracks = genreGroup.value
                )
            }
        }

        return suggestions.distinctBy { it.id }.take(8)
    }

    /**
     * Builds an Apple Music / Spotify style multi-format Home discovery feed with true 2-hop
     * new-artist & new-song exploration, real albums, curated playlists, and mood filtering.
     */
    suspend fun fetchRichHomeFeed(
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile,
        backendBaseUrl: String,
        moodFilter: HomeMoodFilter = HomeMoodFilter.ALL,
        countryCode: String = Locale.getDefault().country.ifBlank { "US" }
    ): RichHomeFeedResult = withContext(Dispatchers.IO) {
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
        val moodQuery = buildMoodQuery(moodFilter, tasteProfile, regionTag)

        coroutineScope {
            val backendDeferred = async {
                val cleanedUrl = backendBaseUrl.trim()
                if (cleanedUrl.isNotBlank() && backendClient != null) {
                    backendClient.fetchHomeDiscovery(
                        baseUrl = cleanedUrl,
                        tasteProfile = tasteProfile,
                        ownedTracks = tracks,
                        countryCode = countryCode
                    ).getOrNull()
                } else {
                    null
                }
            }

            // Hop 1: Discover brand-new related artists from two different taste anchors
            val relatedPrimaryDeferred = async {
                runCatching { apiRepository.fetchRelatedArtistsForOnboarding(primaryAnchor) }
                    .getOrDefault(emptyList())
            }
            val relatedSecondaryDeferred = async {
                if (!secondaryAnchor.equals(primaryAnchor, ignoreCase = true)) {
                    runCatching { apiRepository.fetchRelatedArtistsForOnboarding(secondaryAnchor) }
                        .getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            }

            // Curated playlists & mood/time-of-day tracks in parallel
            val playlistQuery = if (moodFilter != HomeMoodFilter.ALL) {
                "$regionTag ${moodFilter.queryHint}".trim()
            } else {
                "$regionTag ${timeSlotPlaylistQuery(tasteProfile.currentTimeSlot)}".trim()
            }
            val curatedPlaylistsDeferred = async {
                apiRepository.searchPlaylists(playlistQuery, limit = 10)
            }
            val moodTracksDeferred = async {
                if (moodQuery.isNotBlank()) {
                    apiRepository.searchSongs(moodQuery, limit = 16).getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            }

            val relatedPrimary = relatedPrimaryDeferred.await()
            val relatedSecondary = relatedSecondaryDeferred.await()

            val brandNewArtists: List<SimilarArtistItem> = (relatedPrimary + relatedSecondary)
                .filter { item ->
                    val norm = item.name.trim().lowercase()
                    norm.isNotBlank() && norm !in knownArtistLower && norm !in skippedArtists
                }
                .distinctBy { it.name.trim().lowercase() }

            // Hop 2: Pull songs AND albums from those brand-new artists (true discovery!)
            val hop2Artists = brandNewArtists.shuffled().take(4).map { it.name }.ifEmpty {
                OnboardingArtistCatalog.buildStarterArtists(
                    countryCode = countryCode,
                    targetCount = 4,
                    excludeLowercase = knownArtistLower
                )
            }

            val hop2SongsDeferred = hop2Artists.take(3).map { newArtist ->
                async { apiRepository.searchSongs(newArtist, limit = 8).getOrDefault(emptyList()) }
            }
            val anchorSongsDeferred = async {
                apiRepository.searchSongs(secondaryAnchor, limit = 8).getOrDefault(emptyList())
            }
            val albumsDeferred = (hop2Artists.take(2) + primaryAnchor).distinct().map { artistName ->
                async { apiRepository.searchAlbums(artistName, limit = 6) }
            }

            val hop2Songs = hop2SongsDeferred.awaitAll().flatten()
            val anchorSongs = anchorSongsDeferred.await()
            val moodTracks = moodTracksDeferred.await()
            val curatedPlaylists = curatedPlaylistsDeferred.await()
            val rawAlbums = albumsDeferred.awaitAll().flatten()
            val remoteBundle = backendDeferred.await()

            val usedTrackKeys = mutableSetOf<String>()
            fun filterFreshTracks(
                candidates: List<OnlineTrack>,
                maxPerArtist: Int,
                limit: Int,
                excludeKnownArtists: Boolean = false
            ): List<OnlineTrack> {
                val perArtist = mutableMapOf<String, Int>()
                val out = mutableListOf<OnlineTrack>()
                for (item in candidates) {
                    if (out.size >= limit) break
                    val tKey = trackKey(item.title, item.artists)
                    if (tKey in ownedKeys || tKey in skippedTrackKeys || tKey in usedTrackKeys) continue
                    val artistNorm = primaryArtistNorm(item.artists)
                    if (artistNorm in skippedArtists) continue
                    if (excludeKnownArtists && artistNorm in knownArtistLower) continue
                    val count = perArtist[artistNorm] ?: 0
                    if (count >= maxPerArtist) continue
                    perArtist[artistNorm] = count + 1
                    usedTrackKeys += tKey
                    out += item
                }
                return out
            }

            val shelves = mutableListOf<HomeDiscoveryShelf>()

            // 1. Quick Picks (YT Music / Spotify style 3-row swipeable columns): 70% NEW artists + 30% fresh cuts
            val quickPickCandidates = buildList {
                if (moodFilter != HomeMoodFilter.ALL) {
                    addAll(moodTracks)
                }
                addAll(hop2Songs.shuffled())
                remoteBundle?.suggestedTracks?.let { addAll(it) }
                addAll(anchorSongs.shuffled().take(4))
                if (moodFilter == HomeMoodFilter.ALL) {
                    addAll(moodTracks)
                }
            }
            val quickPicks = filterFreshTracks(quickPickCandidates, maxPerArtist = 1, limit = 12)
            if (quickPicks.size >= 3) {
                shelves += HomeDiscoveryShelf.QuickPicks(
                    id = "quick_picks_${moodFilter.name}",
                    title = if (moodFilter == HomeMoodFilter.ALL) "Quick picks" else "${moodFilter.label} picks",
                    subtitle = if (moodFilter == HomeMoodFilter.ALL) {
                        "Fresh mixes & new voices"
                    } else {
                        "Tailored for ${moodFilter.label.lowercase()}"
                    },
                    tracks = quickPicks
                )
            }

            // 2. Editorial Hero Spotlight (Apple Music style feature card for a NEW artist album or song)
            val freshAlbums = rawAlbums
                .filter { it.title.isNotBlank() && !it.artworkUrl.isNullOrBlank() }
                .distinctBy { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
                .sortedByDescending { it.year ?: 0 }

            val spotlightAlbum = freshAlbums.firstOrNull {
                primaryArtistNorm(it.artist) !in knownArtistLower
            } ?: freshAlbums.firstOrNull()

            val spotlightTrack = if (spotlightAlbum == null) {
                filterFreshTracks(hop2Songs, maxPerArtist = 1, limit = 1, excludeKnownArtists = true).firstOrNull()
            } else {
                null
            }

            if (spotlightAlbum != null) {
                val yearSuffix = spotlightAlbum.year?.let { " • $it" }.orEmpty()
                shelves += HomeDiscoveryShelf.HeroSpotlight(
                    id = "hero_album_${spotlightAlbum.id}",
                    eyebrow = if (moodFilter == HomeMoodFilter.ALL) {
                        "BECAUSE YOU LIKE ${primaryAnchor.uppercase(Locale.US)}"
                    } else {
                        "${moodFilter.label.uppercase(Locale.US)} SPOTLIGHT"
                    },
                    title = spotlightAlbum.title,
                    subtitle = "${spotlightAlbum.artist}$yearSuffix",
                    artworkUrl = spotlightAlbum.artworkUrl,
                    album = spotlightAlbum
                )
            } else if (spotlightTrack != null) {
                shelves += HomeDiscoveryShelf.HeroSpotlight(
                    id = "hero_track_${spotlightTrack.id}",
                    eyebrow = "FRESH DISCOVERY",
                    title = spotlightTrack.title,
                    subtitle = spotlightTrack.artists,
                    artworkUrl = spotlightTrack.coverUrl,
                    track = spotlightTrack,
                    queueTracks = listOf(spotlightTrack) + quickPicks
                )
            }

            // 3. Albums to Explore (Apple Music square cover rail)
            val railAlbums = freshAlbums.filter { it.id != spotlightAlbum?.id }.take(10)
            if (railAlbums.isNotEmpty()) {
                shelves += HomeDiscoveryShelf.AlbumRail(
                    id = "albums_to_explore_${moodFilter.name}",
                    title = if (moodFilter == HomeMoodFilter.ALL) "Albums to explore" else "${moodFilter.label} albums",
                    subtitle = "Full projects beyond your library",
                    albums = railAlbums
                )
            }

            // 4. New Voices to Explore (strictly artists NOT in user's library/picks)
            val newVoiceItems = brandNewArtists.take(10).map { item ->
                RecommendedArtistItem(
                    artistId = item.id,
                    name = item.name,
                    imageUrl = item.artworkUrl,
                    reason = "Because you like $primaryAnchor"
                )
            }
            if (newVoiceItems.isNotEmpty()) {
                shelves += HomeDiscoveryShelf.ArtistRail(
                    id = "new_voices_${primaryAnchor.lowercase()}",
                    title = "More like $primaryAnchor",
                    subtitle = "New artists to discover",
                    artists = newVoiceItems
                )
            }

            // 5. Curated Playlists Rail (real catalog playlists matching time-of-day / mood / region)
            val cleanPlaylists = curatedPlaylists
                .filter { it.title.isNotBlank() }
                .distinctBy { it.id }
                .take(10)
            if (cleanPlaylists.isNotEmpty()) {
                val plTitle = if (moodFilter == HomeMoodFilter.ALL) {
                    "${tasteProfile.currentTimeSlot.label} playlists"
                } else {
                    "${moodFilter.label} playlists"
                }
                shelves += HomeDiscoveryShelf.CuratedPlaylists(
                    id = "curated_playlists_${moodFilter.name}",
                    title = plTitle,
                    subtitle = "Curated sets to press play on",
                    playlists = cleanPlaylists
                )
            }

            // 6. Breakout Discovery Deck (strictly tracks by NEW artists outside the user's bubble)
            val breakoutCandidates = buildList {
                addAll(hop2Songs)
                remoteBundle?.trendingTracks?.let { addAll(it) }
                addAll(moodTracks)
            }.shuffled()
            val breakoutTracks = filterFreshTracks(
                breakoutCandidates,
                maxPerArtist = 1,
                limit = 5,
                excludeKnownArtists = true
            )
            if (breakoutTracks.isNotEmpty()) {
                shelves += HomeDiscoveryShelf.TrackDeck(
                    id = "breakout_tracks_${moodFilter.name}",
                    title = "Fresh outside your bubble",
                    subtitle = "Songs from artists you haven't played yet",
                    tracks = breakoutTracks
                )
            }

            val legacyBundle = remoteBundle ?: HomeDiscoveryBundle(
                suggestedTracks = quickPicks,
                trendingTracks = breakoutTracks,
                recommendedPlaylists = emptyList(),
                similarArtists = newVoiceItems,
                fromBackend = false
            )
            RichHomeFeedResult(
                shelves = shelves,
                legacyBundle = legacyBundle
            )
        }
    }

    /**
     * Generates a distinct themed editorial chapter for endless scrolling — rotating through
     * anchor-based 2-hop discovery, full albums, mood/scene vibes, outside-your-bubble
     * serendipity, and regional breakouts so scrolling never repeats "Keep listening".
     */
    suspend fun fetchDiscoveryChapter(
        pageIndex: Int,
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile,
        moodFilter: HomeMoodFilter = HomeMoodFilter.ALL,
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
            for (t in candidates) {
                if (out.size >= limit) break
                val k = trackKey(t.title, t.artists)
                if (k in ownedKeys || k in skippedTrackKeys || k in usedKeys) continue
                val a = primaryArtistNorm(t.artists)
                if (a in skippedArtists) continue
                val c = perArtist[a] ?: 0
                if (c >= maxPerArtist) continue
                perArtist[a] = c + 1
                usedKeys += k
                out += t
            }
            return out
        }

        coroutineScope {
            val chapterShelves = mutableListOf<HomeDiscoveryShelf>()
            when (pageIndex % 5) {
                // Chapter 1: 2-Hop "Because you like [Rotating Artist]" (Quick Picks + New Voices)
                1 -> {
                    val anchor = knownArtists.getOrNull((pageIndex + 1) % knownArtists.size.coerceAtLeast(1))
                        ?: knownArtists.firstOrNull()
                        ?: "Arijit Singh"
                    val related = runCatching { apiRepository.fetchRelatedArtistsForOnboarding(anchor) }
                        .getOrDefault(emptyList())
                        .filter { item ->
                            val norm = item.name.trim().lowercase()
                            norm !in knownArtistLower && norm !in excludeArtistNames && norm !in skippedArtists
                        }
                    val songBatches = related.take(3).map { artist ->
                        async { apiRepository.searchSongs(artist.name, limit = 6).getOrDefault(emptyList()) }
                    }.awaitAll().flatten().shuffled()
                    val picks = takeFresh(songBatches, maxPerArtist = 1, limit = 9)
                    if (picks.size >= 3) {
                        chapterShelves += HomeDiscoveryShelf.QuickPicks(
                            id = "chapter_${pageIndex}_because_$anchor",
                            title = "Because you like $anchor",
                            subtitle = "New songs from kindred artists",
                            tracks = picks
                        )
                    }
                    val artistItems = related.take(8).map {
                        RecommendedArtistItem(it.id, it.name, it.artworkUrl, "Similar to $anchor")
                    }
                    if (artistItems.isNotEmpty()) {
                        chapterShelves += HomeDiscoveryShelf.ArtistRail(
                            id = "chapter_${pageIndex}_voices_$anchor",
                            title = "Kindred artists",
                            artists = artistItems
                        )
                    }
                }

                // Chapter 2: Full Albums Deep Dive (Hero Album Spotlight + Album Rail)
                2 -> {
                    val seedArtist = knownArtists.getOrNull((pageIndex + 2) % knownArtists.size.coerceAtLeast(1))
                        ?: knownArtists.firstOrNull()
                        ?: "The Weeknd"
                    val related = runCatching { apiRepository.fetchRelatedArtistsForOnboarding(seedArtist) }
                        .getOrDefault(emptyList())
                        .filter { it.name.trim().lowercase() !in excludeArtistNames }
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
                            albums = rest
                        )
                    }
                }

                // Chapter 3: Mood & Scene Switcher (Curated Playlists + 5-song Vibe Deck)
                3 -> {
                    val vibeOptions = listOf(
                        "Midnight Acoustics" to "$regionTag acoustic late night chill",
                        "Indie Hidden Gems" to "$regionTag indie alternative fresh",
                        "Unplugged & Raw" to "$regionTag unplugged live acoustic",
                        "Drive After Dark" to "$regionTag night drive synth chill",
                        "Soul & Lo-Fi Glow" to "$regionTag lo-fi r&b chill"
                    )
                    val (vibeTitle, vibeQuery) = if (moodFilter != HomeMoodFilter.ALL) {
                        "More ${moodFilter.label} sessions" to "$regionTag ${moodFilter.queryHint} essentials"
                    } else {
                        vibeOptions[(pageIndex / 5 + tasteProfile.currentTimeSlot.ordinal) % vibeOptions.size]
                    }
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
                            playlists = playlists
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
                        async { apiRepository.searchSongs(name, limit = 6).getOrDefault(emptyList()) }
                    }.awaitAll().flatten().shuffled()
                    val freshWildcards = takeFresh(songBatches, maxPerArtist = 1, limit = 9)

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
                            tracks = remaining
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
                            albums = newAlbums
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

    private fun buildMoodQuery(
        moodFilter: HomeMoodFilter,
        tasteProfile: UserTasteProfile,
        regionTag: String
    ): String {
        val topGenre = tasteProfile.topGenres.firstOrNull().orEmpty()
        return when (moodFilter) {
            HomeMoodFilter.ALL -> listOf(regionTag, topGenre, timeSlotPlaylistQuery(tasteProfile.currentTimeSlot))
                .filter { it.isNotBlank() }
                .joinToString(" ")
            else -> listOf(regionTag, moodFilter.queryHint, topGenre)
                .filter { it.isNotBlank() }
                .joinToString(" ")
        }.trim()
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

    private fun seedMatchScore(seed: String, artist: String): Int {
        val normalizedSeed = seed.trim().lowercase()
        val normalizedArtist = artist.trim().lowercase()
        if (normalizedSeed.isBlank() || normalizedArtist.isBlank()) return 0
        return when {
            normalizedArtist == normalizedSeed -> 3
            normalizedArtist.contains(normalizedSeed) || normalizedSeed.contains(normalizedArtist) -> 2
            normalizedArtist.split(",", "&", "feat.", "ft.").any {
                it.trim() == normalizedSeed
            } -> 2
            else -> 0
        }
    }

    private fun trackKey(title: String, artist: String): String =
        "${title.trim().lowercase()}|${artist.trim().lowercase()}"

    companion object {
        private const val DAY_MS = 86_400_000L
    }
}
