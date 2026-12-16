package com.example.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.LruCache
import androidx.annotation.ColorInt
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import com.example.data.artwork.ArtworkAssetKind
import com.example.data.artwork.ArtworkQualityTier
import com.example.data.artwork.ArtworkUidResolver
import com.example.data.artwork.VaultArtworkModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class ArtworkDynamicPalette(
    val backgroundTop: Color,
    val backgroundBottom: Color,
    val glowAccent: Color,
    val onBackground: Color,
    val onBackgroundMuted: Color,
    val accent: Color,
    val onAccent: Color,
    val surfaceCard: Color,
    val lyricsCardBackground: Color,
    val lyricsBadgeBackground: Color,
    val waveformInactive: Color,
    val miniPlayerContainer: Color,
    val miniPlayerOnContainer: Color,
    val miniPlayerMuted: Color,
    val isLightBackground: Boolean
)

internal data class ExtractedSwatches(
    @ColorInt val dominant: Int?,
    @ColorInt val vibrant: Int?,
    @ColorInt val lightVibrant: Int?,
    @ColorInt val darkVibrant: Int?,
    @ColorInt val muted: Int?,
    @ColorInt val darkMuted: Int?,
    @ColorInt val lightMuted: Int?
)

internal object ArtworkSwatchCache {
    private val cache = LruCache<String, ExtractedSwatches>(500)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<ExtractedSwatches?>>()

    fun configureMaxSize(maxEntries: Int) {
        synchronized(cache) {
            cache.resize(maxEntries.coerceAtLeast(32))
        }
    }

    fun maxSize(): Int = synchronized(cache) { cache.maxSize() }

    fun size(): Int = synchronized(cache) { cache.size() }

    fun get(key: String): ExtractedSwatches? = synchronized(cache) { cache.get(key) }

    fun put(key: String, value: ExtractedSwatches) = synchronized(cache) { cache.put(key, value) }

    fun clear() {
        synchronized(cache) { cache.evictAll() }
        inFlight.clear()
    }

    /**
     * Deduplicates concurrent palette extractions for the same canonical artwork key so
     * preload jobs and active UI surfaces share a single decode instead of racing.
     */
    suspend fun getOrExtract(
        key: String,
        extractor: suspend () -> ExtractedSwatches?
    ): ExtractedSwatches? {
        val normalized = key.trim()
        if (normalized.isEmpty()) return null
        get(normalized)?.let { return it }

        val newDeferred = CompletableDeferred<ExtractedSwatches?>()
        val existing = inFlight.putIfAbsent(normalized, newDeferred)
        if (existing != null) {
            return existing.await()
        }

        return try {
            val extracted = extractor()
            if (extracted != null) {
                put(normalized, extracted)
            }
            newDeferred.complete(extracted)
            extracted
        } catch (t: Throwable) {
            newDeferred.complete(null)
            throw t
        } finally {
            inFlight.remove(normalized, newDeferred)
        }
    }
}

/**
 * Pre-extracts and caches dynamic palette swatches for an upcoming track so the atmospheric
 * Now Playing gradient transitions on frame 1 with zero delay on track skip.
 */
suspend fun preloadArtworkPalette(context: Context, coverArtPath: String?) {
    val rawPath = coverArtPath?.trim().orEmpty()
    if (rawPath.isEmpty()) return
    val normalizedKey = ArtworkUidResolver.resolvePaletteKey(rawPath)
    if (normalizedKey.isEmpty()) return
    ArtworkSwatchCache.getOrExtract(normalizedKey) {
        extractSwatchesFromArtwork(context, rawPath)
    }
}

private fun defaultDynamicPalette(colorScheme: ColorScheme): ArtworkDynamicPalette {
    val deepTop = Color(0xFF18181D)
    val deepBottom = Color(0xFF0B0B0F)
    val crispWhite = Color(0xFFF6F6F9)
    val mutedLight = Color(0xFFB4B6C2)
    val accentColor = Color(0xFFEDEFF5)
    return ArtworkDynamicPalette(
        backgroundTop = deepTop,
        backgroundBottom = deepBottom,
        glowAccent = Color(0xFF2D3142),
        onBackground = crispWhite,
        onBackgroundMuted = mutedLight,
        accent = accentColor,
        onAccent = Color(0xFF121216),
        surfaceCard = Color(0xFF22232B),
        lyricsCardBackground = Color(0xFF15161C),
        lyricsBadgeBackground = Color(0xFF23252F),
        waveformInactive = crispWhite.copy(alpha = 0.24f),
        miniPlayerContainer = CharcoalElevated,
        miniPlayerOnContainer = AlabasterCanvas,
        miniPlayerMuted = SlateMuted,
        isLightBackground = false
    )
}

