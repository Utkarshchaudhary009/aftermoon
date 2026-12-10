package com.example.data.discovery

import com.example.data.local.ListeningEventEntity
import com.example.data.local.TrackEntity
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

enum class InsightsTimeframe(val label: String, val daysWindow: Int?) {
    WEEK("7 Days", 7),
    MONTH("30 Days", 30),
    ALL_TIME("All Time", null)
}

data class InsightArtistStat(
    val name: String,
    val playCount: Int,
    val listenMs: Long,
    val completions: Int,
    val coverArtHint: String? = null
)

data class InsightSongStat(
    val key: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverArtPath: String?,
    val playCount: Int,
    val listenMs: Long,
    val trackEntity: TrackEntity? = null
)

data class GenreShareStat(
    val name: String,
    val share: Float,
    val percent: Int
)

data class ListeningInsightsSnapshot(
    val timeframe: InsightsTimeframe = InsightsTimeframe.ALL_TIME,
    val totalListenTimeMs: Long = 0L,
    val totalSessions: Int = 0,
    val completedSessions: Int = 0,
    val skippedSessions: Int = 0,
    val currentStreakDays: Int = 0,
    val hourlyMinutes: List<Float> = List(24) { 0f },
    val hourlySessions: List<Int> = List(24) { 0 },
    val peakHour: Int = 21,
    val peakTimeSlot: TimeOfDaySlot = TimeOfDaySlot.EVENING,
    val weekdayMinutes: List<Float> = List(7) { 0f }, // 0 = Mon .. 6 = Sun
    val peakWeekdayIndex: Int = 4,
    val topArtists: List<InsightArtistStat> = emptyList(),
    val topSongs: List<InsightSongStat> = emptyList(),
    val genreShares: List<GenreShareStat> = emptyList()
) {
    val completionRatePercent: Int
        get() = if (totalSessions > 0) {
            ((completedSessions * 100) / totalSessions).coerceIn(0, 100)
        } else 0

    val skipRatePercent: Int
        get() = if (totalSessions > 0) {
            ((skippedSessions * 100) / totalSessions).coerceIn(0, 100)
        } else 0

    val hasData: Boolean
        get() = totalSessions > 0 || totalListenTimeMs > 0L || topSongs.isNotEmpty() || topArtists.isNotEmpty()

    val formattedListenTime: String
        get() {
            val totalMinutes = (totalListenTimeMs / 60_000L).coerceAtLeast(0L)
            return when {
                totalMinutes < 60L -> "${totalMinutes}m"
                else -> {
                    val hrs = totalMinutes / 60L
                    val mins = totalMinutes % 60L
                    if (mins == 0L) "${hrs}h" else "${hrs}h ${mins}m"
                }
            }
        }
}

object ListeningInsightsEngine {

    private const val DAY_MS = 86_400_000L

