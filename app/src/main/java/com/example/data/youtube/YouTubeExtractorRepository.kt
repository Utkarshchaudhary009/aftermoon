package com.example.data.youtube

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.atomic.AtomicBoolean

data class YtSearchResult(
    val videoUrl: String,
    val title: String,
    val uploader: String,
    val durationSeconds: Long,
    val thumbnailUrl: String?,
    val viewCount: Long
)

data class YtAudioCandidate(
    val streamUrl: String,
    val fileExtension: String,
    val bitrateKbps: Int,
    val userAgent: String,
    val sourceLabel: String
)

data class YtResolvedAudio(
    val videoUrl: String,
    val title: String,
    val uploader: String,
    val durationSeconds: Long,
    val thumbnailUrl: String?,
    val candidates: List<YtAudioCandidate>
)

/**
 * Multi-tier YouTube search and audio stream resolver designed to handle YouTube's
 * SignInConfirmNotBotException ("Sign in to confirm that you're not a bot") on cloud/VPN IPs:
 *   Tier 1: InnerTube ANDROID_VR client (direct audio formats, avoids web bot checks)
 *   Tier 2: InnerTube TVHTML5_SIMPLY_EMBEDDED_PLAYER client
 *   Tier 3: NewPipeExtractor full extractor
 *   Tier 4: Resilient public Piped & Invidious HTTPS API mirrors
 * Also supports direct HTTPS audio file URLs (.mp3, .m4a, .flac, .ogg, .wav).
 */
