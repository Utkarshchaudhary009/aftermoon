package com.example

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.example.data.api.AfterLifeApiRepository
import com.example.data.api.ArtistProfileData
import com.example.data.api.OnlineTrack
import com.example.data.lyrics.FetchedLyricsResult
import com.example.data.lyrics.LyricsRepository
import com.example.data.metadata.LocalAudioMetadataParser
import com.example.ui.components.ArtworkTier
import com.example.ui.theme.ArtworkSwatchCache
import com.example.ui.theme.ExtractedSwatches
import com.example.util.MemoryBudgetProvider
import com.example.util.MemoryTier
import com.example.util.MemoryTrimAction
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdaptiveMemoryPerformanceRobolectricTest {

    private val gb = 1024L * 1024L * 1024L

    @After
    fun tearDown() {
        ArtworkSwatchCache.configureMaxSize(500)
        ArtworkSwatchCache.clear()
    }

    @Test
    fun `resolveTier classifies low-RAM, standard, and high-memory devices accurately`() {
        assertEquals(
            MemoryTier.LOW_RAM,
            MemoryBudgetProvider.resolveTier(
                isLowRamDevice = true,
                memoryClassMb = 256,
                largeMemoryClassMb = 512,
                totalDeviceRamBytes = 4L * gb
            )
        )
        assertEquals(
            MemoryTier.LOW_RAM,
            MemoryBudgetProvider.resolveTier(
                isLowRamDevice = false,
                memoryClassMb = 128,
                largeMemoryClassMb = 256,
                totalDeviceRamBytes = 2L * gb
            )
        )
        assertEquals(
            MemoryTier.LOW_RAM,
            MemoryBudgetProvider.resolveTier(
                isLowRamDevice = false,
                memoryClassMb = 256,
                largeMemoryClassMb = 512,
                totalDeviceRamBytes = 3L * gb
            )
        )
        assertEquals(
            MemoryTier.STANDARD,
            MemoryBudgetProvider.resolveTier(
                isLowRamDevice = false,
                memoryClassMb = 256,
                largeMemoryClassMb = 384,
                totalDeviceRamBytes = 4L * gb
            )
        )
        assertEquals(
            MemoryTier.HIGH_MEMORY,
            MemoryBudgetProvider.resolveTier(
                isLowRamDevice = false,
                memoryClassMb = 256,
                largeMemoryClassMb = 512,
                totalDeviceRamBytes = 8L * gb
            )
        )
    }

    @Test
    fun `forPhysicalRam scales Art RAM and pools proportionally across 2GB to 16GB phones`() {
        val mb = 1024L * 1024L
        val ram2Gb = MemoryBudgetProvider.forPhysicalRam(2L * gb, isLowRamDevice = true)
        val ram3Gb = MemoryBudgetProvider.forPhysicalRam(3L * gb)
        val ram4Gb = MemoryBudgetProvider.forPhysicalRam(4L * gb)
        val ram8Gb = MemoryBudgetProvider.forPhysicalRam(8L * gb)
        val ram16Gb = MemoryBudgetProvider.forPhysicalRam(16L * gb)

        // ~0.9% of physical RAM scales monotonically from 2 GB -> 3 GB -> 4 GB -> 8 GB -> capped 128 MB on 16 GB
        assertTrue(ram2Gb.coilTargetMemoryBytes in (16L * mb)..(20L * mb))
        assertTrue(ram3Gb.coilTargetMemoryBytes in (26L * mb)..(29L * mb))
        assertTrue(ram4Gb.coilTargetMemoryBytes in (35L * mb)..(38L * mb))
        assertTrue(ram8Gb.coilTargetMemoryBytes in (72L * mb)..(76L * mb))
        assertEquals(MemoryBudgetProvider.MAX_ART_RAM_BYTES, ram16Gb.coilTargetMemoryBytes)

        assertTrue(ram3Gb.coilTargetMemoryBytes < ram4Gb.coilTargetMemoryBytes)
        assertTrue(ram4Gb.coilTargetMemoryBytes < ram8Gb.coilTargetMemoryBytes)
        assertTrue(ram3Gb.backgroundGraceDelayMs < ram8Gb.backgroundGraceDelayMs)
        assertTrue(ram3Gb.artistProfileCacheCapacity < ram8Gb.artistProfileCacheCapacity)

        // Per-app Java heap guardrail: even on an 8 GB phone, if the OEM caps app heap at 128 MB,
        // Art RAM stays bounded to <= 25% of that heap (32 MB) to prevent OOM.
        assertEquals(
            32 * 1024 * 1024,
            MemoryBudgetProvider.resolveCoilMemoryCacheBytes(
                maxHeapBytes = 128L * mb,
                budget = ram8Gb
            )
        )
    }

    @Test
    @Suppress("DEPRECATION")
    fun `decideTrimAction preserves Art RAM on UI_HIDDEN and soft-trims only on BACKGROUND`() {
        assertEquals(
            MemoryTrimAction.NONE,
            MemoryBudgetProvider.decideTrimAction(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        )
        assertEquals(
            MemoryTrimAction.NONE,
            MemoryBudgetProvider.decideTrimAction(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        )
        assertEquals(
            MemoryTrimAction.NONE,
            MemoryBudgetProvider.decideTrimAction(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        )
        assertEquals(
            MemoryTrimAction.SOFT_TRIM_STRONG_ART_ONLY,
            MemoryBudgetProvider.decideTrimAction(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        )
        assertEquals(
            MemoryTrimAction.SOFT_TRIM_STRONG_ART_ONLY,
            MemoryBudgetProvider.decideTrimAction(ComponentCallbacks2.TRIM_MEMORY_MODERATE)
        )
        assertEquals(
            MemoryTrimAction.FULL_EVICT,
            MemoryBudgetProvider.decideTrimAction(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        )
        assertEquals(
            MemoryTrimAction.FULL_EVICT,
            MemoryBudgetProvider.decideTrimAction(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        )
    }

    @Test
    fun `ArtworkTier uses crisp 32-bit ARGB_8888 for Hero and Portrait across all tiers`() {
        val low = MemoryBudgetProvider.forTier(MemoryTier.LOW_RAM)
        val std = MemoryBudgetProvider.forTier(MemoryTier.STANDARD)
        val high = MemoryBudgetProvider.forTier(MemoryTier.HIGH_MEMORY)

        assertEquals(Bitmap.Config.ARGB_8888, ArtworkTier.HERO.resolvedBitmapConfig(low))
        assertEquals(Bitmap.Config.ARGB_8888, ArtworkTier.HERO.resolvedBitmapConfig(std))
        assertEquals(Bitmap.Config.ARGB_8888, ArtworkTier.HERO.resolvedBitmapConfig(high))

        assertEquals(Bitmap.Config.ARGB_8888, ArtworkTier.PORTRAIT.resolvedBitmapConfig(low))
        assertEquals(Bitmap.Config.ARGB_8888, ArtworkTier.PORTRAIT.resolvedBitmapConfig(std))
        assertEquals(Bitmap.Config.ARGB_8888, ArtworkTier.PORTRAIT.resolvedBitmapConfig(high))

        assertEquals(Bitmap.Config.RGB_565, ArtworkTier.THUMBNAIL.resolvedBitmapConfig(low))
        assertEquals(Bitmap.Config.RGB_565, ArtworkTier.THUMBNAIL.resolvedBitmapConfig(std))
        assertEquals(Bitmap.Config.ARGB_8888, ArtworkTier.THUMBNAIL.resolvedBitmapConfig(high))

        assertEquals(Bitmap.Config.RGB_565, ArtworkTier.MOSAIC_TILE.resolvedBitmapConfig(high))

        assertEquals(800, ArtworkTier.HERO.resolvedMaxPx(std))
        assertEquals(360, ArtworkTier.PORTRAIT.resolvedMaxPx(std))
        assertEquals(192, ArtworkTier.THUMBNAIL.resolvedMaxPx(std))
        assertEquals(640, ArtworkTier.HERO.resolvedMaxPx(low))
    }

    @Test
    fun `prewarmBytesForNetwork scales properly for Wi-Fi and cellular`() {
        val std = MemoryBudgetProvider.forTier(MemoryTier.STANDARD)
        val low = MemoryBudgetProvider.forTier(MemoryTier.LOW_RAM)

        assertEquals(1_536L * 1024L, MemoryBudgetProvider.prewarmBytesForNetwork(true, std))
        assertEquals(384L * 1024L, MemoryBudgetProvider.prewarmBytesForNetwork(false, std))
        assertEquals(1_024L * 1024L, MemoryBudgetProvider.prewarmBytesForNetwork(true, low))
        assertEquals(256L * 1024L, MemoryBudgetProvider.prewarmBytesForNetwork(false, low))
    }

    @Test
    fun `AfterLifeApiRepository uses true LRU eviction without clear-all cliffs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = AfterLifeApiRepository(
            okHttpClient = OkHttpClient(),
            moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build(),
            metadataParser = LocalAudioMetadataParser(context),
            appContext = context,
            memoryBudget = MemoryBudgetProvider.forTier(MemoryTier.STANDARD)
        )

        assertEquals(60, repo.artistProfileCacheMaxSize())
        assertEquals(80, repo.albumTracksCacheMaxSize())

        // Insert 61 artist profiles: entry #1 should be evicted, while #2..#61 all remain (no clear-all!)
        for (i in 1..61) {
            repo.putArtistProfileInCache(
                "artist_$i",
                ArtistProfileData(
                    name = "Artist $i",
                    artistId = "$i",
                    heroImageUrl = null,
                    genres = emptyList(),
                    profileUrl = null,
                    topSongs = emptyList(),
                    albums = emptyList(),
                    singles = emptyList(),
                    similarArtists = emptyList(),
                    bio = null,
                    careerSpan = null
                )
            )
        }
        assertEquals(60, repo.artistProfileCacheSize())
        assertNull(repo.getArtistProfileFromCache("artist_1"))
        assertNotNull(repo.getArtistProfileFromCache("artist_2"))
        assertNotNull(repo.getArtistProfileFromCache("artist_61"))

        // Insert 81 album tracklists: entry #1 evicted, #2..#81 preserved
        for (i in 1..81) {
            repo.putAlbumTracksInCache(
                "https://music.apple.com/album/$i",
                listOf(
                    OnlineTrack(
                        id = "t_$i",
                        title = "Track $i",
                        artists = "Artist",
                        albumName = "Album $i",
                        releaseYear = "2025",
                        durationMs = 200_000L,
                        explicit = false,
                        coverUrl = null,
                        trackUrl = "https://music.apple.com/song/$i"
                    )
                )
            )
        }
        assertEquals(80, repo.albumTracksCacheSize())
        assertNull(repo.getAlbumTracksFromCache("https://music.apple.com/album/1"))
        assertNotNull(repo.getAlbumTracksFromCache("https://music.apple.com/album/2"))
        assertNotNull(repo.getAlbumTracksFromCache("https://music.apple.com/album/81"))
    }

    @Test
    fun `ArtworkSwatchCache holds 500 entries and survives UI_HIDDEN and BACKGROUND trims`() {
        val app = ApplicationProvider.getApplicationContext<AfterLifeApplication>()
        ArtworkSwatchCache.configureMaxSize(500)
        ArtworkSwatchCache.clear()

        val sample = ExtractedSwatches(
            dominant = 0xFF112233.toInt(),
            vibrant = 0xFF445566.toInt(),
            lightVibrant = null,
            darkVibrant = null,
            muted = null,
            darkMuted = null,
            lightMuted = null
        )
        for (i in 1..100) {
            ArtworkSwatchCache.put("cover_$i", sample)
        }
        assertEquals(100, ArtworkSwatchCache.size())

        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(100, ArtworkSwatchCache.size())

        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(100, ArtworkSwatchCache.size())

        @Suppress("DEPRECATION")
        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(0, ArtworkSwatchCache.size())
    }

    @Test
    fun `LyricsRepository LRU caches hits and expires negative misses after TTL`() = runTest {
        var nowMs = 1_000_000L
        val repo = LyricsRepository(
            okHttpClient = OkHttpClient(),
            memoryBudget = MemoryBudgetProvider.forTier(MemoryTier.STANDARD),
            clockMs = { nowMs }
        )

        assertEquals(200, repo.maxCacheSize())

        val synced = FetchedLyricsResult(
            lyrics = "[00:01.00] Hello world",
            isSynced = true,
            source = "LRCLIB (Synced)"
        )
        repo.putCachedLyrics("Midnight City", "M83", synced)
        val hit = repo.fetchBestLyrics("Midnight City", "M83")
        assertNotNull(hit)
        assertEquals(synced.lyrics, hit?.lyrics)
        assertTrue(hit?.isSynced == true)

        // Miss entry is cached within MISS_CACHE_TTL_MS and cleared once expired
        repo.putCachedLyrics("Instrumental Track", "Composer", null)
        assertEquals(2, repo.cacheSize())
        assertNull(repo.peekCachedLyrics("Instrumental Track", "Composer"))
        assertEquals(2, repo.cacheSize())

        nowMs += LyricsRepository.MISS_CACHE_TTL_MS + 1_000L
        assertNull(repo.peekCachedLyrics("Instrumental Track", "Composer"))
        assertEquals(1, repo.cacheSize())
    }
}
