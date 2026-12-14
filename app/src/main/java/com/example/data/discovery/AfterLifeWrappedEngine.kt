package com.example.data.discovery

import com.example.data.local.ListeningEventEntity
import com.example.data.local.TrackEntity
import com.example.data.local.WrappedMonthlyRollupEntity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Deterministic Monthly & Yearly AfterLife Wrapped aggregation engine.
 *
 * Maintains permanent monthly rollups so a full 12-month Yearly Wrapped survives
 * raw listening_events pruning, computes 8 behavioral Listening Archetypes, derives
 * Audio Aura palettes, builds Monthly/Yearly Wrapped reports, and serializes compact
 * rollups for Firestore profile sync and local JSON backup.
 */
object AfterLifeWrappedEngine {

    const val MIN_SESSIONS_FOR_WRAPPED = 3
    const val MAX_STORED_SONGS_PER_MONTH = 250
    const val MAX_STORED_ARTISTS_PER_MONTH = 100
    const val MAX_STORED_GENRES_PER_MONTH = 30
    const val CLOUD_MONTH_MAX_SONG_JSON_CHARS = 131_072
    const val CLOUD_MONTH_MAX_ARTIST_JSON_CHARS = 32_768
    const val CLOUD_MONTH_MAX_GENRE_JSON_CHARS = 8_192

    internal data class MutableSongBucket(
        val key: String,
        var title: String,
        var artist: String,
        var album: String = "",
        var genre: String = "",
        var spotifyTrackId: String? = null,
        var trackId: Long = 0L,
        var playCount: Int = 0,
        var listenMs: Long = 0L,
        var completions: Int = 0,
        var peakDay: Int = 0,
        var peakDayPlays: Int = 0,
        val dayPlayCounts: MutableMap<Int, Int> = mutableMapOf()
    )

    internal data class MutableArtistBucket(
        var name: String,
        var playCount: Int = 0,
        var listenMs: Long = 0L,
        var completions: Int = 0
    )

    internal data class MutableGenreBucket(
        var name: String,
        var listenMs: Long = 0L,
        var playCount: Int = 0
    )

    internal data class ParsedRollup(
        val year: Int,
        val month: Int,
        var totalListenMs: Long,
        var totalSessions: Int,
        var completedSessions: Int,
        var skippedSessions: Int,
        val hourlyMs: LongArray,
        val weekdayMs: LongArray,
        val dailyMs: MutableMap<Int, Long>,
        val songs: MutableMap<String, MutableSongBucket>,
        val artists: MutableMap<String, MutableArtistBucket>,
        val genres: MutableMap<String, MutableGenreBucket>,
        var updatedAtMs: Long
    ) {
        fun toEntity(): WrappedMonthlyRollupEntity {
            val yearMonth = String.format(Locale.US, "%04d-%02d", year, month)
            val hourlyArr = JSONArray().apply { hourlyMs.forEach { put(it) } }
            val weekdayArr = JSONArray().apply { weekdayMs.forEach { put(it) } }
            val dailyObj = JSONObject().apply {
                dailyMs.entries.sortedBy { it.key }.forEach { (day, ms) ->
                    val mins = (ms / 60_000L).coerceAtLeast(if (ms > 0L) 1L else 0L)
                    if (mins > 0L) put(day.toString(), mins)
                }
            }
            val topSongs = songs.values
                .sortedWith(compareByDescending<MutableSongBucket> { it.playCount }.thenByDescending { it.listenMs })
                .take(MAX_STORED_SONGS_PER_MONTH)
            val songsArr = JSONArray().apply {
                topSongs.forEach { s ->
                    val bestDayEntry = s.dayPlayCounts.maxByOrNull { it.value }
                    val resolvedPeakDay = if (bestDayEntry != null && bestDayEntry.value >= s.peakDayPlays) {
                        bestDayEntry.key
                    } else s.peakDay
                    val resolvedPeakPlays = maxOf(s.peakDayPlays, bestDayEntry?.value ?: 0)
                    put(
                        JSONObject().apply {
                            put("k", s.key.take(120))
                            put("t", s.title.take(120))
                            put("a", s.artist.take(120))
                            if (s.album.isNotBlank()) put("al", s.album.take(90))
                            if (s.genre.isNotBlank()) put("g", s.genre.take(40))
                            if (!s.spotifyTrackId.isNullOrBlank()) put("sid", s.spotifyTrackId!!.take(48))
                            if (s.trackId > 0L) put("tid", s.trackId)
                            put("p", s.playCount)
                            put("lm", s.listenMs)
                            if (s.completions > 0) put("c", s.completions)
                            if (resolvedPeakDay > 0) put("pd", resolvedPeakDay)
                            if (resolvedPeakPlays > 0) put("pdp", resolvedPeakPlays)
                        }
                    )
                }
            }
            val topArtists = artists.values
                .sortedWith(compareByDescending<MutableArtistBucket> { it.listenMs }.thenByDescending { it.playCount })
                .take(MAX_STORED_ARTISTS_PER_MONTH)
            val artistsArr = JSONArray().apply {
                topArtists.forEach { a ->
                    put(
                        JSONObject().apply {
                            put("n", a.name.take(90))
                            put("p", a.playCount)
                            put("lm", a.listenMs)
                            if (a.completions > 0) put("c", a.completions)
                        }
                    )
                }
            }
            val topGenres = genres.values
                .sortedWith(compareByDescending<MutableGenreBucket> { it.listenMs }.thenByDescending { it.playCount })
                .take(MAX_STORED_GENRES_PER_MONTH)
            val genresArr = JSONArray().apply {
                topGenres.forEach { g ->
                    put(
                        JSONObject().apply {
                            put("n", g.name.take(48))
                            put("lm", g.listenMs)
                            put("p", g.playCount)
                        }
                    )
                }
            }
            return WrappedMonthlyRollupEntity(
                yearMonth = yearMonth,
                year = year,
                month = month,
                totalListenMs = totalListenMs,
                totalSessions = totalSessions,
                completedSessions = completedSessions,
                skippedSessions = skippedSessions,
                hourlyMsJson = hourlyArr.toString(),
                weekdayMsJson = weekdayArr.toString(),
                dailyMinutesJson = dailyObj.toString(),
                songStatsJson = songsArr.toString(),
                artistStatsJson = artistsArr.toString(),
                genreStatsJson = genresArr.toString(),
                updatedAtMs = updatedAtMs
            )
        }
    }

    fun yearMonthFromTimestamp(timestampMs: Long): Triple<String, Int, Int> {
        val cal = Calendar.getInstance().apply { timeInMillis = timestampMs }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val ym = String.format(Locale.US, "%04d-%02d", year, month)
        return Triple(ym, year, month)
    }

    /**
     * Incrementally applies a single session delta (safe against pause-checkpoint updates on the
     * same sessionKey because callers pass only the newly accrued deltas).
     */
    fun applyEventDelta(
        existing: WrappedMonthlyRollupEntity?,
        event: ListeningEventEntity,
        isNewSession: Boolean,
        listenedDeltaMs: Long,
        completedDelta: Int,
        skippedDelta: Int,
        nowMs: Long = System.currentTimeMillis()
    ): WrappedMonthlyRollupEntity {
        val (_, year, month) = yearMonthFromTimestamp(event.startedAt)
        val parsed = existing?.let { parseRollup(it) } ?: emptyParsedRollup(year, month, nowMs)
        applyEventDeltaInPlace(
            parsed = parsed,
            event = event,
            isNewSession = isNewSession,
            listenedDeltaMs = listenedDeltaMs,
            completedDelta = completedDelta,
            skippedDelta = skippedDelta,
            nowMs = nowMs
        )
        return parsed.toEntity()
    }