    fun build(
        tracks: List<TrackEntity>,
        events: List<ListeningEventEntity>,
        timeframe: InsightsTimeframe,
        nowMs: Long = System.currentTimeMillis()
    ): ListeningInsightsSnapshot {
        val cutoffMs = timeframe.daysWindow?.let { nowMs - it * DAY_MS } ?: Long.MIN_VALUE
        val scopedEvents = events.filter { it.startedAt >= cutoffMs }

        // Index local tracks by id and normalized (title|artist) so streamed & local artwork/play counts unite
        val trackById = tracks.associateBy { it.id }
        val trackByNormKey = mutableMapOf<String, TrackEntity>()
        val artistCoverHint = mutableMapOf<String, String>()
        for (track in tracks) {
            val key = normalizeKey(track.title, track.artist)
            trackByNormKey.putIfAbsent(key, track)
            if (!track.coverArtPath.isNullOrBlank()) {
                UserTasteProfile.splitArtistCredits(track.artist).forEach { artistName ->
                    artistCoverHint.putIfAbsent(artistName.lowercase(Locale.US), track.coverArtPath)
                }
            }
        }

        val hourlyMs = LongArray(24)
        val hourlySessions = IntArray(24)
        val weekdayMs = LongArray(7) // 0=Mon..6=Sun

        var eventListenMs = 0L
        var completedSessions = 0
        var skippedSessions = 0

        val artistCanonical = mutableMapOf<String, String>()
        val artistPlays = mutableMapOf<String, Int>()
        val artistListenMs = mutableMapOf<String, Long>()
        val artistCompletions = mutableMapOf<String, Int>()

        val songPlays = mutableMapOf<String, Int>()
        val songListenMs = mutableMapOf<String, Long>()
        val songTitleMap = mutableMapOf<String, String>()
        val songArtistMap = mutableMapOf<String, String>()
        val songAlbumMap = mutableMapOf<String, String>()
        val songTrackMap = mutableMapOf<String, TrackEntity>()

        val genreWeight = mutableMapOf<String, Double>()
        val genreCanonical = mutableMapOf<String, String>()

        for (ev in scopedEvents) {
            val listened = ev.listenedMs.coerceAtLeast(0L)
            eventListenMs += listened
            if (ev.wasCompleted) completedSessions++
            if (ev.wasSkipped) skippedSessions++

            val hour = ev.hourOfDay.coerceIn(0, 23)
            hourlyMs[hour] += listened.coerceAtLeast(if (ev.wasCompleted) 120_000L else 20_000L)
            hourlySessions[hour] += 1

            // Calendar.DAY_OF_WEEK: SUNDAY=1, MONDAY=2 .. SATURDAY=7 -> map to 0=Mon..6=Sun
            val weekdayIdx = when (ev.dayOfWeek) {
                Calendar.MONDAY -> 0
                Calendar.TUESDAY -> 1
                Calendar.WEDNESDAY -> 2
                Calendar.THURSDAY -> 3
                Calendar.FRIDAY -> 4
                Calendar.SATURDAY -> 5
                Calendar.SUNDAY -> 6
                else -> 0
            }
            weekdayMs[weekdayIdx] += listened.coerceAtLeast(if (ev.wasCompleted) 120_000L else 20_000L)

            val matchedTrack = trackById[ev.trackId] ?: trackByNormKey[normalizeKey(ev.title, ev.artist)]
            val songKey = matchedTrack?.let { "id:${it.id}" } ?: normalizeKey(ev.title, ev.artist)
            songTitleMap.putIfAbsent(songKey, matchedTrack?.title ?: ev.title)
            songArtistMap.putIfAbsent(songKey, matchedTrack?.artist ?: ev.artist)
            songAlbumMap.putIfAbsent(songKey, matchedTrack?.album ?: ev.album)
            if (matchedTrack != null) songTrackMap.putIfAbsent(songKey, matchedTrack)
            if (!ev.wasSkipped || listened >= 20_000L) {
                songPlays[songKey] = (songPlays[songKey] ?: 0) + 1
            }
            songListenMs[songKey] = (songListenMs[songKey] ?: 0L) + listened

            val credits = UserTasteProfile.splitArtistCredits(ev.artist)
            credits.forEachIndexed { idx, name ->
                val aKey = name.lowercase(Locale.US)
                artistCanonical.putIfAbsent(aKey, name)
                if (idx == 0 && (!ev.wasSkipped || listened >= 20_000L)) {
                    artistPlays[aKey] = (artistPlays[aKey] ?: 0) + 1
                }
                artistListenMs[aKey] = (artistListenMs[aKey] ?: 0L) +
                    if (idx == 0) listened else (listened / 2L)
                if (idx == 0 && ev.wasCompleted) {
                    artistCompletions[aKey] = (artistCompletions[aKey] ?: 0) + 1
                }
            }

            val rawGenre = ev.genre.ifBlank { matchedTrack?.genre.orEmpty() }.trim()
            if (rawGenre.isNotBlank() && !rawGenre.equals("Unknown", ignoreCase = true) && !ev.wasSkipped) {
                val gKey = rawGenre.lowercase(Locale.US)
                genreCanonical.putIfAbsent(gKey, rawGenre)
                genreWeight[gKey] = (genreWeight[gKey] ?: 0.0) + (listened / 60_000.0).coerceAtLeast(0.5)
            }
        }

        // For All Time (or when historical TrackEntity play counts exceed recorded session rows),
        // merge TrackEntity playCount & totalListenedMs so local listening history is never undercounted.
        var trackAggregateMs = 0L
        if (timeframe == InsightsTimeframe.ALL_TIME) {
            for (track in tracks) {
                if (track.playCount <= 0 && track.totalListenedMs <= 0L) continue
                trackAggregateMs += track.totalListenedMs.coerceAtLeast(0L)
                val songKey = "id:${track.id}"
                songTitleMap.putIfAbsent(songKey, track.title)
                songArtistMap.putIfAbsent(songKey, track.artist)
                songAlbumMap.putIfAbsent(songKey, track.album)
                songTrackMap.putIfAbsent(songKey, track)
                songPlays[songKey] = maxOf(songPlays[songKey] ?: 0, track.playCount)
                songListenMs[songKey] = maxOf(songListenMs[songKey] ?: 0L, track.totalListenedMs)

                val primaryArtist = UserTasteProfile.splitArtistCredits(track.artist).firstOrNull()
                if (primaryArtist != null) {
                    val aKey = primaryArtist.lowercase(Locale.US)
                    artistCanonical.putIfAbsent(aKey, primaryArtist)
                    artistPlays[aKey] = maxOf(artistPlays[aKey] ?: 0, track.playCount)
                    artistListenMs[aKey] = maxOf(artistListenMs[aKey] ?: 0L, track.totalListenedMs)
                }

                val rawGenre = track.genre.trim()
                if (rawGenre.isNotBlank() && !rawGenre.equals("Unknown", ignoreCase = true)) {
                    val gKey = rawGenre.lowercase(Locale.US)
                    genreCanonical.putIfAbsent(gKey, rawGenre)
                    genreWeight[gKey] = (genreWeight[gKey] ?: 0.0) + track.playCount * 1.2
                }
            }
        }

        val hourlyMinutes = hourlyMs.map { it / 60_000f }
        val peakHour = hourlyMinutes.indices.maxByOrNull { idx ->
            hourlyMinutes[idx] + hourlySessions[idx] * 0.25f
        }?.takeIf { hourlyMinutes[it] > 0f || hourlySessions[it] > 0 } ?: TimeOfDaySlot.current().defaultHour()

        val weekdayMinutes = weekdayMs.map { it / 60_000f }
        val peakWeekdayIndex = weekdayMinutes.indices.maxByOrNull { weekdayMinutes[it] } ?: 4

        val topArtists = artistCanonical.keys
            .map { aKey ->
                InsightArtistStat(
                    name = artistCanonical[aKey] ?: aKey,
                    playCount = artistPlays[aKey] ?: 0,
                    listenMs = artistListenMs[aKey] ?: 0L,
                    completions = artistCompletions[aKey] ?: 0,
                    coverArtHint = artistCoverHint[aKey]
                )
            }
            .filter { it.playCount > 0 || it.listenMs > 0L }
            .sortedWith(
                compareByDescending<InsightArtistStat> { it.playCount }
                    .thenByDescending { it.listenMs }
                    .thenBy { it.name.lowercase(Locale.US) }
            )
            .take(30)

        val topSongs = songTitleMap.keys
            .map { key ->
                val tr = songTrackMap[key]
                InsightSongStat(
                    key = key,
                    title = songTitleMap[key].orEmpty(),
                    artist = songArtistMap[key].orEmpty(),
                    album = songAlbumMap[key].orEmpty(),
                    coverArtPath = tr?.coverArtPath,
                    playCount = songPlays[key] ?: 0,
                    listenMs = songListenMs[key] ?: 0L,
                    trackEntity = tr
                )
            }
            .filter { it.playCount > 0 || it.listenMs > 15_000L }
            .sortedWith(
                compareByDescending<InsightSongStat> { it.playCount }
                    .thenByDescending { it.listenMs }
            )
            .take(30)

        val topGenresRaw = genreWeight.entries
            .sortedByDescending { it.value }
            .take(5)
        val totalGenreWeight = topGenresRaw.sumOf { it.value }.coerceAtLeast(0.001)
        val genreShares = topGenresRaw.map { (gKey, w) ->
            val share = (w / totalGenreWeight).toFloat().coerceIn(0.05f, 1f)
            GenreShareStat(
                name = genreCanonical[gKey] ?: gKey,
                share = share,
                percent = (share * 100f).roundToInt().coerceIn(1, 100)
            )
        }

        val streakDays = computeListeningStreakDays(events, nowMs)
        val combinedListenMs = if (timeframe == InsightsTimeframe.ALL_TIME) {
            maxOf(eventListenMs, trackAggregateMs)
        } else {
            eventListenMs
        }

        return ListeningInsightsSnapshot(
            timeframe = timeframe,
            totalListenTimeMs = combinedListenMs,
            totalSessions = scopedEvents.size,
            completedSessions = completedSessions,
            skippedSessions = skippedSessions,
            currentStreakDays = streakDays,
            hourlyMinutes = hourlyMinutes,
            hourlySessions = hourlySessions.toList(),
            peakHour = peakHour,
            peakTimeSlot = TimeOfDaySlot.fromHour(peakHour),
            weekdayMinutes = weekdayMinutes,
            peakWeekdayIndex = peakWeekdayIndex,
            topArtists = topArtists,
            topSongs = topSongs,
            genreShares = genreShares
        )
    }

    private fun computeListeningStreakDays(events: List<ListeningEventEntity>, nowMs: Long): Int {
        if (events.isEmpty()) return 0
        val dayKeys = events.mapTo(mutableSetOf()) { dayBucket(it.startedAt) }
        val today = dayBucket(nowMs)
        var cursor = when {
            today in dayKeys -> today
            (today - 1L) in dayKeys -> today - 1L
            else -> return 0
        }
        var streak = 0
        while (cursor in dayKeys && streak < 365) {
            streak++
            cursor -= 1L
        }
        return streak
    }

    private fun dayBucket(timestampMs: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = timestampMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis / DAY_MS
    }

    private fun TimeOfDaySlot.defaultHour(): Int = when (this) {
        TimeOfDaySlot.MORNING -> 9
        TimeOfDaySlot.AFTERNOON -> 14
        TimeOfDaySlot.EVENING -> 19
        TimeOfDaySlot.LATE_NIGHT -> 22
    }

    private fun normalizeKey(title: String, artist: String): String =
        "${title.trim().lowercase(Locale.US)}|${artist.trim().lowercase(Locale.US)}"
}
