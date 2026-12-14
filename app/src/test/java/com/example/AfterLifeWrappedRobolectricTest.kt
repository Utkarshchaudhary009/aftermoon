package com.example

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.data.discovery.AfterLifeWrappedEngine
import com.example.data.discovery.WrappedPeriod
import com.example.data.local.ListeningEventEntity
import com.example.data.local.TrackEntity
import com.example.data.sync.FirestoreSyncWorker
import com.example.ui.components.HomeWrappedHighlightBanner
import com.example.ui.components.InsightsWrappedArchiveSection
import com.example.ui.screens.WrappedDisplayMode
import com.example.ui.screens.WrappedExperienceHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class AfterLifeWrappedRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun timestampFor(year: Int, month: Int, day: Int, hour: Int = 21): Long {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 15)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun sampleEvent(
        title: String,
        artist: String,
        genre: String,
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 22,
        listenedMs: Long = 210_000L,
        completed: Boolean = true,
        skipped: Boolean = false
    ): ListeningEventEntity = ListeningEventEntity(
        trackId = 1L,
        title = title,
        artist = artist,
        album = "Album $artist",
        genre = genre,
        startedAt = timestampFor(year, month, day, hour),
        hourOfDay = hour,
        dayOfWeek = Calendar.SATURDAY,
        listenedMs = listenedMs,
        trackDurationMs = 210_000L,
        wasCompleted = completed,
        wasSkipped = skipped
    )

    private fun sampleTrack(id: Long, title: String, artist: String): TrackEntity = TrackEntity(
        id = id,
        title = title,
        artist = artist,
        album = "Album $artist",
        durationMs = 210_000L,
        audioUri = "content://media/external/audio/media/$id"
    )

    @Test
    fun rollupIncrementalDelta_neverDoubleCountsSameSession() {
        val ev = sampleEvent("Starboy", "The Weeknd", "Synthpop", 2026, 11, 10, listenedMs = 60_000L, completed = false)
        val first = AfterLifeWrappedEngine.applyEventDelta(
            existing = null,
            event = ev,
            isNewSession = true,
            listenedDeltaMs = 60_000L,
            completedDelta = 0,
            skippedDelta = 0
        )
        // Simulate pause/completion checkpoint for the SAME sessionKey (isNewSession = false)
        val updated = AfterLifeWrappedEngine.applyEventDelta(
            existing = first,
            event = ev.copy(listenedMs = 210_000L, wasCompleted = true),
            isNewSession = false,
            listenedDeltaMs = 150_000L,
            completedDelta = 1,
            skippedDelta = 0
        )

        assertEquals("2026-11", updated.yearMonth)
        assertEquals(1, updated.totalSessions)
        assertEquals(1, updated.completedSessions)
        assertEquals(210_000L, updated.totalListenMs)
    }

    @Test
    fun yearlyReport_mergesMultipleMonthsAndSurvivesCloudSyncRoundtrip() {
        val events = listOf(
            sampleEvent("Blinding Lights", "The Weeknd", "Synthpop", 2025, 2, 14, 22),
            sampleEvent("Blinding Lights", "The Weeknd", "Synthpop", 2025, 2, 15, 22),
            sampleEvent("After Hours", "The Weeknd", "Synthpop", 2025, 2, 16, 23),
            sampleEvent("Midnight City", "M83", "Electronic", 2025, 7, 4, 21),
            sampleEvent("Midnight City", "M83", "Electronic", 2025, 7, 5, 21),
            sampleEvent("Wait", "M83", "Electronic", 2025, 7, 6, 20),
            sampleEvent("Blinding Lights", "The Weeknd", "Synthpop", 2025, 11, 20, 22),
            sampleEvent("Blinding Lights", "The Weeknd", "Synthpop", 2025, 11, 21, 22),
            sampleEvent("Save Your Tears", "The Weeknd", "Pop", 2025, 11, 22, 23)
        )
        val rollups = AfterLifeWrappedEngine.buildRollupsFromEvents(events)
        assertEquals(3, rollups.size)

        // Verify Firestore cloud payload embeds & decodes rollups cleanly alongside raw events
        val cloudJson = FirestoreSyncWorker.encodeListeningEventsForCloud(events, rollups)
        assertNotNull(cloudJson)
        val decodedRollups = FirestoreSyncWorker.decodeWrappedRollupsFromCloudJson(cloudJson!!)
        assertEquals(3, decodedRollups.size)

        val tracks = listOf(sampleTrack(1L, "Blinding Lights", "The Weeknd"))
        val yearly = AfterLifeWrappedEngine.buildYearlyReport(
            year = 2025,
            monthRollups = decodedRollups,
            tracks = tracks,
            nowMs = timestampFor(2026, 1, 10)
        )

        assertEquals(WrappedPeriod.Yearly(2025), yearly.period)
        assertEquals(9, yearly.totalSessions)
        assertEquals(12, yearly.monthlyEras.size)
        assertEquals("Blinding Lights", yearly.topSongs.first().title)
        assertEquals("The Weeknd", yearly.topArtists.first().name)
        assertEquals(2, yearly.topArtists.first().monthsAtNumberOne)
        assertTrue(yearly.milestones.isNotEmpty())
    }

    @Test
    fun archiveState_surfacesHomeHighlightAndRespectsDismissal() {
        val events = (1..9).map { day ->
            sampleEvent("Track $day", "Artist A", "Indie", 2026, 12, day, 20)
        }
        val rollups = AfterLifeWrappedEngine.buildRollupsFromEvents(events)
        val nowDec = timestampFor(2026, 12, 13)

        val initialArchive = AfterLifeWrappedEngine.buildArchiveState(
            rollups = rollups,
            tracks = emptyList(),
            dismissedBannerKey = "",
            nowMs = nowDec
        )
        assertNotNull(initialArchive.homeHighlight)
        assertEquals(1, initialArchive.yearlyEntries.size)
        assertEquals(1, initialArchive.monthlyEntries.size)

        val dismissedKey = initialArchive.homeHighlight!!.bannerKey
        val dismissedArchive = AfterLifeWrappedEngine.buildArchiveState(
            rollups = rollups,
            tracks = emptyList(),
            dismissedBannerKey = dismissedKey,
            nowMs = nowDec
        )
        assertNull(dismissedArchive.homeHighlight)
        // Permanent archive remains available even after dismissing Home banner
        assertEquals(1, dismissedArchive.yearlyEntries.size)
    }

    @Test
    fun wrappedStoryAndSummaryUi_navigatesSlidesTogglesMuteAndSavesPlaylist() {
        val events = listOf(
            sampleEvent("Blinding Lights", "The Weeknd", "Synthpop", 2026, 12, 1, 22),
            sampleEvent("Blinding Lights", "The Weeknd", "Synthpop", 2026, 12, 2, 22),
            sampleEvent("After Hours", "The Weeknd", "Synthpop", 2026, 12, 3, 23),
            sampleEvent("Midnight City", "M83", "Electronic", 2026, 12, 4, 21)
        )
        val rollups = AfterLifeWrappedEngine.buildRollupsFromEvents(events)
        val tracks = listOf(sampleTrack(1L, "Blinding Lights", "The Weeknd"))
        val nowDec = timestampFor(2026, 12, 13)
        val archive = AfterLifeWrappedEngine.buildArchiveState(rollups, tracks, "", nowDec)
        val report = AfterLifeWrappedEngine.buildMonthlyReport(rollups.first(), tracks, nowDec)

        var playlistSaved = false
        var shareTriggered = false
        var closed = false

        composeTestRule.setContent {
            MaterialTheme {
                WrappedExperienceHost(
                    report = report,
                    archiveState = archive,
                    initialMode = WrappedDisplayMode.STORY,
                    enablePreviewAudio = false,
                    onSelectPeriod = {},
                    onResolvePreviewUrl = { null },
                    onShareCard = { _, _ -> shareTriggered = true },
                    onSavePlaylist = { playlistSaved = true },
                    onPlaySong = {},
                    onOpenArtist = {},
                    onClose = { closed = true }
                )
            }
        }

        // Verify story starts on Intro slide
        composeTestRule.onNodeWithTag("wrapped_story_root").assertIsDisplayed()
        composeTestRule.onNodeWithTag("wrapped_slide_intro").assertIsDisplayed()

        // Toggle mute button
        composeTestRule.onNodeWithTag("wrapped_mute_button").performClick()

        // Advance to next slide (Time & Rhythm)
        composeTestRule.onNodeWithTag("wrapped_next_slide_button").performClick()
        composeTestRule.onNodeWithTag("wrapped_slide_time").assertIsDisplayed()

        // Switch to Summary View
        composeTestRule.onNodeWithTag("wrapped_summary_toggle_button").performClick()
        composeTestRule.onNodeWithTag("wrapped_summary_root").assertIsDisplayed()

        // Trigger Save Playlist & Share Card from Summary View
        composeTestRule.onNodeWithTag("wrapped_save_playlist_button").performClick()
        composeTestRule.onNodeWithTag("wrapped_share_card_button").performClick()
        assertTrue(playlistSaved)
        assertTrue(shareTriggered)

        // Close Wrapped
        composeTestRule.onNodeWithTag("wrapped_summary_back_button").performClick()
        assertTrue(closed)
    }

    @Test
    fun homeHighlightBannerAndInsightsArchive_fireCallbacksCleanly() {
        val events = (1..8).map { day ->
            sampleEvent("Song $day", "Artist $day", "Pop", 2026, 12, day, 20)
        }
        val rollups = AfterLifeWrappedEngine.buildRollupsFromEvents(events)
        val archive = AfterLifeWrappedEngine.buildArchiveState(
            rollups = rollups,
            tracks = emptyList(),
            dismissedBannerKey = "",
            nowMs = timestampFor(2026, 12, 13)
        )
        val highlight = archive.homeHighlight!!

        var bannerOpened = false
        var bannerDismissed = false
        var archiveOpenedPeriod: WrappedPeriod? = null

        composeTestRule.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    HomeWrappedHighlightBanner(
                        highlight = highlight,
                        onOpenStory = { bannerOpened = true },
                        onDismiss = { bannerDismissed = true }
                    )
                    InsightsWrappedArchiveSection(
                        archiveState = archive,
                        onOpenWrappedStory = { archiveOpenedPeriod = it },
                        onOpenWrappedSummary = { archiveOpenedPeriod = it }
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("home_wrapped_highlight_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_wrapped_dismiss_button").performClick()
        assertTrue(bannerDismissed)

        composeTestRule.onNodeWithTag("home_wrapped_highlight_banner").performClick()
        assertTrue(bannerOpened)

        composeTestRule.onNodeWithTag("insights_wrapped_archive_section").assertIsDisplayed()
        composeTestRule.onNodeWithTag("wrapped_archive_card_${archive.monthlyEntries.first().period.key}").performClick()
        assertEquals(archive.monthlyEntries.first().period, archiveOpenedPeriod)
    }
}