/**
 * Extracts the dominant & accent colors from album artwork via AndroidX Palette
 * and smoothly animates the resulting high-contrast color tokens for the playback screen.
 */
@Composable
fun rememberArtworkDynamicPalette(coverArtPath: String?): ArtworkDynamicPalette {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val fallback = remember(colorScheme) { defaultDynamicPalette(colorScheme) }

    val rawPath = coverArtPath?.trim().orEmpty()
    val normalizedKey = remember(rawPath) { ArtworkUidResolver.resolvePaletteKey(rawPath) }
    var targetPalette by remember(normalizedKey, fallback) {
        val cached = normalizedKey.takeIf { it.isNotEmpty() }?.let(ArtworkSwatchCache::get)
        mutableStateOf(
            if (cached != null) buildDynamicPalette(cached, fallback) else fallback
        )
    }

    LaunchedEffect(normalizedKey, fallback) {
        if (normalizedKey.isEmpty() || rawPath.isEmpty()) {
            targetPalette = fallback
            return@LaunchedEffect
        }
        val cached = ArtworkSwatchCache.get(normalizedKey)
        if (cached != null) {
            targetPalette = buildDynamicPalette(cached, fallback)
            return@LaunchedEffect
        }
        val swatches = ArtworkSwatchCache.getOrExtract(normalizedKey) {
            extractSwatchesFromArtwork(context, rawPath)
        }
        if (swatches != null) {
            targetPalette = buildDynamicPalette(swatches, fallback)
        } else {
            targetPalette = fallback
        }
    }

    val animSpec = remember { tween<Color>(durationMillis = 520) }

    val bgTop by animateColorAsState(targetPalette.backgroundTop, animSpec, label = "np_bg_top")
    val bgBottom by animateColorAsState(targetPalette.backgroundBottom, animSpec, label = "np_bg_bottom")
    val glow by animateColorAsState(targetPalette.glowAccent, animSpec, label = "np_glow")
    val onBg by animateColorAsState(targetPalette.onBackground, animSpec, label = "np_on_bg")
    val onBgMuted by animateColorAsState(targetPalette.onBackgroundMuted, animSpec, label = "np_on_bg_muted")
    val accent by animateColorAsState(targetPalette.accent, animSpec, label = "np_accent")
    val onAccent by animateColorAsState(targetPalette.onAccent, animSpec, label = "np_on_accent")
    val surfaceCard by animateColorAsState(targetPalette.surfaceCard, animSpec, label = "np_surface_card")
    val lyricsCardBg by animateColorAsState(targetPalette.lyricsCardBackground, animSpec, label = "np_lyrics_card_bg")
    val lyricsBadgeBg by animateColorAsState(targetPalette.lyricsBadgeBackground, animSpec, label = "np_lyrics_badge_bg")
    val waveformInactive by animateColorAsState(targetPalette.waveformInactive, animSpec, label = "np_wave_inactive")
    val miniContainer by animateColorAsState(targetPalette.miniPlayerContainer, animSpec, label = "mini_bg")
    val miniOnContainer by animateColorAsState(targetPalette.miniPlayerOnContainer, animSpec, label = "mini_on_bg")
    val miniMuted by animateColorAsState(targetPalette.miniPlayerMuted, animSpec, label = "mini_muted")

    return ArtworkDynamicPalette(
        backgroundTop = bgTop,
        backgroundBottom = bgBottom,
        glowAccent = glow,
        onBackground = onBg,
        onBackgroundMuted = onBgMuted,
        accent = accent,
        onAccent = onAccent,
        surfaceCard = surfaceCard,
        lyricsCardBackground = lyricsCardBg,
        lyricsBadgeBackground = lyricsBadgeBg,
        waveformInactive = waveformInactive,
        miniPlayerContainer = miniContainer,
        miniPlayerOnContainer = miniOnContainer,
        miniPlayerMuted = miniMuted,
        isLightBackground = targetPalette.isLightBackground
    )
}

