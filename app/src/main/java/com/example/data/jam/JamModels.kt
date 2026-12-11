package com.example.data.jam

import androidx.compose.runtime.Immutable
import com.example.data.api.OnlineTrack
import com.example.data.local.TrackEntity

@Immutable
data class JamTrackItem(
    val itemId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val spotifyTrackId: String? = null,
    val addedByUid: String = "",
    val addedByName: String = "Listener",
    val addedAtMs: Long = 0L
) {
    fun toOnlineTrack(): OnlineTrack = OnlineTrack(
        id = spotifyTrackId?.takeIf { it.isNotBlank() } ?: "jam_${itemId}",
        title = title,
        artists = artist,
        albumName = album,
        releaseYear = "",
        durationMs = durationMs,
        coverUrl = coverUrl,
        trackUrl = "",
        explicit = false
    )

    companion object {
        fun fromTrackEntity(
            track: TrackEntity,
            itemId: String,
            addedByUid: String,
            addedByName: String,
            addedAtMs: Long = System.currentTimeMillis()
        ): JamTrackItem = JamTrackItem(
            itemId = itemId,
            title = track.title.trim().take(160).ifBlank { "Untitled" },
            artist = track.artist.trim().take(160).ifBlank { "Unknown Artist" },
            album = track.album.trim().take(160),
            coverUrl = track.coverArtPath?.takeIf {
                it.startsWith("https://", ignoreCase = true) ||
                    it.startsWith("http://", ignoreCase = true)
            }?.take(600),
            durationMs = track.durationMs.coerceIn(0L, 86_400_000L),
            spotifyTrackId = track.spotifyTrackId?.trim()?.take(80),
            addedByUid = addedByUid,
            addedByName = addedByName.trim().take(40).ifBlank { "Listener" },
            addedAtMs = addedAtMs
        )

        fun fromOnlineTrack(
            track: OnlineTrack,
            itemId: String,
            addedByUid: String,
            addedByName: String,
            addedAtMs: Long = System.currentTimeMillis()
        ): JamTrackItem = JamTrackItem(
            itemId = itemId,
            title = track.title.trim().take(160).ifBlank { "Untitled" },
            artist = track.artists.trim().take(160).ifBlank { "Unknown Artist" },
            album = track.albumName.trim().take(160),
            coverUrl = track.coverUrl?.takeIf {
                it.startsWith("https://", ignoreCase = true) ||
                    it.startsWith("http://", ignoreCase = true)
            }?.take(600),
            durationMs = track.durationMs.coerceIn(0L, 86_400_000L),
            spotifyTrackId = track.id.trim().take(80).takeIf { it.isNotBlank() },
            addedByUid = addedByUid,
            addedByName = addedByName.trim().take(40).ifBlank { "Listener" },
            addedAtMs = addedAtMs
        )
    }
}

@Immutable
data class JamParticipant(
    val uid: String,
    val displayName: String,
    val isHost: Boolean
)

@Immutable
data class JamSession(
    val jamCode: String,
    val hostUid: String,
    val hostName: String,
    val status: String,
    val guestsCanControl: Boolean,
    val participants: List<JamParticipant>,
    val playing: Boolean,
    val positionMs: Long,
    val stateUpdatedAtMs: Long,
    val currentTrack: JamTrackItem?,
    val queue: List<JamTrackItem>
) {
    val isActive: Boolean get() = status == "active"

    fun isHost(uid: String?): Boolean = !uid.isNullOrBlank() && hostUid == uid

    fun canControlPlayback(uid: String?): Boolean {
        if (uid.isNullOrBlank() || !isActive) return false
        return hostUid == uid || (guestsCanControl && participants.any { it.uid == uid })
    }

    fun computedPositionMs(nowMs: Long = System.currentTimeMillis()): Long {
        val base = positionMs.coerceAtLeast(0L)
        val projected = if (playing && stateUpdatedAtMs > 0L) {
            base + (nowMs - stateUpdatedAtMs).coerceIn(0L, 600_000L)
        } else {
            base
        }
        val maxDur = currentTrack?.durationMs?.takeIf { it > 0L }
        return if (maxDur != null) projected.coerceIn(0L, maxDur) else projected
    }

    fun inviteDeepLink(): String = "afterlife://jam/$jamCode"

    fun formattedCode(): String = if (jamCode.length == 6) {
        "${jamCode.substring(0, 3)}-${jamCode.substring(3, 6)}"
    } else {
        jamCode
    }
}

@Immutable
data class NearbyJamBeacon(
    val jamCode: String,
    val hostName: String,
    val serviceName: String
)

@Immutable
data class JamUiState(
    val activeSession: JamSession? = null,
    val isBusy: Boolean = false,
    val isSyncingAudio: Boolean = false,
    val nearbyJams: List<NearbyJamBeacon> = emptyList(),
    val isScanningNearby: Boolean = false,
    val isBroadcastingNearby: Boolean = false,
    val errorMessage: String? = null
) {
    val isInJam: Boolean get() = activeSession?.isActive == true
    val listenerCount: Int get() = activeSession?.participants?.size ?: 0
}
