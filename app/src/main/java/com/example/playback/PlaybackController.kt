package com.example.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.data.MusicRepository
import com.example.data.local.ListeningEventEntity
import com.example.data.local.PlaybackPreferences
import com.example.data.local.RepeatModeState
import com.example.data.local.SavedPlaybackSession
import com.example.data.local.SavedTrackSnapshot
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import java.util.Calendar
import java.util.UUID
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
import androidx.compose.runtime.Immutable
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
    val isSmartShuffleActive: Boolean = false,
    val activeSmartShufflePlaylistId: Long? = null,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val playbackSpeed: Float = 1.0f,
    val gaplessPlayback: Boolean = true,
    val crossfadeSeconds: Int = 0,
    val sleepTimerRemainingMs: Long? = null,
    val sleepTimerTotalMs: Long? = null,
    val sleepTimerEndOfTrack: Boolean = false,
    val isPendingColdResume: Boolean = false,
    val savedSessionForResume: SavedPlaybackSession? = null,
    val accentColorArgb: Int = DEFAULT_ACCENT_ARGB,
    val errorMessage: String? = null
) {
    companion object {
        const val DEFAULT_ACCENT_ARGB: Int = 0xFF1ED760.toInt()
    }
}

/**
 * Lightweight, position-free projection of the currently playing track.
 * Passed to scrollable lists and horizontal shelves so 250ms [PlaybackUiState.positionMs]
 * progress ticks never trigger recompositions while scrolling.
 */
@Immutable
data class ActiveTrackStatus(
    val currentTrackId: Long? = null,
    val currentSpotifyTrackId: String? = null,
    val currentTitle: String? = null,
    val currentArtist: String? = null,
    val isOnlineStream: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isSmartShuffleActive: Boolean = false,
    val activeSmartShufflePlaylistId: Long? = null
) {
    fun matchesLocalTrack(trackId: Long): Boolean = currentTrackId == trackId

    fun matchesOnlineTrack(trackId: String, title: String, artists: String): Boolean {
        if (!isOnlineStream) return false
        return currentSpotifyTrackId == trackId ||
            (currentTitle != null &&
                currentArtist != null &&
                currentTitle.equals(title, ignoreCase = true) &&
                currentArtist.equals(artists, ignoreCase = true))
    }
}

