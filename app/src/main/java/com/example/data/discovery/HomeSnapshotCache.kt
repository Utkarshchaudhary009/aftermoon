package com.example.data.discovery

import android.content.Context
import com.example.data.api.OnlineAlbum
import com.example.data.api.OnlinePlaylist
import com.example.data.api.OnlineTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Stale-while-revalidate disk snapshot cache for Home discovery shelves and Online Mixes.
 * Enables 0ms instant first paint on cold app launch before fresh network batches stream in.
 */
class HomeSnapshotCache(context: Context) {
    private val cacheFile = File(context.cacheDir, SNAPSHOT_FILE_NAME)

    data class CachedHomeSnapshot(
        val shelves: List<HomeDiscoveryShelf>,
        val onlineMixes: List<OnlineMixItem>,
        val savedAtMs: Long
    )

    suspend fun load(): CachedHomeSnapshot? = withContext(Dispatchers.IO) {
        runCatching {
            if (!cacheFile.exists()) return@withContext null
            val raw = cacheFile.readText()
            if (raw.isBlank()) return@withContext null
            val root = JSONObject(raw)
            val savedAtMs = root.optLong("savedAtMs", 0L)
            if (savedAtMs <= 0L || System.currentTimeMillis() - savedAtMs > MAX_CACHE_AGE_MS) {
                return@withContext null
            }

            val shelves = mutableListOf<HomeDiscoveryShelf>()
            val shelvesJson = root.optJSONArray("shelves") ?: JSONArray()
            for (i in 0 until shelvesJson.length()) {
                parseShelf(shelvesJson.optJSONObject(i) ?: continue)?.let { shelves += it }
            }

            val mixes = mutableListOf<OnlineMixItem>()
            val mixesJson = root.optJSONArray("onlineMixes") ?: JSONArray()
            for (i in 0 until mixesJson.length()) {
                parseOnlineMix(mixesJson.optJSONObject(i) ?: continue)?.let { mixes += it }
            }

            if (shelves.isEmpty() && mixes.isEmpty()) null
            else CachedHomeSnapshot(shelves = shelves, onlineMixes = mixes, savedAtMs = savedAtMs)
        }.getOrNull()
    }

    suspend fun save(
        shelves: List<HomeDiscoveryShelf>,
        onlineMixes: List<OnlineMixItem>
    ) = withContext(Dispatchers.IO) {
        if (shelves.isEmpty() && onlineMixes.isEmpty()) return@withContext
        runCatching {
            val root = JSONObject().apply {
                put("savedAtMs", System.currentTimeMillis())
                put("shelves", JSONArray().apply {
                    shelves.take(6).forEach { put(serializeShelf(it)) }
                })
                put("onlineMixes", JSONArray().apply {
                    onlineMixes.take(10).forEach { put(serializeOnlineMix(it)) }
                })
            }
            val tmp = File(cacheFile.parentFile, "$SNAPSHOT_FILE_NAME.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(cacheFile)) {
                cacheFile.writeText(root.toString())
                tmp.delete()
            }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        runCatching {
            if (cacheFile.exists()) cacheFile.delete()
        }
    }

    private fun serializeTrack(t: OnlineTrack): JSONObject = JSONObject().apply {
        put("id", t.id)
        put("title", t.title)
        put("artists", t.artists)
        put("albumName", t.albumName)
        put("releaseYear", t.releaseYear)
        put("durationMs", t.durationMs)
        put("explicit", t.explicit)
        put("coverUrl", t.coverUrl ?: JSONObject.NULL)
        put("trackUrl", t.trackUrl)
        put("source", t.source)
    }

    private fun parseTrack(obj: JSONObject): OnlineTrack? {
        val id = obj.optString("id")
        val title = obj.optString("title")
        if (id.isBlank() || title.isBlank()) return null
        return OnlineTrack(
            id = id,
            title = title,
            artists = obj.optString("artists"),
            albumName = obj.optString("albumName"),
            releaseYear = obj.optString("releaseYear"),
            durationMs = obj.optLong("durationMs", 0L),
            explicit = obj.optBoolean("explicit", false),
            coverUrl = obj.optString("coverUrl").takeIf { it.isNotBlank() && it != "null" },
            trackUrl = obj.optString("trackUrl"),
            source = obj.optString("source", "apple").ifBlank { "apple" }
        )
    }

    private fun serializeAlbum(a: OnlineAlbum): JSONObject = JSONObject().apply {
        put("id", a.id)
        put("title", a.title)
        put("artist", a.artist)
        put("type", a.type)
        put("year", a.year ?: JSONObject.NULL)
        put("trackCount", a.trackCount)
        put("artworkUrl", a.artworkUrl ?: JSONObject.NULL)
        put("albumUrl", a.albumUrl)
    }

    private fun parseAlbum(obj: JSONObject): OnlineAlbum? {
        val id = obj.optString("id")
        val title = obj.optString("title")
        if (id.isBlank() || title.isBlank()) return null
        val yearVal = if (obj.isNull("year")) null else obj.optInt("year").takeIf { it > 0 }
        return OnlineAlbum(
            id = id,
            title = title,
            artist = obj.optString("artist"),
            type = obj.optString("type", "album"),
            year = yearVal,
            trackCount = obj.optInt("trackCount", 0),
            artworkUrl = obj.optString("artworkUrl").takeIf { it.isNotBlank() && it != "null" },
            albumUrl = obj.optString("albumUrl")
        )
    }

    private fun serializePlaylist(p: OnlinePlaylist): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("title", p.title)
        put("curator", p.curator)
        put("trackCount", p.trackCount)
        put("artworkUrl", p.artworkUrl ?: JSONObject.NULL)
        put("playlistUrl", p.playlistUrl)
    }