private suspend fun extractSwatchesFromArtwork(
    context: Context,
    coverArtPath: String
): ExtractedSwatches? = withContext(Dispatchers.IO) {
    runCatching {
        val model: Any = when {
            coverArtPath.startsWith("http://", ignoreCase = true) ||
                coverArtPath.startsWith("https://", ignoreCase = true) -> {
                val identity = ArtworkUidResolver.resolve(coverArtPath)
                if (identity != null) {
                    VaultArtworkModel(
                        identity = identity,
                        desiredQuality = ArtworkQualityTier.PREVIEW,
                        assetKind = ArtworkAssetKind.COVER
                    )
                } else {
                    coverArtPath
                }
            }
            coverArtPath.startsWith("content://", ignoreCase = true) -> Uri.parse(coverArtPath)
            coverArtPath.startsWith("file://", ignoreCase = true) -> {
                val path = Uri.parse(coverArtPath).path ?: return@runCatching null
                val file = File(path)
                if (!file.exists()) return@runCatching null
                file
            }
            else -> {
                val file = File(coverArtPath)
                if (!file.exists()) return@runCatching null
                file
            }
        }

        val request = ImageRequest.Builder(context)
            .data(model)
            .size(96, 96)
            .precision(Precision.INEXACT)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .allowHardware(false)
            .build()

        val result = context.imageLoader.execute(request) as? SuccessResult
            ?: return@runCatching null

        var ownsRawBitmap = false
        val rawBitmap = when (val drawable = result.drawable) {
            is BitmapDrawable -> drawable.bitmap
            else -> {
                ownsRawBitmap = true
                drawable.toBitmap(width = 96, height = 96, config = Bitmap.Config.RGB_565)
            }
        } ?: return@runCatching null

        val softwareBitmap = if (rawBitmap.config == Bitmap.Config.HARDWARE) {
            rawBitmap.copy(Bitmap.Config.RGB_565, false)
        } else {
            rawBitmap
        } ?: return@runCatching null

        val palette = try {
            Palette.from(softwareBitmap)
                .maximumColorCount(12)
                .resizeBitmapArea(96 * 96)
                .generate()
        } finally {
            if (softwareBitmap !== rawBitmap) {
                softwareBitmap.recycle()
            }
            if (ownsRawBitmap) {
                rawBitmap.recycle()
            }
        }

        val dominant = palette.dominantSwatch?.rgb
        val vibrant = palette.vibrantSwatch?.rgb
        val lightVibrant = palette.lightVibrantSwatch?.rgb
        val darkVibrant = palette.darkVibrantSwatch?.rgb
        val muted = palette.mutedSwatch?.rgb
        val darkMuted = palette.darkMutedSwatch?.rgb
        val lightMuted = palette.lightMutedSwatch?.rgb

        if (dominant == null && vibrant == null && muted == null) return@runCatching null

        ExtractedSwatches(
            dominant = dominant,
            vibrant = vibrant,
            lightVibrant = lightVibrant,
            darkVibrant = darkVibrant,
            muted = muted,
            darkMuted = darkMuted,
            lightMuted = lightMuted
        )
    }.getOrNull()
}

