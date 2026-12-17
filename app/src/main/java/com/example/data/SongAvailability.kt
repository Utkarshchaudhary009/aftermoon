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
import kotlin.math.abs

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
            for (ch in decomposed) {
                if (!isCombiningMark(ch)) append(ch)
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

    private fun isCombiningMark(ch: Char): Boolean {
        val type = Character.getType(ch)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }
}

class SongAvailabilityIndex<T>(
    items: Iterable<T>,
    private val identityOf: (T) -> SongIdentity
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
                    if (normalizedMatches(candidate.identity, normalized)) return candidate.item
                }
            }
        }
        for (candidate in candidatesFor(normalized)) {
            if (normalizedMatches(candidate.identity, normalized)) return candidate.item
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
            if (normalizedMatches(candidate.identity, normalized) &&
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
    fun matches(first: SongIdentity, second: SongIdentity): Boolean =
        normalizedMatches(first.normalized(), second.normalized())
}

private data class NormalizedSongIdentity(
    val catalogId: String?,
    val title: String,
    val artist: String,
    val primaryArtist: String,
    val durationMs: Long
) {
    fun matchKeys(): List<String> {
        if (title.isBlank()) return emptyList()
        val keys = ArrayList<String>(2)
        if (artist.isNotBlank()) keys.add("$title|$artist")
        if (primaryArtist.isNotBlank() && primaryArtist != artist) {
            keys.add("$title|$primaryArtist")
        }
        return keys
    }
}

private const val DURATION_TOLERANCE_MS = 3_000L

private fun SongIdentity.normalized(): NormalizedSongIdentity {
    val cleanCatalogId = catalogId?.trim()?.takeIf { it.isNotBlank() }
    val cleanTitle = SongTextNormalizer.normalize(title)
    val cleanArtist = SongTextNormalizer.normalize(artist)
    val cleanPrimaryArtist = if (artist.isBlank() || cleanArtist.isEmpty()) {
        cleanArtist
    } else {
        val primary = ArtistCreditParser.parseArtists(artist).firstOrNull()
        if (primary.isNullOrBlank()) cleanArtist else SongTextNormalizer.normalize(primary)
    }
    return NormalizedSongIdentity(
        catalogId = cleanCatalogId,
        title = cleanTitle,
        artist = cleanArtist,
        primaryArtist = cleanPrimaryArtist,
        durationMs = durationMs.coerceAtLeast(0L)
    )
}

private fun normalizedMatches(
    candidate: NormalizedSongIdentity,
    query: NormalizedSongIdentity
): Boolean {
    if (!candidate.catalogId.isNullOrBlank() &&
        !query.catalogId.isNullOrBlank() &&
        candidate.catalogId == query.catalogId
    ) {
        return true
    }
    if (candidate.title.isBlank() || query.title.isBlank()) return false
    if (candidate.title != query.title) return false
    val candidateArtists = listOf(candidate.artist, candidate.primaryArtist).filter { it.isNotBlank() }
    val queryArtists = listOf(query.artist, query.primaryArtist).filter { it.isNotBlank() }
    if (candidateArtists.isEmpty() || queryArtists.isEmpty()) return false
    if (candidateArtists.none { it in queryArtists }) return false
    return durationCompatible(candidate.durationMs, query.durationMs)
}

private fun durationCompatible(first: Long, second: Long): Boolean =
    first <= 0L || second <= 0L || abs(first - second) <= DURATION_TOLERANCE_MS

fun SongIdentity.matchKey(): String = SongTextNormalizer.artistKey(title, artist)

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
