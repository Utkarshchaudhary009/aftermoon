package com.example.data.download

import java.io.File

data class ResolvedTitleArtist(
    val title: String,
    val artist: String
)

/**
 * Cleans obfuscated URL filenames, webpage headings, search queries, and spammy MP3 ID3 tags
 * so audio downloaded from the in-app web browser gets clean song titles, artist names,
 * accurate iTunes catalog matching, and readable filenames on disk.
 */
object WebAudioTitleSanitizer {

    private val DOMAIN_REGEX = Regex(
        """(?i)(?:https?://)?(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|in|net|org|co|cc|me|io|info|mobi|xyz|pk|pro|site|fun|vip|pw|top|live|club|online|music|mp3|download)\b[^\s]*"""
    )

    private val BRACKETED_NOISE_REGEX = Regex(
        """(?i)[\(\[\{][^)\]\}]*(?:kbps|mp3|flac|m4a|wav|download|official|video|audio|lyric|full\s*song|hd|4k|hq|ringtone|visualizer|remaster|www\.|\.com|\.in|\.net|\.org|\.co|\.cc|\.xyz|\.mobi|\.info)[^)\]\}]*[\)\]\}]"""
    )

    private val NOISE_PHRASES_REGEX = Regex(
        """(?i)\b(?:free\s+mp3\s+music\s+download|free\s+mp3\s+download|mp3\s+song\s+download|song\s+mp3\s+download|mp3\s+download|audio\s+download|song\s+download|music\s+download|free\s+download|download\s+mp3|download\s+song|download\s+audio|flac\s+audio\s+download|official\s+music\s+video|official\s+video|official\s+audio|lyric\s+video|full\s+song|full\s+mp3|320\s*kbps|256\s*kbps|192\s*kbps|128\s*kbps|64\s*kbps|kbps|ringtone|download|mp3|m4a|flac|ogg|wav)\b"""
    )

    private val GENERIC_WORDS = setOf(
        "download", "downloads", "audio", "track", "song", "file", "stream", "media",
        "untitled", "untitled track", "unknown", "unknown artist", "web download",
        "index", "play", "player", "music", "mp3", "m4a", "flac", "ogg", "wav",
        "getfile", "get", "filedownload", "audio track", "web audio", "new", "sound",
        "clip", "sample", "preview", "listen", "free", "google", "search", "google search"
    )

    private val PURE_NUMERIC_OR_HASH_REGEX = Regex(
        """^(?:[0-9_\-\s]{3,}|[0-9a-f]{12,}|[a-z0-9]{18,}|(?:song|track|audio|file|dl|mp3|id)[_\-\s]*[0-9]{2,})$""",
        RegexOption.IGNORE_CASE
    )

    private val SEPARATORS = listOf(" - ", " – ", " — ", " | ", " • ")