    private fun parsePlaylist(obj: JSONObject): OnlinePlaylist? {
        val id = obj.optString("id")
        val title = obj.optString("title")
        if (id.isBlank() || title.isBlank()) return null
        return OnlinePlaylist(
            id = id,
            title = title,
            curator = obj.optString("curator"),
            trackCount = obj.optInt("trackCount", 0),
            artworkUrl = obj.optString("artworkUrl").takeIf { it.isNotBlank() && it != "null" },
            playlistUrl = obj.optString("playlistUrl")
        )
    }

    private fun serializeArtist(a: RecommendedArtistItem): JSONObject = JSONObject().apply {
        put("artistId", a.artistId)
        put("name", a.name)
        put("imageUrl", a.imageUrl ?: JSONObject.NULL)
        put("reason", a.reason)
    }

    private fun parseArtist(obj: JSONObject): RecommendedArtistItem? {
        val name = obj.optString("name")
        if (name.isBlank()) return null
        return RecommendedArtistItem(
            artistId = obj.optString("artistId", name),
            name = name,
            imageUrl = obj.optString("imageUrl").takeIf { it.isNotBlank() && it != "null" },
            reason = obj.optString("reason")
        )
    }

    private fun serializeOnlineMix(m: OnlineMixItem): JSONObject = JSONObject().apply {
        put("id", m.id)
        put("title", m.title)
        put("subtitle", m.subtitle)
        put("coverUrls", JSONArray(m.coverUrls))
        put("tracks", JSONArray().apply {
            m.tracks.take(20).forEach { put(serializeTrack(it)) }
        })
    }

    private fun parseOnlineMix(obj: JSONObject): OnlineMixItem? {
        val id = obj.optString("id")
        val rawTitle = obj.optString("title")
        if (id.isBlank() || rawTitle.isBlank()) return null
        val covers = mutableListOf<String>()
        val coversJson = obj.optJSONArray("coverUrls") ?: JSONArray()
        for (i in 0 until coversJson.length()) {
            val u = coversJson.optString(i)
            if (u.isNotBlank()) covers += u
        }
        val tracks = mutableListOf<OnlineTrack>()
        val tracksJson = obj.optJSONArray("tracks") ?: JSONArray()
        for (i in 0 until tracksJson.length()) {
            parseTrack(tracksJson.optJSONObject(i) ?: continue)?.let { tracks += it }
        }
        if (tracks.isEmpty()) return null

        val rawSubtitle = obj.optString("subtitle")
        val (title, subtitle) = if (id.startsWith("online_taste_mix_") && LEGACY_MIX_TITLE_REGEX.matches(rawTitle.trim())) {
            val parts = rawSubtitle
                .replace("& more", "", ignoreCase = true)
                .replace("& kindred artists", "", ignoreCase = true)
                .split(",")
                .map { it.trim() }
                .filter { it.isNotBlank() }
            val anchor = parts.firstOrNull()
                ?: tracks.firstOrNull()?.artists?.split(",", "&", "feat.", "ft.", ignoreCase = true)?.firstOrNull()?.trim().orEmpty()
            val buddy = parts.getOrNull(1).orEmpty()
            val normalizedTitle = if (anchor.isNotBlank()) "$anchor Radio" else "Discovery Radio"
            val normalizedSubtitle = when {
                buddy.isNotBlank() -> "With $buddy & kindred artists"
                anchor.isNotBlank() -> "Similar sounds & kindred artists"
                else -> "Curated around your listening taste"
            }
            normalizedTitle to normalizedSubtitle
        } else {
            rawTitle to rawSubtitle
        }

        return OnlineMixItem(
            id = id,
            title = title,
            subtitle = subtitle,
            coverUrls = covers,
            tracks = tracks
        )
    }

