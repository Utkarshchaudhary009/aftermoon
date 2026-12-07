package com.example.data.spotify

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

@JsonClass(generateAdapter = true)
data class SpotifyImage(
    val url: String,
    val width: Int? = null,
    val height: Int? = null
)

@JsonClass(generateAdapter = true)
data class SpotifyExternalUrls(
    val spotify: String? = null
)

@JsonClass(generateAdapter = true)
data class SpotifyFollowers(
    val total: Int = 0
)

@JsonClass(generateAdapter = true)
data class SpotifyArtistSimple(
    val id: String,
    val name: String,
    @Json(name = "external_urls") val externalUrls: SpotifyExternalUrls? = null
)

@JsonClass(generateAdapter = true)
data class SpotifyArtistFull(
    val id: String,
    val name: String,
    val images: List<SpotifyImage> = emptyList(),
    val genres: List<String> = emptyList(),
    val popularity: Int = 0,
    val followers: SpotifyFollowers? = null,
    @Json(name = "external_urls") val externalUrls: SpotifyExternalUrls? = null
)

@JsonClass(generateAdapter = true)
data class SpotifyAlbumSimple(
    val id: String,
    val name: String,
    @Json(name = "album_type") val albumType: String = "album",
    @Json(name = "release_date") val releaseDate: String = "",
    @Json(name = "total_tracks") val totalTracks: Int = 0,
    val images: List<SpotifyImage> = emptyList(),
    val artists: List<SpotifyArtistSimple> = emptyList(),
    @Json(name = "external_urls") val externalUrls: SpotifyExternalUrls? = null
)

@JsonClass(generateAdapter = true)
data class SpotifyTrackDto(
    val id: String,
    val name: String,
    @Json(name = "duration_ms") val durationMs: Long = 0L,
    val explicit: Boolean = false,
    val popularity: Int = 0,
    @Json(name = "track_number") val trackNumber: Int = 0,
    val artists: List<SpotifyArtistSimple> = emptyList(),
    val album: SpotifyAlbumSimple? = null,
    @Json(name = "external_urls") val externalUrls: SpotifyExternalUrls? = null
)

@JsonClass(generateAdapter = true)
data class SpotifyTracksPage(
    val items: List<SpotifyTrackDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class SpotifyAlbumsPage(
    val items: List<SpotifyAlbumSimple> = emptyList()
)

@JsonClass(generateAdapter = true)
data class SpotifyArtistsPage(
    val items: List<SpotifyArtistFull> = emptyList()
)

@JsonClass(generateAdapter = true)
data class SpotifySearchResponse(
    val tracks: SpotifyTracksPage? = null,
    val albums: SpotifyAlbumsPage? = null,
    val artists: SpotifyArtistsPage? = null
)

@JsonClass(generateAdapter = true)
data class SpotifyAlbumDetailDto(
    val id: String,
    val name: String,
    @Json(name = "album_type") val albumType: String = "album",
    @Json(name = "release_date") val releaseDate: String = "",
    @Json(name = "total_tracks") val totalTracks: Int = 0,
    val label: String? = null,
    val images: List<SpotifyImage> = emptyList(),
    val artists: List<SpotifyArtistSimple> = emptyList(),
    val tracks: SpotifyTracksPage? = null,
    @Json(name = "external_urls") val externalUrls: SpotifyExternalUrls? = null
)

@JsonClass(generateAdapter = true)
data class SpotifyTopTracksResponse(
    val tracks: List<SpotifyTrackDto> = emptyList()
)

/**
 * Proxy-backed Spotify catalog API interface.
 * Authentication and Spotify OAuth2 Client Credentials live strictly on the backend proxy server
 * so no Spotify client secrets are ever compiled into the Android APK.
 */
interface SpotifyProxyApi {
    @GET("v1/search")
    suspend fun search(
        @Query("q") query: String,
        @Query("type") type: String = "track,album,artist",
        @Query("limit") limit: Int = 10
    ): SpotifySearchResponse

    @GET("v1/tracks/{id}")
    suspend fun getTrack(
        @Path("id") trackId: String
    ): SpotifyTrackDto

    @GET("v1/albums/{id}")
    suspend fun getAlbum(
        @Path("id") albumId: String
    ): SpotifyAlbumDetailDto

    @GET("v1/artists/{id}")
    suspend fun getArtist(
        @Path("id") artistId: String
    ): SpotifyArtistFull

    @GET("v1/artists/{id}/albums")
    suspend fun getArtistAlbums(
        @Path("id") artistId: String,
        @Query("limit") limit: Int = 10
    ): SpotifyAlbumsPage

    @GET("v1/artists/{id}/top-tracks")
    suspend fun getArtistTopTracks(
        @Path("id") artistId: String
    ): SpotifyTopTracksResponse
}
