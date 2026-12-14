package com.example.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.example.AfterLifeApplication
import com.example.MainActivity
import com.example.R
import com.example.data.local.RepeatModeState
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Dedicated Android Foreground MediaSessionService backed by Jetpack Media3 ExoPlayer.
 * Ensures smooth background audio playback and direct HTTP 206 byte-range streaming without
 * downloading full files, automatic audio focus & headphone-unplug handling, shuffle/repeat/
 * favorite live synchronization, and a Spotify-inspired Android 13+ Material You MediaStyle
 * notification card with branded emblem, crisp custom action buttons, and guaranteed full-bleed
 * artwork.
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var bitmapLoaderExecutor: ListeningExecutorService? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var isCurrentTrackFavorite: Boolean = false
    private var favoriteByTrackId: Map<Long, Boolean> = emptyMap()

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        createNotificationChannelIfNeeded()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // Enable decoder fallback so ExoPlayer can switch to a software decoder if
        // Android's MediaResourceManager reclaims a hardware MediaCodec instance.
        val renderersFactory = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)

        // Media3 SimpleCache + HTTP 206 Range streaming data source:
        // Replays & pre-warmed next tracks serve immediately from the 250 MB LRU disk cache
        // while cold tracks stream directly via HTTP 206 partial content.
        val dataSourceFactory = StreamCacheManager.createPlaybackDataSourceFactory(this)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        val budget = com.example.util.MemoryBudgetProvider.resolveFromContext(this)

        // Adaptive streaming buffer cushion (up to 90s ahead + 30s in-RAM back-buffer for 0 ms
        // scrub-back even when mobile reception dips), scaled automatically on low-RAM devices.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                budget.exoMinBufferMs, // minBufferMs (25s std/high, 20s low)
                budget.exoMaxBufferMs, // maxBufferMs (90s std/high, 60s low)
                1_250,                 // bufferForPlaybackMs
                3_500                  // bufferForPlaybackAfterRebufferMs
            )
            .setBackBuffer(budget.exoBackBufferDurationMs, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_NOW_PLAYING, true)
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val executor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())
        bitmapLoaderExecutor = executor
        val boundedBitmapLoader = CacheBitmapLoader(
            BoundedMediaBitmapLoader(
                context = applicationContext,
                executor = executor,
                maxDimensionPx = budget.notificationArtMaxPx,
                bitmapConfig = budget.highQualityBitmapConfig
            )
        )

        val sessionCallback = AfterLifeMediaSessionCallback()
        val session = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityPendingIntent)
            .setBitmapLoader(boundedBitmapLoader)
            .setCallback(sessionCallback)
            .setMediaButtonPreferences(buildNotificationButtons(player))
            .build()
        mediaSession = session

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.notification_channel_name)
            .build()
        notificationProvider.setSmallIcon(R.drawable.ic_notification_music)
        setMediaNotificationProvider(notificationProvider)

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                syncFavoriteForActiveMediaItem(player)
                refreshNotificationButtons()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                refreshNotificationButtons()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                refreshNotificationButtons()
            }
        })

        val container = (application as? AfterLifeApplication)?.container
        if (container != null) {
            serviceScope.launch {
                container.playbackPreferences.settingsFlow
                    .map { it.pauseOnHeadsetDisconnect }
                    .distinctUntilChanged()
                    .collect { pauseOnDisconnect ->
                        player.setHandleAudioBecomingNoisy(pauseOnDisconnect)
                    }
            }

            // Keep the notification Favorite button live-synced with Room DB updates
            serviceScope.launch {
                container.musicRepository.allTracks
                    .map { tracks -> tracks.associate { it.id to it.isFavorite } }
                    .distinctUntilChanged()
                    .collect { map ->
                        favoriteByTrackId = map
                        val changed = syncFavoriteForActiveMediaItem(player)
                        if (changed) {
                            refreshNotificationButtons()
                        }
                    }
            }

            // Also observe PlaybackController state so streaming tracks (negative IDs) stay synced
            serviceScope.launch {
                container.playbackController.uiState
                    .map { state -> state.currentTrack?.id to (state.currentTrack?.isFavorite == true) }
                    .distinctUntilChanged()
                    .collect { (trackId, fav) ->
                        val activeId = player.currentMediaItem?.mediaId?.toLongOrNull()
                        if (trackId != null && activeId != null && trackId == activeId) {
                            if (isCurrentTrackFavorite != fav) {
                                isCurrentTrackFavorite = fav
                                refreshNotificationButtons()
                            }
                        }
                    }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        bitmapLoaderExecutor?.shutdownNow()
        bitmapLoaderExecutor = null
        serviceScope.cancel()
        super.onDestroy()
    }

    @OptIn(UnstableApi::class)
    private inner class AfterLifeMediaSessionCallback : MediaSession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(ACTION_TOGGLE_FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
                .add(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setMediaButtonPreferences(buildNotificationButtons(session.player))
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_TOGGLE_FAVORITE -> handleToggleFavorite(session.player)
                ACTION_CYCLE_REPEAT -> handleCycleRepeat(session.player)
                ACTION_TOGGLE_SHUFFLE -> handleToggleShuffle(session.player)
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    @OptIn(UnstableApi::class)
    private fun buildNotificationButtons(player: Player): List<CommandButton> {
        val favoriteButton = if (isCurrentTrackFavorite) {
            CommandButton.Builder(CommandButton.ICON_CHECK_CIRCLE_FILLED)
                .setCustomIconResId(R.drawable.ic_notif_favorite_added)
                .setDisplayName(getString(R.string.notif_action_remove_favorite))
                .setSessionCommand(SessionCommand(ACTION_TOGGLE_FAVORITE, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .setEnabled(true)
                .build()
        } else {
            CommandButton.Builder(CommandButton.ICON_PLUS_CIRCLE_UNFILLED)
                .setCustomIconResId(R.drawable.ic_notif_favorite_add)
                .setDisplayName(getString(R.string.notif_action_add_favorite))
                .setSessionCommand(SessionCommand(ACTION_TOGGLE_FAVORITE, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .setEnabled(true)
                .build()
        }

        val repeatButton = when (player.repeatMode) {
            Player.REPEAT_MODE_ALL -> CommandButton.Builder(CommandButton.ICON_REPEAT_ALL)
                .setCustomIconResId(R.drawable.ic_notif_repeat_all)
                .setDisplayName(getString(R.string.notif_action_repeat_all))
                .setSessionCommand(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .setEnabled(true)
                .build()
            Player.REPEAT_MODE_ONE -> CommandButton.Builder(CommandButton.ICON_REPEAT_ONE)
                .setCustomIconResId(R.drawable.ic_notif_repeat_one)
                .setDisplayName(getString(R.string.notif_action_repeat_one))
                .setSessionCommand(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .setEnabled(true)
                .build()
            else -> CommandButton.Builder(CommandButton.ICON_REPEAT_OFF)
                .setCustomIconResId(R.drawable.ic_notif_repeat_off)
                .setDisplayName(getString(R.string.notif_action_repeat_off))
                .setSessionCommand(SessionCommand(ACTION_CYCLE_REPEAT, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .setEnabled(true)
                .build()
        }

        val shuffleButton = if (player.shuffleModeEnabled) {
            CommandButton.Builder(CommandButton.ICON_SHUFFLE_ON)
                .setCustomIconResId(R.drawable.ic_notif_shuffle_on)
                .setDisplayName(getString(R.string.notif_action_shuffle_on))
                .setSessionCommand(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .setEnabled(true)
                .build()
        } else {
            CommandButton.Builder(CommandButton.ICON_SHUFFLE_OFF)
                .setCustomIconResId(R.drawable.ic_notif_shuffle_off)
                .setDisplayName(getString(R.string.notif_action_shuffle_off))
                .setSessionCommand(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .setEnabled(true)
                .build()
        }

        // Order prioritized for Android 13+ MediaStyle card (Spotify-inspired):
        // Favorite (⊕ / ✓) + Repeat (↻ / ↻1) sit cleanly beside transport controls, with Shuffle
        // automatically promoted whenever the backward slot isn't needed or on wider surfaces.
        return listOf(favoriteButton, repeatButton, shuffleButton)
    }

    @OptIn(UnstableApi::class)
    private fun refreshNotificationButtons() {
        val session = mediaSession ?: return
        session.setMediaButtonPreferences(buildNotificationButtons(session.player))
    }

    private fun syncFavoriteForActiveMediaItem(player: Player): Boolean {
        val activeId = player.currentMediaItem?.mediaId?.toLongOrNull()
        val container = (application as? AfterLifeApplication)?.container
        val resolved = when {
            activeId == null -> false
            activeId > 0L -> favoriteByTrackId[activeId]
                ?: (container?.playbackController?.uiState?.value?.currentTrack
                    ?.takeIf { it.id == activeId }?.isFavorite == true)
            else -> container?.playbackController?.uiState?.value?.currentTrack
                ?.takeIf { it.id == activeId }?.isFavorite == true
        }
        val changed = resolved != isCurrentTrackFavorite
        isCurrentTrackFavorite = resolved
        return changed
    }

    private fun handleToggleFavorite(player: Player) {
        val activeId = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val newFavorite = !isCurrentTrackFavorite
        isCurrentTrackFavorite = newFavorite
        refreshNotificationButtons()

        val container = (application as? AfterLifeApplication)?.container ?: return
        serviceScope.launch {
            val currentTrack = container.playbackController.uiState.value.currentTrack
                ?.takeIf { it.id == activeId }
            if (activeId > 0L) {
                runCatching { container.musicRepository.setFavorite(activeId, newFavorite) }
                if (currentTrack != null) {
                    container.playbackController.onTrackUpdated(
                        currentTrack.copy(
                            isFavorite = newFavorite,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            } else if (currentTrack != null) {
                container.playbackController.onTrackUpdated(
                    currentTrack.copy(isFavorite = newFavorite)
                )
            }
        }
    }

    private fun handleCycleRepeat(player: Player) {
        val nextPlayerMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        player.repeatMode = nextPlayerMode
        refreshNotificationButtons()

        val nextState = when (nextPlayerMode) {
            Player.REPEAT_MODE_ALL -> RepeatModeState.ALL
            Player.REPEAT_MODE_ONE -> RepeatModeState.ONE
            else -> RepeatModeState.OFF
        }
        val prefs = (application as? AfterLifeApplication)?.container?.playbackPreferences
        if (prefs != null) {
            serviceScope.launch {
                runCatching { prefs.setRepeatMode(nextState) }
            }
        }
    }

    private fun handleToggleShuffle(player: Player) {
        val nextShuffle = !player.shuffleModeEnabled
        player.shuffleModeEnabled = nextShuffle
        refreshNotificationButtons()

        val prefs = (application as? AfterLifeApplication)?.container?.playbackPreferences
        if (prefs != null) {
            serviceScope.launch {
                runCatching { prefs.setShuffleEnabled(nextShuffle) }
            }
        }
    }

    private fun createNotificationChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.notification_channel_description)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    @UnstableApi
    private class BoundedMediaBitmapLoader(
        private val context: Context,
        private val executor: ListeningExecutorService,
        private val maxDimensionPx: Int,
        private val bitmapConfig: Bitmap.Config
    ) : BitmapLoader {

        override fun supportsMimeType(mimeType: String): Boolean {
            return mimeType.startsWith("image/", ignoreCase = true)
        }

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
            return executor.submit(Callable {
                decodeSampledBytes(data)
                    ?: NotificationArtworkFallback.renderAtmosphericBackdrop(
                        seed = data.size.toString(),
                        sizePx = maxDimensionPx,
                        config = bitmapConfig
                    )
            })
        }

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
            return executor.submit(Callable {
                if (NotificationArtworkFallback.isFallbackUri(uri)) {
                    val seed = uri.getQueryParameter("seed").orEmpty().ifBlank { uri.toString() }
                    return@Callable NotificationArtworkFallback.renderAtmosphericBackdrop(
                        seed = seed,
                        sizePx = maxDimensionPx,
                        config = bitmapConfig
                    )
                }
                val decoded = runCatching {
                    val bytes = readUriBytes(uri) ?: return@runCatching null
                    decodeSampledBytes(bytes)
                }.getOrNull()

                // Never fail into an empty gray notification card if a remote cover fails offline
                decoded ?: NotificationArtworkFallback.renderAtmosphericBackdrop(
                    seed = uri.toString(),
                    sizePx = maxDimensionPx,
                    config = bitmapConfig
                )
            })
        }

        private fun readUriBytes(uri: Uri): ByteArray? {
            return when (uri.scheme?.lowercase()) {
                "file" -> {
                    val file = uri.path?.let(::File) ?: return null
                    if (file.exists() && file.length() in 1L..MAX_ARTWORK_BYTES) {
                        file.inputStream().use { readBoundedBytes(it, MAX_ARTWORK_BYTES.toInt()) }
                    } else null
                }
                "content" -> {
                    context.contentResolver.openInputStream(uri)?.use {
                        readBoundedBytes(it, MAX_ARTWORK_BYTES.toInt())
                    }
                }
                "http", "https" -> {
                    val conn = (URL(uri.toString()).openConnection() as? HttpURLConnection)
                        ?: return null
                    try {
                        conn.connectTimeout = 8_000
                        conn.readTimeout = 10_000
                        conn.instanceFollowRedirects = true
                        if (conn.responseCode in 200..299) {
                            val declaredLength = conn.contentLengthLong
                            if (declaredLength > MAX_ARTWORK_BYTES) return null
                            conn.inputStream.use { readBoundedBytes(it, MAX_ARTWORK_BYTES.toInt()) }
                        } else null
                    } finally {
                        conn.disconnect()
                    }
                }
                else -> null
            }
        }

        private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buffer, 0, read)
            }
            return out.toByteArray().takeIf { it.isNotEmpty() }
        }

        private fun decodeSampledBytes(bytes: ByteArray): Bitmap? {
            if (bytes.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxDim / sampleSize > maxDimensionPx * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize.coerceAtLeast(1)
                inPreferredConfig = bitmapConfig
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }

        companion object {
            private const val MAX_ARTWORK_BYTES = 6L * 1024L * 1024L
        }
    }

    companion object {
        const val CHANNEL_ID = "afterlife_media_playback"
        const val EXTRA_OPEN_NOW_PLAYING = "extra_open_now_playing"
        const val ACTION_TOGGLE_FAVORITE = "com.example.afterlife.ACTION_TOGGLE_FAVORITE"
        const val ACTION_CYCLE_REPEAT = "com.example.afterlife.ACTION_CYCLE_REPEAT"
        const val ACTION_TOGGLE_SHUFFLE = "com.example.afterlife.ACTION_TOGGLE_SHUFFLE"
    }
}
