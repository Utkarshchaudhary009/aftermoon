package com.example.data.cloud

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

class CloudSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeUserProfile(userId: String): Flow<CloudUserProfile?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch." }
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            CloudUserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeCloudPlaylists(userId: String): Flow<List<CloudPlaylist>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch." }
        val path = "users/$uid/playlists"
        emitAll(
            db.collection("users").document(uid).collection("playlists")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudPlaylist::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeCloudSavedTracks(userId: String): Flow<List<CloudSavedTrack>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch." }
        val path = "users/$uid/saved_tracks"
        emitAll(
            db.collection("users").document(uid).collection("saved_tracks")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudSavedTrack::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun fetchCloudPlaylistsOnce(userId: String): Result<List<CloudPlaylist>> {
        val path = "users/$userId/playlists"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val snapshot = db.collection("users").document(uid)
                .collection("playlists")
                .get()
                .await()
            val list = snapshot.toObjects(
                CloudPlaylist::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun fetchCloudSavedTracksOnce(userId: String): Result<List<CloudSavedTrack>> {
        val path = "users/$userId/saved_tracks"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val snapshot = db.collection("users").document(uid)
                .collection("saved_tracks")
                .get()
                .await()
            val list = snapshot.toObjects(
                CloudSavedTrack::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun fetchCloudMonthlyHistoryOnce(userId: String): Result<List<CloudMonthlyHistory>> {
        val path = "users/$userId/history_months"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val snapshot = db.collection("users").document(uid)
                .collection("history_months")
                .get()
                .await()
            val list = snapshot.toObjects(
                CloudMonthlyHistory::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun fetchUserProfileOnce(userId: String): Result<CloudUserProfile?> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val snapshot = db.collection("users").document(uid).get().await()
            val profile = if (snapshot.exists()) {
                snapshot.toObject(
                    CloudUserProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            } else null
            Result.success(profile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun upsertUserTasteAndPreferences(
        userId: String,
        displayName: String,
        totalListenTimeMs: Long,
        topArtists: List<String>,
        topGenres: List<String>,
        skippedArtists: List<String>,
        peakListeningSlot: String,
        recentSearches: List<String>,
        themeMode: Int,
        playbackSpeed: Float,
        gaplessPlayback: Boolean,
        crossfadeSeconds: Int,
        shuffleEnabled: Boolean,
        repeatMode: Int,
        selectedTasteArtists: List<String> = emptyList(),
        hasCompletedOnboarding: Boolean = false,
        activeCustomThemeId: String? = null,
        customThemesJson: String? = null,
        rememberBluetoothVolume: Boolean = false,
        pauseOnHeadsetDisconnect: Boolean = true,
        deviceVolumesJson: String? = null,
        lastPlaybackSessionJson: String? = null,
        listeningEventsJson: String? = null,
        totalPlays: Long = 0L
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val safeName = displayName.trim().ifBlank { "Listener" }.take(80)
            val safePlays = totalPlays.coerceIn(0L, 10_000_000L)
            val safeListenMs = totalListenTimeMs.coerceIn(0L, 1_000_000_000_000L)
            val safeTopArtists = topArtists.map { it.trim().take(80) }.filter { it.isNotEmpty() }.take(12)
            val safeTopGenres = topGenres.map { it.trim().take(48) }.filter { it.isNotEmpty() }.take(8)
            val safeSkipped = skippedArtists.map { it.trim().take(80) }.filter { it.isNotEmpty() }.take(15)
            val safeSearches = recentSearches.map { it.trim().take(80) }.filter { it.isNotEmpty() }.take(15)
            val safeTasteArtists = selectedTasteArtists.map { it.trim().take(80) }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(30)
            val safeSlot = peakListeningSlot.trim().take(32)
            val safeSpeed = playbackSpeed.toDouble().coerceIn(0.5, 2.0)
            val safeActiveCustomThemeId = activeCustomThemeId?.trim()?.take(80).orEmpty()
            val safeCustomThemesJson = customThemesJson?.takeIf { it.length <= 32768 }
            val safeDeviceVolumesJson = deviceVolumesJson?.takeIf { it.isNotBlank() && it.length <= 8192 }
            val safeSessionJson = lastPlaybackSessionJson?.takeIf { it.isNotBlank() && it.length <= 49152 }
            val safeEventsJson = listeningEventsJson?.takeIf { it.isNotBlank() && it.length <= 65536 }

            val docRef = db.collection("users").document(uid)
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                val existingPlays = snapshot.getLong("totalPlays") ?: 0L
                val existingListenMs = snapshot.getLong("totalListenTimeMs") ?: 0L
                val existingTopArtists = extractStringList(snapshot, "topArtists", 12)
                val existingTopGenres = extractStringList(snapshot, "topGenres", 8)
                val existingSkipped = extractStringList(snapshot, "skippedArtists", 15)
                val existingSearches = extractStringList(snapshot, "recentSearches", 15)
                val existingTasteArtists = extractStringList(snapshot, "selectedTasteArtists", 30)
                val existingOnboarding = snapshot.getBoolean("hasCompletedOnboarding") == true
                val existingSlot = snapshot.getString("peakListeningSlot").orEmpty()
                val existingCustomThemes = snapshot.getString("customThemesJson")
                val existingDeviceVolumes = snapshot.getString("deviceVolumesJson")
                val existingSession = snapshot.getString("lastPlaybackSessionJson")
                val existingEvents = snapshot.getString("listeningEventsJson")

                val mergedTopArtists = safeTopArtists.ifEmpty { existingTopArtists }
                val mergedTopGenres = safeTopGenres.ifEmpty { existingTopGenres }
                val mergedSkipped = safeSkipped.ifEmpty { existingSkipped }
                val mergedSearches = (safeSearches + existingSearches).distinctBy { it.lowercase() }.take(15)
                val mergedTasteArtists = (safeTasteArtists + existingTasteArtists).distinctBy { it.lowercase() }.take(30)
                val mergedSlot = safeSlot.ifBlank { existingSlot }.take(32)

                val updatePayload = mutableMapOf<String, Any?>(
                    "displayName" to safeName,
                    "totalPlays" to maxOf(existingPlays, safePlays),
                    "totalListenTimeMs" to maxOf(existingListenMs, safeListenMs),
                    "topArtists" to mergedTopArtists,
                    "topGenres" to mergedTopGenres,
                    "skippedArtists" to mergedSkipped,
                    "peakListeningSlot" to mergedSlot,
                    "recentSearches" to mergedSearches,
                    "selectedTasteArtists" to mergedTasteArtists,
                    "hasCompletedOnboarding" to (hasCompletedOnboarding || existingOnboarding || mergedTasteArtists.isNotEmpty()),
                    "themeMode" to themeMode.coerceIn(0, 5),
                    "activeCustomThemeId" to safeActiveCustomThemeId,
                    "customThemesJson" to (safeCustomThemesJson ?: existingCustomThemes),
                    "playbackSpeed" to safeSpeed,
                    "gaplessPlayback" to gaplessPlayback,
                    "crossfadeSeconds" to crossfadeSeconds.coerceIn(0, 15),
                    "shuffleEnabled" to shuffleEnabled,
                    "repeatMode" to repeatMode.coerceIn(0, 3),
                    "rememberBluetoothVolume" to rememberBluetoothVolume,
                    "pauseOnHeadsetDisconnect" to pauseOnHeadsetDisconnect,
                    "deviceVolumesJson" to (safeDeviceVolumesJson ?: existingDeviceVolumes),
                    "lastPlaybackSessionJson" to (safeSessionJson ?: existingSession),
                    "listeningEventsJson" to (safeEventsJson ?: existingEvents),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updatePayload).await()
            } else {
                val createPayload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "displayName" to safeName,
                    "totalPlays" to safePlays,
                    "totalListenTimeMs" to safeListenMs,
                    "topArtists" to safeTopArtists,
                    "topGenres" to safeTopGenres,
                    "skippedArtists" to safeSkipped,
                    "peakListeningSlot" to safeSlot,
                    "recentSearches" to safeSearches,
                    "selectedTasteArtists" to safeTasteArtists,
                    "hasCompletedOnboarding" to (hasCompletedOnboarding || safeTasteArtists.isNotEmpty()),
                    "themeMode" to themeMode.coerceIn(0, 5),
                    "activeCustomThemeId" to safeActiveCustomThemeId,
                    "customThemesJson" to safeCustomThemesJson,
                    "playbackSpeed" to safeSpeed,
                    "gaplessPlayback" to gaplessPlayback,
                    "crossfadeSeconds" to crossfadeSeconds.coerceIn(0, 15),
                    "shuffleEnabled" to shuffleEnabled,
                    "repeatMode" to repeatMode.coerceIn(0, 3),
                    "rememberBluetoothVolume" to rememberBluetoothVolume,
                    "pauseOnHeadsetDisconnect" to pauseOnHeadsetDisconnect,
                    "deviceVolumesJson" to safeDeviceVolumesJson,
                    "lastPlaybackSessionJson" to safeSessionJson,
                    "listeningEventsJson" to safeEventsJson,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(createPayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    /**
     * Fast, surgical theme-only update to Firestore so switching built-in or custom themes
     * updates the cloud profile immediately without waiting for the full background sync pass.
     */
    suspend fun syncThemePreferencesDirect(
        userId: String,
        displayName: String,
        themeMode: Int,
        activeCustomThemeId: String?,
        customThemesJson: String
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val safeName = displayName.trim().ifBlank { "Listener" }.take(80)
            val safeThemeMode = themeMode.coerceIn(0, 5)
            val safeActiveCustomThemeId = activeCustomThemeId?.trim()?.take(80).orEmpty()
            val safeCustomThemesJson = customThemesJson.takeIf { it.length <= 32768 } ?: "[]"

            val docRef = db.collection("users").document(uid)
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                docRef.update(
                    mapOf(
                        "themeMode" to safeThemeMode,
                        "activeCustomThemeId" to safeActiveCustomThemeId,
                        "customThemesJson" to safeCustomThemesJson,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "displayName" to safeName,
                        "totalPlays" to 0L,
                        "themeMode" to safeThemeMode,
                        "activeCustomThemeId" to safeActiveCustomThemeId,
                        "customThemesJson" to safeCustomThemesJson,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private fun extractStringList(snapshot: DocumentSnapshot, field: String, limit: Int): List<String> {
        val raw = snapshot.get(field) as? List<*> ?: return emptyList()
        return raw.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }.take(limit)
    }

    suspend fun ensureUserProfile(userId: String, displayName: String): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val safeName = displayName.trim().ifBlank { "Listener" }.take(80)
            val docRef = db.collection("users").document(uid)
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "totalPlays" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else if (snapshot.getString("displayName") != safeName) {
                docRef.update(
                    mapOf(
                        "displayName" to safeName,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun incrementTotalPlays(userId: String): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val docRef = db.collection("users").document(uid)
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                docRef.update(
                    mapOf(
                        "totalPlays" to FieldValue.increment(1L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                val safeName = auth.currentUser?.displayName?.trim().orEmpty().ifBlank { "Listener" }.take(80)
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "displayName" to safeName,
                        "totalPlays" to 1L,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun upsertCloudPlaylist(
        userId: String,
        playlistDocId: String,
        name: String,
        description: String?,
        trackKeys: List<String>,
        clientUpdatedAt: Long = System.currentTimeMillis()
    ): Result<Unit> {
        val safeDocId = sanitizeDocId(playlistDocId, prefix = "pl")
        val path = "users/$userId/playlists/$safeDocId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val safeName = name.trim().ifBlank { "Playlist" }.take(80)
            val safeDesc = description?.trim()?.take(240)?.takeIf { it.isNotEmpty() }
            val boundedKeys = trackKeys.map { it.take(200) }.take(100)
            val safeClientTs = clientUpdatedAt.coerceAtLeast(0L)
            val docRef = db.collection("users").document(uid)
                .collection("playlists").document(safeDocId)
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                val updateMap = mutableMapOf<String, Any?>(
                    "name" to safeName,
                    "description" to safeDesc,
                    "trackKeys" to boundedKeys,
                    "trackCount" to boundedKeys.size.toLong(),
                    "clientUpdatedAt" to safeClientTs,
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updateMap).await()
            } else {
                val createMap = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "name" to safeName,
                    "description" to safeDesc,
                    "trackKeys" to boundedKeys,
                    "trackCount" to boundedKeys.size.toLong(),
                    "clientUpdatedAt" to safeClientTs,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(createMap).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteCloudPlaylist(userId: String, playlistDocId: String): Result<Unit> {
        val safeDocId = sanitizeDocId(playlistDocId, prefix = "pl")
        val path = "users/$userId/playlists/$safeDocId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            db.collection("users").document(uid)
                .collection("playlists").document(safeDocId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun upsertCloudSavedTrack(
        userId: String,
        title: String,
        artist: String,
        album: String?,
        releaseYear: String?,
        durationMs: Long,
        coverUrl: String?,
        itunesTrackId: String?,
        favorite: Boolean,
        genre: String? = null,
        playCount: Int = 0,
        skipCount: Int = 0,
        totalListenedMs: Long = 0L,
        lastPlayedAt: Long? = null,
        lyrics: String? = null,
        clientUpdatedAt: Long = System.currentTimeMillis(),
        preserveExistingFavorite: Boolean = false
    ): Result<Unit> {
        val safeDocId = buildTrackDocId(title = title, artist = artist, itunesTrackId = itunesTrackId)
        val path = "users/$userId/saved_tracks/$safeDocId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val safeTitle = title.trim().ifBlank { "Untitled Track" }.take(160)
            val safeArtist = artist.trim().ifBlank { "Unknown Artist" }.take(160)
            val safeAlbum = album?.trim()?.take(160)?.takeIf { it.isNotEmpty() }
            val safeGenre = genre?.trim()?.take(64)?.takeIf { it.isNotEmpty() }
            val safeYear = releaseYear?.trim()?.take(16)?.takeIf { it.isNotEmpty() }
            val safeCover = coverUrl?.trim()?.take(600)?.takeIf { it.startsWith("http") }
            val safeItunesId = itunesTrackId?.trim()?.take(64)?.takeIf { it.isNotEmpty() }
            val safeDuration = durationMs.coerceIn(0L, 86_400_000L)
            val safePlays = playCount.toLong().coerceIn(0L, 1_000_000L)
            val safeSkips = skipCount.toLong().coerceIn(0L, 1_000_000L)
            val safeListened = totalListenedMs.coerceIn(0L, 1_000_000_000_000L)
            val safeLastPlayed = lastPlayedAt?.takeIf { it > 0L }
            val safeLyrics = lyrics?.trim()?.takeIf { it.isNotEmpty() }?.take(16384)
            val safeClientTs = clientUpdatedAt.coerceAtLeast(0L)

            val docRef = db.collection("users").document(uid)
                .collection("saved_tracks").document(safeDocId)
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                val existingPlays = snapshot.getLong("playCount") ?: 0L
                val existingSkips = snapshot.getLong("skipCount") ?: 0L
                val existingListened = snapshot.getLong("totalListenedMs") ?: 0L
                val existingLastPlayed = snapshot.getLong("lastPlayedAt")
                val existingFavorite = snapshot.getBoolean("favorite") == true
                val resolvedFavorite = if (preserveExistingFavorite) existingFavorite || favorite else favorite
                val mergedLastPlayed = when {
                    safeLastPlayed == null -> existingLastPlayed
                    existingLastPlayed == null -> safeLastPlayed
                    else -> maxOf(safeLastPlayed, existingLastPlayed)
                }
                val updateMap = mutableMapOf<String, Any?>(
                    "title" to safeTitle,
                    "artist" to safeArtist,
                    "album" to safeAlbum,
                    "genre" to safeGenre,
                    "releaseYear" to safeYear,
                    "durationMs" to safeDuration,
                    "coverUrl" to safeCover,
                    "itunesTrackId" to safeItunesId,
                    "favorite" to resolvedFavorite,
                    "playCount" to maxOf(existingPlays, safePlays),
                    "skipCount" to maxOf(existingSkips, safeSkips),
                    "totalListenedMs" to maxOf(existingListened, safeListened),
                    "lastPlayedAt" to mergedLastPlayed,
                    "lyrics" to safeLyrics,
                    "clientUpdatedAt" to safeClientTs,
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updateMap).await()
            } else {
                val createMap = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "title" to safeTitle,
                    "artist" to safeArtist,
                    "album" to safeAlbum,
                    "genre" to safeGenre,
                    "releaseYear" to safeYear,
                    "durationMs" to safeDuration,
                    "coverUrl" to safeCover,
                    "itunesTrackId" to safeItunesId,
                    "favorite" to favorite,
                    "playCount" to safePlays,
                    "skipCount" to safeSkips,
                    "totalListenedMs" to safeListened,
                    "lastPlayedAt" to safeLastPlayed,
                    "lyrics" to safeLyrics,
                    "clientUpdatedAt" to safeClientTs,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(createMap).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteCloudSavedTrack(userId: String, docId: String): Result<Unit> {
        val safeDocId = sanitizeDocId(docId, prefix = "trk")
        val path = "users/$userId/saved_tracks/$safeDocId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            db.collection("users").document(uid)
                .collection("saved_tracks").document(safeDocId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- High-Speed Batched Sync Operations (Zero N+1 Read Round-Trips) ---

    data class BatchTrackWrite(
        val docId: String,
        val existsInCloud: Boolean,
        val title: String,
        val artist: String,
        val album: String?,
        val genre: String?,
        val releaseYear: String?,
        val durationMs: Long,
        val coverUrl: String?,
        val itunesTrackId: String?,
        val favorite: Boolean,
        val playCount: Long,
        val skipCount: Long,
        val totalListenedMs: Long,
        val lastPlayedAt: Long?,
        val lyrics: String?,
        val clientUpdatedAt: Long
    )

    data class BatchPlaylistWrite(
        val docId: String,
        val existsInCloud: Boolean,
        val name: String,
        val description: String?,
        val trackKeys: List<String>,
        val clientUpdatedAt: Long
    )

    suspend fun batchUpsertSavedTracks(
        userId: String,
        writes: List<BatchTrackWrite>
    ): Result<Int> {
        if (writes.isEmpty()) return Result.success(0)
        val path = "users/$userId/saved_tracks"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val col = db.collection("users").document(uid).collection("saved_tracks")
            var committed = 0
            for (chunk in writes.chunked(MAX_BATCH_OPS)) {
                val batch = db.batch()
                for (item in chunk) {
                    val safeDocId = sanitizeDocId(item.docId, prefix = "trk")
                    val docRef = col.document(safeDocId)
                    val safeTitle = item.title.trim().ifBlank { "Untitled Track" }.take(160)
                    val safeArtist = item.artist.trim().ifBlank { "Unknown Artist" }.take(160)
                    val safeAlbum = item.album?.trim()?.take(160)?.takeIf { it.isNotEmpty() }
                    val safeGenre = item.genre?.trim()?.take(64)?.takeIf { it.isNotEmpty() }
                    val safeYear = item.releaseYear?.trim()?.take(16)?.takeIf { it.isNotEmpty() }
                    val safeCover = item.coverUrl?.trim()?.take(600)?.takeIf { it.startsWith("http") }
                    val safeItunesId = item.itunesTrackId?.trim()?.take(64)?.takeIf { it.isNotEmpty() }
                    val safeDuration = item.durationMs.coerceIn(0L, 86_400_000L)
                    val safePlays = item.playCount.coerceIn(0L, 1_000_000L)
                    val safeSkips = item.skipCount.coerceIn(0L, 1_000_000L)
                    val safeListened = item.totalListenedMs.coerceIn(0L, 1_000_000_000_000L)
                    val safeLastPlayed = item.lastPlayedAt?.takeIf { it > 0L }
                    val safeLyrics = item.lyrics?.trim()?.takeIf { it.isNotEmpty() }?.take(16384)
                    val safeClientTs = item.clientUpdatedAt.coerceAtLeast(0L)

                    if (item.existsInCloud) {
                        val updateMap = mutableMapOf<String, Any?>(
                            "title" to safeTitle,
                            "artist" to safeArtist,
                            "album" to safeAlbum,
                            "genre" to safeGenre,
                            "releaseYear" to safeYear,
                            "durationMs" to safeDuration,
                            "coverUrl" to safeCover,
                            "itunesTrackId" to safeItunesId,
                            "favorite" to item.favorite,
                            "playCount" to safePlays,
                            "skipCount" to safeSkips,
                            "totalListenedMs" to safeListened,
                            "lastPlayedAt" to safeLastPlayed,
                            "lyrics" to safeLyrics,
                            "clientUpdatedAt" to safeClientTs,
                            "updatedAt" to FieldValue.serverTimestamp()
                        ).filterValues { it != null }
                        batch.update(docRef, updateMap)
                    } else {
                        val createMap = mutableMapOf<String, Any?>(
                            "userId" to uid,
                            "title" to safeTitle,
                            "artist" to safeArtist,
                            "album" to safeAlbum,
                            "genre" to safeGenre,
                            "releaseYear" to safeYear,
                            "durationMs" to safeDuration,
                            "coverUrl" to safeCover,
                            "itunesTrackId" to safeItunesId,
                            "favorite" to item.favorite,
                            "playCount" to safePlays,
                            "skipCount" to safeSkips,
                            "totalListenedMs" to safeListened,
                            "lastPlayedAt" to safeLastPlayed,
                            "lyrics" to safeLyrics,
                            "clientUpdatedAt" to safeClientTs,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        ).filterValues { it != null }
                        batch.set(docRef, createMap)
                    }
                }
                batch.commit().await()
                committed += chunk.size
            }
            Result.success(committed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun batchUpsertPlaylists(
        userId: String,
        writes: List<BatchPlaylistWrite>
    ): Result<Int> {
        if (writes.isEmpty()) return Result.success(0)
        val path = "users/$userId/playlists"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val col = db.collection("users").document(uid).collection("playlists")
            var committed = 0
            for (chunk in writes.chunked(MAX_BATCH_OPS)) {
                val batch = db.batch()
                for (item in chunk) {
                    val safeDocId = sanitizeDocId(item.docId, prefix = "pl")
                    val docRef = col.document(safeDocId)
                    val safeName = item.name.trim().ifBlank { "Playlist" }.take(80)
                    val safeDesc = item.description?.trim()?.take(240)?.takeIf { it.isNotEmpty() }
                    val boundedKeys = item.trackKeys.map { it.take(200) }.take(100)
                    val safeClientTs = item.clientUpdatedAt.coerceAtLeast(0L)

                    if (item.existsInCloud) {
                        val updateMap = mutableMapOf<String, Any?>(
                            "name" to safeName,
                            "description" to safeDesc,
                            "trackKeys" to boundedKeys,
                            "trackCount" to boundedKeys.size.toLong(),
                            "clientUpdatedAt" to safeClientTs,
                            "updatedAt" to FieldValue.serverTimestamp()
                        ).filterValues { it != null }
                        batch.update(docRef, updateMap)
                    } else {
                        val createMap = mutableMapOf<String, Any?>(
                            "userId" to uid,
                            "name" to safeName,
                            "description" to safeDesc,
                            "trackKeys" to boundedKeys,
                            "trackCount" to boundedKeys.size.toLong(),
                            "clientUpdatedAt" to safeClientTs,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        ).filterValues { it != null }
                        batch.set(docRef, createMap)
                    }
                }
                batch.commit().await()
                committed += chunk.size
            }
            Result.success(committed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    data class BatchMonthlyHistoryWrite(
        val yearMonth: String,
        val existsInCloud: Boolean,
        val year: Int,
        val month: Int,
        val totalListenMs: Long,
        val totalSessions: Long,
        val completedSessions: Long,
        val skippedSessions: Long,
        val hourlyMsJson: String,
        val weekdayMsJson: String,
        val dailyMinutesJson: String,
        val songStatsJson: String,
        val artistStatsJson: String,
        val genreStatsJson: String,
        val clientUpdatedAt: Long
    )

    suspend fun batchUpsertMonthlyHistory(
        userId: String,
        writes: List<BatchMonthlyHistoryWrite>
    ): Result<Int> {
        if (writes.isEmpty()) return Result.success(0)
        val path = "users/$userId/history_months"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val col = db.collection("users").document(uid).collection("history_months")
            val validWrites = writes.filter { YEAR_MONTH_REGEX.matches(it.yearMonth) }
            if (validWrites.isEmpty()) return Result.success(0)
            var committed = 0
            for (chunk in validWrites.chunked(MAX_BATCH_OPS)) {
                val batch = db.batch()
                for (item in chunk) {
                    val docRef = col.document(item.yearMonth)
                    val safeYear = item.year.coerceIn(2000, 2100)
                    val safeMonth = item.month.coerceIn(1, 12)
                    val safeListenMs = item.totalListenMs.coerceIn(0L, 1_000_000_000_000L)
                    val safeSessions = item.totalSessions.coerceIn(0L, 1_000_000L)
                    val safeCompleted = item.completedSessions.coerceIn(0L, 1_000_000L)
                    val safeSkipped = item.skippedSessions.coerceIn(0L, 1_000_000L)
                    val safeHourly = item.hourlyMsJson.take(2048)
                    val safeWeekday = item.weekdayMsJson.take(1024)
                    val safeDaily = item.dailyMinutesJson.take(2048)
                    val safeSongs = item.songStatsJson.take(131072)
                    val safeArtists = item.artistStatsJson.take(32768)
                    val safeGenres = item.genreStatsJson.take(8192)
                    val safeClientTs = item.clientUpdatedAt.coerceAtLeast(0L)

                    if (item.existsInCloud) {
                        val updateMap = mapOf<String, Any>(
                            "totalListenMs" to safeListenMs,
                            "totalSessions" to safeSessions,
                            "completedSessions" to safeCompleted,
                            "skippedSessions" to safeSkipped,
                            "hourlyMsJson" to safeHourly,
                            "weekdayMsJson" to safeWeekday,
                            "dailyMinutesJson" to safeDaily,
                            "songStatsJson" to safeSongs,
                            "artistStatsJson" to safeArtists,
                            "genreStatsJson" to safeGenres,
                            "clientUpdatedAt" to safeClientTs,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        batch.update(docRef, updateMap)
                    } else {
                        val createMap = mapOf<String, Any>(
                            "userId" to uid,
                            "yearMonth" to item.yearMonth,
                            "year" to safeYear,
                            "month" to safeMonth,
                            "totalListenMs" to safeListenMs,
                            "totalSessions" to safeSessions,
                            "completedSessions" to safeCompleted,
                            "skippedSessions" to safeSkipped,
                            "hourlyMsJson" to safeHourly,
                            "weekdayMsJson" to safeWeekday,
                            "dailyMinutesJson" to safeDaily,
                            "songStatsJson" to safeSongs,
                            "artistStatsJson" to safeArtists,
                            "genreStatsJson" to safeGenres,
                            "clientUpdatedAt" to safeClientTs,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        batch.set(docRef, createMap)
                    }
                }
                batch.commit().await()
                committed += chunk.size
            }
            Result.success(committed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun batchDeleteDocs(
        userId: String,
        collectionName: String,
        docIds: List<String>
    ): Result<Int> {
        if (docIds.isEmpty()) return Result.success(0)
        val path = "users/$userId/$collectionName"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val col = db.collection("users").document(uid).collection(collectionName)
            var deleted = 0
            for (chunk in docIds.distinct().chunked(MAX_BATCH_OPS)) {
                val batch = db.batch()
                for (docId in chunk) {
                    val safeDocId = sanitizeDocId(docId, prefix = if (collectionName == "playlists") "pl" else "trk")
                    batch.delete(col.document(safeDocId))
                }
                batch.commit().await()
                deleted += chunk.size
            }
            Result.success(deleted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    companion object {
        private const val MAX_BATCH_OPS = 380
        private val YEAR_MONTH_REGEX = Regex("^[0-9]{4}-(0[1-9]|1[0-2])$")

        fun buildTrackDocId(title: String, artist: String, itunesTrackId: String?): String {
            val cleanedItunes = itunesTrackId?.replace(Regex("[^a-zA-Z0-9_\\-]"), "")?.take(40)
            if (!cleanedItunes.isNullOrBlank()) {
                return "itunes_$cleanedItunes"
            }
            val normalized = "${title.trim().lowercase()}|${artist.trim().lowercase()}"
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
            val hex = digest.take(12).joinToString("") { "%02x".format(it) }
            return "trk_$hex"
        }

        fun buildPlaylistDocId(name: String): String {
            val normalized = name.trim().lowercase()
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
            val hex = digest.take(12).joinToString("") { "%02x".format(it) }
            return "pl_$hex"
        }

        fun sanitizeDocId(raw: String, prefix: String): String {
            val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(96)
            return if (cleaned.isNotBlank()) cleaned else "${prefix}_default"
        }
    }
}
