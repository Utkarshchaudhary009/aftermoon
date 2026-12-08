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
    private val apiRepository: AfterLifeApiRepository
) {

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
        limit: Int = 18
    ): List<OnlineTrack> = withContext(Dispatchers.IO) {
        if (tracks.isEmpty()) return@withContext emptyList()
        val seeds = topSeedArtists(tracks, limit = 3)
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
                        if (trackKey(item.title, item.artists) in ownedKeys) continue

                        val artistKey = item.artists.trim().lowercase()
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

    fun buildSuggestedPlaylists(tracks: List<TrackEntity>): List<SuggestedPlaylist> {
        if (tracks.isEmpty()) return emptyList()
        val suggestions = mutableListOf<SuggestedPlaylist>()

        // Recent: most recently listened songs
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

        // Fresh: newly downloaded songs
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

        val favorites = tracks.filter { it.isFavorite }
        if (favorites.size >= 2) {
            suggestions += SuggestedPlaylist(
                id = "favorites",
                title = "Your favorites",
                subtitle = "${favorites.size} songs you love",
                tracks = favorites
            )
        }

        val onRepeat = tracks
            .filter { it.playCount > 0 }
            .sortedByDescending { it.playCount }
            .take(25)
        if (onRepeat.size >= 3) {
            suggestions += SuggestedPlaylist(
                id = "on-repeat",
                title = "On repeat",
                subtitle = "Your most-played songs",
                tracks = onRepeat
            )
        }

        val seed = topSeedArtists(tracks, limit = 1).firstOrNull()
        if (seed != null) {
            val artistTracks = tracks.filter { it.artist.trim().equals(seed, ignoreCase = true) }
            if (artistTracks.size >= 2) {
                suggestions += SuggestedPlaylist(
                    id = "artist:${seed.lowercase()}",
                    title = "Because you like $seed",
                    subtitle = "${artistTracks.size} songs",
                    tracks = artistTracks
                )
            }
        }

        val genreGroup = tracks
            .filter { it.genre.isNotBlank() }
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

        return suggestions.distinctBy { it.id }.take(7)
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
