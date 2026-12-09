package com.example.data.discovery

import com.example.data.local.ListeningEventEntity
import com.example.data.local.TrackEntity
import java.util.Calendar
import java.util.Locale
import kotlin.math.exp

enum class TimeOfDaySlot(val label: String, val mixTitle: String) {
    MORNING("Morning", "Your Morning Mix"),
    AFTERNOON("Afternoon", "Your Afternoon Mix"),
    EVENING("Evening", "Your Evening Mix"),
    LATE_NIGHT("Late Night", "Your Late Night Mix");

    companion object {
        fun fromHour(hourOfDay: Int): TimeOfDaySlot = when (hourOfDay) {
            in 5..11 -> MORNING
            in 12..16 -> AFTERNOON
            in 17..21 -> EVENING
            else -> LATE_NIGHT
        }

        fun current(): TimeOfDaySlot = fromHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
    }
}

data class ArtistAffinity(
    val name: String,
    val score: Double,
    val plays: Int,
    val completions: Int,
    val skips: Int
)

/**
 * Rich, privacy-scoped user taste profile derived from library tracks, listening session history
 * (listen time, completions, early skips, time-of-day patterns), and recent searches.
 *
 * Uses capped unplayed library ownership bonuses, multi-artist credit splitting, exponential
 * recency decay, and modest search-intent boosts so genuine listening behavior always dominates.
 */
