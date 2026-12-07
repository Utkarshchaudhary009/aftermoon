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
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URLEncoder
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
    val sourceLabel: String,
    val refererUrl: String? = null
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
 * Multi-tier audio search & stream resolver engineered to survive YouTube's
 * SignInConfirmNotBotException on cloud emulators, VPNs, and flagged IPs:
 *   Tier 1: InnerTube ANDROID_VR client
 *   Tier 2: InnerTube TVHTML5_SIMPLY_EMBEDDED_PLAYER client
 *   Tier 3: NewPipeExtractor (YouTube)
 *   Tier 4: Automatic Web Search -> open first website -> first audio link (> 1 min, < 5 min)
 *   Tier 5: Public Piped & Invidious HTTPS mirrors
 *   Tier 6: NewPipeExtractor SoundCloud progressive MP3/M4A match
 *   Tier 7: Official Audius public open-audio MP3 API
 *   Tier 8: Internet Archive open audio API
 * Also supports direct HTTPS audio URLs (.mp3, .m4a, .flac, .ogg, .wav).
 */
class YouTubeExtractorRepository(
    private val okHttpClient: OkHttpClient
) {
    private val initialized = AtomicBoolean(false)
    private val webAudioSearchResolver = WebAudioSearchResolver(okHttpClient)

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

    fun isSoundCloudUrl(input: String): Boolean {
        val parsed = input.trim().toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val host = parsed.host.lowercase()
        return host == "soundcloud.com" || host == "www.soundcloud.com" || host == "m.soundcloud.com"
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

        if (isSoundCloudUrl(cleaned)) {
            val scResolved = runCatching { resolveSoundCloudUrl(cleaned) }.getOrNull()
            if (scResolved != null) {
                return@withContext Result.success(
                    listOf(
                        YtSearchResult(
                            videoUrl = scResolved.videoUrl,
                            title = scResolved.title,
                            uploader = scResolved.uploader,
                            durationSeconds = scResolved.durationSeconds,
                            thumbnailUrl = scResolved.thumbnailUrl,
                            viewCount = 0L
                        )
                    )
                )
            }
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
                val oEmbed = runCatching { fetchYouTubeOEmbed(videoId) }.getOrNull()
                return@withContext Result.success(
                    listOf(
                        YtSearchResult(
                            videoUrl = "https://www.youtube.com/watch?v=$videoId",
                            title = oEmbed?.first?.takeIf { it.isNotBlank() } ?: "YouTube Audio ($videoId)",
                            uploader = oEmbed?.second?.takeIf { it.isNotBlank() } ?: "YouTube",
                            durationSeconds = 0L,
                            thumbnailUrl = oEmbed?.third ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                            viewCount = 0L
                        )
                    )
                )
            }
        }

        val ytAttempt = runCatching {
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
        if (ytAttempt.isSuccess && ytAttempt.getOrDefault(emptyList()).isNotEmpty()) {
            return@withContext ytAttempt
        }

        // Fallback search via SoundCloud & Audius if YouTube search itself is blocked
        val scFallback = runCatching { searchSoundCloudItems(cleaned) }.getOrDefault(emptyList())
        if (scFallback.isNotEmpty()) {
            return@withContext Result.success(scFallback)
        }
        val audiusFallback = runCatching { searchAudiusItems(cleaned) }.getOrDefault(emptyList())
        if (audiusFallback.isNotEmpty()) {
            return@withContext Result.success(audiusFallback)
        }
        ytAttempt
    }

    suspend fun resolveBestAudioStream(
        videoUrl: String,
        fallbackTitle: String = "",
        fallbackArtist: String = ""
    ): Result<YtResolvedAudio> = withContext(Dispatchers.IO) {
        if (isDirectAudioUrl(videoUrl)) {
            val parsed = videoUrl.toHttpUrlOrNull()!!
            val ext = parsed.encodedPath.substringAfterLast('.', "mp3").lowercase()
            val title = fallbackTitle.ifBlank {
                parsed.pathSegments.lastOrNull()?.substringBeforeLast('.')
                    ?.replace('_', ' ')?.trim().orEmpty().ifBlank { "Direct Audio Track" }
            }
            return@withContext Result.success(
                YtResolvedAudio(
                    videoUrl = videoUrl,
                    title = title,
                    uploader = fallbackArtist.ifBlank { parsed.host },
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

        if (videoUrl.startsWith(AUDIUS_TRACK_PREFIX)) {
            val trackId = videoUrl.removePrefix(AUDIUS_TRACK_PREFIX)
            return@withContext Result.success(
                YtResolvedAudio(
                    videoUrl = videoUrl,
                    title = fallbackTitle.ifBlank { "Audius Track" },
                    uploader = fallbackArtist.ifBlank { "Audius Artist" },
                    durationSeconds = 0L,
                    thumbnailUrl = null,
                    candidates = AUDIUS_HOSTS.map { host ->
                        YtAudioCandidate(
                            streamUrl = "$host/v1/tracks/$trackId/stream?app_name=AfterLife",
                            fileExtension = "mp3",
                            bitrateKbps = 320,
                            userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                            sourceLabel = "Audius Open API"
                        )
                    }
                )
            )
        }

        if (isSoundCloudUrl(videoUrl)) {
            return@withContext runCatching { resolveSoundCloudUrl(videoUrl) }
        }

        val videoId = extractVideoId(videoUrl)
        val candidates = mutableListOf<YtAudioCandidate>()
        var metaTitle = fallbackTitle
        var metaUploader = fallbackArtist
        var metaDuration = 0L
        var metaThumb: String? = videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
        val errors = mutableListOf<String>()

        if (videoId != null) {
            // Tier 1: InnerTube ANDROID_VR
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

            // Tier 3: NewPipeExtractor (YouTube)
            if (candidates.isEmpty()) {
                runCatching { resolveViaNewPipeYouTube(videoUrl) }
                    .onSuccess { res ->
                        if (metaTitle.isBlank()) metaTitle = res.title
                        if (metaUploader.isBlank()) metaUploader = res.uploader
                        if (metaDuration <= 0L) metaDuration = res.durationSeconds
                        if (res.thumbnailUrl != null) metaThumb = res.thumbnailUrl
                        candidates.addAll(res.candidates)
                    }
                    .onFailure {
                        Log.w(TAG, "NewPipe YouTube tier skipped: ${it.message}")
                        errors.add("NewPipe: ${it.message}")
                    }
            }
        }

        // If YouTube Tiers 1-3 failed and we don't yet have a clean title (e.g., raw pasted YT URL),
        // fetch YouTube oEmbed (public JSON metadata endpoint, never IP bot-blocked).
        if (candidates.isEmpty() && videoId != null &&
            (metaTitle.isBlank() || metaTitle.startsWith("YouTube Audio ("))
        ) {
            runCatching { fetchYouTubeOEmbed(videoId) }.getOrNull()?.let { (oTitle, oAuthor, oThumb) ->
                if (oTitle.isNotBlank()) metaTitle = oTitle
                if (oAuthor.isNotBlank()) metaUploader = oAuthor
                if (oThumb != null) metaThumb = oThumb
            }
        }

        // Build progressive search queries (Title + Primary Artist -> Title-only -> Full clean)
        val fallbackQueries = buildFallbackQueries(metaTitle, metaUploader)

        // Tier 4 (right after YouTube Tiers 1-3): Search the web, open first matching website,
        // and pick the first direct audio link strictly between > 1 min and < 5 min.
        if (candidates.isEmpty() && fallbackQueries.isNotEmpty()) {
            runCatching {
                webAudioSearchResolver.resolveFirstMatchingAudio(
                    queries = fallbackQueries,
                    fallbackTitle = metaTitle,
                    fallbackArtist = metaUploader
                )
            }.onSuccess { res ->
                if (res != null) {
                    Log.i(TAG, "Resolved audio via Tier 4 Web Search (${res.durationSeconds}s)")
                    if (metaTitle.isBlank()) metaTitle = res.title
                    if (metaUploader.isBlank()) metaUploader = res.uploader
                    if (metaDuration <= 0L) metaDuration = res.durationSeconds
                    candidates.addAll(res.candidates)
                }
            }.onFailure {
                Log.w(TAG, "Web search tier skipped: ${it.message}")
                errors.add("WebSearch: ${it.message}")
            }
        }

        // Tier 5: Public Piped & Invidious HTTPS mirrors
        if (candidates.isEmpty() && videoId != null) {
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

        // Tier 6: SoundCloud progressive MP3/M4A match via NewPipeExtractor
        if (candidates.isEmpty() && fallbackQueries.isNotEmpty()) {
            for (fallbackQuery in fallbackQueries) {
                if (candidates.isNotEmpty()) break
                runCatching { resolveViaSoundCloudSearch(fallbackQuery) }
                    .onSuccess { res ->
                        Log.i(TAG, "Resolved audio via SoundCloud fallback for \"$fallbackQuery\"")
                        if (metaTitle.isBlank()) metaTitle = res.title
                        if (metaUploader.isBlank()) metaUploader = res.uploader
                        if (metaDuration <= 0L) metaDuration = res.durationSeconds
                        if (metaThumb == null && res.thumbnailUrl != null) metaThumb = res.thumbnailUrl
                        candidates.addAll(res.candidates)
                    }
                    .onFailure {
                        Log.w(TAG, "SoundCloud fallback skipped for \"$fallbackQuery\": ${it.message}")
                        errors.add("SoundCloud($fallbackQuery): ${it.message}")
                    }
            }
        }

        // Tier 7: Official Audius open-audio MP3 API
        if (candidates.isEmpty() && fallbackQueries.isNotEmpty()) {
            for (fallbackQuery in fallbackQueries) {
                if (candidates.isNotEmpty()) break
                runCatching { resolveViaAudiusSearch(fallbackQuery) }
                    .onSuccess { res ->
                        Log.i(TAG, "Resolved audio via Audius fallback for \"$fallbackQuery\"")
                        if (metaTitle.isBlank()) metaTitle = res.title
                        if (metaUploader.isBlank()) metaUploader = res.uploader
                        if (metaDuration <= 0L) metaDuration = res.durationSeconds
                        if (metaThumb == null && res.thumbnailUrl != null) metaThumb = res.thumbnailUrl
                        candidates.addAll(res.candidates)
                    }
                    .onFailure {
                        Log.w(TAG, "Audius fallback skipped for \"$fallbackQuery\": ${it.message}")
                        errors.add("Audius($fallbackQuery): ${it.message}")
                    }
            }
        }

        // Tier 8: Internet Archive Open Audio API
        if (candidates.isEmpty() && fallbackQueries.isNotEmpty()) {
            for (fallbackQuery in fallbackQueries.take(2)) {
                if (candidates.isNotEmpty()) break
                runCatching { resolveViaInternetArchiveSearch(fallbackQuery) }
                    .onSuccess { res ->
                        Log.i(TAG, "Resolved audio via Internet Archive fallback for \"$fallbackQuery\"")
                        if (metaTitle.isBlank()) metaTitle = res.title
                        if (metaUploader.isBlank()) metaUploader = res.uploader
                        if (metaDuration <= 0L) metaDuration = res.durationSeconds
                        if (metaThumb == null && res.thumbnailUrl != null) metaThumb = res.thumbnailUrl
                        candidates.addAll(res.candidates)
                    }
                    .onFailure {
                        Log.w(TAG, "Internet Archive fallback skipped for \"$fallbackQuery\": ${it.message}")
                        errors.add("Archive($fallbackQuery): ${it.message}")
                    }
            }
        }

        val validHttpsCandidates = candidates
            .filter { it.streamUrl.toHttpUrlOrNull()?.isHttps == true }
            .distinctBy { it.streamUrl }

        if (validHttpsCandidates.isEmpty()) {
            val friendlyMsg =
                "YouTube blocked this network IP and no automatic web or fallback stream matched (1–5 min). Tap the globe icon to pick a link in the Web Browser."
            return@withContext Result.failure(IllegalStateException(friendlyMsg))
        }

        Result.success(
            YtResolvedAudio(
                videoUrl = videoId?.let { "https://www.youtube.com/watch?v=$it" } ?: videoUrl,
                title = metaTitle.ifBlank { "Offline Track" },
                uploader = metaUploader.ifBlank { "Unknown Artist" },
                durationSeconds = metaDuration,
                thumbnailUrl = metaThumb,
                candidates = validHttpsCandidates
            )
        )
    }

    /**
     * Second-chance stream recovery when primary YouTube candidates fail during HTTP download
     * (e.g., googlevideo.com returning HTTP 403 on cloud emulator/VPN IPs).
     */
    suspend fun resolveFallbackAudioStreams(
        title: String,
        artist: String
    ): List<YtAudioCandidate> = withContext(Dispatchers.IO) {
        val queries = buildFallbackQueries(title, artist)
        if (queries.isEmpty()) return@withContext emptyList()
        val recovered = mutableListOf<YtAudioCandidate>()
        runCatching {
            webAudioSearchResolver.resolveFirstMatchingAudio(
                queries = queries,
                fallbackTitle = title,
                fallbackArtist = artist
            )
        }.onSuccess { res ->
            if (res != null) recovered.addAll(res.candidates)
        }
        if (recovered.isEmpty()) {
            for (query in queries) {
                if (recovered.isNotEmpty()) break
                runCatching { resolveViaSoundCloudSearch(query) }
                    .onSuccess { recovered.addAll(it.candidates) }
            }
        }
        if (recovered.isEmpty()) {
            for (query in queries) {
                if (recovered.isNotEmpty()) break
                runCatching { resolveViaAudiusSearch(query) }
                    .onSuccess { recovered.addAll(it.candidates) }
            }
        }
        if (recovered.isEmpty()) {
            for (query in queries.take(2)) {
                if (recovered.isNotEmpty()) break
                runCatching { resolveViaInternetArchiveSearch(query) }
                    .onSuccess { recovered.addAll(it.candidates) }
            }
        }
        recovered
            .filter { it.streamUrl.toHttpUrlOrNull()?.isHttps == true }
            .distinctBy { it.streamUrl }
    }

    private fun fetchYouTubeOEmbed(videoId: String): Triple<String, String, String?>? {
        val encodedWatch = URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", "UTF-8")
        val request = Request.Builder()
            .url("https://www.youtube.com/oembed?url=$encodedWatch&format=json")
            .header("Accept", "application/json")
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val json = JSONObject(response.body?.string().orEmpty())
            val title = json.optString("title").trim()
            val author = json.optString("author_name").trim()
            val thumb = json.optString("thumbnail_url").takeIf { it.isNotBlank() }
            return Triple(title, author, thumb)
        }
    }

    private fun resolveViaSoundCloudSearch(query: String): YtResolvedAudio {
        ensureInitialized()
        val extractor = ServiceList.SoundCloud.getSearchExtractor(query)
        extractor.fetchPage()
        val items = extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .filter { it.duration > 35 } // Skip 30-second Go+ previews
            .ifEmpty { extractor.initialPage.items.filterIsInstance<StreamInfoItem>().filter { it.duration > 0 } }
            .take(5)

        for (item in items) {
            val resolved = runCatching { resolveSoundCloudUrl(item.url) }.getOrNull()
            if (resolved != null && resolved.candidates.isNotEmpty()) {
                return resolved
            }
        }
        throw IllegalStateException("No progressive SoundCloud stream found for $query")
    }

    private fun searchSoundCloudItems(query: String): List<YtSearchResult> {
        ensureInitialized()
        val extractor = ServiceList.SoundCloud.getSearchExtractor(query)
        extractor.fetchPage()
        return extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .filter { it.duration > 0 }
            .take(12)
            .map { item ->
                val thumb = item.thumbnails.maxByOrNull { it.width * it.height }?.url
                YtSearchResult(
                    videoUrl = item.url,
                    title = item.name,
                    uploader = item.uploaderName.orEmpty().ifBlank { "SoundCloud" },
                    durationSeconds = item.duration,
                    thumbnailUrl = thumb,
                    viewCount = item.viewCount
                )
            }
    }

    private fun resolveSoundCloudUrl(trackUrl: String): YtResolvedAudio {
        ensureInitialized()
        val info = StreamInfo.getInfo(ServiceList.SoundCloud, trackUrl)
        val progressive = info.audioStreams.filter {
            !it.content.isNullOrBlank() &&
                it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
        }
        if (progressive.isEmpty()) {
            throw IllegalStateException("SoundCloud track has no progressive audio stream")
        }
        val sorted = progressive.sortedWith(
            compareByDescending<AudioStream> {
                it.format?.suffix.equals("mp3", ignoreCase = true) ||
                    it.format?.suffix.equals("m4a", ignoreCase = true)
            }.thenByDescending { it.averageBitrate }
        )
        val thumb = info.thumbnails.maxByOrNull { it.width * it.height }?.url
        return YtResolvedAudio(
            videoUrl = info.url,
            title = info.name,
            uploader = info.uploaderName.orEmpty().ifBlank { "SoundCloud" },
            durationSeconds = info.duration,
            thumbnailUrl = thumb,
            candidates = sorted.map { stream ->
                YtAudioCandidate(
                    streamUrl = stream.content,
                    fileExtension = stream.format?.suffix?.lowercase()?.takeIf { it.isNotBlank() } ?: "mp3",
                    bitrateKbps = stream.averageBitrate.coerceAtLeast(128),
                    userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                    sourceLabel = "SoundCloud"
                )
            }
        )
    }

    private fun searchAudiusItemsWithHost(query: String): Pair<String, List<YtSearchResult>> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        for (host in AUDIUS_HOSTS) {
            val found = runCatching {
                val request = Request.Builder()
                    .url("$host/v1/tracks/search?query=$encoded&app_name=AfterLife&limit=10")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val json = JSONObject(response.body?.string().orEmpty())
                    val data = json.optJSONArray("data") ?: return@use emptyList<YtSearchResult>()
                    val results = mutableListOf<YtSearchResult>()
                    for (i in 0 until data.length()) {
                        val track = data.optJSONObject(i) ?: continue
                        val id = track.optString("id")
                        if (id.isBlank()) continue
                        val artwork = track.optJSONObject("artwork")
                        val thumb = artwork?.optString("480x480")?.takeIf { it.isNotBlank() }
                            ?: artwork?.optString("150x150")?.takeIf { it.isNotBlank() }
                        val user = track.optJSONObject("user")
                        results.add(
                            YtSearchResult(
                                videoUrl = "$AUDIUS_TRACK_PREFIX$id",
                                title = track.optString("title").ifBlank { "Audius Track" },
                                uploader = user?.optString("name").orEmpty().ifBlank { "Audius Artist" },
                                durationSeconds = track.optLong("duration", 0L),
                                thumbnailUrl = thumb,
                                viewCount = track.optLong("play_count", 0L)
                            )
                        )
                    }
                    results
                }
            }.getOrNull()
            if (!found.isNullOrEmpty()) {
                return host to found
            }
        }
        return AUDIUS_HOSTS.first() to emptyList()
    }

    private fun searchAudiusItems(query: String): List<YtSearchResult> {
        return searchAudiusItemsWithHost(query).second
    }

    private fun resolveViaAudiusSearch(query: String): YtResolvedAudio {
        val (host, items) = searchAudiusItemsWithHost(query)
        val best = items.firstOrNull { it.durationSeconds >= 30 } ?: items.firstOrNull()
            ?: throw IllegalStateException("No Audius track matched $query")
        val trackId = best.videoUrl.removePrefix(AUDIUS_TRACK_PREFIX)
        val streamUrl = "$host/v1/tracks/$trackId/stream?app_name=AfterLife"
        return YtResolvedAudio(
            videoUrl = best.videoUrl,
            title = best.title,
            uploader = best.uploader,
            durationSeconds = best.durationSeconds,
            thumbnailUrl = best.thumbnailUrl,
            candidates = listOf(
                YtAudioCandidate(
                    streamUrl = streamUrl,
                    fileExtension = "mp3",
                    bitrateKbps = 320,
                    userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                    sourceLabel = "Audius Open API"
                )
            )
        )
    }

    private fun resolveViaInternetArchiveSearch(query: String): YtResolvedAudio {
        val sanitized = query.replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (sanitized.isBlank()) throw IllegalStateException("Empty Archive query")

        val encodedQuery = URLEncoder.encode("$sanitized AND mediatype:audio", "UTF-8")
        val searchUrl =
            "https://archive.org/advancedsearch.php?q=$encodedQuery&fl[]=identifier&fl[]=title&fl[]=creator&rows=5&output=json"
        val searchReq = Request.Builder()
            .url(searchUrl)
            .header("Accept", "application/json")
            .header("User-Agent", OkHttpNewPipeDownloader.USER_AGENT)
            .get()
            .build()

        val docs = okHttpClient.newCall(searchReq).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Archive search HTTP ${resp.code}")
            val json = JSONObject(resp.body?.string().orEmpty())
            val docsArr = json.optJSONObject("response")?.optJSONArray("docs")
                ?: throw IllegalStateException("No Archive docs")
            val list = mutableListOf<Triple<String, String, String>>()
            for (i in 0 until docsArr.length()) {
                val doc = docsArr.optJSONObject(i) ?: continue
                val id = doc.optString("identifier").trim()
                if (id.isBlank()) continue
                val title = doc.optString("title").trim().ifBlank { sanitized }
                val creator = doc.optString("creator").trim().ifBlank { "Internet Archive" }
                list.add(Triple(id, title, creator))
            }
            list
        }

        for ((identifier, title, creator) in docs) {
            val metaReq = Request.Builder()
                .url("https://archive.org/metadata/${URLEncoder.encode(identifier, "UTF-8")}")
                .header("Accept", "application/json")
                .header("User-Agent", OkHttpNewPipeDownloader.USER_AGENT)
                .get()
                .build()

            val candidate = runCatching {
                okHttpClient.newCall(metaReq).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val metaJson = JSONObject(resp.body?.string().orEmpty())
                    val files = metaJson.optJSONArray("files") ?: return@use null
                    var bestFile: Pair<String, String>? = null
                    var bestScore = -1
                    var bestDuration = 0L
                    for (i in 0 until files.length()) {
                        val file = files.optJSONObject(i) ?: continue
                        val name = file.optString("name").trim()
                        if (name.isBlank()) continue
                        val ext = name.substringAfterLast('.', "").lowercase()
                        if (ext !in setOf("mp3", "m4a", "ogg")) continue
                        val sizeBytes = file.optString("size").toLongOrNull() ?: 0L
                        if (sizeBytes in 1L..150_000L || sizeBytes > 65_000_000L) continue
                        val score = when (ext) {
                            "mp3" -> 3
                            "m4a" -> 2
                            else -> 1
                        }
                        if (score > bestScore) {
                            bestScore = score
                            bestFile = name to ext
                            bestDuration = file.optString("length").toDoubleOrNull()?.toLong() ?: 0L
                        }
                    }
                    val chosen = bestFile ?: return@use null
                    val encodedPath = chosen.first.split('/').joinToString("/") { segment ->
                        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
                    }
                    val streamUrl = "https://archive.org/download/$identifier/$encodedPath"
                    YtResolvedAudio(
                        videoUrl = "https://archive.org/details/$identifier",
                        title = title,
                        uploader = creator,
                        durationSeconds = bestDuration,
                        thumbnailUrl = "https://archive.org/services/img/$identifier",
                        candidates = listOf(
                            YtAudioCandidate(
                                streamUrl = streamUrl,
                                fileExtension = chosen.second,
                                bitrateKbps = 192,
                                userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                                sourceLabel = "Internet Archive"
                            )
                        )
                    )
                }
            }.getOrNull()

            if (candidate != null) return candidate
        }
        throw IllegalStateException("No playable Internet Archive audio found for $query")
    }

    private fun buildFallbackQueries(rawTitle: String, rawArtist: String): List<String> {
        val cleanedTitle = rawTitle
            .replace(
                Regex(
                    "\\([^)]*(official|video|audio|lyric|hd|4k|hq|visualizer|mv|remaster|live|from |feat|ft\\.|soundtrack|version|edit|radio)[^)]*\\)",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(
                Regex(
                    "\\[[^\\]]*(official|video|audio|lyric|hd|4k|hq|visualizer|mv|remaster|live|from |feat|ft\\.)[^\\]]*\\]",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("(?i)\\b(official music video|official video|official audio|lyric video|lyrics|full song|4k|hd)\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        val primaryArtist = rawArtist
            .split(Regex("[,;&]|(?i)\\b(feat\\.?|ft\\.?|featuring|with)\\b"))
            .firstOrNull()
            .orEmpty()
            .replace(Regex("(?i)\\b(topic|vevo|official|youtube)\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        val fullClean = buildCleanAudioQuery(rawTitle, rawArtist)
        val queries = linkedSetOf<String>()
        if (cleanedTitle.isNotBlank() && primaryArtist.isNotBlank() &&
            !cleanedTitle.contains(primaryArtist, ignoreCase = true)
        ) {
            queries.add("$cleanedTitle $primaryArtist".take(80))
        }
        if (cleanedTitle.isNotBlank()) {
            queries.add(cleanedTitle.take(80))
        }
        if (fullClean.isNotBlank()) {
            queries.add(fullClean)
        }
        return queries.toList()
    }

    private fun buildCleanAudioQuery(rawTitle: String, rawArtist: String): String {
        val cleanedTitle = rawTitle
            .replace(Regex("\\([^)]*(official|video|audio|lyric|hd|4k|hq|visualizer|mv|remaster|live)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[[^\\]]*(official|video|audio|lyric|hd|4k|hq|visualizer|mv|remaster|live)[^\\]]*\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("(?i)\\b(official music video|official video|official audio|lyric video|lyrics|full song|4k|hd)\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val cleanedArtist = rawArtist
            .replace(Regex("(?i)\\b(topic|vevo|official|youtube)\\b"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return when {
            cleanedTitle.isBlank() -> cleanedArtist
            cleanedArtist.isBlank() || cleanedTitle.contains(cleanedArtist, ignoreCase = true) -> cleanedTitle
            else -> "$cleanedTitle $cleanedArtist"
        }.take(80)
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

    private fun resolveViaNewPipeYouTube(videoUrl: String): YtResolvedAudio {
        ensureInitialized()
        val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
        val audioStreams = info.audioStreams.filter {
            !it.content.isNullOrBlank() &&
                it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
        }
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
        private const val AUDIUS_TRACK_PREFIX = "audius://track/"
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
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.leptons.xyz",
            "https://pipedapi.nosebs.ru",
            "https://pipedapi.adminforge.de",
            "https://api.piped.yt",
            "https://api.piped.private.coffee"
        )
        private val INVIDIOUS_MIRRORS = listOf(
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://yewtu.be",
            "https://invidious.privacydev.net"
        )
        private val AUDIUS_HOSTS = listOf(
            "https://api.audius.co",
            "https://discoveryprovider.audius.co",
            "https://discoveryprovider2.audius.co"
        )
    }
}
