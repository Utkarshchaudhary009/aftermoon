package com.example.data

import com.example.data.api.OnlineTrack
import com.example.data.backup.BackupTrackRecord
import com.example.data.cloud.CloudSavedTrack
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.ListeningEventEntity
import com.example.data.local.TrackEntity
import com.example.util.ArtistCreditParser
import java.text.Normalizer
import java.util.Locale

data class SongIdentity(
    val catalogId: String? = null,
    val title: String = "",
    val artist: String = "",
    val durationMs: Long = 0L
)

object SongTextNormalizer {
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val SPACE_BEFORE_OPEN_PAREN_REGEX = Regex("\\s*\\(\\s*")
    private val SPACE_AROUND_CLOSE_PAREN_REGEX = Regex("\\s*\\)\\s*")

    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFKD)
        val stripped = buildString(decomposed.length) {
            var previousBase: Char? = null
            for (ch in decomposed) {
                if (isCombiningMark(ch)) {
                    if (previousBase != null && !isLatinBase(previousBase)) append(ch)
                } else {
                    append(ch)
                    previousBase = ch
                }
            }
        }
        val lowered = stripped.lowercase(Locale.ROOT)
        val out = StringBuilder(lowered.length)
        for (ch in lowered) {
            when {
                ch == '\'' || ch == '\u2018' || ch == '\u2019' || ch == '\u02BC' || ch == '`' || ch == '\u00B4' -> Unit
                ch == '(' || ch == '[' || ch == '{' || ch == '<' ||
                    ch == '\uFF08' || ch == '\u3010' || ch == '\u300C' || ch == '\u300A' -> out.append('(')
                ch == ')' || ch == ']' || ch == '}' || ch == '>' ||
                    ch == '\uFF09' || ch == '\u3011' || ch == '\u300D' || ch == '\u300B' -> out.append(')')
                isCombiningMark(ch) -> out.append(ch)
                ch.isLetterOrDigit() -> out.append(ch)
                else -> out.append(' ')
            }
        }
        var result = out.toString()
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        result = result
            .replace(SPACE_BEFORE_OPEN_PAREN_REGEX, " (")
            .replace(SPACE_AROUND_CLOSE_PAREN_REGEX, ") ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        result = result.replace("()", "").replace(MULTI_SPACE_REGEX, " ").trim()
        return result
    }

    fun artistKey(title: String, artist: String): String =
        "${normalize(title)}|${normalize(artist)}"

    private fun isLatinBase(ch: Char): Boolean =
        Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.LATIN

    private fun isCombiningMark(ch: Char): Boolean {
        val type = Character.getType(ch)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }
}

class SongAvailabilityIndex<T>(
    items: Iterable<T>,
    private val durationToleranceMs: Long = DEFAULT_DURATION_TOLERANCE_MS,
    identityOf: (T) -> SongIdentity
) {
    private data class Entry<T>(
        val item: T,
        val identity: NormalizedSongIdentity
    )

    private val byCatalogId: Map<String, List<Entry<T>>>
    private val byTitleArtist: Map<String, List<Entry<T>>>

    init {
        val catalogBuilder = HashMap<String, MutableList<Entry<T>>>()
        val titleArtistBuilder = HashMap<String, MutableList<Entry<T>>>()
        for (item in items) {
            val entry = Entry(item, identityOf(item).normalized())
            entry.identity.catalogId?.let { catalogId ->
                catalogBuilder.getOrPut(catalogId) { ArrayList() }.add(entry)
            }
            for (key in entry.identity.matchKeys()) {
                titleArtistBuilder.getOrPut(key) { ArrayList() }.add(entry)
            }
        }
        byCatalogId = catalogBuilder
        byTitleArtist = titleArtistBuilder
    }

    fun find(query: SongIdentity): T? {
        val normalized = query.normalized()
        normalized.catalogId?.let { catalogId ->
            val catalogMatches = byCatalogId[catalogId]
            if (!catalogMatches.isNullOrEmpty()) {
                for (candidate in catalogMatches) {
                    if (normalizedMatches(candidate.identity, normalized, durationToleranceMs)) return candidate.item
                }
            }
        }
        for (candidate in candidatesFor(normalized)) {
            if (normalizedMatches(candidate.identity, normalized, durationToleranceMs)) return candidate.item
        }
        return null
    }

    fun contains(query: SongIdentity): Boolean = find(query) != null

    fun findAll(query: SongIdentity): List<T> {
        val normalized = query.normalized()
        val candidates = ArrayList<Entry<T>>()
        normalized.catalogId?.let { catalogId ->
            byCatalogId[catalogId]?.let(candidates::addAll)
        }
        candidates.addAll(candidatesFor(normalized))
        if (candidates.isEmpty()) return emptyList()
        val results = ArrayList<T>(candidates.size)
        val seen = HashSet<T>()
        for (candidate in candidates) {
            if (normalizedMatches(candidate.identity, normalized, durationToleranceMs) &&
                seen.add(candidate.item)
            ) {
                results.add(candidate.item)
            }
        }
        return results
    }

    private fun candidatesFor(normalized: NormalizedSongIdentity): List<Entry<T>> {
        val keys = normalized.matchKeys()
        if (keys.isEmpty()) return emptyList()
        if (keys.size == 1) return byTitleArtist[keys.first()].orEmpty()
        val combined = ArrayList<Entry<T>>()
        for (key in keys) {
            byTitleArtist[key]?.let(combined::addAll)
        }
        return combined
    }
}