data class UserTasteProfile(
    val totalListenTimeMs: Long = 0L,
    val totalSessions: Int = 0,
    val completedSessions: Int = 0,
    val skippedSessions: Int = 0,
    val topArtists: List<ArtistAffinity> = emptyList(),
    val topGenres: List<String> = emptyList(),
    val skippedArtists: Set<String> = emptySet(),
    val skippedTrackKeys: Set<String> = emptySet(),
    val peakTimeSlot: TimeOfDaySlot = TimeOfDaySlot.current(),
    val currentTimeSlot: TimeOfDaySlot = TimeOfDaySlot.current(),
    val currentSlotTopArtists: List<String> = emptyList(),
    val currentSlotTrackIds: Set<Long> = emptySet(),
    val recentSearchTerms: List<String> = emptyList(),
    val topSeedTrackPairs: List<Pair<String, String>> = emptyList()
) {
    val completionRatePercent: Int
        get() = if (totalSessions > 0) {
            ((completedSessions * 100) / totalSessions).coerceIn(0, 100)
        } else 0

    val skipRatePercent: Int
        get() = if (totalSessions > 0) {
            ((skippedSessions * 100) / totalSessions).coerceIn(0, 100)
        } else 0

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

    val topArtistNames: List<String>
        get() = topArtists.map { it.name }

    val hasMeaningfulData: Boolean
        get() = totalSessions > 0 || topArtists.isNotEmpty() || totalListenTimeMs > 0L

    companion object {
        private const val DAY_MS = 86_400_000L
        private const val MAX_UNPLAYED_OWNERSHIP_BONUS = 2.5
        private val ARTIST_SPLIT_REGEX = Regex(
            """(?i)\s*(?:,|&|\bfeat\.?|\bft\.?|\bfeaturing\b|×|\bx\b)\s*"""
        )

        fun splitArtistCredits(rawArtist: String): List<String> {
            val cleaned = rawArtist.trim()
            if (cleaned.isBlank() || cleaned.equals("Unknown Artist", ignoreCase = true)) {
                return emptyList()
            }
            return cleaned
                .split(ARTIST_SPLIT_REGEX)
                .map { it.trim().trim('(', ')', '[', ']') }
                .filter { it.length >= 2 && !it.equals("Unknown Artist", ignoreCase = true) }
                .distinctBy { it.lowercase(Locale.US) }
                .ifEmpty { listOf(cleaned) }
        }

        fun build(
            tracks: List<TrackEntity>,
            events: List<ListeningEventEntity>,
            recentSearches: List<String> = emptyList(),
            onboardingArtists: List<String> = emptyList(),
            nowMs: Long = System.currentTimeMillis()
        ): UserTasteProfile {
            val currentSlot = TimeOfDaySlot.current()

            val artistScores = mutableMapOf<String, Double>()
            val artistOwnershipBonus = mutableMapOf<String, Double>()
            val artistCanonical = mutableMapOf<String, String>()
            val artistPlays = mutableMapOf<String, Int>()
            val artistCompletions = mutableMapOf<String, Int>()
            val artistSkips = mutableMapOf<String, Int>()
            val genreScores = mutableMapOf<String, Double>()
            val genreCanonical = mutableMapOf<String, String>()

            val slotCounts = mutableMapOf<TimeOfDaySlot, Int>()
            val currentSlotArtistScore = mutableMapOf<String, Double>()
            val currentSlotTrackIds = mutableSetOf<Long>()
            val skippedTrackKeys = mutableSetOf<String>()

            // 1. Score from Library Tracks (capped ownership bonus, favorites, plays, listen time, skips, recency)
            var trackListenTimeMs = 0L
            for (track in tracks) {
                trackListenTimeMs += track.totalListenedMs.coerceAtLeast(0L)
                val artists = splitArtistCredits(track.artist)
                if (artists.isNotEmpty()) {
                    var interactionScore = 0.0
                    interactionScore += track.playCount.coerceAtMost(60) * 2.2
                    interactionScore += (track.totalListenedMs / 60_000.0).coerceAtMost(120.0) * 0.65
                    if (track.isFavorite) interactionScore += 10.0
                    interactionScore -= track.skipCount.coerceAtMost(20) * 2.5
                    val lastPlayed = track.lastPlayedAt
                    if (lastPlayed != null) {
                        val days = ((nowMs - lastPlayed).coerceAtLeast(0L)) / DAY_MS.toDouble()
                        interactionScore += 10.0 * exp(-days / 21.0)
                    }

                    artists.forEachIndexed { idx, artistName ->
                        val artistKey = artistName.lowercase(Locale.US)
                        artistCanonical.putIfAbsent(artistKey, artistName)
                        val roleMultiplier = if (idx == 0) 1.0 else 0.6

                        // Cap unplayed ownership contribution per artist so importing a large
                        // unplayed album never overtakes artists the user actually listens to.
                        val currentBonus = artistOwnershipBonus[artistKey] ?: 0.0
                        if (currentBonus < MAX_UNPLAYED_OWNERSHIP_BONUS) {
                            val nextBonus = (currentBonus + 0.5 * roleMultiplier)
                                .coerceAtMost(MAX_UNPLAYED_OWNERSHIP_BONUS)
                            val appliedDelta = nextBonus - currentBonus
                            artistOwnershipBonus[artistKey] = nextBonus
                            artistScores[artistKey] = (artistScores[artistKey] ?: 0.0) + appliedDelta
                        }

                        if (interactionScore != 0.0) {
                            artistScores[artistKey] =
                                (artistScores[artistKey] ?: 0.0) + interactionScore * roleMultiplier
                        }
                        if (idx == 0) {
                            artistPlays[artistKey] = (artistPlays[artistKey] ?: 0) + track.playCount
                            artistSkips[artistKey] = (artistSkips[artistKey] ?: 0) + track.skipCount
                        }
                    }
                }

                val cleanGenre = track.genre.trim()
                if (cleanGenre.isNotBlank() && !cleanGenre.equals("Unknown", ignoreCase = true)) {
                    val gKey = cleanGenre.lowercase(Locale.US)
                    genreCanonical.putIfAbsent(gKey, cleanGenre)
                    val gWeight = 0.5 + track.playCount.coerceAtMost(30) * 1.5 +
                        (if (track.isFavorite) 5.0 else 0.0)
                    genreScores[gKey] = (genreScores[gKey] ?: 0.0) + gWeight
                }

                if (track.skipCount >= 2 && track.skipCount > track.playCount / 2 && !track.isFavorite) {
                    skippedTrackKeys += normalizeTrackKey(track.title, track.artist)
                }
            }

            // 2. Score from Session-Level Listening Events (completions, early skips, time-of-day)
            var eventListenTimeMs = 0L
            var completedCount = 0
            var skippedCount = 0
            val eventSkipsByTrack = mutableMapOf<String, Int>()
            val eventCompletionsByTrack = mutableMapOf<String, Int>()

            for (event in events) {
                eventListenTimeMs += event.listenedMs.coerceAtLeast(0L)
                if (event.wasCompleted) completedCount++
                if (event.wasSkipped) skippedCount++

                val slot = TimeOfDaySlot.fromHour(event.hourOfDay)
                slotCounts[slot] = (slotCounts[slot] ?: 0) + 1

                val tKey = normalizeTrackKey(event.title, event.artist)
                if (event.wasSkipped) {
                    eventSkipsByTrack[tKey] = (eventSkipsByTrack[tKey] ?: 0) + 1
                }
                if (event.wasCompleted) {
                    eventCompletionsByTrack[tKey] = (eventCompletionsByTrack[tKey] ?: 0) + 1
                }

                val artists = splitArtistCredits(event.artist)
                if (artists.isNotEmpty()) {
                    val days = ((nowMs - event.startedAt).coerceAtLeast(0L)) / DAY_MS.toDouble()
                    val recencyMultiplier = exp(-days / 21.0)
                    val delta = when {
                        event.wasCompleted -> 6.5 * recencyMultiplier
                        event.wasSkipped -> -4.5 * recencyMultiplier
                        else -> (event.listenedMs / 30_000.0).coerceAtMost(3.0) * recencyMultiplier
                    }

                    artists.forEachIndexed { idx, artistName ->
                        val artistKey = artistName.lowercase(Locale.US)
                        artistCanonical.putIfAbsent(artistKey, artistName)
                        val roleMultiplier = if (idx == 0) 1.0 else 0.6

                        artistScores[artistKey] =
                            (artistScores[artistKey] ?: 0.0) + delta * roleMultiplier
                        if (idx == 0) {
                            if (event.wasCompleted) {
                                artistCompletions[artistKey] =
                                    (artistCompletions[artistKey] ?: 0) + 1
                            }
                            if (event.wasSkipped) {
                                artistSkips[artistKey] = (artistSkips[artistKey] ?: 0) + 1
                            }
                        }

                        if (slot == currentSlot && !event.wasSkipped) {
                            val slotWeight = (if (event.wasCompleted) 4.0 else 1.5) *
                                recencyMultiplier * roleMultiplier
                            currentSlotArtistScore[artistKey] =
                                (currentSlotArtistScore[artistKey] ?: 0.0) + slotWeight
                            if (idx == 0 && event.trackId > 0L) {
                                currentSlotTrackIds += event.trackId
                            }
                        }
                    }
                }

                val cleanGenre = event.genre.trim()
                if (cleanGenre.isNotBlank() && !event.wasSkipped) {
                    val gKey = cleanGenre.lowercase(Locale.US)
                    genreCanonical.putIfAbsent(gKey, cleanGenre)
                    val days = ((nowMs - event.startedAt).coerceAtLeast(0L)) / DAY_MS.toDouble()
                    val delta = (if (event.wasCompleted) 3.5 else 1.0) * exp(-days / 21.0)
                    genreScores[gKey] = (genreScores[gKey] ?: 0.0) + delta
                }
            }

            // Mark frequently skipped songs so recommendations avoid them
            eventSkipsByTrack.forEach { (key, skips) ->
                val completions = eventCompletionsByTrack[key] ?: 0
                if (skips >= 2 && skips > completions) {
                    skippedTrackKeys += key
                }
            }

            // Explicit onboarding artist picks seed cold-start taste immediately
            onboardingArtists.forEachIndexed { idx, rawArtist ->
                val cleaned = rawArtist.trim()
                val key = cleaned.lowercase(Locale.US)
                if (cleaned.length >= 2) {
                    artistCanonical.putIfAbsent(key, cleaned)
                    val seedBoost = (14.0 - idx * 0.4).coerceAtLeast(6.0)
                    artistScores[key] = (artistScores[key] ?: 0.0) + seedBoost
                }
            }

            // Treat recent searches as weak intent so explicit plays/favorites always dominate
            recentSearches.forEachIndexed { idx, term ->
                val norm = term.trim().lowercase(Locale.US)
                if (norm.length >= 2) {
                    val boost = (1.8 - idx * 0.15).coerceAtLeast(0.5)
                    artistScores.keys.filter { it == norm || it.contains(norm) || norm.contains(it) }
                        .forEach { k ->
                            artistScores[k] = (artistScores[k] ?: 0.0) + boost
                        }
                }
            }

            val topArtists = artistScores.entries
                .filter { it.value > 0.0 }
                .sortedByDescending { it.value }
                .take(20)
                .map { (key, score) ->
                    ArtistAffinity(
                        name = artistCanonical[key] ?: key,
                        score = score,
                        plays = artistPlays[key] ?: 0,
                        completions = artistCompletions[key] ?: 0,
                        skips = artistSkips[key] ?: 0
                    )
                }

            val skippedArtists = artistSkips.entries
                .filter { (key, skips) ->
                    val completions = artistCompletions[key] ?: 0
                    val plays = artistPlays[key] ?: 0
                    skips >= 3 && skips > completions && (artistScores[key] ?: 0.0) < 4.0 && plays <= skips * 2
                }
                .mapNotNull { artistCanonical[it.key] }
                .take(15)
                .toSet()

            val topGenres = genreScores.entries
                .sortedByDescending { it.value }
                .take(8)
                .mapNotNull { genreCanonical[it.key] }

            val peakSlot = slotCounts.maxByOrNull { it.value }?.key ?: currentSlot

            val currentSlotTopArtists = currentSlotArtistScore.entries
                .sortedByDescending { it.value }
                .take(5)
                .mapNotNull { artistCanonical[it.key] }

            // Up to 4 high-confidence seed (title, artist) pairs for Up-Next radio recommendations
            val seedPairs = buildSeedTrackPairs(tracks, events, skippedTrackKeys)

            val combinedListenTimeMs = maxOf(trackListenTimeMs, eventListenTimeMs)

            return UserTasteProfile(
                totalListenTimeMs = combinedListenTimeMs,
                totalSessions = events.size,
                completedSessions = completedCount,
                skippedSessions = skippedCount,
                topArtists = topArtists,
                topGenres = topGenres,
                skippedArtists = skippedArtists,
                skippedTrackKeys = skippedTrackKeys,
                peakTimeSlot = peakSlot,
                currentTimeSlot = currentSlot,
                currentSlotTopArtists = currentSlotTopArtists,
                currentSlotTrackIds = currentSlotTrackIds,
                recentSearchTerms = recentSearches,
                topSeedTrackPairs = seedPairs
            )
        }

        private fun buildSeedTrackPairs(
            tracks: List<TrackEntity>,
            events: List<ListeningEventEntity>,
            skippedTrackKeys: Set<String>
        ): List<Pair<String, String>> {
            val result = mutableListOf<Pair<String, String>>()
            val seen = mutableSetOf<String>()

            // 1. Recently completed listening sessions (strongest signal, includes streamed hits)
            events
                .asSequence()
                .filter { it.wasCompleted && !it.wasSkipped }
                .sortedByDescending { it.startedAt }
                .forEach { ev ->
                    val primaryArtist = splitArtistCredits(ev.artist).firstOrNull() ?: return@forEach
                    val title = ev.title.trim()
                    if (title.isBlank()) return@forEach
                    val key = normalizeTrackKey(title, primaryArtist)
                    if (key !in skippedTrackKeys && seen.add(key)) {
                        result += title to primaryArtist
                    }
                }

            // 2. Top favorite & most-played library tracks
            tracks
                .asSequence()
                .filter { it.isFavorite || it.playCount > 0 }
                .sortedWith(
                    compareByDescending<TrackEntity> { it.isFavorite }
                        .thenByDescending { it.playCount }
                        .thenByDescending { it.lastPlayedAt ?: 0L }
                )
                .forEach { track ->
                    if (result.size >= 6) return@forEach
                    val primaryArtist = splitArtistCredits(track.artist).firstOrNull() ?: return@forEach
                    val title = track.title.trim()
                    if (title.isBlank()) return@forEach
                    val key = normalizeTrackKey(title, primaryArtist)
                    if (key !in skippedTrackKeys && seen.add(key)) {
                        result += title to primaryArtist
                    }
                }

            // 3. Fallback to first few library tracks for brand-new libraries
            if (result.isEmpty()) {
                tracks.forEach { track ->
                    if (result.size >= 4) return@forEach
                    val primaryArtist = splitArtistCredits(track.artist).firstOrNull() ?: return@forEach
                    val title = track.title.trim()
                    if (title.isBlank()) return@forEach
                    val key = normalizeTrackKey(title, primaryArtist)
                    if (seen.add(key)) {
                        result += title to primaryArtist
                    }
                }
            }

            return result.take(6)
        }

        private fun normalizeTrackKey(title: String, artist: String): String =
            "${title.trim().lowercase(Locale.US)}|${artist.trim().lowercase(Locale.US)}"
    }
}
