package com.example.ui.components

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.download.WebAudioTitleSanitizer
import com.example.data.spotify.SpotifyTrackItem
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference

data class DetectedWebAudio(
    val url: String,
    val title: String,
    val suggestedArtist: String = "",
    val extensionLabel: String,
    val refererUrl: String?,
    val mimeType: String? = null
)

private data class PageMetadataContext(
    val pageUrl: String = "",
    val documentTitle: String = "",
    val ogTitle: String = "",
    val h1Heading: String = ""
)

/**
 * In-App Web Music Downloader Browser (Lark-Player style):
 * Lets users search Google or browse music sites inside After Life, automatically intercepting
 * direct audio download links and detecting playable <audio> / .mp3 / .m4a / .flac links on
 * the current page for one-tap offline download + auto cover & lyrics tagging.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppWebDownloadBrowserOverlay(
    initialQuery: String,
    presetTrack: SpotifyTrackItem? = null,
    activeDownloadCount: Int,
    onClose: () -> Unit,
    onOpenDownloadsSheet: () -> Unit,
    onLookupItunesMatches: suspend (String) -> List<SpotifyTrackItem> = { emptyList() },
    onDownloadWebAudio: (
        audioUrl: String,
        title: String,
        artist: String,
        refererUrl: String?,
        userAgent: String?,
        cookieHeader: String?,
        mimeType: String?,
        presetTrack: SpotifyTrackItem?
    ) -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val startingInput = remember(initialQuery, presetTrack) {
        if (presetTrack != null) {
            listOf(presetTrack.title, presetTrack.artists, "mp3 download")
                .filter { it.isNotBlank() }
                .joinToString(" ")
        } else {
            val cleaned = initialQuery.trim()
            if (cleaned.isNotBlank()) "$cleaned mp3 download" else ""
        }
    }

    var addressInput by remember(startingInput) { mutableStateOf(startingInput) }
    var currentPageUrl by remember { mutableStateOf("") }
    val currentPageUrlRef = remember { AtomicReference("") }
    val pageMetaRef = remember { AtomicReference(PageMetadataContext()) }
    val lastSearchQueryRef = remember(initialQuery, presetTrack) {
        AtomicReference(
            if (presetTrack != null) "${presetTrack.title} ${presetTrack.artists}".trim()
            else initialQuery.trim()
        )
    }
    var pageProgress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewInstanceKey by remember { mutableIntStateOf(0) }
    var useSoftwareLayer by remember {
        mutableStateOf(WebViewHardening.shouldStartWithSoftwareLayer())
    }
    var rendererCrashCount by remember { mutableIntStateOf(0) }
    var showCrashFallback by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    val detectedAudios = remember { mutableStateListOf<DetectedWebAudio>() }
    var showDetectedSheet by remember { mutableStateOf(false) }
    var pendingConfirmAudio by remember { mutableStateOf<DetectedWebAudio?>(null) }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    fun resolveSmartAudioMeta(
        url: String,
        contentDispositionName: String? = null,
        linkText: String? = null
    ): Pair<String, String> {
        if (presetTrack != null) {
            return presetTrack.title.ifBlank { guessTitleFromAudioUrl(url) } to presetTrack.artists
        }
        val meta = pageMetaRef.get()
        val resolved = WebAudioTitleSanitizer.resolveFromBrowserContext(
            urlGuessedTitle = guessTitleFromAudioUrl(url),
            contentDispositionName = contentDispositionName,
            linkText = linkText,
            ogTitle = meta.ogTitle,
            pageHeading = meta.h1Heading,
            documentTitle = meta.documentTitle,
            searchQuery = lastSearchQueryRef.get()
        )
        return resolved.title to resolved.artist
    }

    fun addDetectedAudio(item: DetectedWebAudio) {
        if (!item.url.startsWith("https://", ignoreCase = true)) return
        val existingIdx = detectedAudios.indexOfFirst { it.url == item.url }
        if (existingIdx == -1) {
            detectedAudios.add(0, item)
        } else {
            val existing = detectedAudios[existingIdx]
            if (WebAudioTitleSanitizer.isGenericOrObfuscatedName(existing.title) &&
                !WebAudioTitleSanitizer.isGenericOrObfuscatedName(item.title)
            ) {
                detectedAudios[existingIdx] = item
            }
        }
    }

    fun refreshGenericDetectedTitlesWithPageMeta(meta: PageMetadataContext) {
        if (presetTrack != null) return
        val searchFallback = lastSearchQueryRef.get()
        for (i in detectedAudios.indices) {
            val existing = detectedAudios[i]
            if (existing.refererUrl == meta.pageUrl &&
                (WebAudioTitleSanitizer.isGenericOrObfuscatedName(existing.title) || existing.suggestedArtist.isBlank())
            ) {
                val resolved = WebAudioTitleSanitizer.resolveFromBrowserContext(
                    urlGuessedTitle = guessTitleFromAudioUrl(existing.url),
                    ogTitle = meta.ogTitle,
                    pageHeading = meta.h1Heading,
                    documentTitle = meta.documentTitle,
                    searchQuery = searchFallback
                )
                if (!WebAudioTitleSanitizer.isGenericOrObfuscatedName(resolved.title)) {
                    detectedAudios[i] = existing.copy(
                        title = resolved.title,
                        suggestedArtist = existing.suggestedArtist.ifBlank { resolved.artist }
                    )
                }
            }
        }
    }

    fun navigateToInput(rawInput: String) {
        statusBanner = null
        rendererCrashCount = 0
        val trimmed = rawInput.trim()
        if (trimmed.isNotBlank() &&
            !trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true) &&
            trimmed.contains(" ")
        ) {
            lastSearchQueryRef.set(trimmed)
        }
        val targetUrl = resolveBrowserInputToHttpsUrl(rawInput)
        addressInput = trimmed
        detectedAudios.clear()
        pageMetaRef.set(PageMetadataContext(pageUrl = targetUrl))
        currentPageUrlRef.set(targetUrl)
        currentPageUrl = targetUrl
        if (showCrashFallback || webViewRef == null) {
            showCrashFallback = false
            webViewInstanceKey++
        } else {
            webViewRef?.loadUrl(targetUrl)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            WebViewHardening.safelyDestroyWebView(webViewRef)
            webViewRef = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("web_download_browser_screen")
    ) {
        // Minimal Header: Back • Title • Downloads Badge • Close
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    val wv = webViewRef
                    if (wv != null && wv.canGoBack()) wv.goBack() else onClose()
                },
                modifier = Modifier.testTag("web_browser_back_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.web_browser_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (currentPageUrl.isNotBlank()) {
                    val host = remember(currentPageUrl) {
                        runCatching { Uri.parse(currentPageUrl).host.orEmpty() }.getOrDefault("")
                    }
                    if (host.isNotBlank()) {
                        Text(
                            text = host,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            IconButton(
                onClick = onOpenDownloadsSheet,
                modifier = Modifier.testTag("web_browser_downloads_btn")
            ) {
                if (activeDownloadCount > 0) {
                    BadgedBox(
                        badge = {
                            Badge(containerColor = MaterialTheme.colorScheme.primary) {
                                Text(
                                    text = activeDownloadCount.toString(),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = stringResource(R.string.downloads_title),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = stringResource(R.string.downloads_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("web_browser_close_btn")
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cd_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Smart Search or Website URL Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = addressInput,
                onValueChange = { addressInput = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.web_browser_hint)) },
                shape = RoundedCornerShape(13.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent
                ),
                trailingIcon = {
                    IconButton(
                        onClick = {
                            keyboard?.hide()
                            navigateToInput(addressInput)
                        },
                        modifier = Modifier.testTag("web_browser_go_btn")
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = "Go")
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(
                    onGo = {
                        keyboard?.hide()
                        navigateToInput(addressInput)
                    }
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("web_browser_address_input")
            )

            IconButton(
                onClick = { webViewRef?.reload() },
                modifier = Modifier.testTag("web_browser_reload_btn")
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Reload page",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Quick-Access Music Sites Strip
        val quickSites = remember(initialQuery, presetTrack) {
            val baseSongQuery = if (presetTrack != null) {
                "${presetTrack.title} ${presetTrack.artists}".trim()
            } else {
                initialQuery.trim()
            }
            val googleQ = if (baseSongQuery.isNotBlank()) "$baseSongQuery mp3 download" else "free mp3 music download"
            val flacQ = if (baseSongQuery.isNotBlank()) "$baseSongQuery flac audio download" else "free lossless audio download"
            listOf(
                "Google MP3" to "https://www.google.com/search?q=${URLEncoder.encode(googleQ, "UTF-8")}",
                "Lossless / M4A" to "https://www.google.com/search?q=${URLEncoder.encode(flacQ, "UTF-8")}",
                "Internet Archive" to "https://archive.org/details/audio",
                "Free Music Archive" to "https://freemusicarchive.org/music/charts/this-week",
                "Jamendo" to "https://www.jamendo.com/start"
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(quickSites) { (label, siteUrl) ->
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable {
                            statusBanner = null
                            rendererCrashCount = 0
                            detectedAudios.clear()
                            addressInput = label
                            currentPageUrlRef.set(siteUrl)
                            currentPageUrl = siteUrl
                            if (showCrashFallback || webViewRef == null) {
                                showCrashFallback = false
                                webViewInstanceKey++
                            } else {
                                webViewRef?.loadUrl(siteUrl)
                            }
                        }
                        .testTag("web_chip_${label.lowercase().replace(" ", "_")}")
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }
        }

        if (pageProgress in 1..99) {
            LinearProgressIndicator(
                progress = { pageProgress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainer
            )
        }

        // Hardened HTTPS-Only WebView with Ad/Video Blocking, Audio Sniffing & Crash-Loop Guard
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (showCrashFallback) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.size(64.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Language,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "This page ran out of browser memory",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Some heavy ad-filled pages crash the embedded browser. Try another result from Google or retry in low-memory mode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                val fallbackSearch = startingInput.ifBlank { "free mp3 music download" }
                                navigateToInput(fallbackSearch)
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("web_crash_back_google_btn")
                        ) {
                            Text("Back to Search")
                        }
                        FilledTonalButton(
                            onClick = {
                                rendererCrashCount = 0
                                showCrashFallback = false
                                useSoftwareLayer = true
                                webViewInstanceKey++
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("web_crash_retry_btn")
                        ) {
                            Text("Retry Page")
                        }
                    }
                }
            } else {
                key(webViewInstanceKey) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                WebViewHardening.configureSafeWebView(this, useSoftwareLayer)

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        pageProgress = newProgress
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val targetUri = request?.url ?: return true
                                        val scheme = targetUri.scheme?.lowercase()
                                        if (scheme != "https") return true

                                        val urlStr = targetUri.toString()
                                        if (looksLikeDirectAudioUrl(urlStr)) {
                                            val (resolvedTitle, resolvedArtist) = resolveSmartAudioMeta(urlStr)
                                            val candidate = DetectedWebAudio(
                                                url = urlStr,
                                                title = resolvedTitle,
                                                suggestedArtist = resolvedArtist,
                                                extensionLabel = guessExtensionLabel(urlStr, null),
                                                refererUrl = currentPageUrlRef.get().ifBlank { null }
                                            )
                                            mainHandler.post {
                                                addDetectedAudio(candidate)
                                                pendingConfirmAudio = candidate
                                            }
                                            return true
                                        }
                                        return false
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        if (!url.isNullOrBlank()) {
                                            currentPageUrlRef.set(url)
                                            currentPageUrl = url
                                            extractGoogleQueryParam(url)?.let { q ->
                                                lastSearchQueryRef.set(q)
                                            }
                                            // Read-only DOM metadata capture (og:title, <h1>, document.title)
                                            view?.evaluateJavascript(EXTRACT_PAGE_META_JS) { rawJson ->
                                                val parsedMeta = parsePageMetadataJson(rawJson, url)
                                                pageMetaRef.set(parsedMeta)
                                                refreshGenericDetectedTitlesWithPageMeta(parsedMeta)
                                            }
                                        }
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        val uri = request?.url
                                        if (uri != null && uri.scheme.equals("https", ignoreCase = true)) {
                                            val urlStr = uri.toString()
                                            if (looksLikeDirectAudioUrl(urlStr)) {
                                                val ref = currentPageUrlRef.get().ifBlank { null }
                                                val (resolvedTitle, resolvedArtist) = resolveSmartAudioMeta(urlStr)
                                                val item = DetectedWebAudio(
                                                    url = urlStr,
                                                    title = resolvedTitle,
                                                    suggestedArtist = resolvedArtist,
                                                    extensionLabel = guessExtensionLabel(urlStr, null),
                                                    refererUrl = ref
                                                )
                                                mainHandler.post { addDetectedAudio(item) }
                                            } else if (WebViewHardening.shouldBlockResource(uri.host, urlStr)) {
                                                return WebViewHardening.emptyBlockedResponse()
                                            }
                                        }
                                        return super.shouldInterceptRequest(view, request)
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        // Synchronously detach & destroy dead WebView per Android spec
                                        WebViewHardening.safelyDestroyWebView(view)
                                        webViewRef = null
                                        useSoftwareLayer = true
                                        rendererCrashCount++
                                        if (rendererCrashCount <= 1) {
                                            statusBanner = "Switched to low-memory browser mode — reloading…"
                                            webViewInstanceKey++
                                        } else {
                                            statusBanner = null
                                            showCrashFallback = true
                                        }
                                        return true
                                    }
                                }

                                setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                                    if (!url.startsWith("https://", ignoreCase = true)) return@setDownloadListener
                                    val guessedName = runCatching {
                                        URLUtil.guessFileName(url, contentDisposition, mimeType)
                                    }.getOrDefault("")
                                    val lowerMime = mimeType.orEmpty().lowercase()
                                    val blockedExt = guessedName.substringAfterLast('.', "").lowercase() in
                                        setOf("apk", "exe", "zip", "rar", "7z", "pdf", "doc", "docx", "html", "htm", "js")
                                    val isOctetStreamDownload = (lowerMime.isBlank() || lowerMime == "application/octet-stream" || lowerMime == "binary/octet-stream") &&
                                        !blockedExt &&
                                        (contentDisposition.orEmpty().contains("attachment", ignoreCase = true) ||
                                            url.contains("download", ignoreCase = true) ||
                                            url.contains("mp3", ignoreCase = true))

                                    val isAudio = !blockedExt && (
                                        lowerMime.startsWith("audio/") ||
                                            looksLikeDirectAudioUrl(url) ||
                                            looksLikeAudioFilename(guessedName) ||
                                            isOctetStreamDownload
                                        )

                                    if (isAudio) {
                                        val dispositionTitle = guessedName
                                            .substringBeforeLast('.')
                                            .replace(Regex("[-_+]+"), " ")
                                            .trim()
                                        val (resolvedTitle, resolvedArtist) = resolveSmartAudioMeta(
                                            url = url,
                                            contentDispositionName = dispositionTitle
                                        )
                                        val item = DetectedWebAudio(
                                            url = url,
                                            title = resolvedTitle,
                                            suggestedArtist = resolvedArtist,
                                            extensionLabel = guessExtensionLabel(url, mimeType),
                                            refererUrl = currentPageUrlRef.get().ifBlank { null },
                                            mimeType = mimeType
                                        )
                                        mainHandler.post {
                                            addDetectedAudio(item)
                                            pendingConfirmAudio = item
                                        }
                                    } else {
                                        mainHandler.post {
                                            statusBanner = "Only audio files (MP3, M4A, FLAC, OGG, WAV) can be downloaded here."
                                        }
                                    }
                                }

                                webViewRef = this
                                val resumeUrl = currentPageUrlRef.get().takeIf { it.startsWith("https://") }
                                    ?: resolveBrowserInputToHttpsUrl(startingInput)
                                loadUrl(resumeUrl)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        if (statusBanner != null) {
            Text(
                text = statusBanner.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        // Docked Bottom Bar: Scan Page Audio + Detected Audio Picker
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        statusBanner = null
                        val wv = webViewRef
                        if (wv != null) {
                            // Fixed read-only DOM scan for <audio>, <source>, and direct audio <a> links
                            wv.evaluateJavascript(SCAN_PAGE_AUDIO_JS) { rawJson ->
                                val scanned = parseScannedAudioList(
                                    rawJson = rawJson,
                                    refererUrl = currentPageUrl.ifBlank { null },
                                    pageMeta = pageMetaRef.get(),
                                    searchQuery = lastSearchQueryRef.get(),
                                    presetTrack = presetTrack
                                )
                                scanned.forEach { addDetectedAudio(it) }
                                if (detectedAudios.isNotEmpty()) {
                                    showDetectedSheet = true
                                } else {
                                    statusBanner = "No direct audio files detected yet — tap a play or download button on the site."
                                }
                            }
                        }
                    },
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .testTag("web_browser_scan_audio_btn")
                ) {
                    Icon(Icons.Filled.Download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (detectedAudios.isNotEmpty()) {
                            "Download Audio (${detectedAudios.size} found)"
                        } else {
                            "Detect Audio on Page"
                        }
                    )
                }

                if (detectedAudios.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = { showDetectedSheet = true },
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier
                            .height(46.dp)
                            .testTag("web_browser_view_found_btn")
                    ) {
                        Icon(Icons.Filled.AudioFile, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(detectedAudios.size.toString())
                    }
                }
            }
        }
    }

    // Sheet listing all audio links detected on the current page
    if (showDetectedSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDetectedSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .testTag("detected_audio_sheet")
            ) {
                Text(
                    text = "Audio Found on Page",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 12.dp)
                )

                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(detectedAudios, key = { it.url }) { audio ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    showDetectedSheet = false
                                    pendingConfirmAudio = audio
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.AudioFile,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = audio.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val host = remember(audio.url) {
                                        runCatching { Uri.parse(audio.url).host.orEmpty() }.getOrDefault("")
                                    }
                                    val subtitleText = buildString {
                                        if (audio.suggestedArtist.isNotBlank()) {
                                            append(audio.suggestedArtist)
                                            append("  •  ")
                                        }
                                        append(audio.extensionLabel.uppercase())
                                        if (host.isNotBlank()) {
                                            append("  •  ")
                                            append(host)
                                        }
                                    }
                                    Text(
                                        text = subtitleText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        showDetectedSheet = false
                                        pendingConfirmAudio = audio
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Download,
                                        contentDescription = stringResource(R.string.action_download),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Confirm, Clean Title & Live iTunes Metadata Picker Dialog before saving into afterlife
    pendingConfirmAudio?.let { audio ->
        var titleDraft by remember(audio.url, presetTrack) {
            mutableStateOf(presetTrack?.title?.takeIf { it.isNotBlank() } ?: audio.title)
        }
        var artistDraft by remember(audio.url, presetTrack) {
            mutableStateOf(
                presetTrack?.artists?.takeIf { it.isNotBlank() }
                    ?: audio.suggestedArtist
            )
        }
        var selectedMatch by remember(audio.url, presetTrack) {
            mutableStateOf(presetTrack)
        }
        var liveMatches by remember(audio.url) {
            mutableStateOf<List<SpotifyTrackItem>>(emptyList())
        }
        var isLookingUpMatches by remember(audio.url) { mutableStateOf(false) }

        LaunchedEffect(audio.url, titleDraft, artistDraft) {
            val lookupQuery = listOf(titleDraft.trim(), artistDraft.trim())
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .ifBlank { lastSearchQueryRef.get() }

            val cleanedQuery = WebAudioTitleSanitizer.sanitizeWebText(lookupQuery)
            if (cleanedQuery.length < 2 || WebAudioTitleSanitizer.isGenericOrObfuscatedName(cleanedQuery)) {
                liveMatches = emptyList()
                isLookingUpMatches = false
                return@LaunchedEffect
            }
            isLookingUpMatches = true
            delay(320L)
            val results = runCatching { onLookupItunesMatches(cleanedQuery) }.getOrDefault(emptyList())
            liveMatches = results.take(3)
            isLookingUpMatches = false
        }

        AlertDialog(
            onDismissRequest = { pendingConfirmAudio = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Filled.Language, null, tint = MaterialTheme.colorScheme.primary)
                    Text("Download Song")
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = if (selectedMatch != null) {
                            "Official cover art, tags & synced lyrics will be embedded automatically."
                        } else {
                            "Tap an official match below or edit the title & artist before saving."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = titleDraft,
                        onValueChange = {
                            titleDraft = it
                            if (selectedMatch != null && it != selectedMatch?.title) {
                                selectedMatch = null
                            }
                        },
                        label = { Text("Song Title") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("web_download_title_input")
                    )

                    OutlinedTextField(
                        value = artistDraft,
                        onValueChange = {
                            artistDraft = it
                            if (selectedMatch != null && it != selectedMatch?.artists) {
                                selectedMatch = null
                            }
                        },
                        label = { Text("Artist (optional)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("web_download_artist_input")
                    )

                    // Live Apple iTunes Catalog Match Suggestions
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (selectedMatch != null) "Matched Metadata" else "Match Official Cover & Tags",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (isLookingUpMatches) {
                            Spacer(Modifier.width(4.dp))
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    val displayedMatches = remember(liveMatches, selectedMatch) {
                        val list = mutableListOf<SpotifyTrackItem>()
                        selectedMatch?.let { list.add(it) }
                        liveMatches.forEach { cand ->
                            if (list.none { it.id == cand.id }) list.add(cand)
                        }
                        list.take(3)
                    }

                    if (displayedMatches.isNotEmpty()) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("web_download_itunes_matches")
                        ) {
                            displayedMatches.forEach { candidate ->
                                val isSelected = selectedMatch?.id == candidate.id
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    },
                                    border = if (isSelected) {
                                        BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary)
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            if (isSelected) {
                                                selectedMatch = null
                                            } else {
                                                selectedMatch = candidate
                                                titleDraft = candidate.title
                                                artistDraft = candidate.artists
                                            }
                                        }
                                        .testTag("web_download_match_${candidate.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        AlbumArtwork(
                                            remoteUrl = candidate.coverUrl,
                                            size = 40.dp,
                                            cornerRadius = 8.dp
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = candidate.title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val metaSub = listOfNotNull(
                                                candidate.artists.takeIf { it.isNotBlank() },
                                                candidate.albumName.takeIf { it.isNotBlank() && it != candidate.title },
                                                candidate.releaseYear.takeIf { it.isNotBlank() }
                                            ).joinToString(" • ")
                                            Text(
                                                text = metaSub,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Filled.CheckCircle,
                                                contentDescription = "Selected match",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else if (!isLookingUpMatches) {
                        Text(
                            text = "Type a song name above to pull official cover art, album & year.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cookies = runCatching {
                            CookieManager.getInstance().getCookie(audio.url)
                        }.getOrNull()
                        val ua = webViewRef?.settings?.userAgentString
                        onDownloadWebAudio(
                            audio.url,
                            titleDraft.trim().ifBlank { audio.title },
                            artistDraft.trim(),
                            audio.refererUrl,
                            ua,
                            cookies,
                            audio.mimeType,
                            selectedMatch
                        )
                        pendingConfirmAudio = null
                    },
                    modifier = Modifier.testTag("web_download_confirm_btn")
                ) {
                    Text(stringResource(R.string.action_download))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmAudio = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun resolveBrowserInputToHttpsUrl(rawInput: String): String {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) {
        return "https://www.google.com/search?q=free+mp3+music+download"
    }
    if (trimmed.startsWith("https://", ignoreCase = true)) {
        return trimmed
    }
    if (trimmed.startsWith("http://", ignoreCase = true)) {
        return "https://" + trimmed.removePrefix("http://").removePrefix("HTTP://")
    }
    val looksLikeDomain = !trimmed.contains(" ") &&
        trimmed.contains(".") &&
        !trimmed.startsWith(".") &&
        !trimmed.endsWith(".")
    if (looksLikeDomain) {
        return "https://$trimmed"
    }
    val encoded = URLEncoder.encode(trimmed, "UTF-8")
    return "https://www.google.com/search?q=$encoded"
}

private val DIRECT_AUDIO_URL_REGEX = Regex(
    """\.(mp3|m4a|flac|ogg|opus|wav|aac)(?:$|[?#])""",
    RegexOption.IGNORE_CASE
)

private fun looksLikeDirectAudioUrl(url: String): Boolean {
    return DIRECT_AUDIO_URL_REGEX.containsMatchIn(url)
}

private fun looksLikeAudioFilename(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in setOf("mp3", "m4a", "flac", "ogg", "opus", "wav", "aac")
}

private fun guessExtensionLabel(url: String, mimeType: String?): String {
    val match = DIRECT_AUDIO_URL_REGEX.find(url)
    if (match != null) return match.groupValues[1].lowercase()
    val mime = mimeType.orEmpty().lowercase()
    return when {
        mime.contains("flac") -> "flac"
        mime.contains("ogg") || mime.contains("opus") -> "ogg"
        mime.contains("wav") -> "wav"
        mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> "m4a"
        else -> "mp3"
    }
}

private fun guessTitleFromAudioUrl(url: String): String {
    val uri = runCatching { Uri.parse(url) }.getOrNull()
    val lastSeg = uri?.lastPathSegment.orEmpty()
    val decoded = runCatching { Uri.decode(lastSeg) }.getOrDefault(lastSeg)
    return decoded
        .substringBeforeLast('.')
        .replace(Regex("[-_+]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { uri?.host ?: "Audio Track" }
}

private fun extractGoogleQueryParam(url: String): String? {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
    val host = uri.host.orEmpty().lowercase()
    if (!host.contains("google.") && !host.contains("bing.") && !host.contains("duckduckgo.") && !host.contains("yahoo.")) {
        return null
    }
    val q = (uri.getQueryParameter("q") ?: uri.getQueryParameter("p"))?.trim()
    return q?.takeIf { it.isNotBlank() }
}

private fun parsePageMetadataJson(rawJson: String?, pageUrl: String): PageMetadataContext {
    if (rawJson.isNullOrBlank() || rawJson == "null") return PageMetadataContext(pageUrl = pageUrl)
    return runCatching {
        val decoded = JSONTokener(rawJson).nextValue() as? String ?: return PageMetadataContext(pageUrl = pageUrl)
        val obj = JSONObject(decoded)
        PageMetadataContext(
            pageUrl = pageUrl,
            documentTitle = obj.optString("title", "").trim(),
            ogTitle = obj.optString("ogTitle", "").trim(),
            h1Heading = obj.optString("h1", "").trim()
        )
    }.getOrDefault(PageMetadataContext(pageUrl = pageUrl))
}

private fun parseScannedAudioList(
    rawJson: String?,
    refererUrl: String?,
    pageMeta: PageMetadataContext,
    searchQuery: String?,
    presetTrack: SpotifyTrackItem?
): List<DetectedWebAudio> {
    if (rawJson.isNullOrBlank() || rawJson == "null") return emptyList()
    return runCatching {
        val decodedString = JSONTokener(rawJson).nextValue() as? String ?: return emptyList()
        val array = JSONArray(decodedString)
        val out = mutableListOf<DetectedWebAudio>()
        for (i in 0 until array.length().coerceAtMost(30)) {
            val obj = array.optJSONObject(i) ?: continue
            val url = obj.optString("url", "").trim()
            if (!url.startsWith("https://", ignoreCase = true)) continue
            val rawLinkTitle = obj.optString("title", "").trim()
            val (cleanTitle, cleanArtist) = if (presetTrack != null) {
                presetTrack.title.ifBlank { guessTitleFromAudioUrl(url) } to presetTrack.artists
            } else {
                val resolved = WebAudioTitleSanitizer.resolveFromBrowserContext(
                    urlGuessedTitle = guessTitleFromAudioUrl(url),
                    linkText = rawLinkTitle,
                    ogTitle = pageMeta.ogTitle,
                    pageHeading = pageMeta.h1Heading,
                    documentTitle = pageMeta.documentTitle,
                    searchQuery = searchQuery
                )
                resolved.title to resolved.artist
            }
            out.add(
                DetectedWebAudio(
                    url = url,
                    title = cleanTitle,
                    suggestedArtist = cleanArtist,
                    extensionLabel = guessExtensionLabel(url, null),
                    refererUrl = refererUrl
                )
            )
        }
        out
    }.getOrDefault(emptyList())
}

/**
 * Fixed read-only DOM metadata reader capturing page title, OpenGraph title, and primary <h1>
 * so obfuscated CDN audio URLs (e.g. /files/12849203.mp3) inherit the real song title.
 */
