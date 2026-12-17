package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object TrackSourceType {
    const val LOCAL_IMPORT = "LOCAL_IMPORT"
    const val YT_DOWNLOAD = "YT_DOWNLOAD"
    const val ONLINE_STREAM = "ONLINE_STREAM"
}

object DownloadStatus {
    const val QUEUED = "QUEUED"
    const val RESOLVING = "RESOLVING"
    const val DOWNLOADING = "DOWNLOADING"
    const val TAGGING = "TAGGING"
    const val COMPLETED = "COMPLETED"
    const val CANCELLED = "CANCELLED"
    const val FAILED = "FAILED"
}

@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["audioUri"], unique = true),
        Index(value = ["spotifyTrackId"])
    ]
)
data class TrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val artist: String,
    val album: String = "",
    val genre: String = "",
    val releaseYear: String = "",
    val durationMs: Long = 0L,
    val audioUri: String,
    val coverArtPath: String? = null,
    val remoteCoverUrl: String? = null,
    val sourceType: String = TrackSourceType.LOCAL_IMPORT,
    val spotifyTrackId: String? = null,
    val spotifyAlbumId: String? = null,
    val spotifyArtistId: String? = null,
    val isFavorite: Boolean = false,
    val playCount: Int = 0,
    val skipCount: Int = 0,
    val totalListenedMs: Long = 0L,
    val addedAt: Long = System.currentTimeMillis(),
    val lastPlayedAt: Long? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val lyrics: String? = null
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val description: String = "",
    val cloudId: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

object SyncEntityType {
    const val TRACK = "TRACK"
    const val PLAYLIST = "PLAYLIST"
}

@Entity(
    tableName = "sync_tombstones",
    primaryKeys = ["entityType", "entityKey"]
)
data class SyncTombstoneEntity(
    val entityType: String,
    val entityKey: String,
    val deletedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["playlistId"]),
        Index(value = ["trackId"])
    ]
)
data class PlaylistTrackCrossRef(
    val playlistId: Long,
    val trackId: Long,
    val sortOrder: Int,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sourceUrl: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val releaseYear: String = "",
    @ColumnInfo(defaultValue = "0") val durationMs: Long = 0L,
    val spotifyTrackId: String? = null,
    val spotifyCoverUrl: String? = null,
    val ytThumbnailUrl: String? = null,
    val status: String = DownloadStatus.QUEUED,
    val progressPercent: Int = 0,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val outputFilePath: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

data class PlaylistSummary(
    val playlist: PlaylistEntity,
    val trackCount: Int,
    val coverPaths: List<String>
)

@Entity(
    tableName = "listening_events",
    indices = [
        Index(value = ["startedAt"]),
        Index(value = ["artist"]),
        Index(value = ["sessionKey"], unique = true),
        Index(value = ["trackId", "startedAt"])
    ]
)
data class ListeningEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val trackId: Long = 0L,
    val title: String,
    val artist: String,
    val album: String = "",
    val genre: String = "",
    val spotifyTrackId: String? = null,
    val sessionKey: String? = null,
    val startedAt: Long = System.currentTimeMillis(),
    val hourOfDay: Int = 12,
    val dayOfWeek: Int = 1,
    val listenedMs: Long = 0L,
    val trackDurationMs: Long = 0L,
    val wasCompleted: Boolean = false,
    val wasSkipped: Boolean = false,
    val sourceContext: String = "library"
)

@Entity(
    tableName = "wrapped_monthly_rollups",
    indices = [
        Index(value = ["year"]),
        Index(value = ["year", "month"], unique = true)
    ]
)
data class WrappedMonthlyRollupEntity(
    @PrimaryKey val yearMonth: String, // "YYYY-MM", e.g. "2026-12"
    val year: Int,
    val month: Int, // 1..12
    val totalListenMs: Long = 0L,
    val totalSessions: Int = 0,
    val completedSessions: Int = 0,
    val skippedSessions: Int = 0,
    val hourlyMsJson: String = "",
    val weekdayMsJson: String = "",
    val dailyMinutesJson: String = "",
    val songStatsJson: String = "",
    val artistStatsJson: String = "",
    val genreStatsJson: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "cached_lyrics",
    indices = [
        Index(value = ["catalogTrackId"]),
        Index(value = ["fetchedAtMs"])
    ]
)
data class CachedLyricsEntity(
    @PrimaryKey val cacheKey: String,
    val title: String,
    val artist: String,
    val catalogTrackId: String? = null,
    val lyrics: String,
    val isSynced: Boolean,
    val source: String = "lrclib",
    val fetchedAtMs: Long = System.currentTimeMillis()
)


