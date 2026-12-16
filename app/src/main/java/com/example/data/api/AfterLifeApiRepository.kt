package com.example.data.api

import android.content.Context
import android.util.Log
import android.util.LruCache
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.example.data.artwork.ArtworkAssetKind
import com.example.data.artwork.ArtworkVaultCoordinator
import com.example.data.metadata.LocalAudioMetadataParser
import com.example.util.MemoryBudget
import com.example.util.MemoryBudgetProvider
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Single online track representation returned by the Afterlife OpenAPI backend.
 */
data class OnlineTrack(
    val id: String,
    val title: String,
    val artists: String,
    val albumName: String,
    val releaseYear: String,
    val durationMs: Long,
    val explicit: Boolean,
    val coverUrl: String?,
    val trackUrl: String,
    val source: String = "apple"
)

data class OnlineAlbum(
    val id: String,
    val title: String,
    val artist: String,
    val type: String, // "album", "ep", "single"
    val year: Int?,
    val trackCount: Int,
    val artworkUrl: String?,
    val albumUrl: String
)

data class OnlinePlaylist(
    val id: String,
    val title: String,
    val curator: String,
    val trackCount: Int,
    val artworkUrl: String?,
    val playlistUrl: String
) {
    fun toOnlineAlbum(): OnlineAlbum = OnlineAlbum(
        id = id,
        title = title,
        artist = curator.ifBlank { "Playlist" },
        type = "playlist",
        year = null,
        trackCount = trackCount,
        artworkUrl = artworkUrl,
        albumUrl = playlistUrl
    )
}

data class SimilarArtistItem(
    val id: String,
    val name: String,
    val artworkUrl: String?,
    val primaryGenre: String?,
    val profileUrl: String?
)

data class SearchCatalogResults(
    val songs: List<OnlineTrack> = emptyList(),
    val artists: List<SimilarArtistItem> = emptyList(),
    val albums: List<OnlineAlbum> = emptyList(),
    val playlists: List<OnlinePlaylist> = emptyList()
) {
    val isEmpty: Boolean
        get() = songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty()
}

data class ArtistBio(
    val summary: String,
    val tagline: String? = null
)

data class ArtistProfileData(
    val name: String,
    val artistId: String?,
    val heroImageUrl: String?,
    val genres: List<String>,
    val profileUrl: String?,
    val topSongs: List<OnlineTrack>,
    val albums: List<OnlineAlbum>,
    val singles: List<OnlineAlbum>,
    val similarArtists: List<SimilarArtistItem>,
    val bio: ArtistBio?,
    val careerSpan: String?
)

data class OnlineTrackDetails(
    val title: String?,
    val artist: String?,
    val album: String?,
    val releaseYear: String?,
    val durationMs: Long,
    val coverUrl: String?,
    val lyrics: String?
)

/**
 * Sole online music repository backed exclusively by:
 * https://tubelens-neon.vercel.app/afterlife/openapi.json
 *
 * Handles song search, full artist profiles (cover picture, best songs, discography albums/singles,
 * album tracklists, similar artists, and biography), track metadata & lyrics lookup, direct
 * streaming URL construction, and cover artwork caching.
 */