    fun isGenericOrObfuscatedName(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.length < 2) return true
        val lower = trimmed.lowercase()
        if (lower in GENERIC_WORDS) return true
        if (PURE_NUMERIC_OR_HASH_REGEX.matches(lower)) return true
        val letters = trimmed.count { it.isLetter() }
        if (letters < 2) return true
        // Reject mostly-numeric IDs with a short prefix/suffix (e.g. "f12849203a")
        val digits = trimmed.count { it.isDigit() }
        if (digits >= 5 && digits > letters) return true
        // Reject bare hostnames like "cdn1.example.com"
        if (!trimmed.contains(" ") && DOMAIN_REGEX.matches(trimmed)) return true
        return false
    }

    fun isSpammyTag(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return true
        if (trimmed.equals("<unknown>", ignoreCase = true)) return true
        if (DOMAIN_REGEX.containsMatchIn(trimmed)) return true
        if (Regex("""(?i)\b(?:320\s*kbps|192\s*kbps|128\s*kbps|mp3\s*download|free\s*download)\b""").containsMatchIn(trimmed)) {
            return true
        }
        return isGenericOrObfuscatedName(trimmed)
    }

    fun sanitizeWebText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var text = raw
            .replace("\u0000", "")
            .replace(Regex("""\.(?:mp3|m4a|flac|ogg|opus|wav|aac)$""", RegexOption.IGNORE_CASE), "")
            .replace(DOMAIN_REGEX, " ")
            .replace(BRACKETED_NOISE_REGEX, " ")
            .replace(NOISE_PHRASES_REGEX, " ")
            .replace(Regex("""[\(\[\{]\s*[\)\]\}]"""), " ")
            .replace('_', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()

        // Trim dangling separators from ends
        text = text.trim(' ', '-', '–', '—', '|', '•', ':', ',', ';', '/', '\\')
            .replace(Regex("""\s+"""), " ")
            .trim()

        // Strip trailing website segment separated by " | " or " - " if the last piece looks like a site brand
        val pipeParts = text.split(Regex("""\s*\|\s*""")).map { it.trim() }.filter { it.isNotBlank() }
        if (pipeParts.size >= 2) {
            text = pipeParts.first()
        }

        // Collapse repeated separators like " - - "
        text = text.replace(Regex("""\s*[-–—]\s*[-–—]+\s*"""), " - ")
            .trim(' ', '-', '–', '—', '|', '•', ':')
            .trim()

        return text
    }

    /**
     * Cleans an embedded ID3/MP4/Vorbis tag field, removing domain names and download spam.
     * Returns null if nothing meaningful remains.
     */
    fun sanitizeEmbeddedTag(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        if (raw.trim().equals("<unknown>", ignoreCase = true)) return null
        val cleaned = sanitizeWebText(raw)
        if (cleaned.isBlank() || isGenericOrObfuscatedName(cleaned)) return null
        return cleaned
    }

    /**
     * Combines all available browser signals (URL filename, Content-Disposition, og:title, <h1>,
     * document.title, and the user's search bar text) to infer the cleanest Song Title & Artist.
     */
    fun resolveFromBrowserContext(
        urlGuessedTitle: String? = null,
        contentDispositionName: String? = null,
        linkText: String? = null,
        ogTitle: String? = null,
        pageHeading: String? = null,
        documentTitle: String? = null,
        searchQuery: String? = null
    ): ResolvedTitleArtist {
        val candidates = listOfNotNull(
            sanitizeWebText(contentDispositionName).takeIf { !isGenericOrObfuscatedName(it) },
            sanitizeWebText(linkText).takeIf { !isGenericOrObfuscatedName(it) && it.length in 3..90 },
            sanitizeWebText(ogTitle).takeIf { !isGenericOrObfuscatedName(it) },
            sanitizeWebText(pageHeading).takeIf { !isGenericOrObfuscatedName(it) },
            sanitizeWebText(documentTitle).takeIf { !isGenericOrObfuscatedName(it) },
            sanitizeWebText(urlGuessedTitle).takeIf { !isGenericOrObfuscatedName(it) },
            sanitizeWebText(searchQuery).takeIf { !isGenericOrObfuscatedName(it) }
        )

        val chosen = candidates.firstOrNull()
            ?: sanitizeWebText(urlGuessedTitle).ifBlank { "Audio Track" }

        return splitTitleAndArtist(chosen)
    }

    /**
     * Splits common song patterns like "The Weeknd - Blinding Lights" or "Blinding Lights by The Weeknd"
     * into (title, artist). When ambiguous, favors keeping the full title cleanly so iTunes matching
     * gets all tokens.
     */
    fun splitTitleAndArtist(cleaned: String): ResolvedTitleArtist {
        val text = cleaned.trim()
        if (text.isBlank()) return ResolvedTitleArtist(title = "Audio Track", artist = "")

        val byMatch = Regex("""^(.{2,65}?)\s+by\s+(.{2,50})$""", RegexOption.IGNORE_CASE).find(text)
        if (byMatch != null) {
            val left = byMatch.groupValues[1].trim()
            val right = byMatch.groupValues[2].trim()
            if (!isGenericOrObfuscatedName(left) && !isGenericOrObfuscatedName(right)) {
                return ResolvedTitleArtist(title = left, artist = right)
            }
        }

        for (sep in SEPARATORS) {
            if (text.contains(sep)) {
                val parts = text.split(sep).map { it.trim() }.filter { !isGenericOrObfuscatedName(it) }
                if (parts.size >= 2) {
                    val first = parts[0]
                    val second = parts[1]
                    // Standard "Artist - Title" or "Title - Artist": keep both cleanly so dialog + iTunes search have both fields
                    return ResolvedTitleArtist(title = second, artist = first)
                } else if (parts.size == 1) {
                    return ResolvedTitleArtist(title = parts[0], artist = "")
                }
            }
        }

        return ResolvedTitleArtist(title = text, artist = "")
    }

    /**
     * Checks whether an automatically fetched iTunes track actually matches our lookup text
     * so we never overwrite a clean user-entered song title with an unrelated track.
     */
    fun isPlausibleCatalogMatch(
        lookupTitle: String,
        lookupArtist: String,
        candidateTitle: String,
        candidateArtist: String
    ): Boolean {
        val queryTokens = tokenize("$lookupTitle $lookupArtist")
        if (queryTokens.isEmpty()) return false
        val candTitleTokens = tokenize(candidateTitle)
        val candAllTokens = candTitleTokens + tokenize(candidateArtist)
        if (candAllTokens.isEmpty()) return false

        val titleTokens = tokenize(lookupTitle)
        val titleMatches = titleTokens.count { t ->
            candTitleTokens.any { c -> c == t || (t.length >= 4 && c.contains(t)) || (c.length >= 4 && t.contains(c)) }
        }
        val overallMatches = queryTokens.count { t ->
            candAllTokens.any { c -> c == t || (t.length >= 4 && c.contains(t)) || (c.length >= 4 && t.contains(c)) }
        }

        return when {
            titleTokens.isNotEmpty() && titleMatches.toFloat() / titleTokens.size >= 0.5f -> true
            overallMatches >= 2 && overallMatches.toFloat() / queryTokens.size >= 0.45f -> true
            queryTokens.size == 1 && overallMatches == 1 -> true
            else -> false
        }
    }

    /**
     * Builds a clean, collision-safe file inside [baseDirCanonical], e.g. "The Weeknd - Starboy.mp3".
     */
    fun createCleanUniqueAudioFile(
        baseDirCanonical: File,
        artist: String,
        title: String,
        extension: String,
        fallbackId: Long
    ): File {
        val cleanExt = extension.lowercase().replace(Regex("[^a-z0-9]"), "").ifBlank { "mp3" }
        val cleanArtist = sanitizeForFilename(artist)
            .takeIf { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) && !it.equals("Web Download", ignoreCase = true) }
        val cleanTitle = sanitizeForFilename(title)
            .ifBlank { "track_$fallbackId" }

        val rawBase = if (cleanArtist != null && !cleanTitle.contains(cleanArtist, ignoreCase = true)) {
            "$cleanArtist - $cleanTitle"
        } else {
            cleanTitle
        }.take(72).trim(' ', '-', '_', '.')

        val safeBase = rawBase.ifBlank { "track_$fallbackId" }

        var candidate = File(baseDirCanonical, "$safeBase.$cleanExt").canonicalFile
        var suffix = 2
        while (candidate.exists() && suffix <= 99) {
            candidate = File(baseDirCanonical, "$safeBase ($suffix).$cleanExt").canonicalFile
            suffix++
        }
        require(candidate.path.startsWith(baseDirCanonical.path + File.separator)) {
            "Resolved audio filename escaped download directory."
        }
        return candidate
    }

    private fun sanitizeForFilename(input: String): String {
        return input
            .replace(Regex("""[\\/:*?"<>|\r\n\t]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
    }

    private fun tokenize(text: String): Set<String> {
        return sanitizeWebText(text)
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .toSet()
    }

    private val STOP_WORDS = setOf("the", "and", "feat", "ft", "from", "with", "for", "song", "music", "audio")
}
