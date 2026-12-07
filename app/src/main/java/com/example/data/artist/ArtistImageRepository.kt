package com.example.data.artist

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

data class ArtistImageInfo(
    val imageUrl: String?,
    val albumCount: Int = 0,
    val fanCount: Int = 0,
    val deezerLink: String? = null
)

/**
 * Keyless artist portrait lookup backed by the public Deezer API (https://api.deezer.com).
 *
 * Deezer's artist search returns square artist photos at multiple resolutions and requires no
 * API key, login, backend proxy, or Spotify account. Results are cached in-memory so scrolling
 * the artist grid only resolves each name once per app session.
 */
class ArtistImageRepository(
    private val okHttpClient: OkHttpClient
) {

    private val cache = ConcurrentHashMap<String, ArtistImageInfo>()

    suspend fun lookup(artistName: String): ArtistImageInfo? = withContext(Dispatchers.IO) {
        val cleaned = artistName.trim()
        if (cleaned.isBlank() || cleaned.equals("Unknown Artist", ignoreCase = true)) {
            return@withContext null
        }
        val cacheKey = normalizeName(cleaned)
        if (cacheKey.isBlank()) return@withContext null

        cache[cacheKey]?.let { cached ->
            return@withContext cached.takeIf { it.imageUrl != null }
        }

        val fetched = runCatching { queryDeezer(cleaned) }
            .onFailure { error ->
                Log.w(TAG, "Deezer artist lookup failed for '$cleaned': ${error.message}")
            }
            .getOrNull()

        // Cache misses too, so we do not hammer the API for artists Deezer cannot match.
        cache[cacheKey] = fetched ?: ArtistImageInfo(imageUrl = null)
        return@withContext fetched
    }

    private fun queryDeezer(artistName: String): ArtistImageInfo? {
        val url = "https://api.deezer.com/search/artist".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("q", artistName)
            ?.addQueryParameter("limit", "5")
            ?.build()
            ?: return null

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return null

            val root = JSONObject(body)
            if (root.has("error")) return null
            val data = root.optJSONArray("data") ?: return null
            val match = pickConfidentMatch(artistName, data) ?: return null

            val imageUrl = firstHttpsUrl(
                match.optString("picture_xl"),
                match.optString("picture_big"),
                match.optString("picture_medium")
            ) ?: return null

            return ArtistImageInfo(
                imageUrl = imageUrl,
                albumCount = match.optInt("nb_album", 0),
                fanCount = match.optInt("nb_fan", 0),
                deezerLink = match.optString("link").takeIf { it.startsWith("https://") }
            )
        }
    }

    private fun pickConfidentMatch(artistName: String, data: JSONArray): JSONObject? {
        val query = normalizeName(artistName)
        if (query.isBlank()) return null

        var best: JSONObject? = null
        var bestScore = 0

        for (i in 0 until data.length().coerceAtMost(8)) {
            val candidate = data.optJSONObject(i) ?: continue
            val candidateName = candidate.optString("name")
            val normalized = normalizeName(candidateName)
            if (!isConfidentMatch(query, normalized)) continue

            val score = when {
                query == normalized -> 100_000
                normalized.startsWith(query) || query.startsWith(normalized) -> 50_000
                else -> 10_000
            } + candidate.optInt("nb_fan", 0).coerceAtMost(9_999)

            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
    }

    private fun isConfidentMatch(query: String, candidate: String): Boolean {
        if (query.isBlank() || candidate.isBlank()) return false
        if (query == candidate) return true

        val queryTokens = query.split(' ').filter { it.isNotBlank() }.toSet()
        val candidateTokens = candidate.split(' ').filter { it.isNotBlank() }.toSet()
        if (queryTokens.isEmpty() || candidateTokens.isEmpty()) return false

        if (queryTokens.all { it in candidateTokens } || candidateTokens.all { it in queryTokens }) {
            return true
        }

        val shared = queryTokens.intersect(candidateTokens).size
        return shared.toDouble() / max(queryTokens.size, candidateTokens.size) >= 0.66
    }

    private fun normalizeName(raw: String): String {
        var value = raw.lowercase().trim()
        value = value.replace(
            Regex("""\s*[\(\[](?:feat\.?|ft\.?|featuring|with)[^)\]]*[\)\]]""", RegexOption.IGNORE_CASE),
            " "
        )
        value = value.replace(
            Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE),
            " "
        )
        value = value.replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        value = value.replace(Regex("""\s+"""), " ").trim()
        value = value.removePrefix("the ").trim()
        return value
    }

    private fun firstHttpsUrl(vararg candidates: String): String? =
        candidates.firstOrNull { it.startsWith("https://", ignoreCase = true) && it.length > "https://".length }

    companion object {
        private const val TAG = "ArtistImageRepository"
        private const val USER_AGENT = "AfterLifePlayer/1.0 (Android)"
    }
}
