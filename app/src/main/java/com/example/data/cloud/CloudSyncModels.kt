package com.example.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudUserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val totalPlays: Long = 0L,
    val totalListenTimeMs: Long = 0L,
    val topArtists: List<String> = emptyList(),
    val topGenres: List<String> = emptyList(),
    val skippedArtists: List<String> = emptyList(),
    val peakListeningSlot: String? = null,
    val recentSearches: List<String> = emptyList(),
    val selectedTasteArtists: List<String> = emptyList(),
    val hasCompletedOnboarding: Boolean? = null,
    val themeMode: Int? = null,
    val activeCustomThemeId: String? = null,
    val customThemesJson: String? = null,
    val playbackSpeed: Double? = null,
    val gaplessPlayback: Boolean? = null,
    val crossfadeSeconds: Int? = null,
    val shuffleEnabled: Boolean? = null,
    val repeatMode: Int? = null,
    val rememberBluetoothVolume: Boolean? = null,
    val pauseOnHeadsetDisconnect: Boolean? = null,
    val deviceVolumesJson: String? = null,
    val lastPlaybackSessionJson: String? = null,
    val listeningEventsJson: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudPlaylist(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val description: String? = null,
    val trackKeys: List<String> = emptyList(),
    val trackCount: Long = 0L,
    val clientUpdatedAt: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudSavedTrack(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String? = null,
    val genre: String? = null,
    val releaseYear: String? = null,
    val durationMs: Long = 0L,
    val coverUrl: String? = null,
    val itunesTrackId: String? = null,
    val favorite: Boolean = false,
    val playCount: Long = 0L,
    val skipCount: Long = 0L,
    val totalListenedMs: Long = 0L,
    val lastPlayedAt: Long? = null,
    val lyrics: String? = null,
    val clientUpdatedAt: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudMonthlyHistory(
    @DocumentId val id: String = "",
    val userId: String = "",
    val yearMonth: String = "",
    val year: Int = 0,
    val month: Int = 0,
    val totalListenMs: Long = 0L,
    val totalSessions: Long = 0L,
    val completedSessions: Long = 0L,
    val skippedSessions: Long = 0L,
    val hourlyMsJson: String = "",
    val weekdayMsJson: String = "",
    val dailyMinutesJson: String = "",
    val songStatsJson: String = "",
    val artistStatsJson: String = "",
    val genreStatsJson: String = "",
    val clientUpdatedAt: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
