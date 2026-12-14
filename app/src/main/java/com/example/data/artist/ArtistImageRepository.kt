package com.example.data.artist

import android.util.Log
import android.util.LruCache
import com.example.data.api.AfterLifeApiRepository
import com.example.data.api.AfterLifeArtistRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

import com.example.util.MemoryBudget
import com.example.util.MemoryBudgetProvider

data class ArtistImageInfo(
    val imageUrl: String?,
    val genres: List<String> = emptyList(),
    val profileUrl: String? = null
)

/**
 * Artist portrait lookup backed exclusively by the Afterlife OpenAPI backend
 * (`/api/v1/artists/search`). Results and misses are cached in-memory per session.
 */
class ArtistImageRepository(
    private val apiRepository: AfterLifeApiRepository,
    memoryBudget: MemoryBudget = MemoryBudgetProvider.active
) {
    private val cache = LruCache<String, ArtistImageInfo>(
        memoryBudget.artistAvatarCacheCapacity.coerceAtLeast(120)
    )

    fun clearMemoryCache() {
        synchronized(cache) { cache.evictAll() }
    }

    internal fun maxCacheSize(): Int = synchronized(cache) { cache.maxSize() }

    suspend fun lookup(artistName: String): ArtistImageInfo? = withContext(Dispatchers.IO) {
        val cleaned = artistName.trim()
        if (cleaned.isBlank() || cleaned.equals("Unknown Artist", ignoreCase = true)) {
            return@withContext null
        }
        val cacheKey = normalizeName(cleaned)
        if (cacheKey.isBlank()) return@withContext null

        synchronized(cache) { cache.get(cacheKey) }?.let { cached ->
            return@withContext cached.takeIf { it.imageUrl != null }
        }

        val fetched = runCatching { queryAfterLifeApi(cleaned) }
            .onFailure { error ->
                Log.w(TAG, "Artist lookup failed for '$cleaned': ${error.message}")
            }
            .getOrNull()

        synchronized(cache) {
            cache.put(cacheKey, fetched ?: ArtistImageInfo(imageUrl = null))
        }
        return@withContext fetched
    }

    private suspend fun queryAfterLifeApi(artistName: String): ArtistImageInfo? {
        val rows = apiRepository.searchArtists(artistName)
        if (rows.isEmpty()) return null
        val match = pickConfidentMatch(artistName, rows) ?: return null
        val imageUrl = AfterLifeApiRepository.normalizeArtworkUrl(match.artworkUrl, targetSize = 400)
            ?: return null

        return ArtistImageInfo(
            imageUrl = imageUrl,
            genres = match.genres.orEmpty(),
            profileUrl = match.profileUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
        )
    }

    private fun pickConfidentMatch(artistName: String, rows: List<AfterLifeArtistRow>): AfterLifeArtistRow? {
        val query = normalizeName(artistName)
        if (query.isBlank()) return null

        var best: AfterLifeArtistRow? = null
        var bestScore = -1.0

        for (candidate in rows.take(10)) {
            val artwork = candidate.artworkUrl?.trim()
            if (artwork.isNullOrBlank()) continue
            val candidateName = candidate.name?.trim().orEmpty()
            val normalized = normalizeName(candidateName)
            if (!isConfidentMatch(query, normalized)) continue

            val nameScore = when {
                query == normalized -> 100.0
                normalized.startsWith(query) || query.startsWith(normalized) -> 60.0
                else -> 25.0
            }
            val score = nameScore + (candidate.matchScore ?: 0.0) * 10.0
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

    companion object {
        private const val TAG = "ArtistImageRepository"
    }
}
