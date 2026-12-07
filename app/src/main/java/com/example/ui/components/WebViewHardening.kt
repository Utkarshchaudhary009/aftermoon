package com.example.ui.components

import android.annotation.SuppressLint
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Centralized WebView hardening & low-memory/emulator stability utilities.
 * Prevents Chromium renderer crashes (aw_browser_terminator.cc) on emulators lacking
 * a GPU render node (/dev/dri/renderD128) and blocks ad/video scripts that exhaust
 * renderer RAM or steal MediaCodec decoders from ExoPlayer.
 */
object WebViewHardening {

    private val BLOCKED_AD_TRACKER_DOMAINS = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "googletagmanager.com",
        "google-analytics.com",
        "facebook.net",
        "connect.facebook.net",
        "taboola.com",
        "outbrain.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "adsterra.com",
        "highrevenuegate.com",
        "mgid.com",
        "criteo.com",
        "amazon-adsystem.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "adnxs.com",
        "scorecardresearch.com",
        "quantserve.com",
        "hotjar.com",
        "clarity.ms",
        "exoclick.com",
        "juicyads.com",
        "trafficjunky.net",
        "revcontent.com",
        "histats.com",
        "onclickalgo.com",
        "alwingulla.com"
    )

    private val HEAVY_AD_VIDEO_REGEX = Regex(
        """\.(mp4|m3u8|webm|ts|mov|avi)(?:$|[?#])""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Detects cloud/headless emulators or environments without a hardware GPU render node,
     * where hardware-accelerated Chromium surfaces frequently fail to open rendernode.
     */
    fun shouldStartWithSoftwareLayer(): Boolean {
        val fingerprint = Build.FINGERPRINT.orEmpty().lowercase()
        val model = Build.MODEL.orEmpty().lowercase()
        val hardware = Build.HARDWARE.orEmpty().lowercase()
        val product = Build.PRODUCT.orEmpty().lowercase()
        val isEmulator = fingerprint.contains("generic") ||
            fingerprint.contains("emulator") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            hardware.contains("goldfish") ||
            hardware.contains("ranchu") ||
            product.contains("sdk") ||
            product.contains("emulator")
        if (isEmulator) return true
        val hasRenderNode = runCatching { File("/dev/dri/renderD128").exists() }.getOrDefault(true)
        return !hasRenderNode
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configureSafeWebView(webView: WebView, useSoftwareLayer: Boolean) {
        webView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        if (useSoftwareLayer) {
            webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Keep renderer alive while visible; waive priority when overlay is closed/backgrounded
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
        }
    }

    /**
     * Blocks heavy third-party ad/tracker domains and background ad video streams so
     * third-party download/lyrics sites don't OOM-crash the Chromium renderer or allocate
     * MediaCodec instances that evict ExoPlayer's audio decoder.
     */
    fun shouldBlockResource(host: String?, url: String): Boolean {
        val lowerHost = host?.lowercase().orEmpty()
        if (lowerHost.isNotEmpty() && BLOCKED_AD_TRACKER_DOMAINS.any { domain ->
                lowerHost == domain || lowerHost.endsWith(".$domain")
            }
        ) {
            return true
        }
        // Block background video ads/streams inside our audio/lyrics browsers
        if (HEAVY_AD_VIDEO_REGEX.containsMatchIn(url)) {
            return true
        }
        return false
    }

    fun emptyBlockedResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "No Content",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    /**
     * Synchronously detaches and destroys a WebView on the main thread (required inside
     * onRenderProcessGone and onDispose to avoid Chromium terminator cascades).
     */
    fun safelyDestroyWebView(view: WebView?) {
        if (view == null) return
        runCatching {
            view.stopLoading()
            view.onPause()
            (view.parent as? ViewGroup)?.removeView(view)
            view.removeAllViews()
            view.destroy()
        }
    }
}