private val EXTRACT_PAGE_META_JS = """
(function() {
  try {
    var og = document.querySelector('meta[property="og:title"], meta[name="og:title"], meta[name="twitter:title"]');
    var h1 = document.querySelector('h1');
    return JSON.stringify({
      title: (document.title || '').trim().slice(0, 160),
      ogTitle: (og ? (og.getAttribute('content') || '') : '').trim().slice(0, 160),
      h1: (h1 ? (h1.innerText || h1.textContent || '') : '').trim().slice(0, 160)
    });
  } catch (e) {
    return '{}';
  }
})();
""".trimIndent()

/**
 * Fixed read-only DOM scanner finding direct HTTPS audio URLs on the active web page:
 * checks <audio>, <source>, and direct audio <a href="...mp3|m4a|flac|ogg|wav"> links.
 */
private val SCAN_PAGE_AUDIO_JS = """
(function() {
  try {
    var seen = {};
    var items = [];
    var audioRe = /\.(mp3|m4a|flac|ogg|opus|wav|aac)(?:$|[?#])/i;

    function addUrl(rawUrl, rawTitle) {
      if (!rawUrl) return;
      var abs = '';
      try { abs = new URL(rawUrl, window.location.href).href; } catch (e) { return; }
      if (abs.indexOf('https://') !== 0 || seen[abs]) return;
      seen[abs] = true;
      items.push({ url: abs, title: (rawTitle || '').trim().slice(0, 120) });
    }

    var audios = document.querySelectorAll('audio');
    for (var i = 0; i < audios.length; i++) {
      var a = audios[i];
      if (a.currentSrc) addUrl(a.currentSrc, a.getAttribute('title') || document.title);
      if (a.src) addUrl(a.src, a.getAttribute('title') || document.title);
      var sources = a.querySelectorAll('source');
      for (var j = 0; j < sources.length; j++) {
        if (sources[j].src) addUrl(sources[j].src, a.getAttribute('title') || document.title);
      }
    }

    var links = document.querySelectorAll('a[href]');
    for (var k = 0; k < links.length; k++) {
      var href = links[k].href || '';
      if (audioRe.test(href)) {
        var text = (links[k].innerText || links[k].getAttribute('title') || links[k].getAttribute('download') || '').trim();
        addUrl(href, text);
      }
    }

    return JSON.stringify(items);
  } catch (e) {
    return '[]';
  }
})();
""".trimIndent()