object SongIdentityMatcher {
    fun matches(
        first: SongIdentity,
        second: SongIdentity,
        durationToleranceMs: Long = DEFAULT_DURATION_TOLERANCE_MS
    ): Boolean = normalizedMatches(first.normalized(), second.normalized(), durationToleranceMs)
}

private data class NormalizedSongIdentity(
    val catalogId: String?,
    val titles: List<String>,
    val artistAliases: List<String>,
    val durationMs: Long
) {
    fun matchKeys(): List<String> {
        if (titles.isEmpty() || artistAliases.isEmpty()) return emptyList()
        val keys = ArrayList<String>(titles.size * artistAliases.size)
        for (title in titles) {
            for (artist in artistAliases) {
                keys.add("$title|$artist")
            }
        }
        return keys
    }
}

private const val DEFAULT_DURATION_TOLERANCE_MS = 3_000L

private val TITLE_FEATURED_BRACKET_REGEX = Regex(
    """[\(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s+([^\)\]]+)[\)\]]""",
    RegexOption.IGNORE_CASE
)
private val TITLE_FEATURED_TRAILING_REGEX = Regex(
    """(?:\s+-\s+|\s+)(?:feat\.?|ft\.?|featuring)\s+(.+)$""",
    RegexOption.IGNORE_CASE
)

private fun titleFeaturedCredits(titleRaw: String): List<String> {
    val bracketed = TITLE_FEATURED_BRACKET_REGEX.findAll(titleRaw)
        .map { it.groupValues[1] }
        .toList()
    val rawCredits = bracketed.toMutableList()
    if (bracketed.isEmpty()) {
        TITLE_FEATURED_TRAILING_REGEX.find(titleRaw)?.let { match ->
            rawCredits.add(
                match.groupValues[1]
                    .substringBefore(" (")
                    .substringBefore(" [")
            )
        }
    }
    return rawCredits.flatMap { ArtistCreditParser.parseArtists(it, null) }
}

private fun stripTitleFeaturedCredits(titleRaw: String): String {
    val hasBracketed = TITLE_FEATURED_BRACKET_REGEX.containsMatchIn(titleRaw)
    var stripped = TITLE_FEATURED_BRACKET_REGEX.replace(titleRaw, " ")
    if (!hasBracketed) {
        stripped = TITLE_FEATURED_TRAILING_REGEX.replace(stripped, " ")
    }
    return stripped.trim().trimEnd('-', '\u2013', '\u2014').trim()
}

private fun SongIdentity.normalized(): NormalizedSongIdentity {
    val cleanCatalogId = catalogId?.trim()?.takeIf { it.isNotBlank() }
    val cleanTitle = SongTextNormalizer.normalize(title)
    val cleanStrippedTitle = SongTextNormalizer.normalize(stripTitleFeaturedCredits(title))
    val titles = listOf(cleanTitle, cleanStrippedTitle)
        .filter { it.isNotBlank() }
        .distinct()
    val cleanArtist = SongTextNormalizer.normalize(artist)
    val primaryArtist = if (artist.isBlank()) {
        ""
    } else {
        ArtistCreditParser.parseArtists(artist).firstOrNull()
            ?.let(SongTextNormalizer::normalize)
            .orEmpty()
    }
    val featuredArtists = titleFeaturedCredits(title).map(SongTextNormalizer::normalize)
    val artistAliases = (listOf(cleanArtist, primaryArtist) + featuredArtists)
        .filter { it.isNotBlank() }
        .distinct()
    return NormalizedSongIdentity(
        catalogId = cleanCatalogId,
        titles = titles,
        artistAliases = artistAliases,
        durationMs = durationMs.coerceAtLeast(0L)
    )
}

private fun normalizedMatches(
    candidate: NormalizedSongIdentity,
    query: NormalizedSongIdentity,
    durationToleranceMs: Long
): Boolean {
    if (!candidate.catalogId.isNullOrBlank() &&
        !query.catalogId.isNullOrBlank() &&
        candidate.catalogId == query.catalogId
    ) {
        return true
    }
    if (candidate.titles.isEmpty() || query.titles.isEmpty()) return false
    if (candidate.titles.none { it in query.titles }) return false
    if (candidate.artistAliases.isEmpty() || query.artistAliases.isEmpty()) return false
    if (candidate.artistAliases.none { it in query.artistAliases }) return false
    return durationCompatible(candidate.durationMs, query.durationMs, durationToleranceMs)
}

