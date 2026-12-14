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
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.MainActivity
import com.example.R
import com.example.data.api.AfterLifeApiRepository
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import com.example.AfterLifeApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Dedicated Android Foreground MediaSessionService backed by Jetpack Media3 ExoPlayer.
 * Ensures smooth background audio playback and direct HTTP 206 byte-range streaming without
 * downloading full files, automatic audio focus & headphone-unplug handling, shuffle/repeat
 * state synchronization, and a persistent MediaStyle notification with low-memory 256px RGB_565
 * artwork loading.
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var bitmapLoaderExecutor: ListeningExecutorService? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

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

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityPendingIntent)
            .setBitmapLoader(boundedBitmapLoader)
            .build()

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.notification_channel_name)
            .build()
        notificationProvider.setSmallIcon(R.drawable.ic_notification_music)
        setMediaNotificationProvider(notificationProvider)

        val prefs = (application as? AfterLifeApplication)?.container?.playbackPreferences
        if (prefs != null) {
            serviceScope.launch {
                prefs.settingsFlow
                    .map { it.pauseOnHeadsetDisconnect }
                    .distinctUntilChanged()
                    .collect { pauseOnDisconnect ->
                        player.setHandleAudioBecomingNoisy(pauseOnDisconnect)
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
                    ?: throw IOException("Could not decode artwork bytes")
            })
        }

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
            return executor.submit(Callable {
                val bytes = readUriBytes(uri)
                    ?: throw IOException("Could not read artwork URI: $uri")
                decodeSampledBytes(bytes)
                    ?: throw IOException("Could not decode artwork URI: $uri")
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
        private const val NOTIFICATION_ARTWORK_MAX_PX = 512
    }
}
