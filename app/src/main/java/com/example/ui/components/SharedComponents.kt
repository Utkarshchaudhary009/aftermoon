package com.example.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import android.content.Context
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.example.R
import com.example.data.artwork.ArtworkAssetKind
import com.example.data.artwork.ArtworkQualityTier
import com.example.data.artwork.ArtworkUidResolver
import com.example.data.artwork.ArtworkVaultRegistry
import com.example.data.artwork.ResolvedArtworkIdentity
import com.example.data.artwork.VaultArtworkModel
import com.example.data.local.TrackEntity
import com.example.ui.theme.ArtworkFallbackGradientsDark
import com.example.ui.theme.ArtworkFallbackGradientsLight
import com.example.ui.theme.MonoNumericStyle
import com.example.ui.theme.SlateMuted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

private enum class ArtworkVisualState {
    IDLE,
    LOADING,
    LOADED,
    FALLBACK
}

/**
 * Incremented at the app root whenever network connectivity reconnects so any remote covers
 * that previously settled into [ArtworkVisualState.FALLBACK] automatically retry loading.
 */
val LocalArtworkRetryEpoch = compositionLocalOf { 0 }

private const val MAX_ARTWORK_AUTO_RETRIES = 2
private val ARTWORK_RETRY_DELAYS_MS = longArrayOf(1_500L, 3_500L)
private const val ARTWORK_KEY_VERSION = "v3"
private const val MAX_PREFETCH_BATCH_SIZE = 24

enum class ArtworkSourceKind {
    REMOTE_URL,
    CONTENT_URI,
    LOCAL_FILE
}

data class CanonicalArtworkSource(
    val kind: ArtworkSourceKind,
    val normalizedUri: String,
    val data: Any,
    val artworkIdentity: ResolvedArtworkIdentity? = null
) {
    val isRemote: Boolean get() = kind == ArtworkSourceKind.REMOTE_URL
    val stableDiskKey: String get() = artworkIdentity?.uid ?: normalizedUri
}

data class BuiltArtworkRequest(
    val source: CanonicalArtworkSource,
    val cacheKey: String,
    val diskCacheKey: String?,
    val desiredQuality: ArtworkQualityTier,
    val request: ImageRequest
)

/**
 * Non-I/O canonical artwork source resolver (never calls File.exists() on the main thread).
 * Remote URLs are deterministically normalized via [ArtworkUidResolver] into a stable Artwork UID.
 */
fun resolveCanonicalArtworkSource(
    localPath: String?,
    remoteUrl: String?
): CanonicalArtworkSource? {
    val trimmedLocal = localPath?.trim().orEmpty()
    if (trimmedLocal.isNotEmpty()) {
        return when {
            trimmedLocal.startsWith("http://", ignoreCase = true) ||
                trimmedLocal.startsWith("https://", ignoreCase = true) -> {
                val identity = ArtworkUidResolver.resolve(trimmedLocal)
                CanonicalArtworkSource(
                    kind = ArtworkSourceKind.REMOTE_URL,
                    normalizedUri = identity?.uid ?: trimmedLocal,
                    data = trimmedLocal,
                    artworkIdentity = identity
                )
            }
            trimmedLocal.startsWith("content://", ignoreCase = true) -> {
                CanonicalArtworkSource(ArtworkSourceKind.CONTENT_URI, trimmedLocal, Uri.parse(trimmedLocal))
            }
            trimmedLocal.startsWith("file://", ignoreCase = true) -> {
                val parsedPath = Uri.parse(trimmedLocal).path?.trim().orEmpty()
                if (parsedPath.isNotEmpty()) {
                    CanonicalArtworkSource(ArtworkSourceKind.LOCAL_FILE, parsedPath, File(parsedPath))
                } else {
                    null
                }
            }
            else -> {
                CanonicalArtworkSource(ArtworkSourceKind.LOCAL_FILE, trimmedLocal, File(trimmedLocal))
            }
        }
    }
    val trimmedRemote = remoteUrl?.trim().orEmpty()
    if (trimmedRemote.isNotEmpty()) {
        val identity = ArtworkUidResolver.resolve(trimmedRemote)
        return CanonicalArtworkSource(
            kind = ArtworkSourceKind.REMOTE_URL,
            normalizedUri = identity?.uid ?: trimmedRemote,
            data = trimmedRemote,
            artworkIdentity = identity
        )
    }
    return null
}

private fun isSyntacticallyValidArtworkPath(path: String): Boolean {
    val trimmed = path.trim()
    if (trimmed.isEmpty()) return false
    return when {
        trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("content://", ignoreCase = true) -> true
        trimmed.startsWith("file://", ignoreCase = true) -> !Uri.parse(trimmed).path.isNullOrBlank()
        else -> true
    }
}

/**
 * Deterministic multi-stop diagonal color gradient shown whenever an item genuinely has no
 * artwork or its image fails to load. Harmonized to the active Light/Dark/AMOLED color scheme.
 */
