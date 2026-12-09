package com.example.data.discovery

import com.example.data.api.AfterLifeApiRepository
import com.example.data.api.OnlineTrack
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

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
        countryCode: String = java.util.Locale.getDefault().country.ifBlank { "US" }
    ): HomeDiscoveryBundle = withContext(Dispatchers.IO) {
        val cleanedUrl = backendBaseUrl.trim()
        if (cleanedUrl.isNotBlank() && backendClient != null) {
            val remote = backendClient.fetchHomeDiscovery(
                baseUrl = cleanedUrl,
                tasteProfile = tasteProfile,
                ownedTracks = tracks,
                countryCode = countryCode
            ).getOrNull()

            if (remote != null && !remote.isEmpty) {
                val suggested = if (remote.suggestedTracks.isNotEmpty()) {
                    remote.suggestedTracks
                } else {
                    recommendTracks(tracks, tasteProfile)
                }
                return@withContext remote.copy(suggestedTracks = suggested)
            }
        }

        // Seamless fallback when backend URL is not set or temporarily unreachable
        val fallbackTracks = if (tracks.isNotEmpty()) {
            recommendTracks(tracks, tasteProfile)
        } else {
            emptyList()
        }
        HomeDiscoveryBundle(
            suggestedTracks = fallbackTracks,
            trendingTracks = emptyList(),
            recommendedPlaylists = emptyList(),
            similarArtists = emptyList(),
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
        limit: Int = 18
    ): List<OnlineTrack> = withContext(Dispatchers.IO) {
        if (tracks.isEmpty()) return@withContext emptyList()
        val skippedArtistSet = tasteProfile?.skippedArtists
            ?.map { it.trim().lowercase() }
            ?.toSet()
            .orEmpty()
        val skippedTrackKeys = tasteProfile?.skippedTrackKeys.orEmpty()

        val seeds = buildList {
            tasteProfile?.currentSlotTopArtists?.forEach { artist ->
                if (artist.trim().lowercase() !in skippedArtistSet) add(artist)
            }
            tasteProfile?.topArtistNames?.forEach { artist ->
                if (artist.trim().lowercase() !in skippedArtistSet) add(artist)
            }
            topSeedArtists(tracks, limit = 4).forEach { artist ->
                if (artist.trim().lowercase() !in skippedArtistSet) add(artist)
            }
        }
            .distinctBy { it.trim().lowercase() }
            .take(4)

        if (seeds.isEmpty()) return@withContext emptyList()

        val ownedKeys = tracks.map { trackKey(it.title, it.artist) }.toSet()

        runCatching {
            coroutineScope {
                val batches = seeds.map { seed ->
                    async {
                        seed to apiRepository.searchSongs(seed, limit = 12).getOrDefault(emptyList())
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
                        if (tKey in ownedKeys || tKey in skippedTrackKeys) continue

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
