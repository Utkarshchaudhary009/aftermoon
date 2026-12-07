package com.example.data.spotify

import android.util.Log
import com.example.data.metadata.LocalAudioMetadataParser
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
 * Direct Apple iTunes Search & Lookup catalog repository.
 * Communicates strictly over HTTPS with https://itunes.apple.com/ with zero API keys,
 * zero backend proxy, and automatic 600x600 high-resolution cover art upscaling.
 */
class SpotifyRepository(
    private val okHttpClient: OkHttpClient,
    private val moshi: Moshi,
    private val metadataParser: LocalAudioMetadataParser
) {
    private val itunesApi: ItunesCatalogApi by lazy {
        Retrofit.Builder()
            .baseUrl(ITUNES_BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(ItunesCatalogApi::class.java)
    }

    fun isConfigured(): Boolean = true

    suspend fun searchCatalog(query: String): Result<SpotifySearchResults> = withContext(Dispatchers.IO) {
        val cleaned = query.trim().take(120)
        if (cleaned.isBlank()) {
            return@withContext Result.success(SpotifySearchResults(emptyList(), emptyList(), emptyList()))
        }
        runCatching {
            coroutineScope {
                val tracksDeferred = async {
                    itunesApi.search(term = cleaned, media = "music", entity = "song", limit = 20)
                }
                val albumsDeferred = async {
                    runCatching {
                        itunesApi.search(term = cleaned, media = "music", entity = "album", limit = 15)
                    }.getOrNull()
                }
                val artistsDeferred = async {
                    runCatching {
                        itunesApi.search(term = cleaned, media = "music", entity = "musicArtist", limit = 12)
                    }.getOrNull()
                }

                val trackDtos = tracksDeferred.await().results
                    .filter { it.trackId != null && !it.trackName.isNullOrBlank() }
                val albumDtos = albumsDeferred.await()?.results.orEmpty()
                    .filter { it.collectionId != null && !it.collectionName.isNullOrBlank() }
                val artistDtos = artistsDeferred.await()?.results.orEmpty()
                    .filter { it.artistId != null && !it.artistName.isNullOrBlank() }

                val tracks = trackDtos.map { it.toTrackItem() }.distinctBy { it.id }
                val albums = albumDtos.map { it.toAlbumItem() }.distinctBy { it.id }

                // Enrich artist avatars from matching album/track artwork in the same search batch
                val artworkByArtistId = mutableMapOf<String, String>()
                val artworkByArtistName = mutableMapOf<String, String>()
                for (album in albums) {
                    val cover = album.coverUrl ?: continue
                    artworkByArtistName.putIfAbsent(album.artists.lowercase(), cover)
                }
                for (dto in albumDtos) {
                    val id = dto.artistId?.toString() ?: continue
                    val cover = dto.highResArtworkUrl() ?: continue
                    artworkByArtistId.putIfAbsent(id, cover)
                }
                for (dto in trackDtos) {
                    val id = dto.artistId?.toString() ?: continue
                    val cover = dto.highResArtworkUrl() ?: continue
                    artworkByArtistId.putIfAbsent(id, cover)
                    dto.artistName?.lowercase()?.let { artworkByArtistName.putIfAbsent(it, cover) }
                }

                val artists = artistDtos.map { dto ->
                    val idStr = dto.artistId.toString()
                    val name = dto.artistName.orEmpty().ifBlank { "Unknown Artist" }
                    SpotifyArtistItem(
                        id = idStr,
                        name = name,
                        genres = listOfNotNull(dto.primaryGenreName?.takeIf { it.isNotBlank() }),
                        popularity = 0,
                        followers = 0,
                        imageUrl = artworkByArtistId[idStr] ?: artworkByArtistName[name.lowercase()],
                        spotifyUrl = dto.artistLinkUrl
                    )
                }.distinctBy { it.id }

                SpotifySearchResults(
                    tracks = tracks,
                    albums = albums,
                    artists = artists
                )
            }
        }
    }

    suspend fun searchTracksOnly(query: String, limit: Int = 10): Result<List<SpotifyTrackItem>> =
        withContext(Dispatchers.IO) {
            val cleaned = query.trim().take(120)
            if (cleaned.isBlank()) return@withContext Result.success(emptyList())
            runCatching {
                val response = itunesApi.search(
                    term = cleaned,
                    media = "music",
                    entity = "song",
                    limit = limit.coerceIn(1, 25)
                )
                response.results
                    .filter { it.trackId != null && !it.trackName.isNullOrBlank() }
                    .map { it.toTrackItem() }
                    .distinctBy { it.id }
            }
        }

    suspend fun searchBestTrackMatch(rawTitle: String, rawArtist: String): SpotifyTrackItem? =
        withContext(Dispatchers.IO) {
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
            validateItunesId(albumId)
            val response = itunesApi.lookup(id = albumId, entity = "song", limit = 60)
            val collectionDto = response.results.firstOrNull {
                it.wrapperType.equals("collection", ignoreCase = true)
            } ?: throw IllegalStateException("Album details not found on iTunes.")

            val albumItem = collectionDto.toAlbumItem()
            val tracks = response.results
                .filter { it.wrapperType.equals("track", ignoreCase = true) && it.trackId != null }
                .sortedWith(compareBy<ItunesItemDto> { it.discNumber ?: 1 }.thenBy { it.trackNumber ?: Int.MAX_VALUE })
                .map { dto ->
                    dto.toTrackItem().copy(
                        albumId = albumItem.id,
                        albumName = albumItem.name,
                        coverUrl = dto.highResArtworkUrl() ?: albumItem.coverUrl
                    )
                }

            SpotifyAlbumDetail(
                album = albumItem.copy(totalTracks = albumItem.totalTracks.coerceAtLeast(tracks.size)),
                label = collectionDto.copyright?.takeIf { it.isNotBlank() }
                    ?: collectionDto.primaryGenreName?.takeIf { it.isNotBlank() },
                tracks = tracks
            )
        }
    }

    suspend fun getArtistProfile(artistId: String): Result<SpotifyArtistProfile> = withContext(Dispatchers.IO) {
        runCatching {
            validateItunesId(artistId)
            coroutineScope {
                val songsDeferred = async {
                    itunesApi.lookup(id = artistId, entity = "song", limit = 15)
                }
                val albumsDeferred = async {
                    runCatching {
                        itunesApi.lookup(id = artistId, entity = "album", limit = 15)
                    }.getOrNull()
                }

                val songsResults = songsDeferred.await().results
                val albumsResults = albumsDeferred.await()?.results.orEmpty()

                val artistDto = songsResults.firstOrNull {
                    it.wrapperType.equals("artist", ignoreCase = true)
                } ?: albumsResults.firstOrNull {
                    it.wrapperType.equals("artist", ignoreCase = true)
                }

                val topTracks = songsResults
                    .filter { it.wrapperType.equals("track", ignoreCase = true) && it.trackId != null }
                    .map { it.toTrackItem() }
                    .distinctBy { it.id }

                val albums = albumsResults
                    .filter { it.wrapperType.equals("collection", ignoreCase = true) && it.collectionId != null }
                    .map { it.toAlbumItem() }
                    .distinctBy { it.id }
                    .sortedByDescending { it.releaseYear }

                val heroImage = albums.firstOrNull()?.coverUrl ?: topTracks.firstOrNull()?.coverUrl
                val artistItem = SpotifyArtistItem(
                    id = artistId,
                    name = artistDto?.artistName
                        ?: topTracks.firstOrNull()?.artists
                        ?: albums.firstOrNull()?.artists
                        ?: "Artist",
                    genres = listOfNotNull(artistDto?.primaryGenreName?.takeIf { it.isNotBlank() }),
                    popularity = 0,
                    followers = 0,
                    imageUrl = heroImage,
                    spotifyUrl = artistDto?.artistLinkUrl
                )

                SpotifyArtistProfile(
                    artist = artistItem,
                    topTracks = topTracks,
                    albums = albums
                )
            }
        }
    }

    suspend fun downloadCoverArtToLocal(coverUrl: String?, cacheKey: String): String? =
        withContext(Dispatchers.IO) {
            val normalizedUrl = coverUrl?.trim()?.replace("http://", "https://")
            val parsedUrl = normalizedUrl?.toHttpUrlOrNull() ?: return@withContext null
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

    private fun validateItunesId(id: String) {
        require(ITUNES_ID_REGEX.matches(id.trim())) { "Invalid iTunes catalog identifier." }
    }

    private fun cleanSearchNoise(input: String): String {
        return input
            .replace(Regex("\\([^)]*(official|video|audio|lyric|hd|4k|hq|visualizer|mv|remaster|live)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[[^\\]]*(official|video|audio|lyric|hd|4k|hq|visualizer|mv|remaster|live)[^\\]]*\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("(?i)\\b(official music video|official video|official audio|lyric video|lyrics|full song|4k|hd)\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun ItunesItemDto.highResArtworkUrl(): String? {
        val raw = artworkUrl100 ?: artworkUrl60 ?: artworkUrl30 ?: return null
        return raw.trim()
            .replace("http://", "https://")
            .replace(Regex("\\d+x\\d+bb"), "600x600bb")
    }

    private fun ItunesItemDto.toTrackItem(): SpotifyTrackItem {
        return SpotifyTrackItem(
            id = (trackId ?: collectionId ?: 0L).toString(),
            title = trackName.orEmpty().ifBlank { "Untitled Track" },
            artists = artistName.orEmpty().ifBlank { "Unknown Artist" },
            primaryArtistId = artistId?.toString(),
            albumId = collectionId?.toString(),
            albumName = collectionName.orEmpty().ifBlank { primaryGenreName.orEmpty() },
            releaseYear = releaseDate.orEmpty().take(4),
            durationMs = trackTimeMillis ?: 0L,
            popularity = 0,
            explicit = trackExplicitness.equals("explicit", ignoreCase = true),
            coverUrl = highResArtworkUrl(),
            spotifyUrl = trackViewUrl
        )
    }

    private fun ItunesItemDto.toAlbumItem(): SpotifyAlbumItem {
        return SpotifyAlbumItem(
            id = (collectionId ?: 0L).toString(),
            name = collectionName.orEmpty().ifBlank { "Album" },
            artists = artistName.orEmpty().ifBlank { "Unknown Artist" },
            albumType = collectionType?.takeIf { it.isNotBlank() } ?: "Album",
            releaseYear = releaseDate.orEmpty().take(4),
            totalTracks = trackCount ?: 0,
            coverUrl = highResArtworkUrl(),
            spotifyUrl = collectionViewUrl
        )
    }

    companion object {
        private const val TAG = "ItunesCatalogRepo"
        private const val ITUNES_BASE_URL = "https://itunes.apple.com/"
        private const val MAX_COVER_BYTES = 10 * 1024 * 1024
        private val ITUNES_ID_REGEX = Regex("^\\d{1,20}$")
    }
}
