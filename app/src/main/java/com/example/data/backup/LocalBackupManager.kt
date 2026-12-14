package com.example.data.backup

import android.content.Context
import android.net.Uri
import com.example.data.MusicRepository
import com.example.data.discovery.AfterLifeWrappedEngine
import com.example.data.local.ListeningEventEntity
import com.example.data.local.PlaybackPreferences
import com.example.data.local.TrackEntity
import com.example.data.sync.FirestoreSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BackupTrackRecord(
    val title: String,
    val artist: String,
    val album: String = "",
    val genre: String = "",
    val releaseYear: String = "",
    val durationMs: Long = 0L,
    val coverUrl: String? = null,
    val itunesTrackId: String? = null,
    val favorite: Boolean = false,
    val playCount: Int = 0,
    val skipCount: Int = 0,
    val totalListenedMs: Long = 0L,
    val lastPlayedAt: Long? = null,
    val lyrics: String? = null
)

data class BackupPlaylistRecord(
    val name: String,
    val description: String = "",
    val trackKeys: List<String> = emptyList()
)

data class LocalBackupSummary(
    val themesCount: Int,
    val playlistsCount: Int,
    val tracksCount: Int,
    val eventsCount: Int,
    val missingDownloadTracks: List<BackupTrackRecord> = emptyList(),
    val importedPlaylists: List<BackupPlaylistRecord> = emptyList(),
    val exportedAtMs: Long = System.currentTimeMillis()
)

/**
 * Zero-permission Storage Access Framework (SAF) local JSON backup and restore manager.
 * Captures all app preferences, Theme Studio presets, Bluetooth device volumes,
 * onboarding taste artists, recent searches, last playback session, playlists,
 * track signals/lyrics/catalog IDs, and listening history events.
 */
