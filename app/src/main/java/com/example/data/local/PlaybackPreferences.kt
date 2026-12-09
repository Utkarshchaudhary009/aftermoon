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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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

enum class AutoDownloadMode(val value: Int, val label: String) {
    ALWAYS(0, "Always"),
    WIFI_ONLY(1, "Wi-Fi Only"),
    OFF(2, "Off");

    companion object {
        fun fromInt(value: Int): AutoDownloadMode =
            entries.firstOrNull { it.value == value } ?: ALWAYS
    }
}

data class PlaybackSettings(
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val playbackSpeed: Float = 1.0f,
    val lastTrackId: Long = -1L,
    val lastPositionMs: Long = 0L,
    val themeMode: AppThemeMode = AppThemeMode.LIGHT,
    val gaplessPlayback: Boolean = true,
    val crossfadeSeconds: Int = 0,
    val filterLocalRecordings: Boolean = true,
    val minTrackDurationSeconds: Int = 30,
    val recentSearches: List<String> = emptyList(),
    val autoDownloadMode: AutoDownloadMode = AutoDownloadMode.ALWAYS,
    val recommendationApiBaseUrl: String = "",
    val githubUpdateRepo: String = "",
    val autoCheckAppUpdates: Boolean = true,
    val selectedOnboardingArtists: List<String> = emptyList(),
    val hasCompletedArtistOnboarding: Boolean = false
)

class PlaybackPreferences(private val context: Context) {

    private object Keys {
        val SHUFFLE_ENABLED = booleanPreferencesKey("shuffle_enabled")
        val REPEAT_MODE = intPreferencesKey("repeat_mode")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val LAST_TRACK_ID = longPreferencesKey("last_track_id")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val THEME_MODE = intPreferencesKey("theme_mode")
        val GAPLESS_PLAYBACK = booleanPreferencesKey("gapless_playback")
        val CROSSFADE_SECONDS = intPreferencesKey("crossfade_seconds")
        val FILTER_LOCAL_RECORDINGS = booleanPreferencesKey("filter_local_recordings")
        val MIN_TRACK_DURATION_SECONDS = intPreferencesKey("min_track_duration_seconds")
        val RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        val AUTO_DOWNLOAD_MODE = intPreferencesKey("auto_download_mode")
        val RECOMMENDATION_API_BASE_URL = stringPreferencesKey("recommendation_api_base_url")
        val GITHUB_UPDATE_REPO = stringPreferencesKey("github_update_repo")
        val AUTO_CHECK_APP_UPDATES = booleanPreferencesKey("auto_check_app_updates")
        val SELECTED_ONBOARDING_ARTISTS = stringPreferencesKey("selected_onboarding_artists")
        val HAS_COMPLETED_ARTIST_ONBOARDING = booleanPreferencesKey("has_completed_artist_onboarding")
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
        PlaybackSettings(
            shuffleEnabled = prefs[Keys.SHUFFLE_ENABLED] ?: false,
            repeatMode = RepeatModeState.fromInt(prefs[Keys.REPEAT_MODE] ?: 0),
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            lastTrackId = prefs[Keys.LAST_TRACK_ID] ?: -1L,
            lastPositionMs = prefs[Keys.LAST_POSITION_MS] ?: 0L,
            themeMode = AppThemeMode.fromInt(prefs[Keys.THEME_MODE] ?: AppThemeMode.LIGHT.value),
            gaplessPlayback = prefs[Keys.GAPLESS_PLAYBACK] ?: true,
            crossfadeSeconds = (prefs[Keys.CROSSFADE_SECONDS] ?: 0).coerceIn(0, 12),
            filterLocalRecordings = prefs[Keys.FILTER_LOCAL_RECORDINGS] ?: true,
            minTrackDurationSeconds = (prefs[Keys.MIN_TRACK_DURATION_SECONDS] ?: 30).coerceIn(0, 120),
            recentSearches = parsedRecent,
            autoDownloadMode = AutoDownloadMode.fromInt(
                prefs[Keys.AUTO_DOWNLOAD_MODE] ?: AutoDownloadMode.ALWAYS.value
            ),
            recommendationApiBaseUrl = prefs[Keys.RECOMMENDATION_API_BASE_URL].orEmpty().trim(),
            githubUpdateRepo = prefs[Keys.GITHUB_UPDATE_REPO].orEmpty().trim(),
            autoCheckAppUpdates = prefs[Keys.AUTO_CHECK_APP_UPDATES] ?: true,
            selectedOnboardingArtists = parsedOnboarding,
            hasCompletedArtistOnboarding = prefs[Keys.HAS_COMPLETED_ARTIST_ONBOARDING] ?: false
        )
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

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.playbackDataStore.edit { it[Keys.THEME_MODE] = mode.value }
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
        themeMode: Int?,
        playbackSpeed: Float?,
        gaplessPlayback: Boolean?,
        crossfadeSeconds: Int?,
        shuffleEnabled: Boolean?,
        repeatMode: Int?,
        cloudRecentSearches: List<String>
    ) {
        context.playbackDataStore.edit { prefs ->
            themeMode?.let { prefs[Keys.THEME_MODE] = AppThemeMode.fromInt(it).value }
            playbackSpeed?.let { prefs[Keys.PLAYBACK_SPEED] = it.coerceIn(0.5f, 2.0f) }
            gaplessPlayback?.let { prefs[Keys.GAPLESS_PLAYBACK] = it }
            crossfadeSeconds?.let { prefs[Keys.CROSSFADE_SECONDS] = it.coerceIn(0, 12) }
            shuffleEnabled?.let { prefs[Keys.SHUFFLE_ENABLED] = it }
            repeatMode?.let { prefs[Keys.REPEAT_MODE] = RepeatModeState.fromInt(it).value }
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
        }
    }

    companion object {
        private const val MAX_RECENT_SEARCHES = 15
    }
}