fun PlaybackUiState.toActiveTrackStatus(): ActiveTrackStatus {
    val track = currentTrack
    return ActiveTrackStatus(
        currentTrackId = track?.id,
        currentSpotifyTrackId = track?.spotifyTrackId,
        currentTitle = track?.title,
        currentArtist = track?.artist,
        isOnlineStream = track?.sourceType == TrackSourceType.ONLINE_STREAM,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isSmartShuffleActive = isSmartShuffleActive,
        activeSmartShufflePlaylistId = activeSmartShufflePlaylistId
    )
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
    private var crossfadeFadeInJob: Job? = null
    private var interTrackGapJob: Job? = null
    private var codecRecoveryJob: Job? = null
    private var playTracksJob: Job? = null
    private var codecRecoveryAttempts: Int = 0
    private var crossfadeTriggeredIndex: Int = -1

    // Deterministic session telemetry (unique sessionKey prevents duplicate flushes or double play counts)
    private var activeSessionTrack: TrackEntity? = null
    private var activeSessionKey: String? = null
    private var activeSessionPlayRecorded: Boolean = false
    private var activeSessionStartedAtMs: Long = 0L
    private var activeSessionAccumulatedMs: Long = 0L
    private var lastPlayingTickAtMs: Long = 0L
    private var activeSessionContext: String = "library"

    private val queueTracks = mutableListOf<TrackEntity>()
    private var lastSessionCheckpointAtMs: Long = 0L

    /** Invoked when the user presses Play on a cold-resumed online stream whose URL may have expired. */
    var onResumeOnlineSessionRequested: ((SavedPlaybackSession) -> Unit)? = null

    private val _uiState = MutableStateFlow(PlaybackUiState())
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    fun setPlaybackSourceContext(sourceContext: String) {
        activeSessionContext = sourceContext.trim().ifBlank { "library" }.take(32)
    }

    private fun startNewSession(track: TrackEntity?, isCurrentlyPlaying: Boolean) {
        activeSessionTrack = track
        activeSessionKey = track?.let { "${it.id}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}" }
        activeSessionPlayRecorded = false
        activeSessionStartedAtMs = if (track != null) System.currentTimeMillis() else 0L
        activeSessionAccumulatedMs = 0L
        lastPlayingTickAtMs = if (track != null && isCurrentlyPlaying) System.currentTimeMillis() else 0L
        if (track != null && isCurrentlyPlaying) {
            recordPlayOnceForActiveSession(track)
        }
    }

    private fun recordPlayOnceForActiveSession(track: TrackEntity) {
        if (activeSessionPlayRecorded) return
        activeSessionPlayRecorded = true
        if (track.id > 0L) {
            scope.launch { runCatching { repository.recordPlay(track.id) } }
        }
    }

    private fun pauseSessionClock() {
        if (lastPlayingTickAtMs > 0L) {
            val delta = (System.currentTimeMillis() - lastPlayingTickAtMs).coerceIn(0L, 3_600_000L)
            activeSessionAccumulatedMs += delta
            lastPlayingTickAtMs = 0L
        }
    }

    /**
     * Persists an incremental checkpoint of the active session (e.g. on pause or error) using the
     * same [activeSessionKey] so process death does not discard listening time, while resuming
     * updates the exact same row without double-counting.
     */
    private fun persistActiveSessionSnapshot(isPlaybackError: Boolean = false) {
        pauseSessionClock()
        val prev = activeSessionTrack ?: return
        val sessionKey = activeSessionKey ?: return
        val listenedMs = activeSessionAccumulatedMs
        if (listenedMs < 3_000L) return

        val dur = prev.durationMs.coerceAtLeast(0L)
        val startedAt = activeSessionStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val wasCompleted = !isPlaybackError &&
            ((dur > 0L && listenedMs >= (dur * 0.60).toLong()) || listenedMs >= 45_000L)
        val event = buildListeningEvent(
            track = prev,
            sessionKey = sessionKey,
            startedAt = startedAt,
            listenedMs = listenedMs,
            durationMs = dur,
            wasCompleted = wasCompleted,
            wasSkipped = false,
            sourceContext = activeSessionContext
        )
        scope.launch {
            runCatching { repository.recordListeningEvent(event) }
        }
    }

    private fun flushActiveListeningSession(
        transitionReason: Int,
        nextTrack: TrackEntity?
    ) {
        pauseSessionClock()
        val prev = activeSessionTrack
        val sessionKey = activeSessionKey
        val listenedMs = activeSessionAccumulatedMs
        val startedAt = activeSessionStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val sourceCtx = activeSessionContext

        val isRepeatSameTrack = transitionReason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        val isAutoFinish = transitionReason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || isRepeatSameTrack
        val isManualTransition = !isAutoFinish

        if (prev != null && sessionKey != null && (prev.id != nextTrack?.id || isRepeatSameTrack) && listenedMs >= 1_500L) {
            val dur = prev.durationMs.coerceAtLeast(0L)
            val wasCompleted = isAutoFinish ||
                (dur > 0L && listenedMs >= (dur * 0.60).toLong()) ||
                listenedMs >= 45_000L
            val wasSkipped = isManualTransition && !wasCompleted && listenedMs < 25_000L
            val event = buildListeningEvent(
                track = prev,
                sessionKey = sessionKey,
                startedAt = startedAt,
                listenedMs = listenedMs,
                durationMs = dur,
                wasCompleted = wasCompleted,
                wasSkipped = wasSkipped,
                sourceContext = sourceCtx
            )
            scope.launch {
                runCatching { repository.recordListeningEvent(event) }
            }
        }

        if (nextTrack != null && (nextTrack.id != prev?.id || isRepeatSameTrack)) {
            startNewSession(nextTrack, isCurrentlyPlaying = mediaController?.isPlaying == true)
        } else if (nextTrack == null) {
            startNewSession(null, isCurrentlyPlaying = false)
        }
    }


    private fun buildListeningEvent(
        track: TrackEntity,
        sessionKey: String,
        startedAt: Long,
        listenedMs: Long,
        durationMs: Long,
        wasCompleted: Boolean,
        wasSkipped: Boolean,
        sourceContext: String
    ): ListeningEventEntity {
        val cal = Calendar.getInstance().apply { timeInMillis = startedAt }
        return ListeningEventEntity(
            trackId = track.id,
            title = track.title,
            artist = track.artist,
            album = track.album,
            genre = track.genre,
            spotifyTrackId = track.spotifyTrackId,
            sessionKey = sessionKey,
            startedAt = startedAt,
            hourOfDay = cal.get(Calendar.HOUR_OF_DAY),
            dayOfWeek = cal.get(Calendar.DAY_OF_WEEK),
            listenedMs = listenedMs,
            trackDurationMs = durationMs,
            wasCompleted = wasCompleted,
            wasSkipped = wasSkipped,
            sourceContext = sourceContext
        )
    }

    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                codecRecoveryJob?.cancel()
                codecRecoveryJob = null
                interTrackGapJob?.cancel()
                interTrackGapJob = null
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                val current = _uiState.value.currentTrack
                if (activeSessionTrack == null || (current != null && activeSessionTrack?.id != current.id)) {
                    startNewSession(current, isCurrentlyPlaying = true)
                } else {
                    if (lastPlayingTickAtMs == 0L) {
                        lastPlayingTickAtMs = System.currentTimeMillis()
                    }
                    activeSessionTrack?.let { recordPlayOnceForActiveSession(it) }
                }
                startPositionTicker()
            } else {
                persistActiveSessionSnapshot(isPlaybackError = false)
                stopPositionTicker()
                persistCurrentPosition(force = true)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                codecRecoveryAttempts = 0
            }
            val buffering = playbackState == Player.STATE_BUFFERING
            val controller = mediaController
            val duration = controller?.duration?.takeIf { it > 0L }
                ?: _uiState.value.currentTrack?.durationMs ?: 0L
            val clearEndOfTrack = playbackState == Player.STATE_ENDED && _uiState.value.sleepTimerEndOfTrack
            _uiState.update {
                it.copy(
                    isBuffering = buffering,
                    durationMs = duration,
                    positionMs = controller?.currentPosition?.coerceAtLeast(0L) ?: it.positionMs,
                    sleepTimerEndOfTrack = if (clearEndOfTrack) false else it.sleepTimerEndOfTrack
                )
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            crossfadeTriggeredIndex = -1
            codecRecoveryAttempts = 0
            val controller = mediaController
            val state = _uiState.value
            val isAutoOrRepeatTransition = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            if (state.sleepTimerEndOfTrack && isAutoOrRepeatTransition) {
                interTrackGapJob?.cancel()
                controller?.pause()
                _uiState.update { it.copy(sleepTimerEndOfTrack = false) }
            } else if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                state.crossfadeSeconds == 0 &&
                !state.gaplessPlayback &&
                controller != null &&
                controller.isPlaying
            ) {
                interTrackGapJob?.cancel()
                interTrackGapJob = scope.launch {
                    controller.pause()
                    delay(550L)
                    if (isActive && mediaController === controller) {
                        controller.play()
                    }
                }
            } else if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                resetAudioTransitionState(controller)
            }
            val nextIdx = controller?.currentMediaItemIndex ?: -1
            val nextTrack = queueTracks.getOrNull(nextIdx)
            flushActiveListeningSession(
                transitionReason = reason,
                nextTrack = nextTrack
            )
            syncCurrentTrackFromPlayer()
            persistCurrentPosition(force = true)
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _uiState.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            val mapped = repeatMode.toRepeatModeState()
            _uiState.update { it.copy(repeatMode = mapped) }
        }

        override fun onPlayerError(error: PlaybackException) {
            val isRecoverableCodecError = error.errorCode in setOf(
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FAILED,
                PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
            ) || generateSequence<Throwable>(error) { it.cause }.any { cause ->
                val msg = cause.message.orEmpty().lowercase()
                msg.contains("reclaimed") ||
                    msg.contains("resource manager") ||
                    msg.contains("mediacodec")
            }

            val controller = mediaController
            val shouldResumePlayback = controller != null &&
                controller.playWhenReady &&
                controller.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
            if (isRecoverableCodecError && controller != null && codecRecoveryAttempts < 2 && controller.mediaItemCount > 0) {
                if (!shouldResumePlayback) {
                    // Android frequently reclaims idle hardware codecs while paused in the background;
                    // never auto-resume a paused track.
                    codecRecoveryJob?.cancel()
                    codecRecoveryJob = null
                    Log.d(TAG, "Ignoring background MediaCodec reclaim while paused")
                    return
                }
                codecRecoveryAttempts++
                val resumeIndex = controller.currentMediaItemIndex.coerceIn(0, controller.mediaItemCount - 1)
                val resumePos = controller.currentPosition.coerceAtLeast(0L)
                Log.w(TAG, "MediaCodec released by resource manager; recovering active playback (attempt $codecRecoveryAttempts)")
                codecRecoveryJob?.cancel()
                codecRecoveryJob = scope.launch {
                    delay(300L)
                    if (isActive &&
                        mediaController === controller &&
                        controller.mediaItemCount > 0 &&
                        controller.playWhenReady &&
                        controller.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                    ) {
                        controller.seekTo(resumeIndex, resumePos)
                        controller.prepare()
                        controller.play()
                    }
                }
                return
            }

            persistActiveSessionSnapshot(isPlaybackError = true)
            Log.e(TAG, "Playback error: ${error.message}", error)
            val isRemote = _uiState.value.currentTrack?.audioUri?.startsWith("http", ignoreCase = true) == true
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = if (isRemote) {
                        "Could not stream track: ${error.localizedMessage ?: "Connection timed out"}"
                    } else {
                        "Could not play audio file: ${error.localizedMessage ?: "Unsupported or missing file"}"
                    }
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
                    gaplessPlayback = savedSettings.gaplessPlayback,
                    crossfadeSeconds = savedSettings.crossfadeSeconds,
                    isPlaying = controller.isPlaying
                )
            }
            if (controller.mediaItemCount > 0) {
                syncCurrentTrackFromPlayer()
                if (controller.isPlaying) startPositionTicker()
            } else {
                restoreColdStartSession()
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
        shuffle: Boolean? = null,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true
    ) {
        if (tracks.isEmpty()) return
        playTracksJob?.cancel()
        playTracksJob = scope.launch {
            val controller = connectToService() ?: return@launch
            val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
            val safePos = startPositionMs.coerceAtLeast(0L)

            queueTracks.clear()
            queueTracks.addAll(tracks)

            val mediaItems = withContext(Dispatchers.IO) {
                tracks.map { buildMediaItem(it) }
            }

            if (shuffle != null) {
                controller.shuffleModeEnabled = shuffle
                preferences.setShuffleEnabled(shuffle)
            }

            resetAudioTransitionState(controller)
            controller.setMediaItems(mediaItems, safeIndex, safePos)
            controller.prepare()
            if (autoPlay) {
                controller.play()
            } else {
                controller.pause()
            }

            val targetTrack = tracks[safeIndex]
            _uiState.update {
                it.copy(
                    queue = queueTracks.toList(),
                    currentIndex = safeIndex,
                    currentTrack = targetTrack,
                    durationMs = targetTrack.durationMs,
                    positionMs = safePos,
                    isPlaying = autoPlay,
                    isSmartShuffleActive = false,
                    activeSmartShufflePlaylistId = null,
                    isPendingColdResume = false,
                    savedSessionForResume = null,
                    errorMessage = null
                )
            }
            persistCurrentPosition(force = true)
        }
    }

    fun setPlaying(playing: Boolean) {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (controller.mediaItemCount == 0) return@launch
            if (playing) {
                if (controller.playbackState == Player.STATE_ENDED) {
                    controller.seekTo(0, 0L)
                }
                if (!controller.playWhenReady) controller.play()
            } else {
                resetAudioTransitionState(controller)
                if (controller.playWhenReady || controller.isPlaying) {
                    controller.pause()
                }
            }
        }
    }

    /**
     * Reorders [tracks] using [SmartShuffler] to prioritize unplayed and least-played songs,
     * then plays the weighted sequence with ExoPlayer's uniform shuffle turned off so the
     * smart priority order is strictly preserved.
     */
    fun playSmartShuffled(
        tracks: List<TrackEntity>,
        playlistId: Long? = null
    ) {
        if (tracks.isEmpty()) return
        playTracksJob?.cancel()
        playTracksJob = scope.launch {
            val controller = connectToService() ?: return@launch
            val smartOrdered = SmartShuffler.shufflePrioritizingLeastPlayed(tracks)

            queueTracks.clear()
            queueTracks.addAll(smartOrdered)

            val mediaItems = withContext(Dispatchers.IO) {
                smartOrdered.map { buildMediaItem(it) }
            }

            controller.shuffleModeEnabled = false
            preferences.setShuffleEnabled(false)

            resetAudioTransitionState(controller)
            controller.setMediaItems(mediaItems, 0, 0L)
            controller.prepare()
            controller.play()

            val firstTrack = smartOrdered.first()
            _uiState.update {
                it.copy(
                    queue = queueTracks.toList(),
                    currentIndex = 0,
                    currentTrack = firstTrack,
                    durationMs = firstTrack.durationMs,
                    positionMs = 0L,
                    shuffleEnabled = false,
                    isSmartShuffleActive = true,
                    activeSmartShufflePlaylistId = playlistId,
                    isPendingColdResume = false,
                    savedSessionForResume = null,
                    errorMessage = null
                )
            }
            persistCurrentPosition(force = true)
        }
    }

    fun togglePlayPause() {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (controller.mediaItemCount == 0) {
                val state = _uiState.value
                val saved = state.savedSessionForResume
                if (state.isPendingColdResume && saved != null) {
                    val resumeSession = saved.copy(positionMs = state.positionMs.coerceAtLeast(0L))
                    if (resumeSession.currentTrack.sourceType == TrackSourceType.ONLINE_STREAM) {
                        val callback = onResumeOnlineSessionRequested
                        if (callback != null) {
                            _uiState.update { it.copy(isBuffering = true, errorMessage = null) }
                            callback(resumeSession)
                            return@launch
                        }
                    }
                    resumeSavedLocalSession(resumeSession)
                }
                return@launch
            }
            // Check playWhenReady (not just isPlaying) so tapping Pause while buffering or
            // audio-focus suppressed genuinely pauses instead of re-arming playback.
            if (controller.playWhenReady || controller.isPlaying) {
                resetAudioTransitionState(controller)
                controller.pause()
            } else {
                if (controller.playbackState == Player.STATE_ENDED) {
                    controller.seekTo(0, 0L)
                }
                if (controller.playbackState == Player.STATE_IDLE) {
                    controller.prepare()
                }
                controller.play()
            }
        }
    }

    private suspend fun restoreColdStartSession() {
        val saved = withContext(Dispatchers.IO) {
            preferences.getSavedPlaybackSessionOnce()
        } ?: return

        val restoredQueue = saved.queueSnapshots.map { it.toTrackEntity() }.ifEmpty {
            listOf(saved.currentTrack.toTrackEntity())
        }
        val safeIdx = saved.queueIndex.coerceIn(0, restoredQueue.lastIndex)
        val currentTrack = restoredQueue.getOrElse(safeIdx) { saved.currentTrack.toTrackEntity() }
        val duration = currentTrack.durationMs.coerceAtLeast(0L)
        val safePos = if (duration > 0L) {
            saved.positionMs.coerceIn(0L, (duration - 1500L).coerceAtLeast(0L))
        } else {
            saved.positionMs.coerceAtLeast(0L)
        }

        queueTracks.clear()
        queueTracks.addAll(restoredQueue)

        _uiState.update { state ->
            if (state.currentTrack != null && !state.isPendingColdResume) {
                state
            } else {
                state.copy(
                    currentTrack = currentTrack,
                    queue = restoredQueue,
                    currentIndex = safeIdx,
                    durationMs = duration,
                    positionMs = safePos,
                    isPlaying = false,
                    isBuffering = false,
                    isPendingColdResume = true,
                    savedSessionForResume = saved.copy(positionMs = safePos)
                )
            }
        }
    }

    private suspend fun resumeSavedLocalSession(session: SavedPlaybackSession) {
        val resolvedQueue = withContext(Dispatchers.IO) {
            val baseQueue = session.queueSnapshots.map { snap ->
                val fresh = if (snap.id > 0L) runCatching { repository.getTrackById(snap.id) }.getOrNull() else null
                fresh ?: snap.toTrackEntity()
            }.ifEmpty {
                val fresh = if (session.currentTrack.id > 0L) {
                    runCatching { repository.getTrackById(session.currentTrack.id) }.getOrNull()
                } else null
                listOf(fresh ?: session.currentTrack.toTrackEntity())
            }
            baseQueue
        }
        val safeIndex = session.queueIndex.coerceIn(0, resolvedQueue.lastIndex)
        playTracks(
            tracks = resolvedQueue,
            startIndex = safeIndex,
            shuffle = null,
            startPositionMs = session.positionMs
        )
    }

    fun setBufferingForOnlineResume(buffering: Boolean, error: String? = null) {
        _uiState.update {
            it.copy(
                isBuffering = buffering,
                errorMessage = error ?: it.errorMessage
            )
        }
    }

    fun persistSessionNow() {
        persistCurrentPosition(force = true)
    }

    fun skipToNext() {
        scope.launch {
            val controller = connectToService() ?: return@launch
            resetAudioTransitionState(controller)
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
            resetAudioTransitionState(controller)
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
            val target = positionMs.coerceAtLeast(0L)
            val state = _uiState.value
            if (state.isPendingColdResume && (mediaController?.mediaItemCount ?: 0) == 0) {
                _uiState.update {
                    it.copy(
                        positionMs = target,
                        savedSessionForResume = it.savedSessionForResume?.copy(positionMs = target)
                    )
                }
                persistCurrentPosition(force = true)
                return@launch
            }
            val controller = connectToService() ?: return@launch
            resetAudioTransitionState(controller)
            controller.seekTo(target)
            _uiState.update { it.copy(positionMs = target) }
            persistCurrentPosition(force = true)
        }
    }

    fun toggleShuffle() {
        scope.launch {
            val controller = connectToService() ?: return@launch
            val next = !controller.shuffleModeEnabled
            controller.shuffleModeEnabled = next
            preferences.setShuffleEnabled(next)
            _uiState.update {
                it.copy(
                    shuffleEnabled = next,
                    isSmartShuffleActive = false,
                    activeSmartShufflePlaylistId = null
                )
            }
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
            val snapped = (kotlin.math.round(speed * 20f) / 20f).coerceIn(0.5f, 2.0f)
            val controller = connectToService() ?: return@launch
            controller.setPlaybackSpeed(snapped)
            preferences.setPlaybackSpeed(snapped)
            _uiState.update { it.copy(playbackSpeed = snapped) }
        }
    }

    fun setGaplessPlayback(enabled: Boolean) {
        scope.launch {
            preferences.setGaplessPlayback(enabled)
            _uiState.update { it.copy(gaplessPlayback = enabled) }
        }
    }

    fun setCrossfadeSeconds(seconds: Int) {
        scope.launch {
            val clamped = seconds.coerceIn(0, 12)
            preferences.setCrossfadeSeconds(clamped)
            _uiState.update { it.copy(crossfadeSeconds = clamped) }
            if (clamped == 0) {
                resetAudioTransitionState(mediaController)
            }
        }
    }

    fun setSleepTimerMinutes(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _uiState.update {
                it.copy(
                    sleepTimerRemainingMs = null,
                    sleepTimerTotalMs = null,
                    sleepTimerEndOfTrack = false
                )
            }
            return
        }
        val clampedMins = minutes.coerceIn(1, 180)
        val totalMs = clampedMins * 60_000L
        startSleepCountdown(initialRemainingMs = totalMs, totalDurationMs = totalMs)
    }

    fun adjustSleepTimerMinutes(deltaMinutes: Int) {
        val current = _uiState.value.sleepTimerRemainingMs ?: return
        val updatedRemaining = current + deltaMinutes * 60_000L
        if (updatedRemaining <= 0L) {
            setSleepTimerMinutes(null)
            return
        }
        val clampedRemaining = updatedRemaining.coerceIn(60_000L, 180 * 60_000L)
        val existingTotal = _uiState.value.sleepTimerTotalMs ?: clampedRemaining
        val updatedTotal = maxOf(existingTotal, clampedRemaining)
        startSleepCountdown(initialRemainingMs = clampedRemaining, totalDurationMs = updatedTotal)
    }

    fun setSleepTimerEndOfTrack(enabled: Boolean) {
        sleepTimerJob?.cancel()
        _uiState.update {
            it.copy(
                sleepTimerRemainingMs = null,
                sleepTimerTotalMs = null,
                sleepTimerEndOfTrack = enabled
            )
        }
    }

    private fun startSleepCountdown(initialRemainingMs: Long, totalDurationMs: Long) {
        sleepTimerJob?.cancel()
        _uiState.update {
            it.copy(
                sleepTimerRemainingMs = initialRemainingMs,
                sleepTimerTotalMs = totalDurationMs,
                sleepTimerEndOfTrack = false
            )
        }
        sleepTimerJob = scope.launch {
            var remaining = initialRemainingMs
            while (remaining > 0L && isActive) {
                delay(1000L)
                remaining = (remaining - 1000L).coerceAtLeast(0L)
                _uiState.update { it.copy(sleepTimerRemainingMs = remaining) }
            }
            if (isActive) {
                mediaController?.pause()
                _uiState.update {
                    it.copy(
                        sleepTimerRemainingMs = null,
                        sleepTimerTotalMs = null,
                        sleepTimerEndOfTrack = false
                    )
                }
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

    /**
     * Appends lazily-resolved upcoming tracks to the active queue ONLY if the queue is still
     * anchored on [expectedLeadTrackId], avoiding races if the user tapped another song.
     */
    fun appendTracksToActiveQueue(expectedLeadTrackId: Long, tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        scope.launch {
            playTracksJob?.join()
            val controller = connectToService() ?: return@launch
            if (queueTracks.isEmpty() || queueTracks.firstOrNull()?.id != expectedLeadTrackId) {
                return@launch
            }
            val existingIds = queueTracks.mapTo(HashSet()) { it.id }
            val freshTracks = tracks.filter { it.id !in existingIds }
            if (freshTracks.isEmpty()) return@launch
            val items = withContext(Dispatchers.IO) { freshTracks.map { buildMediaItem(it) } }
            if (queueTracks.firstOrNull()?.id != expectedLeadTrackId) return@launch
            queueTracks.addAll(freshTracks)
            controller.addMediaItems(items)
            _uiState.update { it.copy(queue = queueTracks.toList()) }
        }
    }

    fun jumpToQueueIndex(index: Int) {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (index in queueTracks.indices && index < controller.mediaItemCount) {
                controller.seekTo(index, 0L)
                controller.play()
                syncCurrentTrackFromPlayer()
            }
        }
    }

    fun removeFromQueue(index: Int) {
        scope.launch {
            val controller = connectToService() ?: return@launch
            if (index !in queueTracks.indices || index >= controller.mediaItemCount) return@launch
            queueTracks.removeAt(index)
            controller.removeMediaItem(index)
            syncCurrentTrackFromPlayer()
            _uiState.update { it.copy(queue = queueTracks.toList()) }
        }
    }

    fun onTrackUpdated(updated: TrackEntity) {
        scope.launch {
            val controller = mediaController
            var changedCurrent = false
            for (i in queueTracks.indices) {
                if (queueTracks[i].id == updated.id) {
                    val previous = queueTracks[i]
                    queueTracks[i] = updated
                    val mediaItemChanged = previous.audioUri != updated.audioUri ||
                        previous.title != updated.title ||
                        previous.artist != updated.artist ||
                        previous.album != updated.album ||
                        previous.coverArtPath != updated.coverArtPath ||
                        previous.remoteCoverUrl != updated.remoteCoverUrl
                    if (mediaItemChanged && controller != null && i < controller.mediaItemCount) {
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
        }
    }

    /**
     * When a streamed song finishes downloading in full to local storage in the background,
     * seamlessly upgrades matching non-active queue entries to the local file (zero interruption
     * to current playback) and enriches the active track with saved lyrics/favorite if needed.
     */
    fun upgradeQueuedStreamTrack(savedLocal: TrackEntity) {
        scope.launch {
            val controller = mediaController
            val currentIdx = controller?.currentMediaItemIndex ?: _uiState.value.currentIndex
            var queueModified = false
            var currentUpdated: TrackEntity? = null

            for (i in queueTracks.indices) {
                val existing = queueTracks[i]
                if (existing.id >= 0L) continue
                val matchesById = !savedLocal.spotifyTrackId.isNullOrBlank() &&
                    existing.spotifyTrackId == savedLocal.spotifyTrackId
                val matchesByName = existing.title.trim().equals(savedLocal.title.trim(), ignoreCase = true) &&
                    existing.artist.trim().equals(savedLocal.artist.trim(), ignoreCase = true)
                if (!matchesById && !matchesByName) continue

                if (i == currentIdx) {
                    // Don't swap the live MediaItem URI mid-playback so audio never hiccups,
                    // just enrich lyrics & favorite status in-place.
                    val merged = existing.copy(
                        lyrics = existing.lyrics ?: savedLocal.lyrics,
                        isFavorite = existing.isFavorite || savedLocal.isFavorite
                    )
                    if (merged != existing) {
                        queueTracks[i] = merged
                        currentUpdated = merged
                        queueModified = true
                    }
                } else {
                    queueTracks[i] = savedLocal
                    if (controller != null && i < controller.mediaItemCount) {
                        val item = withContext(Dispatchers.IO) { buildMediaItem(savedLocal) }
                        controller.replaceMediaItem(i, item)
                    }
                    queueModified = true
                }
            }

            if (queueModified) {
                _uiState.update { state ->
                    state.copy(
                        queue = queueTracks.toList(),
                        currentTrack = currentUpdated ?: state.currentTrack
                    )
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun syncCurrentTrackFromPlayer() {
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
    }

    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive) {
                val controller = mediaController
                val crossfadeSec = _uiState.value.crossfadeSeconds
                if (controller != null && controller.isPlaying) {
                    val pos = controller.currentPosition.coerceAtLeast(0L)
                    val dur = controller.duration.takeIf { it > 0L }
                        ?: _uiState.value.currentTrack?.durationMs ?: 0L
                    _uiState.update { it.copy(positionMs = pos, durationMs = dur) }
                    val now = System.currentTimeMillis()
                    if (now - lastSessionCheckpointAtMs >= 5_000L) {
                        persistCurrentPosition(force = false)
                    }

                    val crossfadeMs = crossfadeSec * 1000L
                    if (crossfadeMs > 0L &&
                        dur > crossfadeMs * 2L &&
                        controller.hasNextMediaItem() &&
                        controller.repeatMode != Player.REPEAT_MODE_ONE
                    ) {
                        val remainingMs = dur - pos
                        if (remainingMs in 1L..crossfadeMs) {
                            val volumeLevel = (remainingMs.toFloat() / crossfadeMs.toFloat()).coerceIn(0.08f, 1f)
                            controller.volume = volumeLevel
                            val currentIdx = controller.currentMediaItemIndex
                            if (remainingMs <= 260L && crossfadeTriggeredIndex != currentIdx) {
                                crossfadeTriggeredIndex = currentIdx
                                controller.seekToNextMediaItem()
                                controller.play()
                                startCrossfadeFadeIn(controller, (crossfadeMs / 2L).coerceIn(600L, 2400L))
                            }
                        } else if (crossfadeFadeInJob?.isActive != true && controller.volume < 0.99f) {
                            controller.volume = 1f
                        }
                    } else if (crossfadeFadeInJob?.isActive != true && controller.volume < 0.99f) {
                        controller.volume = 1f
                    }
                }
                delay(if (crossfadeSec > 0) 120L else 200L)
            }
        }
    }

    private fun startCrossfadeFadeIn(controller: MediaController, fadeDurationMs: Long) {
        crossfadeFadeInJob?.cancel()
        crossfadeFadeInJob = scope.launch {
            val steps = 16
            val stepDelay = (fadeDurationMs / steps).coerceAtLeast(40L)
            for (step in 1..steps) {
                if (!isActive || mediaController !== controller) break
                val fraction = 0.12f + 0.88f * (step.toFloat() / steps.toFloat())
                controller.volume = fraction.coerceIn(0.12f, 1f)
                delay(stepDelay)
            }
            if (isActive && mediaController === controller) {
                controller.volume = 1f
            }
        }
    }

    private fun resetAudioTransitionState(controller: MediaController?) {
        crossfadeFadeInJob?.cancel()
        crossfadeFadeInJob = null
        interTrackGapJob?.cancel()
        interTrackGapJob = null
        codecRecoveryJob?.cancel()
        codecRecoveryJob = null
        crossfadeTriggeredIndex = -1
        controller?.volume = 1f
    }

    private fun stopPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = null
    }

    private fun persistCurrentPosition(force: Boolean = false) {
        val state = _uiState.value
        val current = state.currentTrack ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastSessionCheckpointAtMs < 4_500L) return
        lastSessionCheckpointAtMs = now

        val pos = if (state.isPendingColdResume) {
            state.positionMs.coerceAtLeast(0L)
        } else {
            (mediaController?.currentPosition ?: state.positionMs).coerceAtLeast(0L)
        }
        val activeQueue = queueTracks.toList().ifEmpty { listOf(current) }
        val activeIndex = state.currentIndex.coerceIn(0, activeQueue.lastIndex)

        // Store up to 40 tracks centered around the active index for fast cold-start resume
        val windowRadius = 20
        val start = (activeIndex - windowRadius).coerceAtLeast(0)
        val end = (start + 40).coerceAtMost(activeQueue.size)
        val adjustedStart = (end - 40).coerceAtLeast(0)
        val windowTracks = activeQueue.subList(adjustedStart, end)
        val windowIndex = (activeIndex - adjustedStart).coerceIn(0, windowTracks.lastIndex)

        val currentWithDuration = if (current.durationMs <= 0L && state.durationMs > 0L) {
            current.copy(durationMs = state.durationMs)
        } else {
            current
        }
        val session = SavedPlaybackSession(
            currentTrack = SavedTrackSnapshot.fromTrackEntity(currentWithDuration),
            positionMs = pos,
            queueSnapshots = windowTracks.mapIndexed { idx, tr ->
                val resolved = if (idx == windowIndex) currentWithDuration else tr
                SavedTrackSnapshot.fromTrackEntity(resolved)
            },
            queueIndex = windowIndex,
            savedAtMs = now
        )
        scope.launch {
            runCatching { preferences.savePlaybackSession(session) }
        }
    }

    private fun buildMediaItem(track: TrackEntity): MediaItem {
        val cleanTitle = track.title.trim().ifBlank { "Untitled" }
        val cleanArtist = track.artist.trim().ifBlank { "Unknown Artist" }
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(cleanTitle)
            .setArtist(cleanArtist)
            .setAlbumTitle(track.album.trim().ifBlank { null })

        // Never embed raw image bytes into MediaItems: queueing hundreds of tracks would copy
        // megabytes of artwork across Binder IPC. Pass only a lightweight URI so PlaybackService's
        // bounded BitmapLoader decodes notification art lazily for the single active track.
        val resolvedArtworkUri: Uri = resolveArtworkUri(track.coverArtPath)
            ?: resolveArtworkUri(track.remoteCoverUrl)
            ?: NotificationArtworkFallback.buildFallbackUri(cleanTitle, cleanArtist)
        metadataBuilder.setArtworkUri(resolvedArtworkUri)

        val uri = Uri.parse(track.audioUri)
        val builder = MediaItem.Builder()
            .setMediaId(track.id.toString())
            .setUri(uri)
            .setMediaMetadata(metadataBuilder.build())

        // The streaming API returns Content-Type: application/octet-stream, so providing an
        // explicit MIME type skips ExoPlayer extractor sniffing and speeds up stream start.
        if (track.sourceType == TrackSourceType.ONLINE_STREAM ||
            track.audioUri.startsWith("http://", ignoreCase = true) ||
            track.audioUri.startsWith("https://", ignoreCase = true)
        ) {
            inferStreamMimeType(uri)?.let { builder.setMimeType(it) }
        }

        return builder.build()
    }

    private fun resolveArtworkUri(rawPath: String?): Uri? {
        val candidate = rawPath?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return when {
            candidate.startsWith("http://", ignoreCase = true) ||
                candidate.startsWith("https://", ignoreCase = true) ||
                candidate.startsWith("content://", ignoreCase = true) -> Uri.parse(candidate)
            candidate.startsWith("file://", ignoreCase = true) -> {
                val path = Uri.parse(candidate).path
                val file = path?.let(::File)
                if (file != null && file.exists()) Uri.fromFile(file) else null
            }
            else -> {
                val file = File(candidate)
                if (file.exists()) Uri.fromFile(file) else null
            }
        }
    }

    private fun inferStreamMimeType(uri: Uri): String? {
        val formatParam = runCatching { uri.getQueryParameter("format")?.lowercase() }.getOrNull()
        return when (formatParam) {
            // Do NOT force AUDIO_MP4 for "aac" in case the server emits raw ADTS AAC instead of MP4.
            "m4a", "alac", "alac-16", "alac-24" -> MimeTypes.AUDIO_MP4
            "flac", "lossless-16", "lossless-24" -> MimeTypes.AUDIO_FLAC
            "mp3" -> MimeTypes.AUDIO_MPEG
            else -> null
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
