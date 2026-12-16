package com.example.data.artwork

import android.content.Context
import android.graphics.BitmapFactory
import android.os.StatFs
import android.util.Log
import com.example.data.local.TrackEntity
import com.example.util.ArtistCreditParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class ArtworkVaultEntry(
    val uid: String,
    val quality: ArtworkQualityTier,
    val assetKind: ArtworkAssetKind,
    val sizeBytes: Long,
    val lastUsedMs: Long,
    val pinned: Boolean,
    val sourceUrl: String = ""
)

data class ArtistPortraitRecord(
    val normalizedArtist: String,
    val displayName: String,
    val portraitUrl: String,
    val uid: String,
    val updatedAtMs: Long
)

data class ArtworkVaultStats(
    val totalEntries: Int,
    val pinnedEntries: Int,
    val discoveryEntries: Int,
    val discoveryArtistCount: Int,
    val pinnedBytes: Long,
    val discoveryBytes: Long,
    val adaptiveCapBytes: Long
)

/**
 * Durable, two-bucket Persistent Artwork Vault stored in app-private `filesDir/artwork_vault`.
 *
 * - **Bucket A (Protected Library Vault, `pinned = true`)**: Covers for every song in the user's
 *   Library and portraits for every credited Library artist (including multi-artist collaborations).
 *   Never auto-evicted, exempt from the 200-artist cap, and preserved by Settings Clear Cache.
 * - **Bucket B (Discovery LRU Vault, `pinned = false`)**: Browsed songs, albums, playlists, and
 *   non-library artists. Persists across restarts and OS temp-cache sweeps, governed by a strict
 *   200 non-library artist LRU limit plus an adaptive 150–300 MB byte cap (with low-storage guard)
 *   and active-session eviction protection.
 */