    internal fun applyEventDeltaInPlace(
        parsed: ParsedRollup,
        event: ListeningEventEntity,
        isNewSession: Boolean,
        listenedDeltaMs: Long,
        completedDelta: Int,
        skippedDelta: Int,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val cal = Calendar.getInstance().apply { timeInMillis = event.startedAt }
        val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH).coerceIn(1, 31)
        val hour = event.hourOfDay.coerceIn(0, 23)
        val weekdayIdx = calendarDayToMondayIndex(event.dayOfWeek)
        val safeDeltaMs = listenedDeltaMs.coerceAtLeast(0L)

        parsed.totalListenMs += safeDeltaMs
        if (isNewSession) parsed.totalSessions += 1
        parsed.completedSessions += completedDelta.coerceAtLeast(0)
        parsed.skippedSessions += skippedDelta.coerceAtLeast(0)
        parsed.hourlyMs[hour] += safeDeltaMs
        parsed.weekdayMs[weekdayIdx] += safeDeltaMs
        parsed.dailyMs[dayOfMonth] = (parsed.dailyMs[dayOfMonth] ?: 0L) + safeDeltaMs
        parsed.updatedAtMs = nowMs

        val cleanTitle = event.title.trim()
        val cleanArtist = event.artist.trim().ifBlank { "Unknown Artist" }
        if (cleanTitle.isNotBlank()) {
            val songKey = normalizeKey(cleanTitle, cleanArtist)
            val bucket = parsed.songs.getOrPut(songKey) {
                MutableSongBucket(
                    key = songKey,
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = event.album.trim(),
                    genre = event.genre.trim(),
                    spotifyTrackId = event.spotifyTrackId,
                    trackId = event.trackId.coerceAtLeast(0L)
                )
            }
            if (bucket.album.isBlank() && event.album.isNotBlank()) bucket.album = event.album.trim()
            if (bucket.genre.isBlank() && event.genre.isNotBlank()) bucket.genre = event.genre.trim()
            if (bucket.spotifyTrackId.isNullOrBlank() && !event.spotifyTrackId.isNullOrBlank()) {
                bucket.spotifyTrackId = event.spotifyTrackId
            }
            if (bucket.trackId <= 0L && event.trackId > 0L) bucket.trackId = event.trackId
            if (isNewSession && !event.wasSkipped) {
                bucket.playCount += 1
                val updatedDayPlays = (bucket.dayPlayCounts[dayOfMonth] ?: 0) + 1
                bucket.dayPlayCounts[dayOfMonth] = updatedDayPlays
                if (updatedDayPlays >= bucket.peakDayPlays) {
                    bucket.peakDay = dayOfMonth
                    bucket.peakDayPlays = updatedDayPlays
                }
            }
            bucket.listenMs += safeDeltaMs
            bucket.completions += completedDelta.coerceAtLeast(0)
        }

        val splitArtists = UserTasteProfile.splitArtistCredits(cleanArtist)
        for (artistName in splitArtists) {
            val aKey = artistName.lowercase(Locale.US)
            val bucket = parsed.artists.getOrPut(aKey) { MutableArtistBucket(name = artistName) }
            if (isNewSession && !event.wasSkipped) bucket.playCount += 1
            bucket.listenMs += safeDeltaMs
            bucket.completions += completedDelta.coerceAtLeast(0)
        }

