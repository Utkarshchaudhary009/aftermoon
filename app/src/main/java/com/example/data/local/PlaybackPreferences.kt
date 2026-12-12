package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.update.AppUpdateChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.playbackDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "afterlife_playback_prefs"
)

enum class RepeatModeState(val value: Int) {
    OFF(0),
    ALL(1),
    ONE(2);

    fun next(): RepeatModeState = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }

    companion object {
        fun fromInt(value: Int): RepeatModeState = entries.firstOrNull { it.value == value } ?: OFF
    }
}

enum class AppThemeMode(val value: Int) {
    LIGHT(0),
    DARK(1),
    SYSTEM(2),
    AMOLED(3);

    companion object {
        fun fromInt(value: Int): AppThemeMode = entries.firstOrNull { it.value == value } ?: LIGHT
    }
}

enum class ThemeBaseCanvas(val id: String, val label: String, val isDark: Boolean) {
    LIGHT("light", "Light", false),
    WARM_PAPER("warm_paper", "Paper", false),
    DARK("dark", "Dark", true),
    MIDNIGHT_SLATE("midnight_slate", "Slate", true),
    AMOLED("amoled", "Black", true);

    companion object {
        fun fromId(id: String?): ThemeBaseCanvas =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DARK
    }
}

data class CustomThemePreset(
    val id: String,
    val name: String,
    val baseCanvas: ThemeBaseCanvas = ThemeBaseCanvas.DARK,
    val accentArgb: Long = 0xFFFF663DL,
    val surfaceTintStrength: Float = 0.24f,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class SavedTrackSnapshot(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String = "",
    val genre: String = "",
    val releaseYear: String = "",
    val durationMs: Long = 0L,
    val audioUri: String = "",
    val coverArtPath: String? = null,
    val sourceType: String = TrackSourceType.LOCAL_IMPORT,
    val spotifyTrackId: String? = null,
    val spotifyAlbumId: String? = null,
    val spotifyArtistId: String? = null
) {
    fun toTrackEntity(): TrackEntity = TrackEntity(
        id = id,
        title = title,
        artist = artist,
        album = album,
        genre = genre,
        releaseYear = releaseYear,
        durationMs = durationMs,
        audioUri = audioUri,
        coverArtPath = coverArtPath,
        sourceType = sourceType,
        spotifyTrackId = spotifyTrackId,
        spotifyAlbumId = spotifyAlbumId,
        spotifyArtistId = spotifyArtistId
    )

    companion object {
        fun fromTrackEntity(track: TrackEntity): SavedTrackSnapshot = SavedTrackSnapshot(
            id = track.id,
            title = track.title,
            artist = track.artist,
            album = track.album,
            genre = track.genre,
            releaseYear = track.releaseYear,
            durationMs = track.durationMs,
            audioUri = track.audioUri,
            coverArtPath = track.coverArtPath,
            sourceType = track.sourceType,
            spotifyTrackId = track.spotifyTrackId,
            spotifyAlbumId = track.spotifyAlbumId,
            spotifyArtistId = track.spotifyArtistId
        )
    }
}

data class SavedPlaybackSession(
    val currentTrack: SavedTrackSnapshot,
    val positionMs: Long = 0L,
    val queueSnapshots: List<SavedTrackSnapshot> = emptyList(),
    val queueIndex: Int = 0,
    val savedAtMs: Long = System.currentTimeMillis()
)

data class RecentStreamedTrack(
    val id: String,
    val title: String,
    val artists: String,
    val albumName: String = "",
    val releaseYear: String = "",
    val durationMs: Long = 0L,
    val coverUrl: String? = null,
    val trackUrl: String = "",
    val playedAtMs: Long = System.currentTimeMillis()
) {
    fun toOnlineTrack(): com.example.data.api.OnlineTrack = com.example.data.api.OnlineTrack(
        id = id,
        title = title,
        artists = artists,
        albumName = albumName,
        releaseYear = releaseYear,
        durationMs = durationMs,
        explicit = false,
        coverUrl = coverUrl,
        trackUrl = trackUrl
    )
}

enum class AutoDownloadMode(val value: Int, val label: String) {
    ALWAYS(0, "Always"),
    WIFI_ONLY(1, "Wi-Fi Only"),
    OFF(2, "Off");

    companion object {
        fun fromInt(value: Int): AutoDownloadMode =
            entries.firstOrNull { it.value == value } ?: ALWAYS
    }
}

enum class StreamingQualityMode(
    val value: Int,
    val label: String,
    val subtitle: String
) {
    AUTO(0, "Auto", "Fast M4A/AAC, adapts to network"),
    WIFI_LOSSLESS(1, "Wi-Fi FLAC", "Lossless on fast Wi-Fi, M4A on mobile"),
    FAST_M4A(2, "Fast M4A", "Always compact fast-start AAC"),
    LOSSLESS(3, "Lossless", "Always studio FLAC");

    companion object {
        fun fromInt(value: Int): StreamingQualityMode =
            entries.firstOrNull { it.value == value } ?: AUTO

        fun resolveApiFormat(
            mode: StreamingQualityMode,
            tier: com.example.util.NetworkQualityTier
        ): String = when (mode) {
            AUTO -> when (tier) {
                com.example.util.NetworkQualityTier.SLOW -> "aac"
                com.example.util.NetworkQualityTier.CELLULAR -> "m4a"
                com.example.util.NetworkQualityTier.FAST_WIFI -> "m4a"
                com.example.util.NetworkQualityTier.OFFLINE -> "m4a"
            }
            WIFI_LOSSLESS -> when (tier) {
                com.example.util.NetworkQualityTier.FAST_WIFI -> "flac"
                com.example.util.NetworkQualityTier.CELLULAR -> "m4a"
                com.example.util.NetworkQualityTier.SLOW -> "aac"
                com.example.util.NetworkQualityTier.OFFLINE -> "m4a"
            }
            FAST_M4A -> "m4a"
            LOSSLESS -> "flac"
        }

        fun formatDisplayLabel(apiFormat: String): String = when (apiFormat.lowercase()) {
            "flac", "lossless-16", "lossless-24" -> "Lossless FLAC"
            "alac", "alac-16", "alac-24" -> "ALAC"
            "mp3" -> "MP3"
            "aac" -> "AAC"
            else -> "M4A"
        }

        fun describeLiveStatus(
            mode: StreamingQualityMode,
            tier: com.example.util.NetworkQualityTier
        ): String {
            if (tier == com.example.util.NetworkQualityTier.OFFLINE) return "Offline • Playing local library"
            val fmt = formatDisplayLabel(resolveApiFormat(mode, tier))
            return when (mode) {
                AUTO, WIFI_LOSSLESS -> "Active now: $fmt (${tier.label})"
                FAST_M4A -> "Locked to fast-start M4A"
                LOSSLESS -> "Locked to Lossless FLAC"
            }
        }
    }
}

enum class DownloadFormatOption(
    val value: Int,
    val apiFormat: String,
    val label: String
) {
    M4A(0, "m4a", "M4A"),
    FLAC(1, "flac", "FLAC"),
    ALAC(2, "alac", "ALAC"),
    MP3(3, "mp3", "MP3");

    companion object {
        fun fromInt(value: Int): DownloadFormatOption =
            entries.firstOrNull { it.value == value } ?: M4A
    }
}

data class PlaybackSettings(
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val playbackSpeed: Float = 1.0f,
    val lastTrackId: Long = -1L,
    val lastPositionMs: Long = 0L,
    val themeMode: AppThemeMode = AppThemeMode.LIGHT,
    val activeCustomThemeId: String? = null,
    val customThemes: List<CustomThemePreset> = emptyList(),
    val rememberBluetoothVolume: Boolean = false,
    val pauseOnHeadsetDisconnect: Boolean = true,
    val deviceVolumes: Map<String, Int> = emptyMap(),
    val gaplessPlayback: Boolean = true,
    val crossfadeSeconds: Int = 0,
    val filterLocalRecordings: Boolean = true,
    val minTrackDurationSeconds: Int = 30,
    val recentSearches: List<String> = emptyList(),
    val autoDownloadMode: AutoDownloadMode = AutoDownloadMode.WIFI_ONLY,
    val streamingQualityMode: StreamingQualityMode = StreamingQualityMode.AUTO,
    val downloadFormat: DownloadFormatOption = DownloadFormatOption.M4A,
    val recommendationApiBaseUrl: String = "",
    val githubUpdateRepo: String = "",
    val autoCheckAppUpdates: Boolean = true,
    val appUpdateChannel: AppUpdateChannel = AppUpdateChannel.installedBuildChannel(),
    val selectedOnboardingArtists: List<String> = emptyList(),
    val hasCompletedArtistOnboarding: Boolean = false,
    val autoRestoreCloudOnWifi: Boolean = false,
    val lastSuccessfulSyncAtMs: Long = 0L,
    val hasPendingLocalChanges: Boolean = false,
    val seenSignInMilestones: Set<String> = emptySet(),
    val lastSignInSheetPromptAtMs: Long = 0L,
    val libraryProtectionCardDismissedAtMs: Long = 0L,
    val dismissedUpdateBuildNumber: Int = 0,
    val hasPromptedAutoAudioPermission: Boolean = false,
    val themeUpdatedAtMs: Long = 0L,
    val recentStreamedTracks: List<RecentStreamedTrack> = emptyList()
) {
    val activeCustomTheme: CustomThemePreset?
        get() = activeCustomThemeId?.let { id -> customThemes.firstOrNull { it.id == id } }
}

class PlaybackPreferences(private val context: Context) {

    private object Keys {
        val SHUFFLE_ENABLED = booleanPreferencesKey("shuffle_enabled")
        val REPEAT_MODE = intPreferencesKey("repeat_mode")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val LAST_TRACK_ID = longPreferencesKey("last_track_id")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val SAVED_PLAYBACK_SESSION = stringPreferencesKey("saved_playback_session_v1")
        val THEME_MODE = intPreferencesKey("theme_mode")
        val ACTIVE_CUSTOM_THEME_ID = stringPreferencesKey("active_custom_theme_id")
        val CUSTOM_THEMES_JSON = stringPreferencesKey("custom_themes_json_v1")
        val REMEMBER_BT_VOLUME = booleanPreferencesKey("remember_bluetooth_volume")
        val PAUSE_ON_DISCONNECT = booleanPreferencesKey("pause_on_headset_disconnect")
        val DEVICE_VOLUMES_JSON = stringPreferencesKey("device_volumes_json_v1")
        val GAPLESS_PLAYBACK = booleanPreferencesKey("gapless_playback")
        val CROSSFADE_SECONDS = intPreferencesKey("crossfade_seconds")
        val FILTER_LOCAL_RECORDINGS = booleanPreferencesKey("filter_local_recordings")
        val MIN_TRACK_DURATION_SECONDS = intPreferencesKey("min_track_duration_seconds")
        val RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        val AUTO_DOWNLOAD_MODE = intPreferencesKey("auto_download_mode")
        val STREAMING_QUALITY_MODE = intPreferencesKey("streaming_quality_mode")
        val DOWNLOAD_FORMAT = intPreferencesKey("download_format")
        val RECOMMENDATION_API_BASE_URL = stringPreferencesKey("recommendation_api_base_url")
        val GITHUB_UPDATE_REPO = stringPreferencesKey("github_update_repo")
        val AUTO_CHECK_APP_UPDATES = booleanPreferencesKey("auto_check_app_updates")
        val APP_UPDATE_CHANNEL = stringPreferencesKey("app_update_channel")
        val SELECTED_ONBOARDING_ARTISTS = stringPreferencesKey("selected_onboarding_artists")
        val HAS_COMPLETED_ARTIST_ONBOARDING = booleanPreferencesKey("has_completed_artist_onboarding")
        val AUTO_RESTORE_CLOUD_ON_WIFI = booleanPreferencesKey("auto_restore_cloud_on_wifi")
        val LAST_SUCCESSFUL_SYNC_AT_MS = longPreferencesKey("last_successful_sync_at_ms")
        val LAST_SYNCED_PROFILE_HASH = stringPreferencesKey("last_synced_profile_hash")
        val HAS_PENDING_LOCAL_CHANGES = booleanPreferencesKey("has_pending_local_changes")
        val SEEN_SIGN_IN_MILESTONES = stringPreferencesKey("seen_sign_in_milestones")
        val LAST_SIGN_IN_SHEET_PROMPT_AT_MS = longPreferencesKey("last_sign_in_sheet_prompt_at_ms")
        val LIBRARY_PROTECTION_CARD_DISMISSED_AT_MS = longPreferencesKey("library_protection_card_dismissed_at_ms")
        val DISMISSED_UPDATE_BUILD_NUMBER = intPreferencesKey("dismissed_update_build_number")
        val HAS_PROMPTED_AUTO_AUDIO_PERMISSION = booleanPreferencesKey("has_prompted_auto_audio_permission")
        val THEME_UPDATED_AT_MS = longPreferencesKey("theme_updated_at_ms")
        val RECENT_STREAMED_TRACKS_JSON = stringPreferencesKey("recent_streamed_tracks_json_v1")
    }

    val settingsFlow: Flow<PlaybackSettings> = context.playbackDataStore.data.map { prefs ->
        val rawRecent = prefs[Keys.RECENT_SEARCHES].orEmpty()
        val parsedRecent = if (rawRecent.isBlank()) {
            emptyList()
        } else {
            rawRecent.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_RECENT_SEARCHES)
        }
        val rawOnboarding = prefs[Keys.SELECTED_ONBOARDING_ARTISTS].orEmpty()
        val parsedOnboarding = if (rawOnboarding.isBlank()) {
            emptyList()
        } else {
            rawOnboarding.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        }
        val rawMilestones = prefs[Keys.SEEN_SIGN_IN_MILESTONES].orEmpty()
        val parsedMilestones = if (rawMilestones.isBlank()) {
            emptySet()
        } else {
            rawMilestones.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        }
        val customThemes = decodeCustomThemes(prefs[Keys.CUSTOM_THEMES_JSON].orEmpty())
        val rawActiveCustom = prefs[Keys.ACTIVE_CUSTOM_THEME_ID]?.takeIf { id ->
            id.isNotBlank() && customThemes.any { it.id == id }
        }
        PlaybackSettings(
            shuffleEnabled = prefs[Keys.SHUFFLE_ENABLED] ?: false,
            repeatMode = RepeatModeState.fromInt(prefs[Keys.REPEAT_MODE] ?: 0),
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            lastTrackId = prefs[Keys.LAST_TRACK_ID] ?: -1L,
            lastPositionMs = prefs[Keys.LAST_POSITION_MS] ?: 0L,
            themeMode = AppThemeMode.fromInt(prefs[Keys.THEME_MODE] ?: AppThemeMode.LIGHT.value),
            activeCustomThemeId = rawActiveCustom,
            customThemes = customThemes,
            rememberBluetoothVolume = prefs[Keys.REMEMBER_BT_VOLUME] ?: false,
            pauseOnHeadsetDisconnect = prefs[Keys.PAUSE_ON_DISCONNECT] ?: true,
            deviceVolumes = decodeDeviceVolumes(prefs[Keys.DEVICE_VOLUMES_JSON].orEmpty()),
            gaplessPlayback = prefs[Keys.GAPLESS_PLAYBACK] ?: true,
            crossfadeSeconds = (prefs[Keys.CROSSFADE_SECONDS] ?: 0).coerceIn(0, 12),
            filterLocalRecordings = prefs[Keys.FILTER_LOCAL_RECORDINGS] ?: true,
            minTrackDurationSeconds = (prefs[Keys.MIN_TRACK_DURATION_SECONDS] ?: 30).coerceIn(0, 120),
            recentSearches = parsedRecent,
            autoDownloadMode = AutoDownloadMode.fromInt(
                prefs[Keys.AUTO_DOWNLOAD_MODE] ?: AutoDownloadMode.WIFI_ONLY.value
            ),
            streamingQualityMode = StreamingQualityMode.fromInt(
                prefs[Keys.STREAMING_QUALITY_MODE] ?: StreamingQualityMode.AUTO.value
            ),
            downloadFormat = DownloadFormatOption.fromInt(
                prefs[Keys.DOWNLOAD_FORMAT] ?: DownloadFormatOption.M4A.value
            ),
            recommendationApiBaseUrl = prefs[Keys.RECOMMENDATION_API_BASE_URL].orEmpty().trim(),
            githubUpdateRepo = prefs[Keys.GITHUB_UPDATE_REPO].orEmpty().trim(),
            autoCheckAppUpdates = prefs[Keys.AUTO_CHECK_APP_UPDATES] ?: true,
            appUpdateChannel = prefs[Keys.APP_UPDATE_CHANNEL]
                ?.let { AppUpdateChannel.fromKey(it) }
                ?: AppUpdateChannel.installedBuildChannel(),
            selectedOnboardingArtists = parsedOnboarding,
            hasCompletedArtistOnboarding = prefs[Keys.HAS_COMPLETED_ARTIST_ONBOARDING] ?: false,
            autoRestoreCloudOnWifi = prefs[Keys.AUTO_RESTORE_CLOUD_ON_WIFI] ?: false,
            lastSuccessfulSyncAtMs = prefs[Keys.LAST_SUCCESSFUL_SYNC_AT_MS] ?: 0L,
            hasPendingLocalChanges = prefs[Keys.HAS_PENDING_LOCAL_CHANGES] ?: false,
            seenSignInMilestones = parsedMilestones,
            lastSignInSheetPromptAtMs = prefs[Keys.LAST_SIGN_IN_SHEET_PROMPT_AT_MS] ?: 0L,
            libraryProtectionCardDismissedAtMs = prefs[Keys.LIBRARY_PROTECTION_CARD_DISMISSED_AT_MS] ?: 0L,
            dismissedUpdateBuildNumber = prefs[Keys.DISMISSED_UPDATE_BUILD_NUMBER] ?: 0,
            hasPromptedAutoAudioPermission = prefs[Keys.HAS_PROMPTED_AUTO_AUDIO_PERMISSION] ?: false,
            themeUpdatedAtMs = prefs[Keys.THEME_UPDATED_AT_MS] ?: 0L,
            recentStreamedTracks = decodeRecentStreamedTracks(prefs[Keys.RECENT_STREAMED_TRACKS_JSON].orEmpty())
        )
    }

    suspend fun recordRecentStreamedTrack(track: RecentStreamedTrack) {
        if (track.title.isBlank()) return
        val normalizedKey = "${track.title.trim().lowercase()}|${track.artists.trim().lowercase()}"
        context.playbackDataStore.edit { prefs ->
            val current = decodeRecentStreamedTracks(prefs[Keys.RECENT_STREAMED_TRACKS_JSON].orEmpty())
            val filtered = current.filterNot { existing ->
                (track.id.isNotBlank() && existing.id == track.id) ||
                    "${existing.title.trim().lowercase()}|${existing.artists.trim().lowercase()}" == normalizedKey
            }
            val updated = (listOf(track) + filtered).take(MAX_RECENT_STREAMED_TRACKS)
            prefs[Keys.RECENT_STREAMED_TRACKS_JSON] = encodeRecentStreamedTracks(updated)
        }
    }

    suspend fun setDismissedUpdateBuildNumber(buildNumber: Int) {
        if (buildNumber <= 0) return
        context.playbackDataStore.edit { prefs ->
            prefs[Keys.DISMISSED_UPDATE_BUILD_NUMBER] = buildNumber
        }
    }

    suspend fun markAutoAudioPermissionPrompted() {
        context.playbackDataStore.edit { prefs ->
            prefs[Keys.HAS_PROMPTED_AUTO_AUDIO_PERMISSION] = true
        }
    }

    suspend fun markSignInMilestoneSeen(
        milestoneKey: String,
        recordSheetTimestamp: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (milestoneKey.isBlank()) return
        context.playbackDataStore.edit { prefs ->
            val current = prefs[Keys.SEEN_SIGN_IN_MILESTONES]
                .orEmpty()
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toMutableSet()
            current.add(milestoneKey.trim())
            prefs[Keys.SEEN_SIGN_IN_MILESTONES] = current.joinToString("\n")
            if (recordSheetTimestamp) {
                prefs[Keys.LAST_SIGN_IN_SHEET_PROMPT_AT_MS] = nowMs
            }
        }
    }

    suspend fun dismissLibraryProtectionCard(dismissedAtMs: Long = System.currentTimeMillis()) {
        context.playbackDataStore.edit { prefs ->
            prefs[Keys.LIBRARY_PROTECTION_CARD_DISMISSED_AT_MS] = dismissedAtMs
        }
    }

    suspend fun setAutoRestoreCloudOnWifi(enabled: Boolean) {
        context.playbackDataStore.edit { it[Keys.AUTO_RESTORE_CLOUD_ON_WIFI] = enabled }
    }

    suspend fun markLocalChangesPending(pending: Boolean = true) {
        context.playbackDataStore.edit { it[Keys.HAS_PENDING_LOCAL_CHANGES] = pending }
    }

    suspend fun hasPendingLocalChangesOnce(): Boolean =
        context.playbackDataStore.data.first()[Keys.HAS_PENDING_LOCAL_CHANGES] ?: false

    suspend fun getLastSuccessfulSyncAtMsOnce(): Long =
        context.playbackDataStore.data.first()[Keys.LAST_SUCCESSFUL_SYNC_AT_MS] ?: 0L

    suspend fun getLastSyncedProfileHashOnce(): String =
        context.playbackDataStore.data.first()[Keys.LAST_SYNCED_PROFILE_HASH].orEmpty()

    suspend fun recordSuccessfulSync(
        syncedAtMs: Long = System.currentTimeMillis(),
        profileHash: String? = null,
        clearPending: Boolean = true
    ) {
        context.playbackDataStore.edit { prefs ->
            prefs[Keys.LAST_SUCCESSFUL_SYNC_AT_MS] = syncedAtMs
            if (profileHash != null) {
                prefs[Keys.LAST_SYNCED_PROFILE_HASH] = profileHash
            }
            if (clearPending) {
                prefs[Keys.HAS_PENDING_LOCAL_CHANGES] = false
            }
        }
    }

    suspend fun resetSyncCheckpoints() {
        context.playbackDataStore.edit { prefs ->
            prefs.remove(Keys.LAST_SUCCESSFUL_SYNC_AT_MS)
            prefs.remove(Keys.LAST_SYNCED_PROFILE_HASH)
            prefs[Keys.HAS_PENDING_LOCAL_CHANGES] = false
        }
    }

    suspend fun setShuffleEnabled(enabled: Boolean) {
        context.playbackDataStore.edit { it[Keys.SHUFFLE_ENABLED] = enabled }
    }

    suspend fun setRepeatMode(mode: RepeatModeState) {
        context.playbackDataStore.edit { it[Keys.REPEAT_MODE] = mode.value }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.playbackDataStore.edit { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 2.0f) }
    }

    suspend fun saveLastPlayed(trackId: Long, positionMs: Long) {
        context.playbackDataStore.edit {
            it[Keys.LAST_TRACK_ID] = trackId
            it[Keys.LAST_POSITION_MS] = positionMs.coerceAtLeast(0L)
        }
    }

    suspend fun savePlaybackSession(session: SavedPlaybackSession) {
        val encoded = encodeSavedSession(session)
        context.playbackDataStore.edit { prefs ->
            prefs[Keys.LAST_TRACK_ID] = session.currentTrack.id
            prefs[Keys.LAST_POSITION_MS] = session.positionMs.coerceAtLeast(0L)
            prefs[Keys.SAVED_PLAYBACK_SESSION] = encoded
        }
    }

    suspend fun getSavedPlaybackSessionOnce(): SavedPlaybackSession? {
        val prefs = context.playbackDataStore.data.first()
        val raw = prefs[Keys.SAVED_PLAYBACK_SESSION].orEmpty()
        return decodeSavedSession(raw)
    }

    suspend fun clearSavedPlaybackSession() {
        context.playbackDataStore.edit { prefs ->
            prefs.remove(Keys.SAVED_PLAYBACK_SESSION)
        }
    }

    suspend fun getThemeUpdatedAtMsOnce(): Long =
        context.playbackDataStore.data.first()[Keys.THEME_UPDATED_AT_MS] ?: 0L

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.playbackDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.value
            prefs.remove(Keys.ACTIVE_CUSTOM_THEME_ID)
            prefs[Keys.THEME_UPDATED_AT_MS] = System.currentTimeMillis()
            prefs[Keys.HAS_PENDING_LOCAL_CHANGES] = true
        }
    }

    suspend fun selectCustomTheme(themeId: String?) {
        context.playbackDataStore.edit { prefs ->
            if (prefs[Keys.THEME_MODE] == null) {
                prefs[Keys.THEME_MODE] = AppThemeMode.LIGHT.value
            }
            if (themeId.isNullOrBlank()) {
                prefs.remove(Keys.ACTIVE_CUSTOM_THEME_ID)
            } else {
                prefs[Keys.ACTIVE_CUSTOM_THEME_ID] = themeId
            }
            prefs[Keys.THEME_UPDATED_AT_MS] = System.currentTimeMillis()
            prefs[Keys.HAS_PENDING_LOCAL_CHANGES] = true
        }
    }

    suspend fun saveCustomTheme(preset: CustomThemePreset, applyImmediately: Boolean = true) {
        context.playbackDataStore.edit { prefs ->
            if (prefs[Keys.THEME_MODE] == null) {
                prefs[Keys.THEME_MODE] = AppThemeMode.LIGHT.value
            }
            val current = decodeCustomThemes(prefs[Keys.CUSTOM_THEMES_JSON].orEmpty()).toMutableList()
            val idx = current.indexOfFirst { it.id == preset.id }
            val cleaned = preset.copy(
                name = preset.name.trim().ifBlank { "Custom Theme" }.take(28),
                surfaceTintStrength = preset.surfaceTintStrength.coerceIn(0f, 1f)
            )
            if (idx >= 0) {
                current[idx] = cleaned
            } else {
                current.add(0, cleaned)
            }
            prefs[Keys.CUSTOM_THEMES_JSON] = encodeCustomThemes(current.take(MAX_CUSTOM_THEMES))
            if (applyImmediately) {
                prefs[Keys.ACTIVE_CUSTOM_THEME_ID] = cleaned.id
            }
            prefs[Keys.THEME_UPDATED_AT_MS] = System.currentTimeMillis()
            prefs[Keys.HAS_PENDING_LOCAL_CHANGES] = true
        }
    }

    suspend fun deleteCustomTheme(themeId: String) {
        context.playbackDataStore.edit { prefs ->
            if (prefs[Keys.THEME_MODE] == null) {
                prefs[Keys.THEME_MODE] = AppThemeMode.LIGHT.value
            }
            val updated = decodeCustomThemes(prefs[Keys.CUSTOM_THEMES_JSON].orEmpty())
                .filterNot { it.id == themeId }
            prefs[Keys.CUSTOM_THEMES_JSON] = encodeCustomThemes(updated)
            if (prefs[Keys.ACTIVE_CUSTOM_THEME_ID] == themeId) {
                prefs.remove(Keys.ACTIVE_CUSTOM_THEME_ID)
            }
            prefs[Keys.THEME_UPDATED_AT_MS] = System.currentTimeMillis()
            prefs[Keys.HAS_PENDING_LOCAL_CHANGES] = true
        }
    }

    suspend fun setRememberBluetoothVolume(enabled: Boolean) {
        context.playbackDataStore.edit { it[Keys.REMEMBER_BT_VOLUME] = enabled }
    }

    suspend fun setPauseOnHeadsetDisconnect(enabled: Boolean) {
        context.playbackDataStore.edit { it[Keys.PAUSE_ON_DISCONNECT] = enabled }
    }

    suspend fun setDeviceVolume(deviceKey: String, volumePercent: Int) {
        val cleanedKey = deviceKey.trim()
        if (cleanedKey.isBlank()) return
        context.playbackDataStore.edit { prefs ->
            val map = decodeDeviceVolumes(prefs[Keys.DEVICE_VOLUMES_JSON].orEmpty()).toMutableMap()
            map[cleanedKey] = volumePercent.coerceIn(0, 100)
            prefs[Keys.DEVICE_VOLUMES_JSON] = encodeDeviceVolumes(map)
        }
    }

    suspend fun setGaplessPlayback(enabled: Boolean) {
        context.playbackDataStore.edit { it[Keys.GAPLESS_PLAYBACK] = enabled }
    }

    suspend fun setCrossfadeSeconds(seconds: Int) {
        context.playbackDataStore.edit { it[Keys.CROSSFADE_SECONDS] = seconds.coerceIn(0, 12) }
    }

    suspend fun setFilterLocalRecordings(enabled: Boolean) {
        context.playbackDataStore.edit { it[Keys.FILTER_LOCAL_RECORDINGS] = enabled }
    }

    suspend fun setMinTrackDurationSeconds(seconds: Int) {
        context.playbackDataStore.edit { it[Keys.MIN_TRACK_DURATION_SECONDS] = seconds.coerceIn(0, 120) }
    }

    suspend fun setAutoDownloadMode(mode: AutoDownloadMode) {
        context.playbackDataStore.edit { it[Keys.AUTO_DOWNLOAD_MODE] = mode.value }
    }

    suspend fun setStreamingQualityMode(mode: StreamingQualityMode) {
        context.playbackDataStore.edit { it[Keys.STREAMING_QUALITY_MODE] = mode.value }
    }

    suspend fun setDownloadFormat(format: DownloadFormatOption) {
        context.playbackDataStore.edit { it[Keys.DOWNLOAD_FORMAT] = format.value }
    }

    suspend fun getDownloadFormatOnce(): DownloadFormatOption {
        val raw = context.playbackDataStore.data.first()[Keys.DOWNLOAD_FORMAT]
            ?: DownloadFormatOption.M4A.value
        return DownloadFormatOption.fromInt(raw)
    }

    suspend fun setRecommendationApiBaseUrl(url: String) {
        val cleaned = url.trim().trimEnd('/')
        context.playbackDataStore.edit { prefs ->
            if (cleaned.isBlank()) {
                prefs.remove(Keys.RECOMMENDATION_API_BASE_URL)
            } else {
                prefs[Keys.RECOMMENDATION_API_BASE_URL] = cleaned
            }
        }
    }

    suspend fun setGithubUpdateRepo(repo: String) {
        val cleaned = repo.trim()
        context.playbackDataStore.edit { prefs ->
            if (cleaned.isBlank()) {
                prefs.remove(Keys.GITHUB_UPDATE_REPO)
            } else {
                prefs[Keys.GITHUB_UPDATE_REPO] = cleaned
            }
        }
    }

    suspend fun setAutoCheckAppUpdates(enabled: Boolean) {
        context.playbackDataStore.edit { it[Keys.AUTO_CHECK_APP_UPDATES] = enabled }
    }

    suspend fun setAppUpdateChannel(channel: AppUpdateChannel) {
        context.playbackDataStore.edit { it[Keys.APP_UPDATE_CHANNEL] = channel.key }
    }

    suspend fun getAppUpdateChannelOnce(): AppUpdateChannel {
        val stored = context.playbackDataStore.data.first()[Keys.APP_UPDATE_CHANNEL]
        return stored?.let { AppUpdateChannel.fromKey(it) } ?: AppUpdateChannel.installedBuildChannel()
    }

    suspend fun setSelectedOnboardingArtists(artists: List<String>) {
        val cleaned = artists
            .map { it.replace("\n", " ").trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(48)
        context.playbackDataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(Keys.SELECTED_ONBOARDING_ARTISTS)
            } else {
                prefs[Keys.SELECTED_ONBOARDING_ARTISTS] = cleaned.joinToString("\n")
            }
        }
    }

    suspend fun setHasCompletedArtistOnboarding(completed: Boolean) {
        context.playbackDataStore.edit { it[Keys.HAS_COMPLETED_ARTIST_ONBOARDING] = completed }
    }

    suspend fun addRecentSearch(query: String) {
        val cleaned = query.replace("\n", " ").trim()
        if (cleaned.length < 2) return
        context.playbackDataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_SEARCHES]
                .orEmpty()
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals(cleaned, ignoreCase = true) }
            val updated = (listOf(cleaned) + current).take(MAX_RECENT_SEARCHES)
            prefs[Keys.RECENT_SEARCHES] = updated.joinToString("\n")
        }
    }

    suspend fun removeRecentSearch(query: String) {
        context.playbackDataStore.edit { prefs ->
            val updated = prefs[Keys.RECENT_SEARCHES]
                .orEmpty()
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals(query.trim(), ignoreCase = true) }
            prefs[Keys.RECENT_SEARCHES] = updated.joinToString("\n")
        }
    }

    suspend fun clearRecentSearches() {
        context.playbackDataStore.edit { it.remove(Keys.RECENT_SEARCHES) }
    }

    suspend fun applyCloudPreferences(
        themeMode: Int? = null,
        playbackSpeed: Float? = null,
        gaplessPlayback: Boolean? = null,
        crossfadeSeconds: Int? = null,
        shuffleEnabled: Boolean? = null,
        repeatMode: Int? = null,
        cloudRecentSearches: List<String> = emptyList(),
        selectedTasteArtists: List<String> = emptyList(),
        hasCompletedOnboarding: Boolean? = null,
        activeCustomThemeId: String? = null,
        customThemesJson: String? = null,
        rememberBluetoothVolume: Boolean? = null,
        pauseOnHeadsetDisconnect: Boolean? = null,
        deviceVolumesJson: String? = null,
        lastPlaybackSessionJson: String? = null,
        preferIncomingScalars: Boolean = false,
        cloudProfileUpdatedAtMs: Long = 0L,
        allowThemeOverwrite: Boolean = true
    ) {
        context.playbackDataStore.edit { prefs ->
            val isFreshInstall = prefs[Keys.THEME_MODE] == null &&
                prefs[Keys.PLAYBACK_SPEED] == null &&
                prefs[Keys.CUSTOM_THEMES_JSON].isNullOrBlank() &&
                prefs[Keys.SAVED_PLAYBACK_SESSION].isNullOrBlank()
            val adoptScalars = preferIncomingScalars || isFreshInstall

            val localThemeUpdatedAtMs = prefs[Keys.THEME_UPDATED_AT_MS] ?: 0L
            val hasPendingLocal = prefs[Keys.HAS_PENDING_LOCAL_CHANGES] ?: false
            val hasLocalThemeChoice = localThemeUpdatedAtMs > 0L ||
                prefs[Keys.THEME_MODE] != null ||
                !prefs[Keys.ACTIVE_CUSTOM_THEME_ID].isNullOrBlank()
            val cloudThemeIsStrictlyNewer = !hasPendingLocal &&
                localThemeUpdatedAtMs > 0L &&
                cloudProfileUpdatedAtMs > (localThemeUpdatedAtMs + 2_000L)
            val canAdoptCloudTheme = allowThemeOverwrite &&
                (adoptScalars || !hasLocalThemeChoice || cloudThemeIsStrictlyNewer)

            if (canAdoptCloudTheme) {
                themeMode?.let { prefs[Keys.THEME_MODE] = AppThemeMode.fromInt(it).value }
            }

            if (adoptScalars) {
                playbackSpeed?.let { prefs[Keys.PLAYBACK_SPEED] = it.coerceIn(0.5f, 2.0f) }
                gaplessPlayback?.let { prefs[Keys.GAPLESS_PLAYBACK] = it }
                crossfadeSeconds?.let { prefs[Keys.CROSSFADE_SECONDS] = it.coerceIn(0, 12) }
                shuffleEnabled?.let { prefs[Keys.SHUFFLE_ENABLED] = it }
                repeatMode?.let { prefs[Keys.REPEAT_MODE] = RepeatModeState.fromInt(it).value }
                rememberBluetoothVolume?.let { prefs[Keys.REMEMBER_BT_VOLUME] = it }
                pauseOnHeadsetDisconnect?.let { prefs[Keys.PAUSE_ON_DISCONNECT] = it }
            } else {
                if (prefs[Keys.PLAYBACK_SPEED] == null) {
                    playbackSpeed?.let { prefs[Keys.PLAYBACK_SPEED] = it.coerceIn(0.5f, 2.0f) }
                }
                if (prefs[Keys.GAPLESS_PLAYBACK] == null) {
                    gaplessPlayback?.let { prefs[Keys.GAPLESS_PLAYBACK] = it }
                }
                if (prefs[Keys.CROSSFADE_SECONDS] == null) {
                    crossfadeSeconds?.let { prefs[Keys.CROSSFADE_SECONDS] = it.coerceIn(0, 12) }
                }
                if (prefs[Keys.SHUFFLE_ENABLED] == null) {
                    shuffleEnabled?.let { prefs[Keys.SHUFFLE_ENABLED] = it }
                }
                if (prefs[Keys.REPEAT_MODE] == null) {
                    repeatMode?.let { prefs[Keys.REPEAT_MODE] = RepeatModeState.fromInt(it).value }
                }
                if (prefs[Keys.REMEMBER_BT_VOLUME] == null) {
                    rememberBluetoothVolume?.let { prefs[Keys.REMEMBER_BT_VOLUME] = it }
                }
                if (prefs[Keys.PAUSE_ON_DISCONNECT] == null) {
                    pauseOnHeadsetDisconnect?.let { prefs[Keys.PAUSE_ON_DISCONNECT] = it }
                }
            }

            if (cloudRecentSearches.isNotEmpty()) {
                val localRecent = prefs[Keys.RECENT_SEARCHES]
                    .orEmpty()
                    .split("\n")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                val merged = (localRecent + cloudRecentSearches.map { it.replace("\n", " ").trim() })
                    .filter { it.length >= 2 }
                    .distinctBy { it.lowercase() }
                    .take(MAX_RECENT_SEARCHES)
                prefs[Keys.RECENT_SEARCHES] = merged.joinToString("\n")
            }

            if (selectedTasteArtists.isNotEmpty()) {
                val localArtists = prefs[Keys.SELECTED_ONBOARDING_ARTISTS]
                    .orEmpty()
                    .split("\n")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                val mergedArtists = (localArtists + selectedTasteArtists.map { it.replace("\n", " ").trim() })
                    .filter { it.isNotEmpty() }
                    .distinctBy { it.lowercase() }
                    .take(48)
                if (mergedArtists.isNotEmpty()) {
                    prefs[Keys.SELECTED_ONBOARDING_ARTISTS] = mergedArtists.joinToString("\n")
                }
            }

            if (hasCompletedOnboarding == true || selectedTasteArtists.isNotEmpty()) {
                prefs[Keys.HAS_COMPLETED_ARTIST_ONBOARDING] = true
            }

            val incomingThemes = decodeCustomThemes(customThemesJson.orEmpty())
            val localThemes = decodeCustomThemes(prefs[Keys.CUSTOM_THEMES_JSON].orEmpty())
            if (canAdoptCloudTheme) {
                val mergedThemes = when {
                    customThemesJson != null && (adoptScalars || cloudThemeIsStrictlyNewer) -> {
                        val byId = LinkedHashMap<String, CustomThemePreset>()
                        incomingThemes.forEach { byId[it.id] = it }
                        if (!adoptScalars) {
                            localThemes.forEach { local ->
                                if (!byId.containsKey(local.id)) {
                                    byId[local.id] = local
                                }
                            }
                        }
                        byId.values.take(MAX_CUSTOM_THEMES)
                    }
                    incomingThemes.isNotEmpty() -> {
                        val byId = LinkedHashMap<String, CustomThemePreset>()
                        localThemes.forEach { byId[it.id] = it }
                        incomingThemes.forEach { incoming ->
                            if (!byId.containsKey(incoming.id)) {
                                byId[incoming.id] = incoming
                            }
                        }
                        byId.values.take(MAX_CUSTOM_THEMES)
                    }
                    else -> localThemes
                }
                if (customThemesJson != null) {
                    prefs[Keys.CUSTOM_THEMES_JSON] = encodeCustomThemes(mergedThemes)
                }
                val cleanedActiveTheme = activeCustomThemeId?.trim()?.takeIf { it.isNotBlank() }
                if (cleanedActiveTheme != null && mergedThemes.any { it.id == cleanedActiveTheme }) {
                    prefs[Keys.ACTIVE_CUSTOM_THEME_ID] = cleanedActiveTheme
                } else if (activeCustomThemeId != null) {
                    // Cloud explicitly cleared the custom theme (switched back to a built-in theme)
                    prefs.remove(Keys.ACTIVE_CUSTOM_THEME_ID)
                }
                if (cloudProfileUpdatedAtMs > 0L) {
                    prefs[Keys.THEME_UPDATED_AT_MS] = maxOf(localThemeUpdatedAtMs, cloudProfileUpdatedAtMs)
                }
            } else if (localThemeUpdatedAtMs == 0L && incomingThemes.isNotEmpty() && localThemes.isEmpty()) {
                // Only import saved custom presets onto a device with none, without changing active theme
                prefs[Keys.CUSTOM_THEMES_JSON] = encodeCustomThemes(incomingThemes.take(MAX_CUSTOM_THEMES))
            }

            val incomingVolumes = decodeDeviceVolumes(deviceVolumesJson.orEmpty())
            if (incomingVolumes.isNotEmpty()) {
                val localVolumes = decodeDeviceVolumes(prefs[Keys.DEVICE_VOLUMES_JSON].orEmpty())
                val mergedVolumes = LinkedHashMap<String, Int>()
                mergedVolumes.putAll(incomingVolumes)
                if (!adoptScalars) {
                    mergedVolumes.putAll(localVolumes)
                }
                prefs[Keys.DEVICE_VOLUMES_JSON] = encodeDeviceVolumes(mergedVolumes)
            }

            val incomingSession = decodeSavedSession(lastPlaybackSessionJson.orEmpty())
            if (incomingSession != null) {
                val localSession = decodeSavedSession(prefs[Keys.SAVED_PLAYBACK_SESSION].orEmpty())
                val shouldAdoptSession = localSession == null ||
                    (adoptScalars && incomingSession.savedAtMs >= localSession.savedAtMs) ||
                    incomingSession.savedAtMs > localSession.savedAtMs
                if (shouldAdoptSession) {
                    prefs[Keys.SAVED_PLAYBACK_SESSION] = encodeSavedSession(incomingSession)
                    prefs[Keys.LAST_TRACK_ID] = incomingSession.currentTrack.id
                    prefs[Keys.LAST_POSITION_MS] = incomingSession.positionMs.coerceAtLeast(0L)
                }
            }
        }
    }

    companion object {
        private const val MAX_RECENT_SEARCHES = 15
        private const val MAX_CUSTOM_THEMES = 24

        fun encodeCustomThemes(themes: List<CustomThemePreset>): String {
            val arr = JSONArray()
            themes.forEach { t ->
                arr.put(
                    JSONObject().apply {
                        put("id", t.id)
                        put("name", t.name)
                        put("base", t.baseCanvas.id)
                        put("accent", t.accentArgb)
                        put("tint", t.surfaceTintStrength.toDouble())
                        put("createdAt", t.createdAtMs)
                    }
                )
            }
            return arr.toString()
        }

        fun decodeCustomThemes(raw: String): List<CustomThemePreset> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                        val name = obj.optString("name").takeIf { it.isNotBlank() } ?: "Custom Theme"
                        add(
                            CustomThemePreset(
                                id = id,
                                name = name,
                                baseCanvas = ThemeBaseCanvas.fromId(obj.optString("base")),
                                accentArgb = obj.optLong("accent", 0xFFFF663DL),
                                surfaceTintStrength = obj.optDouble("tint", 0.24).toFloat().coerceIn(0f, 1f),
                                createdAtMs = obj.optLong("createdAt", 0L)
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun encodeDeviceVolumes(map: Map<String, Int>): String {
            val obj = JSONObject()
            map.entries.take(40).forEach { (k, v) -> obj.put(k, v.coerceIn(0, 100)) }
            return obj.toString()
        }

        fun decodeDeviceVolumes(raw: String): Map<String, Int> {
            if (raw.isBlank()) return emptyMap()
            return runCatching {
                val obj = JSONObject(raw)
                val out = mutableMapOf<String, Int>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    out[key] = obj.optInt(key, 60).coerceIn(0, 100)
                }
                out
            }.getOrDefault(emptyMap())
        }

        private fun encodeTrackSnapshot(track: SavedTrackSnapshot): JSONObject = JSONObject().apply {
            put("id", track.id)
            put("title", track.title)
            put("artist", track.artist)
            put("album", track.album)
            put("genre", track.genre)
            put("releaseYear", track.releaseYear)
            put("durationMs", track.durationMs)
            put("audioUri", track.audioUri)
            if (!track.coverArtPath.isNullOrBlank()) put("coverArtPath", track.coverArtPath)
            put("sourceType", track.sourceType)
            if (!track.spotifyTrackId.isNullOrBlank()) put("spotifyTrackId", track.spotifyTrackId)
            if (!track.spotifyAlbumId.isNullOrBlank()) put("spotifyAlbumId", track.spotifyAlbumId)
            if (!track.spotifyArtistId.isNullOrBlank()) put("spotifyArtistId", track.spotifyArtistId)
        }

        private fun decodeTrackSnapshot(obj: JSONObject?): SavedTrackSnapshot? {
            obj ?: return null
            val title = obj.optString("title").trim()
            if (title.isBlank()) return null
            return SavedTrackSnapshot(
                id = obj.optLong("id", 0L),
                title = title,
                artist = obj.optString("artist", "Unknown Artist"),
                album = obj.optString("album", ""),
                genre = obj.optString("genre", ""),
                releaseYear = obj.optString("releaseYear", ""),
                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                audioUri = obj.optString("audioUri", ""),
                coverArtPath = obj.optString("coverArtPath").takeIf { it.isNotBlank() },
                sourceType = obj.optString("sourceType", TrackSourceType.LOCAL_IMPORT),
                spotifyTrackId = obj.optString("spotifyTrackId").takeIf { it.isNotBlank() },
                spotifyAlbumId = obj.optString("spotifyAlbumId").takeIf { it.isNotBlank() },
                spotifyArtistId = obj.optString("spotifyArtistId").takeIf { it.isNotBlank() }
            )
        }

        fun encodeSavedSession(session: SavedPlaybackSession): String {
            val queueArr = JSONArray()
            session.queueSnapshots.take(40).forEach { queueArr.put(encodeTrackSnapshot(it)) }
            return JSONObject().apply {
                put("current", encodeTrackSnapshot(session.currentTrack))
                put("positionMs", session.positionMs.coerceAtLeast(0L))
                put("queue", queueArr)
                put("queueIndex", session.queueIndex.coerceAtLeast(0))
                put("savedAtMs", session.savedAtMs)
            }.toString()
        }

        fun decodeSavedSession(raw: String): SavedPlaybackSession? {
            if (raw.isBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val current = decodeTrackSnapshot(obj.optJSONObject("current")) ?: return null
                val queueArr = obj.optJSONArray("queue")
                val queue = if (queueArr != null) {
                    buildList(queueArr.length()) {
                        for (i in 0 until queueArr.length()) {
                            decodeTrackSnapshot(queueArr.optJSONObject(i))?.let(::add)
                        }
                    }
                } else {
                    listOf(current)
                }
                SavedPlaybackSession(
                    currentTrack = current,
                    positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                    queueSnapshots = queue.ifEmpty { listOf(current) },
                    queueIndex = obj.optInt("queueIndex", 0).coerceIn(0, (queue.size - 1).coerceAtLeast(0)),
                    savedAtMs = obj.optLong("savedAtMs", 0L)
                )
            }.getOrNull()
        }

        private const val MAX_RECENT_STREAMED_TRACKS = 12

        fun encodeRecentStreamedTracks(tracks: List<RecentStreamedTrack>): String {
            val arr = JSONArray()
            tracks.take(MAX_RECENT_STREAMED_TRACKS).forEach { track ->
                arr.put(
                    JSONObject().apply {
                        put("id", track.id)
                        put("title", track.title)
                        put("artists", track.artists)
                        put("albumName", track.albumName)
                        put("releaseYear", track.releaseYear)
                        put("durationMs", track.durationMs)
                        if (!track.coverUrl.isNullOrBlank()) put("coverUrl", track.coverUrl)
                        put("trackUrl", track.trackUrl)
                        put("playedAtMs", track.playedAtMs)
                    }
                )
            }
            return arr.toString()
        }

        fun decodeRecentStreamedTracks(raw: String): List<RecentStreamedTrack> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val title = obj.optString("title").trim()
                        if (title.isBlank()) continue
                        add(
                            RecentStreamedTrack(
                                id = obj.optString("id", "").ifBlank { "${title.lowercase()}|$i" },
                                title = title,
                                artists = obj.optString("artists", "Unknown Artist"),
                                albumName = obj.optString("albumName", ""),
                                releaseYear = obj.optString("releaseYear", ""),
                                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                                coverUrl = obj.optString("coverUrl").takeIf { it.isNotBlank() },
                                trackUrl = obj.optString("trackUrl", ""),
                                playedAtMs = obj.optLong("playedAtMs", 0L)
                            )
                        )
                    }
                }.take(MAX_RECENT_STREAMED_TRACKS)
            }.getOrDefault(emptyList())
        }
    }
}