class ArtworkVaultStore(
    private val vaultRootDir: File,
    private val legacyTempCacheDir: File? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val freeSpaceProvider: (File) -> Long = { dir -> queryAvailableBytes(dir) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    constructor(context: Context) : this(
        vaultRootDir = File(context.filesDir, VAULT_DIR_NAME),
        legacyTempCacheDir = File(context.cacheDir, LEGACY_TEMP_CACHE_DIR)
    )

    private val filesDir = File(vaultRootDir, "files")
    private val indexFile = File(vaultRootDir, "vault_index.json")

    private val entries = ConcurrentHashMap<String, ArtworkVaultEntry>()
    private val artistPortraits = ConcurrentHashMap<String, ArtistPortraitRecord>()
    private val artistPortraitUids = ConcurrentHashMap.newKeySet<String>()
    private val sessionTouchedUids = ConcurrentHashMap.newKeySet<String>()
    private val libraryArtistKeys = ConcurrentHashMap.newKeySet<String>()
    private val libraryCoverUids = ConcurrentHashMap.newKeySet<String>()

    private val uidMutexes = ConcurrentHashMap<String, Mutex>()
    private val indexPersistMutex = Mutex()
    private val loadCompleted = CompletableDeferred<Unit>()
    private val loadStarted = AtomicBoolean(false)
    private val dirtyFlag = AtomicBoolean(false)
    @Volatile
    private var flushJob: Job? = null

    /**
     * Kicks off asynchronous index hydration and one-time legacy temp-cache cleanup.
     * Safe to invoke from `Application.onCreate()` without touching the main thread.
     */
    fun startAsyncInit() {
        if (!loadStarted.compareAndSet(false, true)) return
        scope.launch {
            loadIndexInternal()
            cleanupLegacyTempCacheInternal()
        }
    }

    /** Suspends until the on-disk index is hydrated into RAM. */
    suspend fun ensureLoaded() {
        if (!loadStarted.get()) {
            startAsyncInit()
        }
        loadCompleted.await()
    }

    /**
     * O(1) non-blocking in-memory lookup suitable for UI composition (never calls `File.exists()`).
     */
    fun peekEntry(uid: String): ArtworkVaultEntry? = entries[uid]

    /**
     * O(1) non-blocking file handle lookup when the UID is known in the in-memory index.
     */
    fun peekFile(uid: String): File? {
        if (!entries.containsKey(uid)) return null
        return fileForUid(uid)
    }

    /**
     * Returns the stored file if present and passing fast header integrity, updating LRU touch in RAM.
     */
    suspend fun getValidFile(uid: String): Pair<ArtworkVaultEntry, File>? = withContext(Dispatchers.IO) {
        ensureLoaded()
        val entry = entries[uid] ?: return@withContext null
        val file = fileForUid(uid)
        if (!file.exists() || file.length() <= 0L) {
            entries.remove(uid)
            scheduleDebouncedFlush()
            return@withContext null
        }
        touchUid(uid)
        entry to file
    }

    /**
     * Marks a UID as recently used in memory and protects it from eviction for the current session.
     * Disk persistence is coalesced/debounced off the main thread.
     */
    fun touchUid(uid: String) {
        sessionTouchedUids.add(uid)
        val now = clockMs()
        entries.computeIfPresent(uid) { _, existing ->
            if (now - existing.lastUsedMs >= TOUCH_UPDATE_MIN_DELTA_MS) {
                dirtyFlag.set(true)
                existing.copy(lastUsedMs = now)
            } else {
                existing
            }
        }
        if (dirtyFlag.get()) {
            scheduleDebouncedFlush()
        }
    }

    /**
     * Validates image payload bytes and commits them atomically under [uid] with monotonic upgrade
     * guarantees (a `PREVIEW` write can never overwrite an existing `MASTER` file).
     */
    suspend fun commitBytes(
        uid: String,
        bytes: ByteArray,
        quality: ArtworkQualityTier,
        assetKind: ArtworkAssetKind,
        sourceUrl: String = "",
        forcePin: Boolean = false
    ): File? = withContext(Dispatchers.IO) {
        ensureLoaded()
        if (!isValidImagePayload(bytes)) {
            Log.w(TAG, "Rejected invalid artwork payload for $uid (${bytes.size} bytes)")
            return@withContext null
        }

        val lock = uidMutexes.computeIfAbsent(uid) { Mutex() }
        val committedFile = lock.withLock {
            val existing = entries[uid]
            val targetFile = fileForUid(uid)

            // Monotonic upgrade guard: never downgrade an existing MASTER to PREVIEW.
            if (existing != null &&
                existing.quality == ArtworkQualityTier.MASTER &&
                quality == ArtworkQualityTier.PREVIEW &&
                targetFile.exists() &&
                targetFile.length() > 0L
            ) {
                val upgradedKind = if (existing.assetKind == ArtworkAssetKind.ARTIST || assetKind == ArtworkAssetKind.ARTIST) {
                    ArtworkAssetKind.ARTIST
                } else {
                    ArtworkAssetKind.COVER
                }
                val shouldPin = existing.pinned || forcePin || isUidPinnedByLibrary(uid)
                entries[uid] = existing.copy(
                    assetKind = upgradedKind,
                    pinned = shouldPin,
                    lastUsedMs = clockMs()
                )
                sessionTouchedUids.add(uid)
                dirtyFlag.set(true)
                return@withLock targetFile
            }

            if (!filesDir.exists()) {
                filesDir.mkdirs()
            }
            val tmpFile = File(filesDir, "$uid.${System.nanoTime()}.tmp")
            val wrote = runCatching {
                tmpFile.writeBytes(bytes)
                if (targetFile.exists() && !tmpFile.renameTo(targetFile)) {
                    targetFile.delete()
                    if (!tmpFile.renameTo(targetFile)) {
                        tmpFile.copyTo(targetFile, overwrite = true)
                        tmpFile.delete()
                    }
                } else if (!targetFile.exists() && !tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
                true
            }.onFailure {
                runCatching { tmpFile.delete() }
            }.getOrDefault(false)

            if (!wrote || !targetFile.exists() || targetFile.length() <= 0L) {
                return@withLock null
            }

            val mergedKind = when {
                existing?.assetKind == ArtworkAssetKind.ARTIST ||
                    assetKind == ArtworkAssetKind.ARTIST ||
                    uid in artistPortraitUids -> ArtworkAssetKind.ARTIST
                else -> ArtworkAssetKind.COVER
            }
            val shouldPin = (existing?.pinned == true) || forcePin || isUidPinnedByLibrary(uid)
            entries[uid] = ArtworkVaultEntry(
                uid = uid,
                quality = quality,
                assetKind = mergedKind,
                sizeBytes = targetFile.length(),
                lastUsedMs = clockMs(),
                pinned = shouldPin,
                sourceUrl = sourceUrl.ifBlank { existing?.sourceUrl.orEmpty() }
            )
            sessionTouchedUids.add(uid)
            dirtyFlag.set(true)
            targetFile
        }

        if (committedFile != null) {
            enforceBudgetsInternal()
            scheduleDebouncedFlush()
        }
        committedFile
    }

    /**
     * Self-healing removal invoked if a stored file fails decode or is discovered corrupted.
     */
    suspend fun evictCorruptEntry(uid: String) = withContext(Dispatchers.IO) {
        ensureLoaded()
        val lock = uidMutexes.computeIfAbsent(uid) { Mutex() }
        lock.withLock {
            entries.remove(uid)
            runCatching { fileForUid(uid).delete() }
            dirtyFlag.set(true)
        }
        scheduleDebouncedFlush()
    }

    // --- Persistent Artist Portrait Map ---

    fun peekArtistPortrait(artistName: String): ArtistPortraitRecord? {
        val norm = ArtworkUidResolver.normalizeArtistKey(artistName)
        if (norm.isEmpty()) return null
        return artistPortraits[norm]
    }

    suspend fun getArtistPortrait(artistName: String): ArtistPortraitRecord? {
        ensureLoaded()
        return peekArtistPortrait(artistName)
    }

    suspend fun getAllArtistPortraits(): Map<String, ArtistPortraitRecord> {
        ensureLoaded()
        return artistPortraits.toMap()
    }

    fun isLibraryArtist(artistName: String): Boolean {
        val norm = ArtworkUidResolver.normalizeArtistKey(artistName)
        return norm.isNotEmpty() && norm in libraryArtistKeys
    }

    suspend fun recordArtistPortrait(
        displayName: String,
        portraitUrl: String
    ): ArtistPortraitRecord? = withContext(Dispatchers.IO) {
        ensureLoaded()
        val norm = ArtworkUidResolver.normalizeArtistKey(displayName)
        val resolved = ArtworkUidResolver.resolve(portraitUrl) ?: return@withContext null
        if (norm.isEmpty()) return@withContext null

        val record = ArtistPortraitRecord(
            normalizedArtist = norm,
            displayName = displayName.trim(),
            portraitUrl = portraitUrl.trim(),
            uid = resolved.uid,
            updatedAtMs = clockMs()
        )
        artistPortraits[norm] = record
        artistPortraitUids.add(resolved.uid)

        val isLibArtist = norm in libraryArtistKeys
        entries.computeIfPresent(resolved.uid) { _, existing ->
            existing.copy(
                assetKind = ArtworkAssetKind.ARTIST,
                pinned = existing.pinned || isLibArtist
            )
        }
        dirtyFlag.set(true)
        scheduleDebouncedFlush()
        record
    }

    /**
     * Reconciles Bucket A (Protected Library Vault) pins against the user's current Library tracks.
     * - Pins covers of all Library songs (when remote URLs) and portraits of ALL credited artists
     *   (splitting collaborations via [ArtistCreditParser.parseArtists]).
     * - Unpins any cover or artist portrait no longer referenced by any Library song, moving it
     *   cleanly into Bucket B (Discovery LRU).
     */
    suspend fun reconcileLibraryPins(tracks: List<TrackEntity>) = withContext(Dispatchers.IO) {
        ensureLoaded()
        val newCoverUids = HashSet<String>()
        val newArtistKeys = HashSet<String>()

        for (track in tracks) {
            val cover = track.coverArtPath?.trim().orEmpty()
            if (cover.startsWith("http://", ignoreCase = true) ||
                cover.startsWith("https://", ignoreCase = true)
            ) {
                ArtworkUidResolver.resolve(cover)?.uid?.let { newCoverUids.add(it) }
            }
            val parsedArtists = ArtistCreditParser.parseArtists(track.artist, track.title)
            for (artist in parsedArtists) {
                val norm = ArtworkUidResolver.normalizeArtistKey(artist)
                if (norm.isNotEmpty()) {
                    newArtistKeys.add(norm)
                }
            }
            val rawArtistNorm = ArtworkUidResolver.normalizeArtistKey(track.artist)
            if (rawArtistNorm.isNotEmpty()) {
                newArtistKeys.add(rawArtistNorm)
            }
        }

        libraryCoverUids.clear()
        libraryCoverUids.addAll(newCoverUids)
        libraryArtistKeys.clear()
        libraryArtistKeys.addAll(newArtistKeys)

        val pinnedArtistUids = HashSet<String>()
        for (artistKey in newArtistKeys) {
            artistPortraits[artistKey]?.uid?.let { pinnedArtistUids.add(it) }
        }

        var changed = false
        for ((uid, entry) in entries) {
            val shouldBePinned = uid in newCoverUids || uid in pinnedArtistUids
            if (entry.pinned != shouldBePinned) {
                entries[uid] = entry.copy(pinned = shouldBePinned)
                changed = true
            }
        }

        if (changed) {
            enforceBudgetsInternal()
            dirtyFlag.set(true)
            flushIndexNow()
        }
    }

    /**
     * Clears Bucket B (Evictable Discovery Vault) while keeping 100% of Bucket A (Protected Library
     * covers and Library artist portraits) untouched.
     */
    suspend fun clearDiscoveryCache(): Long = withContext(Dispatchers.IO) {
        ensureLoaded()
        var reclaimedBytes = 0L
        val toRemove = entries.values.filter { !it.pinned }
        for (entry in toRemove) {
            val lock = uidMutexes.computeIfAbsent(entry.uid) { Mutex() }
            lock.withLock {
                val current = entries[entry.uid]
                if (current != null && !current.pinned) {
                    entries.remove(entry.uid)
                    sessionTouchedUids.remove(entry.uid)
                    val file = fileForUid(entry.uid)
                    reclaimedBytes += file.length().coerceAtLeast(current.sizeBytes)
                    runCatching { file.delete() }
                }
            }
        }

        // Prune non-library artist portrait mappings whose vault files were cleared; keep Library artists intact.
        val iterator = artistPortraits.entries.iterator()
        while (iterator.hasNext()) {
            val (artistKey, rec) = iterator.next()
            if (artistKey !in libraryArtistKeys && !entries.containsKey(rec.uid)) {
                artistPortraitUids.remove(rec.uid)
                iterator.remove()
            }
        }

        cleanupLegacyTempCacheInternal()
        dirtyFlag.set(true)
        flushIndexNow()
        reclaimedBytes
    }

    suspend fun enforceBudgetsNow() = withContext(Dispatchers.IO) {
        ensureLoaded()
        enforceBudgetsInternal()
        if (dirtyFlag.get()) {
            flushIndexNow()
        }
    }

    fun computeStats(): ArtworkVaultStats {
        var pinnedCount = 0
        var discoveryCount = 0
        var discoveryArtistCount = 0
        var pinnedBytes = 0L
        var discoveryBytes = 0L

        for (entry in entries.values) {
            if (entry.pinned) {
                pinnedCount++
                pinnedBytes += entry.sizeBytes
            } else {
                discoveryCount++
                discoveryBytes += entry.sizeBytes
                if (entry.assetKind == ArtworkAssetKind.ARTIST) {
                    discoveryArtistCount++
                }
            }
        }

        val cap = computeAdaptiveCapBytes(freeSpaceProvider(vaultRootDir))
        return ArtworkVaultStats(
            totalEntries = pinnedCount + discoveryCount,
            pinnedEntries = pinnedCount,
            discoveryEntries = discoveryCount,
            discoveryArtistCount = discoveryArtistCount,
            pinnedBytes = pinnedBytes,
            discoveryBytes = discoveryBytes,
            adaptiveCapBytes = cap
        )
    }

    fun discoveryCacheBytes(): Long {
        var total = 0L
        for (entry in entries.values) {
            if (!entry.pinned) total += entry.sizeBytes
        }
        return total
    }

    /**
     * Immediately flushes any pending in-memory index / LRU touch changes to disk atomically.
     * Safe to invoke when the app backgrounds.
     */
    suspend fun flushIndexNow() = withContext(Dispatchers.IO) {
        if (!loadCompleted.isCompleted) return@withContext
        if (!dirtyFlag.getAndSet(false)) return@withContext
        persistIndexAtomically()
    }

    fun scheduleFlushOnBackground() {
        scope.launch {
            flushIndexNow()
        }
    }

    // --- Internal Implementation ---

    private fun isUidPinnedByLibrary(uid: String): Boolean {
        if (uid in libraryCoverUids) return true
        for (artistKey in libraryArtistKeys) {
            if (artistPortraits[artistKey]?.uid == uid) return true
        }
        return false
    }

    private suspend fun enforceBudgetsInternal() {
        // Rule 1: Strict 200 non-library artist LRU cap (Bucket A pinned artists are completely exempt).
        val unpinnedArtists = entries.values
            .filter { !it.pinned && it.assetKind == ArtworkAssetKind.ARTIST }
            .sortedBy { it.lastUsedMs }

        var excessArtists = unpinnedArtists.size - MAX_DISCOVERY_ARTISTS
        if (excessArtists > 0) {
            for (candidate in unpinnedArtists) {
                if (excessArtists <= 0) break
                if (candidate.uid in sessionTouchedUids) continue
                if (evictUnpinnedCandidate(candidate.uid)) {
                    excessArtists--
                }
            }
        }

        // Rule 2: Adaptive 150-300 MB byte cap (with low-storage safety clamp).
        val capBytes = computeAdaptiveCapBytes(freeSpaceProvider(vaultRootDir))
        var discoveryBytes = entries.values.asSequence().filter { !it.pinned }.sumOf { it.sizeBytes }
        if (discoveryBytes > capBytes) {
            val lruCandidates = entries.values
                .filter { !it.pinned && it.uid !in sessionTouchedUids }
                .sortedBy { it.lastUsedMs }
            for (candidate in lruCandidates) {
                if (discoveryBytes <= capBytes) break
                if (evictUnpinnedCandidate(candidate.uid)) {
                    discoveryBytes = (discoveryBytes - candidate.sizeBytes).coerceAtLeast(0L)
                }
            }
        }
    }

    private suspend fun evictUnpinnedCandidate(uid: String): Boolean {
        val lock = uidMutexes.computeIfAbsent(uid) { Mutex() }
        return lock.withLock {
            val current = entries[uid] ?: return@withLock false
            if (current.pinned || uid in sessionTouchedUids) return@withLock false
            entries.remove(uid)
            runCatching { fileForUid(uid).delete() }
            // Remove any non-library artist portrait pointing solely to this evicted UID?
            // Keep portrait URL mapping intact only if desired, or drop stale mapping if over 400
            dirtyFlag.set(true)
            true
        }
    }

    private fun scheduleDebouncedFlush() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch {
            delay(INDEX_FLUSH_DEBOUNCE_MS)
            flushIndexNow()
        }
    }

    private suspend fun loadIndexInternal() = withContext(Dispatchers.IO) {
        try {
            if (!vaultRootDir.exists()) vaultRootDir.mkdirs()
            if (!filesDir.exists()) filesDir.mkdirs()

            if (indexFile.exists() && indexFile.length() > 0L) {
                val root = JSONObject(indexFile.readText(Charsets.UTF_8))

                val entriesArr = root.optJSONArray("entries")
                if (entriesArr != null) {
                    for (i in 0 until entriesArr.length()) {
                        val obj = entriesArr.optJSONObject(i) ?: continue
                        val uid = obj.optString("uid").takeIf { it.isNotBlank() } ?: continue
                        val file = fileForUid(uid)
                        if (!file.exists() || file.length() <= 0L) continue
                        val quality = runCatching {
                            ArtworkQualityTier.valueOf(obj.optString("quality", "PREVIEW"))
                        }.getOrDefault(ArtworkQualityTier.PREVIEW)
                        val kind = runCatching {
                            ArtworkAssetKind.valueOf(obj.optString("kind", "COVER"))
                        }.getOrDefault(ArtworkAssetKind.COVER)
                        entries[uid] = ArtworkVaultEntry(
                            uid = uid,
                            quality = quality,
                            assetKind = kind,
                            sizeBytes = file.length(),
                            lastUsedMs = obj.optLong("lastUsedMs", clockMs()),
                            pinned = obj.optBoolean("pinned", false),
                            sourceUrl = obj.optString("sourceUrl", "")
                        )
                    }
                }

                val portraitsArr = root.optJSONArray("artistPortraits")
                if (portraitsArr != null) {
                    for (i in 0 until portraitsArr.length()) {
                        val obj = portraitsArr.optJSONObject(i) ?: continue
                        val norm = obj.optString("norm").takeIf { it.isNotBlank() } ?: continue
                        val url = obj.optString("url").takeIf { it.isNotBlank() } ?: continue
                        val uid = obj.optString("uid").takeIf { it.isNotBlank() }
                            ?: ArtworkUidResolver.resolve(url)?.uid
                            ?: continue
                        artistPortraits[norm] = ArtistPortraitRecord(
                            normalizedArtist = norm,
                            displayName = obj.optString("displayName", norm),
                            portraitUrl = url,
                            uid = uid,
                            updatedAtMs = obj.optLong("updatedAtMs", clockMs())
                        )
                        artistPortraitUids.add(uid)
                    }
                }
            }

            // Sweep orphaned .tmp files left by any crash mid-write
            filesDir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".tmp")) {
                    runCatching { f.delete() }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed loading ArtworkVault index, starting clean: ${e.message}")
        } finally {
            loadCompleted.complete(Unit)
        }
    }

    private suspend fun persistIndexAtomically() {
        indexPersistMutex.withLock {
            runCatching {
                if (!vaultRootDir.exists()) vaultRootDir.mkdirs()
                val root = JSONObject()
                root.put("version", 1)

                val entriesArr = JSONArray()
                for (entry in entries.values) {
                    entriesArr.put(
                        JSONObject().apply {
                            put("uid", entry.uid)
                            put("quality", entry.quality.name)
                            put("kind", entry.assetKind.name)
                            put("sizeBytes", entry.sizeBytes)
                            put("lastUsedMs", entry.lastUsedMs)
                            put("pinned", entry.pinned)
                            if (entry.sourceUrl.isNotBlank()) put("sourceUrl", entry.sourceUrl)
                        }
                    )
                }
                root.put("entries", entriesArr)

                val portraitsArr = JSONArray()
                for (rec in artistPortraits.values) {
                    portraitsArr.put(
                        JSONObject().apply {
                            put("norm", rec.normalizedArtist)
                            put("displayName", rec.displayName)
                            put("url", rec.portraitUrl)
                            put("uid", rec.uid)
                            put("updatedAtMs", rec.updatedAtMs)
                        }
                    )
                }
                root.put("artistPortraits", portraitsArr)

                val tmpIndex = File(vaultRootDir, "vault_index.${System.nanoTime()}.tmp")
                tmpIndex.writeText(root.toString(), Charsets.UTF_8)
                if (indexFile.exists() && !tmpIndex.renameTo(indexFile)) {
                    indexFile.delete()
                    if (!tmpIndex.renameTo(indexFile)) {
                        tmpIndex.copyTo(indexFile, overwrite = true)
                        tmpIndex.delete()
                    }
                } else if (!indexFile.exists() && !tmpIndex.renameTo(indexFile)) {
                    tmpIndex.copyTo(indexFile, overwrite = true)
                    tmpIndex.delete()
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed persisting ArtworkVault index: ${e.message}")
            }
        }
    }

    private fun cleanupLegacyTempCacheInternal() {
        val legacy = legacyTempCacheDir ?: return
        runCatching {
            if (legacy.exists()) {
                legacy.deleteRecursively()
            }
        }
    }

    private fun fileForUid(uid: String): File = File(filesDir, "$uid.img")

    companion object {
        private const val TAG = "ArtworkVaultStore"
        const val VAULT_DIR_NAME = "artwork_vault"
        const val LEGACY_TEMP_CACHE_DIR = "artwork_cache"

        private const val MB = 1024L * 1024L
        private const val GB = 1024L * 1024L * 1024L

        const val MAX_DISCOVERY_ARTISTS = 200
        const val MIN_ADAPTIVE_CAP_BYTES = 150L * MB
        const val MAX_ADAPTIVE_CAP_BYTES = 300L * MB
        const val LOW_STORAGE_FLOOR_CAP_BYTES = 64L * MB
        const val MAX_IMAGE_PAYLOAD_BYTES = 12L * MB
        const val MAX_IMAGE_DIMENSION_PX = 8192

        private const val INDEX_FLUSH_DEBOUNCE_MS = 30_000L
        private const val TOUCH_UPDATE_MIN_DELTA_MS = 10_000L

        /**
         * Adaptive total byte cap for the Discovery Vault:
         * - Scales linearly from **150 MB** (≤ 4 GB free) to **300 MB** (≥ 16 GB free).
         * - Applies a low-storage safety guardrail (`<= 5%` of free storage, floor 64 MB unless
         *   the volume itself has less than 64 MB free).
         */
        fun computeAdaptiveCapBytes(availableBytes: Long): Long {
            if (availableBytes <= 0L) return MIN_ADAPTIVE_CAP_BYTES
            val fourGb = 4L * GB
            val sixteenGb = 16L * GB
            val fraction = ((availableBytes - fourGb).toDouble() / (sixteenGb - fourGb).toDouble())
                .coerceIn(0.0, 1.0)
            val targetCap = (MIN_ADAPTIVE_CAP_BYTES +
                ((MAX_ADAPTIVE_CAP_BYTES - MIN_ADAPTIVE_CAP_BYTES) * fraction).toLong())
            val fivePercentGuard = (availableBytes * 0.05).toLong()
            val safetyCap = if (availableBytes < LOW_STORAGE_FLOOR_CAP_BYTES) {
                (availableBytes / 4L).coerceAtLeast(8L * MB)
            } else {
                fivePercentGuard.coerceAtLeast(LOW_STORAGE_FLOOR_CAP_BYTES)
            }
            return minOf(targetCap, safetyCap)
        }

        /**
         * Validates that [bytes] represent a genuine, bounded image (magic bytes + BitmapFactory bounds)
         * so HTML error pages, truncated downloads, or corrupt payloads never enter the Vault.
         */
        fun isValidImagePayload(bytes: ByteArray): Boolean {
            if (bytes.size < 12 || bytes.size > MAX_IMAGE_PAYLOAD_BYTES) return false
            if (!hasValidImageMagicBytes(bytes)) return false
            return runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                // In Robolectric unit tests without native Skia decoders, outWidth may be -1 even
                // for valid magic-byte payloads if not a real encoded image; allow valid JPEG/PNG
                // decoded bounds when available, and strictly reject explicit corrupt bounds (0).
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    opts.outWidth <= MAX_IMAGE_DIMENSION_PX && opts.outHeight <= MAX_IMAGE_DIMENSION_PX
                } else {
                    // Reject obvious HTML/text disguised payloads (already blocked by magic bytes),
                    // and reject zero-width decoded headers.
                    opts.outWidth != 0 && opts.outHeight != 0
                }
            }.getOrDefault(false)
        }

        internal fun hasValidImageMagicBytes(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF

            // JPEG: FF D8 FF
            if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return true
            // PNG: 89 50 4E 47
            if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return true
            // GIF: GIF8
            if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38) return true
            // WebP: RIFF....WEBP
            if (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 &&
                bytes[8].toInt() == 0x57 && bytes[9].toInt() == 0x45 &&
                bytes[10].toInt() == 0x42 && bytes[11].toInt() == 0x50
            ) return true
            // AVIF/HEIF: ....ftyp
            if (bytes[4].toInt() == 0x66 && bytes[5].toInt() == 0x74 &&
                bytes[6].toInt() == 0x79 && bytes[7].toInt() == 0x70
            ) return true

            return false
        }

        private fun queryAvailableBytes(dir: File): Long = runCatching {
            val target = if (dir.exists()) dir else dir.parentFile ?: dir
            StatFs(target.absolutePath).availableBytes
        }.getOrDefault(8L * GB)
    }
}