private fun buildDynamicPalette(
    swatches: ExtractedSwatches,
    fallback: ArtworkDynamicPalette
): ArtworkDynamicPalette {
    val dominantRgb = swatches.dominant
        ?: swatches.vibrant
        ?: swatches.muted
        ?: return fallback

    val domHsl = FloatArray(3)
    ColorUtils.colorToHSL(dominantRgb, domHsl)
    val domHue = domHsl[0]
    val domSat = domHsl[1]
    val domLight = domHsl[2]

    // Always bake a rich, 100% opaque dark atmospheric canvas tinted by the artwork's dominant hue
    val accentSeedRgb = swatches.lightVibrant ?: swatches.vibrant ?: swatches.lightMuted ?: dominantRgb
    val accentHsl = FloatArray(3)
    ColorUtils.colorToHSL(accentSeedRgb, accentHsl)

    val bgSat = if (domSat < 0.08f) domSat else domSat.coerceIn(0.20f, 0.56f)
    val topL = domLight.coerceIn(0.14f, 0.25f)
    val bottomL = (topL - 0.09f).coerceIn(0.05f, 0.12f)

    val bgTopRgb = ColorUtils.HSLToColor(floatArrayOf(domHue, bgSat, topL))
    val bgBottomRgb = ColorUtils.HSLToColor(floatArrayOf(domHue, (bgSat * 0.88f).coerceAtMost(0.48f), bottomL))
    val glowRgb = swatches.vibrant ?: swatches.lightVibrant ?: dominantRgb

    val lightInkSat = domSat.coerceAtMost(0.14f)
    val onBgRgb = ensureTextContrast(
        candidate = ColorUtils.HSLToColor(floatArrayOf(domHue, lightInkSat, 0.96f)),
        background = bgTopRgb,
        preferDark = false,
        minRatio = 7.0
    )
    val onBgMutedRgb = ensureTextContrast(
        candidate = ColorUtils.HSLToColor(floatArrayOf(domHue, lightInkSat * 1.1f, 0.78f)),
        background = bgTopRgb,
        preferDark = false,
        minRatio = 4.5
    )

    val brightAccentSat = if (accentHsl[1] < 0.12f) {
        0.05f
    } else {
        accentHsl[1].coerceIn(0.35f, 0.80f)
    }
    val accentRgb = ensureTextContrast(
        candidate = ColorUtils.HSLToColor(floatArrayOf(accentHsl[0], brightAccentSat, 0.80f)),
        background = bgTopRgb,
        preferDark = false,
        minRatio = 4.5
    )
    val onAccentRgb = ensureTextContrast(
        candidate = ColorUtils.HSLToColor(floatArrayOf(accentHsl[0], (brightAccentSat * 0.4f).coerceAtMost(0.28f), 0.12f)),
        background = accentRgb,
        preferDark = true,
        minRatio = 6.0
    )

    val surfaceCardColor = Color(ColorUtils.blendARGB(bgTopRgb, 0xFFFFFFFF.toInt(), 0.10f))
    val lyricsCardBgColor = Color(ColorUtils.blendARGB(bgBottomRgb, 0xFF000000.toInt(), 0.35f))
    val lyricsBadgeBgColor = Color(ColorUtils.blendARGB(bgTopRgb, 0xFFFFFFFF.toInt(), 0.12f))
    val waveformInactiveColor = Color(onBgRgb).copy(alpha = 0.28f)

    // MiniPlayer keeps its signature deep-docked contrast, tinted with the artwork's dominant hue
    val miniSeedRgb = swatches.darkMuted ?: swatches.darkVibrant ?: dominantRgb
    val miniHsl = FloatArray(3)
    ColorUtils.colorToHSL(miniSeedRgb, miniHsl)
    val miniSat = if (miniHsl[1] < 0.08f) miniHsl[1] else miniHsl[1].coerceIn(0.18f, 0.46f)
    val miniBgRgb = ColorUtils.HSLToColor(floatArrayOf(miniHsl[0], miniSat, 0.13f))
    val miniOnBgRgb = ColorUtils.HSLToColor(floatArrayOf(miniHsl[0], 0.10f, 0.96f))
    val miniMutedRgb = ColorUtils.HSLToColor(floatArrayOf(miniHsl[0], 0.14f, 0.74f))

    return ArtworkDynamicPalette(
        backgroundTop = Color(bgTopRgb).copy(alpha = 1f),
        backgroundBottom = Color(bgBottomRgb).copy(alpha = 1f),
        glowAccent = Color(glowRgb),
        onBackground = Color(onBgRgb),
        onBackgroundMuted = Color(onBgMutedRgb),
        accent = Color(accentRgb),
        onAccent = Color(onAccentRgb),
        surfaceCard = surfaceCardColor,
        lyricsCardBackground = lyricsCardBgColor,
        lyricsBadgeBackground = lyricsBadgeBgColor,
        waveformInactive = waveformInactiveColor,
        miniPlayerContainer = Color(miniBgRgb).copy(alpha = 1f),
        miniPlayerOnContainer = Color(miniOnBgRgb),
        miniPlayerMuted = Color(miniMutedRgb),
        isLightBackground = false
    )
}

@ColorInt
private fun ensureTextContrast(
    @ColorInt candidate: Int,
    @ColorInt background: Int,
    preferDark: Boolean,
    minRatio: Double
): Int {
    if (ColorUtils.calculateContrast(candidate, background) >= minRatio) {
        return candidate
    }
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(candidate, hsl)
    for (step in 1..12) {
        val adjustedL = if (preferDark) {
            (hsl[2] - step * 0.04f).coerceAtLeast(0.04f)
        } else {
            (hsl[2] + step * 0.04f).coerceAtMost(0.98f)
        }
        val next = ColorUtils.HSLToColor(floatArrayOf(hsl[0], hsl[1], adjustedL))
        if (ColorUtils.calculateContrast(next, background) >= minRatio) {
            return next
        }
    }
    return if (preferDark) 0xFF111114.toInt() else 0xFFF8F8FA.toInt()
}
