package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    @Query(
        """
        SELECT id, title, artist, album, genre, releaseYear, durationMs, audioUri,
               coverArtPath, remoteCoverUrl, sourceType, spotifyTrackId, spotifyAlbumId, spotifyArtistId,
               isFavorite, playCount, skipCount, totalListenedMs, addedAt, lastPlayedAt, updatedAt, NULL AS lyrics
        FROM tracks ORDER BY addedAt DESC
        """
    )
    fun observeAllTracks(): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT id, title, artist, album, genre, releaseYear, durationMs, audioUri,
               coverArtPath, remoteCoverUrl, sourceType, spotifyTrackId, spotifyAlbumId, spotifyArtistId,
               isFavorite, playCount, skipCount, totalListenedMs, addedAt, lastPlayedAt, updatedAt, NULL AS lyrics
        FROM tracks ORDER BY addedAt DESC
        """
    )
    suspend fun getAllTracksOnce(): List<TrackEntity>

    @Query("SELECT * FROM tracks ORDER BY addedAt DESC")
    suspend fun getAllTracksWithLyricsOnce(): List<TrackEntity>

    @Query("SELECT audioUri FROM tracks")
    suspend fun getAllAudioUris(): List<String>

    @Query("SELECT * FROM tracks WHERE id = :trackId LIMIT 1")
    suspend fun getTrackById(trackId: Long): TrackEntity?

    @Query("SELECT * FROM tracks WHERE audioUri = :audioUri LIMIT 1")
    suspend fun getTrackByUri(audioUri: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE spotifyTrackId = :catalogId LIMIT 1")
    suspend fun getTrackBySpotifyTrackId(catalogId: String): TrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrack(track: TrackEntity): Long

    @Update
    suspend fun updateTrack(track: TrackEntity)

    @Query("UPDATE tracks SET isFavorite = :isFavorite, updatedAt = :updatedAt WHERE id = :trackId")
    suspend fun setFavorite(
        trackId: Long,
        isFavorite: Boolean,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE tracks SET audioUri = :audioUri, updatedAt = :updatedAt WHERE id = :trackId")
    suspend fun updateAudioUri(
        trackId: Long,
        audioUri: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE tracks SET playCount = playCount + 1, lastPlayedAt = :playedAt, updatedAt = :playedAt WHERE id = :trackId")
    suspend fun recordPlay(trackId: Long, playedAt: Long = System.currentTimeMillis())

    @Query(
        """
        UPDATE tracks
        SET skipCount = skipCount + :skipDelta,
            totalListenedMs = totalListenedMs + :listenedDeltaMs
        WHERE id = :trackId
        """
    )
    suspend fun recordListeningOutcome(trackId: Long, skipDelta: Int, listenedDeltaMs: Long)

    @Query(
        """
        UPDATE tracks
        SET playCount = MAX(playCount, :playCount),
            skipCount = MAX(skipCount, :skipCount),
            totalListenedMs = MAX(totalListenedMs, :totalListenedMs),
            lastPlayedAt = CASE
                WHEN :lastPlayedAt IS NULL THEN lastPlayedAt
                WHEN lastPlayedAt IS NULL THEN :lastPlayedAt
                ELSE MAX(lastPlayedAt, :lastPlayedAt)
            END
        WHERE id = :trackId
        """
    )
    suspend fun mergeCloudListeningStats(
        trackId: Long,
        playCount: Int,
        skipCount: Int,
        totalListenedMs: Long,
        lastPlayedAt: Long?
    )

    @Query("UPDATE tracks SET skipCount = 0, totalListenedMs = 0")
    suspend fun resetAllTasteSignals()

    @Query(
        """
        UPDATE tracks
        SET title = :title,
            artist = :artist,
            album = :album,
            releaseYear = :releaseYear,
            coverArtPath = COALESCE(:coverArtPath, coverArtPath),
            remoteCoverUrl = COALESCE(:remoteCoverUrl, remoteCoverUrl),
            spotifyTrackId = COALESCE(:spotifyTrackId, spotifyTrackId),
            spotifyAlbumId = COALESCE(:spotifyAlbumId, spotifyAlbumId),
            spotifyArtistId = COALESCE(:spotifyArtistId, spotifyArtistId),
            updatedAt = :updatedAt
        WHERE id = :trackId
        """
    )
    suspend fun updateMetadata(
        trackId: Long,
        title: String,
        artist: String,
        album: String,
        releaseYear: String,
        coverArtPath: String?,
        spotifyTrackId: String?,
        spotifyAlbumId: String?,
        spotifyArtistId: String?,
        remoteCoverUrl: String? = null,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE tracks SET remoteCoverUrl = :remoteCoverUrl WHERE id = :trackId")
    suspend fun updateRemoteCoverUrl(trackId: Long, remoteCoverUrl: String?)

    @Query("UPDATE tracks SET lyrics = :lyrics, updatedAt = :updatedAt WHERE id = :trackId")
    suspend fun updateLyrics(trackId: Long, lyrics: String?, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE tracks SET lyrics = :lyrics WHERE id = :trackId AND (lyrics IS NULL OR TRIM(lyrics) = '')")
    suspend fun updateLyricsIfBlank(trackId: Long, lyrics: String)

    @Query("UPDATE tracks SET coverArtPath = :coverArtPath WHERE id = :trackId")
    suspend fun updateCoverArtPath(trackId: Long, coverArtPath: String?)

    @Query("DELETE FROM tracks WHERE id = :trackId")
    suspend fun deleteTrackById(trackId: Long)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY updatedAt DESC")
    fun observeAllPlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists ORDER BY updatedAt DESC")
    suspend fun getAllPlaylistsOnce(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE id = :playlistId LIMIT 1")
    fun observePlaylist(playlistId: Long): Flow<PlaylistEntity?>

    @Query(
        """
        SELECT t.id, t.title, t.artist, t.album, t.genre, t.releaseYear, t.durationMs, t.audioUri,
               t.coverArtPath, t.remoteCoverUrl, t.sourceType, t.spotifyTrackId, t.spotifyAlbumId, t.spotifyArtistId,
               t.isFavorite, t.playCount, t.skipCount, t.totalListenedMs, t.addedAt, t.lastPlayedAt, t.updatedAt, NULL AS lyrics
        FROM tracks t
        INNER JOIN playlist_tracks pt ON t.id = pt.trackId
        WHERE pt.playlistId = :playlistId
        ORDER BY pt.sortOrder ASC
        """
    )
    fun observeTracksForPlaylist(playlistId: Long): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT t.id, t.title, t.artist, t.album, t.genre, t.releaseYear, t.durationMs, t.audioUri,
               t.coverArtPath, t.remoteCoverUrl, t.sourceType, t.spotifyTrackId, t.spotifyAlbumId, t.spotifyArtistId,
               t.isFavorite, t.playCount, t.skipCount, t.totalListenedMs, t.addedAt, t.lastPlayedAt, t.updatedAt, NULL AS lyrics
        FROM tracks t
        INNER JOIN playlist_tracks pt ON t.id = pt.trackId
        WHERE pt.playlistId = :playlistId
        ORDER BY pt.sortOrder ASC
        """
    )
    suspend fun getTracksForPlaylistOnce(playlistId: Long): List<TrackEntity>

    @Query("SELECT * FROM playlist_tracks ORDER BY playlistId ASC, sortOrder ASC")
    fun observeAllCrossRefs(): Flow<List<PlaylistTrackCrossRef>>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun getMaxSortOrder(playlistId: Long): Int

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY sortOrder ASC")
    suspend fun getCrossRefsForPlaylist(playlistId: Long): List<PlaylistTrackCrossRef>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Update
    suspend fun updatePlaylist(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET name = :name, description = :description, updatedAt = :updatedAt WHERE id = :playlistId")
    suspend fun renamePlaylist(
        playlistId: Long,
        name: String,
        description: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylistById(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCrossRef(ref: PlaylistTrackCrossRef)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: Long)

    @Query("UPDATE playlist_tracks SET sortOrder = :sortOrder WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun updateTrackSortOrder(playlistId: Long, trackId: Long, sortOrder: Int)

    @Query("UPDATE playlists SET updatedAt = :updatedAt WHERE id = :playlistId")
    suspend fun touchPlaylist(playlistId: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET cloudId = :cloudId WHERE id = :playlistId")
    suspend fun setCloudId(playlistId: Long, cloudId: String)

    @Query("SELECT * FROM playlists WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getPlaylistByCloudId(cloudId: String): PlaylistEntity?

    @Transaction
    suspend fun reorderTrack(playlistId: Long, fromIndex: Int, toIndex: Int) {
        val refs = getCrossRefsForPlaylist(playlistId).toMutableList()
        if (fromIndex !in refs.indices || toIndex !in refs.indices || fromIndex == toIndex) return
        val moved = refs.removeAt(fromIndex)
        refs.add(toIndex, moved)
        refs.forEachIndexed { index, ref ->
            updateTrackSortOrder(playlistId, ref.trackId, index)
        }
        touchPlaylist(playlistId)
    }
}

@Dao
interface DownloadTaskDao {
    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun observeAllTasks(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    suspend fun getAllTasksOnce(): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE id = :taskId LIMIT 1")
    suspend fun getTaskById(taskId: Long): DownloadTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: DownloadTaskEntity): Long

    @Query(
        """
        UPDATE download_tasks
        SET status = :status,
            progressPercent = :progressPercent,
            spotifyCoverUrl = COALESCE(:spotifyCoverUrl, spotifyCoverUrl),
            outputFilePath = COALESCE(:outputFilePath, outputFilePath),
            errorMessage = :errorMessage
        WHERE id = :taskId
        """
    )
    suspend fun updateTaskStage(
        taskId: Long,
        status: String,
        progressPercent: Int,
        spotifyCoverUrl: String? = null,
        outputFilePath: String? = null,
        errorMessage: String? = null
    )

    @Query(
        """
        UPDATE download_tasks
        SET status = :status,
            progressPercent = :progressPercent,
            bytesDownloaded = :bytesDownloaded,
            totalBytes = :totalBytes,
            spotifyCoverUrl = COALESCE(:spotifyCoverUrl, spotifyCoverUrl),
            outputFilePath = COALESCE(:outputFilePath, outputFilePath),
            errorMessage = :errorMessage
        WHERE id = :taskId
        """
    )
    suspend fun updateTaskState(
        taskId: Long,
        status: String,
        progressPercent: Int,
        bytesDownloaded: Long = 0L,
        totalBytes: Long = 0L,
        spotifyCoverUrl: String? = null,
        outputFilePath: String? = null,
        errorMessage: String? = null
    )

    @Query(
        """
        UPDATE download_tasks
        SET title = :title,
            artist = :artist,
            album = :album,
            releaseYear = :releaseYear,
            spotifyTrackId = COALESCE(:spotifyTrackId, spotifyTrackId),
            spotifyCoverUrl = COALESCE(:spotifyCoverUrl, spotifyCoverUrl)
        WHERE id = :taskId
        """
    )
    suspend fun updateTaskMetadata(
        taskId: Long,
        title: String,
        artist: String,
        album: String,
        releaseYear: String,
        spotifyTrackId: String?,
        spotifyCoverUrl: String?
    )

    @Query("DELETE FROM download_tasks WHERE id = :taskId")
    suspend fun deleteTask(taskId: Long)

    @Query("DELETE FROM download_tasks WHERE status = :completedStatus")
    suspend fun clearCompleted(completedStatus: String = DownloadStatus.COMPLETED)
}

@Dao
interface ListeningEventDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: ListeningEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEventsIgnoreDuplicates(events: List<ListeningEventEntity>): List<Long>

    @Query("SELECT * FROM listening_events WHERE sessionKey = :sessionKey LIMIT 1")
    suspend fun getEventBySessionKey(sessionKey: String): ListeningEventEntity?

    @Query("SELECT * FROM listening_events WHERE trackId <= 0 ORDER BY startedAt DESC LIMIT 300")
    suspend fun getUnlinkedStreamEvents(): List<ListeningEventEntity>

    @Query("UPDATE listening_events SET trackId = :newTrackId WHERE id IN (:eventIds)")
    suspend fun relinkEventsToTrack(eventIds: List<Long>, newTrackId: Long)

    @Query("SELECT * FROM listening_events ORDER BY startedAt DESC LIMIT :limit")
    fun observeRecentEvents(limit: Int = 500): Flow<List<ListeningEventEntity>>

    @Query("SELECT * FROM listening_events ORDER BY startedAt DESC LIMIT :limit")
    suspend fun getRecentEventsOnce(limit: Int = 1000): List<ListeningEventEntity>

    @Query(
        """
        SELECT * FROM listening_events
        WHERE startedAt >= :startMs AND startedAt <= :endMs
        ORDER BY startedAt DESC
        LIMIT :limit
        """
    )
    suspend fun getEventsInRange(
        startMs: Long,
        endMs: Long,
        limit: Int = 5000
    ): List<ListeningEventEntity>

    @Query("SELECT * FROM listening_events ORDER BY startedAt DESC LIMIT :limit OFFSET :offset")
    suspend fun getEventsPage(limit: Int, offset: Int): List<ListeningEventEntity>

    @Query("SELECT COUNT(*) FROM listening_events")
    suspend fun getTotalEventCount(): Int

    @Query("SELECT MIN(startedAt) FROM listening_events")
    suspend fun getEarliestEventTimestamp(): Long?

    @Query("DELETE FROM listening_events")
    suspend fun clearAll()
}

@Dao
interface WrappedRollupDao {
    @Query("SELECT * FROM wrapped_monthly_rollups ORDER BY yearMonth DESC")
    fun observeAllRollups(): Flow<List<WrappedMonthlyRollupEntity>>

    @Query("SELECT * FROM wrapped_monthly_rollups ORDER BY yearMonth DESC")
    suspend fun getAllRollupsOnce(): List<WrappedMonthlyRollupEntity>

    @Query("SELECT * FROM wrapped_monthly_rollups WHERE yearMonth = :yearMonth LIMIT 1")
    suspend fun getRollupByYearMonth(yearMonth: String): WrappedMonthlyRollupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRollup(rollup: WrappedMonthlyRollupEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRollups(rollups: List<WrappedMonthlyRollupEntity>)

    @Query("DELETE FROM wrapped_monthly_rollups")
    suspend fun clearAll()
}

@Dao
interface SyncTombstoneDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTombstone(tombstone: SyncTombstoneEntity)

    @Query("SELECT * FROM sync_tombstones WHERE entityType = :entityType")
    suspend fun getTombstonesByType(entityType: String): List<SyncTombstoneEntity>

    @Query("SELECT * FROM sync_tombstones")
    suspend fun getAllTombstones(): List<SyncTombstoneEntity>

    @Query("DELETE FROM sync_tombstones WHERE entityType = :entityType AND entityKey = :entityKey")
    suspend fun deleteTombstone(entityType: String, entityKey: String)

    @Query("DELETE FROM sync_tombstones")
    suspend fun clearAll()
}

@Dao
interface CachedLyricsDao {
    @Query("SELECT * FROM cached_lyrics WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun getByKey(cacheKey: String): CachedLyricsEntity?

    @Query("SELECT * FROM cached_lyrics WHERE catalogTrackId = :catalogTrackId LIMIT 1")
    suspend fun getByCatalogId(catalogTrackId: String): CachedLyricsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: CachedLyricsEntity)

    @Query("DELETE FROM cached_lyrics WHERE cacheKey = :cacheKey")
    suspend fun deleteByKey(cacheKey: String)

    @Query("DELETE FROM cached_lyrics")
    suspend fun clearAll()
}
