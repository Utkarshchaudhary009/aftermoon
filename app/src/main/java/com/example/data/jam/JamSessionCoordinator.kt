package com.example.data.jam

import android.util.Log
import com.example.data.api.AfterLifeApiRepository
import com.example.data.api.OnlineTrack
import com.example.data.local.TrackEntity
import com.example.data.local.TrackSourceType
import com.example.playback.PlaybackController
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

/**
 * Coordinates real-time Firestore Jam sessions, zero-permission Nearby Wi-Fi discovery,
 * and timestamp-anchored multi-phone playback synchronization with [PlaybackController].
 *
 * Uses discrete state-transition writes only (play/pause/seek/skip/queue) so a full hour
 * Jam consumes ~15-30 Firestore writes and stays comfortably within the Spark free tier.
 */
class JamSessionCoordinator(
    private val scope: CoroutineScope,
    private val currentUserId: String?,
    private val currentUserDisplayName: String,
    private val jamRepository: JamRepository,
    private val nearbyDiscovery: NearbyJamDiscoveryManager,
    private val playbackController: PlaybackController,
    private val apiRepository: AfterLifeApiRepository,
    private val getLocalLibrary: () -> List<TrackEntity>,
    private val isCurrentlyOnline: () -> Boolean,
    private val onShowMessage: (String) -> Unit
) {
    private val _uiState = MutableStateFlow(JamUiState())
    val uiState: StateFlow<JamUiState> = _uiState.asStateFlow()

    private var jamObserverJob: Job? = null
    private var nearbyCollectorJob: Job? = null
    private var audioSyncJob: Job? = null
    private var autoAdvanceWatcherJob: Job? = null

    private var lastAppliedTrackKey: String? = null
    private var lastAppliedPlaying: Boolean? = null
    private var lastAppliedAnchorMs: Long = -1L
    private var lastAutoAdvancedTrackId: String? = null
    private var suppressRemoteUntilMs: Long = 0L

    init {
        nearbyCollectorJob = scope.launch {
            launch {
                nearbyDiscovery.nearbyJams.collectLatest { beacons ->
                    val currentCode = _uiState.value.activeSession?.jamCode
                    _uiState.update { state ->
                        state.copy(
                            nearbyJams = beacons.filterNot {
                                currentCode != null && it.jamCode.equals(currentCode, ignoreCase = true)
                            }
                        )
                    }
                }
            }
            launch {
                nearbyDiscovery.isScanning.collectLatest { scanning ->
                    _uiState.update { it.copy(isScanningNearby = scanning) }
                }
            }
            launch {
                nearbyDiscovery.isBroadcasting.collectLatest { broadcasting ->
                    _uiState.update { it.copy(isBroadcastingNearby = broadcasting) }
                }
            }
        }

        // Reconnect cleanly if the signed-in user already belongs to an active Jam
        if (!currentUserId.isNullOrBlank()) {
            scope.launch {
                val existing = jamRepository.findActiveJamForUser(currentUserId)
                if (existing != null && _uiState.value.activeSession == null) {
                    attachToJam(existing.jamCode, announce = false)
                }
            }
        }
    }

    fun startNearbyScanning() {
        val currentCode = _uiState.value.activeSession?.jamCode
        nearbyDiscovery.startDiscovery(excludeJamCode = currentCode)
    }

    fun stopNearbyScanning() {
        nearbyDiscovery.stopDiscovery()
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun startJam() {
        val uid = currentUserId
        if (uid.isNullOrBlank()) {
            _uiState.update { it.copy(errorMessage = "Sign in with Google to start a live Jam.") }
            return
        }
        if (!isCurrentlyOnline()) {
            _uiState.update { it.copy(errorMessage = "Connect to the internet to start a Jam.") }
            return
        }

        scope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val pb = playbackController.uiState.value
            val seedTrack = pb.currentTrack?.let { current ->
                JamTrackItem.fromTrackEntity(
                    track = current,
                    itemId = "seed_${System.currentTimeMillis()}",
                    addedByUid = uid,
                    addedByName = currentUserDisplayName
                )
            }
            val result = jamRepository.createJam(
                hostUid = uid,
                hostName = currentUserDisplayName,
                initialTrack = seedTrack,
                initialPositionMs = pb.positionMs,
                initiallyPlaying = pb.isPlaying
            )
            result.fold(
                onSuccess = { code ->
                    // Mark current track already loaded locally so host audio never hiccups on start
                    if (seedTrack != null) {
                        lastAppliedTrackKey = trackSyncKey(seedTrack)
                        lastAppliedPlaying = pb.isPlaying
                        suppressRemoteUntilMs = System.currentTimeMillis() + 1800L
                    }
                    _uiState.update { it.copy(isBusy = false, errorMessage = null) }
                    nearbyDiscovery.startBroadcasting(code, currentUserDisplayName)
                    attachToJam(code, announce = true)
                    onShowMessage("Jam $code is live • Friends on your Wi-Fi can tap to join")
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = err.localizedMessage ?: "Could not start Jam right now."
                        )
                    }
                }
            )
        }
    }

    fun joinJam(rawCode: String) {
        val uid = currentUserId
        if (uid.isNullOrBlank()) {
            _uiState.update { it.copy(errorMessage = "Sign in with Google to join this Jam.") }
            return
        }
        if (!isCurrentlyOnline()) {
            _uiState.update { it.copy(errorMessage = "Connect to the internet to join a Jam.") }
            return
        }
        val code = jamRepository.normalizeCode(rawCode)
        if (!jamRepository.isValidCode(code)) {
            _uiState.update { it.copy(errorMessage = "Enter a valid 6-character Jam code.") }
            return
        }

        scope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val result = jamRepository.joinJam(
                rawCode = code,
                uid = uid,
                displayName = currentUserDisplayName
            )
            result.fold(
                onSuccess = { session ->
                    resetSyncTracking()
                    _uiState.update { it.copy(isBusy = false, errorMessage = null) }
                    nearbyDiscovery.stopDiscovery()
                    attachToJam(session.jamCode, announce = false)
                    onShowMessage("Joined ${session.hostName}'s Jam")
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = err.localizedMessage ?: "Unable to join Jam $code."
                        )
                    }
                }
            )
        }
    }

    fun leaveOrEndJam() {
        val session = _uiState.value.activeSession ?: return
        val uid = currentUserId ?: return
        scope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val isHost = session.isHost(uid)
            val result = withContext(NonCancellable) {
                if (isHost) {
                    jamRepository.endJam(session.jamCode)
                } else {
                    jamRepository.leaveJam(session.jamCode, uid)
                }
            }
            detachFromJam()
            _uiState.update { it.copy(isBusy = false) }
            result.onSuccess {
                onShowMessage(if (isHost) "Ended Jam session" else "Left ${session.hostName}'s Jam")
            }.onFailure { err ->
                onShowMessage(err.localizedMessage ?: "Disconnected from Jam")
            }
        }
    }

    fun toggleGuestControls(enabled: Boolean) {
        val session = _uiState.value.activeSession ?: return
        if (!session.isHost(currentUserId)) return
        scope.launch {
            jamRepository.setGuestsCanControl(session.jamCode, enabled)
                .onSuccess {
                    onShowMessage(
                        if (enabled) "Guests can now control playback"
                        else "Locked playback to Host (guests can still add songs)"
                    )
                }
                .onFailure { err ->
                    onShowMessage(err.localizedMessage ?: "Could not update Jam settings")
                }
        }
    }

    fun removeParticipant(targetUid: String) {
        val session = _uiState.value.activeSession ?: return
        if (!session.isHost(currentUserId)) return
        val name = session.participants.firstOrNull { it.uid == targetUid }?.displayName ?: "Listener"
        scope.launch {
            jamRepository.removeParticipant(session.jamCode, targetUid)
                .onSuccess { onShowMessage("Removed $name from Jam") }
                .onFailure { err -> onShowMessage(err.localizedMessage ?: "Could not remove participant") }
        }
    }

    fun addOnlineTrackToJam(track: OnlineTrack) {
        val session = _uiState.value.activeSession ?: return
        val uid = currentUserId ?: return
        if (session.queue.size >= MAX_QUEUE_SIZE) {
            onShowMessage("Jam queue is full (40 songs max)")
            return
        }
        val item = JamTrackItem.fromOnlineTrack(
            track = track,
            itemId = newQueueItemId(),
            addedByUid = uid,
            addedByName = currentUserDisplayName
        )
        enqueueOrStartTrack(session, item)
    }

    fun addLocalTrackToJam(track: TrackEntity) {
        val session = _uiState.value.activeSession ?: return
        val uid = currentUserId ?: return
        if (session.queue.size >= MAX_QUEUE_SIZE) {
            onShowMessage("Jam queue is full (40 songs max)")
            return
        }
        val item = JamTrackItem.fromTrackEntity(
            track = track,
            itemId = newQueueItemId(),
            addedByUid = uid,
            addedByName = currentUserDisplayName
        )
        enqueueOrStartTrack(session, item)
    }

    private fun enqueueOrStartTrack(session: JamSession, item: JamTrackItem) {
        scope.launch {
            val shouldStartImmediately = session.currentTrack == null &&
                session.canControlPlayback(currentUserId)
            val result = if (shouldStartImmediately) {
                jamRepository.playTrackInJam(session.jamCode, item, removeQueueItemId = null)
            } else {
                jamRepository.addTrackToQueue(session.jamCode, item)
            }
            result.onSuccess {
                onShowMessage(
                    if (shouldStartImmediately) "Now playing \"${item.title}\" in Jam"
                    else "Added \"${item.title}\" to Jam queue"
                )
            }.onFailure { err ->
                onShowMessage(err.localizedMessage ?: "Could not add song to Jam")
            }
        }
    }

    fun playQueueItemNow(item: JamTrackItem) {
        val session = _uiState.value.activeSession ?: return
        if (!session.canControlPlayback(currentUserId)) {
            onShowMessage("Host locked playback controls — you can still add songs")
            return
        }
        scope.launch {
            jamRepository.playTrackInJam(
                jamCode = session.jamCode,
                track = item,
                removeQueueItemId = item.itemId
            ).onFailure { err ->
                onShowMessage(err.localizedMessage ?: "Could not switch track in Jam")
            }
        }
    }

    fun removeQueueItem(itemId: String) {
        val session = _uiState.value.activeSession ?: return
        if (!session.canControlPlayback(currentUserId)) {
            onShowMessage("Host locked queue editing — you can still add songs")
            return
        }
        scope.launch {
            jamRepository.removeTrackFromQueue(session.jamCode, itemId)
                .onFailure { err ->
                    onShowMessage(err.localizedMessage ?: "Could not remove song from queue")
                }
        }
    }

    /**
     * Jam-aware Play/Pause: returns true if handled by the active Jam, false if solo playback should run.
     */
    fun handleTogglePlayPause(): Boolean {
        val session = _uiState.value.activeSession?.takeIf { it.isActive } ?: return false
        if (!session.canControlPlayback(currentUserId)) {
            onShowMessage("Host locked playback controls — you can still add songs")
            return true
        }
        val currentTrack = session.currentTrack
        if (currentTrack == null) {
            val firstQueued = session.queue.firstOrNull()
            if (firstQueued != null) {
                playQueueItemNow(firstQueued)
            } else {
                onShowMessage("Add a song to start playing in the Jam")
            }
            return true
        }
        val targetPlaying = !session.playing
        val anchorPos = playbackController.uiState.value.positionMs
            .takeIf { it > 0L } ?: session.computedPositionMs()
        suppressRemoteUntilMs = System.currentTimeMillis() + 1400L
        lastAppliedPlaying = targetPlaying
        playbackController.setPlaying(targetPlaying)
        scope.launch {
            jamRepository.updatePlaybackAnchor(
                jamCode = session.jamCode,
                playing = targetPlaying,
                positionMs = anchorPos
            ).onFailure { err ->
                onShowMessage(err.localizedMessage ?: "Could not sync playback")
            }
        }
        return true
    }

    /**
     * Jam-aware Skip Next: pops the next track from the shared Jam queue.
     */
    fun handleSkipNext(): Boolean {
        val session = _uiState.value.activeSession?.takeIf { it.isActive } ?: return false
        if (!session.canControlPlayback(currentUserId)) {
            onShowMessage("Host locked playback controls — you can still add songs")
            return true
        }
        val nextItem = session.queue.firstOrNull()
        if (nextItem == null) {
            onShowMessage("Jam queue is empty — tap Add Songs to queue what's next")
            return true
        }
        playQueueItemNow(nextItem)
        return true
    }

    /**
     * Jam-aware Skip Previous: restarts the current Jam track from 0:00 for everyone.
     */
    fun handleSkipPrevious(): Boolean {
        val session = _uiState.value.activeSession?.takeIf { it.isActive } ?: return false
        if (!session.canControlPlayback(currentUserId)) {
            onShowMessage("Host locked playback controls — you can still add songs")
            return true
        }
        return handleSeekTo(0L)
    }

    /**
     * Jam-aware Seek: moves everyone to [positionMs] with one single anchor write.
     */
    fun handleSeekTo(positionMs: Long): Boolean {
        val session = _uiState.value.activeSession?.takeIf { it.isActive } ?: return false
        if (!session.canControlPlayback(currentUserId)) {
            onShowMessage("Host locked playback controls — you can still add songs")
            return true
        }
        val safePos = positionMs.coerceAtLeast(0L)
        suppressRemoteUntilMs = System.currentTimeMillis() + 1500L
        playbackController.seekTo(safePos)
        scope.launch {
            jamRepository.updatePlaybackAnchor(
                jamCode = session.jamCode,
                playing = session.playing,
                positionMs = safePos
            )
        }
        return true
    }

    private fun attachToJam(jamCode: String, announce: Boolean) {
        jamObserverJob?.cancel()
        autoAdvanceWatcherJob?.cancel()

        jamObserverJob = scope.launch {
            jamRepository.observeJam(jamCode)
                .catch { err ->
                    val fsErr = generateSequence(err) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && err is CancellationException) throw err
                    Log.w(TAG, "Jam listener error for $jamCode", fsErr ?: err)
                    detachFromJam()
                    _uiState.update {
                        it.copy(errorMessage = "Lost connection to Jam $jamCode.")
                    }
                }
                .collectLatest { session ->
                    if (session == null || !session.isActive) {
                        val wasInRoom = _uiState.value.activeSession != null
                        detachFromJam()
                        if (wasInRoom) {
                            playbackController.setPlaying(false)
                            onShowMessage("Host ended the Jam session")
                        }
                        return@collectLatest
                    }

                    // If we were removed by the host, exit cleanly
                    val uid = currentUserId
                    if (!uid.isNullOrBlank() && session.participants.none { it.uid == uid }) {
                        detachFromJam()
                        playbackController.setPlaying(false)
                        onShowMessage("You were removed from ${session.hostName}'s Jam")
                        return@collectLatest
                    }

                    if (session.isHost(uid)) {
                        nearbyDiscovery.startBroadcasting(session.jamCode, session.hostName)
                    } else {
                        nearbyDiscovery.stopBroadcasting()
                    }

                    _uiState.update { it.copy(activeSession = session, errorMessage = null) }
                    applyRemotePlaybackState(session)
                }
        }

        // Host auto-advances the shared queue when the current Jam track finishes naturally
        autoAdvanceWatcherJob = scope.launch {
            playbackController.uiState.collectLatest { pb ->
                val session = _uiState.value.activeSession ?: return@collectLatest
                if (!session.isActive || !session.isHost(currentUserId)) return@collectLatest
                val activeJamTrack = session.currentTrack ?: return@collectLatest
                val nextQueued = session.queue.firstOrNull() ?: return@collectLatest
                val dur = pb.durationMs.takeIf { it > 10_000L }
                    ?: activeJamTrack.durationMs.takeIf { it > 10_000L }
                    ?: return@collectLatest
                val nearEnd = pb.positionMs >= dur - 1400L && !pb.isBuffering
                if (nearEnd && lastAutoAdvancedTrackId != activeJamTrack.itemId) {
                    lastAutoAdvancedTrackId = activeJamTrack.itemId
                    delay(1200L)
                    val latest = _uiState.value.activeSession ?: return@collectLatest
                    if (latest.isActive && latest.currentTrack?.itemId == activeJamTrack.itemId) {
                        val nextUp = latest.queue.firstOrNull() ?: return@collectLatest
                        jamRepository.playTrackInJam(
                            jamCode = latest.jamCode,
                            track = nextUp,
                            removeQueueItemId = nextUp.itemId
                        )
                    }
                }
            }
        }
    }

    private fun applyRemotePlaybackState(session: JamSession) {
        val track = session.currentTrack ?: return
        val key = trackSyncKey(track)
        val targetPos = session.computedPositionMs()
        val now = System.currentTimeMillis()

        val trackChanged = lastAppliedTrackKey != key
        if (!trackChanged && now < suppressRemoteUntilMs) {
            return
        }

        if (trackChanged) {
            lastAppliedTrackKey = key
            lastAppliedPlaying = session.playing
            lastAppliedAnchorMs = session.stateUpdatedAtMs
            syncAudioTrackToLocalPlayer(track, targetPos, session.playing)
            return
        }

        val pb = playbackController.uiState.value
        if (lastAppliedPlaying != session.playing || pb.isPlaying != session.playing) {
            lastAppliedPlaying = session.playing
            playbackController.setPlaying(session.playing)
        }

        // Gentle drift correction: only seek when drift exceeds 2.8 seconds so audio never stutters
        val anchorChanged = session.stateUpdatedAtMs != lastAppliedAnchorMs
        val driftMs = abs(pb.positionMs - targetPos)
        if ((anchorChanged && driftMs > 1800L) || driftMs > 2800L) {
            lastAppliedAnchorMs = session.stateUpdatedAtMs
            playbackController.seekTo(targetPos)
        }
    }

    private fun syncAudioTrackToLocalPlayer(
        jamTrack: JamTrackItem,
        startPositionMs: Long,
        shouldPlay: Boolean
    ) {
        audioSyncJob?.cancel()
        audioSyncJob = scope.launch {
            _uiState.update { it.copy(isSyncingAudio = true) }
            try {
                val localMatch = findLocalMatch(jamTrack, getLocalLibrary())
                val playableEntity: TrackEntity? = if (localMatch != null) {
                    localMatch
                } else {
                    val resolved = withContext(Dispatchers.IO) {
                        runCatching {
                            apiRepository.findBestTrackMatch(jamTrack.title, jamTrack.artist)
                        }.getOrNull()
                    }
                    resolved?.let { match ->
                        val syntheticId = -abs(
                            "${match.id}|${jamTrack.itemId}".hashCode().toLong()
                        ).coerceAtLeast(1000L)
                        TrackEntity(
                            id = syntheticId,
                            title = jamTrack.title,
                            artist = jamTrack.artist,
                            album = jamTrack.album.ifBlank { match.albumName },
                            releaseYear = match.releaseYear,
                            durationMs = jamTrack.durationMs.takeIf { it > 0L } ?: match.durationMs,
                            audioUri = apiRepository.buildAudioEndpointUrl(match.trackUrl),
                            coverArtPath = jamTrack.coverUrl ?: match.coverUrl,
                            sourceType = TrackSourceType.ONLINE_STREAM,
                            spotifyTrackId = jamTrack.spotifyTrackId ?: match.id
                        )
                    }
                }

                if (playableEntity == null) {
                    onShowMessage("Could not stream \"${jamTrack.title}\" on this phone")
                    return@launch
                }

                // Recompute live position right after network resolution so sync stays tight
                val latestSession = _uiState.value.activeSession
                val freshTargetPos = latestSession?.computedPositionMs() ?: startPositionMs
                val freshPlaying = latestSession?.playing ?: shouldPlay

                playbackController.setPlaybackSourceContext("jam")
                playbackController.playTracks(
                    tracks = listOf(playableEntity),
                    startIndex = 0,
                    shuffle = false,
                    startPositionMs = freshTargetPos,
                    autoPlay = freshPlaying
                )
            } finally {
                _uiState.update { it.copy(isSyncingAudio = false) }
            }
        }
    }

    private fun findLocalMatch(jamTrack: JamTrackItem, library: List<TrackEntity>): TrackEntity? {
        val normTitle = normalize(jamTrack.title)
        val normArtist = normalize(jamTrack.artist)
        return library.firstOrNull { local ->
            (!jamTrack.spotifyTrackId.isNullOrBlank() &&
                !local.spotifyTrackId.isNullOrBlank() &&
                local.spotifyTrackId == jamTrack.spotifyTrackId) ||
                (normalize(local.title) == normTitle && normalize(local.artist) == normArtist)
        }
    }

    private fun normalize(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun trackSyncKey(track: JamTrackItem): String =
        "${track.itemId}|${normalize(track.title)}|${normalize(track.artist)}"

    private fun newQueueItemId(): String =
        "q_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"

    private fun resetSyncTracking() {
        lastAppliedTrackKey = null
        lastAppliedPlaying = null
        lastAppliedAnchorMs = -1L
        lastAutoAdvancedTrackId = null
        suppressRemoteUntilMs = 0L
    }

    private fun detachFromJam() {
        jamObserverJob?.cancel()
        jamObserverJob = null
        autoAdvanceWatcherJob?.cancel()
        autoAdvanceWatcherJob = null
        audioSyncJob?.cancel()
        audioSyncJob = null
        nearbyDiscovery.stopBroadcasting()
        resetSyncTracking()
        _uiState.update { it.copy(activeSession = null, isSyncingAudio = false) }
    }

    fun release() {
        detachFromJam()
        nearbyDiscovery.stopDiscovery()
        nearbyCollectorJob?.cancel()
    }

    companion object {
        private const val TAG = "JamSessionCoordinator"
        private const val MAX_QUEUE_SIZE = 40
    }
}
