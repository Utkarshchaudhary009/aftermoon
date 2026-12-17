package com.example

import com.example.data.SongAvailabilityIndex
import com.example.data.SongIdentity
import com.example.data.SongIdentityMatcher
import com.example.data.SongTextNormalizer
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.TrackEntity
import com.example.data.matchKey
import com.example.data.toSongIdentity
import com.example.data.encodePlaylistKey
import com.example.data.findByPlaylistKey
import com.example.data.matchesPlaylistKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongAvailabilityTest {

    @Test
    fun normalizerRemovesPunctuationAndDiacriticsButKeepsParentheses() {
        assertEquals("dont stop", SongTextNormalizer.normalize("Don't Stop!"))
        assertEquals("cafe (live)", SongTextNormalizer.normalize("Café (Live)"))
        assertEquals("song (remastered)", SongTextNormalizer.normalize("Song [Remastered]"))
        assertEquals("a b", SongTextNormalizer.normalize("  A   B  "))
        assertEquals("ac dc", SongTextNormalizer.normalize("AC/DC"))
        assertEquals("(live)", SongTextNormalizer.normalize("（Live）"))
        assertNotEquals(
            SongTextNormalizer.normalize("が"),
            SongTextNormalizer.normalize("か")
        )
        assertNotEquals(
            SongTextNormalizer.normalize("का"),
            SongTextNormalizer.normalize("क")
        )
    }

    @Test
    fun featuredCreditsMovedBetweenTitleAndArtistStillMatch() {
        val index = SongAvailabilityIndex(
            listOf(
                TrackEntity(
                    id = 1L,
                    title = "Shared Song (feat. Guest)",
                    artist = "Main Artist",
                    durationMs = 200_000L,
                    audioUri = "/music/a.flac"
                )
            )
        ) { it.toSongIdentity() }

        assertTrue(
            index.contains(
                SongIdentity(
                    title = "Shared Song",
                    artist = "Guest",
                    durationMs = 201_000L
                )
            )
        )
    }

    @Test
    fun configurableDurationToleranceAndOverflowSafeComparison() {
        val track = TrackEntity(
            id = 1L,
            title = "Song",
            artist = "Artist",
            durationMs = 200_000L,
            audioUri = "/music/a.flac"
        )
        val relinkIndex = SongAvailabilityIndex(
            items = listOf(track),
            durationToleranceMs = 15_000L
        ) { it.toSongIdentity() }

        assertTrue(relinkIndex.contains(SongIdentity(title = "Song", artist = "Artist", durationMs = 210_000L)))
        assertFalse(
            SongAvailabilityIndex(listOf(track)) { it.toSongIdentity() }
                .contains(SongIdentity(title = "Song", artist = "Artist", durationMs = Long.MAX_VALUE))
        )
    }

    @Test
    fun playlistKeyMatchingHandlesPipeInTitle() {
        val identity = SongIdentity(title = "A|B", artist = "C")
        assertTrue(identity.matchesPlaylistKey("a|b|c"))
        assertTrue(identity.matchesPlaylistKey("A|B|C"))
        assertTrue(identity.matchesPlaylistKey(encodePlaylistKey("A|B", "C")))
        assertFalse(identity.matchesPlaylistKey("a|c"))
    }

    @Test
    fun escapedPlaylistKeyDisambiguatesPipeInTitleAndArtist() {
        val wrongTrack = TrackEntity(
            id = 1L,
            title = "A",
            artist = "B C D",
            audioUri = "/music/one.flac"
        )
        val targetTrack = TrackEntity(
            id = 2L,
            title = "A|B",
            artist = "C|D",
            audioUri = "/music/two.flac"
        )
        val index = SongAvailabilityIndex(listOf(wrongTrack, targetTrack)) { it.toSongIdentity() }

        val key = encodePlaylistKey("A|B", "C|D")
        assertEquals(targetTrack, index.findByPlaylistKey(key))
        assertTrue(targetTrack.toSongIdentity().matchesPlaylistKey(key))
        assertFalse(wrongTrack.toSongIdentity().matchesPlaylistKey(key))
    }

    @Test
    fun legacyPlaylistKeyWithBackslashIsNotDropped() {
        val identity = SongIdentity(title = "A\\", artist = "B")
        assertTrue(identity.matchesPlaylistKey("a\\|b"))
        assertTrue(identity.matchesPlaylistKey("A\\|B"))
        val backslashIdentity = SongIdentity(title = "A\\B", artist = "C")
        assertTrue(backslashIdentity.matchesPlaylistKey("a\\b|c"))
    }

    @Test
    fun escapedPlaylistKeyRoundTripsBackslashAndPipe() {
        val identity = SongIdentity(title = "A\\", artist = "B|C")
        val key = encodePlaylistKey(identity.title, identity.artist)
        assertTrue(identity.matchesPlaylistKey(key))
        val index = SongAvailabilityIndex(listOf(identity)) { it }
        assertEquals(identity, index.findByPlaylistKey(key))
    }

    @Test
    fun catalogIdMatchWinsEvenWhenMetadataDiffers() {
        val track = TrackEntity(
            id = 1L,
            title = "Completely Different",
            artist = "Another Artist",
            durationMs = 999_000L,
            audioUri = "/music/a.flac",
            spotifyTrackId = "catalog-1"
        )
        val index = SongAvailabilityIndex(listOf(track)) { it.toSongIdentity() }

        val found = index.find(
            SongIdentity(
                catalogId = "catalog-1",
                title = "Original Song",
                artist = "Original Artist",
                durationMs = 120_000L
            )
        )

        assertEquals(track, found)
    }

    @Test
    fun metadataFallbackNormalizesPunctuationAndAcceptsPrimaryArtist() {
        val track = TrackEntity(
            id = 1L,
            title = "Don't Stop (Live)",
            artist = "Artist A feat. Artist B",
            durationMs = 200_000L,
            audioUri = "/music/a.flac",
            spotifyTrackId = "catalog-1"
        )
        val index = SongAvailabilityIndex(listOf(track)) { it.toSongIdentity() }

        val found = index.find(
            SongIdentity(
                catalogId = "catalog-2",
                title = "Dont Stop [Live]",
                artist = "Artist A",
                durationMs = 201_500L
            )
        )

        assertEquals(track, found)
    }

    @Test
    fun metadataFallbackRespectsDurationToleranceAndUnknownDuration() {
        val track = TrackEntity(
            id = 1L,
            title = "Song",
            artist = "Artist",
            durationMs = 200_000L,
            audioUri = "/music/a.flac"
        )
        val index = SongAvailabilityIndex(listOf(track)) { it.toSongIdentity() }

        assertTrue(index.contains(SongIdentity(title = "song", artist = "artist", durationMs = 203_000L)))
        assertTrue(index.contains(SongIdentity(title = "song", artist = "artist", durationMs = 0L)))
        assertFalse(index.contains(SongIdentity(title = "song", artist = "artist", durationMs = 203_001L)))
    }

    @Test
    fun versionMarkersRemainDistinguishable() {
        val track = TrackEntity(
            id = 1L,
            title = "Song",
            artist = "Artist",
            durationMs = 200_000L,
            audioUri = "/music/a.flac"
        )
        val index = SongAvailabilityIndex(listOf(track)) { it.toSongIdentity() }

        assertNull(index.find(SongIdentity(title = "Song (Live)", artist = "Artist", durationMs = 200_000L)))
        assertFalse(
            SongIdentityMatcher.matches(
                SongIdentity(title = "Song (Remastered)", artist = "Artist"),
                SongIdentity(title = "Song (Live)", artist = "Artist")
            )
        )
    }

    @Test
    fun findAllUnionsCatalogAndMetadataMatches() {
        val catalogMatch = TrackEntity(
            id = 1L,
            title = "Different Title",
            artist = "Different Artist",
            audioUri = "/music/a.flac",
            spotifyTrackId = "catalog-1"
        )
        val metadataMatch = TrackEntity(
            id = 2L,
            title = "Target Song",
            artist = "Target Artist",
            durationMs = 180_000L,
            audioUri = "/music/b.flac"
        )
        val unrelated = TrackEntity(
            id = 3L,
            title = "Other Song",
            artist = "Other Artist",
            audioUri = "/music/c.flac"
        )
        val index = SongAvailabilityIndex(listOf(catalogMatch, metadataMatch, unrelated)) {
            it.toSongIdentity()
        }

        val found = index.findAll(
            SongIdentity(
                catalogId = "catalog-1",
                title = "Target Song",
                artist = "Target Artist",
                durationMs = 180_000L
            )
        )

        assertEquals(listOf(catalogMatch, metadataMatch), found)
    }

    @Test
    fun downloadTaskIdentityCarriesDuration() {
        val task = DownloadTaskEntity(
            sourceUrl = "https://example.test/audio",
            title = "Song",
            artist = "Artist",
            durationMs = 321_000L,
            spotifyTrackId = "catalog-1",
            status = DownloadStatus.QUEUED
        )

        val identity = task.toSongIdentity()

        assertEquals("catalog-1", identity.catalogId)
        assertEquals("Song", identity.title)
        assertEquals("Artist", identity.artist)
        assertEquals(321_000L, identity.durationMs)
        assertEquals(SongTextNormalizer.artistKey("Song", "Artist"), identity.matchKey())
    }
}
