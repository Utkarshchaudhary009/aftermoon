package com.example.data.discovery

import com.example.data.api.AfterLifeApiRepository
import com.example.data.api.OnlineTrack
import com.example.data.api.SimilarArtistItem
import com.example.data.local.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Generates the 8 personalized Online Discovery Mixes (Daily Discovery, Taste Mix 1–3,
 * New Releases, Chill & Late Night, Energy & Workout, Focus & Flow, Regional Spotlight,
 * Throwback Classics) shown right alongside Always-Available Personal Mixes whenever online.
 *
 * Reuses already-discovered session tracks & related artists first so extra network traffic
 * stays minimal and fast.
 */
class OnlineMixBuilder(
    private val apiRepository: AfterLifeApiRepository
) {
    suspend fun buildOnlineMixes(
        tracks: List<TrackEntity>,
        tasteProfile: UserTasteProfile,
        knownAnchors: List<String>,
        discoveredRelatedArtists: List<SimilarArtistItem>,
        preloadedDiscoveryTracks: List<OnlineTrack>,
        regionTag: String,
        regionDisplay: String
    ): List<OnlineMixItem> = withContext(Dispatchers.IO) {
        val ownedKeys = tracks.map { trackKey(it.title, it.artist) }.toSet()
        val skippedKeys = tasteProfile.skippedTrackKeys
        val skippedArtists = tasteProfile.skippedArtists.map { it.trim().lowercase() }.toSet()

        fun dedupeTracks(
            candidates: List<OnlineTrack>,
            excludeOwned: Boolean = false,
            maxPerArtist: Int = 2,
            limit: Int = 18
        ): List<OnlineTrack> {
            val seen = HashSet<String>()
            val artistCounts = HashMap<String, Int>()
            val out = ArrayList<OnlineTrack>(limit)
            for (t in candidates) {
                if (out.size >= limit) break
                val key = trackKey(t.title, t.artistOrFallback())
                if (!seen.add(key)) continue
                if (key in skippedKeys) continue
                if (excludeOwned && key in ownedKeys) continue
                val artistNorm = primaryArtistNorm(t.artists)
                if (artistNorm in skippedArtists) continue
                val count = artistCounts[artistNorm] ?: 0
                if (count >= maxPerArtist) continue
                artistCounts[artistNorm] = count + 1
                out += t
            }
            return out
        }

        fun buildMix(id: String, title: String, subtitle: String, mixTracks: List<OnlineTrack>): OnlineMixItem? {
            if (mixTracks.size < 4) return null
            val covers = mixTracks.mapNotNull { it.coverUrl?.takeIf(String::isNotBlank) }.distinct().take(4)
            return OnlineMixItem(
                id = id,
                title = title,
                subtitle = subtitle,
                coverUrls = covers,
                tracks = mixTracks
            )
        }

        val anchors = knownAnchors.take(3)
        val relatedNames = discoveredRelatedArtists.map { it.name }.distinct()

        coroutineScope {
            // Parallel fan-out for the taste clusters + vibe/regional/throwback mixes
            val tasteClusterDeferreds = anchors.mapIndexed { idx, anchor ->
                async {
                    val buddy = relatedNames.getOrNull(idx * 2)
                    val aTracks = apiRepository.searchSongs(anchor, limit = 10).getOrDefault(emptyList())
                    val bTracks = if (!buddy.isNullOrBlank()) {
                        apiRepository.searchSongs(buddy, limit = 8).getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                    Triple(idx + 1, listOfNotNull(anchor, buddy), (aTracks + bTracks).shuffled())
                }
            }

            val chillQuery = "$regionTag chill acoustic late night".trim()
            val energyQuery = "$regionTag upbeat workout dance energy".trim()
            val focusQuery = "instrumental lo-fi focus study chill".trim()
            val regionalQuery = if (regionTag.isNotBlank()) "$regionTag top hits viral" else "global top hits trending"
            val newReleaseQuery = if (anchors.isNotEmpty()) "${anchors.first()} new release latest" else "$regionTag new music release".trim()
            val throwbackQuery = if (regionTag.isNotBlank()) "$regionTag 2000s 2010s classics hits" else "classic hits 2000s throwback"

            val chillDeferred = async { apiRepository.searchSongs(chillQuery, limit = 14).getOrDefault(emptyList()) }
            val energyDeferred = async { apiRepository.searchSongs(energyQuery, limit = 14).getOrDefault(emptyList()) }
            val focusDeferred = async { apiRepository.searchSongs(focusQuery, limit = 14).getOrDefault(emptyList()) }
            val regionalDeferred = async { apiRepository.searchSongs(regionalQuery, limit = 16).getOrDefault(emptyList()) }
            val newReleaseDeferred = async { apiRepository.searchSongs(newReleaseQuery, limit = 14).getOrDefault(emptyList()) }
            val throwbackDeferred = async { apiRepository.searchSongs(throwbackQuery, limit = 14).getOrDefault(emptyList()) }

            val tasteClusters = tasteClusterDeferreds.awaitAll()
            val chillTracks = dedupeTracks(chillDeferred.await().shuffled(), maxPerArtist = 2, limit = 16)
            val energyTracks = dedupeTracks(energyDeferred.await().shuffled(), maxPerArtist = 2, limit = 16)
            val focusTracks = dedupeTracks(focusDeferred.await().shuffled(), maxPerArtist = 2, limit = 16)
            val regionalTracks = dedupeTracks(regionalDeferred.await().shuffled(), maxPerArtist = 1, limit = 16)
            val newReleaseTracks = dedupeTracks(newReleaseDeferred.await(), maxPerArtist = 2, limit = 16)
            val throwbackTracks = dedupeTracks(throwbackDeferred.await().shuffled(), maxPerArtist = 2, limit = 16)

            val mixes = mutableListOf<OnlineMixItem>()

            // 1. Daily Discovery Mix (fresh songs you don't own yet)
            val dailyDiscoveryPool = (preloadedDiscoveryTracks + regionalTracks + newReleaseTracks).shuffled()
            val dailyDiscovery = dedupeTracks(dailyDiscoveryPool, excludeOwned = true, maxPerArtist = 1, limit = 18)
            buildMix(
                id = "online_daily_discovery",
                title = "Daily Discovery",
                subtitle = "Fresh picks outside your library",
                mixTracks = dailyDiscovery
            )?.let { mixes += it }

            // 2. Artist-anchored Radio mixes (e.g., "Arijit Singh Radio")
            tasteClusters.forEach { (num, clusterArtists, rawTracks) ->
                val cleaned = dedupeTracks(rawTracks, maxPerArtist = 3, limit = 18)
                val anchor = clusterArtists.firstOrNull()?.trim().orEmpty()
                val buddy = clusterArtists.getOrNull(1)?.trim().orEmpty()
                val title = if (anchor.isNotBlank()) "$anchor Radio" else "Discovery Radio"
                val subtitle = when {
                    buddy.isNotBlank() -> "With $buddy & kindred artists"
                    anchor.isNotBlank() -> "Similar sounds & kindred artists"
                    else -> "Curated around your listening taste"
                }
                buildMix(
                    id = "online_taste_mix_$num",
                    title = title,
                    subtitle = subtitle,
                    mixTracks = cleaned
                )?.let { mixes += it }
            }

            // 3. New Releases Mix
            buildMix(
                id = "online_new_releases",
                title = "New Releases",
                subtitle = "Latest drops around your taste",
                mixTracks = newReleaseTracks
            )?.let { mixes += it }

            // 4. Chill & Late Night Mix
            buildMix(
                id = "online_chill_late_night",
                title = "Chill & Late Night",
                subtitle = "Mellow acoustic & slow vibes",
                mixTracks = chillTracks
            )?.let { mixes += it }

            // 5. Energy & Workout Mix
            buildMix(
                id = "online_energy_workout",
                title = "Energy & Workout",
                subtitle = "Upbeat tempo to keep moving",
                mixTracks = energyTracks
            )?.let { mixes += it }

            // 6. Focus & Flow Mix
            buildMix(
                id = "online_focus_flow",
                title = "Focus & Flow",
                subtitle = "Lo-fi & steady study tracks",
                mixTracks = focusTracks
            )?.let { mixes += it }

            // 7. Regional Spotlight Mix
            buildMix(
                id = "online_regional_spotlight",
                title = "Trending in $regionDisplay",
                subtitle = "Popular right now near you",
                mixTracks = regionalTracks
            )?.let { mixes += it }

            // 8. Throwback Classics Mix
            buildMix(
                id = "online_throwback_classics",
                title = "Throwback Classics",
                subtitle = "Timeless favorites & classics",
                mixTracks = throwbackTracks
            )?.let { mixes += it }

            mixes
        }
    }

    private fun OnlineTrack.artistOrFallback(): String = artists.ifBlank { "Unknown" }

    private fun primaryArtistNorm(artists: String): String =
        artists.split(",", "&", "feat.", "ft.", "x ").firstOrNull()?.trim()?.lowercase().orEmpty()

    private fun trackKey(title: String, artist: String): String =
        "${title.trim().lowercase()}|${artist.trim().lowercase()}"
}
