package com.example.data.spotify

import android.util.Log
import com.example.BuildConfig
import com.example.data.metadata.LocalAudioMetadataParser
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

data class SpotifyTrackItem(
    val id: String,
    val title: String,
    val artists: String,
    val primaryArtistId: String?,
    val albumId: String?,
    val albumName: String,
    val releaseYear: String,
    val durationMs: Long,
    val popularity: Int,
    val explicit: Boolean,
    val coverUrl: String?,
    val spotifyUrl: String?
)

data class SpotifyAlbumItem(
    val id: String,
    val name: String,
    val artists: String,
    val albumType: String,
    val releaseYear: String,
    val totalTracks: Int,
    val coverUrl: String?,
    val spotifyUrl: String?
)

data class SpotifyArtistItem(
    val id: String,
    val name: String,
    val genres: List<String>,
    val popularity: Int,
    val followers: Int,
    val imageUrl: String?,
    val spotifyUrl: String?
)

data class SpotifySearchResults(
    val tracks: List<SpotifyTrackItem>,
    val albums: List<SpotifyAlbumItem>,
    val artists: List<SpotifyArtistItem>
)

data class SpotifyAlbumDetail(
    val album: SpotifyAlbumItem,
    val label: String?,
    val tracks: List<SpotifyTrackItem>
)

data class SpotifyArtistProfile(
    val artist: SpotifyArtistItem,
    val topTracks: List<SpotifyTrackItem>,
    val albums: List<SpotifyAlbumItem>
)

/**
 * Production Spotify repository communicating strictly over HTTPS with the deployed
 * PulseDeck backend proxy (BuildConfig.SPOTIFY_PROXY_BASE_URL). Zero Spotify secrets
 * are bundled in the Android APK.
 */