        val cleanGenre = event.genre.trim()
        if (cleanGenre.isNotBlank() && !cleanGenre.equals("Unknown", ignoreCase = true) && !event.wasSkipped) {
            val gKey = cleanGenre.lowercase(Locale.US)
            val bucket = parsed.genres.getOrPut(gKey) { MutableGenreBucket(name = cleanGenre) }
            if (isNewSession) bucket.playCount += 1
            bucket.listenMs += safeDeltaMs
        }
    }

    /**
     * Reconstructs monthly rollup rows from a list of historical [ListeningEventEntity] rows
     * in a single in-memory pass (serializing JSON only once per month).
     */
    fun buildRollupsFromEvents(
        events: List<ListeningEventEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): List<WrappedMonthlyRollupEntity> {
        if (events.isEmpty()) return emptyList()
        val byMonth = mutableMapOf<String, ParsedRollup>()
        events.sortedBy { it.startedAt }.forEach { ev ->
            if (ev.startedAt <= 0L) return@forEach
            val (ym, year, month) = yearMonthFromTimestamp(ev.startedAt)
            if (year !in 2000..2100 || month !in 1..12) return@forEach
            val parsed = byMonth.getOrPut(ym) { emptyParsedRollup(year, month, nowMs) }
            applyEventDeltaInPlace(
                parsed = parsed,
                event = ev,
                isNewSession = true,
                listenedDeltaMs = ev.listenedMs.coerceAtLeast(0L),
                completedDelta = if (ev.wasCompleted) 1 else 0,
                skippedDelta = if (ev.wasSkipped) 1 else 0,
                nowMs = nowMs
            )
        }
        return byMonth.values.map { it.toEntity() }.sortedByDescending { it.yearMonth }
    }

    /**
     * Produces a Firestore-safe copy of a [WrappedMonthlyRollupEntity] guaranteed to satisfy
     * per-month document string size bounds while preserving top songs, artists, and genres.
     */
    fun trimRollupForCloudMonthDoc(rollup: WrappedMonthlyRollupEntity): WrappedMonthlyRollupEntity {
        val parsed = parseRollup(rollup)
        val hourlyJson = JSONArray().apply { parsed.hourlyMs.forEach { put(it) } }.toString()
            .takeIf { it.toByteArray(Charsets.UTF_8).size <= 2048 } ?: "[]"
        val weekdayJson = JSONArray().apply { parsed.weekdayMs.forEach { put(it) } }.toString()
            .takeIf { it.toByteArray(Charsets.UTF_8).size <= 1024 } ?: "[]"
        val dailyJson = JSONObject().apply {
            parsed.dailyMs.entries.sortedBy { it.key }.forEach { (day, ms) ->
                val mins = (ms / 60_000L).coerceAtLeast(if (ms > 0L) 1L else 0L)
                if (mins > 0L) put(day.toString(), mins)
            }
        }.toString().takeIf { it.toByteArray(Charsets.UTF_8).size <= 2048 } ?: "{}"

        val songsArr = JSONArray()
        var songsBytes = 2
        val topSongs = parsed.songs.values
            .sortedWith(compareByDescending<MutableSongBucket> { it.playCount }.thenByDescending { it.listenMs })
            .take(MAX_STORED_SONGS_PER_MONTH)
        for (s in topSongs) {
            val bestDayEntry = s.dayPlayCounts.maxByOrNull { it.value }
            val resolvedPeakDay = if (bestDayEntry != null && bestDayEntry.value >= s.peakDayPlays) {
                bestDayEntry.key
            } else s.peakDay
            val resolvedPeakPlays = maxOf(s.peakDayPlays, bestDayEntry?.value ?: 0)
            val obj = JSONObject().apply {
                put("k", s.key.take(120))
                put("t", s.title.take(120))
                put("a", s.artist.take(120))
                if (s.album.isNotBlank()) put("al", s.album.take(90))
                if (s.genre.isNotBlank()) put("g", s.genre.take(40))
                if (!s.spotifyTrackId.isNullOrBlank()) put("sid", s.spotifyTrackId!!.take(48))
                if (s.trackId > 0L) put("tid", s.trackId)
                put("p", s.playCount)
                put("lm", s.listenMs)
                if (s.completions > 0) put("c", s.completions)
                if (resolvedPeakDay > 0) put("pd", resolvedPeakDay)
                if (resolvedPeakPlays > 0) put("pdp", resolvedPeakPlays)
            }
            val bytes = obj.toString().toByteArray(Charsets.UTF_8).size + 1
            if (songsBytes + bytes > CLOUD_MONTH_MAX_SONG_JSON_CHARS) break
            songsArr.put(obj)
            songsBytes += bytes
        }

        val artistsArr = JSONArray()
        var artistsBytes = 2
        val topArtists = parsed.artists.values
            .sortedWith(compareByDescending<MutableArtistBucket> { it.listenMs }.thenByDescending { it.playCount })
            .take(MAX_STORED_ARTISTS_PER_MONTH)
        for (a in topArtists) {
            val obj = JSONObject().apply {
                put("n", a.name.take(90))
                put("p", a.playCount)
                put("lm", a.listenMs)
                if (a.completions > 0) put("c", a.completions)
            }
            val bytes = obj.toString().toByteArray(Charsets.UTF_8).size + 1
            if (artistsBytes + bytes > CLOUD_MONTH_MAX_ARTIST_JSON_CHARS) break
            artistsArr.put(obj)
            artistsBytes += bytes
        }

        val genresArr = JSONArray()
        var genresBytes = 2
        val topGenres = parsed.genres.values
            .sortedWith(compareByDescending<MutableGenreBucket> { it.listenMs }.thenByDescending { it.playCount })
            .take(MAX_STORED_GENRES_PER_MONTH)
        for (g in topGenres) {
            val obj = JSONObject().apply {
                put("n", g.name.take(48))
                put("lm", g.listenMs)
                put("p", g.playCount)
            }
            val bytes = obj.toString().toByteArray(Charsets.UTF_8).size + 1
            if (genresBytes + bytes > CLOUD_MONTH_MAX_GENRE_JSON_CHARS) break
            genresArr.put(obj)
            genresBytes += bytes
        }

        return rollup.copy(
            hourlyMsJson = hourlyJson,
            weekdayMsJson = weekdayJson,
            dailyMinutesJson = dailyJson,
            songStatsJson = songsArr.toString(),
            artistStatsJson = artistsArr.toString(),
            genreStatsJson = genresArr.toString()
        )
    }

    /**
     * Safe multi-device merge using monotonic max reconciliation so cloud sync never regresses
     * or double-counts an existing month's history.
     */
    fun mergeRollups(
        local: WrappedMonthlyRollupEntity?,
        incoming: WrappedMonthlyRollupEntity
    ): WrappedMonthlyRollupEntity {
        if (local == null) return incoming
        val a = parseRollup(local)
        val b = parseRollup(incoming)

        a.totalListenMs = maxOf(a.totalListenMs, b.totalListenMs)
        a.totalSessions = maxOf(a.totalSessions, b.totalSessions)
        a.completedSessions = maxOf(a.completedSessions, b.completedSessions)
        a.skippedSessions = maxOf(a.skippedSessions, b.skippedSessions)
        for (i in 0 until 24) a.hourlyMs[i] = maxOf(a.hourlyMs[i], b.hourlyMs[i])
        for (i in 0 until 7) a.weekdayMs[i] = maxOf(a.weekdayMs[i], b.weekdayMs[i])
        b.dailyMs.forEach { (day, ms) -> a.dailyMs[day] = maxOf(a.dailyMs[day] ?: 0L, ms) }

        b.songs.forEach { (key, bs) ->
            val target = a.songs[key]
            if (target == null) {
                a.songs[key] = bs
            } else {
                target.playCount = maxOf(target.playCount, bs.playCount)
                target.listenMs = maxOf(target.listenMs, bs.listenMs)
                target.completions = maxOf(target.completions, bs.completions)
                if (bs.peakDayPlays > target.peakDayPlays) {
                    target.peakDay = bs.peakDay
                    target.peakDayPlays = bs.peakDayPlays
                }
                if (target.trackId <= 0L && bs.trackId > 0L) target.trackId = bs.trackId
                if (target.spotifyTrackId.isNullOrBlank() && !bs.spotifyTrackId.isNullOrBlank()) {
                    target.spotifyTrackId = bs.spotifyTrackId
                }
            }
        }
        b.artists.forEach { (key, ba) ->
            val target = a.artists[key]
            if (target == null) {
                a.artists[key] = ba
            } else {
                target.playCount = maxOf(target.playCount, ba.playCount)
                target.listenMs = maxOf(target.listenMs, ba.listenMs)
                target.completions = maxOf(target.completions, ba.completions)
            }
        }
        b.genres.forEach { (key, bg) ->
            val target = a.genres[key]
            if (target == null) {
                a.genres[key] = bg
            } else {
                target.playCount = maxOf(target.playCount, bg.playCount)
                target.listenMs = maxOf(target.listenMs, bg.listenMs)
            }
        }
        a.updatedAtMs = maxOf(a.updatedAtMs, b.updatedAtMs)
        return a.toEntity()
    }

    /**
     * Compact JSON encoding of monthly rollups (up to 24 months, bounded for Firestore profile sync).
     */
    fun encodeRollupsForCloud(
        rollups: List<WrappedMonthlyRollupEntity>,
        maxChars: Int = 22_000
    ): JSONArray {
        val arr = JSONArray()
        var chars = 2
        for (r in rollups.sortedByDescending { it.yearMonth }.take(24)) {
            val parsed = parseRollup(r)
            val obj = JSONObject().apply {
                put("ym", r.yearMonth)
                put("y", r.year)
                put("m", r.month)
                put("lm", r.totalListenMs)
                put("ts", r.totalSessions)
                put("cs", r.completedSessions)
                put("ss", r.skippedSessions)
                put("hr", JSONArray().apply { parsed.hourlyMs.forEach { put(it / 1000L) } }) // seconds
                put("wd", JSONArray().apply { parsed.weekdayMs.forEach { put(it / 1000L) } })
                put("dm", JSONObject(r.dailyMinutesJson.ifBlank { "{}" }))
                put("sg", JSONArray().apply {
                    parsed.songs.values
                        .sortedWith(compareByDescending<MutableSongBucket> { it.playCount }.thenByDescending { it.listenMs })
                        .take(15)
                        .forEach { s ->
                            put(JSONObject().apply {
                                put("t", s.title.take(70))
                                put("a", s.artist.take(70))
                                if (s.genre.isNotBlank()) put("g", s.genre.take(30))
                                put("p", s.playCount)
                                put("lm", s.listenMs)
                                if (s.completions > 0) put("c", s.completions)
                                if (s.peakDay > 0) put("pd", s.peakDay)
                                if (s.peakDayPlays > 0) put("pdp", s.peakDayPlays)
                            })
                        }
                })
                put("ar", JSONArray().apply {
                    parsed.artists.values
                        .sortedWith(compareByDescending<MutableArtistBucket> { it.listenMs }.thenByDescending { it.playCount })
                        .take(10)
                        .forEach { a ->
                            put(JSONObject().apply {
                                put("n", a.name.take(60))
                                put("p", a.playCount)
                                put("lm", a.listenMs)
                                if (a.completions > 0) put("c", a.completions)
                            })
                        }
                })
                put("gn", JSONArray().apply {
                    parsed.genres.values
                        .sortedByDescending { it.listenMs }
                        .take(6)
                        .forEach { g ->
                            put(JSONObject().apply {
                                put("n", g.name.take(32))
                                put("lm", g.listenMs)
                                put("p", g.playCount)
                            })
                        }
                })
            }
            val serializedLen = obj.toString().length + 1
            if (chars + serializedLen > maxChars) break
            arr.put(obj)
            chars += serializedLen
        }
        return arr
    }

    fun decodeRollupsFromCloud(arr: JSONArray?): List<WrappedMonthlyRollupEntity> {
        if (arr == null || arr.length() == 0) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val year = obj.optInt("y", 0)
                val month = obj.optInt("m", 0)
                if (year !in 2000..2100 || month !in 1..12) continue
                val parsed = emptyParsedRollup(year, month, System.currentTimeMillis())
                parsed.totalListenMs = obj.optLong("lm", 0L).coerceAtLeast(0L)
                parsed.totalSessions = obj.optInt("ts", 0).coerceAtLeast(0)
                parsed.completedSessions = obj.optInt("cs", 0).coerceAtLeast(0)
                parsed.skippedSessions = obj.optInt("ss", 0).coerceAtLeast(0)

                val hrArr = obj.optJSONArray("hr")
                if (hrArr != null) {
                    for (h in 0 until minOf(24, hrArr.length())) {
                        parsed.hourlyMs[h] = hrArr.optLong(h, 0L).coerceAtLeast(0L) * 1000L
                    }
                }
                val wdArr = obj.optJSONArray("wd")
                if (wdArr != null) {
                    for (w in 0 until minOf(7, wdArr.length())) {
                        parsed.weekdayMs[w] = wdArr.optLong(w, 0L).coerceAtLeast(0L) * 1000L
                    }
                }
                val dmObj = obj.optJSONObject("dm")
                if (dmObj != null) {
                    val keys = dmObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val d = k.toIntOrNull() ?: continue
                        val mins = dmObj.optLong(k, 0L).coerceAtLeast(0L)
                        if (d in 1..31 && mins > 0L) parsed.dailyMs[d] = mins * 60_000L
                    }
                }
                val sgArr = obj.optJSONArray("sg")
                if (sgArr != null) {
                    for (j in 0 until sgArr.length()) {
                        val s = sgArr.optJSONObject(j) ?: continue
                        val title = s.optString("t").trim()
                        if (title.isBlank()) continue
                        val artist = s.optString("a", "Unknown Artist").trim()
                        val key = normalizeKey(title, artist)
                        parsed.songs[key] = MutableSongBucket(
                            key = key,
                            title = title,
                            artist = artist,
                            genre = s.optString("g", ""),
                            playCount = s.optInt("p", 0).coerceAtLeast(0),
                            listenMs = s.optLong("lm", 0L).coerceAtLeast(0L),
                            completions = s.optInt("c", 0).coerceAtLeast(0),
                            peakDay = s.optInt("pd", 0),
                            peakDayPlays = s.optInt("pdp", 0)
                        )
                    }
                }
                val arArr = obj.optJSONArray("ar")
                if (arArr != null) {
                    for (j in 0 until arArr.length()) {
                        val a = arArr.optJSONObject(j) ?: continue
                        val name = a.optString("n").trim()
                        if (name.isBlank()) continue
                        parsed.artists[name.lowercase(Locale.US)] = MutableArtistBucket(
                            name = name,
                            playCount = a.optInt("p", 0).coerceAtLeast(0),
                            listenMs = a.optLong("lm", 0L).coerceAtLeast(0L),
                            completions = a.optInt("c", 0).coerceAtLeast(0)
                        )
                    }
                }
                val gnArr = obj.optJSONArray("gn")
                if (gnArr != null) {
                    for (j in 0 until gnArr.length()) {
                        val g = gnArr.optJSONObject(j) ?: continue
                        val name = g.optString("n").trim()
                        if (name.isBlank()) continue
                        parsed.genres[name.lowercase(Locale.US)] = MutableGenreBucket(
                            name = name,
                            listenMs = g.optLong("lm", 0L).coerceAtLeast(0L),
                            playCount = g.optInt("p", 0).coerceAtLeast(0)
                        )
                    }
                }
                add(parsed.toEntity())
            }
        }
    }

    fun buildMonthlyReport(
        rollup: WrappedMonthlyRollupEntity,
        tracks: List<TrackEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): WrappedReport {
        val period = WrappedPeriod.Monthly(rollup.year, rollup.month)
        val (_, curYear, curMonth) = yearMonthFromTimestamp(nowMs)
        val isInProgress = rollup.year == curYear && rollup.month == curMonth
        val parsed = parseRollup(rollup)
        return buildReportFromAggregates(
            period = period,
            isInProgress = isInProgress,
            totalListenMs = parsed.totalListenMs,
            totalSessions = parsed.totalSessions,
            completedSessions = parsed.completedSessions,
            skippedSessions = parsed.skippedSessions,
            hourlyMs = parsed.hourlyMs,
            weekdayMs = parsed.weekdayMs,
            activeDayEpochKeys = parsed.dailyMs.keys.map { day ->
                toDayOrdinal(rollup.year, rollup.month, day)
            }.toSet(),
            peakDayLabel = parsed.dailyMs.maxByOrNull { it.value }?.key?.let { day ->
                "${period.monthShortName} $day"
            },
            peakDayMinutes = ((parsed.dailyMs.values.maxOrNull() ?: 0L) / 60_000L).coerceAtLeast(0L),
            songs = parsed.songs.values.toList(),
            artists = parsed.artists.values.toList(),
            genres = parsed.genres.values.toList(),
            monthShortNameForSongs = period.monthShortName,
            monthlyEras = emptyList(),
            monthsAtNumberOneByArtist = emptyMap(),
            tracks = tracks
        )
    }

    fun buildYearlyReport(
        year: Int,
        monthRollups: List<WrappedMonthlyRollupEntity>,
        tracks: List<TrackEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): WrappedReport {
        val period = WrappedPeriod.Yearly(year)
        val (_, curYear, _) = yearMonthFromTimestamp(nowMs)
        val isInProgress = year == curYear

        val hourlyMs = LongArray(24)
        val weekdayMs = LongArray(7)
        val combinedSongs = mutableMapOf<String, MutableSongBucket>()
        val combinedArtists = mutableMapOf<String, MutableArtistBucket>()
        val combinedGenres = mutableMapOf<String, MutableGenreBucket>()
        val activeDayOrdinals = mutableSetOf<Int>()
        val monthsAtNumberOne = mutableMapOf<String, Int>()

        var totalListenMs = 0L
        var totalSessions = 0
        var completedSessions = 0
        var skippedSessions = 0
        var peakDayLabel: String? = null
        var peakDayMs = 0L

        val byMonth = monthRollups.filter { it.year == year }.associateBy { it.month }
        val monthlyEras = buildList {
            for (m in 1..12) {
                val r = byMonth[m]
                if (r == null) {
                    add(
                        WrappedMonthlyEra(
                            year = year,
                            month = m,
                            monthShortLabel = WrappedPeriod.MONTH_SHORT_NAMES[m - 1],
                            seasonLabel = seasonForMonth(m),
                            listenMinutes = 0L,
                            sessionCount = 0,
                            topArtist = null,
                            topGenre = null,
                            topSongTitle = null,
                            auraArgb = 0xFF334155L
                        )
                    )
                    continue
                }
                val p = parseRollup(r)
                totalListenMs += p.totalListenMs
                totalSessions += p.totalSessions
                completedSessions += p.completedSessions
                skippedSessions += p.skippedSessions
                for (h in 0 until 24) hourlyMs[h] += p.hourlyMs[h]
                for (w in 0 until 7) weekdayMs[w] += p.weekdayMs[w]
                p.dailyMs.forEach { (day, ms) ->
                    activeDayOrdinals += toDayOrdinal(year, m, day)
                    if (ms > peakDayMs) {
                        peakDayMs = ms
                        peakDayLabel = "${WrappedPeriod.MONTH_SHORT_NAMES[m - 1]} $day"
                    }
                }
                p.songs.forEach { (key, s) ->
                    val target = combinedSongs.getOrPut(key) {
                        MutableSongBucket(
                            key = s.key,
                            title = s.title,
                            artist = s.artist,
                            album = s.album,
                            genre = s.genre,
                            spotifyTrackId = s.spotifyTrackId,
                            trackId = s.trackId
                        )
                    }
                    target.playCount += s.playCount
                    target.listenMs += s.listenMs
                    target.completions += s.completions
                    if (s.peakDayPlays > target.peakDayPlays) {
                        target.peakDay = m * 100 + s.peakDay
                        target.peakDayPlays = s.peakDayPlays
                    }
                    if (target.trackId <= 0L && s.trackId > 0L) target.trackId = s.trackId
                }
                p.artists.forEach { (key, a) ->
                    val target = combinedArtists.getOrPut(key) { MutableArtistBucket(name = a.name) }
                    target.playCount += a.playCount
                    target.listenMs += a.listenMs
                    target.completions += a.completions
                }
                p.genres.forEach { (key, g) ->
                    val target = combinedGenres.getOrPut(key) { MutableGenreBucket(name = g.name) }
                    target.playCount += g.playCount
                    target.listenMs += g.listenMs
                }

                val leadArtist = p.artists.values
                    .sortedWith(compareByDescending<MutableArtistBucket> { it.listenMs }.thenByDescending { it.playCount })
                    .firstOrNull()?.name
                if (!leadArtist.isNullOrBlank()) {
                    val lk = leadArtist.lowercase(Locale.US)
                    monthsAtNumberOne[lk] = (monthsAtNumberOne[lk] ?: 0) + 1
                }
                val leadSong = p.songs.values
                    .sortedWith(compareByDescending<MutableSongBucket> { it.playCount }.thenByDescending { it.listenMs })
                    .firstOrNull()?.title
                val leadGenre = p.genres.values.maxByOrNull { it.listenMs }?.name
                val monthPeakHour = p.hourlyMs.indices.maxByOrNull { p.hourlyMs[it] } ?: 20
                val monthArchetype = classifyArchetype(
                    totalSessions = p.totalSessions,
                    completedSessions = p.completedSessions,
                    skippedSessions = p.skippedSessions,
                    uniqueArtists = p.artists.size,
                    top5SongPlays = p.songs.values.sortedByDescending { it.playCount }.take(5).sumOf { it.playCount },
                    totalSongPlays = p.songs.values.sumOf { it.playCount },
                    genreCount = p.genres.size,
                    peakSlot = TimeOfDaySlot.fromHour(monthPeakHour),
                    weekdayMs = p.weekdayMs
                )
                add(
                    WrappedMonthlyEra(
                        year = year,
                        month = m,
                        monthShortLabel = WrappedPeriod.MONTH_SHORT_NAMES[m - 1],
                        seasonLabel = seasonForMonth(m),
                        listenMinutes = (p.totalListenMs / 60_000L).coerceAtLeast(0L),
                        sessionCount = p.totalSessions,
                        topArtist = leadArtist,
                        topGenre = leadGenre,
                        topSongTitle = leadSong,
                        auraArgb = monthArchetype.primaryAuraArgb
                    )
                )
            }
        }

        return buildReportFromAggregates(
            period = period,
            isInProgress = isInProgress,
            totalListenMs = totalListenMs,
            totalSessions = totalSessions,
            completedSessions = completedSessions,
            skippedSessions = skippedSessions,
            hourlyMs = hourlyMs,
            weekdayMs = weekdayMs,
            activeDayEpochKeys = activeDayOrdinals,
            peakDayLabel = peakDayLabel,
            peakDayMinutes = (peakDayMs / 60_000L).coerceAtLeast(0L),
            songs = combinedSongs.values.toList(),
            artists = combinedArtists.values.toList(),
            genres = combinedGenres.values.toList(),
            monthShortNameForSongs = null,
            monthlyEras = monthlyEras,
            monthsAtNumberOneByArtist = monthsAtNumberOne,
            tracks = tracks
        )
    }

    fun buildArchiveState(
        rollups: List<WrappedMonthlyRollupEntity>,
        tracks: List<TrackEntity>,
        dismissedBannerKey: String,
        nowMs: Long = System.currentTimeMillis()
    ): WrappedArchiveState {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val curYear = cal.get(Calendar.YEAR)
        val curMonth = cal.get(Calendar.MONTH) + 1
        val curDayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
        val curYm = String.format(Locale.US, "%04d-%02d", curYear, curMonth)

        val currentMonthSessions = rollups.firstOrNull { it.yearMonth == curYm }?.totalSessions ?: 0
        val qualifyingRollups = rollups
            .filter { it.totalSessions >= MIN_SESSIONS_FOR_WRAPPED }
            .sortedByDescending { it.yearMonth }

        val monthlyEntries = qualifyingRollups.map { r ->
            val report = buildMonthlyReport(r, tracks, nowMs)
            val monthPeriod = report.period as WrappedPeriod.Monthly
            WrappedArchiveEntry(
                period = monthPeriod,
                title = if (report.isInProgress) "${monthPeriod.monthFullName} So Far" else monthPeriod.displayTitle,
                subtitle = "${report.formattedDuration} • ${report.archetype.title}",
                isInProgress = report.isInProgress,
                totalMinutes = report.totalMinutes,
                totalSessions = report.totalSessions,
                topArtistName = report.topArtists.firstOrNull()?.name,
                topSongTitle = report.topSongs.firstOrNull()?.title,
                coverArtHint = report.topSongs.firstOrNull()?.coverArtPath
                    ?: report.topArtists.firstOrNull()?.coverArtHint,
                aura = report.aura
            )
        }

        val yearsWithData = rollups
            .groupBy { it.year }
            .filter { (_, list) -> list.sumOf { it.totalSessions } >= MIN_SESSIONS_FOR_WRAPPED }
            .keys
            .sortedDescending()

        val yearlyEntries = yearsWithData.map { yr ->
            val report = buildYearlyReport(yr, rollups, tracks, nowMs)
            WrappedArchiveEntry(
                period = report.period,
                title = if (report.isInProgress) "$yr So Far" else "$yr Wrapped",
                subtitle = "${report.formattedDuration} • ${report.uniqueArtistCount} artists",
                isInProgress = report.isInProgress,
                totalMinutes = report.totalMinutes,
                totalSessions = report.totalSessions,
                topArtistName = report.topArtists.firstOrNull()?.name,
                topSongTitle = report.topSongs.firstOrNull()?.title,
                coverArtHint = report.topSongs.firstOrNull()?.coverArtPath
                    ?: report.topArtists.firstOrNull()?.coverArtHint,
                aura = report.aura
            )
        }

        // Contextual Home highlight banner:
        // 1. Year-end drop in December (from Dec 1 onward) or early January (first 14 days for previous year)
        // 2. Fresh completed previous month during the first 7 days of the new month
        // 3. Otherwise, surface current month "So Far" once user hits 10+ sessions if not dismissed
        val prevCal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.MONTH, -1)
        }
        val prevYear = prevCal.get(Calendar.YEAR)
        val prevMonth = prevCal.get(Calendar.MONTH) + 1
        val prevMonthPeriod = WrappedPeriod.Monthly(prevYear, prevMonth)

        val candidateHighlight: WrappedBannerHighlight? = when {
            curMonth == 12 && yearlyEntries.any { it.period.year == curYear } -> {
                val entry = yearlyEntries.first { it.period.year == curYear }
                WrappedBannerHighlight(
                    bannerKey = "home_${entry.period.key}",
                    period = entry.period,
                    eyebrow = "AFTERLIFE WRAPPED",
                    headline = "Your $curYear Wrapped is here",
                    subtitle = "${entry.totalMinutes} mins • ${entry.topArtistName ?: "Your top sound"} led your year",
                    coverArtHint = entry.coverArtHint,
                    aura = entry.aura
                )
            }
            curMonth == 1 && curDayOfMonth <= 14 && yearlyEntries.any { it.period.year == curYear - 1 } -> {
                val entry = yearlyEntries.first { it.period.year == curYear - 1 }
                WrappedBannerHighlight(
                    bannerKey = "home_${entry.period.key}",
                    period = entry.period,
                    eyebrow = "YEAR IN REVIEW",
                    headline = "Your ${curYear - 1} Wrapped is ready",
                    subtitle = "${entry.totalMinutes} mins • Relive your year in music",
                    coverArtHint = entry.coverArtHint,
                    aura = entry.aura
                )
            }
            curDayOfMonth <= 7 && monthlyEntries.any { it.period == prevMonthPeriod } -> {
                val entry = monthlyEntries.first { it.period == prevMonthPeriod }
                WrappedBannerHighlight(
                    bannerKey = "home_${entry.period.key}",
                    period = entry.period,
                    eyebrow = "MONTHLY WRAPPED",
                    headline = "Your ${prevMonthPeriod.monthFullName} Wrapped is ready",
                    subtitle = "${entry.totalMinutes} mins • Tap to watch your story",
                    coverArtHint = entry.coverArtHint,
                    aura = entry.aura
                )
            }
            monthlyEntries.firstOrNull()?.let { it.totalSessions >= 8 } == true -> {
                val entry = monthlyEntries.first()
                WrappedBannerHighlight(
                    bannerKey = "home_${entry.period.key}",
                    period = entry.period,
                    eyebrow = "AFTERLIFE WRAPPED",
                    headline = "${entry.title} is ready",
                    subtitle = "${entry.totalMinutes} mins • ${entry.topArtistName ?: "Watch your music story"}",
                    coverArtHint = entry.coverArtHint,
                    aura = entry.aura
                )
            }
            else -> null
        }

        val activeHighlight = candidateHighlight?.takeIf { it.bannerKey != dismissedBannerKey }

        return WrappedArchiveState(
            yearlyEntries = yearlyEntries,
            monthlyEntries = monthlyEntries,
            homeHighlight = activeHighlight,
            currentMonthSessionCount = currentMonthSessions,
            minSessionsToUnlock = MIN_SESSIONS_FOR_WRAPPED
        )
    }

    internal fun classifyArchetype(
        totalSessions: Int,
        completedSessions: Int,
        skippedSessions: Int,
        uniqueArtists: Int,
        top5SongPlays: Int,
        totalSongPlays: Int,
        genreCount: Int,
        peakSlot: TimeOfDaySlot,
        weekdayMs: LongArray
    ): ListeningArchetype {
        val safeSessions = totalSessions.coerceAtLeast(1)
        val completionRate = completedSessions.toFloat() / safeSessions.toFloat()
        val skipRate = skippedSessions.toFloat() / safeSessions.toFloat()
        val diversityRatio = uniqueArtists.toFloat() / safeSessions.toFloat()
        val repeatConcentration = if (totalSongPlays > 0) top5SongPlays.toFloat() / totalSongPlays.toFloat() else 0f
        val totalWeekMs = weekdayMs.sum().coerceAtLeast(1L)
        val weekendShare = (weekdayMs[5] + weekdayMs[6]).toFloat() / totalWeekMs.toFloat()

        return when {
            peakSlot == TimeOfDaySlot.LATE_NIGHT && repeatConcentration >= 0.35f -> ListeningArchetype.MIDNIGHT_LOYALIST
            totalSessions >= 8 && completionRate >= 0.85f && skipRate <= 0.08f -> ListeningArchetype.PURE_COMPLETIONIST
            totalSessions >= 8 && repeatConcentration >= 0.58f -> ListeningArchetype.REPLAY_ARCHITECT
            totalSessions >= 8 && diversityRatio >= 0.52f -> ListeningArchetype.SONIC_EXPLORER
            totalSessions >= 8 && weekendShare >= 0.48f -> ListeningArchetype.WEEKEND_RITUALIST
            peakSlot == TimeOfDaySlot.MORNING -> ListeningArchetype.DAWN_ENERGIZER
            peakSlot == TimeOfDaySlot.EVENING -> ListeningArchetype.GOLDEN_HOUR_DRIFTER
            genreCount >= 5 -> ListeningArchetype.GENRE_NOMAD
            else -> ListeningArchetype.MIDNIGHT_LOYALIST
        }
    }

    private fun buildReportFromAggregates(
        period: WrappedPeriod,
        isInProgress: Boolean,
        totalListenMs: Long,
        totalSessions: Int,
        completedSessions: Int,
        skippedSessions: Int,
        hourlyMs: LongArray,
        weekdayMs: LongArray,
        activeDayEpochKeys: Set<Int>,
        peakDayLabel: String?,
        peakDayMinutes: Long,
        songs: List<MutableSongBucket>,
        artists: List<MutableArtistBucket>,
        genres: List<MutableGenreBucket>,
        monthShortNameForSongs: String?,
        monthlyEras: List<WrappedMonthlyEra>,
        monthsAtNumberOneByArtist: Map<String, Int>,
        tracks: List<TrackEntity>
    ): WrappedReport {
        val trackById = tracks.associateBy { it.id }
        val trackByCatalog = tracks.mapNotNull { t -> t.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { it to t } }.toMap()
        val trackByNormKey = mutableMapOf<String, TrackEntity>()
        val artistCoverHint = mutableMapOf<String, String>()
        for (t in tracks) {
            val k = normalizeKey(t.title, t.artist)
            trackByNormKey.putIfAbsent(k, t)
            val art = t.coverArtPath?.takeIf { it.isNotBlank() } ?: t.remoteCoverUrl?.takeIf { it.isNotBlank() }
            if (art != null) {
                UserTasteProfile.splitArtistCredits(t.artist).forEach { aName ->
                    artistCoverHint.putIfAbsent(aName.lowercase(Locale.US), art)
                }
            }
        }

        val topSongs = songs
            .filter { it.playCount > 0 || it.listenMs > 0L }
            .sortedWith(compareByDescending<MutableSongBucket> { it.playCount }.thenByDescending { it.listenMs })
            .take(25)
            .map { s ->
                val matchedTrack = (if (s.trackId > 0L) trackById[s.trackId] else null)
                    ?: s.spotifyTrackId?.let { trackByCatalog[it] }
                    ?: trackByNormKey[s.key]
                val songPeakLabel = when {
                    s.peakDay <= 0 -> null
                    monthShortNameForSongs != null -> "$monthShortNameForSongs ${s.peakDay}"
                    s.peakDay > 100 -> {
                        val m = (s.peakDay / 100).coerceIn(1, 12)
                        val d = (s.peakDay % 100).coerceIn(1, 31)
                        "${WrappedPeriod.MONTH_SHORT_NAMES[m - 1]} $d"
                    }
                    else -> null
                }
                WrappedSongStat(
                    key = s.key,
                    title = matchedTrack?.title ?: s.title,
                    artist = matchedTrack?.artist ?: s.artist,
                    album = matchedTrack?.album?.ifBlank { s.album } ?: s.album,
                    genre = matchedTrack?.genre?.ifBlank { s.genre } ?: s.genre,
                    spotifyTrackId = matchedTrack?.spotifyTrackId ?: s.spotifyTrackId,
                    trackId = matchedTrack?.id ?: s.trackId,
                    coverArtPath = matchedTrack?.coverArtPath ?: matchedTrack?.remoteCoverUrl,
                    playCount = s.playCount.coerceAtLeast(1),
                    listenMs = s.listenMs,
                    completions = s.completions,
                    peakDayLabel = songPeakLabel,
                    peakDayPlays = s.peakDayPlays,
                    trackEntity = matchedTrack
                )
            }

        val totalArtistMs = artists.sumOf { it.listenMs }.coerceAtLeast(1L)
        val topArtists = artists
            .filter { it.playCount > 0 || it.listenMs > 0L }
            .sortedWith(compareByDescending<MutableArtistBucket> { it.listenMs }.thenByDescending { it.playCount })
            .take(10)
            .map { a ->
                val aKey = a.name.lowercase(Locale.US)
                val sharePct = ((a.listenMs * 100.0) / totalArtistMs.toDouble()).roundToInt().coerceIn(1, 100)
                WrappedArtistStat(
                    name = a.name,
                    playCount = a.playCount.coerceAtLeast(1),
                    listenMs = a.listenMs,
                    completions = a.completions,
                    sharePercent = sharePct,
                    monthsAtNumberOne = monthsAtNumberOneByArtist[aKey] ?: 0,
                    coverArtHint = artistCoverHint[aKey]
                )
            }

        val totalGenreMs = genres.sumOf { it.listenMs }.coerceAtLeast(1L)
        val topGenres = genres
            .filter { it.listenMs > 0L || it.playCount > 0 }
            .sortedWith(compareByDescending<MutableGenreBucket> { it.listenMs }.thenByDescending { it.playCount })
            .take(6)
            .map { g ->
                val share = (g.listenMs.toFloat() / totalGenreMs.toFloat()).coerceIn(0f, 1f)
                WrappedGenreStat(
                    name = g.name,
                    listenMs = g.listenMs,
                    playCount = g.playCount,
                    share = share,
                    percent = (share * 100f).roundToInt().coerceAtLeast(1)
                )
            }

        val peakHour = hourlyMs.indices.maxByOrNull { hourlyMs[it] } ?: 20
        val peakSlot = TimeOfDaySlot.fromHour(peakHour)
        val longestStreak = computeLongestStreak(activeDayEpochKeys)

        val totalSongPlays = songs.sumOf { it.playCount }
        val top5SongPlays = topSongs.take(5).sumOf { it.playCount }
        val archetype = classifyArchetype(
            totalSessions = totalSessions,
            completedSessions = completedSessions,
            skippedSessions = skippedSessions,
            uniqueArtists = artists.size,
            top5SongPlays = top5SongPlays,
            totalSongPlays = totalSongPlays,
            genreCount = genres.size,
            peakSlot = peakSlot,
            weekdayMs = weekdayMs
        )

        val completionPct = if (totalSessions > 0) ((completedSessions * 100) / totalSessions).coerceIn(0, 100) else 0
        val archetypeProof = when (archetype) {
            ListeningArchetype.MIDNIGHT_LOYALIST -> "Peaked around ${formatHourShort(peakHour)} with loyal replays"
            ListeningArchetype.GOLDEN_HOUR_DRIFTER -> "Peaked in the evening (${formatHourShort(peakHour)}) • $completionPct% finished"
            ListeningArchetype.DAWN_ENERGIZER -> "Morning sessions led your rhythm • ${longestStreak}d best streak"
            ListeningArchetype.SONIC_EXPLORER -> "Explored ${artists.size} artists across $totalSessions sessions"
            ListeningArchetype.REPLAY_ARCHITECT -> "Top 5 songs powered ${if (totalSongPlays > 0) (top5SongPlays * 100 / totalSongPlays) else 0}% of your plays"
            ListeningArchetype.PURE_COMPLETIONIST -> "$completionPct% of songs listened all the way through"
            ListeningArchetype.WEEKEND_RITUALIST -> "Weekends carried your longest listening marathons"
            ListeningArchetype.GENRE_NOMAD -> "Moved across ${genres.size.coerceAtLeast(1)} distinct genres"
        }

        val aura = AudioAuraSpec(
            moodTitle = archetype.moodLabel,
            primaryArgb = archetype.primaryAuraArgb,
            secondaryArgb = archetype.secondaryAuraArgb,
            tertiaryArgb = archetype.tertiaryAuraArgb
        )

        val totalMins = (totalListenMs / 60_000L).coerceAtLeast(0L)
        val milestones = buildList {
            if (totalMins >= 60L) {
                val badge = when {
                    totalMins >= 10_000L -> "10K+ MIN"
                    totalMins >= 5_000L -> "5K+ MIN"
                    totalMins >= 1_000L -> "1K+ MIN"
                    totalMins >= 500L -> "500+ MIN"
                    else -> "${totalMins}m"
                }
                add(WrappedMilestone("Time Well Spent", "$totalMins minutes of music", badge))
            }
            if (longestStreak >= 3) {
                add(WrappedMilestone("Unbroken Streak", "$longestStreak consecutive listening days", "${longestStreak}D STREAK"))
            }
            if (artists.size >= 10) {
                add(WrappedMilestone("Wide Radar", "${artists.size} unique artists played", "${artists.size} ARTISTS"))
            }
            if (completionPct >= 80 && totalSessions >= 5) {
                add(WrappedMilestone("Deep Listener", "$completionPct% full-track completion", "$completionPct% FULL"))
            }
            if (topSongs.firstOrNull()?.let { it.playCount >= 5 } == true) {
                val anthem = topSongs.first()
                add(WrappedMilestone("Certified Anthem", "\"${anthem.title}\" played ${anthem.playCount}×", "#1 LOOP"))
            }
        }.take(4)

        val displayTitle = when (period) {
            is WrappedPeriod.Monthly -> if (isInProgress) "${period.monthFullName} So Far" else period.displayTitle
            is WrappedPeriod.Yearly -> if (isInProgress) "${period.year} So Far" else period.displayTitle
        }
        val subtitle = when (period) {
            is WrappedPeriod.Monthly -> "Monthly Wrapped • ${period.year}"
            is WrappedPeriod.Yearly -> "Year in Music • ${activeDayEpochKeys.size} active days"
        }

        return WrappedReport(
            period = period,
            isInProgress = isInProgress,
            title = displayTitle,
            subtitle = subtitle,
            totalListenMs = totalListenMs,
            totalSessions = totalSessions,
            completedSessions = completedSessions,
            skippedSessions = skippedSessions,
            activeDays = activeDayEpochKeys.size,
            longestStreakDays = longestStreak,
            peakDayLabel = peakDayLabel,
            peakDayMinutes = peakDayMinutes,
            peakHour = peakHour,
            peakTimeSlot = peakSlot,
            hourlyMinutes = hourlyMs.map { it / 60_000f },
            weekdayMinutes = weekdayMs.map { it / 60_000f },
            uniqueSongCount = songs.size,
            uniqueArtistCount = artists.size,
            topSongs = topSongs,
            topArtists = topArtists,
            topGenres = topGenres,
            monthlyEras = monthlyEras,
            milestones = milestones,
            archetype = archetype,
            archetypeProof = archetypeProof,
            aura = aura
        )
    }

    private fun parseRollup(entity: WrappedMonthlyRollupEntity): ParsedRollup {
        val hourlyMs = LongArray(24)
        runCatching {
            val arr = JSONArray(entity.hourlyMsJson.ifBlank { "[]" })
            for (i in 0 until minOf(24, arr.length())) hourlyMs[i] = arr.optLong(i, 0L).coerceAtLeast(0L)
        }
        val weekdayMs = LongArray(7)
        runCatching {
            val arr = JSONArray(entity.weekdayMsJson.ifBlank { "[]" })
            for (i in 0 until minOf(7, arr.length())) weekdayMs[i] = arr.optLong(i, 0L).coerceAtLeast(0L)
        }
        val dailyMs = mutableMapOf<Int, Long>()
        runCatching {
            val obj = JSONObject(entity.dailyMinutesJson.ifBlank { "{}" })
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val day = k.toIntOrNull() ?: continue
                val mins = obj.optLong(k, 0L).coerceAtLeast(0L)
                if (day in 1..31 && mins > 0L) dailyMs[day] = mins * 60_000L
            }
        }
        val songs = mutableMapOf<String, MutableSongBucket>()
        runCatching {
            val arr = JSONArray(entity.songStatsJson.ifBlank { "[]" })
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("t").trim()
                if (title.isBlank()) continue
                val artist = o.optString("a", "Unknown Artist").trim()
                val key = o.optString("k").ifBlank { normalizeKey(title, artist) }
                songs[key] = MutableSongBucket(
                    key = key,
                    title = title,
                    artist = artist,
                    album = o.optString("al", ""),
                    genre = o.optString("g", ""),
                    spotifyTrackId = o.optString("sid", "").takeIf { it.isNotBlank() },
                    trackId = o.optLong("tid", 0L).coerceAtLeast(0L),
                    playCount = o.optInt("p", 0).coerceAtLeast(0),
                    listenMs = o.optLong("lm", 0L).coerceAtLeast(0L),
                    completions = o.optInt("c", 0).coerceAtLeast(0),
                    peakDay = o.optInt("pd", 0),
                    peakDayPlays = o.optInt("pdp", 0)
                )
            }
        }
        val artists = mutableMapOf<String, MutableArtistBucket>()
        runCatching {
            val arr = JSONArray(entity.artistStatsJson.ifBlank { "[]" })
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("n").trim()
                if (name.isBlank()) continue
                artists[name.lowercase(Locale.US)] = MutableArtistBucket(
                    name = name,
                    playCount = o.optInt("p", 0).coerceAtLeast(0),
                    listenMs = o.optLong("lm", 0L).coerceAtLeast(0L),
                    completions = o.optInt("c", 0).coerceAtLeast(0)
                )
            }
        }
        val genres = mutableMapOf<String, MutableGenreBucket>()
        runCatching {
            val arr = JSONArray(entity.genreStatsJson.ifBlank { "[]" })
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("n").trim()
                if (name.isBlank()) continue
                genres[name.lowercase(Locale.US)] = MutableGenreBucket(
                    name = name,
                    listenMs = o.optLong("lm", 0L).coerceAtLeast(0L),
                    playCount = o.optInt("p", 0).coerceAtLeast(0)
                )
            }
        }
        return ParsedRollup(
            year = entity.year,
            month = entity.month,
            totalListenMs = entity.totalListenMs,
            totalSessions = entity.totalSessions,
            completedSessions = entity.completedSessions,
            skippedSessions = entity.skippedSessions,
            hourlyMs = hourlyMs,
            weekdayMs = weekdayMs,
            dailyMs = dailyMs,
            songs = songs,
            artists = artists,
            genres = genres,
            updatedAtMs = entity.updatedAtMs
        )
    }

    internal fun emptyParsedRollup(year: Int, month: Int, nowMs: Long) = ParsedRollup(
        year = year,
        month = month,
        totalListenMs = 0L,
        totalSessions = 0,
        completedSessions = 0,
        skippedSessions = 0,
        hourlyMs = LongArray(24),
        weekdayMs = LongArray(7),
        dailyMs = mutableMapOf(),
        songs = mutableMapOf(),
        artists = mutableMapOf(),
        genres = mutableMapOf(),
        updatedAtMs = nowMs
    )

    private fun calendarDayToMondayIndex(calDayOfWeek: Int): Int = when (calDayOfWeek) {
        Calendar.MONDAY -> 0
        Calendar.TUESDAY -> 1
        Calendar.WEDNESDAY -> 2
        Calendar.THURSDAY -> 3
        Calendar.FRIDAY -> 4
        Calendar.SATURDAY -> 5
        Calendar.SUNDAY -> 6
        else -> 0
    }

    private fun toDayOrdinal(year: Int, month: Int, day: Int): Int {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, (month - 1).coerceIn(0, 11))
            set(Calendar.DAY_OF_MONTH, day.coerceIn(1, 31))
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return (cal.timeInMillis / 86_400_000L).toInt()
    }

    private fun computeLongestStreak(dayOrdinals: Set<Int>): Int {
        if (dayOrdinals.isEmpty()) return 0
        val sorted = dayOrdinals.sorted()
        var best = 1
        var current = 1
        for (i in 1 until sorted.size) {
            if (sorted[i] == sorted[i - 1] + 1) {
                current++
                if (current > best) best = current
            } else {
                current = 1
            }
        }
        return best
    }

    private fun seasonForMonth(month: Int): String = when (month) {
        12, 1, 2 -> "Winter"
        3, 4, 5 -> "Spring"
        6, 7, 8 -> "Summer"
        else -> "Autumn"
    }

    private fun formatHourShort(hour: Int): String {
        val h = hour.coerceIn(0, 23)
        return when {
            h == 0 -> "12 AM"
            h < 12 -> "$h AM"
            h == 12 -> "12 PM"
            else -> "${h - 12} PM"
        }
    }

    private fun normalizeKey(title: String, artist: String): String {
        val primary = UserTasteProfile.splitArtistCredits(artist).firstOrNull() ?: artist
        return "${title.trim().lowercase(Locale.US)}|${primary.trim().lowercase(Locale.US)}"
    }
}
