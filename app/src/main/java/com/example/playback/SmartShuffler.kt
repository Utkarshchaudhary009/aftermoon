package com.example.playback

import com.example.data.local.TrackEntity
import kotlin.math.ln
import kotlin.random.Random

data class SmartShuffleSummary(
    val unplayedCount: Int,
    val leastPlayedThreshold: Int,
    val averagePlays: Double
)

/**
 * Variety-focused weighted shuffler that prioritizes unplayed and less-played tracks
 * while penalizing recently played songs and spacing out back-to-back tracks by the same artist.
 */
object SmartShuffler {

    fun shufflePrioritizingLeastPlayed(
        tracks: List<TrackEntity>,
        nowMs: Long = System.currentTimeMillis(),
        random: Random = Random.Default
    ): List<TrackEntity> {
        if (tracks.size <= 1) return tracks

        // Efraimidis-Spirakis weighted sampling without replacement:
        // Drawing log(u) / weight and sorting descending yields exact weighted random order
        // where higher-weight (less-played, less-recent) tracks strongly bias toward the front
        // while keeping every listening session genuinely varied.
        val weighted = tracks.map { track ->
            val weight = computePriorityWeight(track, nowMs)
            val u = random.nextDouble().coerceIn(1e-9, 1.0 - 1e-9)
            val key = ln(u) / weight
            track to key
        }.sortedByDescending { it.second }
            .map { it.first }
            .toMutableList()

        // Local artist-spacing pass: break up consecutive songs by the same artist
        // without pulling heavily played tracks too far forward.
        for (i in 1 until weighted.size) {
            val prevArtist = weighted[i - 1].artist.trim().lowercase()
            if (prevArtist.isBlank() || prevArtist == "unknown artist") continue
            val currArtist = weighted[i].artist.trim().lowercase()
            if (currArtist == prevArtist) {
                val searchEnd = (i + 4).coerceAtMost(weighted.lastIndex)
                val swapIdx = (i + 1..searchEnd).firstOrNull { candidateIdx ->
                    weighted[candidateIdx].artist.trim().lowercase() != prevArtist
                }
                if (swapIdx != null) {
                    val temp = weighted[i]
                    weighted[i] = weighted[swapIdx]
                    weighted[swapIdx] = temp
                }
            }
        }

        return weighted
    }

    fun computePriorityWeight(track: TrackEntity, nowMs: Long = System.currentTimeMillis()): Double {
        // Strongly favor playCount == 0, smoothly tapering as playCount increases
        val playCountFactor = 1.0 / (1.0 + track.playCount.coerceAtLeast(0) * 1.35)

        // Secondary recency cooldown so tracks heard moments ago sit further back
        val recencyFactor = when (val lastPlayed = track.lastPlayedAt) {
            null -> 1.25
            else -> {
                val hoursSince = ((nowMs - lastPlayed).coerceAtLeast(0L)) / 3_600_000.0
                when {
                    hoursSince < 1.0 -> 0.35
                    hoursSince < 24.0 -> 0.65 + 0.35 * (hoursSince / 24.0)
                    else -> 1.0 + (hoursSince / 168.0).coerceAtMost(0.35)
                }
            }
        }

        return (playCountFactor * recencyFactor).coerceAtLeast(0.01)
    }

    fun analyze(tracks: List<TrackEntity>): SmartShuffleSummary {
        if (tracks.isEmpty()) {
            return SmartShuffleSummary(
                unplayedCount = 0,
                leastPlayedThreshold = 0,
                averagePlays = 0.0
            )
        }
        val unplayed = tracks.count { it.playCount == 0 }
        val minPlays = tracks.minOf { it.playCount }
        val avgPlays = tracks.map { it.playCount }.average()
        return SmartShuffleSummary(
            unplayedCount = unplayed,
            leastPlayedThreshold = minPlays,
            averagePlays = avgPlays
        )
    }
}