class SpotifyRepository(
    private val okHttpClient: OkHttpClient,
    private val moshi: Moshi,
    private val metadataParser: LocalAudioMetadataParser
) {
    private val normalizedProxyBaseUrl: String? = parseValidatedProxyBaseUrl(BuildConfig.SPOTIFY_PROXY_BASE_URL)

    private val proxyApi: SpotifyProxyApi? by lazy {
        val baseUrl = normalizedProxyBaseUrl ?: return@lazy null
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(SpotifyProxyApi::class.java)
    }

    fun isConfigured(): Boolean = normalizedProxyBaseUrl != null

    private fun requireProxyApi(): SpotifyProxyApi {
        return proxyApi ?: throw IllegalStateException(
            "Spotify backend proxy URL is not configured. Deploy backend/spotify-proxy and set SPOTIFY_PROXY_BASE_URL."
        )
    }

    suspend fun searchCatalog(query: String): Result<SpotifySearchResults> = withContext(Dispatchers.IO) {
        val cleaned = query.trim().take(120)
        if (cleaned.isBlank()) {
            return@withContext Result.success(SpotifySearchResults(emptyList(), emptyList(), emptyList()))
        }
        runCatching {
            val api = requireProxyApi()
            val response = api.search(
                query = cleaned,
                type = "track,album,artist",
                limit = 10
            )
            SpotifySearchResults(
                tracks = response.tracks?.items.orEmpty().map { it.toDomain() },
                albums = response.albums?.items.orEmpty().map { it.toDomain() },
                artists = response.artists?.items.orEmpty().map { it.toDomain() }
            )
        }
    }

    suspend fun searchTracksOnly(query: String, limit: Int = 8): Result<List<SpotifyTrackItem>> =
        withContext(Dispatchers.IO) {
            val cleaned = query.trim().take(120)
            if (cleaned.isBlank()) return@withContext Result.success(emptyList())
            runCatching {
                val api = requireProxyApi()
                val response = api.search(
                    query = cleaned,
                    type = "track",
                    limit = limit.coerceIn(1, 10)
                )
                response.tracks?.items.orEmpty().map { it.toDomain() }
            }
        }

    suspend fun searchBestTrackMatch(rawTitle: String, rawArtist: String): SpotifyTrackItem? =
        withContext(Dispatchers.IO) {
            if (!isConfigured()) return@withContext null
            val cleanedTitle = cleanSearchNoise(rawTitle)
            val cleanedArtist = cleanSearchNoise(rawArtist)
                .replace(Regex("(?i)\\btopic\\b"), "")
                .replace(Regex("(?i)\\bvevo\\b"), "")
                .replace(Regex("(?i)\\bofficial\\b"), "")
                .trim()

            val primaryQuery = if (cleanedArtist.isNotBlank() &&
                !cleanedTitle.contains(cleanedArtist, ignoreCase = true)
            ) {
                "$cleanedTitle $cleanedArtist"
            } else {
                cleanedTitle
            }

            val firstAttempt = searchTracksOnly(primaryQuery, limit = 5).getOrNull().orEmpty()
            if (firstAttempt.isNotEmpty()) return@withContext firstAttempt.first()

            if (primaryQuery != cleanedTitle && cleanedTitle.isNotBlank()) {
                return@withContext searchTracksOnly(cleanedTitle, limit = 5)
                    .getOrNull()
                    ?.firstOrNull()
            }
            null
        }

    suspend fun getAlbumDetail(albumId: String): Result<SpotifyAlbumDetail> = withContext(Dispatchers.IO) {
        runCatching {
            validateSpotifyId(albumId)
            val api = requireProxyApi()
            val dto = api.getAlbum(albumId)
            val albumItem = SpotifyAlbumItem(
                id = dto.id,
                name = dto.name,
                artists = dto.artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" },
                albumType = dto.albumType,
                releaseYear = dto.releaseDate.take(4),
                totalTracks = dto.totalTracks,
                coverUrl = dto.images.bestUrl(),
                spotifyUrl = dto.externalUrls?.spotify
            )
            val tracks = dto.tracks?.items.orEmpty().map { track ->
                SpotifyTrackItem(
                    id = track.id,
                    title = track.name,
                    artists = track.artists.joinToString(", ") { it.name }.ifBlank { albumItem.artists },
                    primaryArtistId = track.artists.firstOrNull()?.id,
                    albumId = dto.id,
                    albumName = dto.name,
                    releaseYear = albumItem.releaseYear,
                    durationMs = track.durationMs,
                    popularity = track.popularity,
                    explicit = track.explicit,
                    coverUrl = albumItem.coverUrl,
                    spotifyUrl = track.externalUrls?.spotify
                )
            }
            SpotifyAlbumDetail(album = albumItem, label = dto.label, tracks = tracks)
        }
    }

    suspend fun getArtistProfile(artistId: String): Result<SpotifyArtistProfile> = withContext(Dispatchers.IO) {
        runCatching {
            validateSpotifyId(artistId)
            val api = requireProxyApi()
            val artist = api.getArtist(artistId).toDomain()
            val albums = runCatching {
                api.getArtistAlbums(artistId, limit = 10).items.map { it.toDomain() }
            }.getOrDefault(emptyList())
            val topTracks = runCatching {
                api.getArtistTopTracks(artistId).tracks.map { it.toDomain() }
            }.getOrElse {
                searchTracksOnly("artist:${artist.name}", limit = 8).getOrDefault(emptyList())
            }
            SpotifyArtistProfile(artist = artist, topTracks = topTracks, albums = albums)
        }
    }

    suspend fun downloadCoverArtToLocal(coverUrl: String?, cacheKey: String): String? =
        withContext(Dispatchers.IO) {
            val parsedUrl = coverUrl?.trim()?.toHttpUrlOrNull() ?: return@withContext null
            if (!parsedUrl.isHttps) return@withContext null
            try {
                val request = Request.Builder().url(parsedUrl).get().build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val bytes = response.body?.bytes() ?: return@withContext null
                    if (bytes.isEmpty() || bytes.size > MAX_COVER_BYTES) return@withContext null
                    metadataParser.saveCoverBytes(bytes, key = cacheKey)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed downloading cover art: ${e.message}")
                null
            }
        }

    private fun parseValidatedProxyBaseUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val withSlash = if (trimmed.endsWith("/")) trimmed else "$trimmed/"
        val parsed = withSlash.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps) return null
        return parsed.toString()
    }

    private fun validateSpotifyId(id: String) {
        require(SPOTIFY_ID_REGEX.matches(id)) { "Invalid Spotify resource identifier." }
    }

    private fun cleanSearchNoise(input: String): String {
        return input
            .replace(Regex("\\([^)]*(official|video|audio|lyric|hd|4k|hq|visualizer|mv|remaster|live)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[[^\\]]*(official|video|audio|lyric|hd|4k|hq|visualizer|mv|remaster|live)[^\\]]*\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("(?i)\\b(official music video|official video|official audio|lyric video|lyrics|full song|4k|hd)\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun List<SpotifyImage>.bestUrl(): String? =
        maxByOrNull { (it.width ?: 0) * (it.height ?: 0) }?.url ?: firstOrNull()?.url

    private fun SpotifyTrackDto.toDomain(): SpotifyTrackItem {
        return SpotifyTrackItem(
            id = id,
            title = name,
            artists = artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" },
            primaryArtistId = artists.firstOrNull()?.id,
            albumId = album?.id,
            albumName = album?.name.orEmpty(),
            releaseYear = album?.releaseDate?.take(4).orEmpty(),
            durationMs = durationMs,
            popularity = popularity,
            explicit = explicit,
            coverUrl = album?.images?.bestUrl(),
            spotifyUrl = externalUrls?.spotify
        )
    }

    private fun SpotifyAlbumSimple.toDomain(): SpotifyAlbumItem {
        return SpotifyAlbumItem(
            id = id,
            name = name,
            artists = artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" },
            albumType = albumType,
            releaseYear = releaseDate.take(4),
            totalTracks = totalTracks,
            coverUrl = images.bestUrl(),
            spotifyUrl = externalUrls?.spotify
        )
    }

    private fun SpotifyArtistFull.toDomain(): SpotifyArtistItem {
        return SpotifyArtistItem(
            id = id,
            name = name,
            genres = genres,
            popularity = popularity,
            followers = followers?.total ?: 0,
            imageUrl = images.bestUrl(),
            spotifyUrl = externalUrls?.spotify
        )
    }

    companion object {
        private const val TAG = "SpotifyRepository"
        private const val MAX_COVER_BYTES = 10 * 1024 * 1024
        private val SPOTIFY_ID_REGEX = Regex("^[A-Za-z0-9]{22}$")
    }
}
