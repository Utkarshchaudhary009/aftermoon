package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.MusicRepository
import com.example.data.local.AfterLifeDatabase
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackEntity
import com.example.data.sync.FirestoreSyncWorker
import com.example.data.update.AppUpdateState
import com.example.playback.PlaybackUiState
import com.example.ui.components.ArtworkRequestFactory
import com.example.ui.components.ArtworkSourceKind
import com.example.ui.components.ArtworkTier
import com.example.ui.components.FullScreenNowPlayingSheet
import com.example.ui.components.NotificationsModalSheet
import com.example.ui.components.SyncedLyricsView
import com.example.ui.components.resolveCanonicalArtworkSource
import com.example.ui.theme.ArtworkSwatchCache
import com.example.ui.theme.ExtractedSwatches
import com.example.util.MemoryBudgetProvider
import com.example.util.WrappedCardImageRenderer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class RoadmapAndPlayerUxRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AfterLifeDatabase
    private lateinit var repository: MusicRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AfterLifeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = MusicRepository(
            context = context,
            database = db,
            metadataParser = com.example.data.metadata.LocalAudioMetadataParser(context)
        )
        ArtworkSwatchCache.clear()
    }

    @After
    fun tearDown() {
        db.close()
        ArtworkSwatchCache.clear()
    }

    // -------------------------------------------------------------------------
    // ART-01 / ART-02: Canonical artwork identity & prefetch/display key parity
    // -------------------------------------------------------------------------

    @Test
    fun `ART-01 and ART-02 prefetch and display produce identical canonical cache keys for all tiers`() {
        val budgets = listOf(
            MemoryBudgetProvider.forPhysicalRam(3L * 1024 * 1024 * 1024),
            MemoryBudgetProvider.forPhysicalRam(6L * 1024 * 1024 * 1024),
            MemoryBudgetProvider.forPhysicalRam(12L * 1024 * 1024 * 1024)
        )
        val sampleRemote = "https://cdn.example.com/covers/track_123.jpg"

        for (budget in budgets) {
            for (tier in ArtworkTier.entries) {
                val prefetch = ArtworkRequestFactory.buildTierRequest(
                    context = context,
                    localPath = null,
                    remoteUrl = sampleRemote,
                    tier = tier,
                    budget = budget,
                    isPrefetch = true
                )
                val display = ArtworkRequestFactory.buildTierRequest(
                    context = context,
                    localPath = null,
                    remoteUrl = sampleRemote,
                    tier = tier,
                    budget = budget,
                    isPrefetch = false
                )
                assertNotNull(prefetch)
                assertNotNull(display)
                assertEquals(
                    "Cache key mismatch for tier=${tier.name}",
                    prefetch!!.cacheKey,
                    display!!.cacheKey
                )
                assertEquals(
                    prefetch.request.memoryCacheKey,
                    display.request.memoryCacheKey
                )
            }
        }
    }

    @Test
    fun `ART-01 separates source kinds, revisions, and presentation variants without collisions`() {
        val localSource = resolveCanonicalArtworkSource("/data/covers/song.jpg", null)!!
        val contentSource = resolveCanonicalArtworkSource("content://media/external/audio/albumart/1", null)!!
        val remoteSource = resolveCanonicalArtworkSource(null, "https://cdn.example.com/song.jpg")!!

        assertEquals(ArtworkSourceKind.LOCAL_FILE, localSource.kind)
        assertEquals(ArtworkSourceKind.CONTENT_URI, contentSource.kind)
        assertEquals(ArtworkSourceKind.REMOTE_URL, remoteSource.kind)

        val keyV1 = ArtworkRequestFactory.buildTierCacheKey(localSource, ArtworkTier.THUMBNAIL, revision = "rev1")
        val keyV2 = ArtworkRequestFactory.buildTierCacheKey(localSource, ArtworkTier.THUMBNAIL, revision = "rev2")
        val keyHero = ArtworkRequestFactory.buildTierCacheKey(localSource, ArtworkTier.HERO, revision = "rev1")

        assertNotEquals(keyV1, keyV2)
        assertNotEquals(keyV1, keyHero)
        assertNotEquals(
            ArtworkRequestFactory.buildTierCacheKey(localSource, ArtworkTier.THUMBNAIL),
            ArtworkRequestFactory.buildTierCacheKey(remoteSource, ArtworkTier.THUMBNAIL)
        )
    }

    // -------------------------------------------------------------------------
    // ART-07: Concurrent dynamic palette extraction deduplication
    // -------------------------------------------------------------------------

    @Test
    fun `ART-07 ArtworkSwatchCache deduplicates concurrent extractions for the same key`() = runTest {
        val executions = AtomicInteger(0)
        val expected = ExtractedSwatches(
            dominant = 0xFF1A2B3C.toInt(),
            vibrant = 0xFF4488CC.toInt(),
            lightVibrant = null,
            darkVibrant = null,
            muted = null,
            darkMuted = null,
            lightMuted = null
        )

        val jobs = (1..6).map {
            async {
                ArtworkSwatchCache.getOrExtract("canonical://cover/42") {
                    executions.incrementAndGet()
                    delay(40)
                    expected
                }
            }
        }

        val results = jobs.awaitAll()
        assertEquals(1, executions.get())
        results.forEach { assertEquals(expected, it) }
    }

    // -------------------------------------------------------------------------
    // ART-09: Bounded BitmapFactory sampling in WrappedCardImageRenderer
    // -------------------------------------------------------------------------

    @Test
    fun `ART-09 WrappedCardImageRenderer calculateInSampleSize bounds oversized artwork`() {
        assertEquals(1, WrappedCardImageRenderer.calculateInSampleSize(500, 500, 760, 760))
        assertEquals(2, WrappedCardImageRenderer.calculateInSampleSize(2000, 2000, 760, 760))
        assertEquals(4, WrappedCardImageRenderer.calculateInSampleSize(4000, 4000, 760, 760))
    }

    // -------------------------------------------------------------------------
    // SYNC-07: Quiet profile fingerprint (ignores volatile playback session)
    // -------------------------------------------------------------------------

    @Test
    fun `SYNC-07 profile fingerprint stays stable when only playback progresses and changes on pref edits`() {
        val baseline = FirestoreSyncWorker.computeProfileFingerprint(
            displayName = "Alex",
            totalPlays = 120L,
            totalListenMs = 6_000_000L,
            topArtists = listOf("Radiohead", "Daft Punk"),
            topGenres = listOf("Electronic"),
            recentSearches = listOf("daft"),
            tasteArtists = listOf("Radiohead"),
            themeMode = 1,
            activeCustomThemeId = null,
            customThemesJson = null,
            playbackSpeed = 1.0f,
            gapless = true,
            crossfade = 0,
            shuffle = false,
            repeat = 0,
            btVol = true,
            pauseDisconnect = true,
            deviceVolumesJson = null,
            eventsJson = null
        )
        val unchanged = FirestoreSyncWorker.computeProfileFingerprint(
            displayName = "Alex",
            totalPlays = 120L,
            totalListenMs = 6_000_000L,
            topArtists = listOf("Radiohead", "Daft Punk"),
            topGenres = listOf("Electronic"),
            recentSearches = listOf("daft"),
            tasteArtists = listOf("Radiohead"),
            themeMode = 1,
            activeCustomThemeId = null,
            customThemesJson = null,
            playbackSpeed = 1.0f,
            gapless = true,
            crossfade = 0,
            shuffle = false,
            repeat = 0,
            btVol = true,
            pauseDisconnect = true,
            deviceVolumesJson = null,
            eventsJson = null
        )
        val themeChanged = FirestoreSyncWorker.computeProfileFingerprint(
            displayName = "Alex",
            totalPlays = 120L,
            totalListenMs = 6_000_000L,
            topArtists = listOf("Radiohead", "Daft Punk"),
            topGenres = listOf("Electronic"),
            recentSearches = listOf("daft"),
            tasteArtists = listOf("Radiohead"),
            themeMode = 2,
            activeCustomThemeId = "custom_midnight",
            customThemesJson = null,
            playbackSpeed = 1.0f,
            gapless = true,
            crossfade = 0,
            shuffle = false,
            repeat = 0,
            btVol = true,
            pauseDisconnect = true,
            deviceVolumesJson = null,
            eventsJson = null
        )

        assertEquals(baseline, unchanged)
        assertNotEquals(baseline, themeChanged)
    }

    // -------------------------------------------------------------------------
    // Item 4: Persistent Room lyrics cache for streamed songs
    // -------------------------------------------------------------------------

    @Test
    fun `Item 4 persistent lyrics cache saves streamed lyrics and refuses plain downgrade`() = runTest {
        val synced = "[00:01.00] First line\n[00:05.00] Second line"
        val plain = "First line\nSecond line"

        repository.saveCachedLyrics(
            title = "Starlight",
            artist = "Muse",
            catalogTrackId = "apple:998877",
            lyrics = synced,
            isSynced = true,
            source = "lrclib"
        )

        val loaded = repository.getCachedLyrics(
            title = "Starlight",
            artist = "Muse",
            catalogTrackId = "apple:998877"
        )
        assertNotNull(loaded)
        assertTrue(loaded!!.isSynced)
        assertEquals(synced, loaded.lyrics)

        // Attempting to save plain lyrics for the same track must NOT overwrite synced lyrics
        repository.saveCachedLyrics(
            title = "Starlight",
            artist = "Muse",
            catalogTrackId = "apple:998877",
            lyrics = plain,
            isSynced = false,
            source = "fallback"
        )
        val afterPlainAttempt = repository.getCachedLyrics(
            title = "Starlight",
            artist = "Muse",
            catalogTrackId = "apple:998877"
        )
        assertTrue(afterPlainAttempt!!.isSynced)
        assertEquals(synced, afterPlainAttempt.lyrics)
    }

    // -------------------------------------------------------------------------
    // DL-10: Stage transitions preserve persisted byte counters
    // -------------------------------------------------------------------------

    @Test
    fun `DL-10 DownloadTaskDao updateTaskStage preserves bytesDownloaded and totalBytes`() = runTest {
        val dao = db.downloadTaskDao()
        val taskId = dao.insertTask(
            DownloadTaskEntity(
                sourceUrl = "https://music.apple.com/us/song/midnight-city/1",
                title = "Midnight City",
                artist = "M83",
                album = "Hurry Up, We're Dreaming",
                status = DownloadStatus.DOWNLOADING,
                progressPercent = 75,
                bytesDownloaded = 4_500_000L,
                totalBytes = 6_000_000L
            )
        )

        dao.updateTaskStage(
            taskId = taskId,
            status = DownloadStatus.TAGGING,
            progressPercent = 96
        )

        val afterTagging = dao.getTaskById(taskId)!!
        assertEquals(DownloadStatus.TAGGING, afterTagging.status)
        assertEquals(4_500_000L, afterTagging.bytesDownloaded)
        assertEquals(6_000_000L, afterTagging.totalBytes)

        dao.updateTaskStage(
            taskId = taskId,
            status = DownloadStatus.CANCELLED,
            progressPercent = 96
        )
        val afterCancel = dao.getTaskById(taskId)!!
        assertEquals(DownloadStatus.CANCELLED, afterCancel.status)
        assertEquals(4_500_000L, afterCancel.bytesDownloaded)
        assertEquals(6_000_000L, afterCancel.totalBytes)
    }

    // -------------------------------------------------------------------------
    // Player UX: Clean full-height lyrics view (no header badges/edit/search)
    // -------------------------------------------------------------------------

    @Test
    fun `Player SyncedLyricsView removes tap-to-sync header, edit, and browser search controls`() {
        val track = TrackEntity(
            id = 10L,
            title = "Good To Be",
            artist = "Mark Ambor",
            album = "Rockwood",
            durationMs = 180_000L,
            audioUri = "content://media/audio/10",
            lyrics = "[00:02.00] Life is good today\n[00:06.00] Every mile along the way"
        )

        composeTestRule.setContent {
            MaterialTheme {
                SyncedLyricsView(
                    track = track,
                    positionMs = 3_000L,
                    isFetchingLyrics = false,
                    onSeekTo = {},
                    onAutoFetchLyrics = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("lyrics_lines_list").assertIsDisplayed()
        composeTestRule.onNodeWithText("Life is good today").assertIsDisplayed()

        // Removed header actions & badge must not exist
        composeTestRule.onAllNodesWithTag("lyrics_badge_synced").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("lyrics_badge_plain").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("lyrics_header_autofetch_btn").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("lyrics_header_google_btn").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("lyrics_header_edit_btn").assertCountEquals(0)
        composeTestRule.onAllNodesWithText("Synced • Tap line to seek").assertCountEquals(0)
    }

    // -------------------------------------------------------------------------
    // Notifications UX: No export/lyrics buttons + instant swipe-to-remove
    // -------------------------------------------------------------------------

    @Test
    fun `Notifications completed download hides move-to-folder and lyrics and removes immediately on swipe`() {
        val completedTask = DownloadTaskEntity(
            id = 42L,
            sourceUrl = "https://music.apple.com/us/song/good-to-be/42",
            title = "Good To Be",
            artist = "Mark Ambor",
            album = "Rockwood",
            status = DownloadStatus.COMPLETED,
            progressPercent = 100,
            bytesDownloaded = 5_000_000L,
            totalBytes = 5_000_000L
        )
        val deletedIds = mutableListOf<Long>()

        composeTestRule.setContent {
            MaterialTheme {
                NotificationsModalSheet(
                    appUpdateState = AppUpdateState.Idle,
                    tasks = listOf(completedTask),
                    onDismiss = {},
                    onCheckForUpdate = {},
                    onDownloadAppUpdate = {},
                    onOpenReleasePage = {},
                    onCancelDownload = {},
                    onRetryDownload = {},
                    onDeleteDownload = { deletedIds += it },
                    onClearCompletedDownloads = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("download_task_42").assertIsDisplayed()
        composeTestRule.onNodeWithTag("completed_download_swipe_42").assertIsDisplayed()

        // Move-to-folder & lyrics buttons must be completely gone
        composeTestRule.onAllNodesWithTag("download_export_42").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("download_lyrics_42").assertCountEquals(0)

        // Swiping a completed download removes it immediately without a confirmation dialog
        composeTestRule.onNodeWithTag("completed_download_swipe_42").performTouchInput {
            swipeLeft()
        }
        composeTestRule.waitForIdle()

        composeTestRule.onAllNodesWithTag("confirm_remove_completed_download_dialog").assertCountEquals(0)
        assertEquals(listOf(42L), deletedIds)
    }

    // -------------------------------------------------------------------------
    // Player UX: Lyrics mode keeps scroll-down Artist Details & Song Details
    // -------------------------------------------------------------------------

    @Test
    fun `Player lyrics mode keeps Artist Details and Song Details scrollable below player`() {
        val track = TrackEntity(
            id = 77L,
            title = "Good To Be",
            artist = "Mark Ambor",
            album = "Rockwood",
            durationMs = 180_000L,
            audioUri = "content://media/audio/77",
            lyrics = "[00:02.00] Life is good today\n[00:06.00] Every mile along the way"
        )

        composeTestRule.setContent {
            MaterialTheme {
                FullScreenNowPlayingSheet(
                    playbackState = PlaybackUiState(
                        currentTrack = track,
                        queue = listOf(track),
                        currentIndex = 0,
                        isPlaying = false,
                        durationMs = 180_000L,
                        positionMs = 3_000L
                    ),
                    isFetchingLyrics = false,
                    onDismiss = {},
                    onTogglePlayPause = {},
                    onSkipNext = {},
                    onSkipPrevious = {},
                    onSeekTo = {},
                    onToggleShuffle = {},
                    onCycleRepeat = {},
                    onToggleFavorite = {},
                    onChangeSpeed = {},
                    onSetSleepTimer = {},
                    onMatchSpotifyCover = {},
                    onOpenArtist = {},
                    onEnsureEmbeddedLyrics = {},
                    onAutoFetchLyrics = {},
                    onOpenLyricsBrowser = {},
                    onSaveManualLyrics = { _, _ -> },
                    onJumpToQueueIndex = {},
                    onRemoveFromQueue = {}
                )
            }
        }

        // Toggle lyrics mode ON
        composeTestRule.onNodeWithTag("now_playing_lyrics_bar").performScrollTo().performClick()
        composeTestRule.mainClock.advanceTimeBy(500L)
        composeTestRule.waitForIdle()

        // Lyrics view is shown AND scroll cue + Artist/Song details section remain reachable
        val lyricsBounds = composeTestRule
            .onNodeWithTag("lyrics_lines_list", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "Expected positive lyrics viewport bounds, got $lyricsBounds",
            lyricsBounds.height > 100f && lyricsBounds.width > 100f
        )
        composeTestRule.onNodeWithText("Every mile along the way", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("now_playing_scroll_cue").assertExists()
        composeTestRule.onNodeWithTag("now_playing_discovery_section", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("now_playing_about_song_card", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }
}
