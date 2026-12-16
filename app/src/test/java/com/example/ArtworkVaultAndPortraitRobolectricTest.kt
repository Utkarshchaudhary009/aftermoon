package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ApplicationProvider
import coil.decode.DataSource
import com.example.data.artwork.ArtworkAssetKind
import com.example.data.artwork.ArtworkQualityTier
import com.example.data.artwork.ArtworkUidResolver
import com.example.data.artwork.ArtworkVaultCoordinator
import com.example.data.artwork.ArtworkVaultRegistry
import com.example.data.artwork.ArtworkVaultStore
import com.example.data.artwork.VaultArtworkModel
import com.example.data.discovery.InsightArtistStat
import com.example.data.discovery.InsightsTimeframe
import com.example.data.discovery.ListeningInsightsSnapshot
import com.example.data.local.TrackEntity
import com.example.ui.components.ArtworkRequestFactory
import com.example.ui.components.ArtworkTier
import com.example.ui.screens.ListeningInsightsScreen
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ArtworkVaultAndPortraitRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val gb = 1024L * 1024L * 1024L
    private val mb = 1024L * 1024L

    @After
    fun tearDown() {
        ArtworkVaultRegistry.clearForTesting()
    }

    private fun samplePngBytes(sizePx: Int = 8): ByteArray {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun createTempVaultDir(): File =
        Files.createTempDirectory("afterlife_vault_test").toFile()

    @Test
    fun `ArtworkUidResolver collapses CDN shards, size variants, and transient query params to one UID`() {
        val apple100 = ArtworkUidResolver.resolve(
            "https://is1-ssl.mzstatic.com/image/thumb/Music126/v4/aa/bb/cc/cover.jpg/100x100bb.jpg?utm_source=home&token=abc"
        )!!
        val apple400 = ArtworkUidResolver.resolve(
            "https://is3-ssl.mzstatic.com/image/thumb/Music126/v4/aa/bb/cc/cover.jpg/400x400bb.jpg"
        )!!
        val apple800 = ArtworkUidResolver.resolve(
            "https://is5-ssl.mzstatic.com/image/thumb/Music126/v4/aa/bb/cc/cover.jpg/800x800cc.webp?expires=99999&sig=xyz"
        )!!
        val differentCover = ArtworkUidResolver.resolve(
            "https://is1-ssl.mzstatic.com/image/thumb/Music126/v4/dd/ee/ff/other.jpg/800x800bb.jpg"
        )!!

        assertEquals(apple100.uid, apple400.uid)
        assertEquals(apple400.uid, apple800.uid)
        assertNotEquals(apple100.uid, differentCover.uid)
        assertTrue(apple100.isResizableHost)
        assertTrue(apple100.previewUrl.contains("256x256bb.jpg"))
        assertTrue(apple100.masterUrl.contains("800x800bb.jpg"))

        // Google / YouTube Music size variants collapse cleanly
        val ytSmall = ArtworkUidResolver.resolve("https://lh3.googleusercontent.com/abc123XYZ=w120-h120-l90-rj")!!
        val ytLarge = ArtworkUidResolver.resolve("https://lh5.googleusercontent.com/abc123XYZ=w800-h800-l90-rj")!!
        assertEquals(ytSmall.uid, ytLarge.uid)
        assertTrue(ytSmall.isResizableHost)
        assertTrue(ytSmall.previewUrl.contains("=w256-h256"))
        assertTrue(ytSmall.masterUrl.contains("=w800-h800"))

        // Deezer size variants collapse cleanly
        val dzSmall = ArtworkUidResolver.resolve("https://e-cdns-images.dzcdn.net/images/cover/9a8b7c/250x250-000000-80-0-0.jpg")!!
        val dzLarge = ArtworkUidResolver.resolve("https://cdns-images.dzcdn.net/images/cover/9a8b7c/1000x1000-000000-80-0-0.jpg")!!
        assertEquals(dzSmall.uid, dzLarge.uid)
        assertTrue(dzSmall.isResizableHost)

        // Non-resizable hosts (Spotify CDN / Wikipedia) are treated as single-tier MASTER immediately
        val spotify = ArtworkUidResolver.resolve("https://i.scdn.co/image/ab67616d0000b273abcdef?utm_medium=share")!!
        val spotifyClean = ArtworkUidResolver.resolve("https://i.scdn.co/image/ab67616d0000b273abcdef")!!
        assertEquals(spotify.uid, spotifyClean.uid)
        assertFalse(spotify.isResizableHost)
        assertEquals(spotify.previewUrl, spotify.masterUrl)

        // Palette key collapses all size variants to one stable UID (zero flicker during upgrade)
        assertEquals(
            ArtworkUidResolver.resolvePaletteKey(apple100.originalUrl),
            ArtworkUidResolver.resolvePaletteKey(apple800.originalUrl)
        )
    }

    @Test
    fun `ArtworkRequestFactory shares identical diskCacheKey across all tiers and selects PREVIEW vs MASTER`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val url400 = "https://is2-ssl.mzstatic.com/image/thumb/Music1/v4/11/22/33/art.jpg/400x400bb.jpg"
        val url800 = "https://is4-ssl.mzstatic.com/image/thumb/Music1/v4/11/22/33/art.jpg/800x800bb.jpg"

        val mosaic = ArtworkRequestFactory.buildTierRequest(context, null, url400, ArtworkTier.MOSAIC_TILE)!!
        val thumb = ArtworkRequestFactory.buildTierRequest(context, null, url400, ArtworkTier.THUMBNAIL)!!
        val portrait = ArtworkRequestFactory.buildTierRequest(context, null, url800, ArtworkTier.PORTRAIT)!!
        val hero = ArtworkRequestFactory.buildTierRequest(context, null, url400, ArtworkTier.HERO)!!
        val banner = ArtworkRequestFactory.buildBannerRequest(context, url800, null, 800, 800)!!

        assertNotNull(mosaic.diskCacheKey)
        assertEquals(mosaic.diskCacheKey, thumb.diskCacheKey)
        assertEquals(thumb.diskCacheKey, portrait.diskCacheKey)
        assertEquals(portrait.diskCacheKey, hero.diskCacheKey)
        assertEquals(hero.diskCacheKey, banner.diskCacheKey)

        // Dense list/Home tiers use fast PREVIEW; Hero & large Banner upgrade to MASTER
        assertEquals(ArtworkQualityTier.PREVIEW, mosaic.desiredQuality)
        assertEquals(ArtworkQualityTier.PREVIEW, thumb.desiredQuality)
        assertEquals(ArtworkQualityTier.PREVIEW, portrait.desiredQuality)
        assertEquals(ArtworkQualityTier.MASTER, hero.desiredQuality)
        assertEquals(ArtworkQualityTier.MASTER, banner.desiredQuality)
    }

    @Test
    fun `computeAdaptiveCapBytes scales 150 to 300 MB and enforces low-storage safety guardrail`() {
        // Critically low storage (1 GB free) -> clamped by 5% guard (floor 64 MB)
        assertEquals(64L * mb, ArtworkVaultStore.computeAdaptiveCapBytes(1L * gb))
        // Tight storage (4 GB free) -> 150 MB (within 5% = 204 MB)
        assertEquals(150L * mb, ArtworkVaultStore.computeAdaptiveCapBytes(4L * gb))
        // Mid storage (10 GB free) -> 225 MB
        assertEquals(225L * mb, ArtworkVaultStore.computeAdaptiveCapBytes(10L * gb))
        // Spacious storage (32 GB free) -> capped at 300 MB
        assertEquals(300L * mb, ArtworkVaultStore.computeAdaptiveCapBytes(32L * gb))
    }

    @Test
    fun `ArtworkVaultStore enforces monotonic upgrade, rejects HTML payloads, and self-heals on evict`() = runTest {
        val dir = createTempVaultDir()
        val store = ArtworkVaultStore(vaultRootDir = dir)
        store.ensureLoaded()

        // Corrupt / HTML payload is rejected
        val htmlBytes = "<html><body>404 Not Found</body></html>".toByteArray()
        assertNull(
            store.commitBytes("art_v1_bad", htmlBytes, ArtworkQualityTier.PREVIEW, ArtworkAssetKind.COVER)
        )
        assertNull(store.peekEntry("art_v1_bad"))

        // Commit PREVIEW -> upgrade to MASTER -> attempt slow PREVIEW downgrade (must be ignored!)
        val previewBytes = samplePngBytes(4)
        val masterBytes = samplePngBytes(16)
        assertNotNull(store.commitBytes("art_v1_ok", previewBytes, ArtworkQualityTier.PREVIEW, ArtworkAssetKind.COVER))
        assertEquals(ArtworkQualityTier.PREVIEW, store.peekEntry("art_v1_ok")?.quality)

        assertNotNull(store.commitBytes("art_v1_ok", masterBytes, ArtworkQualityTier.MASTER, ArtworkAssetKind.COVER))
        assertEquals(ArtworkQualityTier.MASTER, store.peekEntry("art_v1_ok")?.quality)
        val masterSize = store.peekEntry("art_v1_ok")!!.sizeBytes

        // Slow PREVIEW must NEVER overwrite MASTER
        store.commitBytes("art_v1_ok", previewBytes, ArtworkQualityTier.PREVIEW, ArtworkAssetKind.COVER)
        assertEquals(ArtworkQualityTier.MASTER, store.peekEntry("art_v1_ok")?.quality)
        assertEquals(masterSize, store.peekEntry("art_v1_ok")?.sizeBytes)

        // Self-healing evict removes entry & file cleanly
        store.evictCorruptEntry("art_v1_ok")
        assertNull(store.peekEntry("art_v1_ok"))
        dir.deleteRecursively()
    }

    @Test
    fun `two-bucket vault pins Library songs and multi-artist credits, caps discovery artists at 200, and preserves Bucket A on Clear Cache`() = runTest {
        val dir = createTempVaultDir()
        val legacyDir = createTempVaultDir()
        File(legacyDir, "old_temp.bin").writeText("legacy")
        var fakeTime = 1_000_000L

        val store = ArtworkVaultStore(
            vaultRootDir = dir,
            legacyTempCacheDir = legacyDir,
            clockMs = { fakeTime }
        )
        store.ensureLoaded()
        val png = samplePngBytes(8)

        // Record portraits for a multi-artist collaboration in Library ("Artist A feat. Artist B")
        val urlA = "https://is1-ssl.mzstatic.com/image/thumb/a/800x800bb.jpg"
        val urlB = "https://is1-ssl.mzstatic.com/image/thumb/b/800x800bb.jpg"
        val coverUrl = "https://is1-ssl.mzstatic.com/image/thumb/song1/800x800bb.jpg"
        val recA = store.recordArtistPortrait("Artist A", urlA)!!
        val recB = store.recordArtistPortrait("Artist B", urlB)!!
        val coverUid = ArtworkUidResolver.resolve(coverUrl)!!.uid

        store.commitBytes(recA.uid, png, ArtworkQualityTier.MASTER, ArtworkAssetKind.ARTIST, urlA)
        store.commitBytes(recB.uid, png, ArtworkQualityTier.MASTER, ArtworkAssetKind.ARTIST, urlB)
        store.commitBytes(coverUid, png, ArtworkQualityTier.MASTER, ArtworkAssetKind.COVER, coverUrl)

        val libraryTrack = TrackEntity(
            id = 1L,
            title = "Collab Hit (feat. Artist B)",
            artist = "Artist A",
            album = "Vault Album",
            durationMs = 210_000L,
            audioUri = "/local/song1.mp3",
            coverArtPath = coverUrl
        )
        store.reconcileLibraryPins(listOf(libraryTrack))

        assertTrue(store.peekEntry(recA.uid)?.pinned == true)
        assertTrue(store.peekEntry(recB.uid)?.pinned == true)
        assertTrue(store.peekEntry(coverUid)?.pinned == true)

        // Persist and reload in a fresh session (so previous session touches do not block LRU eviction)
        for (i in 1..205) {
            fakeTime += 100L
            val discUrl = "https://is1-ssl.mzstatic.com/image/thumb/disc_$i/256x256bb.jpg"
            val uid = ArtworkUidResolver.resolve(discUrl)!!.uid
            store.commitBytes(uid, png, ArtworkQualityTier.PREVIEW, ArtworkAssetKind.ARTIST, discUrl)
        }
        store.flushIndexNow()

        // Cold restart: reload Vault from disk and enforce 200 non-library artist cap
        val reloaded = ArtworkVaultStore(
            vaultRootDir = dir,
            legacyTempCacheDir = legacyDir,
            clockMs = { fakeTime + 50_000L }
        )
        reloaded.ensureLoaded()
        reloaded.enforceBudgetsNow()

        val stats = reloaded.computeStats()
        assertEquals(ArtworkVaultStore.MAX_DISCOVERY_ARTISTS, stats.discoveryArtistCount)
        // Protected Bucket A entries survived 200-artist eviction!
        assertTrue(reloaded.peekEntry(recA.uid)?.pinned == true)
        assertTrue(reloaded.peekEntry(recB.uid)?.pinned == true)
        assertTrue(reloaded.peekEntry(coverUid)?.pinned == true)
        // Oldest non-library discovery artist (#1) was evicted, newest (#205) kept
        val oldestUid = ArtworkUidResolver.resolve("https://is1-ssl.mzstatic.com/image/thumb/disc_1/256x256bb.jpg")!!.uid
        val newestUid = ArtworkUidResolver.resolve("https://is1-ssl.mzstatic.com/image/thumb/disc_205/256x256bb.jpg")!!.uid
        assertNull(reloaded.peekEntry(oldestUid))
        assertNotNull(reloaded.peekEntry(newestUid))

        // Clear Cache wipes Discovery Bucket B while preserving Bucket A Protected Library Vault!
        reloaded.clearDiscoveryCache()
        val afterClear = reloaded.computeStats()
        assertEquals(0, afterClear.discoveryEntries)
        assertEquals(3, afterClear.pinnedEntries)
        assertNotNull(reloaded.peekEntry(recA.uid))
        assertNotNull(reloaded.peekEntry(recB.uid))
        assertNotNull(reloaded.peekEntry(coverUid))

        // Removing the last song by Artist A & B cleanly unpins them back into Discovery LRU!
        reloaded.reconcileLibraryPins(emptyList())
        assertFalse(reloaded.peekEntry(recA.uid)?.pinned == true)
        assertFalse(reloaded.peekEntry(recB.uid)?.pinned == true)
        assertFalse(reloaded.peekEntry(coverUid)?.pinned == true)

        dir.deleteRecursively()
        legacyDir.deleteRecursively()
    }

    @Test
    fun `offline MASTER upgrade keeps saved 256px PREVIEW silently without error`() = runTest {
        val dir = createTempVaultDir()
        val store = ArtworkVaultStore(vaultRootDir = dir)
        store.ensureLoaded()

        // Unreachable client simulates offline failure during 256 -> 800 upgrade
        val offlineClient = OkHttpClient.Builder()
            .connectTimeout(50, TimeUnit.MILLISECONDS)
            .readTimeout(50, TimeUnit.MILLISECONDS)
            .build()
        val coordinator = ArtworkVaultCoordinator(store, offlineClient)

        val identity = ArtworkUidResolver.resolve("https://127.0.0.1:1/image/thumb/x/800x800bb.jpg")!!
        store.commitBytes(identity.uid, samplePngBytes(8), ArtworkQualityTier.PREVIEW, ArtworkAssetKind.COVER)

        val (file, source) = coordinator.fetchOrLoad(
            VaultArtworkModel(
                identity = identity,
                desiredQuality = ArtworkQualityTier.MASTER,
                assetKind = ArtworkAssetKind.COVER
            )
        )
        assertEquals(DataSource.DISK, source)
        assertTrue(file.exists() && file.length() > 0L)
        dir.deleteRecursively()
    }

    @Test
    fun `ListeningInsightsScreen requests real artist portraits for 1st, 2nd, and 3rd podium artists`() {
        val requestedArtists = mutableListOf<String>()
        val insights = ListeningInsightsSnapshot(
            timeframe = InsightsTimeframe.ALL_TIME,
            totalListenTimeMs = 240L * 60_000L,
            totalSessions = 60,
            completedSessions = 55,
            topArtists = listOf(
                InsightArtistStat("The Weeknd", playCount = 30, listenMs = 120L * 60_000L, completions = 28, coverArtHint = "/song/cover1.jpg"),
                InsightArtistStat("Arijit Singh", playCount = 20, listenMs = 80L * 60_000L, completions = 18, coverArtHint = "/song/cover2.jpg"),
                InsightArtistStat("Daft Punk", playCount = 10, listenMs = 40L * 60_000L, completions = 9, coverArtHint = "/song/cover3.jpg")
            )
        )

        composeRule.setContent {
            MaterialTheme {
                ListeningInsightsScreen(
                    insights = insights,
                    selectedTimeframe = InsightsTimeframe.ALL_TIME,
                    onSelectTimeframe = {},
                    onBack = {},
                    onOpenArtist = {},
                    onPlayTrack = {},
                    onSearchAndPlaySong = { _, _ -> },
                    onEditTasteArtists = {},
                    onResetTasteHistory = {},
                    artistAvatarUrls = emptyMap(),
                    settledArtistAvatars = emptySet(),
                    onRequestArtistAvatar = { requestedArtists.add(it) }
                )
            }
        }
        composeRule.waitForIdle()

        // Even before scrolling, proactive LaunchedEffect requested portraits for #1, #2, and #3
        assertTrue("Expected 1st artist portrait requested", "The Weeknd" in requestedArtists)
        assertTrue("Expected 2nd artist portrait requested", "Arijit Singh" in requestedArtists)
        assertTrue("Expected 3rd artist portrait requested", "Daft Punk" in requestedArtists)

        composeRule.onNode(hasScrollToKeyAction()).performScrollToKey("insights_top_artists")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("insights_podium_artist_1").assertExists()
        composeRule.onNodeWithTag("insights_podium_artist_2").assertExists()
        composeRule.onNodeWithTag("insights_podium_artist_3").assertExists()
    }
}
