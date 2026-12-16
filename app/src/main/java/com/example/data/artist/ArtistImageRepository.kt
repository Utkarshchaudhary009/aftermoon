package com.example.data.artist

import android.util.Log
import android.util.LruCache
import com.example.data.api.AfterLifeApiRepository
import com.example.data.api.AfterLifeArtistRow
import com.example.data.artwork.ArtworkUidResolver
import com.example.data.artwork.ArtworkVaultStore
import com.example.util.ArtistCreditParser
import com.example.util.MemoryBudget
import com.example.util.MemoryBudgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

data class ArtistImageInfo(
    val imageUrl: String?,
    val genres: List<String> = emptyList(),
    val profileUrl: String? = null
)

/**
 * Artist portrait lookup backed by the persistent [ArtworkVaultStore] artist-portrait map
 * and the Afterlife OpenAPI backend (`/api/v1/artists/search`).
 *
 * - Persists resolved artist portraits across restarts and offline sessions.
 * - Automatically retries cleaned primary credits (via [ArtistCreditParser]) when raw multi-artist
 *   or featured strings miss, maximizing real artist portrait hit rates across Music Taste & Wrapped.
 */
class ArtistImageRepository(
    private val apiRepository: AfterLifeApiRepository,
    memoryBudget: MemoryBudget = MemoryBudgetProvider.active,
    private val artworkVaultStore: ArtworkVaultStore? = null
) {
    private val cache = LruCache<String, ArtistImageInfo>(
        memoryBudget.artistAvatarCacheCapacity.coerceAtLeast(120)
    )

    fun clearMemoryCache() {
        synchronized(cache) { cache.evictAll() }
    }

    internal fun maxCacheSize(): Int = synchronized(cache) { cache.maxSize() }

    /**
     * Checks RAM and the durable Artwork Vault portrait index without performing any network call.
     */
    suspend fun lookupCachedOnly(artistName: String): ArtistImageInfo? = withContext(Dispatchers.IO) {
        val cleaned = artistName.trim()
        if (cleaned.isBlank() || cleaned.equals("Unknown Artist", ignoreCase = true)) {
            return@withContext null
        }
        val cacheKey = ArtworkUidResolver.normalizeArtistKey(cleaned)
        if (cacheKey.isBlank()) return@withContext null

        synchronized(cache) { cache.get(cacheKey) }?.let { cached ->
            if (!cached.imageUrl.isNullOrBlank()) return@withContext cached
        }

        val persisted = artworkVaultStore?.getArtistPortrait(cleaned)
        if (persisted != null && persisted.portraitUrl.isNotBlank()) {
            val info = ArtistImageInfo(imageUrl = persisted.portraitUrl)
            synchronized(cache) { cache.put(cacheKey, info) }
            return@withContext info
        }
        null
    }

    suspend fun lookup(artistName: String): ArtistImageInfo? = withContext(Dispatchers.IO) {
        val cleaned = artistName.trim()
        if (cleaned.isBlank() || cleaned.equals("Unknown Artist", ignoreCase = true)) {
            return@withContext null
        }
        val cacheKey = ArtworkUidResolver.normalizeArtistKey(cleaned)
        if (cacheKey.isBlank()) return@withContext null

        synchronized(cache) { cache.get(cacheKey) }?.let { cached ->
            return@withContext cached.takeIf { it.imageUrl != null }
        }

        // 1. Persistent Vault artist portrait map (survives restarts + works 100% offline)
        val persisted = artworkVaultStore?.getArtistPortrait(cleaned)
        if (persisted != null && persisted.portraitUrl.isNotBlank()) {
            val info = ArtistImageInfo(imageUrl = persisted.portraitUrl)
            synchronized(cache) { cache.put(cacheKey, info) }
            return@withContext info
        }

        // 2. Network resolution: try cleaned full name first, then primary artist credit fallback
        val candidates = buildQueryCandidates(cleaned)
        var fetched: ArtistImageInfo? = null
        for (candidate in candidates) {
            val attempt = runCatching { queryAfterLifeApi(candidate) }
                .onFailure { error ->
                    Log.w(TAG, "Artist lookup failed for '$candidate': ${error.message}")
                }
                .getOrNull()
            if (attempt != null && !attempt.imageUrl.isNullOrBlank()) {
                fetched = attempt
                break
            }
        }

        val resolvedUrl = fetched?.imageUrl
        if (!resolvedUrl.isNullOrBlank()) {
            artworkVaultStore?.recordArtistPortrait(
                displayName = cleaned,
                portraitUrl = resolvedUrl
            )
            // Also index primary credit name if different so future lookups hit immediately
            candidates.getOrNull(1)?.let { primary ->
                if (!primary.equals(cleaned, ignoreCase = true)) {
                    artworkVaultStore?.recordArtistPortrait(
                        displayName = primary,
                        portraitUrl = resolvedUrl
                    )
                }
            }
        }

        synchronized(cache) {
            cache.put(cacheKey, fetched ?: ArtistImageInfo(imageUrl = null))
        }
        return@withContext fetched
    }

    private fun buildQueryCandidates(rawName: String): List<String> {
        val result = LinkedHashSet<String>()
        result.add(rawName)
        val parsed = ArtistCreditParser.parseArtists(rawName)
        val primary = parsed.firstOrNull()?.trim()
        if (!primary.isNullOrBlank() && !primary.equals(rawName, ignoreCase = true)) {
            result.add(primary)
        }
        return result.toList()
    }

    private suspend fun queryAfterLifeApi(artistName: String): ArtistImageInfo? {
        val rows = apiRepository.searchArtists(artistName)
        if (rows.isEmpty()) return null
        val match = pickConfidentMatch(artistName, rows) ?: return null
        val rawUrl = match.artworkUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
        // Preserve canonical master URL; Coil ArtworkVaultFetcher dynamically requests 256px for lists
        // and upgrades to 800px for Hero views under the exact same Artwork UID.
        val imageUrl = ArtworkUidResolver.resolve(rawUrl)?.masterUrl
            ?: AfterLifeApiRepository.normalizeArtworkUrl(rawUrl, targetSize = 800)
            ?: return null

        return ArtistImageInfo(
            imageUrl = imageUrl,
            genres = match.genres.orEmpty(),
            profileUrl = match.profileUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
        )
    }

    private fun pickConfidentMatch(artistName: String, rows: List<AfterLifeArtistRow>): AfterLifeArtistRow? {
        val query = ArtworkUidResolver.normalizeArtistKey(artistName)
        if (query.isBlank()) return null

        var best: AfterLifeArtistRow? = null
        var bestScore = -1.0

        for (candidate in rows.take(10)) {
            val artwork = candidate.artworkUrl?.trim()
            if (artwork.isNullOrBlank()) continue
            val candidateName = candidate.name?.trim().orEmpty()
            val normalized = ArtworkUidResolver.normalizeArtistKey(candidateName)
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

    companion object {
        private const val TAG = "ArtistImageRepository"
    }
}
