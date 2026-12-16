package com.example.data.artwork

import android.util.Log
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.map.Mapper
import coil.request.Options
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Canonical data model passed into Coil for remote artwork so all screens share the
 * Persistent Artwork Vault with progressive 2-tier quality (`PREVIEW` 256px → `MASTER` 800px).
 */
data class VaultArtworkModel(
    val identity: ResolvedArtworkIdentity,
    val desiredQuality: ArtworkQualityTier,
    val assetKind: ArtworkAssetKind = ArtworkAssetKind.COVER,
    val fallbackToPreviewOnUpgradeError: Boolean = true
) {
    val effectiveQuality: ArtworkQualityTier
        get() = if (identity.isResizableHost) desiredQuality else ArtworkQualityTier.MASTER

    val targetFetchUrl: String
        get() = when (effectiveQuality) {
            ArtworkQualityTier.PREVIEW -> identity.previewUrl
            ArtworkQualityTier.MASTER -> identity.masterUrl
        }
}

/**
 * Fallback Coil [Mapper] ensuring even raw HTTP(S) `String` URLs passed directly into Coil
 * automatically flow through the Persistent Artwork Vault instead of bypassing UID deduplication.
 */
class RawUrlToVaultArtworkMapper : Mapper<String, VaultArtworkModel> {
    override fun map(data: String, options: Options): VaultArtworkModel? {
        val identity = ArtworkUidResolver.resolve(data) ?: return null
        return VaultArtworkModel(
            identity = identity,
            desiredQuality = ArtworkQualityTier.PREVIEW,
            assetKind = ArtworkAssetKind.COVER
        )
    }
}

/**
 * Shared network + vault coordinator with per-`(UID, quality)` in-flight deduplication,
 * validated payload commits, monotonic upgrade safety, and offline preview retention.
 */
