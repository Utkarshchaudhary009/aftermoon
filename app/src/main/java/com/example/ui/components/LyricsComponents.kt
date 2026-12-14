package com.example.ui.components

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.local.TrackEntity
import com.example.data.lyrics.LyricsParser
import com.example.ui.theme.SlateMuted
import com.example.ui.viewmodel.LyricsTarget
import org.json.JSONTokener
import java.net.URLEncoder

/**
 * Synchronized & plain lyrics viewport designed to sit cleanly inside the Now Playing screen.
 * Highlights the active timestamped lyric line, auto-scrolls smoothly, and lets users tap
 * any synced line to seek immediately.
 */
@Composable
fun SyncedLyricsView(
    track: TrackEntity,
    positionMs: Long,
    isFetchingLyrics: Boolean,
    onSeekTo: (Long) -> Unit,
    onAutoFetchLyrics: () -> Unit,
    onOpenGoogleBrowser: () -> Unit,
    onOpenEditLyrics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val parsed = remember(track.id, track.lyrics) {
        LyricsParser.parse(track.lyrics)
    }

    val lyricsViewPhase = when {
        parsed.isEmpty && isFetchingLyrics -> 0
        parsed.isEmpty -> 1
        else -> 2
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("synced_lyrics_view"),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Crossfade(
            targetState = lyricsViewPhase,
            animationSpec = tween(260),
            label = "lyrics_state_crossfade"
        ) { phase ->
        if (phase == 0) {
            LyricsSkeleton(modifier = Modifier.fillMaxSize())
        } else if (phase == 1) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lyrics,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.lyrics_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.lyrics_empty_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(18.dp))

                    Button(
                        onClick = onAutoFetchLyrics,
                        enabled = !isFetchingLyrics,
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .testTag("lyrics_auto_fetch_btn")
                    ) {
                        if (isFetchingLyrics) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Searching synced lyrics…")
                        } else {
                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.lyrics_auto_fetch))
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    FilledTonalButton(
                        onClick = onOpenGoogleBrowser,
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .testTag("lyrics_search_google_btn")
                    ) {
                        Icon(Icons.Filled.Public, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.lyrics_search_google))
                    }

                    Spacer(Modifier.height(4.dp))

                    TextButton(
                        onClick = onOpenEditLyrics,
                        modifier = Modifier.testTag("lyrics_manual_edit_btn")
                    ) {
                        Icon(Icons.Filled.Edit, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.lyrics_paste_or_edit))
                    }
                }
            }
        } else {
            val listState = rememberLazyListState()
            val activeIndex = if (parsed.isSynced) {
                LyricsParser.findActiveLineIndex(parsed.lines, positionMs)
            } else {
                -1
            }

            LaunchedEffect(activeIndex, track.id) {
                if (parsed.isSynced && activeIndex >= 0 && !listState.isScrollInProgress) {
                    listState.animateScrollToItem(
                        index = activeIndex,
                        scrollOffset = -150
                    )
                }
            }

            Column(modifier = Modifier.fillMaxSize()) {
                // Quiet header bar inside the lyrics card: status pill + Google Search + Edit
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Text(
                            text = if (parsed.isSynced) {
                                stringResource(R.string.lyrics_badge_synced)
                            } else {
                                stringResource(R.string.lyrics_badge_plain)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!parsed.isSynced) {
                            IconButton(
                                onClick = onAutoFetchLyrics,
                                enabled = !isFetchingLyrics,
                                modifier = Modifier.testTag("lyrics_header_autofetch_btn")
                            ) {
                                if (isFetchingLyrics) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.AutoAwesome,
                                        contentDescription = stringResource(R.string.lyrics_auto_fetch),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = onOpenGoogleBrowser,
                            modifier = Modifier.testTag("lyrics_header_google_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Public,
                                contentDescription = stringResource(R.string.lyrics_search_google),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(
                            onClick = onOpenEditLyrics,
                            modifier = Modifier.testTag("lyrics_header_edit_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = stringResource(R.string.lyrics_paste_or_edit),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = 18.dp,
                        bottom = 48.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (parsed.isSynced) 14.dp else 8.dp)
                ) {
                    itemsIndexed(parsed.lines) { index, line ->
                        if (parsed.isSynced) {
                            val isActive = index == activeIndex
                            val isPast = activeIndex >= 0 && index < activeIndex
                            val distance = if (activeIndex >= 0) kotlin.math.abs(index - activeIndex) else 1
                            val targetAlpha = when {
                                isActive -> 1f
                                isPast -> 0.42f
                                distance == 1 -> 0.72f
                                distance == 2 -> 0.56f
                                else -> 0.42f
                            }
                            val textColor by animateColorAsState(
                                targetValue = MaterialTheme.colorScheme.onSurface.copy(alpha = targetAlpha),
                                animationSpec = tween(durationMillis = 240),
                                label = "lyric_line_color"
                            )
                            val lineScale by animateFloatAsState(
                                targetValue = if (isActive) 1.075f else 0.96f,
                                animationSpec = spring(
                                    dampingRatio = 0.78f,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                label = "lyric_line_scale"
                            )
                            val lineInteraction = remember { MutableInteractionSource() }
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 19.sp,
                                    lineHeight = 27.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold
                                ),
                                color = textColor,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .tactilePressScale(lineInteraction, pressedScale = 0.96f)
                                    .graphicsLayer {
                                        scaleX = lineScale
                                        scaleY = lineScale
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                    }
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(
                                        interactionSource = lineInteraction,
                                        indication = null
                                    ) { onSeekTo(line.timeMs) }
                                    .padding(vertical = 4.dp, horizontal = 4.dp)
                            )
                        } else {
                            if (line.text.isEmpty()) {
                                Spacer(Modifier.height(6.dp))
                            } else {
                                Text(
                                    text = line.text,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontSize = 16.sp,
                                        lineHeight = 25.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.94f),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

/**
 * Lark-Player-style in-app Google Lyrics Browser:
 * Opens Google Search pre-populated with "<Title> <Artist> lyrics" inside a hardened HTTPS-only
 * WebView, with one-tap "Grab Lyrics" (selected text or Google lyrics card), "Paste Clipboard",
 * and "Auto-Fetch" synced LRC buttons docked cleanly at the bottom.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppLyricsBrowserOverlay(
    target: LyricsTarget,
    isFetchingLyrics: Boolean,
    onClose: () -> Unit,
    onAutoFetch: () -> Unit,
    onSaveLyrics: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val initialQuery = remember(target.title, target.artist) {
        buildString {
            append(target.title.trim())
            if (target.artist.isNotBlank() && !target.artist.equals("Unknown Artist", ignoreCase = true)) {
                append(" ")
                append(target.artist.trim())
            }
            append(" lyrics")
        }
    }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var searchQuery by remember(initialQuery) { mutableStateOf(initialQuery) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewInstanceKey by remember { mutableIntStateOf(0) }
    var useSoftwareLayer by remember {
        mutableStateOf(WebViewHardening.shouldStartWithSoftwareLayer())
    }
    var rendererCrashCount by remember { mutableIntStateOf(0) }
    var showCrashFallback by remember { mutableStateOf(false) }
    var draftLyricsForEditor by remember { mutableStateOf<String?>(null) }
    var grabHintMessage by remember { mutableStateOf<String?>(null) }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onClose()
        }
    }

    val loadGoogleQuery: (String) -> Unit = { rawQuery ->
        val trimmed = rawQuery.trim()
        if (trimmed.isNotEmpty()) {
            rendererCrashCount = 0
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            if (showCrashFallback || webViewRef == null) {
                showCrashFallback = false
                webViewInstanceKey++
            } else {
                webViewRef?.loadUrl("https://www.google.com/search?q=$encoded")
            }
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
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .imePadding()
            .testTag("lyrics_browser_screen")
    ) {
        // Minimal Browser Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("lyrics_browser_back_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = target.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            FilledTonalButton(
                onClick = onAutoFetch,
                enabled = !isFetchingLyrics,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("lyrics_browser_autofetch_btn")
            ) {
                if (isFetchingLyrics) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.AutoAwesome, null, Modifier.size(15.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("Auto", style = MaterialTheme.typography.labelLarge)
            }
        }

        // Editable Google Search Input Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                placeholder = { Text("Search Google for lyrics…") },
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
                            loadGoogleQuery(searchQuery)
                        },
                        modifier = Modifier.testTag("lyrics_browser_go_btn")
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = "Search")
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        keyboard?.hide()
                        loadGoogleQuery(searchQuery)
                    }
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("lyrics_browser_query_input")
            )

            IconButton(
                onClick = { webViewRef?.reload() },
                modifier = Modifier.testTag("lyrics_browser_reload_btn")
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Reload page",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Quick Search Presets (Google Lyrics / Synced LRC)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .clickable {
                        val q = "${target.title} ${target.artist} lyrics".trim()
                        searchQuery = q
                        loadGoogleQuery(q)
                    }
                    .testTag("lyrics_chip_google")
            ) {
                Text(
                    text = "Google Lyrics",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                )
            }

            Surface(
                shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .clickable {
                        val q = "${target.title} ${target.artist} lrc synced lyrics".trim()
                        searchQuery = q
                        loadGoogleQuery(q)
                    }
                    .testTag("lyrics_chip_lrc")
            ) {
                Text(
                    text = "Synced LRC",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                )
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

        // Hardened HTTPS-Only In-App WebView with Ad/Video Blocking & Crash-Loop Guard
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
                    Text(
                        text = "Browser paused to save memory",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Use Auto-Fetch for instant synced lyrics, paste lyrics below, or reload Google Search.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onAutoFetch,
                            enabled = !isFetchingLyrics,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Auto-Fetch")
                        }
                        FilledTonalButton(
                            onClick = {
                                rendererCrashCount = 0
                                showCrashFallback = false
                                useSoftwareLayer = true
                                webViewInstanceKey++
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Reload Search")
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
                                        val targetUri: Uri = request?.url ?: return true
                                        val scheme = targetUri.scheme?.lowercase()
                                        // Strictly block non-HTTPS schemes (javascript:, file:, content:, intent:, data:)
                                        return scheme != "https"
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): android.webkit.WebResourceResponse? {
                                        val uri = request?.url
                                        if (uri != null && WebViewHardening.shouldBlockResource(uri.host, uri.toString())) {
                                            return WebViewHardening.emptyBlockedResponse()
                                        }
                                        return super.shouldInterceptRequest(view, request)
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        WebViewHardening.safelyDestroyWebView(view)
                                        webViewRef = null
                                        useSoftwareLayer = true
                                        rendererCrashCount++
                                        if (rendererCrashCount <= 1) {
                                            grabHintMessage = "Switched to low-memory browser mode — reloading…"
                                            webViewInstanceKey++
                                        } else {
                                            grabHintMessage = null
                                            showCrashFallback = true
                                        }
                                        return true
                                    }
                                }

                                webViewRef = this
                                val encoded = URLEncoder.encode(searchQuery.ifBlank { initialQuery }, "UTF-8")
                                loadUrl("https://www.google.com/search?q=$encoded")
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        if (grabHintMessage != null) {
            Text(
                text = grabHintMessage.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        // Lark-Player-Style Docked Bottom Action Bar: Grab Page/Selection • Paste Clipboard • Edit
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        grabHintMessage = null
                        val wv = webViewRef
                        if (wv == null) {
                            draftLyricsForEditor = target.existingLyrics.orEmpty()
                        } else {
                            // Fixed read-only JS extraction (no interpolated untrusted input)
                            wv.evaluateJavascript(EXTRACT_LYRICS_JS) { rawJson ->
                                val extracted = decodeEvaluateJsString(rawJson)
                                if (extracted.isNotBlank()) {
                                    draftLyricsForEditor = extracted
                                } else {
                                    grabHintMessage = "Tip: Highlight the lyrics on the page and tap Grab Lyrics, or copy and tap Paste."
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
                        .testTag("lyrics_browser_grab_btn")
                ) {
                    Icon(Icons.Filled.Lyrics, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Grab Lyrics")
                }

                FilledTonalButton(
                    onClick = {
                        grabHintMessage = null
                        val clip = clipboardManager.getText()?.text?.trim().orEmpty()
                        if (clip.isNotBlank()) {
                            draftLyricsForEditor = clip
                        } else {
                            grabHintMessage = "Clipboard is empty — copy lyrics from the page first."
                        }
                    },
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier
                        .height(46.dp)
                        .testTag("lyrics_browser_paste_btn")
                ) {
                    Icon(Icons.Filled.ContentPaste, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Paste")
                }

                IconButton(
                    onClick = {
                        grabHintMessage = null
                        draftLyricsForEditor = target.existingLyrics.orEmpty()
                    },
                    modifier = Modifier.testTag("lyrics_browser_manual_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = stringResource(R.string.lyrics_paste_or_edit),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }

    draftLyricsForEditor?.let { initialDraft ->
        EditLyricsDialog(
            trackTitle = target.title,
            initialLyrics = initialDraft,
            onDismiss = { draftLyricsForEditor = null },
            onSave = { savedText ->
                draftLyricsForEditor = null
                onSaveLyrics(savedText)
            }
        )
    }
}

@Composable
fun EditLyricsDialog(
    trackTitle: String,
    initialLyrics: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onClear: (() -> Unit)? = null
) {
    var lyricsDraft by remember(initialLyrics) { mutableStateOf(initialLyrics) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.lyrics_editor_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = trackTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Supports synced LRC timestamps (e.g. [00:15.20] Line) or plain lyrics.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = lyricsDraft,
                    onValueChange = { lyricsDraft = it },
                    placeholder = { Text("Paste or type lyrics here…") },
                    minLines = 4,
                    maxLines = 10,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 110.dp, max = 260.dp)
                        .testTag("lyrics_editor_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(lyricsDraft) },
                modifier = Modifier.testTag("lyrics_editor_save_btn")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onClear != null && initialLyrics.isNotBlank()) {
                    TextButton(
                        onClick = onClear,
                        modifier = Modifier.testTag("lyrics_editor_clear_btn")
                    ) {
                        Text("Clear", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

private fun decodeEvaluateJsString(rawResult: String?): String {
    if (rawResult.isNullOrBlank() || rawResult == "null") return ""
    return runCatching {
        val parsed = JSONTokener(rawResult).nextValue()
        (parsed as? String).orEmpty().trim()
    }.getOrDefault("")
}

/**
 * Fixed read-only DOM extraction snippet:
 * 1) Prefers user-highlighted selection on the web page (Lark Player highlight-and-grab flow).
 * 2) Falls back to Google's built-in Lyrics box (`[data-lyricid]`), Genius containers, or AZLyrics blocks.
 */
private val EXTRACT_LYRICS_JS = """
(function() {
  try {
    var sel = window.getSelection ? window.getSelection().toString().trim() : '';
    if (sel && sel.length >= 20) return sel;

    var googleBox = document.querySelector('[data-lyricid]');
    if (googleBox) {
      var spans = googleBox.querySelectorAll('span[jsname]');
      if (spans && spans.length > 0) {
        var lines = [];
        for (var i = 0; i < spans.length; i++) {
          var t = (spans[i].innerText || '').trim();
          if (t) lines.push(t);
        }
        if (lines.length >= 3) return lines.join('\n');
      }
      var gText = (googleBox.innerText || '').trim();
      if (gText.length >= 20) return gText;
    }

    var genius = document.querySelectorAll('[data-lyrics-container="true"]');
    if (genius && genius.length > 0) {
      var parts = [];
      for (var j = 0; j < genius.length; j++) {
        var gt = (genius[j].innerText || '').trim();
        if (gt) parts.push(gt);
      }
      if (parts.length > 0) return parts.join('\n\n');
    }

    var lrcBlocks = document.querySelectorAll('pre, .lyrics, .lyricbox');
    for (var k = 0; k < lrcBlocks.length; k++) {
      var bt = (lrcBlocks[k].innerText || '').trim();
      if (bt.length >= 40) return bt;
    }
    return '';
  } catch (e) {
    return '';
  }
})();
""".trimIndent()
