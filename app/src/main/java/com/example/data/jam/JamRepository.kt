package com.example.data.jam

import android.util.Log
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom
import java.util.UUID

class JamRepository(
    private val firestore: FirebaseFirestore
) {
    private val jamsCollection get() = firestore.collection(COLLECTION_JAMS)
    private val random = SecureRandom()

    fun normalizeCode(raw: String): String {
        val trimmed = raw.trim()
        val extracted = when {
            trimmed.contains("afterlife://jam/", ignoreCase = true) -> {
                trimmed.substringAfter("afterlife://jam/", "").takeWhile { it.isLetterOrDigit() }
            }
            else -> trimmed.filter { it.isLetterOrDigit() }
        }
        return extracted.uppercase().take(6)
    }

    fun isValidCode(code: String): Boolean = JAM_CODE_REGEX.matches(code)

    private fun generateJamCode(): String {
        val sb = StringBuilder(6)
        repeat(6) {
            sb.append(CODE_CHARSET[random.nextInt(CODE_CHARSET.length)])
        }
        return sb.toString()
    }

    suspend fun createJam(
        hostUid: String,
        hostName: String,
        initialTrack: JamTrackItem?,
        initialPositionMs: Long,
        initiallyPlaying: Boolean
    ): Result<String> {
        val safeName = hostName.trim().take(40).ifBlank { "Host" }
        val safePos = initialPositionMs.coerceIn(0L, 86_400_000L)
        return try {
            var createdCode: String? = null
            for (attempt in 0 until 5) {
                val candidate = generateJamCode()
                val docRef = jamsCollection.document(candidate)
                val existing = runCatching { docRef.get().await() }.getOrNull()
                if (existing != null && existing.exists()) continue

                val payload = mutableMapOf<String, Any?>(
                    "hostUid" to hostUid,
                    "hostName" to safeName,
                    "status" to "active",
                    "guestsCanControl" to true,
                    "memberUids" to listOf(hostUid),
                    "memberNames" to mapOf(hostUid to safeName),
                    "playing" to (initiallyPlaying && initialTrack != null),
                    "positionMs" to if (initialTrack != null) safePos else 0L,
                    "stateUpdatedAt" to FieldValue.serverTimestamp(),
                    "queueItems" to emptyMap<String, Any>(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (initialTrack != null) {
                    payload["currentQueueItemId"] = initialTrack.itemId.take(64)
                    payload["currentTrackTitle"] = initialTrack.title.take(160)
                    payload["currentTrackArtist"] = initialTrack.artist.take(160)
                    if (initialTrack.album.isNotBlank()) {
                        payload["currentTrackAlbum"] = initialTrack.album.take(160)
                    }
                    if (!initialTrack.coverUrl.isNullOrBlank()) {
                        payload["currentTrackCoverUrl"] = initialTrack.coverUrl.take(600)
                    }
                    payload["currentTrackDurationMs"] = initialTrack.durationMs.coerceIn(0L, 86_400_000L)
                    if (!initialTrack.spotifyTrackId.isNullOrBlank()) {
                        payload["currentTrackSpotifyId"] = initialTrack.spotifyTrackId.take(80)
                    }
                    payload["currentTrackAddedByUid"] = hostUid
                    payload["currentTrackAddedByName"] = safeName
                }

                docRef.set(payload.filterValues { it != null }).await()
                createdCode = candidate
                break
            }
            if (createdCode != null) {
                Result.success(createdCode)
            } else {
                Result.failure(IllegalStateException("Could not allocate a fresh Jam code. Please try again."))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create Jam", e)
            Result.failure(e)
        }
    }

    suspend fun joinJam(
        rawCode: String,
        uid: String,
        displayName: String
    ): Result<JamSession> {
        val code = normalizeCode(rawCode)
        if (!isValidCode(code)) {
            return Result.failure(IllegalArgumentException("Enter a valid 6-character Jam code."))
        }
        val safeName = displayName.trim().take(40).ifBlank { "Listener" }
        return try {
            val docRef = jamsCollection.document(code)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                return Result.failure(IllegalStateException("No live Jam found for code $code."))
            }
            val parsed = snap.toJamSession()
                ?: return Result.failure(IllegalStateException("Could not read Jam session."))
            if (!parsed.isActive) {
                return Result.failure(IllegalStateException("This Jam has already ended."))
            }
            val alreadyMember = parsed.participants.any { it.uid == uid }
            if (!alreadyMember) {
                if (parsed.participants.size >= MAX_PARTICIPANTS) {
                    return Result.failure(IllegalStateException("This Jam is full (32 listeners max)."))
                }
                val updatedUids = parsed.participants.map { it.uid } + uid
                docRef.update(
                    mapOf(
                        "memberUids" to updatedUids,
                        "memberNames.$uid" to safeName,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            val refreshed = docRef.get().await().toJamSession() ?: parsed
            Result.success(refreshed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to join Jam $code", e)
            Result.failure(e)
        }
    }

    suspend fun leaveJam(jamCode: String, uid: String): Result<Unit> {
        val code = normalizeCode(jamCode)
        if (!isValidCode(code)) return Result.success(Unit)
        return try {
            val docRef = jamsCollection.document(code)
            val snap = docRef.get().await()
            val session = snap.toJamSession() ?: return Result.success(Unit)
            if (!session.isActive || session.hostUid == uid) return Result.success(Unit)
            if (session.participants.none { it.uid == uid }) return Result.success(Unit)

            val remainingUids = session.participants.map { it.uid }.filter { it != uid }
            docRef.update(
                mapOf(
                    "memberUids" to remainingUids,
                    "memberNames.$uid" to FieldValue.delete(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to leave Jam $code", e)
            Result.failure(e)
        }
    }

    suspend fun endJam(jamCode: String): Result<Unit> {
        val code = normalizeCode(jamCode)
        if (!isValidCode(code)) return Result.success(Unit)
        return try {
            jamsCollection.document(code).update(
                mapOf(
                    "status" to "ended",
                    "playing" to false,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to end Jam $code", e)
            Result.failure(e)
        }
    }

    suspend fun setGuestsCanControl(jamCode: String, enabled: Boolean): Result<Unit> {
        val code = normalizeCode(jamCode)
        return try {
            jamsCollection.document(code).update(
                mapOf(
                    "guestsCanControl" to enabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to toggle guest controls on $code", e)
            Result.failure(e)
        }
    }

    suspend fun removeParticipant(jamCode: String, targetUid: String): Result<Unit> {
        val code = normalizeCode(jamCode)
        return try {
            val docRef = jamsCollection.document(code)
            val snap = docRef.get().await()
            val session = snap.toJamSession() ?: return Result.success(Unit)
            if (!session.isActive || targetUid == session.hostUid) return Result.success(Unit)
            val remainingUids = session.participants.map { it.uid }.filter { it != targetUid }
            docRef.update(
                mapOf(
                    "memberUids" to remainingUids,
                    "memberNames.$targetUid" to FieldValue.delete(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to remove participant $targetUid from $code", e)
            Result.failure(e)
        }
    }

    suspend fun addTrackToQueue(jamCode: String, item: JamTrackItem): Result<Unit> {
        val code = normalizeCode(jamCode)
        val safeKey = item.itemId.filter { it.isLetterOrDigit() || it == '_' }
            .ifBlank { "q_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}" }
            .take(48)
        return try {
            val itemMap = mutableMapOf<String, Any?>(
                "title" to item.title.take(160),
                "artist" to item.artist.take(160),
                "album" to item.album.take(160),
                "coverUrl" to item.coverUrl?.take(600),
                "durationMs" to item.durationMs.coerceIn(0L, 86_400_000L),
                "spotifyTrackId" to item.spotifyTrackId?.take(80),
                "addedByUid" to item.addedByUid.take(128),
                "addedByName" to item.addedByName.take(40),
                "addedAtMs" to item.addedAtMs
            ).filterValues { it != null }

            jamsCollection.document(code).update(
                mapOf(
                    "queueItems.$safeKey" to itemMap,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add track to Jam $code", e)
            Result.failure(e)
        }
    }

    suspend fun removeTrackFromQueue(jamCode: String, itemId: String): Result<Unit> {
        val code = normalizeCode(jamCode)
        return try {
            jamsCollection.document(code).update(
                mapOf(
                    "queueItems.$itemId" to FieldValue.delete(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to remove queue track $itemId from Jam $code", e)
            Result.failure(e)
        }
    }

    suspend fun updatePlaybackAnchor(
        jamCode: String,
        playing: Boolean,
        positionMs: Long
    ): Result<Unit> {
        val code = normalizeCode(jamCode)
        return try {
            jamsCollection.document(code).update(
                mapOf(
                    "playing" to playing,
                    "positionMs" to positionMs.coerceIn(0L, 86_400_000L),
                    "stateUpdatedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update playback anchor for Jam $code", e)
            Result.failure(e)
        }
    }

    suspend fun playTrackInJam(
        jamCode: String,
        track: JamTrackItem,
        removeQueueItemId: String? = null
    ): Result<Unit> {
        val code = normalizeCode(jamCode)
        return try {
            val updates = mutableMapOf<String, Any>(
                "currentQueueItemId" to track.itemId.take(64),
                "currentTrackTitle" to track.title.take(160),
                "currentTrackArtist" to track.artist.take(160),
                "currentTrackAlbum" to track.album.take(160),
                "currentTrackDurationMs" to track.durationMs.coerceIn(0L, 86_400_000L),
                "currentTrackAddedByUid" to track.addedByUid.take(128),
                "currentTrackAddedByName" to track.addedByName.take(40),
                "playing" to true,
                "positionMs" to 0L,
                "stateUpdatedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (!track.coverUrl.isNullOrBlank()) {
                updates["currentTrackCoverUrl"] = track.coverUrl.take(600)
            } else {
                updates["currentTrackCoverUrl"] = FieldValue.delete()
            }
            if (!track.spotifyTrackId.isNullOrBlank()) {
                updates["currentTrackSpotifyId"] = track.spotifyTrackId.take(80)
            } else {
                updates["currentTrackSpotifyId"] = FieldValue.delete()
            }
            if (!removeQueueItemId.isNullOrBlank()) {
                updates["queueItems.$removeQueueItemId"] = FieldValue.delete()
            }
            jamsCollection.document(code).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to switch track in Jam $code", e)
            Result.failure(e)
        }
    }

    suspend fun findActiveJamForUser(uid: String): JamSession? {
        if (uid.isBlank()) return null
        return try {
            val snap = jamsCollection
                .whereArrayContains("memberUids", uid)
                .get()
                .await()
            snap.documents
                .mapNotNull { it.toJamSession() }
                .filter { it.isActive }
                .maxByOrNull { it.stateUpdatedAtMs }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not query existing active Jam for user", e)
            null
        }
    }

    fun observeJam(jamCode: String): Flow<JamSession?> = callbackFlow {
        val code = normalizeCode(jamCode)
        if (!isValidCode(code)) {
            trySend(null)
            close()
            return@callbackFlow
        }
        val listener = jamsCollection.document(code).addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    trySend(null)
                    close(error)
                } else {
                    close(error)
                }
                return@addSnapshotListener
            }
            if (snapshot == null || !snapshot.exists()) {
                trySend(null)
            } else {
                trySend(snapshot.toJamSession())
            }
        }
        awaitClose { listener.remove() }
    }

    private fun DocumentSnapshot.toJamSession(): JamSession? {
        val data = getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: return null
        val hostUid = (data["hostUid"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val hostName = (data["hostName"] as? String)?.takeIf { it.isNotBlank() } ?: "Host"
        val status = (data["status"] as? String) ?: "ended"
        val guestsCanControl = (data["guestsCanControl"] as? Boolean) ?: true
        val playing = (data["playing"] as? Boolean) ?: false
        val positionMs = (data["positionMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
        val stateUpdatedAtMs = (data["stateUpdatedAt"] as? com.google.firebase.Timestamp)
            ?.toDate()?.time ?: System.currentTimeMillis()

        val rawMemberUids = (data["memberUids"] as? List<*>)
            ?.mapNotNull { it as? String }
            .orEmpty()
        val rawMemberNames = (data["memberNames"] as? Map<*, *>)
            ?.entries
            ?.mapNotNull { (k, v) ->
                val key = k as? String ?: return@mapNotNull null
                val value = v as? String ?: return@mapNotNull null
                key to value
            }
            ?.toMap()
            .orEmpty()

        val participants = rawMemberUids.distinct().map { uid ->
            JamParticipant(
                uid = uid,
                displayName = rawMemberNames[uid]?.ifBlank { null }
                    ?: if (uid == hostUid) hostName else "Listener",
                isHost = uid == hostUid
            )
        }

        val currentTitle = (data["currentTrackTitle"] as? String)?.takeIf { it.isNotBlank() }
        val currentArtist = (data["currentTrackArtist"] as? String)?.takeIf { it.isNotBlank() }
        val currentTrack = if (currentTitle != null && currentArtist != null) {
            JamTrackItem(
                itemId = (data["currentQueueItemId"] as? String).orEmpty().ifBlank { "current" },
                title = currentTitle,
                artist = currentArtist,
                album = (data["currentTrackAlbum"] as? String).orEmpty(),
                coverUrl = data["currentTrackCoverUrl"] as? String,
                durationMs = (data["currentTrackDurationMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                spotifyTrackId = data["currentTrackSpotifyId"] as? String,
                addedByUid = (data["currentTrackAddedByUid"] as? String).orEmpty(),
                addedByName = (data["currentTrackAddedByName"] as? String).orEmpty().ifBlank { hostName },
                addedAtMs = stateUpdatedAtMs
            )
        } else {
            null
        }

        val rawQueue = data["queueItems"] as? Map<*, *>
        val queue = rawQueue?.entries?.mapNotNull { (rawKey, rawValue) ->
            val itemId = rawKey as? String ?: return@mapNotNull null
            val itemMap = rawValue as? Map<*, *> ?: return@mapNotNull null
            val title = (itemMap["title"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = (itemMap["artist"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            JamTrackItem(
                itemId = itemId,
                title = title,
                artist = artist,
                album = (itemMap["album"] as? String).orEmpty(),
                coverUrl = itemMap["coverUrl"] as? String,
                durationMs = (itemMap["durationMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                spotifyTrackId = itemMap["spotifyTrackId"] as? String,
                addedByUid = (itemMap["addedByUid"] as? String).orEmpty(),
                addedByName = (itemMap["addedByName"] as? String).orEmpty().ifBlank { "Listener" },
                addedAtMs = (itemMap["addedAtMs"] as? Number)?.toLong() ?: 0L
            )
        }?.sortedWith(compareBy<JamTrackItem> { it.addedAtMs }.thenBy { it.itemId })
            .orEmpty()

        return JamSession(
            jamCode = id,
            hostUid = hostUid,
            hostName = hostName,
            status = status,
            guestsCanControl = guestsCanControl,
            participants = participants,
            playing = playing,
            positionMs = positionMs,
            stateUpdatedAtMs = stateUpdatedAtMs,
            currentTrack = currentTrack,
            queue = queue
        )
    }

    companion object {
        private const val TAG = "JamRepository"
        private const val COLLECTION_JAMS = "jams"
        private const val MAX_PARTICIPANTS = 32
        private const val CODE_CHARSET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val JAM_CODE_REGEX = Regex("^[A-Z0-9]{6}$")
    }
}
