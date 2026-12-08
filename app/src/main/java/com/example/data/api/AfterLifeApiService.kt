package com.example.data.api

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Retrofit contract for the unified Afterlife OpenAPI backend:
 * https://tubelens-neon.vercel.app/afterlife/openapi.json
 */
interface AfterLifeApiService {

    @GET("api/v1/search")
    suspend fun search(
        @Query("q") query: String,
        @Query("kind") kind: String = "song",
        @Query("source") source: String = "apple",
        @Query("limit") limit: Int = 25
    ): AfterLifeSearchResponse

    @GET("api/v1/artists/search")
    suspend fun searchArtists(
        @Query("q") query: String,
        @Query("source") source: String = "apple"
    ): AfterLifeArtistSearchResponse

    @GET("api/v1/discography")
    suspend fun getDiscography(
        @Query("artist_url") artistUrl: String
    ): AfterLifeDiscographyResponse

    @GET("api/v1/track/metadata")
    suspend fun getTrackMetadata(
        @Query("url") url: String,
        @Query("fetch_lyrics") fetchLyrics: Boolean = true
    ): AfterLifeMetadataResponse
}

@JsonClass(generateAdapter = true)
data class AfterLifeSearchResponse(
    val query: String = "",
    val kind: String = "song",
    val source: String = "apple",
    val count: Int = 0,
    val results: List<AfterLifeSearchRow> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AfterLifeSearchRow(
    val kind: String? = null,
    val id: String? = null,
    val title: String? = null,
    val artists: String? = null,
    val album: String? = null,
    @Json(name = "artwork_url") val artworkUrl: String? = null,
    @Json(name = "duration_ms") val durationMs: Long? = null,
    @Json(name = "is_explicit") val isExplicit: Boolean? = null,
    val year: Int? = null,
    @Json(name = "track_count") val trackCount: Int? = null,
    @Json(name = "match_score") val matchScore: Double? = null,
    val url: String? = null,
    val source: String? = null
)

@JsonClass(generateAdapter = true)
data class AfterLifeArtistSearchResponse(
    val query: String = "",
    val source: String = "apple",
    val count: Int = 0,
    val results: List<AfterLifeArtistRow> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AfterLifeArtistRow(
    @Json(name = "artist_id") val artistId: String? = null,
    val name: String? = null,
    @Json(name = "artwork_url") val artworkUrl: String? = null,
    val genres: List<String>? = null,
    val followers: Int? = null,
    @Json(name = "profile_url") val profileUrl: String? = null,
    @Json(name = "match_score") val matchScore: Double? = null
)

@JsonClass(generateAdapter = true)
data class AfterLifeDiscographyResponse(
    @Json(name = "artist_id") val artistId: String? = null,
    @Json(name = "artist_name") val artistName: String? = null,
    @Json(name = "artwork_url") val artworkUrl: String? = null,
    val albums: List<AfterLifeDiscographyAlbum> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AfterLifeDiscographyAlbum(
    val id: String? = null,
    val url: String? = null,
    val name: String? = null,
    val type: String? = null,
    val year: Int? = null,
    @Json(name = "track_count") val trackCount: Int? = null,
    @Json(name = "artwork_url") val artworkUrl: String? = null
)

@JsonClass(generateAdapter = true)
data class AfterLifeMetadataResponse(
    val url: String? = null,
    @Json(name = "track_count") val trackCount: Int = 0,
    @Json(name = "cover_art_url") val coverArtUrl: String? = null,
    val tracks: List<AfterLifeTrackMetadata> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AfterLifeTrackMetadata(
    val title: String? = null,
    val artists: List<String>? = null,
    @Json(name = "artist_string") val artistString: String? = null,
    val album: String? = null,
    @Json(name = "track_number") val trackNumber: Int? = null,
    @Json(name = "duration_ms") val durationMs: Long? = null,
    @Json(name = "release_year") val releaseYear: Int? = null,
    @Json(name = "release_date") val releaseDate: String? = null,
    val genres: List<String>? = null,
    @Json(name = "artwork_url") val artworkUrl: String? = null,
    @Json(name = "is_explicit") val isExplicit: Boolean? = null,
    val lyrics: String? = null,
    @Json(name = "synced_lyrics") val syncedLyrics: String? = null,
    @Json(name = "apple_music_id") val appleMusicId: String? = null,
    @Json(name = "spotify_id") val spotifyId: String? = null,
    @Json(name = "spotify_url") val spotifyUrl: String? = null
)
