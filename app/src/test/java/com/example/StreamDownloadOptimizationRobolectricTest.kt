package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.data.discovery.UserTasteProfile
import com.example.data.local.AppThemeMode
import com.example.data.local.AutoDownloadMode
import com.example.data.update.AppUpdateState
import com.example.util.AppMemorySnapshot
import com.example.ui.viewmodel.UiLoadState

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.download.SongDownloadManager
import com.example.data.local.StreamingQualityMode
import com.example.playback.StreamCacheManager
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AfterLifeTheme
import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class StreamDownloadOptimizationRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun unifiedAudioQuality_supportsFourFormatsAndMigratesLegacyAlacToFlac() {
        assertEquals(
            listOf(
                StreamingQualityMode.M4A,
                StreamingQualityMode.AAC,
                StreamingQualityMode.MP3,
                StreamingQualityMode.FLAC
            ),
            StreamingQualityMode.entries
        )
        assertEquals(StreamingQualityMode.M4A, StreamingQualityMode.fromLegacyDownloadFormat(0))
        assertEquals(StreamingQualityMode.FLAC, StreamingQualityMode.fromLegacyDownloadFormat(1))
        assertEquals(StreamingQualityMode.FLAC, StreamingQualityMode.fromLegacyDownloadFormat(2)) // ALAC -> FLAC
        assertEquals(StreamingQualityMode.MP3, StreamingQualityMode.fromLegacyDownloadFormat(3))
    }

    @Test
    fun streamCacheProgress_enforcesStrict40PercentAutoSaveThreshold() {
        val belowThreshold = StreamCacheManager.StreamCacheProgress(
            cachedBytes = 350_000L,
            contentLength = 1_000_000L
        )
        assertFalse(belowThreshold.exceedsAutoSaveThreshold())
        assertFalse(belowThreshold.isComplete)

        val exact40Percent = StreamCacheManager.StreamCacheProgress(
            cachedBytes = 400_000L,
            contentLength = 1_000_000L
        )
        assertFalse(exact40Percent.exceedsAutoSaveThreshold())

        val over40Percent = StreamCacheManager.StreamCacheProgress(
            cachedBytes = 410_000L,
            contentLength = 1_000_000L
        )
        assertTrue(over40Percent.exceedsAutoSaveThreshold())
        assertFalse(over40Percent.isComplete)

        val fullyCached = StreamCacheManager.StreamCacheProgress(
            cachedBytes = 1_000_000L,
            contentLength = 1_000_000L,
            contiguousFromZeroBytes = 1_000_000L
        )
        assertTrue(fullyCached.exceedsAutoSaveThreshold())
        assertTrue(fullyCached.isComplete)

        val unknownLength = StreamCacheManager.StreamCacheProgress(
            cachedBytes = 500_000L,
            contentLength = -1L
        )
        assertFalse(unknownLength.exceedsAutoSaveThreshold())
        assertFalse(unknownLength.isComplete)
    }

    @Test
    fun sniffAudioExtension_accuratelyDistinguishesMp4M4aMp3FlacAndRawAdtsAac() {
        // FLAC: "fLaC"
        assertEquals(
            "flac",
            StreamCacheManager.sniffAudioExtension(byteArrayOf(0x66, 0x4C, 0x61, 0x43, 0x00, 0x00, 0x00, 0x22))
        )
        // MP4 / M4A (including MP4-wrapped AAC): "ftyp" at offset 4
        assertEquals(
            "m4a",
            StreamCacheManager.sniffAudioExtension(byteArrayOf(0x00, 0x00, 0x00, 0x20, 0x66, 0x74, 0x79, 0x70))
        )
        // MP3 with ID3v2 header
        assertEquals(
            "mp3",
            StreamCacheManager.sniffAudioExtension(byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00))
        )
        // Raw MP3 MPEG-1 Layer III frame sync (0xFF 0xFB)
        assertEquals(
            "mp3",
            StreamCacheManager.sniffAudioExtension(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00))
        )
        // Raw ADTS AAC (MPEG-4: 0xFF 0xF1, MPEG-2: 0xFF 0xF9) must NOT be mislabeled as mp3
        assertEquals(
            "aac",
            StreamCacheManager.sniffAudioExtension(byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte()))
        )
        assertEquals(
            "aac",
            StreamCacheManager.sniffAudioExtension(byteArrayOf(0xFF.toByte(), 0xF9.toByte(), 0x50, 0x80.toByte()))
        )
        // OGG & WAV
        assertEquals(
            "ogg",
            StreamCacheManager.sniffAudioExtension(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        )
        assertEquals(
            "wav",
            StreamCacheManager.sniffAudioExtension(byteArrayOf(0x52, 0x49, 0x46, 0x46))
        )
    }

    @Test
    fun appContainer_isolatesCoverApiAndDownloadOkHttpPoolsWithSingleDownloadConcurrency() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        val apiClient = AppContainer.createApiOkHttpClient(app.cacheDir)
        val coverClient = AppContainer.createCoverOkHttpClient()
        val downloadClient = AppContainer.createDownloadOkHttpClient()

        // Distinct client instances
        assertNotSame(apiClient, coverClient)
        assertNotSame(apiClient, downloadClient)
        assertNotSame(coverClient, downloadClient)

        // Strictly isolated Dispatchers so downloads can never queue covers or API lookups
        assertNotSame(apiClient.dispatcher, coverClient.dispatcher)
        assertNotSame(apiClient.dispatcher, downloadClient.dispatcher)
        assertNotSame(coverClient.dispatcher, downloadClient.dispatcher)

        // Strictly isolated ConnectionPools so long audio transfers never starve cover sockets
        assertNotSame(apiClient.connectionPool, coverClient.connectionPool)
        assertNotSame(apiClient.connectionPool, downloadClient.connectionPool)
        assertNotSame(coverClient.connectionPool, downloadClient.connectionPool)

        // Generous cover concurrency vs tightly bounded downloads
        assertEquals(10, coverClient.dispatcher.maxRequestsPerHost)
        assertEquals(8, apiClient.dispatcher.maxRequestsPerHost)
        assertEquals(2, downloadClient.dispatcher.maxRequestsPerHost)
        assertEquals(null, downloadClient.cache)

        // Single active download at a time
        assertEquals(1, SongDownloadManager.MAX_CONCURRENT_DOWNLOADS)
    }

    @Test
    fun settingsScreen_showsUnifiedAudioQualityAndNoDuplicateDownloadFormatPicker() {
        var selectedMode = StreamingQualityMode.M4A

        composeTestRule.setContent {
            var currentMode by remember { mutableStateOf(selectedMode) }
            AfterLifeTheme {
                SettingsScreen(
                    isSignedIn = false,
                    userDisplayName = "Listener",
                    userEmail = null,
                    profileState = UiLoadState.Idle,
                    cloudPlaylistsState = UiLoadState.Idle,
                    cloudTracksState = UiLoadState.Idle,
                    localTracks = emptyList(),
                    localPlaylistCount = 0,
                    isSyncing = false,
                    syncSummary = null,
                    themeMode = AppThemeMode.LIGHT,
                    sleepTimerRemainingMs = null,
                    gaplessPlayback = true,
                    crossfadeSeconds = 0,
                    autoDownloadMode = AutoDownloadMode.ALWAYS,
                    downloadDirectoryPath = "Music/AfterLife",
                    filterLocalRecordings = true,
                    minTrackDurationSeconds = 30,
                    imageCacheSizeLabel = "12 MB",
                    memorySnapshot = AppMemorySnapshot(),
                    tasteProfile = UserTasteProfile(),
                    autoCheckAppUpdates = true,
                    appUpdateState = AppUpdateState.Idle,
                    onBack = {},
                    onSyncNow = {},
                    onRestoreCloudTrack = {},
                    onRestoreAllCloudTracks = {},
                    onSignOut = {},
                    onOpenArtist = {},
                    onEditTasteArtists = {},
                    onResetTasteHistory = {},
                    onThemeModeChange = {},
                    onSetSleepTimer = {},
                    onGaplessPlaybackChange = {},
                    onCrossfadeSecondsChange = {},
                    onAutoDownloadModeChange = {},
                    onFilterLocalRecordingsChange = {},
                    onMinTrackDurationChange = {},
                    onCleanupRecordings = {},
                    onClearImageCache = {},
                    onRefreshMemory = {},
                    onTrimMemoryCaches = {},
                    onScanDeviceAudio = {},
                    onImportFiles = {},
                    onImportFolder = {},
                    onAutoCheckAppUpdatesChange = {},
                    onCheckForAppUpdate = {},
                    onOpenUpdateDownloadUrl = {},
                    streamingQualityMode = currentMode,
                    onStreamingQualityModeChange = {
                        currentMode = it
                        selectedMode = it
                    }
                )
            }
        }
        composeTestRule.waitForIdle()

        // Scroll Settings LazyColumn to Playback hub and open it
        composeTestRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_hub_playback"))
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_hub_playback").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_streaming_quality_card"))
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_streaming_quality_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("streaming_quality_m4a").assertIsDisplayed()
        composeTestRule.onNodeWithTag("streaming_quality_aac").assertIsDisplayed()
        composeTestRule.onNodeWithTag("streaming_quality_mp3").assertIsDisplayed()
        composeTestRule.onNodeWithTag("streaming_quality_flac").performClick()
        composeTestRule.waitForIdle()

        assertEquals(StreamingQualityMode.FLAC, selectedMode)

        // Old separate download_format_* picker must not exist
        composeTestRule.onNodeWithTag("download_format_flac").assertDoesNotExist()
    }
}