class ArtworkVaultCoordinator(
    val vaultStore: ArtworkVaultStore,
    private val coverOkHttpClient: OkHttpClient
) {
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<File?>>()

    suspend fun fetchOrLoad(model: VaultArtworkModel): Pair<File, DataSource> {
        val uid = model.identity.uid
        val effectiveQuality = model.effectiveQuality

        // 1. Check Vault first (O(1) RAM index + fast file check)
        val cached = vaultStore.getValidFile(uid)
        if (cached != null) {
            val (entry, file) = cached
            if (entry.quality.isAtLeast(effectiveQuality)) {
                return file to DataSource.DISK
            }
            // Existing entry is PREVIEW, caller wants MASTER -> attempt silent background upgrade
            val upgraded = fetchAndCommitDeduplicated(
                uid = uid,
                fetchUrl = model.targetFetchUrl,
                quality = ArtworkQualityTier.MASTER,
                assetKind = model.assetKind,
                originalUrl = model.identity.originalUrl
            )
            if (upgraded != null) {
                return upgraded to DataSource.NETWORK
            }
            // Offline or transient upgrade error: keep saved 256px PREVIEW silently with zero error flash!
            if (model.fallbackToPreviewOnUpgradeError && file.exists() && file.length() > 0L) {
                return file to DataSource.DISK
            }
        }

        // 2. Cold Vault miss -> fetch requested tier (256px PREVIEW on Home/Lists, 800px MASTER on Hero/DL)
        val downloaded = fetchAndCommitDeduplicated(
            uid = uid,
            fetchUrl = model.targetFetchUrl,
            quality = effectiveQuality,
            assetKind = model.assetKind,
            originalUrl = model.identity.originalUrl
        ) ?: throw IOException("Failed to fetch artwork for $uid")

        return downloaded to DataSource.NETWORK
    }

    /**
     * Fetches or reuses `MASTER` quality bytes for offline song downloads with zero duplicate HTTP calls.
     */
    suspend fun getOrFetchMasterBytes(
        coverUrl: String?,
        assetKind: ArtworkAssetKind = ArtworkAssetKind.COVER,
        pinInLibrary: Boolean = true
    ): ByteArray? = withContext(Dispatchers.IO) {
        val identity = ArtworkUidResolver.resolve(coverUrl) ?: return@withContext null
        val cached = vaultStore.getValidFile(identity.uid)
        if (cached != null && cached.first.quality == ArtworkQualityTier.MASTER) {
            val bytes = runCatching { cached.second.readBytes() }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                return@withContext bytes
            }
        }

        val fetchedFile = fetchAndCommitDeduplicated(
            uid = identity.uid,
            fetchUrl = identity.masterUrl,
            quality = ArtworkQualityTier.MASTER,
            assetKind = assetKind,
            originalUrl = identity.originalUrl,
            forcePin = pinInLibrary
        )
        if (fetchedFile != null) {
            return@withContext runCatching { fetchedFile.readBytes() }.getOrNull()
        }

        // Offline fallback: if PREVIEW is already cached, still preserve it for the downloaded track!
        cached?.second?.let { previewFile ->
            runCatching { previewFile.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
    }

    private suspend fun fetchAndCommitDeduplicated(
        uid: String,
        fetchUrl: String,
        quality: ArtworkQualityTier,
        assetKind: ArtworkAssetKind,
        originalUrl: String,
        forcePin: Boolean = false
    ): File? {
        val flightKey = "$uid|${quality.name}"
        val created = CompletableDeferred<File?>()
        val existing = inFlight.putIfAbsent(flightKey, created)
        if (existing != null) {
            return existing.await()
        }

        return try {
            val result = executeValidatedHttpDownload(
                uid = uid,
                fetchUrl = fetchUrl,
                quality = quality,
                assetKind = assetKind,
                originalUrl = originalUrl,
                forcePin = forcePin
            )
            created.complete(result)
            result
        } catch (t: Throwable) {
            created.complete(null)
            Log.w(TAG, "Artwork fetch failed for $uid (${quality.name}): ${t.message}")
            null
        } finally {
            inFlight.remove(flightKey, created)
        }
    }

    private suspend fun executeValidatedHttpDownload(
        uid: String,
        fetchUrl: String,
        quality: ArtworkQualityTier,
        assetKind: ArtworkAssetKind,
        originalUrl: String,
        forcePin: Boolean
    ): File? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(fetchUrl)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "image/webp,image/jpeg,image/png,image/*;q=0.8")
            .get()
            .build()

        coverOkHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "HTTP ${response.code} fetching artwork $uid")
                return@withContext null
            }
            val contentType = response.header("Content-Type")?.lowercase().orEmpty()
            if (contentType.isNotEmpty() &&
                !contentType.startsWith("image/") &&
                !contentType.startsWith("application/octet-stream")
            ) {
                Log.w(TAG, "Rejected non-image Content-Type '$contentType' for $uid")
                return@withContext null
            }
            val body = response.body ?: return@withContext null
            val contentLength = body.contentLength()
            if (contentLength > ArtworkVaultStore.MAX_IMAGE_PAYLOAD_BYTES) {
                Log.w(TAG, "Rejected oversized artwork ($contentLength bytes) for $uid")
                return@withContext null
            }
            val bytes = body.bytes()
            if (bytes.isEmpty()) return@withContext null
            vaultStore.commitBytes(
                uid = uid,
                bytes = bytes,
                quality = quality,
                assetKind = assetKind,
                sourceUrl = originalUrl,
                forcePin = forcePin
            )
        }
    }

    companion object {
        private const val TAG = "ArtworkVaultCoordinator"
        private const val USER_AGENT = "AfterLifePlayer/1.0 (Android)"
    }
}

/**
 * Coil [Fetcher] that resolves [VaultArtworkModel] requests through [ArtworkVaultCoordinator].
 */
class ArtworkVaultFetcher(
    private val model: VaultArtworkModel,
    private val coordinator: ArtworkVaultCoordinator
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val (file, source) = coordinator.fetchOrLoad(model)
        return SourceResult(
            source = ImageSource(
                file = file.toOkioPath(),
                diskCacheKey = model.identity.uid
            ),
            mimeType = null,
            dataSource = source
        )
    }

    class Factory(
        private val coordinator: ArtworkVaultCoordinator
    ) : Fetcher.Factory<VaultArtworkModel> {
        override fun create(
            data: VaultArtworkModel,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher = ArtworkVaultFetcher(data, coordinator)
    }
}

/**
 * Process-wide registry populated by [com.example.AfterLifeApplication.onCreate] so composables,
 * palette extractors, and share-card renderers can perform O(1) in-memory Vault peeks and
 * self-healing corrupt-entry eviction without main-thread disk I/O.
 */
object ArtworkVaultRegistry {
    @Volatile
    var store: ArtworkVaultStore? = null
        private set

    @Volatile
    var coordinator: ArtworkVaultCoordinator? = null
        private set

    fun install(vaultStore: ArtworkVaultStore, vaultCoordinator: ArtworkVaultCoordinator) {
        store = vaultStore
        coordinator = vaultCoordinator
    }

    fun clearForTesting() {
        store = null
        coordinator = null
    }
}

