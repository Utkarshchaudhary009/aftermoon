package com.example.data.lyrics

data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val isSynced: Boolean,
    val rawText: String
) {
    val isEmpty: Boolean get() = lines.isEmpty()
}

/**
 * Parses synchronized LRC lyrics (from embedded ID3 SYLT/USLT tags, MP4 ©lyr, FLAC LYRICS,
 * .lrc sidecars, or LRCLIB) as well as plain unsynced lyrics.
 */
object LyricsParser {

    // Matches [mm:ss], [mm:ss.xx], [mm:ss.xxx], [mm:ss:xx]
    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_REGEX = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)
    private val METADATA_TAG_REGEX = Regex("""^\[(ti|ar|al|au|by|re|ve|length):.*]$""", RegexOption.IGNORE_CASE)

    fun parse(raw: String?): ParsedLyrics {
        val cleaned = raw
            ?.replace("\r\n", "\n")
            ?.replace('\r', '\n')
            ?.trim()
            .orEmpty()

        if (cleaned.isEmpty()) {
            return ParsedLyrics(lines = emptyList(), isSynced = false, rawText = "")
        }

        val rawLines = cleaned.split('\n')
        var offsetMs = 0L
        val syncedEntries = mutableListOf<LyricLine>()

        for (line in rawLines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            val offsetMatch = OFFSET_REGEX.find(trimmed)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                continue
            }

            if (METADATA_TAG_REGEX.matches(trimmed)) {
                continue
            }

            val matches = TIMESTAMP_REGEX.findAll(trimmed).toList()
            if (matches.isNotEmpty()) {
                val lyricText = TIMESTAMP_REGEX.replace(trimmed, "").trim()
                for (match in matches) {
                    val minutes = match.groupValues[1].toLongOrNull() ?: 0L
                    val seconds = match.groupValues[2].toLongOrNull() ?: 0L
                    val fracStr = match.groupValues.getOrNull(3).orEmpty()
                    val millis = when (fracStr.length) {
                        1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                        3 -> fracStr.toLongOrNull() ?: 0L
                        else -> 0L
                    }
                    val totalMs = (minutes * 60_000L + seconds * 1000L + millis + offsetMs).coerceAtLeast(0L)
                    if (lyricText.isNotEmpty()) {
                        syncedEntries.add(LyricLine(timeMs = totalMs, text = lyricText))
                    }
                }
            }
        }

        if (syncedEntries.isNotEmpty()) {
            val sorted = syncedEntries.sortedBy { it.timeMs }
            return ParsedLyrics(lines = sorted, isSynced = true, rawText = cleaned)
        }

        // Plain unsynced lyrics fallback
        val plainLines = rawLines
            .map { it.trim() }
            .filter { !METADATA_TAG_REGEX.matches(it) }
            .dropWhile { it.isEmpty() }
            .dropLastWhile { it.isEmpty() }
            .map { LyricLine(timeMs = -1L, text = it) }

        return ParsedLyrics(lines = plainLines, isSynced = false, rawText = cleaned)
    }

    /**
     * Returns the active synced line index for the given playback position, or -1 if before the first lyric.
     */
    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        // Lead slightly (+120ms) so highlight transitions feel crisp on beat
        val targetMs = positionMs + 120L
        var low = 0
        var high = lines.lastIndex
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= targetMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }
}
