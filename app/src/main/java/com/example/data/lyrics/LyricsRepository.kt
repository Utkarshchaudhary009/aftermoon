package com.example.data.lyrics

import android.util.Log
import android.util.LruCache
import com.example.util.MemoryBudget
import com.example.util.MemoryBudgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

data class FetchedLyricsResult(
    val lyrics: String,
    val isSynced: Boolean,
    val source: String
)

/**
 * Keyless synced-lyrics fetcher backed by the open LRCLIB API (https://lrclib.net).
 * Used automatically during song downloads, predictive next-track preloading, and on-demand
 * from the Now Playing lyrics panel. Backed by an adaptive in-memory LRU cache (with brief
 * miss caching) so replays and preloaded transitions never stall on network lookups.
 */
class LyricsRepository(
    private val okHttpClient: OkHttpClient,
    memoryBudget: MemoryBudget = MemoryBudgetProvider.active,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class CachedLyricsEntry(
        val result: FetchedLyricsResult?,
        val cachedAtMs: Long
    )

    private val cache = LruCache<String, CachedLyricsEntry>(
        memoryBudget.lyricsCacheCapacity.coerceAtLeast(64)
    )

    fun clearMemoryCache() {
        synchronized(cache) { cache.evictAll() }
    }

    internal fun maxCacheSize(): Int = synchronized(cache) { cache.maxSize() }

    internal fun cacheSize(): Int = synchronized(cache) { cache.size() }

    internal fun putCachedLyrics(
        title: String,
        artist: String,
        result: FetchedLyricsResult?
    ) {
        val key = buildCacheKey(title, artist) ?: return
        synchronized(cache) {
            cache.put(key, CachedLyricsEntry(result = result, cachedAtMs = clockMs()))
        }
    }

    fun peekCachedLyrics(title: String, artist: String): FetchedLyricsResult? {
        val key = buildCacheKey(title, artist) ?: return null
        val entry = synchronized(cache) { cache.get(key) } ?: return null
        if (entry.result == null && clockMs() - entry.cachedAtMs > MISS_CACHE_TTL_MS) {
            synchronized(cache) { cache.remove(key) }
            return null
        }
        return entry.result
    }

    private fun buildCacheKey(title: String, artist: String): String? {
        val cleanTitle = cleanQuerySegment(title).lowercase()
        if (cleanTitle.isBlank()) return null
        val cleanArtist = cleanQuerySegment(artist).lowercase()
            .takeUnless { it == "unknown artist" }
            .orEmpty()
        return "$cleanTitle|$cleanArtist"
    }

    suspend fun fetchBestLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0L
    ): FetchedLyricsResult? = withContext(Dispatchers.IO) {
        val cleanTitle = cleanQuerySegment(title)
        val cleanArtist = cleanQuerySegment(artist)
        if (cleanTitle.isBlank()) return@withContext null

        val cacheKey = buildCacheKey(title, artist)
        if (cacheKey != null) {
            val cached = synchronized(cache) { cache.get(cacheKey) }
            if (cached != null) {
                if (cached.result != null) {
                    return@withContext cached.result
                }
                if (clockMs() - cached.cachedAtMs <= MISS_CACHE_TTL_MS) {
                    return@withContext null
                }
                synchronized(cache) { cache.remove(cacheKey) }
            }
        }

        val resolved = fetchBestLyricsUncached(
            cleanTitle = cleanTitle,
            cleanArtist = cleanArtist,
            album = album,
            durationMs = durationMs
        )
        if (cacheKey != null) {
            synchronized(cache) {
                cache.put(cacheKey, CachedLyricsEntry(result = resolved, cachedAtMs = clockMs()))
            }
        }
        resolved
    }

    private fun fetchBestLyricsUncached(
        cleanTitle: String,
        cleanArtist: String,
        album: String,
        durationMs: Long
    ): FetchedLyricsResult? {
        val durationSec = (durationMs / 1000L).takeIf { it > 0L }
        val hasValidArtist = cleanArtist.isNotBlank() &&
            !cleanArtist.equals("Unknown Artist", ignoreCase = true)
        val primaryArtist = if (hasValidArtist) extractPrimaryArtist(cleanArtist) else ""
        var plainFallback: FetchedLyricsResult? = null

        // Tier 1: Exact metadata match on LRCLIB /api/get
        if (hasValidArtist) {
            val exact = runCatching {
                queryLrcLibExact(
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = cleanQuerySegment(album),
                    durationSec = durationSec
                )
            }.getOrNull()
            if (exact != null) {
                if (exact.isSynced) return exact
                plainFallback = exact
            }
        }

        // Tier 2: Flexible search on LRCLIB /api/search with title + full artist
        val searchQuery = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
            .joinToString(" ")
        val searchResult = runCatching {
            queryLrcLibSearch(
                query = searchQuery,
                expectedDurationSec = durationSec,
                expectedArtist = primaryArtist
            )
        }.onFailure { err ->
            Log.w(TAG, "LRCLIB search failed for '$searchQuery': ${err.message}")
        }.getOrNull()
        if (searchResult != null) {
            if (searchResult.isSynced) return searchResult
            if (plainFallback == null) plainFallback = searchResult
        }

        // Tier 3: If artist has featured credits ("Artist A, Artist B"), retry with primary artist only
        if (primaryArtist.isNotBlank() && !primaryArtist.equals(cleanArtist, ignoreCase = true)) {
            val primaryQuery = "$cleanTitle $primaryArtist"
            val primaryResult = runCatching {
                queryLrcLibSearch(
                    query = primaryQuery,
                    expectedDurationSec = durationSec,
                    expectedArtist = primaryArtist
                )
            }.getOrNull()
            if (primaryResult != null) {
                if (primaryResult.isSynced) return primaryResult
                if (plainFallback == null) plainFallback = primaryResult
            }
        }

        // Tier 4: Title-only synced-only search with strict artist/duration match
        if (hasValidArtist) {
            val titleOnlyResult = runCatching {
                queryLrcLibSearch(
                    query = cleanTitle,
                    expectedDurationSec = durationSec,
                    expectedArtist = primaryArtist,
                    syncedOnly = true
                )
            }.getOrNull()
            if (titleOnlyResult != null && titleOnlyResult.isSynced) {
                return titleOnlyResult
            }
        }

        return plainFallback
    }

    private fun queryLrcLibExact(
        title: String,
        artist: String,
        album: String,
        durationSec: Long?
    ): FetchedLyricsResult? {
        val urlBuilder = HttpUrl.Builder()
            .scheme("https")
            .host("lrclib.net")
            .addPathSegments("api/get")
            .addQueryParameter("track_name", title)
            .addQueryParameter("artist_name", artist)
        if (album.isNotBlank() && !album.equals("Downloads", ignoreCase = true) && !album.equals("Local Audio", ignoreCase = true)) {
            urlBuilder.addQueryParameter("album_name", album)
        }
        if (durationSec != null) {
            urlBuilder.addQueryParameter("duration", durationSec.toString())
        }

        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val bodyStr = response.body?.string().orEmpty()
            if (bodyStr.isBlank()) return null
            val json = JSONObject(bodyStr)
            return extractFromLrcLibObject(json)
        }
    }

    private fun queryLrcLibSearch(
        query: String,
        expectedDurationSec: Long?,
        expectedArtist: String = "",
        syncedOnly: Boolean = false
    ): FetchedLyricsResult? {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("lrclib.net")
            .addPathSegments("api/search")
            .addQueryParameter("q", query)
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()

        val normExpectedArtist = expectedArtist.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val bodyStr = response.body?.string().orEmpty()
            if (bodyStr.isBlank()) return null
            val array = JSONArray(bodyStr)
            if (array.length() == 0) return null

            var bestResult: FetchedLyricsResult? = null
            var bestScore = Int.MIN_VALUE

            for (i in 0 until array.length().coerceAtMost(15)) {
                val obj = array.optJSONObject(i) ?: continue
                val extracted = extractFromLrcLibObject(obj) ?: continue
                if (syncedOnly && !extracted.isSynced) continue

                var score = if (extracted.isSynced) 120 else 30

                if (normExpectedArtist.isNotBlank()) {
                    val candArtist = obj.optString("artistName", "")
                        .lowercase()
                        .replace(Regex("[^a-z0-9]+"), " ")
                        .trim()
                    val artistMatches = candArtist == normExpectedArtist ||
                        candArtist.contains(normExpectedArtist) ||
                        normExpectedArtist.contains(candArtist)
                    if (artistMatches) {
                        score += 50
                    } else if (syncedOnly) {
                        // Avoid matching a completely unrelated artist on title-only lookup
                        continue
                    } else {
                        score -= 30
                    }
                }

                if (expectedDurationSec != null) {
                    val candDur = obj.optDouble("duration", -1.0).toLong()
                    if (candDur > 0L) {
                        val diff = abs(candDur - expectedDurationSec)
                        if (syncedOnly && diff > 15L) continue
                        score += when {
                            diff <= 3L -> 45
                            diff <= 10L -> 28
                            diff <= 20L -> 10
                            diff <= 45L -> -10
                            else -> -35
                        }
                    }
                }

                if (score > bestScore) {
                    bestScore = score
                    bestResult = extracted
                }
            }
            return bestResult
        }
    }

    private fun extractFromLrcLibObject(obj: JSONObject): FetchedLyricsResult? {
        val synced = obj.optString("syncedLyrics", "").trim()
        if (synced.isNotEmpty() && !synced.equals("null", ignoreCase = true)) {
            return FetchedLyricsResult(
                lyrics = synced.take(MAX_LYRICS_CHARS),
                isSynced = true,
                source = "LRCLIB (Synced)"
            )
        }
        val plain = obj.optString("plainLyrics", "").trim()
        if (plain.isNotEmpty() && !plain.equals("null", ignoreCase = true)) {
            return FetchedLyricsResult(
                lyrics = plain.take(MAX_LYRICS_CHARS),
                isSynced = false,
                source = "LRCLIB"
            )
        }
        return null
    }

    private fun extractPrimaryArtist(artist: String): String =
        artist.split(Regex("""\s*(?:,|&|feat\.?|ft\.?|featuring|with|x|×)\s+""", RegexOption.IGNORE_CASE))
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()

    private fun cleanQuerySegment(raw: String): String =
        raw.replace(Regex("""\s*[\(\[](?:feat\.?|ft\.?|official\s*(?:audio|video|lyric\s*video)?|lyrics?|hd|hq|remastered[^)\]]*)[\)\]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    companion object {
        private const val TAG = "LyricsRepository"
        private const val USER_AGENT = "AfterLifePlayer/1.0 (Android)"
        private const val MAX_LYRICS_CHARS = 64_000
        internal const val MISS_CACHE_TTL_MS = 10L * 60L * 1000L
    }
}
