package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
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
    SYSTEM(2);

    companion object {
        fun fromInt(value: Int): AppThemeMode = entries.firstOrNull { it.value == value } ?: LIGHT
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
    val crossfadeSeconds: Int = 0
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
    }

    val settingsFlow: Flow<PlaybackSettings> = context.playbackDataStore.data.map { prefs ->
        PlaybackSettings(
            shuffleEnabled = prefs[Keys.SHUFFLE_ENABLED] ?: false,
            repeatMode = RepeatModeState.fromInt(prefs[Keys.REPEAT_MODE] ?: 0),
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            lastTrackId = prefs[Keys.LAST_TRACK_ID] ?: -1L,
            lastPositionMs = prefs[Keys.LAST_POSITION_MS] ?: 0L,
            themeMode = AppThemeMode.fromInt(prefs[Keys.THEME_MODE] ?: AppThemeMode.LIGHT.value),
            gaplessPlayback = prefs[Keys.GAPLESS_PLAYBACK] ?: true,
            crossfadeSeconds = (prefs[Keys.CROSSFADE_SECONDS] ?: 0).coerceIn(0, 12)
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
}
