package com.example.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.data.discovery.WrappedSongStat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Isolated lightweight ExoPlayer for AfterLife Wrapped story slide previews.
 *
 * Plays each slide's featured track at an engaging chorus/hook offset without touching
 * [PlaybackController], the user's Up Next queue, or listening statistics.
 */
class WrappedAudioPreviewPlayer(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var exoPlayer: ExoPlayer? = null
    private var resolveJob: Job? = null
    private var currentSongKey: String? = null
    private var isMuted: Boolean = false
    private var isHoldPaused: Boolean = false
    private var released: Boolean = false

    private fun ensurePlayer(): ExoPlayer? {
        if (released) return null
        exoPlayer?.let { return it }
        return runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build()
            ExoPlayer.Builder(appContext)
                .setAudioAttributes(attrs, false)
                .setHandleAudioBecomingNoisy(true)
                .build()
                .apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    volume = if (isMuted) 0f else PREVIEW_VOLUME
                    exoPlayer = this
                }
        }.onFailure { err ->
            Log.w(TAG, "Preview ExoPlayer unavailable in this environment: ${err.message}")
        }.getOrNull()
    }

    fun playSlideSong(
        song: WrappedSongStat?,
        resolveStreamUrl: suspend (WrappedSongStat) -> String?
    ) {
        if (released) return
        if (song == null) {
            currentSongKey = null
            resolveJob?.cancel()
            exoPlayer?.pause()
            return
        }
        if (currentSongKey == song.key && exoPlayer?.playbackState != Player.STATE_IDLE) {
            if (!isHoldPaused && !isMuted) {
                exoPlayer?.play()
            }
            return
        }
        currentSongKey = song.key
        resolveJob?.cancel()
        resolveJob = scope.launch {
            val resolvedUri = song.trackEntity?.audioUri?.takeIf { it.isNotBlank() }
                ?: withContext(Dispatchers.IO) { runCatching { resolveStreamUrl(song) }.getOrNull() }
            if (released || currentSongKey != song.key) return@launch
            if (resolvedUri.isNullOrBlank()) {
                exoPlayer?.pause()
                return@launch
            }
            val player = ensurePlayer() ?: return@launch
            runCatching {
                val uri = Uri.parse(resolvedUri)
                val durationMs = song.trackEntity?.durationMs ?: 0L
                val hookStartMs = if (durationMs > 75_000L) 30_000L else 0L
                player.setMediaItem(MediaItem.fromUri(uri))
                player.prepare()
                if (hookStartMs > 0L) {
                    player.seekTo(hookStartMs)
                }
                player.volume = if (isMuted) 0f else PREVIEW_VOLUME
                player.playWhenReady = !isHoldPaused
            }.onFailure { err ->
                Log.w(TAG, "Failed to start Wrapped preview for ${song.title}: ${err.message}")
            }
        }
    }

    fun setMuted(muted: Boolean) {
        isMuted = muted
        exoPlayer?.volume = if (muted) 0f else PREVIEW_VOLUME
    }

    fun setHoldPaused(paused: Boolean) {
        isHoldPaused = paused
        val player = exoPlayer ?: return
        if (paused) {
            player.pause()
        } else if (currentSongKey != null) {
            player.play()
        }
    }

    fun pause() {
        exoPlayer?.pause()
    }

    fun release() {
        if (released) return
        released = true
        resolveJob?.cancel()
        scope.cancel()
        runCatching {
            exoPlayer?.stop()
            exoPlayer?.release()
        }
        exoPlayer = null
    }

    companion object {
        private const val TAG = "WrappedPreviewPlayer"
        private const val PREVIEW_VOLUME = 0.72f
    }
}