class AfterLifeApiRepository(
    private val okHttpClient: OkHttpClient,
    moshi: Moshi,
    private val metadataParser: LocalAudioMetadataParser,
    private val coverOkHttpClient: OkHttpClient = okHttpClient,
    private val appContext: Context? = null,
    private val memoryBudget: MemoryBudget = MemoryBudgetProvider.active,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val artworkVaultCoordinator: ArtworkVaultCoordinator? = null
) {
    private val service: AfterLifeApiService = Retrofit.Builder()
        .baseUrl(BASE_URL)
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(AfterLifeApiService::class.java)

    private data class TimedCacheEntry<T>(
        val value: T,
        val cachedAtMs: Long
    )

    private val artistProfileCache = LruCache<String, ArtistProfileData>(
        memoryBudget.artistProfileCacheCapacity.coerceAtLeast(16)
    )
    private val albumTracksCache = LruCache<String, List<OnlineTrack>>(
        memoryBudget.albumTracksCacheCapacity.coerceAtLeast(16)
    )
    private val searchSongsCache = LruCache<String, TimedCacheEntry<List<OnlineTrack>>>(
        memoryBudget.searchCacheCapacity.coerceAtLeast(40)
    )
    private val searchAlbumsCache = LruCache<String, TimedCacheEntry<List<OnlineAlbum>>>(
        memoryBudget.searchCacheCapacity.coerceAtLeast(40)
    )
    private val searchPlaylistsCache = LruCache<String, TimedCacheEntry<List<OnlinePlaylist>>>(
        memoryBudget.searchCacheCapacity.coerceAtLeast(40)
    )

    fun clearMemoryCaches() {
        synchronized(artistProfileCache) { artistProfileCache.evictAll() }
        synchronized(albumTracksCache) { albumTracksCache.evictAll() }
        synchronized(searchSongsCache) { searchSongsCache.evictAll() }
        synchronized(searchAlbumsCache) { searchAlbumsCache.evictAll() }
        synchronized(searchPlaylistsCache) { searchPlaylistsCache.evictAll() }
    }

    internal fun getArtistProfileFromCache(key: String): ArtistProfileData? =
        synchronized(artistProfileCache) { artistProfileCache.get(key) }

    internal fun putArtistProfileInCache(key: String, profile: ArtistProfileData) {
        synchronized(artistProfileCache) { artistProfileCache.put(key, profile) }
    }

    internal fun artistProfileCacheSize(): Int =
        synchronized(artistProfileCache) { artistProfileCache.size() }

    internal fun artistProfileCacheMaxSize(): Int =
        synchronized(artistProfileCache) { artistProfileCache.maxSize() }

    internal fun getAlbumTracksFromCache(key: String): List<OnlineTrack>? =
        synchronized(albumTracksCache) { albumTracksCache.get(key) }

    internal fun putAlbumTracksInCache(key: String, tracks: List<OnlineTrack>) {
        synchronized(albumTracksCache) { albumTracksCache.put(key, tracks) }
    }

    internal fun albumTracksCacheSize(): Int =
        synchronized(albumTracksCache) { albumTracksCache.size() }

    internal fun albumTracksCacheMaxSize(): Int =
        synchronized(albumTracksCache) { albumTracksCache.maxSize() }

    private fun <T> getValidCached(
        cache: LruCache<String, TimedCacheEntry<T>>,
        key: String
    ): T? {
        val entry = synchronized(cache) { cache.get(key) } ?: return null
        if (clockMs() - entry.cachedAtMs > memoryBudget.searchCacheTtlMs) {
            synchronized(cache) { cache.remove(key) }
            return null
        }
        return entry.value
    }

    private fun <T> putBoundedCache(
        cache: LruCache<String, TimedCacheEntry<T>>,
        key: String,
        value: T
    ) {
        synchronized(cache) {
            cache.put(key, TimedCacheEntry(value, clockMs()))
        }
    }

    suspend fun searchSongs(
        query: String,
        limit: Int = 25,
        source: String = DEFAULT_SOURCE
    ): Result<List<OnlineTrack>> = withContext(Dispatchers.IO) {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return@withContext Result.success(emptyList())

        val safeLimit = limit.coerceIn(1, 50)
        val cacheKey = "${cleaned.lowercase()}|$safeLimit|$source"
        getValidCached(searchSongsCache, cacheKey)?.let { cached ->
            return@withContext Result.success(cached)
        }

        var lastError: Exception? = null
        for (attempt in 0..1) {
            try {
                val response = service.search(
                    query = cleaned,
                    kind = "song",
                    source = source,
                    limit = safeLimit
                )
                val mapped = response.results.mapNotNull { row ->
                    val title = row.title?.trim().orEmpty()
                    val trackUrl = row.url?.trim().orEmpty()
                    if (title.isBlank() || trackUrl.isBlank()) return@mapNotNull null

                    val id = row.id?.trim().takeIf { !it.isNullOrBlank() }
                        ?: trackUrl.hashCode().toString()
                    OnlineTrack(
                        id = id,
                        title = title,
                        artists = row.artists?.trim().takeIf { !it.isNullOrBlank() } ?: "Unknown Artist",
                        albumName = row.album?.trim().orEmpty(),
                        releaseYear = row.year?.toString().orEmpty(),
                        durationMs = row.durationMs ?: 0L,
                        explicit = row.isExplicit == true,
                        coverUrl = normalizeArtworkUrl(row.artworkUrl, targetSize = 800),
                        trackUrl = trackUrl,
                        source = row.source ?: source
                    )
                }
                if (mapped.isNotEmpty()) {
                    putBoundedCache(searchSongsCache, cacheKey, mapped)
                }
                return@withContext Result.success(mapped)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt == 0) {
                    delay(350L)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Afterlife API song search failed for '$cleaned': ${e.message}", e)
                return@withContext Result.failure(e)
            }
        }
        Log.e(TAG, "Afterlife API song search failed after retry for '$cleaned': ${lastError?.message}", lastError)
        Result.failure(lastError ?: IOException("Search failed"))
    }

    suspend fun searchAlbums(
        query: String,
        limit: Int = 15,
        source: String = DEFAULT_SOURCE
    ): List<OnlineAlbum> = withContext(Dispatchers.IO) {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return@withContext emptyList()
        val safeLimit = limit.coerceIn(1, 30)
        val cacheKey = "${cleaned.lowercase()}|$safeLimit|$source"
        getValidCached(searchAlbumsCache, cacheKey)?.let { return@withContext it }

        runCatching {
            val response = service.search(
                query = cleaned,
                kind = "album",
                source = source,
                limit = safeLimit
            )
            response.results.mapNotNull { row ->
                val title = row.title?.trim().orEmpty()
                val albumUrl = row.url?.trim().orEmpty()
                if (title.isBlank() || albumUrl.isBlank()) return@mapNotNull null
                val trackCount = row.trackCount ?: 0
                val inferredType = inferReleaseType(title = title, apiType = null, trackCount = trackCount)
                OnlineAlbum(
                    id = row.id?.trim().takeIf { !it.isNullOrBlank() } ?: albumUrl.hashCode().toString(),
                    title = title,
                    artist = row.artists?.trim().takeIf { !it.isNullOrBlank() } ?: cleaned,
                    type = inferredType,
                    year = row.year,
                    trackCount = trackCount,
                    artworkUrl = normalizeArtworkUrl(row.artworkUrl, targetSize = 500),
                    albumUrl = albumUrl
                )
            }.also { mapped ->
                if (mapped.isNotEmpty()) {
                    putBoundedCache(searchAlbumsCache, cacheKey, mapped)
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun searchPlaylists(
        query: String,
        limit: Int = 15,
        source: String = DEFAULT_SOURCE
    ): List<OnlinePlaylist> = withContext(Dispatchers.IO) {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return@withContext emptyList()
        val safeLimit = limit.coerceIn(1, 30)
        val cacheKey = "${cleaned.lowercase()}|$safeLimit|$source"
        getValidCached(searchPlaylistsCache, cacheKey)?.let { return@withContext it }

        runCatching {
            val response = service.search(
                query = cleaned,
                kind = "playlist",
                source = source,
                limit = safeLimit
            )
            response.results.mapNotNull { row ->
                val title = row.title?.trim().orEmpty()
                val playlistUrl = row.url?.trim().orEmpty()
                if (title.isBlank() || playlistUrl.isBlank()) return@mapNotNull null
                OnlinePlaylist(
                    id = row.id?.trim().takeIf { !it.isNullOrBlank() } ?: playlistUrl.hashCode().toString(),
                    title = title,
                    curator = row.artists?.trim().takeIf { !it.isNullOrBlank() } ?: "Playlist",
                    trackCount = row.trackCount ?: 0,
                    artworkUrl = normalizeArtworkUrl(row.artworkUrl, targetSize = 500),
                    playlistUrl = playlistUrl
                )
            }.also { mapped ->
                if (mapped.isNotEmpty()) {
                    putBoundedCache(searchPlaylistsCache, cacheKey, mapped)
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Searches songs, artists, albums, and playlists in parallel from the unified Afterlife OpenAPI.
     */
    suspend fun searchAllCatalog(
        query: String,
        source: String = DEFAULT_SOURCE
    ): Result<SearchCatalogResults> = withContext(Dispatchers.IO) {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return@withContext Result.success(SearchCatalogResults())

        coroutineScope {
            val songsDeferred = async { searchSongs(cleaned, limit = 25, source = source) }
            val artistsDeferred = async { searchArtists(cleaned, source = source) }
            val albumsDeferred = async { searchAlbums(cleaned, limit = 14, source = source) }
            val playlistsDeferred = async { searchPlaylists(cleaned, limit = 12, source = source) }

            val songsResult = songsDeferred.await()
            val rawArtists = artistsDeferred.await()
            val albums = albumsDeferred.await()
            val playlists = playlistsDeferred.await()

            val artists = rawArtists
                .mapNotNull { row ->
                    val name = row.name?.trim().orEmpty()
                    if (name.isBlank()) return@mapNotNull null
                    SimilarArtistItem(
                        id = row.artistId?.takeIf { it.isNotBlank() } ?: name.hashCode().toString(),
                        name = name,
                        artworkUrl = normalizeArtworkUrl(row.artworkUrl, targetSize = 400),
                        primaryGenre = row.genres?.firstOrNull {
                            it.isNotBlank() && !it.equals("Music", ignoreCase = true)
                        },
                        profileUrl = row.profileUrl
                    )
                }
                .distinctBy { normalizeArtistName(it.name) }
                .take(12)

            val songs = songsResult.getOrNull().orEmpty()
            if (songsResult.isFailure && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty()) {
                Result.failure(songsResult.exceptionOrNull() ?: IllegalStateException("Catalog search failed"))
            } else {
                Result.success(
                    SearchCatalogResults(
                        songs = songs,
                        artists = artists,
                        albums = albums,
                        playlists = playlists
                    )
                )
            }
        }
    }

    suspend fun findBestTrackMatch(
        title: String,
        artist: String = ""
    ): OnlineTrack? {
        val query = listOf(title, artist)
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
            .joinToString(" ")
            .trim()
        if (query.isBlank()) return null

        val results = searchSongs(query, limit = 8).getOrNull().orEmpty()
        if (results.isEmpty()) return null

        val normTitle = title.trim().lowercase()
        val normArtist = artist.trim().lowercase()
        return results.maxByOrNull { candidate ->
            var score = 0
            val cTitle = candidate.title.trim().lowercase()
            val cArtist = candidate.artists.trim().lowercase()
            if (cTitle == normTitle) score += 10
            else if (cTitle.contains(normTitle) || normTitle.contains(cTitle)) score += 5
            if (normArtist.isNotBlank() && !normArtist.equals("unknown artist", ignoreCase = true)) {
                if (cArtist == normArtist) score += 10
                else if (cArtist.contains(normArtist) || normArtist.contains(cArtist)) score += 5
            }
            score
        } ?: results.first()
    }

    suspend fun searchArtists(
        query: String,
        source: String = DEFAULT_SOURCE
    ): List<AfterLifeArtistRow> = withContext(Dispatchers.IO) {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return@withContext emptyList()
        runCatching {
            service.searchArtists(query = cleaned, source = source).results
        }.onFailure { e ->
            Log.w(TAG, "Afterlife API artist search failed for '$cleaned': ${e.message}")
        }.getOrDefault(emptyList())
    }

    /**
     * Fetches a complete, rich Artist Page payload: high-res cover portrait, genres,
     * best songs, discography (albums + singles/EPs), biography, and similar artists.
     */
    suspend fun fetchFullArtistProfile(
        artistName: String,
        forceRefresh: Boolean = false
    ): ArtistProfileData = withContext(Dispatchers.IO) {
        val cleaned = artistName.trim()
        val cacheKey = normalizeArtistName(cleaned)
        if (!forceRefresh && cacheKey.isNotBlank()) {
            getArtistProfileFromCache(cacheKey)?.let { return@withContext it }
        }

        coroutineScope {
            val artistSearchDeferred = async { searchArtists(cleaned) }
            val songsDeferred = async { searchSongs(cleaned, limit = 30).getOrDefault(emptyList()) }
            val bioDeferred = async { fetchArtistBio(cleaned) }

            val artistRows = artistSearchDeferred.await()
            val matchedArtist = pickBestArtistRow(cleaned, artistRows)
            val profileUrl = matchedArtist?.profileUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
            val genres = matchedArtist?.genres
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() && !it.equals("Music", ignoreCase = true) }
                ?.distinct()
                .orEmpty()

            // Discography (real full albums + singles from /api/v1/discography, fallback to album search)
            val discographyDeferred = async {
                if (!profileUrl.isNullOrBlank()) {
                    runCatching { service.getDiscography(profileUrl) }.getOrNull()
                } else {
                    null
                }
            }
            val fallbackAlbumsDeferred = async {
                if (profileUrl.isNullOrBlank()) searchAlbums(cleaned, limit = 20) else emptyList()
            }

            val rawSongs = songsDeferred.await()
            val discography = discographyDeferred.await()
            val fallbackAlbums = fallbackAlbumsDeferred.await()

            val resolvedName = discography?.artistName?.takeIf { it.isNotBlank() }
                ?: matchedArtist?.name?.takeIf { it.isNotBlank() }
                ?: cleaned

            val heroImageUrl = normalizeArtworkUrl(
                discography?.artworkUrl ?: matchedArtist?.artworkUrl,
                targetSize = 800
            ) ?: rawSongs.firstOrNull { isSongByArtist(it, resolvedName) }?.coverUrl

            // Rank & deduplicate Best Songs genuinely belonging to this artist
            val topSongs = rawSongs
                .filter { isSongByArtist(it, resolvedName) || isSongByArtist(it, cleaned) }
                .ifEmpty { rawSongs }
                .sortedByDescending { artistSongRelevance(it, resolvedName) }
                .distinctBy { normalizeTitleKey(it.title) }
                .take(15)

            // Map & partition discography into Albums vs Singles & EPs
            val rawAlbumList: List<OnlineAlbum> = if (discography != null && discography.albums.isNotEmpty()) {
                discography.albums.mapNotNull { item ->
                    val name = item.name?.trim().orEmpty()
                    val url = item.url?.trim().orEmpty()
                    if (name.isBlank() || url.isBlank()) return@mapNotNull null
                    val count = item.trackCount ?: 0
                    val type = inferReleaseType(title = name, apiType = item.type, trackCount = count)
                    OnlineAlbum(
                        id = item.id?.trim().takeIf { !it.isNullOrBlank() } ?: url.hashCode().toString(),
                        title = name,
                        artist = resolvedName,
                        type = type,
                        year = item.year,
                        trackCount = count,
                        artworkUrl = normalizeArtworkUrl(item.artworkUrl, targetSize = 500),
                        albumUrl = url
                    )
                }
            } else {
                fallbackAlbums.filter { album ->
                    val a = normalizeArtistName(album.artist)
                    val target = normalizeArtistName(resolvedName)
                    a.isBlank() || a.contains(target) || target.contains(a)
                }.ifEmpty { fallbackAlbums }
            }

            val dedupedReleases = rawAlbumList
                .distinctBy { "${normalizeTitleKey(it.title)}|${it.year ?: 0}" }
                .sortedWith(
                    compareByDescending<OnlineAlbum> { it.year ?: 0 }
                        .thenByDescending { it.trackCount }
                )

            val albums = dedupedReleases.filter { it.type == "album" }
            val singles = dedupedReleases.filter { it.type != "album" }

            val years = dedupedReleases.mapNotNull { it.year }.filter { it in 1920..2035 }
            val careerSpan = when {
                years.isEmpty() -> null
                years.min() == years.max() -> "${years.min()}"
                else -> "${years.min()} – ${years.max()}"
            }

            // Build Similar Artists from collaborators + genre peers via Afterlife API
            val similarDeferred = async {
                fetchSimilarArtists(
                    artistName = resolvedName,
                    genres = genres,
                    topSongs = topSongs
                )
            }

            val bio = bioDeferred.await()
            val similarArtists = similarDeferred.await()

            val profile = ArtistProfileData(
                name = resolvedName,
                artistId = discography?.artistId ?: matchedArtist?.artistId,
                heroImageUrl = heroImageUrl,
                genres = genres,
                profileUrl = profileUrl,
                topSongs = topSongs,
                albums = albums,
                singles = singles,
                similarArtists = similarArtists,
                bio = bio,
                careerSpan = careerSpan
            )

            if (cacheKey.isNotBlank()) {
                putArtistProfileInCache(cacheKey, profile)
            }
            profile
        }
    }

    /**
     * Fetches all tracks inside an album so users can stream or download any song from an album
     * directly from the Artist Page.
     */
    suspend fun getAlbumTracks(album: OnlineAlbum): Result<List<OnlineTrack>> = withContext(Dispatchers.IO) {
        getAlbumTracksFromCache(album.albumUrl)?.let { return@withContext Result.success(it) }

        try {
            val response = service.getTrackMetadata(url = album.albumUrl, fetchLyrics = false)
            val fallbackCover = normalizeArtworkUrl(response.coverArtUrl, targetSize = 800) ?: album.artworkUrl
            val tracks = response.tracks.mapIndexedNotNull { idx, item ->
                val title = item.title?.trim().orEmpty()
                if (title.isBlank()) return@mapIndexedNotNull null
                val appleId = item.appleMusicId?.trim()?.takeIf { it.isNotBlank() }
                val trackUrl = when {
                    appleId != null && album.albumUrl.contains("music.apple.com", ignoreCase = true) -> {
                        val base = album.albumUrl.substringBefore("?")
                        "$base?i=$appleId"
                    }
                    !item.spotifyUrl.isNullOrBlank() -> item.spotifyUrl
                    else -> album.albumUrl
                }
                val artistStr = item.artistString?.trim()?.takeIf { it.isNotBlank() }
                    ?: item.artists?.filter { it.isNotBlank() }?.joinToString(", ")?.takeIf { it.isNotBlank() }
                    ?: album.artist
                OnlineTrack(
                    id = appleId ?: item.spotifyId ?: "${album.id}_${idx + 1}",
                    title = title,
                    artists = artistStr,
                    albumName = item.album?.trim()?.takeIf { it.isNotBlank() } ?: album.title,
                    releaseYear = item.releaseYear?.toString() ?: album.year?.toString().orEmpty(),
                    durationMs = item.durationMs ?: 0L,
                    explicit = item.isExplicit == true,
                    coverUrl = normalizeArtworkUrl(item.artworkUrl, targetSize = 800) ?: fallbackCover,
                    trackUrl = trackUrl,
                    source = DEFAULT_SOURCE
                )
            }
            if (tracks.isNotEmpty()) {
                putAlbumTracksInCache(album.albumUrl, tracks)
            }
            Result.success(tracks)
        } catch (e: Exception) {
            Log.e(TAG, "Failed fetching album tracks for '${album.title}': ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun getTrackMetadata(
        trackUrl: String,
        fetchLyrics: Boolean = true
    ): OnlineTrackDetails? = withContext(Dispatchers.IO) {
        if (trackUrl.isBlank()) return@withContext null
        runCatching {
            val response = service.getTrackMetadata(url = trackUrl, fetchLyrics = fetchLyrics)
            val first = response.tracks.firstOrNull()
            val rawCover = first?.artworkUrl ?: response.coverArtUrl
            val lyrics = first?.syncedLyrics?.takeIf { it.isNotBlank() }
                ?: first?.lyrics?.takeIf { it.isNotBlank() }
            OnlineTrackDetails(
                title = first?.title?.trim()?.takeIf { it.isNotBlank() },
                artist = first?.artistString?.trim()?.takeIf { it.isNotBlank() }
                    ?: first?.artists?.filter { it.isNotBlank() }?.joinToString(", ")?.takeIf { it.isNotBlank() },
                album = first?.album?.trim()?.takeIf { it.isNotBlank() },
                releaseYear = first?.releaseYear?.toString(),
                durationMs = first?.durationMs ?: 0L,
                coverUrl = normalizeArtworkUrl(rawCover, targetSize = 600),
                lyrics = lyrics
            )
        }.onFailure { e ->
            Log.w(TAG, "Afterlife API metadata lookup failed for '$trackUrl': ${e.message}")
        }.getOrNull()
    }

    /**
     * Builds the direct audio stream & download endpoint URL for a track.
     * Supports HTTP 206 Partial Content (Accept-Ranges: bytes) for immediate ExoPlayer streaming
     * and scrubbing without downloading the entire file first.
     *
     * Defaults to faststart `m4a` with server-side lyrics & album enrichment disabled so the
     * backend skips extra upstream roundtrips (the app already handles metadata & synced lyrics).
     */
    fun buildAudioEndpointUrl(
        trackUrl: String,
        format: String = "m4a",
        fetchLyrics: Boolean = false,
        enrichAlbumData: Boolean = false
    ): String {
        val normalizedFormat = format.trim().lowercase().ifBlank { "m4a" }
        return "${BASE_URL}api/v1/track/download"
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("url", trackUrl)
            .addQueryParameter("format", normalizedFormat)
            .addQueryParameter("fetch_lyrics", fetchLyrics.toString())
            .addQueryParameter("enrich_album_data", enrichAlbumData.toString())
            .build()
            .toString()
    }

    @OptIn(ExperimentalCoilApi::class)
    suspend fun downloadCoverArtToLocal(coverUrl: String?, cacheKey: String): String? =
        withContext(Dispatchers.IO) {
            if (coverUrl.isNullOrBlank()) return@withContext null
            try {
                // 1. Primary path: reuse or atomically upgrade to 800px MASTER inside Persistent Artwork Vault
                //    (zero repeat HTTP call if already MASTER, and pins the cover in Bucket A).
                val vaultBytes = artworkVaultCoordinator?.getOrFetchMasterBytes(
                    coverUrl = coverUrl,
                    assetKind = ArtworkAssetKind.COVER,
                    pinInLibrary = true
                )
                if (vaultBytes != null && vaultBytes.isNotEmpty()) {
                    metadataParser.saveCoverBytes(vaultBytes, key = cacheKey)?.let { saved ->
                        return@withContext saved
                    }
                }

                val safeUrl = normalizeArtworkUrl(coverUrl, targetSize = 800) ?: return@withContext null

                // 2. Fallback for standalone unit-test instances without a Vault coordinator
                val cachedBytes = readBytesFromCoilDiskCache(
                    candidateKeys = listOf(safeUrl, coverUrl.trim()).distinct()
                )
                if (cachedBytes != null && cachedBytes.isNotEmpty()) {
                    metadataParser.saveCoverBytes(cachedBytes, key = cacheKey)?.let { saved ->
                        return@withContext saved
                    }
                }

                val request = Request.Builder()
                    .url(safeUrl)
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build()
                coverOkHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val bytes = response.body?.bytes() ?: return@withContext null
                    if (bytes.isEmpty()) return@withContext null
                    metadataParser.saveCoverBytes(bytes, key = cacheKey)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed downloading cover art: ${e.message}")
                null
            }
        }

    @OptIn(ExperimentalCoilApi::class)
    private fun readBytesFromCoilDiskCache(candidateKeys: List<String>): ByteArray? {
        val diskCache = appContext?.imageLoader?.diskCache ?: return null
        for (key in candidateKeys) {
            if (key.isBlank()) continue
            val bytes = runCatching {
                diskCache.openSnapshot(key)?.use { snapshot ->
                    snapshot.data.toFile().takeIf { it.exists() && it.length() > 0L }?.readBytes()
                }
            }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                return bytes
            }
        }
        return null
    }

    // --- Similar Artists & Artist Biography Helpers ---

    /**
     * Fast related-artists lookup for live onboarding neighborhood morphing and cold-start discovery.
     * Skips Wikipedia biography and discography calls so nearby artist bubbles update rapidly.
     */
    suspend fun fetchRelatedArtistsForOnboarding(artistName: String): List<SimilarArtistItem> =
        withContext(Dispatchers.IO) {
            val cleaned = artistName.trim()
            if (cleaned.isBlank()) return@withContext emptyList()
            val cacheKey = normalizeArtistName(cleaned)
            getArtistProfileFromCache(cacheKey)?.similarArtists?.takeIf { it.isNotEmpty() }?.let {
                return@withContext it
            }

            coroutineScope {
                val artistDeferred = async { searchArtists(cleaned) }
                val songsDeferred = async { searchSongs(cleaned, limit = 16).getOrDefault(emptyList()) }

                val artistRows = artistDeferred.await()
                val matched = pickBestArtistRow(cleaned, artistRows)
                val resolvedName = matched?.name?.takeIf { it.isNotBlank() } ?: cleaned
                val genres = matched?.genres
                    ?.map { it.trim() }
                    ?.filter { it.isNotBlank() && !it.equals("Music", ignoreCase = true) }
                    ?.distinct()
                    .orEmpty()
                val songs = songsDeferred.await()

                val related = fetchSimilarArtists(
                    artistName = resolvedName,
                    genres = genres,
                    topSongs = songs
                )
                if (related.isNotEmpty()) {
                    related
                } else {
                    // Fallback to other artists returned by the search query itself
                    val selfNorm = normalizeArtistName(resolvedName)
                    artistRows.mapNotNull { row ->
                        val name = row.name?.trim().orEmpty()
                        val norm = normalizeArtistName(name)
                        if (name.isBlank() || norm == selfNorm) return@mapNotNull null
                        val art = normalizeArtworkUrl(row.artworkUrl, targetSize = 400) ?: return@mapNotNull null
                        SimilarArtistItem(
                            id = row.artistId ?: name.hashCode().toString(),
                            name = name,
                            artworkUrl = art,
                            primaryGenre = row.genres?.firstOrNull {
                                it.isNotBlank() && !it.equals("Music", ignoreCase = true)
                            },
                            profileUrl = row.profileUrl
                        )
                    }.distinctBy { normalizeArtistName(it.name) }.take(10)
                }
            }
        }

    private suspend fun fetchSimilarArtists(
        artistName: String,
        genres: List<String>,
        topSongs: List<OnlineTrack>
    ): List<SimilarArtistItem> = coroutineScope {
        val selfNorm = normalizeArtistName(artistName)
        val result = mutableListOf<SimilarArtistItem>()
        val seen = mutableSetOf(selfNorm)

        // 1. Collaborators found in the artist's top songs (e.g. "The Weeknd & ROSALÍA", "feat. Daft Punk")
        val collaboratorNames = topSongs
            .flatMap { splitArtistCredits(it.artists) }
            .filter {
                val n = normalizeArtistName(it)
                n.isNotBlank() && n != selfNorm && !n.contains(selfNorm)
            }
            .distinctBy { normalizeArtistName(it) }
            .take(4)

        val collaboratorDeferreds = collaboratorNames.map { collab ->
            async {
                val rows = searchArtists(collab)
                pickBestArtistRow(collab, rows)
            }
        }

        // 2. Genre peers via Afterlife API /api/v1/artists/search?q=<genre>
        val genreQuery = genres.firstOrNull()?.takeIf { it.isNotBlank() }
        val genreDeferred = async {
            if (genreQuery != null) searchArtists(genreQuery) else emptyList()
        }

        val candidates = collaboratorDeferreds.mapNotNull { it.await() } + genreDeferred.await()

        for (row in candidates) {
            val name = row.name?.trim().orEmpty()
            val norm = normalizeArtistName(name)
            if (name.isBlank() || norm.isBlank() || norm in seen) continue
            val artwork = normalizeArtworkUrl(row.artworkUrl, targetSize = 400) ?: continue
            seen.add(norm)
            result.add(
                SimilarArtistItem(
                    id = row.artistId ?: name.hashCode().toString(),
                    name = name,
                    artworkUrl = artwork,
                    primaryGenre = row.genres?.firstOrNull {
                        it.isNotBlank() && !it.equals("Music", ignoreCase = true)
                    },
                    profileUrl = row.profileUrl
                )
            )
            if (result.size >= 12) break
        }
        result
    }

    private val artistBioCache = java.util.concurrent.ConcurrentHashMap<String, ArtistBio>()
    private val artistBioMissing = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    suspend fun fetchArtistSpotlightBio(artistName: String): ArtistBio? = withContext(Dispatchers.IO) {
        val norm = normalizeArtistName(artistName)
        if (norm.isBlank()) return@withContext null
        artistBioCache[norm]?.let { return@withContext it }
        if (norm in artistBioMissing) return@withContext null
        val fetched = fetchArtistBio(artistName.trim())
        if (fetched != null) {
            artistBioCache[norm] = fetched
        } else {
            artistBioMissing.add(norm)
        }
        fetched
    }

    private fun fetchArtistBio(artistName: String): ArtistBio? {
        val direct = queryWikipediaSummary(artistName)
        if (direct != null && isMusicRelatedBio(direct)) {
            return direct
        }
        // Smart music disambiguation fallback (e.g. "Future" -> "Future (rapper)", "Prince" -> "Prince (musician)")
        val candidateTitle = searchWikipediaMusicTitle(artistName)
        if (!candidateTitle.isNullOrBlank()) {
            val resolved = queryWikipediaSummary(candidateTitle)
            if (resolved != null && isMusicRelatedBio(resolved)) {
                return resolved
            }
        }
        return direct
    }

    private fun queryWikipediaSummary(title: String): ArtistBio? {
        return runCatching {
            val encoded = URLEncoder.encode(title.trim().replace(' ', '_'), "UTF-8")
                .replace("+", "%20")
            val req = Request.Builder()
                .url("https://en.wikipedia.org/api/rest_v1/page/summary/$encoded")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                val json = JSONObject(body)
                if (json.optString("type").equals("disambiguation", ignoreCase = true)) {
                    return@use null
                }
                val extract = json.optString("extract").trim()
                if (extract.length < 40) return@use null
                val desc = json.optString("description").trim().takeIf { it.isNotBlank() }
                ArtistBio(summary = extract, tagline = desc)
            }
        }.getOrNull()
    }

    private fun searchWikipediaMusicTitle(artistName: String): String? {
        return runCatching {
            val q = URLEncoder.encode("$artistName musician singer rapper band", "UTF-8")
            val req = Request.Builder()
                .url("https://en.wikipedia.org/w/api.php?action=opensearch&search=$q&limit=4&namespace=0&format=json")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val arr = JSONArray(body)
                val titles = arr.optJSONArray(1) ?: return@use null
                val normTarget = normalizeArtistName(artistName)
                for (i in 0 until titles.length()) {
                    val t = titles.optString(i).trim()
                    if (t.isNotBlank() && normalizeArtistName(t.substringBefore('(')) == normTarget) {
                        return@use t
                    }
                }
                titles.optString(0).takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun isMusicRelatedBio(bio: ArtistBio): Boolean {
        val hay = "${bio.tagline.orEmpty()} ${bio.summary}".lowercase()
        return MUSIC_BIO_KEYWORDS.any { hay.contains(it) }
    }

    private fun pickBestArtistRow(artistName: String, rows: List<AfterLifeArtistRow>): AfterLifeArtistRow? {
        val query = normalizeArtistName(artistName)
        if (query.isBlank() || rows.isEmpty()) return rows.firstOrNull()
        return rows.maxByOrNull { row ->
            val norm = normalizeArtistName(row.name.orEmpty())
            var score = 0.0
            if (norm == query) score += 100.0
            else if (norm.startsWith(query) || query.startsWith(norm)) score += 60.0
            else {
                val qTokens = query.split(' ').filter { it.isNotBlank() }.toSet()
                val cTokens = norm.split(' ').filter { it.isNotBlank() }.toSet()
                val overlap = qTokens.intersect(cTokens).size
                if (overlap > 0) {
                    score += 40.0 * (overlap.toDouble() / max(qTokens.size, cTokens.size))
                }
            }
            if (!row.artworkUrl.isNullOrBlank()) score += 25.0
            if (!row.profileUrl.isNullOrBlank()) score += 10.0
            score += (row.matchScore ?: 0.0) * 10.0
            score
        }
    }

    private fun isSongByArtist(song: OnlineTrack, artistName: String): Boolean {
        val target = normalizeArtistName(artistName)
        val songArtist = normalizeArtistName(song.artists)
        if (target.isBlank() || songArtist.isBlank()) return false
        if (songArtist == target) return true
        val credits = splitArtistCredits(song.artists).map { normalizeArtistName(it) }
        return target in credits || songArtist.contains(target)
    }

    private fun artistSongRelevance(song: OnlineTrack, artistName: String): Int {
        val target = normalizeArtistName(artistName)
        val songArtist = normalizeArtistName(song.artists)
        var score = 0
        if (songArtist == target) score += 20
        else if (songArtist.startsWith(target)) score += 14
        else if (songArtist.contains(target)) score += 8
        val lowerTitle = song.title.lowercase()
        if (!lowerTitle.contains("karaoke") && !lowerTitle.contains("instrumental") && !lowerTitle.contains("tribute")) {
            score += 10
        }
        if (!lowerTitle.contains("remix") && !lowerTitle.contains("sped up") && !lowerTitle.contains("slowed")) {
            score += 5
        }
        return score
    }

    private fun splitArtistCredits(raw: String): List<String> {
        return raw.split(Regex("""\s*(?:,|&|feat\.?|ft\.?|featuring|with|x)\s+""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    private fun inferReleaseType(title: String, apiType: String?, trackCount: Int): String {
        val lowerTitle = title.lowercase()
        val lowerType = apiType?.lowercase().orEmpty()
        return when {
            lowerTitle.endsWith("- single") || lowerType == "single" -> "single"
            lowerTitle.endsWith("- ep") || lowerType == "ep" -> "ep"
            trackCount in 1..3 -> "single"
            trackCount in 4..6 -> "ep"
            else -> "album"
        }
    }

    private fun normalizeArtistName(raw: String): String {
        return raw.lowercase()
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .removePrefix("the ")
            .trim()
    }

    private fun normalizeTitleKey(raw: String): String {
        return raw.lowercase()
            .replace(Regex("""\s*[\(\[](?:feat\.?|ft\.?|deluxe|remaster|explicit|clean)[^)\]]*[\)\]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    companion object {
        private const val TAG = "AfterLifeApiRepository"
        const val BASE_URL = "https://tubelens-neon.vercel.app/afterlife/"
        const val DEFAULT_SOURCE = "apple"
        const val USER_AGENT = "AfterLifePlayer/1.0 (Android)"

        private val MZSTATIC_DIM_REGEX =
            Regex("""/\d{2,4}x\d{2,4}(bb|cc|sr)?\.(jpg|jpeg|png|webp)$""", RegexOption.IGNORE_CASE)

        private val MUSIC_BIO_KEYWORDS = listOf(
            "singer", "rapper", "musician", "songwriter", "band", "record producer",
            "composer", "vocalist", "dj", "hip hop", "r&b", "rock", "pop", "album",
            "discography", "recording artist", "duo", "group", "music"
        )

        /**
         * Clamps oversized Apple/mzstatic artwork URLs (e.g. 3000x3000bb.jpg) to a crisp,
         * memory-friendly square resolution so low-RAM phones never thrash decoding huge covers.
         */
        fun normalizeArtworkUrl(raw: String?, targetSize: Int = 600): String? {
            val cleaned = raw?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
            val https = cleaned.replaceFirst("http://", "https://", ignoreCase = true)
            return if (MZSTATIC_DIM_REGEX.containsMatchIn(https)) {
                https.replace(MZSTATIC_DIM_REGEX, "/${targetSize}x${targetSize}bb.jpg")
            } else {
                https
            }
        }
    }
}
