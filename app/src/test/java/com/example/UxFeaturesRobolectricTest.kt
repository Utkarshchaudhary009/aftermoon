package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.example.data.api.OnlineTrack
import com.example.data.discovery.HomeDiscoveryBundle
import com.example.data.discovery.HomeDiscoveryShelf
import com.example.data.local.TrackEntity
import com.example.playback.ActiveTrackStatus
import com.example.playback.PlaybackUiState
import com.example.ui.components.FullScreenNowPlayingSheet
import com.example.ui.components.SwipeableTrackContainer
import com.example.ui.components.homeEndlessFeedItems
import com.example.ui.viewmodel.UiLoadState
import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class UxFeaturesRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sampleTrack(id: Long, title: String, artist: String = "Artist $id"): TrackEntity =
        TrackEntity(
            id = id,
            title = title,
            artist = artist,
            album = "Album $id",
            durationMs = 210_000L,
            audioUri = "content://media/audio/$id"
        )

    private fun sampleOnlineTrack(id: String, title: String, artist: String): OnlineTrack =
        OnlineTrack(
            id = id,
            title = title,
            artists = artist,
            albumName = "Album $id",
            releaseYear = "2025",
            durationMs = 195_000L,
            explicit = false,
            coverUrl = null,
            trackUrl = "https://example.com/track/$id"
        )

    // -------------------------------------------------------------------------
    // 1. Up Next Queue Ordering Tests
    // -------------------------------------------------------------------------

    @Test
    fun upNextQueue_pinsCurrentTrackAtTop_listsUpcomingFirst_andAppendsEarlierAtBottom() {
        val queue = listOf(
            sampleTrack(1L, "Track 0 Earlier", "First Artist"),
            sampleTrack(2L, "Track 1 Earlier", "Second Artist"),
            sampleTrack(3L, "Track 2 Playing", "Current Artist"),
            sampleTrack(4L, "Track 3 Next", "Next Artist"),
            sampleTrack(5L, "Track 4 Last", "Last Artist")
        )
        val jumpedIndices = mutableListOf<Int>()
        val removedIndices = mutableListOf<Int>()

        composeTestRule.setContent {
            MaterialTheme {
                FullScreenNowPlayingSheet(
                    playbackState = PlaybackUiState(
                        currentTrack = queue[2],
                        queue = queue,
                        currentIndex = 2,
                        isPlaying = false,
                        durationMs = 210_000L,
                        positionMs = 45_000L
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
                    onJumpToQueueIndex = { jumpedIndices += it },
                    onRemoveFromQueue = { removedIndices += it }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("now_playing_queue").performClick()
        composeTestRule.waitForIdle()

        // Active track is pinned at the top in Now Playing card
        val nowPlayingRow = composeTestRule.onNodeWithTag("queue_now_playing_row")
        nowPlayingRow.assertIsDisplayed()
        composeTestRule.onNode(
            hasText("Track 2 Playing") and hasAnyAncestor(hasTestTag("queue_now_playing_row"))
        ).assertIsDisplayed()

        // Upcoming and Earlier tracks are displayed inside the queue list
        val track3Node = composeTestRule.onNode(
            hasText("Track 3 Next") and hasAnyAncestor(hasTestTag("up_next_queue_list"))
        ).assertIsDisplayed()
        val track4Node = composeTestRule.onNode(
            hasText("Track 4 Last") and hasAnyAncestor(hasTestTag("up_next_queue_list"))
        ).assertIsDisplayed()
        val earlierHeaderNode = composeTestRule.onNode(
            hasText("Earlier in Queue") and hasAnyAncestor(hasTestTag("up_next_queue_list"))
        ).assertIsDisplayed()
        val track0Node = composeTestRule.onNode(
            hasText("Track 0 Earlier") and hasAnyAncestor(hasTestTag("up_next_queue_list"))
        ).assertIsDisplayed()
        val track1Node = composeTestRule.onNode(
            hasText("Track 1 Earlier") and hasAnyAncestor(hasTestTag("up_next_queue_list"))
        ).assertIsDisplayed()

        // Verify strict top-to-bottom visual layout order:
        // Now Playing (Track 2) < Track 3 Next < Track 4 Last < "Earlier in Queue" < Track 0 Earlier < Track 1 Earlier
        val nowPlayingTop = nowPlayingRow.getUnclippedBoundsInRoot().top
        val track3Top = track3Node.getUnclippedBoundsInRoot().top
        val track4Top = track4Node.getUnclippedBoundsInRoot().top
        val earlierHeaderTop = earlierHeaderNode.getUnclippedBoundsInRoot().top
        val track0Top = track0Node.getUnclippedBoundsInRoot().top
        val track1Top = track1Node.getUnclippedBoundsInRoot().top

        assertTrue("Now Playing ($nowPlayingTop) must be above Track 3 Next ($track3Top)", nowPlayingTop < track3Top)
        assertTrue("Track 3 Next ($track3Top) must be above Track 4 Last ($track4Top)", track3Top < track4Top)
        assertTrue("Track 4 Last ($track4Top) must be above Earlier header ($earlierHeaderTop)", track4Top < earlierHeaderTop)
        assertTrue("Earlier header ($earlierHeaderTop) must be above Track 0 Earlier ($track0Top)", earlierHeaderTop < track0Top)
        assertTrue("Track 0 Earlier ($track0Top) must be above Track 1 Earlier ($track1Top)", track0Top < track1Top)

        // Verify clicking reordered rows preserves their true original queue indices
        track3Node.performClick()
        track0Node.performClick()
        composeTestRule.waitForIdle()
        assertEquals(listOf(3, 0), jumpedIndices)
    }

    @Test
    fun upNextQueue_whenAtFirstTrack_hidesEarlierSection() {
        val queue = listOf(
            sampleTrack(1L, "Opening Song"),
            sampleTrack(2L, "Second Song"),
            sampleTrack(3L, "Third Song")
        )

        composeTestRule.setContent {
            MaterialTheme {
                FullScreenNowPlayingSheet(
                    playbackState = PlaybackUiState(
                        currentTrack = queue[0],
                        queue = queue,
                        currentIndex = 0,
                        isPlaying = false,
                        durationMs = 210_000L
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

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("now_playing_queue").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNode(
            hasText("Opening Song") and hasAnyAncestor(hasTestTag("queue_now_playing_row"))
        ).assertIsDisplayed()
        composeTestRule.onNode(
            hasText("Second Song") and hasAnyAncestor(hasTestTag("up_next_queue_list"))
        ).assertIsDisplayed()
        composeTestRule.onNodeWithText("Earlier in Queue").assertDoesNotExist()
    }

    @Test
    fun upNextQueue_whenSingleTrack_showsEmptyNextMessage() {
        val queue = listOf(sampleTrack(1L, "Solo Song"))

        composeTestRule.setContent {
            MaterialTheme {
                FullScreenNowPlayingSheet(
                    playbackState = PlaybackUiState(
                        currentTrack = queue[0],
                        queue = queue,
                        currentIndex = 0,
                        isPlaying = false,
                        durationMs = 180_000L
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

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("now_playing_queue").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("No more songs lined up").assertIsDisplayed()
    }

    // -------------------------------------------------------------------------
    // 2. Play Next & Favorite Swipe Visual Confirmation Tests
    // -------------------------------------------------------------------------

    @Test
    fun swipeRightPastThreshold_triggersPlayNext_showsFullRowBanner_neverFlashesRemovedOnExit() {
        var playNextCount = 0
        var favoriteCount = 0

        composeTestRule.mainClock.autoAdvance = false

        composeTestRule.setContent {
            MaterialTheme {
                SwipeableTrackContainer(
                    isFavorite = false,
                    onSwipePlayNext = { playNextCount++ },
                    onSwipeToggleFavorite = { favoriteCount++ },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("swipe_row")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text("Test Track Row")
                    }
                }
            }
        }

        composeTestRule.mainClock.advanceTimeByFrame()

        composeTestRule.onNodeWithTag("swipe_row").performTouchInput {
            swipeRight(
                startX = width * 0.08f,
                endX = width * 0.92f,
                durationMillis = 250L
            )
        }

        // Advance past enter slide (220ms) so full-row sweep banner is fully visible
        composeTestRule.mainClock.advanceTimeBy(260L)

        assertEquals("Play Next callback should trigger once", 1, playNextCount)
        assertEquals("Favorite callback should not trigger on swipe right", 0, favoriteCount)
        composeTestRule.onNodeWithTag("swipe_confirm_banner").assertIsDisplayed()
        composeTestRule.onNodeWithText("Queued Next").assertIsDisplayed()
        composeTestRule.onNodeWithText("Removed from Favorites").assertDoesNotExist()

        // Step right into the middle of the exit slide-away animation (950ms hold + ~80ms into 260ms exit)
        composeTestRule.mainClock.advanceTimeBy(770L)
        composeTestRule.onNodeWithText("Queued Next").assertExists()
        composeTestRule.onNodeWithText("Removed from Favorites").assertDoesNotExist()

        // Finish exit animation -> banner cleanly disappears, returning to clean row
        composeTestRule.mainClock.advanceTimeBy(400L)
        composeTestRule.onNodeWithTag("swipe_confirm_banner").assertDoesNotExist()
        composeTestRule.onNodeWithText("Test Track Row").assertIsDisplayed()
    }

    @Test
    fun swipeLeftPastThreshold_togglesFavorite_neverFlashesRemovedOnAddExit_andUpdatesOnSecondSwipe() {
        var toggleCount = 0

        composeTestRule.mainClock.autoAdvance = false

        composeTestRule.setContent {
            var isFavorite by remember { mutableStateOf(false) }
            MaterialTheme {
                SwipeableTrackContainer(
                    isFavorite = isFavorite,
                    onSwipePlayNext = {},
                    onSwipeToggleFavorite = {
                        toggleCount++
                        isFavorite = !isFavorite
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("swipe_fav_row")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text("Favorite Swipe Song")
                    }
                }
            }
        }

        composeTestRule.mainClock.advanceTimeByFrame()

        // First swipe left -> Favorite added
        composeTestRule.onNodeWithTag("swipe_fav_row").performTouchInput {
            swipeLeft(
                startX = width * 0.92f,
                endX = width * 0.08f,
                durationMillis = 250L
            )
        }
        composeTestRule.mainClock.advanceTimeBy(260L)

        assertEquals(1, toggleCount)
        composeTestRule.onNodeWithTag("swipe_confirm_banner").assertIsDisplayed()
        composeTestRule.onNodeWithText("Added to Favorites").assertIsDisplayed()
        composeTestRule.onNodeWithText("Removed from Favorites").assertDoesNotExist()

        // Step right into the middle of the exit animation after 950ms hold -> MUST still say "Added to Favorites"
        composeTestRule.mainClock.advanceTimeBy(770L)
        composeTestRule.onNodeWithText("Added to Favorites").assertExists()
        composeTestRule.onNodeWithText("Removed from Favorites").assertDoesNotExist()

        // Complete auto-dismiss -> clean song row returns
        composeTestRule.mainClock.advanceTimeBy(400L)
        composeTestRule.onNodeWithTag("swipe_confirm_banner").assertDoesNotExist()

        // Second swipe left -> reads updated isFavorite=true and shows "Removed from Favorites"
        composeTestRule.onNodeWithTag("swipe_fav_row").performTouchInput {
            swipeLeft(
                startX = width * 0.92f,
                endX = width * 0.08f,
                durationMillis = 250L
            )
        }
        composeTestRule.mainClock.advanceTimeBy(260L)

        assertEquals(2, toggleCount)
        composeTestRule.onNodeWithTag("swipe_confirm_banner").assertIsDisplayed()
        composeTestRule.onNodeWithText("Removed from Favorites").assertIsDisplayed()

        // Complete second dismiss cleanly
        composeTestRule.mainClock.advanceTimeBy(1_200L)
        composeTestRule.onNodeWithTag("swipe_confirm_banner").assertDoesNotExist()
    }

    @Test
    fun shortSwipeBelowThreshold_doesNotTriggerActionOrConfirmation() {
        var playNextCount = 0
        var favoriteCount = 0

        composeTestRule.mainClock.autoAdvance = false

        composeTestRule.setContent {
            MaterialTheme {
                SwipeableTrackContainer(
                    isFavorite = false,
                    onSwipePlayNext = { playNextCount++ },
                    onSwipeToggleFavorite = { favoriteCount++ },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("swipe_short_row")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text("Short Swipe Song")
                    }
                }
            }
        }

        composeTestRule.mainClock.advanceTimeByFrame()

        composeTestRule.onNodeWithTag("swipe_short_row").performTouchInput {
            swipeRight(
                startX = 20f,
                endX = 45f,
                durationMillis = 150L
            )
        }
        composeTestRule.mainClock.advanceTimeBy(260L)

        assertEquals(0, playNextCount)
        assertEquals(0, favoriteCount)
        composeTestRule.onNodeWithTag("swipe_confirm_banner").assertDoesNotExist()
    }

    // -------------------------------------------------------------------------
    // 3. Home Feed Scrollable Song Rows: Single Purpose (Play Song, No Artist Click)
    // -------------------------------------------------------------------------

    @Test
    fun homeFeedTrackRows_tappingArtistText_playsSongInsteadOfOpeningArtist() {
        val quickPickTrack = sampleOnlineTrack("qp_1", "Midnight Echo", "Arijit Singh")
        val deckTrack = sampleOnlineTrack("deck_1", "Velvet Horizon", "Pritam Chakraborty")

        val streamedTracks = mutableListOf<String>()
        val openedArtists = mutableListOf<String>()

        val shelves = listOf(
            HomeDiscoveryShelf.QuickPicks(
                id = "shelf_qp",
                title = "Quick Picks",
                tracks = listOf(quickPickTrack),
                canExtend = false
            ),
            HomeDiscoveryShelf.TrackDeck(
                id = "shelf_deck",
                title = "Late Night Spotlight",
                tracks = listOf(deckTrack)
            )
        )

        composeTestRule.setContent {
            MaterialTheme {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    homeEndlessFeedItems(
                        isOnline = true,
                        discoveryState = UiLoadState.Success(
                            HomeDiscoveryBundle(suggestedTracks = listOf(quickPickTrack, deckTrack))
                        ),
                        quickResumeItems = emptyList(),
                        primaryShelves = shelves,
                        endlessShelves = emptyList(),
                        isLoadingMore = false,
                        suggestedPlaylists = emptyList(),
                        onlineMixes = emptyList(),
                        extendingShelfIds = emptySet(),
                        artists = emptyList(),
                        pickedArtistNames = emptyList(),
                        artistAvatarUrls = emptyMap(),
                        latestTaskByTrack = emptyMap(),
                        activeTrackStatus = ActiveTrackStatus(),
                        onRefresh = {},
                        onOpenInternetSettings = {},
                        onGoToLibrary = {},
                        onOpenLikedSongs = {},
                        onPlayQuickResumeTrack = {},
                        onOpenLocalPlaylist = {},
                        onResolveArtistAvatar = {},
                        onOpenArtist = { openedArtists += it },
                        onOpenSuggestedMix = {},
                        onOpenOnlineMix = {},
                        onOpenRecommendedPlaylist = {},
                        onOpenOnlineAlbum = {},
                        onOpenOnlinePlaylist = {},
                        onExtendShelf = {},
                        onStreamTrack = { track, _ -> streamedTracks += track.title },
                        onDownloadTrack = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()

        // Tap directly on the artist name text in the Quick Picks scrollable song row
        composeTestRule.onNodeWithText("Arijit Singh").assertIsDisplayed().performClick()
        // Tap directly on the artist name text in the Track Deck scrollable song row
        composeTestRule.onNodeWithText("Pritam Chakraborty").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals(
            "Tapping artist text in scrollable song rows must play the song",
            listOf("Midnight Echo", "Velvet Horizon"),
            streamedTracks
        )
        assertTrue(
            "Tapping artist text in scrollable song rows must NOT open artist profile, but opened: $openedArtists",
            openedArtists.isEmpty()
        )
    }
}
