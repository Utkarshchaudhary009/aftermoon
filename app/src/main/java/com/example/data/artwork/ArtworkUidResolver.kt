package com.example.data.artwork

import android.net.Uri
import java.io.File
import java.security.MessageDigest
import java.util.Locale

enum class ArtworkQualityTier(val rank: Int) {
    PREVIEW(1),
    MASTER(2);

    fun isAtLeast(other: ArtworkQualityTier): Boolean = this.rank >= other.rank
}

enum class ArtworkAssetKind {
    COVER,
    ARTIST
}

data class ResolvedArtworkIdentity(
    val uid: String,
    val normalizedKey: String,
    val isResizableHost: Boolean,
    val previewUrl: String,
    val masterUrl: String,
    val originalUrl: String
)

/**
 * Deterministic, host-aware Artwork UID resolver.
 *
 * Normalizes remote artwork URLs so CDN host shards, verified resize suffixes, and transient
 * query/auth tokens collapse to a single stable Artwork UID (`art_v1_<sha256_prefix>`), while
 * preserving semantic asset identifiers so distinct covers never collide.
 */
object ArtworkUidResolver {

    const val PREVIEW_TARGET_PX = 256
    const val MASTER_TARGET_PX = 800
    private const val UID_PREFIX = "art_v1_"

    private val MZSTATIC_SHARD_REGEX =
        Regex("""^is\d+(-ssl)?\.mzstatic\.com$""", RegexOption.IGNORE_CASE)
    private val MZSTATIC_DIM_REGEX =
        Regex("""/\d{2,4}x\d{2,4}([a-z]{0,4})?\.(jpg|jpeg|png|webp)$""", RegexOption.IGNORE_CASE)

    private val GOOGLE_SHARD_REGEX =
        Regex("""^(lh\d+|yt\d+)\.(googleusercontent\.com|ggpht\.com)$""", RegexOption.IGNORE_CASE)
    private val GOOGLE_SIZE_SUFFIX_REGEX =
        Regex("""=([whsc]\d+[^/?#]*)$""", RegexOption.IGNORE_CASE)

    private val DEEZER_HOST_REGEX =
        Regex("""^(?:e-cdns-images|cdns-images|cdn-images)\.dzcdn\.net$""", RegexOption.IGNORE_CASE)
    private val DEEZER_DIM_REGEX =
        Regex("""/\d{2,4}x\d{2,4}(-[0-9a-fA-F]{6}-\d{1,3}-\d-\d)?\.(jpg|jpeg|png|webp)$""", RegexOption.IGNORE_CASE)

    private val TRANSIENT_QUERY_PREFIXES = listOf(
        "utm_",
        "x-amz-",
        "x-goog-"
    )

    private val TRANSIENT_QUERY_KEYS = setOf(
        "token",
        "access_token",
        "expires",
        "expiry",
        "exp",
        "sig",
        "signature",
        "auth",
        "ts",
        "timestamp",
        "cb",
        "cachebust",
        "_",
        "ref",
        "fbclid",
        "gclid"
    )