@Composable
fun ArtworkGradientFallback(
    seed: String,
    modifier: Modifier = Modifier,
    shape: Shape = RectangleShape
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palettes = if (isDark) ArtworkFallbackGradientsDark else ArtworkFallbackGradientsLight
    val colors = remember(seed, isDark) {
        val normalized = seed.trim().lowercase().ifEmpty { "afterlife_fallback" }
        val idx = (normalized.hashCode() and 0x7FFFFFFF) % palettes.size
        palettes[idx]
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = colors,
                    start = Offset.Zero,
                    end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
                )
            )
    )
}

/**
 * Adaptive resolution & color-depth tiers for cover artwork.
 * Uses crisp 32-bit ARGB_8888 for Hero, Banners, and Portrait/Discovery Cards while keeping
 * dense list/mosaic thumbnails fast and memory-conscious.
 */
enum class ArtworkTier(val maxPx: Int) {
    MOSAIC_TILE(96),
    THUMBNAIL(192),
    PORTRAIT(360),
    HERO(800);

    fun resolvedMaxPx(
        budget: com.example.util.MemoryBudget = com.example.util.MemoryBudgetProvider.active
    ): Int = when (this) {
        MOSAIC_TILE -> 96
        THUMBNAIL -> budget.thumbnailMaxPx
        PORTRAIT -> budget.portraitMaxPx
        HERO -> budget.heroMaxPx
    }

    fun resolvedBitmapConfig(
        budget: com.example.util.MemoryBudget = com.example.util.MemoryBudgetProvider.active
    ): Bitmap.Config = when (this) {
        MOSAIC_TILE -> Bitmap.Config.RGB_565
        THUMBNAIL -> budget.thumbnailBitmapConfig
        PORTRAIT, HERO -> budget.highQualityBitmapConfig
    }
}

/**
 * Single authoritative builder for canonical artwork cache keys and Coil [ImageRequest]s.
 * Shared identically by [AlbumArtwork], [ArtworkBannerImage], [MosaicTile],
 * [PlaylistMosaicArtwork], and [prefetchArtworkUrls].
 */
object ArtworkRequestFactory {

    fun buildCacheKey(
        source: CanonicalArtworkSource,
        variantName: String,
        widthPx: Int,
        heightPx: Int,
        bitmapConfig: Bitmap.Config,
        revision: String? = null
    ): String {
        val revSuffix = revision?.trim()?.takeIf { it.isNotEmpty() }?.let { "|r=$it" }.orEmpty()
        val idKey = source.stableDiskKey
        return "$ARTWORK_KEY_VERSION|${source.kind.name}|$idKey|$variantName|${widthPx}x${heightPx}|${bitmapConfig.name}$revSuffix"
    }

    fun buildTierCacheKey(
        source: CanonicalArtworkSource,
        tier: ArtworkTier,
        budget: com.example.util.MemoryBudget = com.example.util.MemoryBudgetProvider.active,
        revision: String? = null
    ): String {
        val px = tier.resolvedMaxPx(budget)
        val config = tier.resolvedBitmapConfig(budget)
        return buildCacheKey(
            source = source,
            variantName = tier.name,
            widthPx = px,
            heightPx = px,
            bitmapConfig = config,
            revision = revision
        )
    }

    fun buildTierRequest(
        context: Context,
        localPath: String?,
        remoteUrl: String?,
        tier: ArtworkTier,
        budget: com.example.util.MemoryBudget = com.example.util.MemoryBudgetProvider.active,
        revision: String? = null,
        retryAttempt: Int = 0,
        isPrefetch: Boolean = false,
        assetKind: ArtworkAssetKind = ArtworkAssetKind.COVER,
        overrideQuality: ArtworkQualityTier? = null
    ): BuiltArtworkRequest? {
        val source = resolveCanonicalArtworkSource(localPath, remoteUrl) ?: return null
        val targetPx = tier.resolvedMaxPx(budget)
        val bitmapConfig = tier.resolvedBitmapConfig(budget)
        val desiredQuality = overrideQuality ?: when (tier) {
            ArtworkTier.HERO -> ArtworkQualityTier.MASTER
            ArtworkTier.MOSAIC_TILE, ArtworkTier.THUMBNAIL, ArtworkTier.PORTRAIT -> ArtworkQualityTier.PREVIEW
        }
        val cacheKey = buildCacheKey(
            source = source,
            variantName = tier.name,
            widthPx = targetPx,
            heightPx = targetPx,
            bitmapConfig = bitmapConfig,
            revision = revision
        )
        val identity = source.artworkIdentity
        val requestData: Any = if (source.isRemote && identity != null) {
            VaultArtworkModel(
                identity = identity,
                desiredQuality = desiredQuality,
                assetKind = assetKind
            )
        } else {
            source.data
        }
        val diskKey = identity?.uid
        val request = ImageRequest.Builder(context)
            .data(requestData)
            .size(targetPx, targetPx)
            .precision(Precision.INEXACT)
            .bitmapConfig(bitmapConfig)
            .memoryCacheKey(cacheKey)
            .apply {
                if (diskKey != null) {
                    diskCacheKey(diskKey)
                }
            }
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .apply {
                if (retryAttempt > 0) {
                    setParameter("retry_attempt", retryAttempt, memoryCacheKey = null)
                }
                if (!isPrefetch) {
                    when (tier) {
                        ArtworkTier.HERO -> {
                            val previewTier = if (source.isRemote) {
                                ArtworkTier.PORTRAIT
                            } else {
                                ArtworkTier.THUMBNAIL
                            }
                            placeholderMemoryCacheKey(
                                buildTierCacheKey(source, previewTier, budget, revision)
                            )
                            crossfade(160)
                        }
                        ArtworkTier.MOSAIC_TILE -> {
                            crossfade(false)
                        }
                        ArtworkTier.THUMBNAIL, ArtworkTier.PORTRAIT -> {
                            crossfade(120)
                        }
                    }
                }
            }
            .build()
        return BuiltArtworkRequest(
            source = source,
            cacheKey = cacheKey,
            diskCacheKey = diskKey,
            desiredQuality = desiredQuality,
            request = request
        )
    }

