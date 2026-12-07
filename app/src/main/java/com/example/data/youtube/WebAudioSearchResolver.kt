package com.example.data.youtube

import android.media.MediaMetadataRetriever
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Automatic Web Search Audio Resolver triggered right after YouTube Tiers 1–3 fail.
 *
 * Flow:
 * 1. Searches the web (DuckDuckGo HTML -> Bing HTML -> Yahoo HTML fallback) for the song.
 * 2. Opens the first matching public HTTPS website (and checks up to the first 4 results if needed).
 * 3. Extracts direct HTTPS audio links (.mp3, .m4a, .ogg, .aac, .flac, .wav) — following up to
 *    2 same-origin download sub-links if the landing page links to a dedicated download page.
 * 4. Verifies each audio link's duration via HEAD + MediaMetadataRetriever / MP3 frame header
 *    and selects the FIRST valid audio link strictly between > 1 minute (61s) and < 5 minutes (299s).
 */
class WebAudioSearchResolver(
    okHttpClient: OkHttpClient
) {
    private val client: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun resolveFirstMatchingAudio(
        queries: List<String>,
        fallbackTitle: String,
        fallbackArtist: String
    ): YtResolvedAudio? = withContext(Dispatchers.IO) {
        for (rawQuery in queries.take(2)) {
            val cleaned = rawQuery.trim()
            if (cleaned.isBlank()) continue

            val siteUrls = searchWebResultUrls("$cleaned mp3 download")
            if (siteUrls.isEmpty()) continue

            // Open the first website (and advance through up to 4 sites if none match 1–5 min)
            for (siteUrl in siteUrls.take(MAX_SITES_TO_INSPECT)) {
                val match = runCatching {
                    inspectSiteForAudio(
                        siteUrl = siteUrl,
                        fallbackTitle = fallbackTitle.ifBlank { cleaned },
                        fallbackArtist = fallbackArtist
                    )
                }.getOrNull()
                if (match != null) {
                    Log.i(
                        TAG,
                        "Web search matched ${match.candidates.first().streamUrl} (${match.durationSeconds}s) from $siteUrl"
                    )
                    return@withContext match
                }
            }
        }
        null
    }

    private suspend fun inspectSiteForAudio(
        siteUrl: String,
        fallbackTitle: String,
        fallbackArtist: String
    ): YtResolvedAudio? {
        val parsedSite = siteUrl.toHttpUrlOrNull() ?: return null
        if (!isSafePublicHttpsUrl(parsedSite)) return null

        val pageResult = fetchHtmlPage(parsedSite) ?: return null
        val (finalUrl, html) = pageResult

        // 1. Check direct audio links right on the first opened website
        val directLinks = extractDirectAudioUrls(html, finalUrl)
        for (audioUrl in directLinks.take(MAX_AUDIO_LINKS_PER_PAGE)) {
            val verified = verifyAudioDurationInRange(audioUrl, refererUrl = finalUrl.toString())
            if (verified != null) {
                return buildResolvedAudio(
                    pageUrl = finalUrl,
                    audioUrl = verified.finalUrl,
                    ext = verified.extension,
                    durationSec = verified.durationSeconds,
                    bitrateKbps = verified.bitrateKbps,
                    title = fallbackTitle,
                    artist = fallbackArtist
                )
            }
        }

        // 2. If the landing page is a song page linking to a download subpage, follow up to 2
        // same-origin download subpages to grab the direct audio file.
        val subPages = extractSameOriginDownloadPages(html, finalUrl)
        for (subPage in subPages.take(MAX_SUBPAGE_HOPS)) {
            val subResult = fetchHtmlPage(subPage) ?: continue
            val (subFinalUrl, subHtml) = subResult
            val subDirectLinks = extractDirectAudioUrls(subHtml, subFinalUrl)
            for (audioUrl in subDirectLinks.take(MAX_AUDIO_LINKS_PER_PAGE)) {
                val verified = verifyAudioDurationInRange(audioUrl, refererUrl = subFinalUrl.toString())
                if (verified != null) {
                    return buildResolvedAudio(
                        pageUrl = subFinalUrl,
                        audioUrl = verified.finalUrl,
                        ext = verified.extension,
                        durationSec = verified.durationSeconds,
                        bitrateKbps = verified.bitrateKbps,
                        title = fallbackTitle,
                        artist = fallbackArtist
                    )
                }
            }
        }

        return null
    }

    private fun buildResolvedAudio(
        pageUrl: HttpUrl,
        audioUrl: String,
        ext: String,
        durationSec: Long,
        bitrateKbps: Int,
        title: String,
        artist: String
    ): YtResolvedAudio {
        return YtResolvedAudio(
            videoUrl = pageUrl.toString(),
            title = title.ifBlank { "Offline Track" },
            uploader = artist.ifBlank { pageUrl.host },
            durationSeconds = durationSec,
            thumbnailUrl = null,
            candidates = listOf(
                YtAudioCandidate(
                    streamUrl = audioUrl,
                    fileExtension = ext,
                    bitrateKbps = bitrateKbps.coerceIn(64, 320),
                    userAgent = BROWSER_USER_AGENT,
                    sourceLabel = "Web Search (${pageUrl.host})",
                    refererUrl = pageUrl.toString()
                )
            )
        )
    }

    private fun searchWebResultUrls(query: String): List<String> {
        val encoded = URLEncoder.encode(query, "UTF-8")

        // 1. DuckDuckGo HTML search
        val ddgUrls = runCatching {
            val html = fetchSearchEngineHtml("https://html.duckduckgo.com/html/?q=$encoded")
            if (html != null) parseDuckDuckGoUrls(html) else emptyList()
        }.getOrDefault(emptyList())
        if (ddgUrls.isNotEmpty()) return ddgUrls

        // 2. Bing HTML search fallback
        val bingUrls = runCatching {
            val html = fetchSearchEngineHtml("https://www.bing.com/search?q=$encoded")
            if (html != null) parseGenericSearchResultUrls(html) else emptyList()
        }.getOrDefault(emptyList())
        if (bingUrls.isNotEmpty()) return bingUrls

        // 3. Yahoo HTML search fallback
        return runCatching {
            val html = fetchSearchEngineHtml("https://search.yahoo.com/search?p=$encoded")
            if (html != null) parseYahooUrls(html) else emptyList()
        }.getOrDefault(emptyList())
    }

    private fun fetchSearchEngineHtml(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()
        return client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            readBoundedBody(resp, MAX_HTML_BYTES)
        }
    }

    private fun parseDuckDuckGoUrls(html: String): List<String> {
        val results = linkedSetOf<String>()
        // DDG HTML wraps result URLs in uddg=<encoded> redirect links
        for (match in DDG_UDDG_REGEX.findAll(html)) {
            val encodedTarget = match.groupValues[1]
            val decoded = runCatching { URLDecoder.decode(encodedTarget, "UTF-8") }.getOrNull() ?: continue
            if (isCandidateWebsiteUrl(decoded)) results.add(decoded)
        }
        // Also check direct result__a hrefs
        for (match in DDG_RESULT_HREF_REGEX.findAll(html)) {
            val href = decodeHtmlEntities(match.groupValues[1])
            if (isCandidateWebsiteUrl(href)) results.add(href)
        }
        return results.toList()
    }

    private fun parseYahooUrls(html: String): List<String> {
        val results = linkedSetOf<String>()
        for (match in YAHOO_RU_REGEX.findAll(html)) {
            val decoded = runCatching { URLDecoder.decode(match.groupValues[1], "UTF-8") }.getOrNull() ?: continue
            if (isCandidateWebsiteUrl(decoded)) results.add(decoded)
        }
        if (results.isEmpty()) {
            results.addAll(parseGenericSearchResultUrls(html))
        }
        return results.toList()
    }

    private fun parseGenericSearchResultUrls(html: String): List<String> {
        val results = linkedSetOf<String>()
        for (match in GENERIC_HREF_REGEX.findAll(html)) {
            val href = decodeHtmlEntities(match.groupValues[1])
            if (isCandidateWebsiteUrl(href)) results.add(href)
        }
        return results.toList()
    }

    private fun isCandidateWebsiteUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val host = parsed.host.lowercase()
        if (SKIPPED_SEARCH_HOSTS.any { skipped -> host == skipped || host.endsWith(".$skipped") }) {
            return false
        }
        // Skip direct non-web assets like images/stylesheets
        val lowerPath = parsed.encodedPath.lowercase()
        if (lowerPath.endsWith(".jpg") || lowerPath.endsWith(".png") ||
            lowerPath.endsWith(".svg") || lowerPath.endsWith(".css") ||
            lowerPath.endsWith(".js") || lowerPath.endsWith(".pdf")
        ) {
            return false
        }
        return true
    }

    private fun fetchHtmlPage(url: HttpUrl): Pair<HttpUrl, String>? {
        if (!isSafePublicHttpsUrl(url)) return null
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()
        return client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val finalUrl = resp.request.url
            if (!isSafePublicHttpsUrl(finalUrl)) return@use null
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.isNotBlank() && !contentType.contains("html") && !contentType.contains("text")) {
                return@use null
            }
            val html = readBoundedBody(resp, MAX_HTML_BYTES) ?: return@use null
            finalUrl to html
        }
    }

    private fun extractDirectAudioUrls(html: String, baseUrl: HttpUrl): List<HttpUrl> {
        val found = linkedSetOf<HttpUrl>()

        fun tryAdd(raw: String) {
            val cleaned = decodeHtmlEntities(raw).trim()
                .replace("\\/", "/")
            if (cleaned.isBlank() || cleaned.startsWith("javascript:", ignoreCase = true) || cleaned.startsWith("data:", ignoreCase = true)) {
                return
            }
            val resolved = baseUrl.resolve(cleaned) ?: return
            if (!resolved.isHttps) return
            if (!DIRECT_AUDIO_EXT_REGEX.containsMatchIn(resolved.toString())) return
            if (isSafePublicHttpsUrl(resolved)) {
                found.add(resolved)
            }
        }

        // 1. Check <audio>/<source> src and <a href> attributes first (preserve page order)
        for (match in ATTR_URL_REGEX.findAll(html)) {
            val candidate = match.groupValues[1]
            if (DIRECT_AUDIO_EXT_REGEX.containsMatchIn(candidate)) {
                tryAdd(candidate)
            }
        }

        // 2. Also extract absolute HTTPS audio links embedded inside inline JSON/scripts
        for (match in INLINE_HTTPS_AUDIO_REGEX.findAll(html)) {
            tryAdd(match.value)
        }

        return found.toList()
    }

    private fun extractSameOriginDownloadPages(html: String, baseUrl: HttpUrl): List<HttpUrl> {
        val pages = linkedSetOf<HttpUrl>()
        val baseHost = baseUrl.host.lowercase()
        for (match in ANCHOR_HREF_REGEX.findAll(html)) {
            val rawHref = decodeHtmlEntities(match.groupValues[1]).trim()
            if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:", ignoreCase = true)) {
                continue
            }
            val resolved = baseUrl.resolve(rawHref) ?: continue
            if (!resolved.isHttps || resolved.host.lowercase() != baseHost) continue
            if (resolved == baseUrl) continue
            if (DIRECT_AUDIO_EXT_REGEX.containsMatchIn(resolved.toString())) continue

            val pathLower = resolved.encodedPath.lowercase()
            val fullLower = resolved.toString().lowercase()
            val looksLikeDownloadLink = fullLower.contains("download") ||
                pathLower.contains("mp3") ||
                pathLower.contains("song") ||
                pathLower.contains("file") ||
                pathLower.contains("dl")
            if (looksLikeDownloadLink && isSafePublicHttpsUrl(resolved)) {
                pages.add(resolved)
            }
        }
        return pages.toList()
    }

    private data class VerifiedAudioCandidate(
        val finalUrl: String,
        val extension: String,
        val durationSeconds: Long,
        val bitrateKbps: Int
    )

    /**
     * Checks that [audioUrl] returns a real audio stream and has a duration strictly
     * greater than 1 minute (> 60s) and less than 5 minutes (< 300s).
     */
    private suspend fun verifyAudioDurationInRange(
        audioUrl: HttpUrl,
        refererUrl: String
    ): VerifiedAudioCandidate? {
        if (!isSafePublicHttpsUrl(audioUrl)) return null

        // Step A: Fast HEAD probe to validate content-type and content-length
        var finalUrl = audioUrl
        var contentLength = -1L
        var contentType = ""
        var headOk = false

        val headReq = Request.Builder()
            .url(audioUrl)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Referer", refererUrl)
            .head()
            .build()

        runCatching {
            client.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    finalUrl = resp.request.url
                    contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    contentType = resp.header("Content-Type").orEmpty().lowercase()
                    headOk = true
                }
            }
        }

        if (!isSafePublicHttpsUrl(finalUrl)) return null

        if (headOk) {
            if (contentType.contains("text/html") ||
                contentType.contains("application/xhtml") ||
                contentType.contains("image/") ||
                contentType.contains("video/")
            ) {
                return null
            }
            // Reject obviously tiny clips (< 250 KB) or overly long mixes (> 30 MB)
            if (contentLength in 1L..250_000L || contentLength > 30_000_000L) {
                return null
            }
        }

        val ext = guessExtension(finalUrl, contentType)

        // Step B: Probe exact duration via MediaMetadataRetriever (timeout-protected)
        val retrieverDurationSec = probeDurationWithRetriever(
            url = finalUrl.toString(),
            refererUrl = refererUrl
        )
        if (retrieverDurationSec != null) {
            if (retrieverDurationSec in MIN_DURATION_SEC..MAX_DURATION_SEC) {
                val estBitrate = if (contentLength > 0L && retrieverDurationSec > 0L) {
                    ((contentLength * 8L) / (retrieverDurationSec * 1000L)).toInt().coerceIn(64, 320)
                } else {
                    192
                }
                return VerifiedAudioCandidate(
                    finalUrl = finalUrl.toString(),
                    extension = ext,
                    durationSeconds = retrieverDurationSec,
                    bitrateKbps = estBitrate
                )
            }
            // Duration was accurately measured and fell outside >1 min .. <5 min -> reject!
            return null
        }

        // Step C: Fallback lightweight 64 KB range probe for MP3 frame bitrate + total length
        val rangeProbe = probeMp3DurationWithRange(finalUrl, refererUrl, contentLength)
        if (rangeProbe != null) {
            val (estDurationSec, bitrateKbps) = rangeProbe
            if (estDurationSec in MIN_DURATION_SEC..MAX_DURATION_SEC) {
                return VerifiedAudioCandidate(
                    finalUrl = finalUrl.toString(),
                    extension = ext,
                    durationSeconds = estDurationSec,
                    bitrateKbps = bitrateKbps
                )
            }
        }

        return null
    }

    private suspend fun probeDurationWithRetriever(
        url: String,
        refererUrl: String
    ): Long? {
        return withTimeoutOrNull(6_000L) {
            withContext(Dispatchers.IO) {
                val retriever = MediaMetadataRetriever()
                try {
                    val headers = mapOf(
                        "User-Agent" to BROWSER_USER_AGENT,
                        "Referer" to refererUrl
                    )
                    retriever.setDataSource(url, headers)
                    val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()
                    if (ms != null && ms > 0L) ms / 1000L else null
                } catch (_: Exception) {
                    null
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }
    }

    private fun probeMp3DurationWithRange(
        url: HttpUrl,
        refererUrl: String,
        knownTotalBytes: Long
    ): Pair<Long, Int>? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Referer", refererUrl)
            .header("Range", "bytes=0-65535")
            .get()
            .build()

        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html") || contentType.contains("application/xhtml")) {
                    return@use null
                }
                val totalBytes = parseTotalBytesFromRange(resp.header("Content-Range"))
                    ?: resp.header("Content-Length")?.toLongOrNull()
                    ?: knownTotalBytes
                if (totalBytes <= 250_000L || totalBytes > 30_000_000L) return@use null

                val chunk = readBoundedBytes(resp, 65_536) ?: return@use null
                if (chunk.size < 4) return@use null

                val bitrateKbps = parseFirstMpegAudioBitrateKbps(chunk)
                if (bitrateKbps != null && bitrateKbps in 32..320) {
                    val durationSec = (totalBytes * 8L) / (bitrateKbps * 1000L)
                    durationSec to bitrateKbps
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun parseTotalBytesFromRange(contentRange: String?): Long? {
        if (contentRange.isNullOrBlank()) return null
        val slash = contentRange.lastIndexOf('/')
        if (slash < 0) return null
        return contentRange.substring(slash + 1).trim().toLongOrNull()
    }

    /**
     * Parses the first valid MPEG-1 Layer III (MP3) frame header after skipping any ID3v2 tag
     * to determine the track's bitrate in kbps.
     */
    private fun parseFirstMpegAudioBitrateKbps(bytes: ByteArray): Int? {
        var offset = 0
        if (bytes.size >= 10 &&
            bytes[0] == 'I'.code.toByte() &&
            bytes[1] == 'D'.code.toByte() &&
            bytes[2] == '3'.code.toByte()
        ) {
            val tagSize = ((bytes[6].toInt() and 0x7F) shl 21) or
                ((bytes[7].toInt() and 0x7F) shl 14) or
                ((bytes[8].toInt() and 0x7F) shl 7) or
                (bytes[9].toInt() and 0x7F)
            offset = (10 + tagSize).coerceAtMost(bytes.size)
        }

        val mpeg1Layer3Bitrates = intArrayOf(
            0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0
        )
        val mpeg2Layer3Bitrates = intArrayOf(
            0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0
        )

        var i = offset
        while (i + 3 < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                val versionBits = (b1 ushr 3) and 0x03
                val layerBits = (b1 ushr 1) and 0x03
                val b2 = bytes[i + 2].toInt() and 0xFF
                val bitrateIdx = (b2 ushr 4) and 0x0F
                val sampleIdx = (b2 ushr 2) and 0x03
                if (versionBits != 1 && layerBits == 1 && bitrateIdx in 1..14 && sampleIdx != 3) {
                    val kbps = if (versionBits == 3) {
                        mpeg1Layer3Bitrates[bitrateIdx]
                    } else {
                        mpeg2Layer3Bitrates[bitrateIdx]
                    }
                    if (kbps > 0) return kbps
                }
            }
            i++
        }
        return null
    }

    private fun guessExtension(url: HttpUrl, contentType: String): String {
        val match = DIRECT_AUDIO_EXT_REGEX.find(url.toString())
        if (match != null) return match.groupValues[1].lowercase()
        return when {
            contentType.contains("mpeg") || contentType.contains("mp3") -> "mp3"
            contentType.contains("mp4") || contentType.contains("m4a") || contentType.contains("aac") -> "m4a"
            contentType.contains("ogg") || contentType.contains("opus") -> "ogg"
            contentType.contains("flac") -> "flac"
            contentType.contains("wav") -> "wav"
            else -> "mp3"
        }
    }

    private fun readBoundedBody(response: okhttp3.Response, maxBytes: Int): String? {
        val bytes = readBoundedBytes(response, maxBytes) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }

    private fun readBoundedBytes(response: okhttp3.Response, maxBytes: Int): ByteArray? {
        val stream = response.body?.byteStream() ?: return null
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (total < maxBytes) {
            val toRead = (maxBytes - total).coerceAtMost(buf.size)
            val n = stream.read(buf, 0, toRead)
            if (n == -1) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun isSafePublicHttpsUrl(url: HttpUrl): Boolean {
        if (!url.isHttps) return false
        val host = url.host.lowercase()
        if (host.isBlank() || host == "localhost" || host.endsWith(".local")) return false
        val blockedIp = runCatching {
            val addr = InetAddress.getByName(host)
            addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
        }.getOrDefault(true)
        return !blockedIp
    }

    private fun decodeHtmlEntities(raw: String): String {
        return raw
            .replace("&amp;", "&")
            .replace("&#x2F;", "/")
            .replace("&#47;", "/")
            .replace("&quot;", "\"")
    }

    companion object {
        private const val TAG = "WebAudioSearchResolver"

        // Strictly more than 1 minute (> 60s) and less than 5 minutes (< 300s)
        private const val MIN_DURATION_SEC = 61L
        private const val MAX_DURATION_SEC = 299L

        private const val MAX_SITES_TO_INSPECT = 4
        private const val MAX_SUBPAGE_HOPS = 2
        private const val MAX_AUDIO_LINKS_PER_PAGE = 8
        private const val MAX_HTML_BYTES = 512 * 1024

        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private val DDG_UDDG_REGEX = Regex("""uddg=([^&"'<>\\s]+)""")
        private val DDG_RESULT_HREF_REGEX = Regex("""class="result__a"[^>]*href="([^"]+)"""")
        private val YAHOO_RU_REGEX = Regex("""/RU=([^/]+)/RK=""")
        private val GENERIC_HREF_REGEX = Regex("""<a[^>]+href="(https://[^"]+)"[^>]*>""", RegexOption.IGNORE_CASE)
        private val ANCHOR_HREF_REGEX = Regex("""<a[^>]+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val ATTR_URL_REGEX = Regex("""(?:href|src|data-src|data-url|data-mp3)=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val INLINE_HTTPS_AUDIO_REGEX = Regex(
            """https://[^\s"'<>\\]+?\.(?:mp3|m4a|ogg|opus|aac|flac|wav)(?:\?[^\s"'<>\\]*)?""",
            RegexOption.IGNORE_CASE
        )
        private val DIRECT_AUDIO_EXT_REGEX = Regex(
            """\.(mp3|m4a|ogg|opus|aac|flac|wav)(?:$|[?#])""",
            RegexOption.IGNORE_CASE
        )

        private val SKIPPED_SEARCH_HOSTS = setOf(
            "youtube.com",
            "youtu.be",
            "spotify.com",
            "apple.com",
            "music.apple.com",
            "itunes.apple.com",
            "facebook.com",
            "instagram.com",
            "tiktok.com",
            "twitter.com",
            "x.com",
            "reddit.com",
            "wikipedia.org",
            "amazon.com",
            "amazon.in",
            "genius.com",
            "azlyrics.com",
            "musixmatch.com",
            "duckduckgo.com",
            "bing.com",
            "microsoft.com",
            "google.com",
            "yahoo.com",
            "jiosaavn.com",
            "gaana.com",
            "wynk.in",
            "hungama.com",
            "shazam.com",
            "imdb.com"
        )
    }
}
