package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        DownloadTaskEntity::class,
        ListeningEventEntity::class,
        SyncTombstoneEntity::class,
        WrappedMonthlyRollupEntity::class,
        CachedLyricsEntity::class
    ],
    version = 9,
    exportSchema = false
)
abstract class AfterLifeDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun downloadTaskDao(): DownloadTaskDao
    abstract fun listeningEventDao(): ListeningEventDao
    abstract fun syncTombstoneDao(): SyncTombstoneDao
    abstract fun wrappedRollupDao(): WrappedRollupDao
    abstract fun cachedLyricsDao(): CachedLyricsDao

    companion object {
        @Volatile
        private var INSTANCE: AfterLifeDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN lyrics TEXT")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN skipCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tracks ADD COLUMN totalListenedMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS listening_events (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        trackId INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        album TEXT NOT NULL,
                        genre TEXT NOT NULL,
                        spotifyTrackId TEXT,
                        startedAt INTEGER NOT NULL,
                        hourOfDay INTEGER NOT NULL,
                        dayOfWeek INTEGER NOT NULL,
                        listenedMs INTEGER NOT NULL,
                        trackDurationMs INTEGER NOT NULL,
                        wasCompleted INTEGER NOT NULL,
                        wasSkipped INTEGER NOT NULL,
                        sourceContext TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_listening_events_startedAt ON listening_events(startedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_listening_events_artist ON listening_events(artist)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_spotifyTrackId ON tracks(spotifyTrackId)")
                db.execSQL("ALTER TABLE listening_events ADD COLUMN sessionKey TEXT")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_listening_events_sessionKey ON listening_events(sessionKey)")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN remoteCoverUrl TEXT")
                db.execSQL("ALTER TABLE tracks ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE tracks SET updatedAt = addedAt WHERE updatedAt = 0")
                db.execSQL("ALTER TABLE playlists ADD COLUMN cloudId TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE playlists SET cloudId = 'pl_' || id || '_' || createdAt WHERE cloudId = ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sync_tombstones (
                        entityType TEXT NOT NULL,
                        entityKey TEXT NOT NULL,
                        deletedAt INTEGER NOT NULL,
                        PRIMARY KEY(entityType, entityKey)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS wrapped_monthly_rollups (
                        yearMonth TEXT NOT NULL PRIMARY KEY,
                        year INTEGER NOT NULL,
                        month INTEGER NOT NULL,
                        totalListenMs INTEGER NOT NULL DEFAULT 0,
                        totalSessions INTEGER NOT NULL DEFAULT 0,
                        completedSessions INTEGER NOT NULL DEFAULT 0,
                        skippedSessions INTEGER NOT NULL DEFAULT 0,
                        hourlyMsJson TEXT NOT NULL DEFAULT '',
                        weekdayMsJson TEXT NOT NULL DEFAULT '',
                        dailyMinutesJson TEXT NOT NULL DEFAULT '',
                        songStatsJson TEXT NOT NULL DEFAULT '',
                        artistStatsJson TEXT NOT NULL DEFAULT '',
                        genreStatsJson TEXT NOT NULL DEFAULT '',
                        updatedAtMs INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_wrapped_monthly_rollups_year ON wrapped_monthly_rollups(year)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_wrapped_monthly_rollups_year_month ON wrapped_monthly_rollups(year, month)")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_listening_events_trackId_startedAt ON listening_events(trackId, startedAt)"
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS cached_lyrics (
                        cacheKey TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        catalogTrackId TEXT,
                        lyrics TEXT NOT NULL,
                        isSynced INTEGER NOT NULL,
                        source TEXT NOT NULL DEFAULT 'lrclib',
                        fetchedAtMs INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_cached_lyrics_catalogTrackId ON cached_lyrics(catalogTrackId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_cached_lyrics_fetchedAtMs ON cached_lyrics(fetchedAtMs)")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_tasks ADD COLUMN durationMs INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AfterLifeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AfterLifeDatabase::class.java,
                    "afterlife_offline.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9
                    )
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
