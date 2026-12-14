package com.example.data.discovery

import androidx.compose.runtime.Immutable
import com.example.data.local.TrackEntity
import java.util.Locale

@Immutable
sealed class WrappedPeriod {
    abstract val key: String
    abstract val year: Int
    abstract val displayTitle: String
    abstract val shortLabel: String
    abstract val playlistTitle: String

    data class Monthly(
        override val year: Int,
        val month: Int // 1..12
    ) : WrappedPeriod() {
        val yearMonth: String
            get() = String.format(Locale.US, "%04d-%02d", year, month)

        override val key: String
            get() = "M-$yearMonth"

        val monthFullName: String
            get() = MONTH_FULL_NAMES.getOrElse(month - 1) { "Month $month" }

        val monthShortName: String
            get() = MONTH_SHORT_NAMES.getOrElse(month - 1) { "M$month" }

        override val displayTitle: String
            get() = "$monthFullName $year"

        override val shortLabel: String
            get() = "$monthShortName $year"

        override val playlistTitle: String
            get() = "AfterLife Wrapped • $monthShortName $year"
    }

    data class Yearly(
        override val year: Int
    ) : WrappedPeriod() {
        override val key: String
            get() = "Y-$year"

        override val displayTitle: String
            get() = "$year Wrapped"

        override val shortLabel: String
            get() = "$year"

        override val playlistTitle: String
            get() = "Your Top Songs $year"
    }

    companion object {
        val MONTH_FULL_NAMES = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        val MONTH_SHORT_NAMES = listOf(
            "Jan", "Feb", "Mar", "Apr", "May", "Jun",
            "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
        )
    }
}

enum class ListeningArchetype(
    val title: String,
    val tagline: String,
    val description: String,
    val primaryAuraArgb: Long,
    val secondaryAuraArgb: Long,
    val tertiaryAuraArgb: Long,
    val moodLabel: String
) {
    MIDNIGHT_LOYALIST(
        title = "The Midnight Loyalist",
        tagline = "Late hours, deep rotation",
        description = "Your best listening happens after dark, returning faithfully to the tracks that anchor your nights.",
        primaryAuraArgb = 0xFF3A1C71L,
        secondaryAuraArgb = 0xFF7B2FF7L,
        tertiaryAuraArgb = 0xFFD76D77L,
        moodLabel = "Nocturnal & Devoted"
    ),
    GOLDEN_HOUR_DRIFTER(
        title = "The Golden-Hour Drifter",
        tagline = "Evening unwind specialist",
        description = "When the day slows down, your speakers light up—favoring full listens and unhurried evening sessions.",
        primaryAuraArgb = 0xFFB83B5EL,
        secondaryAuraArgb = 0xFFF08A5DL,
        tertiaryAuraArgb = 0xFF6A2C70L,
        moodLabel = "Warm & Reflective"
    ),
    DAWN_ENERGIZER(
        title = "The Dawn Energizer",
        tagline = "Soundtracking the sunrise",
        description = "You kickstart mornings with music and steady daily momentum that keeps your streak alive.",
        primaryAuraArgb = 0xFFE85D04L,
        secondaryAuraArgb = 0xFFF48C06L,
        tertiaryAuraArgb = 0xFFD00000L,
        moodLabel = "Radiant & Driven"
    ),
    SONIC_EXPLORER(
        title = "The Sonic Explorer",
        tagline = "Always chasing the next voice",
        description = "You roam wide across artists and albums, treating every session as a chance to uncover something new.",
        primaryAuraArgb = 0xFF0F766EL,
        secondaryAuraArgb = 0xFF06B6D4L,
        tertiaryAuraArgb = 0xFF3B82F6L,
        moodLabel = "Curious & Electric"
    ),
    REPLAY_ARCHITECT(
        title = "The Replay Architect",
        tagline = "When a song hits, it stays on loop",
        description = "You know exactly what moves you—building intense obsessions around your favorite anthems.",
        primaryAuraArgb = 0xFFBE123CL,
        secondaryAuraArgb = 0xFFF43F5EL,
        tertiaryAuraArgb = 0xFFFB923CL,
        moodLabel = "Magnetic & Focused"
    ),
    PURE_COMPLETIONIST(
        title = "The Pure Completionist",
        tagline = "Every track deserves its outro",
        description = "You almost never skip—savoring songs from first beat to final fade with rare patience.",
        primaryAuraArgb = 0xFF1D4ED8L,
        secondaryAuraArgb = 0xFF6366F1L,
        tertiaryAuraArgb = 0xFF14B8A6L,
        moodLabel = "Calm & Immersive"
    ),
    WEEKEND_RITUALIST(
        title = "The Weekend Ritualist",
        tagline = "Long-form Saturday & Sunday sessions",
        description = "Your listening peaks when the calendar clears—turning weekends into deep marathon soundtracks.",
        primaryAuraArgb = 0xFF7C3AEDL,
        secondaryAuraArgb = 0xFFEC4899L,
        tertiaryAuraArgb = 0xFFF59E0BL,
        moodLabel = "Vibrant & Unbound"
    ),
    GENRE_NOMAD(
        title = "The Genre Nomad",
        tagline = "No single lane can hold your taste",
        description = "You move effortlessly across moods, eras, and styles—keeping every queue unpredictable.",
        primaryAuraArgb = 0xFF059669L,
        secondaryAuraArgb = 0xFF10B981L,
        tertiaryAuraArgb = 0xFF6366F1L,
        moodLabel = "Fluid & Eclectic"
    )
}