class YouTubeExtractorRepository(
    private val okHttpClient: OkHttpClient
) {
    private val initialized = AtomicBoolean(false)

    private fun ensureInitialized() {
        if (initialized.compareAndSet(false, true)) {
            NewPipe.init(
                OkHttpNewPipeDownloader(okHttpClient),
                Localization.DEFAULT,
                ContentCountry.DEFAULT
            )
        }
    }

    fun isYouTubeUrl(input: String): Boolean {
        val parsed = input.trim().toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        return parsed.host.lowercase() in ALLOWED_YOUTUBE_HOSTS
    }

    fun isDirectAudioUrl(input: String): Boolean {
        val parsed = input.trim().toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val pathExt = parsed.encodedPath.substringAfterLast('.', "").lowercase()
        return pathExt in DIRECT_AUDIO_EXTENSIONS
    }

    fun extractVideoId(url: String): String? {
        val parsed = url.trim().toHttpUrlOrNull() ?: return null
        val host = parsed.host.lowercase()
        if (host !in ALLOWED_YOUTUBE_HOSTS) return null

        if (host == "youtu.be") {
            return parsed.pathSegments.firstOrNull()?.takeIf { VIDEO_ID_REGEX.matches(it) }
        }
        parsed.queryParameter("v")?.takeIf { VIDEO_ID_REGEX.matches(it) }?.let { return it }

        val segments = parsed.pathSegments
        if (segments.size >= 2 && segments[0] in setOf("shorts", "embed", "live", "v")) {
            return segments[1].takeIf { VIDEO_ID_REGEX.matches(it) }
        }
        return null
    }

    suspend fun searchYouTube(query: String): Result<List<YtSearchResult>> = withContext(Dispatchers.IO) {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return@withContext Result.success(emptyList())

        if (isDirectAudioUrl(cleaned)) {
            val fileName = cleaned.toHttpUrlOrNull()?.pathSegments?.lastOrNull()
                ?.substringBeforeLast('.')
                ?.replace('_', ' ')
                ?.replace('-', ' ')
                ?.trim()
                .orEmpty()
                .ifBlank { "Direct Audio Track" }
            return@withContext Result.success(
                listOf(
                    YtSearchResult(
                        videoUrl = cleaned,
                        title = fileName,
                        uploader = "Direct Audio Link",
                        durationSeconds = 0L,
                        thumbnailUrl = null,
                        viewCount = 0L
                    )
                )
            )
        }

        if (isYouTubeUrl(cleaned)) {
            val videoId = extractVideoId(cleaned)
            val resolved = resolveBestAudioStream(cleaned).getOrNull()
            if (resolved != null) {
                return@withContext Result.success(
                    listOf(
                        YtSearchResult(
                            videoUrl = resolved.videoUrl,
                            title = resolved.title,
                            uploader = resolved.uploader,
                            durationSeconds = resolved.durationSeconds,
                            thumbnailUrl = resolved.thumbnailUrl,
                            viewCount = 0L
                        )
                    )
                )
            }
            if (videoId != null) {
                return@withContext Result.success(
                    listOf(
                        YtSearchResult(
                            videoUrl = "https://www.youtube.com/watch?v=$videoId",
                            title = "YouTube Audio ($videoId)",
                            uploader = "YouTube",
                            durationSeconds = 0L,
                            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                            viewCount = 0L
                        )
                    )
                )
            }
        }

        runCatching {
            ensureInitialized()
            val extractor = ServiceList.YouTube.getSearchExtractor(cleaned)
            extractor.fetchPage()
            extractor.initialPage.items
                .filterIsInstance<StreamInfoItem>()
                .filter { !it.isShortFormContent && it.duration > 0 }
                .take(15)
                .map { item ->
                    val thumb = item.thumbnails.maxByOrNull { it.width * it.height }?.url
                    YtSearchResult(
                        videoUrl = item.url,
                        title = item.name,
                        uploader = item.uploaderName.orEmpty().ifBlank { "YouTube" },
                        durationSeconds = item.duration,
                        thumbnailUrl = thumb,
                        viewCount = item.viewCount
                    )
                }
        }
    }

    suspend fun resolveBestAudioStream(videoUrl: String): Result<YtResolvedAudio> = withContext(Dispatchers.IO) {
        if (isDirectAudioUrl(videoUrl)) {
            val parsed = videoUrl.toHttpUrlOrNull()!!
            val ext = parsed.encodedPath.substringAfterLast('.', "mp3").lowercase()
            val title = parsed.pathSegments.lastOrNull()?.substringBeforeLast('.')
                ?.replace('_', ' ')?.trim().orEmpty().ifBlank { "Direct Audio Track" }
            return@withContext Result.success(
                YtResolvedAudio(
                    videoUrl = videoUrl,
                    title = title,
                    uploader = parsed.host,
                    durationSeconds = 0L,
                    thumbnailUrl = null,
                    candidates = listOf(
                        YtAudioCandidate(
                            streamUrl = videoUrl,
                            fileExtension = ext,
                            bitrateKbps = 192,
                            userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                            sourceLabel = "Direct HTTPS"
                        )
                    )
                )
            )
        }

        val videoId = extractVideoId(videoUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported YouTube link."))

        val candidates = mutableListOf<YtAudioCandidate>()
        var metaTitle = ""
        var metaUploader = ""
        var metaDuration = 0L
        var metaThumb: String? = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        val errors = mutableListOf<String>()

        // Tier 1: InnerTube ANDROID_VR (avoids web LOGIN_REQUIRED bot-checks on many IPs)
        runCatching { resolveViaInnerTubeAndroidVr(videoId) }
            .onSuccess { res ->
                if (metaTitle.isBlank()) metaTitle = res.title
                if (metaUploader.isBlank()) metaUploader = res.uploader
                if (metaDuration <= 0L) metaDuration = res.durationSeconds
                if (res.thumbnailUrl != null) metaThumb = res.thumbnailUrl
                candidates.addAll(res.candidates)
            }
            .onFailure {
                Log.w(TAG, "ANDROID_VR tier skipped: ${it.message}")
                errors.add("VR: ${it.message}")
            }

        // Tier 2: InnerTube TVHTML5_SIMPLY_EMBEDDED_PLAYER
        if (candidates.isEmpty()) {
            runCatching { resolveViaInnerTubeTvEmbedded(videoId) }
                .onSuccess { res ->
                    if (metaTitle.isBlank()) metaTitle = res.title
                    if (metaUploader.isBlank()) metaUploader = res.uploader
                    if (metaDuration <= 0L) metaDuration = res.durationSeconds
                    if (res.thumbnailUrl != null) metaThumb = res.thumbnailUrl
                    candidates.addAll(res.candidates)
                }
                .onFailure {
                    Log.w(TAG, "TV_EMBEDDED tier skipped: ${it.message}")
                    errors.add("TV: ${it.message}")
                }
        }

        // Tier 3: NewPipeExtractor (great on residential mobile/Wi-Fi networks)
        if (candidates.isEmpty()) {
            runCatching { resolveViaNewPipe(videoUrl) }
                .onSuccess { res ->
                    if (metaTitle.isBlank()) metaTitle = res.title
                    if (metaUploader.isBlank()) metaUploader = res.uploader
                    if (metaDuration <= 0L) metaDuration = res.durationSeconds
                    if (res.thumbnailUrl != null) metaThumb = res.thumbnailUrl
                    candidates.addAll(res.candidates)
                }
                .onFailure {
                    Log.w(TAG, "NewPipe tier skipped: ${it.message}")
                    errors.add("NewPipe: ${it.message}")
                }
        }

        // Tier 4: Public Piped & Invidious HTTPS mirrors (bypasses datacenter IP bot blocks)
        if (candidates.isEmpty()) {
            runCatching { resolveViaPublicMirrors(videoId) }
                .onSuccess { res ->
                    if (metaTitle.isBlank()) metaTitle = res.title
                    if (metaUploader.isBlank()) metaUploader = res.uploader
                    if (metaDuration <= 0L) metaDuration = res.durationSeconds
                    if (res.thumbnailUrl != null) metaThumb = res.thumbnailUrl
                    candidates.addAll(res.candidates)
                }
                .onFailure {
                    Log.w(TAG, "Public mirror tier skipped: ${it.message}")
                    errors.add("Mirrors: ${it.message}")
                }
        }

        val validHttpsCandidates = candidates
            .filter { it.streamUrl.toHttpUrlOrNull()?.isHttps == true }
            .distinctBy { it.streamUrl }

        if (validHttpsCandidates.isEmpty()) {
            val isBotBlocked = errors.any {
                it.contains("LOGIN_REQUIRED", ignoreCase = true) ||
                    it.contains("not a bot", ignoreCase = true) ||
                    it.contains("SignInConfirmNotBot", ignoreCase = true)
            }
            val friendlyMsg = if (isBotBlocked) {
                "YouTube temporarily blocked anonymous access from this network IP (common on cloud emulators or VPNs). Try disabling VPN, switching to mobile data/Wi-Fi, retrying in a moment, or pasting a direct HTTPS audio link."
            } else {
                "Could not extract a downloadable audio stream right now. Please retry or try another result."
            }
            return@withContext Result.failure(IllegalStateException(friendlyMsg))
        }

        Result.success(
            YtResolvedAudio(
                videoUrl = "https://www.youtube.com/watch?v=$videoId",
                title = metaTitle.ifBlank { "YouTube Track" },
                uploader = metaUploader.ifBlank { "Unknown Artist" },
                durationSeconds = metaDuration,
                thumbnailUrl = metaThumb,
                candidates = validHttpsCandidates
            )
        )
    }

    private fun resolveViaInnerTubeAndroidVr(videoId: String): YtResolvedAudio {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().apply {
                        put("clientName", "ANDROID_VR")
                        put("clientVersion", ANDROID_VR_VERSION)
                        put("deviceMake", "Oculus")
                        put("deviceModel", "Quest 3")
                        put("osName", "Android")
                        put("osVersion", "12L")
                        put("androidSdkVersion", 32)
                        put("userAgent", ANDROID_VR_USER_AGENT)
                        put("hl", "en")
                        put("gl", "US")
                    }
                )
            )
        }
        return executeInnerTubePlayerRequest(
            payload = payload,
            userAgent = ANDROID_VR_USER_AGENT,
            clientNameId = "28",
            clientVersion = ANDROID_VR_VERSION,
            sourceLabel = "InnerTube ANDROID_VR"
        )
    }

    private fun resolveViaInnerTubeTvEmbedded(videoId: String): YtResolvedAudio {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            put(
                "context",
                JSONObject().apply {
                    put(
                        "client",
                        JSONObject().apply {
                            put("clientName", "TVHTML5_SIMPLY_EMBEDDED_PLAYER")
                            put("clientVersion", "2.0")
                            put("hl", "en")
                            put("gl", "US")
                        }
                    )
                    put(
                        "thirdParty",
                        JSONObject().put("embedUrl", "https://www.youtube.com")
                    )
                }
            )
        }
        return executeInnerTubePlayerRequest(
            payload = payload,
            userAgent = OkHttpNewPipeDownloader.USER_AGENT,
            clientNameId = "85",
            clientVersion = "2.0",
            sourceLabel = "InnerTube TV_EMBEDDED"
        )
    }

    private fun executeInnerTubePlayerRequest(
        payload: JSONObject,
        userAgent: String,
        clientNameId: String,
        clientVersion: String,
        sourceLabel: String
    ): YtResolvedAudio {
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(body)
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/json")
            .header("X-YouTube-Client-Name", clientNameId)
            .header("X-YouTube-Client-Version", clientVersion)
            .header("Origin", "https://www.youtube.com")
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("$sourceLabel returned HTTP ${response.code}")
            }
            val raw = response.body?.string().orEmpty()
            val json = JSONObject(raw)

            val playability = json.optJSONObject("playabilityStatus")
            val status = playability?.optString("status").orEmpty()
            if (status != "OK") {
                val reason = playability?.optString("reason").orEmpty()
                throw IllegalStateException("$status: $reason")
            }

            val videoDetails = json.optJSONObject("videoDetails")
            val title = videoDetails?.optString("title").orEmpty()
            val author = videoDetails?.optString("author").orEmpty()
            val durationSec = videoDetails?.optString("lengthSeconds")?.toLongOrNull() ?: 0L
            val thumbs = videoDetails?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            var thumbUrl: String? = null
            if (thumbs != null && thumbs.length() > 0) {
                thumbUrl = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url")
            }

            val streamingData = json.optJSONObject("streamingData")
                ?: throw IllegalStateException("Missing streamingData")

            val parsedCandidates = mutableListOf<YtAudioCandidate>()
            val adaptiveFormats = streamingData.optJSONArray("adaptiveFormats")
            if (adaptiveFormats != null) {
                for (i in 0 until adaptiveFormats.length()) {
                    val fmt = adaptiveFormats.optJSONObject(i) ?: continue
                    val mime = fmt.optString("mimeType").lowercase()
                    val url = fmt.optString("url")
                    if (url.isBlank() || !mime.startsWith("audio/")) continue
                    val ext = when {
                        mime.contains("mp4") || mime.contains("m4a") -> "m4a"
                        mime.contains("webm") -> "webm"
                        mime.contains("ogg") -> "ogg"
                        else -> "m4a"
                    }
                    val bitrateKbps = (fmt.optInt("bitrate", 128_000) / 1000).coerceAtLeast(32)
                    parsedCandidates.add(
                        YtAudioCandidate(
                            streamUrl = url,
                            fileExtension = ext,
                            bitrateKbps = bitrateKbps,
                            userAgent = userAgent,
                            sourceLabel = sourceLabel
                        )
                    )
                }
            }

            if (parsedCandidates.isEmpty()) {
                throw IllegalStateException("No direct audio URLs returned by $sourceLabel")
            }

            val sorted = parsedCandidates.sortedWith(
                compareByDescending<YtAudioCandidate> { it.fileExtension == "m4a" }
                    .thenByDescending { it.bitrateKbps }
            )

            return YtResolvedAudio(
                videoUrl = "https://www.youtube.com/watch?v=${videoDetails?.optString("videoId").orEmpty()}",
                title = title,
                uploader = author,
                durationSeconds = durationSec,
                thumbnailUrl = thumbUrl,
                candidates = sorted
            )
        }
    }

    private fun resolveViaNewPipe(videoUrl: String): YtResolvedAudio {
        ensureInitialized()
        val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
        val audioStreams = info.audioStreams.filter { !it.content.isNullOrBlank() }
        val sorted = sortAudioStreams(audioStreams)
        if (sorted.isEmpty()) {
            throw IllegalStateException("No downloadable audio stream found via NewPipe")
        }
        val thumb = info.thumbnails.maxByOrNull { it.width * it.height }?.url
        return YtResolvedAudio(
            videoUrl = info.url,
            title = info.name,
            uploader = info.uploaderName.orEmpty().ifBlank { "Unknown Artist" },
            durationSeconds = info.duration,
            thumbnailUrl = thumb,
            candidates = sorted.map { stream ->
                YtAudioCandidate(
                    streamUrl = stream.content,
                    fileExtension = stream.format?.suffix?.lowercase()?.takeIf { it.isNotBlank() } ?: "m4a",
                    bitrateKbps = stream.averageBitrate.coerceAtLeast(64),
                    userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                    sourceLabel = "NewPipeExtractor"
                )
            }
        )
    }

    private fun resolveViaPublicMirrors(videoId: String): YtResolvedAudio {
        // Try Piped HTTPS mirrors first
        for (base in PIPED_MIRRORS) {
            val attempt = runCatching {
                val request = Request.Builder()
                    .url("$base/streams/$videoId")
                    .header("User-Agent", OkHttpNewPipeDownloader.USER_AGENT)
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                    val json = JSONObject(response.body?.string().orEmpty())
                    val streams = json.optJSONArray("audioStreams")
                        ?: throw IllegalStateException("No audioStreams")
                    val list = mutableListOf<YtAudioCandidate>()
                    for (i in 0 until streams.length()) {
                        val s = streams.optJSONObject(i) ?: continue
                        val url = s.optString("url")
                        if (url.isBlank()) continue
                        val mime = s.optString("mimeType").lowercase()
                        val ext = if (mime.contains("mp4") || mime.contains("m4a")) "m4a" else "webm"
                        val kbps = (s.optInt("bitrate", 128_000) / 1000).coerceAtLeast(32)
                        list.add(
                            YtAudioCandidate(
                                streamUrl = url,
                                fileExtension = ext,
                                bitrateKbps = kbps,
                                userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                                sourceLabel = "Piped Mirror"
                            )
                        )
                    }
                    if (list.isEmpty()) throw IllegalStateException("Empty Piped streams")
                    val sorted = list.sortedWith(
                        compareByDescending<YtAudioCandidate> { it.fileExtension == "m4a" }
                            .thenByDescending { it.bitrateKbps }
                    )
                    YtResolvedAudio(
                        videoUrl = "https://www.youtube.com/watch?v=$videoId",
                        title = json.optString("title"),
                        uploader = json.optString("uploader"),
                        durationSeconds = json.optLong("duration", 0L),
                        thumbnailUrl = json.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                        candidates = sorted
                    )
                }
            }.getOrNull()
            if (attempt != null) return attempt
        }

        // Try Invidious HTTPS mirrors next
        for (base in INVIDIOUS_MIRRORS) {
            val attempt = runCatching {
                val request = Request.Builder()
                    .url("$base/api/v1/videos/$videoId")
                    .header("User-Agent", OkHttpNewPipeDownloader.USER_AGENT)
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                    val json = JSONObject(response.body?.string().orEmpty())
                    val formats = json.optJSONArray("adaptiveFormats")
                        ?: throw IllegalStateException("No adaptiveFormats")
                    val list = mutableListOf<YtAudioCandidate>()
                    for (i in 0 until formats.length()) {
                        val f = formats.optJSONObject(i) ?: continue
                        val type = f.optString("type").lowercase()
                        val url = f.optString("url")
                        if (url.isBlank() || !type.startsWith("audio/")) continue
                        val ext = if (type.contains("mp4") || type.contains("m4a")) "m4a" else "webm"
                        val kbps = (f.optString("bitrate").toIntOrNull() ?: 128_000) / 1000
                        list.add(
                            YtAudioCandidate(
                                streamUrl = url,
                                fileExtension = ext,
                                bitrateKbps = kbps.coerceAtLeast(32),
                                userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                                sourceLabel = "Invidious Mirror"
                            )
                        )
                    }
                    if (list.isEmpty()) throw IllegalStateException("Empty Invidious streams")
                    val sorted = list.sortedWith(
                        compareByDescending<YtAudioCandidate> { it.fileExtension == "m4a" }
                            .thenByDescending { it.bitrateKbps }
                    )
                    YtResolvedAudio(
                        videoUrl = "https://www.youtube.com/watch?v=$videoId",
                        title = json.optString("title"),
                        uploader = json.optString("author"),
                        durationSeconds = json.optLong("lengthSeconds", 0L),
                        thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                        candidates = sorted
                    )
                }
            }.getOrNull()
            if (attempt != null) return attempt
        }

        throw IllegalStateException("All public relay mirrors unavailable")
    }

    private fun sortAudioStreams(streams: List<AudioStream>): List<AudioStream> {
        return streams.sortedWith(
            compareByDescending<AudioStream> { it.format?.suffix.equals("m4a", ignoreCase = true) }
                .thenByDescending { it.averageBitrate }
        )
    }

    companion object {
        private const val TAG = "YouTubeExtractorRepo"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ANDROID_VR_VERSION = "1.65.10"
        private const val ANDROID_VR_USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val ALLOWED_YOUTUBE_HOSTS = setOf(
            "youtube.com",
            "www.youtube.com",
            "m.youtube.com",
            "music.youtube.com",
            "youtu.be"
        )
        private val DIRECT_AUDIO_EXTENSIONS = setOf("mp3", "m4a", "flac", "ogg", "opus", "wav", "aac")

        private val PIPED_MIRRORS = listOf(
            "https://api.piped.private.coffee",
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de"
        )
        private val INVIDIOUS_MIRRORS = listOf(
            "https://inv.nadeko.net",
            "https://yewtu.be",
            "https://invidious.nerdvpn.de"
        )
    }
}