    fun buildBannerRequest(
        context: Context,
        imageUrl: String?,
        fallbackPath: String?,
        decodeWidthPx: Int,
        decodeHeightPx: Int,
        budget: com.example.util.MemoryBudget = com.example.util.MemoryBudgetProvider.active,
        revision: String? = null,
        retryAttempt: Int = 0,
        crossfadeMs: Int = 200,
        assetKind: ArtworkAssetKind = ArtworkAssetKind.COVER,
        overrideQuality: ArtworkQualityTier? = null
    ): BuiltArtworkRequest? {
        val primary = imageUrl?.trim()?.takeIf { it.isNotEmpty() }
        val source = if (primary != null) {
            resolveCanonicalArtworkSource(localPath = primary, remoteUrl = primary)
        } else {
            resolveCanonicalArtworkSource(localPath = fallbackPath, remoteUrl = null)
        } ?: return null

        val desiredQuality = overrideQuality ?: if (decodeWidthPx >= 500 || decodeHeightPx >= 500) {
            ArtworkQualityTier.MASTER
        } else {
            ArtworkQualityTier.PREVIEW
        }
        val bitmapConfig = budget.highQualityBitmapConfig
        val cacheKey = buildCacheKey(
            source = source,
            variantName = "BANNER",
            widthPx = decodeWidthPx,
            heightPx = decodeHeightPx,
            bitmapConfig = bitmapConfig,
            revision = revision
        )
        val identity = source.artworkIdentity
        val requestData: Any = if (source.isRemote && identity != null) {
            VaultArtworkModel(
                identity = identity,
                desiredQuality = desiredQuality,
                assetKind = assetKind
            )
        } else {
            source.data
        }
        val diskKey = identity?.uid
        val request = ImageRequest.Builder(context)
            .data(requestData)
            .size(decodeWidthPx, decodeHeightPx)
            .precision(Precision.INEXACT)
            .bitmapConfig(bitmapConfig)
            .memoryCacheKey(cacheKey)
            .apply {
                if (diskKey != null) {
                    diskCacheKey(diskKey)
                }
            }
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .apply {
                if (retryAttempt > 0) {
                    setParameter("retry_attempt", retryAttempt, memoryCacheKey = null)
                }
                if (crossfadeMs > 0) {
                    crossfade(crossfadeMs)
                } else {
                    crossfade(false)
                }
            }
            .build()
        return BuiltArtworkRequest(
            source = source,
            cacheKey = cacheKey,
            diskCacheKey = diskKey,
            desiredQuality = desiredQuality,
            request = request
        )
    }
}

/**
 * Speculatively pre-warms upcoming remote or local artwork paths into Coil's disk + Art RAM
 * caches with the exact same canonical cache key, adaptive size, and color config used by
 * [AlbumArtwork], [MosaicTile], and [PlaylistMosaicArtwork].
 */
fun prefetchArtworkUrls(
    context: Context,
    urls: Collection<String?>,
    tier: ArtworkTier = ArtworkTier.THUMBNAIL
) {
    if (urls.isEmpty()) return
    val loader = context.imageLoader
    val memCache = loader.memoryCache
    val budget = com.example.util.MemoryBudgetProvider.active
    val seenKeys = HashSet<String>(urls.size.coerceAtMost(MAX_PREFETCH_BATCH_SIZE))
    var enqueued = 0
    for (raw in urls) {
        if (enqueued >= MAX_PREFETCH_BATCH_SIZE) break
        val modelKey = raw?.trim().orEmpty()
        if (modelKey.isEmpty()) continue
        val isHttp = modelKey.startsWith("http://", true) || modelKey.startsWith("https://", true)
        val built = ArtworkRequestFactory.buildTierRequest(
            context = context,
            localPath = if (isHttp) null else modelKey,
            remoteUrl = if (isHttp) modelKey else null,
            tier = tier,
            budget = budget,
            isPrefetch = true
        ) ?: continue
        if (!seenKeys.add(built.cacheKey)) continue
        if (memCache?.get(MemoryCache.Key(built.cacheKey)) != null) continue
        loader.enqueue(built.request)
        enqueued++
    }
}