    /**
     * Resolves a remote HTTP(S) URL into a stable [ResolvedArtworkIdentity].
     * Returns null if [rawUrl] is blank or not a valid HTTP(S) URL.
     */
    fun resolve(rawUrl: String?): ResolvedArtworkIdentity? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        val httpsUrl = if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://" + trimmed.substring(7)
        } else {
            trimmed
        }

        val parsed = runCatching { Uri.parse(httpsUrl) }.getOrNull() ?: return null
        val rawHost = parsed.host?.lowercase(Locale.US)?.trim().orEmpty()
        if (rawHost.isEmpty()) return null

        val rawPath = parsed.encodedPath.orEmpty().ifEmpty { "/" }
        val filteredQuery = buildStableQueryString(parsed)

        // 1. Apple / iTunes mzstatic.com
        if (rawHost.endsWith("mzstatic.com")) {
            val canonicalHost = if (MZSTATIC_SHARD_REGEX.matches(rawHost)) {
                "mzstatic.com"
            } else {
                rawHost
            }
            val hasDim = MZSTATIC_DIM_REGEX.containsMatchIn(rawPath)
            val canonicalPath = if (hasDim) {
                rawPath.replace(MZSTATIC_DIM_REGEX, "/{size}")
            } else {
                rawPath
            }
            val normalizedKey = formatCanonicalKey(canonicalHost, canonicalPath, filteredQuery)
            val previewUrl = if (hasDim) {
                replaceUrlPathSegment(httpsUrl, MZSTATIC_DIM_REGEX, "/${PREVIEW_TARGET_PX}x${PREVIEW_TARGET_PX}bb.jpg")
            } else {
                httpsUrl
            }
            val masterUrl = if (hasDim) {
                replaceUrlPathSegment(httpsUrl, MZSTATIC_DIM_REGEX, "/${MASTER_TARGET_PX}x${MASTER_TARGET_PX}bb.jpg")
            } else {
                httpsUrl
            }
            return ResolvedArtworkIdentity(
                uid = hashToUid(normalizedKey),
                normalizedKey = normalizedKey,
                isResizableHost = hasDim,
                previewUrl = previewUrl,
                masterUrl = masterUrl,
                originalUrl = httpsUrl
            )
        }

        // 2. Google / YouTube Music googleusercontent.com & ggpht.com
        if (rawHost.endsWith("googleusercontent.com") || rawHost.endsWith("ggpht.com")) {
            val canonicalHost = when {
                GOOGLE_SHARD_REGEX.matches(rawHost) -> {
                    if (rawHost.endsWith("ggpht.com")) "ggpht.com" else "googleusercontent.com"
                }
                else -> rawHost
            }
            val hasResize = GOOGLE_SIZE_SUFFIX_REGEX.containsMatchIn(rawPath)
            val canonicalPath = if (hasResize) {
                rawPath.replace(GOOGLE_SIZE_SUFFIX_REGEX, "")
            } else {
                rawPath
            }
            val normalizedKey = formatCanonicalKey(canonicalHost, canonicalPath, filteredQuery)
            val previewUrl = if (hasResize) {
                replaceUrlPathSegment(
                    httpsUrl,
                    GOOGLE_SIZE_SUFFIX_REGEX,
                    "=w${PREVIEW_TARGET_PX}-h${PREVIEW_TARGET_PX}-l85-rj"
                )
            } else {
                httpsUrl
            }
            val masterUrl = if (hasResize) {
                replaceUrlPathSegment(
                    httpsUrl,
                    GOOGLE_SIZE_SUFFIX_REGEX,
                    "=w${MASTER_TARGET_PX}-h${MASTER_TARGET_PX}-l90-rj"
                )
            } else {
                httpsUrl
            }
            return ResolvedArtworkIdentity(
                uid = hashToUid(normalizedKey),
                normalizedKey = normalizedKey,
                isResizableHost = hasResize,
                previewUrl = previewUrl,
                masterUrl = masterUrl,
                originalUrl = httpsUrl
            )
        }

        // 3. Deezer dzcdn.net
        if (rawHost.endsWith("dzcdn.net")) {
            val canonicalHost = if (DEEZER_HOST_REGEX.matches(rawHost)) "dzcdn.net" else rawHost
            val hasDim = DEEZER_DIM_REGEX.containsMatchIn(rawPath)
            val canonicalPath = if (hasDim) {
                rawPath.replace(DEEZER_DIM_REGEX, "/{size}")
            } else {
                rawPath
            }
            val normalizedKey = formatCanonicalKey(canonicalHost, canonicalPath, filteredQuery)
            val previewUrl = if (hasDim) {
                replaceUrlPathSegment(
                    httpsUrl,
                    DEEZER_DIM_REGEX,
                    "/${PREVIEW_TARGET_PX}x${PREVIEW_TARGET_PX}-000000-80-0-0.jpg"
                )
            } else {
                httpsUrl
            }
            val masterUrl = if (hasDim) {
                replaceUrlPathSegment(
                    httpsUrl,
                    DEEZER_DIM_REGEX,
                    "/${MASTER_TARGET_PX}x${MASTER_TARGET_PX}-000000-80-0-0.jpg"
                )
            } else {
                httpsUrl
            }
            return ResolvedArtworkIdentity(
                uid = hashToUid(normalizedKey),
                normalizedKey = normalizedKey,
                isResizableHost = hasDim,
                previewUrl = previewUrl,
                masterUrl = masterUrl,
                originalUrl = httpsUrl
            )
        }

        // 4. Non-resizable / generic HTTPS hosts (Spotify i.scdn.co, Wikipedia, etc.)
        // Treated as single-tier MASTER immediately (never double-fetched).
        val normalizedKey = formatCanonicalKey(rawHost, rawPath, filteredQuery)
        return ResolvedArtworkIdentity(
            uid = hashToUid(normalizedKey),
            normalizedKey = normalizedKey,
            isResizableHost = false,
            previewUrl = httpsUrl,
            masterUrl = httpsUrl,
            originalUrl = httpsUrl
        )
    }

    /**
     * Resolves a stable key for palette caching so upgrading an artwork from PREVIEW (256px)
     * to MASTER (800px) never triggers a palette recalculation or color flicker.
     */
    fun resolvePaletteKey(coverArtPath: String?): String {
        val trimmed = coverArtPath?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return resolve(trimmed)?.uid ?: trimmed
    }

    /**
     * Computes a lightweight file revision token (`lastModified_length`) for local cover files
     * so editing or replacing a local cover image immediately invalidates stale memory bitmaps.
     * Call only on background threads.
     */
    fun resolveLocalRevisionToken(file: File): String? {
        return runCatching {
            if (!file.exists() || !file.isFile) return null
            "${file.lastModified()}_${file.length()}"
        }.getOrNull()
    }

    /**
     * Normalizes an artist display name into a consistent lookup key for the persistent
     * artist-portrait map and Library artist pinning.
     */
    fun normalizeArtistKey(raw: String): String {
        var value = raw.lowercase(Locale.US).trim()
        if (value.isEmpty()) return ""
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

    private fun replaceUrlPathSegment(url: String, regex: Regex, replacement: String): String {
        val queryIdx = url.indexOf('?')
        val fragIdx = url.indexOf('#')
        val splitIdx = listOf(queryIdx, fragIdx).filter { it >= 0 }.minOrNull() ?: url.length
        val base = url.substring(0, splitIdx)
        val tail = url.substring(splitIdx)
        return base.replace(regex, replacement) + tail
    }

    private fun buildStableQueryString(uri: Uri): String {
        val names = runCatching { uri.queryParameterNames }.getOrNull().orEmpty()
        if (names.isEmpty()) return ""
        val pairs = mutableListOf<Pair<String, String>>()
        for (name in names) {
            val lower = name.lowercase(Locale.US)
            if (lower in TRANSIENT_QUERY_KEYS) continue
            if (TRANSIENT_QUERY_PREFIXES.any { lower.startsWith(it) }) continue
            val values = runCatching { uri.getQueryParameters(name) }.getOrNull().orEmpty()
            for (v in values) {
                pairs.add(lower to v)
            }
        }
        if (pairs.isEmpty()) return ""
        pairs.sortWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
        return pairs.joinToString("&") { (k, v) -> "$k=$v" }
    }

    private fun formatCanonicalKey(host: String, path: String, query: String): String {
        val cleanPath = path.trimEnd('/').ifEmpty { "/" }
        return if (query.isEmpty()) {
            "$host$cleanPath"
        } else {
            "$host$cleanPath?$query"
        }
    }

    private fun hashToUid(normalizedKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalizedKey.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(UID_PREFIX.length + 24)
        sb.append(UID_PREFIX)
        for (i in 0 until 12) {
            val b = digest[i].toInt() and 0xFF
            sb.append(HEX_CHARS[b ushr 4])
            sb.append(HEX_CHARS[b and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
