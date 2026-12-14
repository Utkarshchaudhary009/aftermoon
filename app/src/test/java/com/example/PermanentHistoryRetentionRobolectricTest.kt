package com.example

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.MusicRepository
import com.example.data.backup.LocalBackupManager
import com.example.data.discovery.AfterLifeWrappedEngine
import com.example.data.local.AfterLifeDatabase
import com.example.data.local.ListeningEventEntity
import com.example.data.local.PlaybackPreferences
import com.example.data.metadata.LocalAudioMetadataParser
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PermanentHistoryRetentionRobolectricTest {

    private lateinit var context: Context
    private lateinit var database: AfterLifeDatabase
    private lateinit var preferences: PlaybackPreferences
    private lateinit var repository: MusicRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AfterLifeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        preferences = PlaybackPreferences(context)
        repository = MusicRepository(
            context = context,
            database = database,
            metadataParser = LocalAudioMetadataParser(context),
            playbackPreferences = preferences
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun ts(year: Int, month: Int, day: Int, hour: Int = 20, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun recordingAndImportingOver1600EventsNeverPrunesOldHistory(): Unit = runBlocking {
        val base2018 = ts(2018, 3, 15, 19, 0)
        val batch = (0 until 1620).map { idx ->
            ListeningEventEntity(
                trackId = 0L,
                title = "Memory Song ${idx % 40}",
                artist = "Artist ${idx % 12}",
                album = "Archive Album",
                genre = "Indie",
                sessionKey = "perm_sess_$idx",
                startedAt = base2018 + idx * 86_400_000L, // ~4.4 years of plays
                hourOfDay = idx % 24,
                dayOfWeek = (idx % 7) + 1,
                listenedMs = 195_000L,
                trackDurationMs = 210_000L,
                wasCompleted = true,
                wasSkipped = false,
                sourceContext = "library"
            )
        }

        val imported = repository.importListeningEvents(batch, updateRollups = false)
        assertEquals(1620, imported)

        // Record additional live plays via recordListeningEvent (which previously called pruneOldEvents(1500))
        repeat(15) { i ->
            repository.recordListeningEvent(
                ListeningEventEntity(
                    trackId = 0L,
                    title = "Live Track $i",
                    artist = "Live Artist",
                    genre = "Rock",
                    sessionKey = "live_sess_$i",
                    startedAt = ts(2026, 12, 1 + i, 21, 0),
                    hourOfDay = 21,
                    dayOfWeek = Calendar.MONDAY,
                    listenedMs = 200_000L,
                    trackDurationMs = 200_000L,
                    wasCompleted = true
                )
            )
        }

        assertEquals(1635, repository.getTotalListeningEventCount())
        assertEquals(base2018, repository.getEarliestListeningEventTimestamp())

        // Indexed date-range query for "Throwback to March 2018"
        val march2018 = repository.getListeningEventsInRange(
            startMs = ts(2018, 3, 1, 0, 0),
            endMs = ts(2018, 3, 31, 23, 59)
        )
        assertTrue("Expected March 2018 events to be preserved", march2018.isNotEmpty())
        assertTrue(march2018.all { it.startedAt in ts(2018, 3, 1, 0, 0)..ts(2018, 3, 31, 23, 59) })

        // Paging reads every stored event cleanly
        val page1 = repository.getListeningEventsPage(limit = 1000, offset = 0)
        val page2 = repository.getListeningEventsPage(limit = 1000, offset = 1000)
        assertEquals(1000, page1.size)
        assertEquals(635, page2.size)
    }

    @Test
    fun monthlyRollupsStoreMoreThan60UniqueSongsAndTrimSafelyWithinUtf8CloudBounds() {
        val events = (1..120).map { i ->
            ListeningEventEntity(
                trackId = i.toLong(),
                title = "तुम ही हो Track $i 日本語テスト",
                artist = "अरिजीत सिंह Artist ${i % 45}",
                album = "Album $i",
                genre = "Genre ${i % 20}",
                sessionKey = "rollup_song_$i",
                startedAt = ts(2025, 6, (i % 28) + 1, i % 24, 0),
                hourOfDay = i % 24,
                dayOfWeek = Calendar.FRIDAY,
                listenedMs = 180_000L,
                trackDurationMs = 200_000L,
                wasCompleted = true
            )
        }

        val rollups = AfterLifeWrappedEngine.buildRollupsFromEvents(events)
        assertEquals(1, rollups.size)
        val june = rollups.first()
        assertEquals("2025-06", june.yearMonth)
        assertEquals(120, june.totalSessions)

        val storedSongs = JSONArray(june.songStatsJson)
        assertEquals("All 120 unique songs should be kept (up to 250 cap)", 120, storedSongs.length())

        val trimmed = AfterLifeWrappedEngine.trimRollupForCloudMonthDoc(june)
        assertTrue(trimmed.hourlyMsJson.toByteArray(Charsets.UTF_8).size <= 2048)
        assertTrue(trimmed.weekdayMsJson.toByteArray(Charsets.UTF_8).size <= 1024)
        assertTrue(trimmed.dailyMinutesJson.toByteArray(Charsets.UTF_8).size <= 2048)
        assertTrue(trimmed.songStatsJson.toByteArray(Charsets.UTF_8).size <= AfterLifeWrappedEngine.CLOUD_MONTH_MAX_SONG_JSON_CHARS)
        assertTrue(trimmed.artistStatsJson.toByteArray(Charsets.UTF_8).size <= AfterLifeWrappedEngine.CLOUD_MONTH_MAX_ARTIST_JSON_CHARS)
        assertTrue(trimmed.genreStatsJson.toByteArray(Charsets.UTF_8).size <= AfterLifeWrappedEngine.CLOUD_MONTH_MAX_GENRE_JSON_CHARS)
    }

    @Test
    fun streamingBackupRoundTripsOver1550MultiYearEventsAndOver24MonthlyRollups(): Unit = runBlocking {
        // Seed 28 distinct months (2024-01 .. 2026-04) with 56 plays per month = 1,568 raw events
        val multiYearEvents = buildList {
            var idx = 0
            for (mOffset in 0 until 28) {
                val year = 2024 + (mOffset / 12)
                val month = (mOffset % 12) + 1
                for (k in 0 until 56) {
                    add(
                        ListeningEventEntity(
                            trackId = 0L,
                            title = "YearSong_${year}_${month}_$k",
                            artist = "Artist_${k % 10}",
                            genre = "Electronic",
                            sessionKey = "bk_ev_${idx++}",
                            startedAt = ts(year, month, (k % 28) + 1, k % 24, 10),
                            hourOfDay = k % 24,
                            dayOfWeek = (k % 7) + 1,
                            listenedMs = 150_000L,
                            trackDurationMs = 180_000L,
                            wasCompleted = true
                        )
                    )
                }
            }
        }
        repository.importListeningEvents(multiYearEvents, updateRollups = false)
        repository.reconcileRollupsFromAllEvents()

        assertEquals(1568, repository.getTotalListeningEventCount())
        assertEquals(28, repository.getWrappedRollupsOnce().size)

        val backupFile = File(context.cacheDir, "multi_year_streaming_test.json")
        if (backupFile.exists()) backupFile.delete()
        val uri = Uri.fromFile(backupFile)

        val manager = LocalBackupManager(context, repository, preferences)
        val exportResult = manager.exportToUri(uri)
        assertTrue("Export should succeed: ${exportResult.exceptionOrNull()}", exportResult.isSuccess)
        val exportSummary = exportResult.getOrNull()
        assertNotNull(exportSummary)
        assertEquals(1568, exportSummary!!.eventsCount)

        // Wipe DB completely and restore from streaming backup
        repository.clearListeningHistory()
        assertEquals(0, repository.getTotalListeningEventCount())
        assertEquals(0, repository.getWrappedRollupsOnce().size)

        val importResult = manager.importFromUri(uri)
        assertTrue("Import should succeed: ${importResult.exceptionOrNull()}", importResult.isSuccess)
        assertEquals(1568, importResult.getOrNull()!!.eventsCount)
        assertEquals(1568, repository.getTotalListeningEventCount())
        assertEquals(28, repository.getWrappedRollupsOnce().size)

        // Verify earliest 2024-01 event survived round-trip intact
        val jan2024 = repository.getListeningEventsInRange(
            startMs = ts(2024, 1, 1, 0, 0),
            endMs = ts(2024, 1, 31, 23, 59)
        )
        assertEquals(56, jan2024.size)

        backupFile.delete()
    }
}