class LocalBackupManager(
    private val context: Context,
    private val musicRepository: MusicRepository,
    private val playbackPreferences: PlaybackPreferences
) {
    fun suggestBackupFilename(nowMs: Long = System.currentTimeMillis()): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
        return "afterlife-backup-$dateStr.json"
    }

    suspend fun exportToUri(uri: Uri): Result<LocalBackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val now = System.currentTimeMillis()
            val settings = playbackPreferences.settingsFlow.first()
            val savedSession = playbackPreferences.getSavedPlaybackSessionOnce()
            val tracks = musicRepository.getAllTracksWithLyricsOnce()
            val playlists = musicRepository.getAllPlaylistsOnce()
            val events = musicRepository.getRecentListeningEventsOnce(1000)
            val wrappedRollups = musicRepository.getWrappedRollupsOnce()

            val playlistsJson = JSONArray()
            for (playlist in playlists) {
                val pTracks = musicRepository.getTracksForPlaylistOnce(playlist.id)
                val keysArr = JSONArray()
                pTracks.forEach { t ->
                    keysArr.put("${t.title.trim().lowercase()}|${t.artist.trim().lowercase()}")
                }
                playlistsJson.put(
                    JSONObject().apply {
                        put("name", playlist.name)
                        put("description", playlist.description)
                        put("trackKeys", keysArr)
                    }
                )
            }

            val tracksJson = JSONArray()
            for (t in tracks) {
                val remoteCover = t.coverArtPath?.takeIf {
                    it.startsWith("http://", ignoreCase = true) ||
                        it.startsWith("https://", ignoreCase = true)
                }
                tracksJson.put(
                    JSONObject().apply {
                        put("title", t.title)
                        put("artist", t.artist)
                        put("album", t.album)
                        put("genre", t.genre)
                        put("releaseYear", t.releaseYear)
                        put("durationMs", t.durationMs)
                        if (!remoteCover.isNullOrBlank()) put("coverUrl", remoteCover)
                        if (!t.spotifyTrackId.isNullOrBlank()) put("itunesTrackId", t.spotifyTrackId)
                        put("favorite", t.isFavorite)
                        put("playCount", t.playCount)
                        put("skipCount", t.skipCount)
                        put("totalListenedMs", t.totalListenedMs)
                        t.lastPlayedAt?.let { put("lastPlayedAt", it) }
                        if (!t.lyrics.isNullOrBlank()) put("lyrics", t.lyrics)
                    }
                )
            }

            val eventsJson = JSONArray()
            for (ev in events) {
                eventsJson.put(
                    JSONObject().apply {
                        put("t", ev.title)
                        put("a", ev.artist)
                        if (ev.album.isNotBlank()) put("al", ev.album)
                        if (ev.genre.isNotBlank()) put("g", ev.genre)
                        if (!ev.spotifyTrackId.isNullOrBlank()) put("sid", ev.spotifyTrackId)
                        if (!ev.sessionKey.isNullOrBlank()) put("sk", ev.sessionKey)
                        put("sa", ev.startedAt)
                        put("h", ev.hourOfDay)
                        put("d", ev.dayOfWeek)
                        put("lm", ev.listenedMs)
                        put("dm", ev.trackDurationMs)
                        if (ev.wasCompleted) put("c", 1)
                        if (ev.wasSkipped) put("s", 1)
                        if (ev.sourceContext.isNotBlank()) put("sc", ev.sourceContext)
                    }
                )
            }

            val prefsJson = JSONObject().apply {
                put("themeMode", settings.themeMode.value)
                if (!settings.activeCustomThemeId.isNullOrBlank()) {
                    put("activeCustomThemeId", settings.activeCustomThemeId)
                }
                if (settings.customThemes.isNotEmpty()) {
                    put("customThemesJson", PlaybackPreferences.encodeCustomThemes(settings.customThemes))
                }
                put("playbackSpeed", settings.playbackSpeed.toDouble())
                put("gaplessPlayback", settings.gaplessPlayback)
                put("crossfadeSeconds", settings.crossfadeSeconds)
                put("shuffleEnabled", settings.shuffleEnabled)
                put("repeatMode", settings.repeatMode.value)
                put("rememberBluetoothVolume", settings.rememberBluetoothVolume)
                put("pauseOnHeadsetDisconnect", settings.pauseOnHeadsetDisconnect)
                if (settings.deviceVolumes.isNotEmpty()) {
                    put("deviceVolumesJson", PlaybackPreferences.encodeDeviceVolumes(settings.deviceVolumes))
                }
                put("recentSearches", JSONArray(settings.recentSearches))
                put("selectedTasteArtists", JSONArray(settings.selectedOnboardingArtists))
                put("hasCompletedOnboarding", settings.hasCompletedArtistOnboarding)
                if (savedSession != null) {
                    put("lastPlaybackSessionJson", PlaybackPreferences.encodeSavedSession(savedSession))
                }
            }

            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("app", APP_SIGNATURE)
                put("exportedAtMs", now)
                put("preferences", prefsJson)
                put("playlists", playlistsJson)
                put("tracks", tracksJson)
                put("listeningEvents", eventsJson)
                if (wrappedRollups.isNotEmpty()) {
                    put("wrappedRollups", AfterLifeWrappedEngine.encodeRollupsForCloud(wrappedRollups, maxChars = 120_000))
                }
            }

            val outputStream = context.contentResolver.openOutputStream(uri, "wt")
                ?: context.contentResolver.openOutputStream(uri)
                ?: error("Could not open backup destination for writing.")

            outputStream.use { stream ->
                OutputStreamWriter(stream, Charsets.UTF_8).use { writer ->
                    writer.write(root.toString(2))
                    writer.flush()
                }
            }

            LocalBackupSummary(
                themesCount = settings.customThemes.size,
                playlistsCount = playlists.size,
                tracksCount = tracks.size,
                eventsCount = events.size,
                exportedAtMs = now
            )
        }
    }

    suspend fun importFromUri(uri: Uri): Result<LocalBackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: error("Could not read selected backup file.")

            val rawJson = inputStream.use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            }
            if (rawJson.isBlank()) error("Backup file is empty.")

            val root = JSONObject(rawJson)
            val appTag = root.optString("app")
            if (appTag.isNotBlank() && !appTag.equals(APP_SIGNATURE, ignoreCase = true)) {
                error("Selected file is not an afterlife backup.")
            }

            var restoredThemesCount = 0
            val prefsObj = root.optJSONObject("preferences")
            if (prefsObj != null) {
                val customThemesJson = prefsObj.optString("customThemesJson").takeIf { it.isNotBlank() }
                restoredThemesCount = PlaybackPreferences.decodeCustomThemes(customThemesJson.orEmpty()).size
                playbackPreferences.applyCloudPreferences(
                    themeMode = if (prefsObj.has("themeMode")) prefsObj.optInt("themeMode") else null,
                    playbackSpeed = if (prefsObj.has("playbackSpeed")) prefsObj.optDouble("playbackSpeed", 1.0).toFloat() else null,
                    gaplessPlayback = if (prefsObj.has("gaplessPlayback")) prefsObj.optBoolean("gaplessPlayback") else null,
                    crossfadeSeconds = if (prefsObj.has("crossfadeSeconds")) prefsObj.optInt("crossfadeSeconds") else null,
                    shuffleEnabled = if (prefsObj.has("shuffleEnabled")) prefsObj.optBoolean("shuffleEnabled") else null,
                    repeatMode = if (prefsObj.has("repeatMode")) prefsObj.optInt("repeatMode") else null,
                    cloudRecentSearches = prefsObj.optJSONArray("recentSearches").toStringList(),
                    selectedTasteArtists = prefsObj.optJSONArray("selectedTasteArtists").toStringList(),
                    hasCompletedOnboarding = if (prefsObj.has("hasCompletedOnboarding")) prefsObj.optBoolean("hasCompletedOnboarding") else null,
                    activeCustomThemeId = prefsObj.optString("activeCustomThemeId").takeIf { it.isNotBlank() },
                    customThemesJson = customThemesJson,
                    rememberBluetoothVolume = if (prefsObj.has("rememberBluetoothVolume")) prefsObj.optBoolean("rememberBluetoothVolume") else null,
                    pauseOnHeadsetDisconnect = if (prefsObj.has("pauseOnHeadsetDisconnect")) prefsObj.optBoolean("pauseOnHeadsetDisconnect") else null,
                    deviceVolumesJson = prefsObj.optString("deviceVolumesJson").takeIf { it.isNotBlank() },
                    lastPlaybackSessionJson = prefsObj.optString("lastPlaybackSessionJson").takeIf { it.isNotBlank() },
                    preferIncomingScalars = true
                )
            }

            // Merge listening events
            val eventsArray = root.optJSONArray("listeningEvents")
            val parsedEvents: List<ListeningEventEntity> = if (eventsArray != null) {
                FirestoreSyncWorker.decodeListeningEventsJson(eventsArray.toString())
            } else {
                emptyList()
            }
            if (parsedEvents.isNotEmpty()) {
                musicRepository.importListeningEvents(parsedEvents)
            }
            val rollupsArray = root.optJSONArray("wrappedRollups")
            if (rollupsArray != null) {
                val parsedRollups = AfterLifeWrappedEngine.decodeRollupsFromCloud(rollupsArray)
                if (parsedRollups.isNotEmpty()) {
                    musicRepository.mergeWrappedRollups(parsedRollups)
                }
            }

            // Merge track favorites, stats & lyrics; collect tracks missing on device
            val localTracks = musicRepository.getAllTracksWithLyricsOnce()
            val localByKey = mutableMapOf<String, TrackEntity>()
            val localByCatalog = mutableMapOf<String, TrackEntity>()
            localTracks.forEach { t ->
                localByKey[trackKey(t.title, t.artist)] = t
                t.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { localByCatalog[it] = t }
            }

            val tracksArray = root.optJSONArray("tracks")
            val missingTracks = mutableListOf<BackupTrackRecord>()
            var totalBackupTracks = 0
            if (tracksArray != null) {
                for (i in 0 until tracksArray.length()) {
                    val obj = tracksArray.optJSONObject(i) ?: continue
                    val title = obj.optString("title").trim()
                    if (title.isBlank()) continue
                    val artist = obj.optString("artist", "Unknown Artist").trim().ifBlank { "Unknown Artist" }
                    totalBackupTracks++
                    val record = BackupTrackRecord(
                        title = title,
                        artist = artist,
                        album = obj.optString("album", ""),
                        genre = obj.optString("genre", ""),
                        releaseYear = obj.optString("releaseYear", ""),
                        durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                        coverUrl = obj.optString("coverUrl").takeIf { it.startsWith("http") },
                        itunesTrackId = obj.optString("itunesTrackId").takeIf { it.isNotBlank() },
                        favorite = obj.optBoolean("favorite", false),
                        playCount = obj.optInt("playCount", 0).coerceAtLeast(0),
                        skipCount = obj.optInt("skipCount", 0).coerceAtLeast(0),
                        totalListenedMs = obj.optLong("totalListenedMs", 0L).coerceAtLeast(0L),
                        lastPlayedAt = if (obj.has("lastPlayedAt")) obj.optLong("lastPlayedAt").takeIf { it > 0L } else null,
                        lyrics = obj.optString("lyrics").takeIf { it.isNotBlank() }
                    )

                    val localMatch = record.itunesTrackId?.let { localByCatalog[it] }
                        ?: localByKey[trackKey(record.title, record.artist)]
                    if (localMatch != null) {
                        if (record.favorite && !localMatch.isFavorite) {
                            musicRepository.setFavorite(localMatch.id, true)
                        }
                        if (record.playCount > localMatch.playCount ||
                            record.skipCount > localMatch.skipCount ||
                            record.totalListenedMs > localMatch.totalListenedMs
                        ) {
                            musicRepository.mergeCloudListeningStats(
                                trackId = localMatch.id,
                                playCount = record.playCount,
                                skipCount = record.skipCount,
                                totalListenedMs = record.totalListenedMs,
                                lastPlayedAt = record.lastPlayedAt
                            )
                        }
                        if (!record.lyrics.isNullOrBlank() && localMatch.lyrics.isNullOrBlank()) {
                            musicRepository.updateTrackLyricsIfBlank(localMatch.id, record.lyrics)
                        }
                    } else {
                        missingTracks.add(record)
                    }
                }
            }

            // Merge playlists & link existing local tracks
            val playlistsArray = root.optJSONArray("playlists")
            val importedPlaylists = mutableListOf<BackupPlaylistRecord>()
            if (playlistsArray != null) {
                val existingLocalPlaylists = musicRepository.getAllPlaylistsOnce()
                val localPlaylistByNormName = existingLocalPlaylists
                    .associateBy { it.name.trim().lowercase() }
                    .toMutableMap()

                for (i in 0 until playlistsArray.length()) {
                    val obj = playlistsArray.optJSONObject(i) ?: continue
                    val name = obj.optString("name").trim()
                    if (name.isBlank()) continue
                    val description = obj.optString("description", "").trim()
                    val trackKeys = obj.optJSONArray("trackKeys").toStringList()
                    importedPlaylists.add(
                        BackupPlaylistRecord(
                            name = name,
                            description = description,
                            trackKeys = trackKeys
                        )
                    )

                    val normName = name.lowercase()
                    val existing = localPlaylistByNormName[normName]
                    val targetPlaylistId = if (existing != null) {
                        existing.id
                    } else {
                        val createdId = musicRepository.createPlaylist(name = name, description = description)
                        createdId
                    }

                    if (trackKeys.isNotEmpty()) {
                        val existingTrackIds = musicRepository
                            .getTracksForPlaylistOnce(targetPlaylistId)
                            .map { it.id }
                            .toMutableSet()
                        for (rawKey in trackKeys) {
                            val parts = rawKey.split("|", limit = 2)
                            if (parts.size < 2) continue
                            val matched = localByKey[trackKey(parts[0], parts[1])] ?: continue
                            if (existingTrackIds.add(matched.id)) {
                                musicRepository.addTrackToPlaylist(targetPlaylistId, matched.id)
                            }
                        }
                    }
                }
            }

            LocalBackupSummary(
                themesCount = restoredThemesCount,
                playlistsCount = importedPlaylists.size,
                tracksCount = totalBackupTracks,
                eventsCount = parsedEvents.size,
                missingDownloadTracks = missingTracks,
                importedPlaylists = importedPlaylists,
                exportedAtMs = root.optLong("exportedAtMs", System.currentTimeMillis())
            )
        }
    }

    private fun trackKey(title: String, artist: String): String =
        "${title.trim().lowercase()}|${artist.trim().lowercase()}"

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList(length()) {
            for (i in 0 until length()) {
                val v = optString(i).trim()
                if (v.isNotEmpty()) add(v)
            }
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val APP_SIGNATURE = "afterlife"
    }
}
