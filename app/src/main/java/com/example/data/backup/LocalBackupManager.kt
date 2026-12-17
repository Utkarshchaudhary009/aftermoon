package com.example.data.backup

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import com.example.data.MusicRepository
import com.example.data.SongAvailabilityIndex
import com.example.data.discovery.AfterLifeWrappedEngine
import com.example.data.encodePlaylistKey
import com.example.data.findByPlaylistKey
import com.example.data.local.ListeningEventEntity
import com.example.data.local.PlaybackPreferences
import com.example.data.local.TrackEntity
import com.example.data.local.WrappedMonthlyRollupEntity
import com.example.data.toSongIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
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
 *
 * Uses streaming [JsonWriter] / [JsonReader] with paged SQLite reads and batched imports so
 * multi-year (10+ year / 100k+ play) listening histories export and restore cleanly without OOM.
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
            val wrappedRollups = musicRepository.getWrappedRollupsOnce()

            val outputStream = context.contentResolver.openOutputStream(uri, "wt")
                ?: context.contentResolver.openOutputStream(uri)
                ?: error("Could not open backup destination for writing.")

            var exportedEventsCount = 0

            outputStream.use { stream ->
                JsonWriter(BufferedWriter(OutputStreamWriter(stream, Charsets.UTF_8), STREAM_BUFFER_BYTES)).use { writer ->
                    writer.beginObject()
                    writer.name("schemaVersion").value(SCHEMA_VERSION)
                    writer.name("app").value(APP_SIGNATURE)
                    writer.name("exportedAtMs").value(now)

                    // Preferences
                    writer.name("preferences")
                    writer.beginObject()
                    writer.name("themeMode").value(settings.themeMode.value)
                    if (!settings.activeCustomThemeId.isNullOrBlank()) {
                        writer.name("activeCustomThemeId").value(settings.activeCustomThemeId)
                    }
                    if (settings.customThemes.isNotEmpty()) {
                        writer.name("customThemesJson").value(PlaybackPreferences.encodeCustomThemes(settings.customThemes))
                    }
                    writer.name("playbackSpeed").value(settings.playbackSpeed.toDouble())
                    writer.name("gaplessPlayback").value(settings.gaplessPlayback)
                    writer.name("crossfadeSeconds").value(settings.crossfadeSeconds)
                    writer.name("shuffleEnabled").value(settings.shuffleEnabled)
                    writer.name("repeatMode").value(settings.repeatMode.value)
                    writer.name("rememberBluetoothVolume").value(settings.rememberBluetoothVolume)
                    writer.name("pauseOnHeadsetDisconnect").value(settings.pauseOnHeadsetDisconnect)
                    if (settings.deviceVolumes.isNotEmpty()) {
                        writer.name("deviceVolumesJson").value(PlaybackPreferences.encodeDeviceVolumes(settings.deviceVolumes))
                    }
                    writer.name("recentSearches")
                    writer.beginArray()
                    settings.recentSearches.forEach { writer.value(it) }
                    writer.endArray()
                    writer.name("selectedTasteArtists")
                    writer.beginArray()
                    settings.selectedOnboardingArtists.forEach { writer.value(it) }
                    writer.endArray()
                    writer.name("hasCompletedOnboarding").value(settings.hasCompletedArtistOnboarding)
                    if (savedSession != null) {
                        writer.name("lastPlaybackSessionJson").value(PlaybackPreferences.encodeSavedSession(savedSession))
                    }
                    writer.endObject()

                    // Playlists
                    writer.name("playlists")
                    writer.beginArray()
                    for (playlist in playlists) {
                        val pTracks = musicRepository.getTracksForPlaylistOnce(playlist.id)
                        writer.beginObject()
                        writer.name("name").value(playlist.name)
                        writer.name("description").value(playlist.description)
                        writer.name("trackKeys")
                        writer.beginArray()
                        pTracks.forEach { t ->
                            writer.value("${t.title.trim().lowercase()}|${t.artist.trim().lowercase()}")
                        }
                        writer.endArray()
                        writer.name("trackKeysV2")
                        writer.beginArray()
                        pTracks.forEach { t ->
                            writer.value(encodePlaylistKey(t.title, t.artist))
                        }
                        writer.endArray()
                        writer.endObject()
                    }
                    writer.endArray()

                    // Tracks
                    writer.name("tracks")
                    writer.beginArray()
                    for (t in tracks) {
                        val remoteCover = t.remoteCoverUrl?.takeIf {
                            it.startsWith("http://", ignoreCase = true) ||
                                it.startsWith("https://", ignoreCase = true)
                        } ?: t.coverArtPath?.takeIf {
                            it.startsWith("http://", ignoreCase = true) ||
                                it.startsWith("https://", ignoreCase = true)
                        }
                        writer.beginObject()
                        writer.name("title").value(t.title)
                        writer.name("artist").value(t.artist)
                        writer.name("album").value(t.album)
                        writer.name("genre").value(t.genre)
                        writer.name("releaseYear").value(t.releaseYear)
                        writer.name("durationMs").value(t.durationMs)
                        if (!remoteCover.isNullOrBlank()) writer.name("coverUrl").value(remoteCover)
                        if (!t.spotifyTrackId.isNullOrBlank()) writer.name("itunesTrackId").value(t.spotifyTrackId)
                        writer.name("favorite").value(t.isFavorite)
                        writer.name("playCount").value(t.playCount)
                        writer.name("skipCount").value(t.skipCount)
                        writer.name("totalListenedMs").value(t.totalListenedMs)
                        t.lastPlayedAt?.let { writer.name("lastPlayedAt").value(it) }
                        if (!t.lyrics.isNullOrBlank()) writer.name("lyrics").value(t.lyrics)
                        writer.endObject()
                    }
                    writer.endArray()

                    // Stream ALL raw listening events across all years in paged SQLite chunks (zero cap, constant RAM)
                    writer.name("listeningEvents")
                    writer.beginArray()
                    var offset = 0
                    while (true) {
                        val page = musicRepository.getListeningEventsPage(limit = EXPORT_EVENT_PAGE_SIZE, offset = offset)
                        if (page.isEmpty()) break
                        for (ev in page) {
                            writer.beginObject()
                            writer.name("t").value(ev.title)
                            writer.name("a").value(ev.artist)
                            if (ev.album.isNotBlank()) writer.name("al").value(ev.album)
                            if (ev.genre.isNotBlank()) writer.name("g").value(ev.genre)
                            if (!ev.spotifyTrackId.isNullOrBlank()) writer.name("sid").value(ev.spotifyTrackId)
                            if (!ev.sessionKey.isNullOrBlank()) writer.name("sk").value(ev.sessionKey)
                            writer.name("sa").value(ev.startedAt)
                            writer.name("h").value(ev.hourOfDay)
                            writer.name("d").value(ev.dayOfWeek)
                            writer.name("lm").value(ev.listenedMs)
                            writer.name("dm").value(ev.trackDurationMs)
                            if (ev.wasCompleted) writer.name("c").value(1)
                            if (ev.wasSkipped) writer.name("s").value(1)
                            if (ev.sourceContext.isNotBlank()) writer.name("sc").value(ev.sourceContext)
                            writer.endObject()
                        }
                        exportedEventsCount += page.size
                        if (page.size < EXPORT_EVENT_PAGE_SIZE) break
                        offset += EXPORT_EVENT_PAGE_SIZE
                    }
                    writer.endArray()

                    // Stream ALL permanent monthly rollups across all years (no 24-month or 120 KB cap)
                    if (wrappedRollups.isNotEmpty()) {
                        writer.name("wrappedRollupsFull")
                        writer.beginArray()
                        for (r in wrappedRollups.sortedByDescending { it.yearMonth }) {
                            writer.beginObject()
                            writer.name("ym").value(r.yearMonth)
                            writer.name("y").value(r.year)
                            writer.name("m").value(r.month)
                            writer.name("lm").value(r.totalListenMs)
                            writer.name("ts").value(r.totalSessions)
                            writer.name("cs").value(r.completedSessions)
                            writer.name("ss").value(r.skippedSessions)
                            writer.name("hrJson").value(r.hourlyMsJson)
                            writer.name("wdJson").value(r.weekdayMsJson)
                            writer.name("dmJson").value(r.dailyMinutesJson)
                            writer.name("sgJson").value(r.songStatsJson)
                            writer.name("arJson").value(r.artistStatsJson)
                            writer.name("gnJson").value(r.genreStatsJson)
                            writer.name("u").value(r.updatedAtMs)
                            writer.endObject()
                        }
                        writer.endArray()
                    }

                    writer.endObject()
                    writer.flush()
                }
            }

            LocalBackupSummary(
                themesCount = settings.customThemes.size,
                playlistsCount = playlists.size,
                tracksCount = tracks.size,
                eventsCount = exportedEventsCount,
                exportedAtMs = now
            )
        }
    }

    suspend fun importFromUri(uri: Uri): Result<LocalBackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: error("Could not read selected backup file.")

            var appTag = ""
            var exportedAtMs = System.currentTimeMillis()
            var prefsData: ParsedPrefs? = null
            val parsedTracks = mutableListOf<BackupTrackRecord>()
            val parsedPlaylists = mutableListOf<BackupPlaylistRecord>()
            val parsedFullRollups = mutableListOf<WrappedMonthlyRollupEntity>()
            var legacyCompactRollups: List<WrappedMonthlyRollupEntity> = emptyList()
            var totalEventsRead = 0
            var newlyInsertedEvents = 0

            val eventBatch = ArrayList<ListeningEventEntity>(IMPORT_EVENT_BATCH_SIZE)

            inputStream.use { stream ->
                JsonReader(BufferedReader(InputStreamReader(stream, Charsets.UTF_8), STREAM_BUFFER_BYTES)).use { reader ->
                    if (reader.peek() == JsonToken.END_DOCUMENT) {
                        error("Backup file is empty.")
                    }
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "app" -> appTag = reader.nextNullableString().orEmpty()
                            "exportedAtMs" -> exportedAtMs = reader.nextSafeLong(System.currentTimeMillis())
                            "preferences" -> {
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    prefsData = readPreferencesObject(reader)
                                } else {
                                    reader.skipValue()
                                }
                            }
                            "tracks" -> {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        readTrackObject(reader)?.let { parsedTracks.add(it) }
                                    }
                                    reader.endArray()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            "playlists" -> {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        readPlaylistObject(reader)?.let { parsedPlaylists.add(it) }
                                    }
                                    reader.endArray()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            "listeningEvents" -> {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        val ev = readListeningEventObject(reader)
                                        if (ev != null) {
                                            totalEventsRead++
                                            eventBatch.add(ev)
                                            if (eventBatch.size >= IMPORT_EVENT_BATCH_SIZE) {
                                                newlyInsertedEvents += musicRepository.importListeningEvents(
                                                    events = eventBatch.toList(),
                                                    updateRollups = false
                                                )
                                                eventBatch.clear()
                                            }
                                        }
                                    }
                                    reader.endArray()
                                    if (eventBatch.isNotEmpty()) {
                                        newlyInsertedEvents += musicRepository.importListeningEvents(
                                            events = eventBatch.toList(),
                                            updateRollups = false
                                        )
                                        eventBatch.clear()
                                    }
                                } else {
                                    reader.skipValue()
                                }
                            }
                            "wrappedRollupsFull" -> {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        readFullRollupObject(reader)?.let { parsedFullRollups.add(it) }
                                    }
                                    reader.endArray()
                                } else {
                                    reader.skipValue()
                                }
                            }
                            "wrappedRollups" -> {
                                // Backwards compatibility for schemaVersion 1 compact rollups
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    val arr = readJsonArray(reader)
                                    legacyCompactRollups = AfterLifeWrappedEngine.decodeRollupsFromCloud(arr)
                                } else {
                                    reader.skipValue()
                                }
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                }
            }

            if (appTag.isNotBlank() && !appTag.equals(APP_SIGNATURE, ignoreCase = true)) {
                error("Selected file is not an afterlife backup.")
            }

            // Apply preferences
            var restoredThemesCount = 0
            prefsData?.let { prefs ->
                restoredThemesCount = PlaybackPreferences.decodeCustomThemes(prefs.customThemesJson.orEmpty()).size
                playbackPreferences.applyCloudPreferences(
                    themeMode = prefs.themeMode,
                    playbackSpeed = prefs.playbackSpeed,
                    gaplessPlayback = prefs.gaplessPlayback,
                    crossfadeSeconds = prefs.crossfadeSeconds,
                    shuffleEnabled = prefs.shuffleEnabled,
                    repeatMode = prefs.repeatMode,
                    cloudRecentSearches = prefs.recentSearches,
                    selectedTasteArtists = prefs.selectedTasteArtists,
                    hasCompletedOnboarding = prefs.hasCompletedOnboarding,
                    activeCustomThemeId = prefs.activeCustomThemeId,
                    customThemesJson = prefs.customThemesJson,
                    rememberBluetoothVolume = prefs.rememberBluetoothVolume,
                    pauseOnHeadsetDisconnect = prefs.pauseOnHeadsetDisconnect,
                    deviceVolumesJson = prefs.deviceVolumesJson,
                    lastPlaybackSessionJson = prefs.lastPlaybackSessionJson,
                    preferIncomingScalars = true
                )
            }

            // Merge monthly rollups (prefer full v2 rollups + backwards-compatible v1 rollups,
            // plus single-pass reconciliation over all raw events so partial/v1 backups never lose data)
            if (parsedFullRollups.isNotEmpty()) {
                musicRepository.mergeWrappedRollups(parsedFullRollups)
            }
            if (legacyCompactRollups.isNotEmpty()) {
                musicRepository.mergeWrappedRollups(legacyCompactRollups)
            }
            if (newlyInsertedEvents > 0) {
                musicRepository.reconcileRollupsFromAllEvents()
            }

            // Merge track favorites, stats & lyrics; collect tracks missing on device
            val localTracks = musicRepository.getAllTracksWithLyricsOnce()
            val localIndex = SongAvailabilityIndex(localTracks) { it.toSongIdentity() }

            val missingTracks = mutableListOf<BackupTrackRecord>()
            for (record in parsedTracks) {
                val localMatch = localIndex.find(record.toSongIdentity())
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

            // Merge playlists & link existing local tracks
            if (parsedPlaylists.isNotEmpty()) {
                val existingLocalPlaylists = musicRepository.getAllPlaylistsOnce()
                val localPlaylistByNormName = existingLocalPlaylists
                    .associateBy { it.name.trim().lowercase() }
                    .toMutableMap()

                for (playlist in parsedPlaylists) {
                    val normName = playlist.name.lowercase()
                    val existing = localPlaylistByNormName[normName]
                    val targetPlaylistId = existing?.id ?: musicRepository.createPlaylist(
                        name = playlist.name,
                        description = playlist.description
                    )

                    if (playlist.trackKeys.isNotEmpty()) {
                        val existingTrackIds = musicRepository
                            .getTracksForPlaylistOnce(targetPlaylistId)
                            .map { it.id }
                            .toMutableSet()
                        for (rawKey in playlist.trackKeys) {
                            val matched = localIndex.findByPlaylistKey(rawKey) ?: continue
                            if (existingTrackIds.add(matched.id)) {
                                musicRepository.addTrackToPlaylist(targetPlaylistId, matched.id)
                            }
                        }
                    }
                }
            }

            LocalBackupSummary(
                themesCount = restoredThemesCount,
                playlistsCount = parsedPlaylists.size,
                tracksCount = parsedTracks.size,
                eventsCount = totalEventsRead,
                missingDownloadTracks = missingTracks,
                importedPlaylists = parsedPlaylists,
                exportedAtMs = exportedAtMs
            )
        }
    }

    private data class ParsedPrefs(
        val themeMode: Int? = null,
        val playbackSpeed: Float? = null,
        val gaplessPlayback: Boolean? = null,
        val crossfadeSeconds: Int? = null,
        val shuffleEnabled: Boolean? = null,
        val repeatMode: Int? = null,
        val recentSearches: List<String> = emptyList(),
        val selectedTasteArtists: List<String> = emptyList(),
        val hasCompletedOnboarding: Boolean? = null,
        val activeCustomThemeId: String? = null,
        val customThemesJson: String? = null,
        val rememberBluetoothVolume: Boolean? = null,
        val pauseOnHeadsetDisconnect: Boolean? = null,
        val deviceVolumesJson: String? = null,
        val lastPlaybackSessionJson: String? = null
    )

    private fun readPreferencesObject(reader: JsonReader): ParsedPrefs {
        var themeMode: Int? = null
        var playbackSpeed: Float? = null
        var gaplessPlayback: Boolean? = null
        var crossfadeSeconds: Int? = null
        var shuffleEnabled: Boolean? = null
        var repeatMode: Int? = null
        var recentSearches: List<String> = emptyList()
        var selectedTasteArtists: List<String> = emptyList()
        var hasCompletedOnboarding: Boolean? = null
        var activeCustomThemeId: String? = null
        var customThemesJson: String? = null
        var rememberBluetoothVolume: Boolean? = null
        var pauseOnHeadsetDisconnect: Boolean? = null
        var deviceVolumesJson: String? = null
        var lastPlaybackSessionJson: String? = null

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "themeMode" -> themeMode = reader.nextNullableInt()
                "playbackSpeed" -> playbackSpeed = reader.nextNullableDouble()?.toFloat()
                "gaplessPlayback" -> gaplessPlayback = reader.nextNullableBoolean()
                "crossfadeSeconds" -> crossfadeSeconds = reader.nextNullableInt()
                "shuffleEnabled" -> shuffleEnabled = reader.nextNullableBoolean()
                "repeatMode" -> repeatMode = reader.nextNullableInt()
                "recentSearches" -> recentSearches = reader.readStringList()
                "selectedTasteArtists" -> selectedTasteArtists = reader.readStringList()
                "hasCompletedOnboarding" -> hasCompletedOnboarding = reader.nextNullableBoolean()
                "activeCustomThemeId" -> activeCustomThemeId = reader.nextNullableString()?.takeIf { it.isNotBlank() }
                "customThemesJson" -> customThemesJson = reader.nextNullableString()?.takeIf { it.isNotBlank() }
                "rememberBluetoothVolume" -> rememberBluetoothVolume = reader.nextNullableBoolean()
                "pauseOnHeadsetDisconnect" -> pauseOnHeadsetDisconnect = reader.nextNullableBoolean()
                "deviceVolumesJson" -> deviceVolumesJson = reader.nextNullableString()?.takeIf { it.isNotBlank() }
                "lastPlaybackSessionJson" -> lastPlaybackSessionJson = reader.nextNullableString()?.takeIf { it.isNotBlank() }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        return ParsedPrefs(
            themeMode = themeMode,
            playbackSpeed = playbackSpeed,
            gaplessPlayback = gaplessPlayback,
            crossfadeSeconds = crossfadeSeconds,
            shuffleEnabled = shuffleEnabled,
            repeatMode = repeatMode,
            recentSearches = recentSearches,
            selectedTasteArtists = selectedTasteArtists,
            hasCompletedOnboarding = hasCompletedOnboarding,
            activeCustomThemeId = activeCustomThemeId,
            customThemesJson = customThemesJson,
            rememberBluetoothVolume = rememberBluetoothVolume,
            pauseOnHeadsetDisconnect = pauseOnHeadsetDisconnect,
            deviceVolumesJson = deviceVolumesJson,
            lastPlaybackSessionJson = lastPlaybackSessionJson
        )
    }

    private fun readTrackObject(reader: JsonReader): BackupTrackRecord? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var title = ""
        var artist = "Unknown Artist"
        var album = ""
        var genre = ""
        var releaseYear = ""
        var durationMs = 0L
        var coverUrl: String? = null
        var itunesTrackId: String? = null
        var favorite = false
        var playCount = 0
        var skipCount = 0
        var totalListenedMs = 0L
        var lastPlayedAt: Long? = null
        var lyrics: String? = null

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "title" -> title = reader.nextNullableString().orEmpty().trim()
                "artist" -> artist = reader.nextNullableString().orEmpty().trim().ifBlank { "Unknown Artist" }
                "album" -> album = reader.nextNullableString().orEmpty()
                "genre" -> genre = reader.nextNullableString().orEmpty()
                "releaseYear" -> releaseYear = reader.nextNullableString().orEmpty()
                "durationMs" -> durationMs = reader.nextSafeLong(0L).coerceAtLeast(0L)
                "coverUrl" -> coverUrl = reader.nextNullableString()?.takeIf { it.startsWith("http") }
                "itunesTrackId" -> itunesTrackId = reader.nextNullableString()?.takeIf { it.isNotBlank() }
                "favorite" -> favorite = reader.nextNullableBoolean() ?: false
                "playCount" -> playCount = reader.nextSafeInt(0).coerceAtLeast(0)
                "skipCount" -> skipCount = reader.nextSafeInt(0).coerceAtLeast(0)
                "totalListenedMs" -> totalListenedMs = reader.nextSafeLong(0L).coerceAtLeast(0L)
                "lastPlayedAt" -> lastPlayedAt = reader.nextNullableLong()?.takeIf { it > 0L }
                "lyrics" -> lyrics = reader.nextNullableString()?.takeIf { it.isNotBlank() }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (title.isBlank()) return null
        return BackupTrackRecord(
            title = title,
            artist = artist,
            album = album,
            genre = genre,
            releaseYear = releaseYear,
            durationMs = durationMs,
            coverUrl = coverUrl,
            itunesTrackId = itunesTrackId,
            favorite = favorite,
            playCount = playCount,
            skipCount = skipCount,
            totalListenedMs = totalListenedMs,
            lastPlayedAt = lastPlayedAt,
            lyrics = lyrics
        )
    }

    private fun readPlaylistObject(reader: JsonReader): BackupPlaylistRecord? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var name = ""
        var description = ""
        var trackKeys: List<String> = emptyList()
        var trackKeysV2: List<String> = emptyList()

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "name" -> name = reader.nextNullableString().orEmpty().trim()
                "description" -> description = reader.nextNullableString().orEmpty().trim()
                "trackKeys" -> trackKeys = reader.readStringList()
                "trackKeysV2" -> trackKeysV2 = reader.readStringList()
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (name.isBlank()) return null
        return BackupPlaylistRecord(
            name = name,
            description = description,
            trackKeys = trackKeysV2.ifEmpty { trackKeys }
        )
    }

    private fun readListeningEventObject(reader: JsonReader): ListeningEventEntity? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var title = ""
        var artist = "Unknown Artist"
        var album = ""
        var genre = ""
        var spotifyTrackId: String? = null
        var sessionKey: String? = null
        var startedAt = 0L
        var hourOfDay = 12
        var dayOfWeek = 1
        var listenedMs = 0L
        var trackDurationMs = 0L
        var wasCompleted = false
        var wasSkipped = false
        var sourceContext = "backup"

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "t" -> title = reader.nextNullableString().orEmpty().trim()
                "a" -> artist = reader.nextNullableString().orEmpty().trim().ifBlank { "Unknown Artist" }
                "al" -> album = reader.nextNullableString().orEmpty()
                "g" -> genre = reader.nextNullableString().orEmpty()
                "sid" -> spotifyTrackId = reader.nextNullableString()?.takeIf { it.isNotBlank() }
                "sk" -> sessionKey = reader.nextNullableString()?.takeIf { it.isNotBlank() }
                "sa" -> startedAt = reader.nextSafeLong(0L)
                "h" -> hourOfDay = reader.nextSafeInt(12).coerceIn(0, 23)
                "d" -> dayOfWeek = reader.nextSafeInt(1).coerceIn(1, 7)
                "lm" -> listenedMs = reader.nextSafeLong(0L).coerceAtLeast(0L)
                "dm" -> trackDurationMs = reader.nextSafeLong(0L).coerceAtLeast(0L)
                "c" -> wasCompleted = reader.nextSafeInt(0) == 1
                "s" -> wasSkipped = reader.nextSafeInt(0) == 1
                "sc" -> sourceContext = reader.nextNullableString().orEmpty().ifBlank { "backup" }
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (title.isBlank() || startedAt <= 0L) return null
        return ListeningEventEntity(
            trackId = 0L,
            title = title,
            artist = artist,
            album = album,
            genre = genre,
            spotifyTrackId = spotifyTrackId,
            sessionKey = sessionKey,
            startedAt = startedAt,
            hourOfDay = hourOfDay,
            dayOfWeek = dayOfWeek,
            listenedMs = listenedMs,
            trackDurationMs = trackDurationMs,
            wasCompleted = wasCompleted,
            wasSkipped = wasSkipped,
            sourceContext = sourceContext
        )
    }

    private fun readFullRollupObject(reader: JsonReader): WrappedMonthlyRollupEntity? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var yearMonth = ""
        var year = 0
        var month = 0
        var totalListenMs = 0L
        var totalSessions = 0
        var completedSessions = 0
        var skippedSessions = 0
        var hourlyMsJson = ""
        var weekdayMsJson = ""
        var dailyMinutesJson = ""
        var songStatsJson = ""
        var artistStatsJson = ""
        var genreStatsJson = ""
        var updatedAtMs = System.currentTimeMillis()

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "ym" -> yearMonth = reader.nextNullableString().orEmpty().trim()
                "y" -> year = reader.nextSafeInt(0)
                "m" -> month = reader.nextSafeInt(0)
                "lm" -> totalListenMs = reader.nextSafeLong(0L).coerceAtLeast(0L)
                "ts" -> totalSessions = reader.nextSafeInt(0).coerceAtLeast(0)
                "cs" -> completedSessions = reader.nextSafeInt(0).coerceAtLeast(0)
                "ss" -> skippedSessions = reader.nextSafeInt(0).coerceAtLeast(0)
                "hrJson" -> hourlyMsJson = reader.nextNullableString().orEmpty()
                "wdJson" -> weekdayMsJson = reader.nextNullableString().orEmpty()
                "dmJson" -> dailyMinutesJson = reader.nextNullableString().orEmpty()
                "sgJson" -> songStatsJson = reader.nextNullableString().orEmpty()
                "arJson" -> artistStatsJson = reader.nextNullableString().orEmpty()
                "gnJson" -> genreStatsJson = reader.nextNullableString().orEmpty()
                "u" -> updatedAtMs = reader.nextSafeLong(System.currentTimeMillis())
                else -> reader.skipValue()
            }
        }
        reader.endObject()

        if (year !in 2000..2100 || month !in 1..12) return null
        val resolvedYm = yearMonth.ifBlank { String.format(Locale.US, "%04d-%02d", year, month) }
        return WrappedMonthlyRollupEntity(
            yearMonth = resolvedYm,
            year = year,
            month = month,
            totalListenMs = totalListenMs,
            totalSessions = totalSessions,
            completedSessions = completedSessions,
            skippedSessions = skippedSessions,
            hourlyMsJson = hourlyMsJson,
            weekdayMsJson = weekdayMsJson,
            dailyMinutesJson = dailyMinutesJson,
            songStatsJson = songStatsJson,
            artistStatsJson = artistStatsJson,
            genreStatsJson = genreStatsJson,
            updatedAtMs = updatedAtMs
        )
    }

    private fun readJsonArray(reader: JsonReader): JSONArray {
        val arr = JSONArray()
        reader.beginArray()
        while (reader.hasNext()) {
            arr.put(readAnyJsonValue(reader))
        }
        reader.endArray()
        return arr
    }

    private fun readJsonObject(reader: JsonReader): JSONObject {
        val obj = JSONObject()
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            obj.put(key, readAnyJsonValue(reader))
        }
        reader.endObject()
        return obj
    }

    private fun readAnyJsonValue(reader: JsonReader): Any? = when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> readJsonObject(reader)
        JsonToken.BEGIN_ARRAY -> readJsonArray(reader)
        JsonToken.STRING -> reader.nextString()
        JsonToken.NUMBER -> {
            val str = reader.nextString()
            str.toLongOrNull() ?: str.toDoubleOrNull() ?: 0L
        }
        JsonToken.BOOLEAN -> reader.nextBoolean()
        JsonToken.NULL -> {
            reader.nextNull()
            JSONObject.NULL
        }
        else -> {
            reader.skipValue()
            null
        }
    }

    private fun JsonReader.readStringList(): List<String> {
        if (peek() != JsonToken.BEGIN_ARRAY) {
            skipValue()
            return emptyList()
        }
        val list = mutableListOf<String>()
        beginArray()
        while (hasNext()) {
            val v = nextNullableString()?.trim()
            if (!v.isNullOrEmpty()) list.add(v)
        }
        endArray()
        return list
    }

    private fun JsonReader.nextNullableString(): String? = when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.STRING -> nextString()
        JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> {
            skipValue()
            null
        }
    }

    private fun JsonReader.nextNullableBoolean(): Boolean? = when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.BOOLEAN -> nextBoolean()
        JsonToken.NUMBER -> nextLong() != 0L
        JsonToken.STRING -> nextString().equals("true", ignoreCase = true)
        else -> {
            skipValue()
            null
        }
    }

    private fun JsonReader.nextNullableInt(): Int? = when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.NUMBER, JsonToken.STRING -> {
            val raw = nextString()
            raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt()
        }
        else -> {
            skipValue()
            null
        }
    }

    private fun JsonReader.nextNullableLong(): Long? = when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.NUMBER, JsonToken.STRING -> {
            val raw = nextString()
            raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong()
        }
        else -> {
            skipValue()
            null
        }
    }

    private fun JsonReader.nextNullableDouble(): Double? = when (peek()) {
        JsonToken.NULL -> {
            nextNull()
            null
        }
        JsonToken.NUMBER, JsonToken.STRING -> nextString().toDoubleOrNull()
        else -> {
            skipValue()
            null
        }
    }

    private fun JsonReader.nextSafeInt(default: Int): Int = nextNullableInt() ?: default
    private fun JsonReader.nextSafeLong(default: Long): Long = nextNullableLong() ?: default

    companion object {
        const val SCHEMA_VERSION = 2
        const val APP_SIGNATURE = "afterlife"
        private const val STREAM_BUFFER_BYTES = 32 * 1024
        private const val EXPORT_EVENT_PAGE_SIZE = 1000
        private const val IMPORT_EVENT_BATCH_SIZE = 500
    }
}