@Immutable
data class AudioAuraSpec(
    val moodTitle: String,
    val primaryArgb: Long,
    val secondaryArgb: Long,
    val tertiaryArgb: Long
)

@Immutable
data class WrappedSongStat(
    val key: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val genre: String = "",
    val spotifyTrackId: String? = null,
    val trackId: Long = 0L,
    val coverArtPath: String? = null,
    val playCount: Int = 0,
    val listenMs: Long = 0L,
    val completions: Int = 0,
    val peakDayLabel: String? = null,
    val peakDayPlays: Int = 0,
    val trackEntity: TrackEntity? = null
) {
    val listenMinutes: Long
        get() = (listenMs / 60_000L).coerceAtLeast(if (playCount > 0) 1L else 0L)
}

@Immutable
data class WrappedArtistStat(
    val name: String,
    val playCount: Int,
    val listenMs: Long,
    val completions: Int,
    val sharePercent: Int,
    val monthsAtNumberOne: Int = 0,
    val coverArtHint: String? = null
) {
    val listenMinutes: Long
        get() = (listenMs / 60_000L).coerceAtLeast(if (playCount > 0) 1L else 0L)
}

@Immutable
data class WrappedGenreStat(
    val name: String,
    val listenMs: Long,
    val playCount: Int,
    val share: Float,
    val percent: Int
)

@Immutable
data class WrappedMonthlyEra(
    val year: Int,
    val month: Int,
    val monthShortLabel: String,
    val seasonLabel: String,
    val listenMinutes: Long,
    val sessionCount: Int,
    val topArtist: String?,
    val topGenre: String?,
    val topSongTitle: String?,
    val auraArgb: Long
)

@Immutable
data class WrappedMilestone(
    val title: String,
    val subtitle: String,
    val badgeLabel: String
)

@Immutable
data class WrappedReport(
    val period: WrappedPeriod,
    val isInProgress: Boolean,
    val title: String,
    val subtitle: String,
    val totalListenMs: Long,
    val totalSessions: Int,
    val completedSessions: Int,
    val skippedSessions: Int,
    val activeDays: Int,
    val longestStreakDays: Int,
    val peakDayLabel: String?,
    val peakDayMinutes: Long,
    val peakHour: Int,
    val peakTimeSlot: TimeOfDaySlot,
    val hourlyMinutes: List<Float>,
    val weekdayMinutes: List<Float>,
    val uniqueSongCount: Int,
    val uniqueArtistCount: Int,
    val topSongs: List<WrappedSongStat>,
    val topArtists: List<WrappedArtistStat>,
    val topGenres: List<WrappedGenreStat>,
    val monthlyEras: List<WrappedMonthlyEra>,
    val milestones: List<WrappedMilestone>,
    val archetype: ListeningArchetype,
    val archetypeProof: String,
    val aura: AudioAuraSpec
) {
    val totalMinutes: Long
        get() = (totalListenMs / 60_000L).coerceAtLeast(0L)

    val completionRatePercent: Int
        get() = if (totalSessions > 0) ((completedSessions * 100) / totalSessions).coerceIn(0, 100) else 0

    val formattedDuration: String
        get() {
            val mins = totalMinutes
            return when {
                mins < 60L -> "${mins}m"
                else -> {
                    val hrs = mins / 60L
                    val rem = mins % 60L
                    if (rem == 0L) "${hrs}h" else "${hrs}h ${rem}m"
                }
            }
        }

    val isYearly: Boolean
        get() = period is WrappedPeriod.Yearly
}

@Immutable
data class WrappedArchiveEntry(
    val period: WrappedPeriod,
    val title: String,
    val subtitle: String,
    val isInProgress: Boolean,
    val totalMinutes: Long,
    val totalSessions: Int,
    val topArtistName: String?,
    val topSongTitle: String?,
    val coverArtHint: String?,
    val aura: AudioAuraSpec
)

@Immutable
data class WrappedBannerHighlight(
    val bannerKey: String,
    val period: WrappedPeriod,
    val eyebrow: String,
    val headline: String,
    val subtitle: String,
    val coverArtHint: String?,
    val aura: AudioAuraSpec
)

@Immutable
data class WrappedArchiveState(
    val yearlyEntries: List<WrappedArchiveEntry> = emptyList(),
    val monthlyEntries: List<WrappedArchiveEntry> = emptyList(),
    val homeHighlight: WrappedBannerHighlight? = null,
    val currentMonthSessionCount: Int = 0,
    val minSessionsToUnlock: Int = 3
) {
    val hasAnyRecap: Boolean
        get() = yearlyEntries.isNotEmpty() || monthlyEntries.isNotEmpty()
}
