package com.example.playback

import android.content.ComponentName
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.palette.graphics.Palette
import com.example.data.MusicRepository
import com.example.data.local.PlaybackPreferences
import com.example.data.local.RepeatModeState
import com.example.data.local.TrackEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PlaybackUiState(
    val currentTrack: TrackEntity? = null,
    val queue: List<TrackEntity> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerRemainingMs: Long? = null,
    val accentColorArgb: Int = DEFAULT_ACCENT_ARGB,
    val errorMessage: String? = null
) {
    companion object {
        const val DEFAULT_ACCENT_ARGB: Int = 0xFF1ED760.toInt()
    }
}

class PlaybackController(
    private val context: Context,
    private val repository: MusicRepository,
    private val preferences: PlaybackPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var mediaController: MediaController? = null
    private var positionTickerJob: Job? = null
    private var sleepTimerJob: Job? = null

    private val queueTracks = mutableListOf<TrackEntity>()

    private val _uiState = MutableStateFlow(PlaybackUiState())
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startPositionTicker()
            } else {
                stopPositionTicker()
                persistCurrentPosition()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val controller = mediaController
            val duration = controller?.duration?.takeIf { it > 0L }
                ?: _uiState.value.currentTrack?.durationMs ?: 0L
            _uiState.update {
                it.copy(
                    isBuffering = buffering,
                    durationMs = duration,
                    positionMs = controller?.currentPosition?.coerceAtLeast(0L) ?: it.positionMs
                )
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncCurrentTrackFromPlayer(recordPlay = true)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _uiState.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            val mapped = repeatMode.toRepeatModeState()
            _uiState.update { it.copy(repeatMode = mapped) }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Playback error: ${error.message}", error)
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "Could not play audio file: ${error.localizedMessage ?: "Unsupported or missing file"}"
                )
            }
        }
    }

    init {
        scope.launch {
            connectToService()
        }
    }

    private suspend fun connectToService(): MediaController? {
        mediaController?.let { return it }
        return try {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val controller = MediaController.Builder(context, token).buildAsync().await()
            mediaController = controller
            controller.addListener(playerListener)

            val savedSettings = preferences.settingsFlow.first()
            controller.shuffleModeEnabled = savedSettings.shuffleEnabled
            controller.repeatMode = savedSettings.repeatMode.toPlayerRepeatMode()
            controller.setPlaybackSpeed(savedSettings.playbackSpeed)

            _uiState.update {
                it.copy(
                    shuffleEnabled = controller.shuffleModeEnabled,
                    repeatMode = controller.repeatMode.toRepeatModeState(),
                    playbackSpeed = savedSettings.playbackSpeed,
                    isPlaying = controller.isPlaying
                )
            }
            if (controller.mediaItemCount > 0) {
                syncCurrentTrackFromPlayer(recordPlay = false)
                if (controller.isPlaying) startPositionTicker()
            }
            controller
        } catch (e: Exception) {
            Log.e(TAG, "Failed connecting to PlaybackService: ${e.message}", e)
            null
        }
    }

    fun playTracks(
        tracks: List<TrackEntity>,
        startIndex: Int = 0,
        shuffle: Boolean? = null
    ) {
        if (tracks.isEmpty()) return
        scope.launch {
            val controller = connectToService() ?: return@launch
            val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)

            queueTracks.clear()
            queueTracks.addAll(tracks)

            val mediaItems = withContext(Dispatchers.IO) {
                tracks.map { buildMediaItem(it) }
            }

            if (shuffle != null) {
                controller.shuffleModeEnabled = shuffle
                preferences.setShuffleEnabled(shuffle)
            }

            controller.setMediaItems(mediaItems, safeIndex, 0L)
            controller.prepare()
            controller.play()

            val targetTrack = tracks[safeIndex]
            _uiState.update {
                it.copy(
                    queue = queueTracks.toList(),
                    currentIndex = safeIndex,
                    currentTrack = targetTrack,
                    durationMs = targetTrack.durationMs,
                    positionMs = 0L,
                    errorMessage = null
                )
            }
            extractAccentColor(targetTrack.coverArtPath)
            repository.recordPlay(targetTrack.id)
        }
    }

    fun togglePlayPause() {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (controller.mediaItemCount == 0) return@launch
            if (controller.isPlaying) {
                controller.pause()
            } else {
                if (controller.playbackState == Player.STATE_ENDED) {
                    controller.seekTo(0, 0L)
                }
                controller.play()
            }
        }
    }

    fun skipToNext() {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
                controller.play()
            } else if (controller.mediaItemCount > 0) {
                controller.seekTo(0, 0L)
                controller.play()
            }
        }
    }

    fun skipToPrevious() {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (controller.currentPosition > 3500L) {
                controller.seekTo(0L)
            } else if (controller.hasPreviousMediaItem()) {
                controller.seekToPreviousMediaItem()
                controller.play()
            } else {
                controller.seekTo(0L)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        scope.launch {
            val controller = connectToService() ?: return@launch
            val target = positionMs.coerceAtLeast(0L)
            controller.seekTo(target)
            _uiState.update { it.copy(positionMs = target) }
        }
    }

    fun toggleShuffle() {
        scope.launch {
            val controller = connectToService() ?: return@launch
            val next = !controller.shuffleModeEnabled
            controller.shuffleModeEnabled = next
            preferences.setShuffleEnabled(next)
            _uiState.update { it.copy(shuffleEnabled = next) }
        }
    }

    fun cycleRepeatMode() {
        scope.launch {
            val controller = connectToService() ?: return@launch
            val next = _uiState.value.repeatMode.next()
            controller.repeatMode = next.toPlayerRepeatMode()
            preferences.setRepeatMode(next)
            _uiState.update { it.copy(repeatMode = next) }
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        scope.launch {
            val clamped = speed.coerceIn(0.5f, 2.0f)
            val controller = connectToService() ?: return@launch
            controller.setPlaybackSpeed(clamped)
            preferences.setPlaybackSpeed(clamped)
            _uiState.update { it.copy(playbackSpeed = clamped) }
        }
    }

    fun setSleepTimerMinutes(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _uiState.update { it.copy(sleepTimerRemainingMs = null) }
            return
        }
        val totalMs = minutes * 60_000L
        _uiState.update { it.copy(sleepTimerRemainingMs = totalMs) }
        sleepTimerJob = scope.launch {
            var remaining = totalMs
            while (remaining > 0L && isActive) {
                delay(1000L)
                remaining = (remaining - 1000L).coerceAtLeast(0L)
                _uiState.update { it.copy(sleepTimerRemainingMs = remaining) }
            }
            if (isActive) {
                mediaController?.pause()
                _uiState.update { it.copy(sleepTimerRemainingMs = null) }
            }
        }
    }

    fun playNextInQueue(track: TrackEntity) {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (controller.mediaItemCount == 0) {
                playTracks(listOf(track), 0)
                return@launch
            }
            val insertIndex = (controller.currentMediaItemIndex + 1).coerceAtMost(queueTracks.size)
            val item = withContext(Dispatchers.IO) { buildMediaItem(track) }
            queueTracks.add(insertIndex, track)
            controller.addMediaItem(insertIndex, item)
            _uiState.update { it.copy(queue = queueTracks.toList()) }
        }
    }

    fun addToQueue(track: TrackEntity) {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (controller.mediaItemCount == 0) {
                playTracks(listOf(track), 0)
                return@launch
            }
            val item = withContext(Dispatchers.IO) { buildMediaItem(track) }
            queueTracks.add(track)
            controller.addMediaItem(item)
            _uiState.update { it.copy(queue = queueTracks.toList()) }
        }
    }

    fun jumpToQueueIndex(index: Int) {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (index in queueTracks.indices && index < controller.mediaItemCount) {
                controller.seekTo(index, 0L)
                controller.play()
                syncCurrentTrackFromPlayer(recordPlay = true)
            }
        }
    }

    fun removeFromQueue(index: Int) {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (index !in queueTracks.indices || index >= controller.mediaItemCount) return@launch
            queueTracks.removeAt(index)
            controller.removeMediaItem(index)
            syncCurrentTrackFromPlayer(recordPlay = false)
            _uiState.update { it.copy(queue = queueTracks.toList()) }
        }
    }

    fun onTrackUpdated(updated: TrackEntity) {
        scope.launch {
            val controller = mediaController
            var changedCurrent = false
            for (i in queueTracks.indices) {
                if (queueTracks[i].id == updated.id) {
                    queueTracks[i] = updated
                    if (controller != null && i < controller.mediaItemCount) {
                        val item = withContext(Dispatchers.IO) { buildMediaItem(updated) }
                        controller.replaceMediaItem(i, item)
                    }
                    if (_uiState.value.currentTrack?.id == updated.id) {
                        changedCurrent = true
                    }
                }
            }
            _uiState.update { state ->
                state.copy(
                    queue = queueTracks.toList(),
                    currentTrack = if (changedCurrent) updated else state.currentTrack
                )
            }
            if (changedCurrent) {
                extractAccentColor(updated.coverArtPath)
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun syncCurrentTrackFromPlayer(recordPlay: Boolean) {
        val controller = mediaController ?: return
        val index = controller.currentMediaItemIndex
        val current = queueTracks.getOrNull(index)
        val duration = controller.duration.takeIf { it > 0L } ?: current?.durationMs ?: 0L
        _uiState.update {
            it.copy(
                currentIndex = index,
                currentTrack = current,
                queue = queueTracks.toList(),
                durationMs = duration,
                positionMs = controller.currentPosition.coerceAtLeast(0L)
            )
        }
        if (current != null) {
            extractAccentColor(current.coverArtPath)
            if (recordPlay) {
                scope.launch { repository.recordPlay(current.id) }
            }
        }
    }

    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive) {
                val controller = mediaController
                if (controller != null && controller.isPlaying) {
                    val pos = controller.currentPosition.coerceAtLeast(0L)
                    val dur = controller.duration.takeIf { it > 0L }
                        ?: _uiState.value.currentTrack?.durationMs ?: 0L
                    _uiState.update { it.copy(positionMs = pos, durationMs = dur) }
                }
                delay(400L)
            }
        }
    }

    private fun stopPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = null
    }

    private fun persistCurrentPosition() {
        val current = _uiState.value.currentTrack ?: return
        val pos = mediaController?.currentPosition ?: _uiState.value.positionMs
        scope.launch {
            preferences.saveLastPlayed(current.id, pos)
        }
    }

    private fun buildMediaItem(track: TrackEntity): MediaItem {
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album.ifBlank { null })

        val coverPath = track.coverArtPath
        if (!coverPath.isNullOrBlank()) {
            val file = File(coverPath)
            if (file.exists()) {
                runCatching {
                    val bytes = file.readBytes()
                    if (bytes.isNotEmpty()) {
                        metadataBuilder.setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    }
                    metadataBuilder.setArtworkUri(Uri.fromFile(file))
                }
            }
        }

        return MediaItem.Builder()
            .setMediaId(track.id.toString())
            .setUri(Uri.parse(track.audioUri))
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun extractAccentColor(coverArtPath: String?) {
        scope.launch(Dispatchers.IO) {
            val extracted = if (!coverArtPath.isNullOrBlank() && File(coverArtPath).exists()) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    val bmp = BitmapFactory.decodeFile(coverArtPath, opts)
                    if (bmp != null) {
                        val palette = Palette.from(bmp).generate()
                        bmp.recycle()
                        palette.getVibrantColor(
                            palette.getMutedColor(
                                palette.getDominantColor(PlaybackUiState.DEFAULT_ACCENT_ARGB)
                            )
                        )
                    } else {
                        PlaybackUiState.DEFAULT_ACCENT_ARGB
                    }
                }.getOrDefault(PlaybackUiState.DEFAULT_ACCENT_ARGB)
            } else {
                PlaybackUiState.DEFAULT_ACCENT_ARGB
            }
            _uiState.update { it.copy(accentColorArgb = extracted) }
        }
    }

    private fun RepeatModeState.toPlayerRepeatMode(): Int = when (this) {
        RepeatModeState.OFF -> Player.REPEAT_MODE_OFF
        RepeatModeState.ALL -> Player.REPEAT_MODE_ALL
        RepeatModeState.ONE -> Player.REPEAT_MODE_ONE
    }

    private fun Int.toRepeatModeState(): RepeatModeState = when (this) {
        Player.REPEAT_MODE_ALL -> RepeatModeState.ALL
        Player.REPEAT_MODE_ONE -> RepeatModeState.ONE
        else -> RepeatModeState.OFF
    }

    companion object {
        private const val TAG = "PlaybackController"
    }
}
