package com.example.data.discovery

import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlinePlaylist
import com.example.data.api.OnlineTrack

/**
 * Top-of-Home mood & discovery chips (Spotify / YouTube Music style).
 * Tapping a chip shifts the entire discovery feed into that vibe blended with the user's taste.
 */
enum class HomeMoodFilter(val label: String, val queryHint: String) {
    ALL("All", ""),
    DISCOVER("Discover", "indie new music"),
    CHILL("Chill", "chill acoustic lo-fi"),
    LATE_NIGHT("Late Night", "late night slow ambient"),
    FOCUS("Focus", "instrumental focus study"),
    WORKOUT("Workout", "hype workout energy"),
    ROMANCE("Romance", "romantic acoustic love"),
    PARTY("Party", "dance party hits")
}

/**
 * Distinct editorial shelf formats modeled after Apple Music "Listen Now" and Spotify Home
 * so every scroll reveals a varied visual rhythm instead of repeating one flat list.
 */
sealed class HomeDiscoveryShelf {
    abstract val id: String

    /** Full-width editorial spotlight featuring a newly discovered song or album from a related artist. */
    data class HeroSpotlight(
        override val id: String,
        val eyebrow: String,
        val title: String,
        val subtitle: String,
        val artworkUrl: String?,
        val track: OnlineTrack? = null,
        val album: OnlineAlbum? = null,
        val queueTracks: List<OnlineTrack> = emptyList()
    ) : HomeDiscoveryShelf()

    /** YouTube Music / Spotify style horizontal swipeable columns of 3 compact tracks (zero numbering). */
    data class QuickPicks(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val tracks: List<OnlineTrack>
    ) : HomeDiscoveryShelf()

    /** Apple Music style horizontal square album / EP cover rail (tapping opens full album tracklist). */
    data class AlbumRail(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val albums: List<OnlineAlbum>
    ) : HomeDiscoveryShelf()

    /** Curated playlists rail (tapping opens full playlist tracklist). */
    data class CuratedPlaylists(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val playlists: List<OnlinePlaylist>
    ) : HomeDiscoveryShelf()

    /** Circular artist discovery rail with specific taste context (e.g. "Because you like Arijit Singh"). */
    data class ArtistRail(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val artists: List<RecommendedArtistItem>
    ) : HomeDiscoveryShelf()

    /** Clean compact vertical track deck (max 5 songs) for curated spotlight chapters. */
    data class TrackDeck(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val tracks: List<OnlineTrack>
    ) : HomeDiscoveryShelf()
}

data class RichHomeFeedResult(
    val shelves: List<HomeDiscoveryShelf> = emptyList(),
    val legacyBundle: HomeDiscoveryBundle = HomeDiscoveryBundle()
) {
    val isEmpty: Boolean
        get() = shelves.isEmpty() && legacyBundle.isEmpty
}
