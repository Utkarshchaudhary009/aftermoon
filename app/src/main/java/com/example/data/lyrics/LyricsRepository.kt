package com.example.data.lyrics

import android.util.Log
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
 * Used automatically during song downloads and on-demand from the Now Playing lyrics panel.
 */
class LyricsRepository(
    private val okHttpClient: OkHttpClient
) {

    suspend fun fetchBestLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0L
    ): FetchedLyricsResult? = withContext(Dispatchers.IO) {
        val cleanTitle = cleanQuerySegment(title)
        val cleanArtist = cleanQuerySegment(artist)
        if (cleanTitle.isBlank()) return@withContext null

        val durationSec = (durationMs / 1000L).takeIf { it > 0L }

        // Tier 1: Exact metadata match on LRCLIB /api/get
        if (cleanArtist.isNotBlank() && !cleanArtist.equals("Unknown Artist", ignoreCase = true)) {
            val exact = runCatching {
                queryLrcLibExact(
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = cleanQuerySegment(album),
                    durationSec = durationSec
                )
            }.getOrNull()
            if (exact != null) return@withContext exact
        }

        // Tier 2: Flexible search on LRCLIB /api/search
        val searchQuery = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
            .joinToString(" ")
        runCatching {
            queryLrcLibSearch(
                query = searchQuery,
                expectedDurationSec = durationSec
            )
        }.onFailure { err ->
            Log.w(TAG, "LRCLIB search failed for '$searchQuery': ${err.message}")
        }.getOrNull()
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
        expectedDurationSec: Long?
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

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val bodyStr = response.body?.string().orEmpty()
            if (bodyStr.isBlank()) return null
            val array = JSONArray(bodyStr)
            if (array.length() == 0) return null

            var bestResult: FetchedLyricsResult? = null
            var bestScore = Int.MIN_VALUE

            for (i in 0 until array.length().coerceAtMost(12)) {
                val obj = array.optJSONObject(i) ?: continue
                val extracted = extractFromLrcLibObject(obj) ?: continue
                var score = if (extracted.isSynced) 100 else 30

                if (expectedDurationSec != null) {
                    val candDur = obj.optDouble("duration", -1.0).toLong()
                    if (candDur > 0L) {
                        val diff = abs(candDur - expectedDurationSec)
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

    private fun cleanQuerySegment(raw: String): String =
        raw.replace(Regex("""\s*[\(\[](?:feat\.?|ft\.?|official\s*(?:audio|video|lyric\s*video)?|lyrics?|hd|hq|remastered[^)\]]*)[\)\]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    companion object {
        private const val TAG = "LyricsRepository"
        private const val USER_AGENT = "AfterLifePlayer/1.0 (Android)"
        private const val MAX_LYRICS_CHARS = 64_000
    }
}
