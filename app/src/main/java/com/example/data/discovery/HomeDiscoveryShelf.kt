package com.example.data.discovery

import androidx.compose.runtime.Immutable
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlinePlaylist
import com.example.data.api.OnlineTrack

/**
 * Online discovery mix card displayed alongside always-available Personal Mixes whenever online.
 * Carries up to 4 cover URLs for the 4-cover collage tile and pre-resolved tracks for instant open.
 */
@Immutable
data class OnlineMixItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val coverUrls: List<String>,
    val tracks: List<OnlineTrack>
)

/**
 * Distinct editorial shelf formats modeled after Apple Music "Listen Now", Spotify Home,
 * and YouTube Music Quick Picks — with seamless horizontal extension support.
 */
@Immutable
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

    /** YouTube Music / Spotify style horizontal swipeable columns of 3 compact tracks. */
    data class QuickPicks(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val tracks: List<OnlineTrack>,
        val canExtend: Boolean = true
    ) : HomeDiscoveryShelf()

    /** Apple Music style horizontal square album / EP cover rail (tapping opens full album tracklist). */
    data class AlbumRail(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val albums: List<OnlineAlbum>,
        val canExtend: Boolean = true
    ) : HomeDiscoveryShelf()

    /** Curated playlists rail (tapping opens full playlist tracklist). */
    data class CuratedPlaylists(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val playlists: List<OnlinePlaylist>,
        val canExtend: Boolean = true
    ) : HomeDiscoveryShelf()

    /** Circular artist discovery rail with specific taste context (e.g. "Because you like Arijit Singh"). */
    data class ArtistRail(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val artists: List<RecommendedArtistItem>,
        val canExtend: Boolean = true
    ) : HomeDiscoveryShelf()

    /** Clean compact vertical track deck (max 5 songs) for curated spotlight chapters. */
    data class TrackDeck(
        override val id: String,
        val title: String,
        val subtitle: String? = null,
        val tracks: List<OnlineTrack>
    ) : HomeDiscoveryShelf()
}

/** Progressive emission emitted by the streaming Home discovery pipeline. */
data class HomeFeedProgressiveUpdate(
    val shelves: List<HomeDiscoveryShelf>,
    val onlineMixes: List<OnlineMixItem> = emptyList(),
    val legacyBundle: HomeDiscoveryBundle = HomeDiscoveryBundle(),
    val isComplete: Boolean = false
)