    private fun serializeShelf(shelf: HomeDiscoveryShelf): JSONObject = when (shelf) {
        is HomeDiscoveryShelf.HeroSpotlight -> JSONObject().apply {
            put("kind", "hero")
            put("id", shelf.id)
            put("eyebrow", shelf.eyebrow)
            put("title", shelf.title)
            put("subtitle", shelf.subtitle)
            put("artworkUrl", shelf.artworkUrl ?: JSONObject.NULL)
            put("track", shelf.track?.let(::serializeTrack) ?: JSONObject.NULL)
            put("album", shelf.album?.let(::serializeAlbum) ?: JSONObject.NULL)
        }
        is HomeDiscoveryShelf.QuickPicks -> JSONObject().apply {
            put("kind", "quick_picks")
            put("id", shelf.id)
            put("title", shelf.title)
            put("subtitle", shelf.subtitle ?: JSONObject.NULL)
            put("tracks", JSONArray().apply { shelf.tracks.take(15).forEach { put(serializeTrack(it)) } })
        }
        is HomeDiscoveryShelf.AlbumRail -> JSONObject().apply {
            put("kind", "album_rail")
            put("id", shelf.id)
            put("title", shelf.title)
            put("subtitle", shelf.subtitle ?: JSONObject.NULL)
            put("albums", JSONArray().apply { shelf.albums.take(12).forEach { put(serializeAlbum(it)) } })
        }
        is HomeDiscoveryShelf.CuratedPlaylists -> JSONObject().apply {
            put("kind", "curated_playlists")
            put("id", shelf.id)
            put("title", shelf.title)
            put("subtitle", shelf.subtitle ?: JSONObject.NULL)
            put("playlists", JSONArray().apply { shelf.playlists.take(12).forEach { put(serializePlaylist(it)) } })
        }
        is HomeDiscoveryShelf.ArtistRail -> JSONObject().apply {
            put("kind", "artist_rail")
            put("id", shelf.id)
            put("title", shelf.title)
            put("subtitle", shelf.subtitle ?: JSONObject.NULL)
            put("artists", JSONArray().apply { shelf.artists.take(12).forEach { put(serializeArtist(it)) } })
        }
        is HomeDiscoveryShelf.TrackDeck -> JSONObject().apply {
            put("kind", "track_deck")
            put("id", shelf.id)
            put("title", shelf.title)
            put("subtitle", shelf.subtitle ?: JSONObject.NULL)
            put("tracks", JSONArray().apply { shelf.tracks.take(6).forEach { put(serializeTrack(it)) } })
        }
    }

    private fun parseShelf(obj: JSONObject): HomeDiscoveryShelf? {
        val kind = obj.optString("kind")
        val id = obj.optString("id")
        val title = obj.optString("title")
        if (id.isBlank() || title.isBlank()) return null
        val subtitle = obj.optString("subtitle").takeIf { it.isNotBlank() && it != "null" }

        return when (kind) {
            "hero" -> HomeDiscoveryShelf.HeroSpotlight(
                id = id,
                eyebrow = obj.optString("eyebrow"),
                title = title,
                subtitle = subtitle.orEmpty(),
                artworkUrl = obj.optString("artworkUrl").takeIf { it.isNotBlank() && it != "null" },
                track = obj.optJSONObject("track")?.let(::parseTrack),
                album = obj.optJSONObject("album")?.let(::parseAlbum)
            )
            "quick_picks" -> {
                val arr = obj.optJSONArray("tracks") ?: JSONArray()
                val tracks = (0 until arr.length()).mapNotNull { parseTrack(arr.optJSONObject(it) ?: return@mapNotNull null) }
                if (tracks.size < 3) null else HomeDiscoveryShelf.QuickPicks(id, title, subtitle, tracks, canExtend = true)
            }
            "album_rail" -> {
                val arr = obj.optJSONArray("albums") ?: JSONArray()
                val albums = (0 until arr.length()).mapNotNull { parseAlbum(arr.optJSONObject(it) ?: return@mapNotNull null) }
                if (albums.isEmpty()) null else HomeDiscoveryShelf.AlbumRail(id, title, subtitle, albums, canExtend = true)
            }
            "curated_playlists" -> {
                val arr = obj.optJSONArray("playlists") ?: JSONArray()
                val playlists = (0 until arr.length()).mapNotNull { parsePlaylist(arr.optJSONObject(it) ?: return@mapNotNull null) }
                if (playlists.isEmpty()) null else HomeDiscoveryShelf.CuratedPlaylists(id, title, subtitle, playlists, canExtend = true)
            }
            "artist_rail" -> {
                val arr = obj.optJSONArray("artists") ?: JSONArray()
                val artists = (0 until arr.length()).mapNotNull { parseArtist(arr.optJSONObject(it) ?: return@mapNotNull null) }
                if (artists.isEmpty()) null else HomeDiscoveryShelf.ArtistRail(id, title, subtitle, artists, canExtend = true)
            }
            "track_deck" -> {
                val arr = obj.optJSONArray("tracks") ?: JSONArray()
                val tracks = (0 until arr.length()).mapNotNull { parseTrack(arr.optJSONObject(it) ?: return@mapNotNull null) }
                if (tracks.isEmpty()) null else HomeDiscoveryShelf.TrackDeck(id, title, subtitle, tracks)
            }
            else -> null
        }
    }

    companion object {
        private const val SNAPSHOT_FILE_NAME = "home_discovery_snapshot_v2.json"
        private const val MAX_CACHE_AGE_MS = 7L * 24L * 60L * 60L * 1000L
        private val LEGACY_MIX_TITLE_REGEX = Regex("^Mix\\s+\\d+$", RegexOption.IGNORE_CASE)
    }
}