@Composable
fun AlbumArtwork(
    localPath: String? = null,
    remoteUrl: String? = null,
    size: Dp = 56.dp,
    cornerRadius: Dp = 14.dp,
    modifier: Modifier = Modifier,
    tier: ArtworkTier = ArtworkTier.THUMBNAIL,
    isPendingSource: Boolean = false,
    fallbackSeed: String = "",
    assetKind: ArtworkAssetKind = ArtworkAssetKind.COVER
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)
    val budget = com.example.util.MemoryBudgetProvider.active
    val canonicalSource = remember(localPath, remoteUrl) {
        resolveCanonicalArtworkSource(localPath, remoteUrl)
    }
    val baseKey = remember(canonicalSource, tier, budget) {
        canonicalSource?.let { ArtworkRequestFactory.buildTierCacheKey(it, tier, budget) }.orEmpty()
    }
    val effectiveSeed = remember(fallbackSeed, baseKey) {
        fallbackSeed.ifBlank { baseKey.ifBlank { "album_art" } }
    }
    val isRemoteModel = canonicalSource?.isRemote == true
    val networkRetryEpoch = LocalArtworkRetryEpoch.current
    var retryAttempt by remember(baseKey) { mutableIntStateOf(0) }
    var pendingRetryTrigger by remember(baseKey) { mutableIntStateOf(0) }
    var lastHandledEpoch by remember(baseKey) { mutableIntStateOf(networkRetryEpoch) }

    val builtRequest = remember(context, localPath, remoteUrl, tier, budget, retryAttempt, assetKind) {
        ArtworkRequestFactory.buildTierRequest(
            context = context,
            localPath = localPath,
            remoteUrl = remoteUrl,
            tier = tier,
            budget = budget,
            retryAttempt = retryAttempt,
            isPrefetch = false,
            assetKind = assetKind
        )
    }
    // Frame-0 instant PREVIEW underlay when Hero upgrades a saved 256px PREVIEW -> 800px MASTER
    val previewUnderlayRequest = remember(context, localPath, remoteUrl, tier, budget, assetKind) {
        val uid = canonicalSource?.artworkIdentity?.uid
        val isUpgradingSavedPreview = tier == ArtworkTier.HERO &&
            uid != null &&
            ArtworkVaultRegistry.store?.peekEntry(uid)?.quality == ArtworkQualityTier.PREVIEW
        if (isUpgradingSavedPreview) {
            ArtworkRequestFactory.buildTierRequest(
                context = context,
                localPath = localPath,
                remoteUrl = remoteUrl,
                tier = ArtworkTier.PORTRAIT,
                budget = budget,
                isPrefetch = false,
                assetKind = assetKind,
                overrideQuality = ArtworkQualityTier.PREVIEW
            )
        } else {
            null
        }
    }
    val activeRequestKey = builtRequest?.cacheKey.orEmpty()

    var visualState by remember(activeRequestKey, isPendingSource) {
        mutableStateOf(
            when {
                isPendingSource && builtRequest == null -> ArtworkVisualState.LOADING
                builtRequest == null -> ArtworkVisualState.FALLBACK
                else -> ArtworkVisualState.IDLE
            }
        )
    }

    LaunchedEffect(activeRequestKey, pendingRetryTrigger) {
        if (pendingRetryTrigger <= 0 || !isRemoteModel) return@LaunchedEffect
        // Self-healing: if a locally saved Vault file failed decode, evict it so retry re-fetches cleanly.
        val uid = canonicalSource?.artworkIdentity?.uid
        if (uid != null && pendingRetryTrigger == 1) {
            ArtworkVaultRegistry.store?.evictCorruptEntry(uid)
        }
        val delayMs = ARTWORK_RETRY_DELAYS_MS
            .getOrElse((pendingRetryTrigger - 1).coerceAtLeast(0)) { ARTWORK_RETRY_DELAYS_MS.last() }
        delay(delayMs)
        retryAttempt = pendingRetryTrigger
    }

    LaunchedEffect(networkRetryEpoch, activeRequestKey) {
        if (networkRetryEpoch > lastHandledEpoch) {
            lastHandledEpoch = networkRetryEpoch
            if (isRemoteModel && visualState == ArtworkVisualState.FALLBACK) {
                visualState = ArtworkVisualState.LOADING
                pendingRetryTrigger = 0
                retryAttempt += 1
            }
        }
    }

    Surface(
        modifier = modifier.size(size),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when (visualState) {
                ArtworkVisualState.LOADING -> {
                    if (previewUnderlayRequest == null) {
                        ShimmerSurface(
                            modifier = Modifier.fillMaxSize(),
                            shape = shape
                        )
                    }
                }
                ArtworkVisualState.FALLBACK -> {
                    ArtworkGradientFallback(
                        seed = effectiveSeed,
                        modifier = Modifier.fillMaxSize(),
                        shape = shape
                    )
                }
                ArtworkVisualState.IDLE, ArtworkVisualState.LOADED -> Unit
            }

            if (previewUnderlayRequest != null && visualState != ArtworkVisualState.LOADED) {
                AsyncImage(
                    model = previewUnderlayRequest.request,
                    placeholder = null,
                    error = null,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (builtRequest != null) {
                val requestKeySnapshot = builtRequest.cacheKey
                AsyncImage(
                    model = builtRequest.request,
                    placeholder = null,
                    error = null,
                    contentDescription = stringResource(R.string.cd_album_art),
                    contentScale = ContentScale.Crop,
                    onLoading = {
                        if (requestKeySnapshot == activeRequestKey) {
                            visualState = ArtworkVisualState.LOADING
                        }
                    },
                    onSuccess = {
                        if (requestKeySnapshot == activeRequestKey) {
                            visualState = ArtworkVisualState.LOADED
                        }
                    },
                    onError = {
                        if (requestKeySnapshot == activeRequestKey) {
                            if (isRemoteModel && pendingRetryTrigger < MAX_ARTWORK_AUTO_RETRIES) {
                                visualState = ArtworkVisualState.LOADING
                                pendingRetryTrigger += 1
                            } else {
                                visualState = ArtworkVisualState.FALLBACK
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

/**
 * Portrait-first circular avatar for Music Taste, Top Artists podiums, Settings preview bubbles,
 * and Wrapped rankings.
 *
 * - Immediately displays a resolved artist portrait (from RAM or persistent Vault map).
 * - While lookup is actively in progress (`!isAvatarSettled`), shows a calm circular shimmer
 *   instead of rushing to display a song's album cover.
 * - Falls back to [fallbackCoverArt] ONLY in the rare case where lookup has settled with no
 *   available portrait (or offline with no cached portrait).
 */
@Composable
fun ArtistPortraitAvatar(
    artistName: String,
    artistAvatarUrl: String?,
    isAvatarSettled: Boolean,
    fallbackCoverArt: String?,
    onRequestArtistAvatar: (String) -> Unit,
    size: Dp,
    tier: ArtworkTier = ArtworkTier.PORTRAIT,
    modifier: Modifier = Modifier
) {
    val persistedPortraitUrl = remember(artistName, artistAvatarUrl) {
        artistAvatarUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: ArtworkVaultRegistry.store?.peekArtistPortrait(artistName)?.portraitUrl
    }

    LaunchedEffect(artistName, persistedPortraitUrl, isAvatarSettled) {
        if (persistedPortraitUrl.isNullOrBlank() && !isAvatarSettled && artistName.isNotBlank()) {
            onRequestArtistAvatar(artistName)
        }
    }

    val isWaitingForPortrait = persistedPortraitUrl.isNullOrBlank() && !isAvatarSettled
    val resolvedRemoteUrl = persistedPortraitUrl
    val resolvedFallbackLocal = if (resolvedRemoteUrl.isNullOrBlank() && isAvatarSettled) {
        fallbackCoverArt
    } else {
        null
    }

    AlbumArtwork(
        localPath = resolvedFallbackLocal,
        remoteUrl = resolvedRemoteUrl,
        size = size,
        cornerRadius = size / 2,
        tier = tier,
        isPendingSource = isWaitingForPortrait,
        fallbackSeed = artistName,
        assetKind = ArtworkAssetKind.ARTIST,
        modifier = modifier
    )
}

/**
 * Full-bleed or card-shaped editorial banner image (Artist Hero, Landscape Artist Pane, About Card)
 * with continuous synchronized shimmer during upstream lookup & decode and a deterministic color
 * gradient fallback when unavailable or failed.
 */
@Composable
fun ArtworkBannerImage(
    imageUrl: String?,
    fallbackPath: String?,
    fallbackSeed: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    isPendingSource: Boolean = false,
    decodeWidthPx: Int = 800,
    decodeHeightPx: Int = 800,
    crossfadeMs: Int = 200,
    shape: Shape = RectangleShape,
    assetKind: ArtworkAssetKind = ArtworkAssetKind.ARTIST
) {
    val context = LocalContext.current
    val budget = com.example.util.MemoryBudgetProvider.active
    val networkRetryEpoch = LocalArtworkRetryEpoch.current

    val baseBuilt = remember(
        context,
        imageUrl,
        fallbackPath,
        decodeWidthPx,
        decodeHeightPx,
        budget,
        crossfadeMs,
        assetKind
    ) {
        ArtworkRequestFactory.buildBannerRequest(
            context = context,
            imageUrl = imageUrl,
            fallbackPath = fallbackPath,
            decodeWidthPx = decodeWidthPx,
            decodeHeightPx = decodeHeightPx,
            budget = budget,
            retryAttempt = 0,
            crossfadeMs = crossfadeMs,
            assetKind = assetKind
        )
    }
    val baseKey = baseBuilt?.cacheKey.orEmpty()
    val isRemoteModel = baseBuilt?.source?.isRemote == true
    var retryAttempt by remember(baseKey) { mutableIntStateOf(0) }
    var pendingRetryTrigger by remember(baseKey) { mutableIntStateOf(0) }
    var lastHandledEpoch by remember(baseKey) { mutableIntStateOf(networkRetryEpoch) }

    val builtRequest = remember(baseBuilt, retryAttempt) {
        if (retryAttempt == 0) {
            baseBuilt
        } else {
            ArtworkRequestFactory.buildBannerRequest(
                context = context,
                imageUrl = imageUrl,
                fallbackPath = fallbackPath,
                decodeWidthPx = decodeWidthPx,
                decodeHeightPx = decodeHeightPx,
                budget = budget,
                retryAttempt = retryAttempt,
                crossfadeMs = crossfadeMs,
                assetKind = assetKind
            )
        }
    }
    val previewUnderlay = remember(baseBuilt, context, imageUrl, fallbackPath, budget, assetKind) {
        val uid = baseBuilt?.source?.artworkIdentity?.uid
        val isUpgradingSavedPreview = baseBuilt?.desiredQuality == ArtworkQualityTier.MASTER &&
            uid != null &&
            ArtworkVaultRegistry.store?.peekEntry(uid)?.quality == ArtworkQualityTier.PREVIEW
        if (isUpgradingSavedPreview) {
            ArtworkRequestFactory.buildBannerRequest(
                context = context,
                imageUrl = imageUrl,
                fallbackPath = fallbackPath,
                decodeWidthPx = ArtworkUidResolver.PREVIEW_TARGET_PX,
                decodeHeightPx = ArtworkUidResolver.PREVIEW_TARGET_PX,
                budget = budget,
                crossfadeMs = 0,
                assetKind = assetKind,
                overrideQuality = ArtworkQualityTier.PREVIEW
            )
        } else {
            null
        }
    }
    val activeRequestKey = builtRequest?.cacheKey.orEmpty()

    var visualState by remember(activeRequestKey, isPendingSource) {
        mutableStateOf(
            when {
                isPendingSource && builtRequest == null -> ArtworkVisualState.LOADING
                builtRequest == null -> ArtworkVisualState.FALLBACK
                else -> ArtworkVisualState.IDLE
            }
        )
    }

    LaunchedEffect(activeRequestKey, pendingRetryTrigger) {
        if (pendingRetryTrigger <= 0 || !isRemoteModel) return@LaunchedEffect
        val uid = baseBuilt?.source?.artworkIdentity?.uid
        if (uid != null && pendingRetryTrigger == 1) {
            ArtworkVaultRegistry.store?.evictCorruptEntry(uid)
        }
        val delayMs = ARTWORK_RETRY_DELAYS_MS
            .getOrElse((pendingRetryTrigger - 1).coerceAtLeast(0)) { ARTWORK_RETRY_DELAYS_MS.last() }
        delay(delayMs)
        retryAttempt = pendingRetryTrigger
    }

    LaunchedEffect(networkRetryEpoch, activeRequestKey) {
        if (networkRetryEpoch > lastHandledEpoch) {
            lastHandledEpoch = networkRetryEpoch
            if (isRemoteModel && visualState == ArtworkVisualState.FALLBACK) {
                visualState = ArtworkVisualState.LOADING
                pendingRetryTrigger = 0
                retryAttempt += 1
            }
        }
    }

    Box(modifier = modifier.clip(shape)) {
        when (visualState) {
            ArtworkVisualState.LOADING -> {
                if (previewUnderlay == null) {
                    ShimmerSurface(
                        modifier = Modifier.fillMaxSize(),
                        shape = shape
                    )
                }
            }
            ArtworkVisualState.FALLBACK -> {
                ArtworkGradientFallback(
                    seed = fallbackSeed,
                    modifier = Modifier.fillMaxSize(),
                    shape = shape
                )
            }
            ArtworkVisualState.IDLE, ArtworkVisualState.LOADED -> Unit
        }

        if (previewUnderlay != null && visualState != ArtworkVisualState.LOADED) {
            AsyncImage(
                model = previewUnderlay.request,
                placeholder = null,
                error = null,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (builtRequest != null) {
            val requestKeySnapshot = builtRequest.cacheKey
            AsyncImage(
                model = builtRequest.request,
                placeholder = null,
                error = null,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onLoading = {
                    if (requestKeySnapshot == activeRequestKey) {
                        visualState = ArtworkVisualState.LOADING
                    }
                },
                onSuccess = {
                    if (requestKeySnapshot == activeRequestKey) {
                        visualState = ArtworkVisualState.LOADED
                    }
                },
                onError = {
                    if (requestKeySnapshot == activeRequestKey) {
                        if (isRemoteModel && pendingRetryTrigger < MAX_ARTWORK_AUTO_RETRIES) {
                            visualState = ArtworkVisualState.LOADING
                            pendingRetryTrigger += 1
                        } else {
                            visualState = ArtworkVisualState.FALLBACK
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun PlaylistMosaicArtwork(
    coverPaths: List<String>,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    isLoading: Boolean = false,
    fallbackSeed: String = ""
) {
    val shape = RoundedCornerShape(cornerRadius)
    val validPaths = remember(coverPaths) {
        coverPaths.asSequence()
            .filter(::isSyntacticallyValidArtworkPath)
            .take(4)
            .toList()
    }
    val effectiveSeed = remember(fallbackSeed, coverPaths) {
        fallbackSeed.ifBlank { coverPaths.firstOrNull().orEmpty().ifBlank { "playlist_mosaic" } }
    }
    Surface(
        modifier = modifier.aspectRatio(1f),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        if (validPaths.size >= 4) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f)) {
                    MosaicTile(
                        path = validPaths[0],
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        tier = ArtworkTier.MOSAIC_TILE,
                        fallbackSeed = "${effectiveSeed}_0"
                    )
                    MosaicTile(
                        path = validPaths[1],
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        tier = ArtworkTier.MOSAIC_TILE,
                        fallbackSeed = "${effectiveSeed}_1"
                    )
                }
                Row(Modifier.weight(1f)) {
                    MosaicTile(
                        path = validPaths[2],
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        tier = ArtworkTier.MOSAIC_TILE,
                        fallbackSeed = "${effectiveSeed}_2"
                    )
                    MosaicTile(
                        path = validPaths[3],
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        tier = ArtworkTier.MOSAIC_TILE,
                        fallbackSeed = "${effectiveSeed}_3"
                    )
                }
            }
        } else if (validPaths.isNotEmpty()) {
            // Single-cover playlist uses device-resolved THUMBNAIL tier through ArtworkRequestFactory
            MosaicTile(
                path = validPaths.first(),
                modifier = Modifier.fillMaxSize(),
                tier = ArtworkTier.THUMBNAIL,
                fallbackSeed = effectiveSeed
            )
        } else if (isLoading) {
            ShimmerSurface(
                modifier = Modifier.fillMaxSize(),
                shape = shape
            )
        } else {
            ArtworkGradientFallback(
                seed = effectiveSeed,
                modifier = Modifier.fillMaxSize(),
                shape = shape
            )
        }
    }
}

@Composable
private fun MosaicTile(
    path: String,
    modifier: Modifier,
    tier: ArtworkTier = ArtworkTier.MOSAIC_TILE,
    fallbackSeed: String = path
) {
    val context = LocalContext.current
    val budget = com.example.util.MemoryBudgetProvider.active
    val builtRequest = remember(context, path, tier, budget) {
        val isHttp = path.startsWith("http://", true) || path.startsWith("https://", true)
        ArtworkRequestFactory.buildTierRequest(
            context = context,
            localPath = if (isHttp) null else path,
            remoteUrl = if (isHttp) path else null,
            tier = tier,
            budget = budget,
            isPrefetch = false
        )
    }
    val activeRequestKey = builtRequest?.cacheKey.orEmpty()
    var tileState by remember(activeRequestKey) {
        mutableStateOf(
            if (builtRequest == null) ArtworkVisualState.FALLBACK else ArtworkVisualState.IDLE
        )
    }

    Box(modifier = modifier) {
        when (tileState) {
            ArtworkVisualState.LOADING -> {
                ShimmerSurface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RectangleShape
                )
            }
            ArtworkVisualState.FALLBACK -> {
                ArtworkGradientFallback(
                    seed = fallbackSeed,
                    modifier = Modifier.fillMaxSize(),
                    shape = RectangleShape
                )
            }
            ArtworkVisualState.IDLE, ArtworkVisualState.LOADED -> Unit
        }

        if (builtRequest != null) {
            val requestKeySnapshot = builtRequest.cacheKey
            AsyncImage(
                model = builtRequest.request,
                placeholder = null,
                error = null,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onLoading = {
                    if (requestKeySnapshot == activeRequestKey) {
                        tileState = ArtworkVisualState.LOADING
                    }
                },
                onSuccess = {
                    if (requestKeySnapshot == activeRequestKey) {
                        tileState = ArtworkVisualState.LOADED
                    }
                },
                onError = {
                    if (requestKeySnapshot == activeRequestKey) {
                        tileState = ArtworkVisualState.FALLBACK
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun AnimatedEqualizerBars(
    isPlaying: Boolean,
    color: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    val barFractions: List<Float> = if (isPlaying) {
        val transition = rememberInfiniteTransition(label = "eq")
        val bar1 by transition.animateFloat(
            initialValue = 0.28f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
            label = "bar1"
        )
        val bar2 by transition.animateFloat(
            initialValue = 0.95f,
            targetValue = 0.30f,
            animationSpec = infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse),
            label = "bar2"
        )
        val bar3 by transition.animateFloat(
            initialValue = 0.42f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(360, easing = LinearEasing), RepeatMode.Reverse),
            label = "bar3"
        )
        val bar4 by transition.animateFloat(
            initialValue = 0.72f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(tween(460, easing = LinearEasing), RepeatMode.Reverse),
            label = "bar4"
        )
        listOf(bar1, bar2, bar3, bar4)
    } else {
        listOf(0.40f, 0.75f, 0.55f, 0.35f)
    }

    Row(
        modifier = modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        barFractions.forEach { fraction ->
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height((14 * fraction).dp)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

/**
 * Clean cover-first track row without any number listing:
 * Left: crisp album cover artwork with live equalizer overlay when playing.
 * Center: song title + single muted "Artist • 4:21" line.
 * Right: minimal horizontal ellipsis (...) opening actions cleanly.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TrackRowItem(
    track: TrackEntity,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onMatchSpotifyCover: () -> Unit,
    onEditMetadata: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleSuffix: String? = null,
    onSearchLyrics: (() -> Unit)? = null,
    onGoToArtist: (() -> Unit)? = null,
    onExportToPublicMusic: (() -> Unit)? = null,
    extraTrailingContent: (@Composable () -> Unit)? = null
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current

    SwipeableTrackContainer(
        isFavorite = track.isFavorite,
        enabled = extraTrailingContent == null,
        onSwipePlayNext = onPlayNext,
        onSwipeToggleFavorite = onToggleFavorite,
        modifier = modifier
    ) {
        val rowContainerColor by animateColorAsState(
            targetValue = if (isCurrentTrack) {
                MaterialTheme.colorScheme.surfaceContainerLow
            } else {
                MaterialTheme.colorScheme.background
            },
            animationSpec = tween(durationMillis = 220),
            label = "track_row_bg"
        )
        val titleColor by animateColorAsState(
            targetValue = if (isCurrentTrack) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            animationSpec = tween(durationMillis = 220),
            label = "track_row_title"
        )
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("track_row_${track.id}")
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = if (extraTrailingContent == null) {
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            menuExpanded = true
                        }
                    } else {
                        null
                    }
                ),
            shape = RoundedCornerShape(14.dp),
            color = rowContainerColor
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Always show crisp album cover art with live equalizer overlay when playing (zero numbering)
                val artSize = 48.dp
                Box(contentAlignment = Alignment.Center) {
                    AlbumArtwork(
                        localPath = track.coverArtPath,
                        size = artSize,
                        cornerRadius = 11.dp,
                        fallbackSeed = track.title
                    )
                    if (isCurrentTrack) {
                        Box(
                            modifier = Modifier
                                .size(artSize)
                                .clip(RoundedCornerShape(11.dp))
                                .background(Color.Black.copy(alpha = 0.48f)),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedEqualizerBars(isPlaying = isPlaying, color = Color.White)
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.SemiBold,
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (track.isFavorite) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Filled.Favorite,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    val subtitle = buildString {
                        append(track.artist)
                        if (track.durationMs > 0L) {
                            append("  •  ")
                            append(formatDuration(track.durationMs))
                        }
                        if (!subtitleSuffix.isNullOrBlank()) {
                            append("  •  ")
                            append(subtitleSuffix)
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (extraTrailingContent != null) {
                    extraTrailingContent()
                } else {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("track_menu_${track.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreHoriz,
                            contentDescription = stringResource(R.string.cd_more_options),
                            tint = SlateMuted
                        )
                    }
                }
            }
        }
    }

    if (menuExpanded && extraTrailingContent == null) {
        ModalBottomSheet(
            onDismissRequest = { menuExpanded = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AlbumArtwork(
                        localPath = track.coverArtPath,
                        size = 52.dp,
                        cornerRadius = 13.dp,
                        fallbackSeed = track.title
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append(track.artist)
                                if (track.album.isNotBlank()) {
                                    append("  •  ")
                                    append(track.album)
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Hick's Law + Miller's Law: 3-Tile Quick Action Strip for top-frequency actions
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TrackQuickActionTile(
                        icon = Icons.Filled.PlayArrow,
                        label = "Play Next",
                        onClick = {
                            menuExpanded = false
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPlayNext()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TrackQuickActionTile(
                        icon = if (track.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        label = if (track.isFavorite) "Favorited" else "Favorite",
                        tint = if (track.isFavorite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                        onClick = {
                            menuExpanded = false
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onToggleFavorite()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TrackQuickActionTile(
                        icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                        label = "Playlist",
                        onClick = {
                            menuExpanded = false
                            onAddToPlaylist()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Spacer(Modifier.height(6.dp))

                TrackSheetActionRow(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    label = "Add to Queue",
                    onClick = {
                        menuExpanded = false
                        onAddToQueue()
                    }
                )
                val multiArtistTrack = remember(track.artist, track.title) {
                    com.example.util.ArtistCreditParser.hasMultipleArtists(track.artist, track.title)
                }
                if (onGoToArtist != null &&
                    track.artist.isNotBlank() &&
                    !track.artist.equals("Unknown Artist", ignoreCase = true)
                ) {
                    TrackSheetActionRow(
                        icon = Icons.Filled.Person,
                        label = if (multiArtistTrack) "View Artists" else stringResource(R.string.artist_go_to),
                        onClick = {
                            menuExpanded = false
                            onGoToArtist()
                        }
                    )
                }
                TrackSheetActionRow(
                    icon = Icons.Filled.Album,
                    label = "Fix Cover Art",
                    onClick = {
                        menuExpanded = false
                        onMatchSpotifyCover()
                    }
                )
                TrackSheetActionRow(
                    icon = Icons.Filled.Edit,
                    label = "Edit Info",
                    onClick = {
                        menuExpanded = false
                        onEditMetadata()
                    }
                )
                if (onExportToPublicMusic != null && track.id > 0L) {
                    TrackSheetActionRow(
                        icon = Icons.AutoMirrored.Filled.DriveFileMove,
                        label = "Export to Public Music",
                        onClick = {
                            menuExpanded = false
                            onExportToPublicMusic()
                        }
                    )
                }

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    modifier = Modifier.padding(vertical = 6.dp)
                )

                TrackSheetActionRow(
                    icon = Icons.Filled.DeleteOutline,
                    label = "Delete",
                    tint = MaterialTheme.colorScheme.error,
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    }
                )

                Spacer(Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun TrackQuickActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .height(68.dp)
            .tactilePressScale(pressedScale = 0.95f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TrackSheetActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = tint
        )
    }
}

fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "0:00"
    val totalSeconds = durationMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun formatDurationSeconds(seconds: Long): String = formatDuration(seconds * 1000L)

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        String.format(Locale.US, "%.0f KB", kb)
    }
}