private fun durationCompatible(first: Long, second: Long, toleranceMs: Long): Boolean {
    if (first <= 0L || second <= 0L) return true
    val diff = if (first >= second) first - second else second - first
    return diff <= toleranceMs
}

fun SongIdentity.matchKey(): String = SongTextNormalizer.artistKey(title, artist)

fun encodePlaylistKey(title: String, artist: String): String =
    "${escapePlaylistPart(title.trim().lowercase())}|${escapePlaylistPart(artist.trim().lowercase())}"

private fun escapePlaylistPart(raw: String): String =
    raw.replace("\\", "\\\\").replace("|", "\\|")

private fun unescapePlaylistPart(raw: String): String {
    if ('\\' !in raw) return raw
    val out = StringBuilder(raw.length)
    var index = 0
    while (index < raw.length) {
        val ch = raw[index]
        if (ch == '\\' && index + 1 < raw.length) {
            val next = raw[index + 1]
            if (next == '\\' || next == '|') {
                out.append(next)
                index += 2
                continue
            }
        }
        out.append(ch)
        index++
    }
    return out.toString()
}

private fun legacyPlaylistKeyCandidates(rawKey: String): List<Pair<String, String>> {
    val candidates = ArrayList<Pair<String, String>>()
    var delimiterIndex = rawKey.indexOf('|')
    while (delimiterIndex >= 0) {
        val titlePart = rawKey.substring(0, delimiterIndex)
        val artistPart = rawKey.substring(delimiterIndex + 1)
        if (titlePart.isNotBlank() && artistPart.isNotBlank()) {
            candidates.add(titlePart to artistPart)
        }
        delimiterIndex = rawKey.indexOf('|', delimiterIndex + 1)
    }
    return candidates
}

private fun playlistKeyCandidates(rawKey: String): List<Pair<String, String>> {
    val parts = ArrayList<String>(2)
    var unescapedDelimiterFound = false
    val current = StringBuilder()
    var index = 0
    while (index < rawKey.length) {
        val ch = rawKey[index]
        if (ch == '\\' && index + 1 < rawKey.length) {
            current.append(ch)
            current.append(rawKey[index + 1])
            index += 2
            continue
        }
        if (ch == '|') {
            unescapedDelimiterFound = true
            parts.add(current.toString())
            current.setLength(0)
        } else {
            current.append(ch)
        }
        index++
    }
    parts.add(current.toString())

    val candidates = ArrayList<Pair<String, String>>()
    if (unescapedDelimiterFound && parts.size == 2) {
        val titlePart = unescapePlaylistPart(parts[0])
        val artistPart = unescapePlaylistPart(parts[1])
        if (titlePart.isNotBlank() && artistPart.isNotBlank()) {
            candidates.add(titlePart to artistPart)
        }
    }
    if (candidates.isEmpty() && ('\\' in rawKey || parts.size > 2)) {
        candidates.addAll(legacyPlaylistKeyCandidates(rawKey))
    }
    return candidates
}

fun SongIdentity.matchesPlaylistKey(rawKey: String): Boolean =
    playlistKeyCandidates(rawKey).any { (titlePart, artistPart) ->
        SongIdentityMatcher.matches(
            SongIdentity(title = titlePart, artist = artistPart),
            this
        )
    }

fun <T> SongAvailabilityIndex<T>.findByPlaylistKey(rawKey: String): T? {
    for ((titlePart, artistPart) in playlistKeyCandidates(rawKey)) {
        val match = find(SongIdentity(title = titlePart, artist = artistPart))
        if (match != null) return match
    }
    return null
}

fun TrackEntity.toSongIdentity(): SongIdentity = SongIdentity(
    catalogId = spotifyTrackId,
    title = title,
    artist = artist,
    durationMs = durationMs
)

fun OnlineTrack.toSongIdentity(): SongIdentity = SongIdentity(
    catalogId = id,
    title = title,
    artist = artists,
    durationMs = durationMs
)

fun DownloadTaskEntity.toSongIdentity(): SongIdentity = SongIdentity(
    catalogId = spotifyTrackId,
    title = title,
    artist = artist,
    durationMs = durationMs
)

fun ListeningEventEntity.toSongIdentity(): SongIdentity = SongIdentity(
    catalogId = spotifyTrackId,
    title = title,
    artist = artist,
    durationMs = trackDurationMs
)

fun CloudSavedTrack.toSongIdentity(): SongIdentity = SongIdentity(
    catalogId = itunesTrackId,
    title = title,
    artist = artist,
    durationMs = durationMs
)

fun BackupTrackRecord.toSongIdentity(): SongIdentity = SongIdentity(
    catalogId = itunesTrackId,
    title = title,
    artist = artist,
    durationMs = durationMs
)
