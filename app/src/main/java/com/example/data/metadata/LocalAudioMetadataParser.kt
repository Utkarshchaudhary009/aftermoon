package com.example.data.metadata

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.images.AndroidArtwork
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.max

data class ParsedAudioMetadata(
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val releaseYear: String,
    val durationMs: Long,
    val coverArtPath: String?
)

/**
 * Two-tier native Android audio metadata parser & writer:
 * 1) Uses jaudiotagger-android to deeply parse ID3v1/v2, M4A/MP4 atoms, FLAC Vorbis comments,
 *    OGG, WAV, and Opus tags along with embedded album art.
 * 2) Falls back seamlessly to Android's MediaMetadataRetriever and intelligent filename heuristics
 *    for SAF content:// URIs or exotic formats.
 */
class LocalAudioMetadataParser(private val context: Context) {

    init {
        runCatching {
            TagOptionSingleton.getInstance().isAndroid = true
        }
    }

    private val coversDir: File by lazy {
        File(context.filesDir, "covers").apply { if (!exists()) mkdirs() }
    }

    suspend fun parseUri(uri: Uri): ParsedAudioMetadata = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: uri.lastPathSegment ?: "Unknown Track"
        val extension = displayName.substringAfterLast('.', "").lowercase()
            .takeIf { it in SUPPORTED_TAGGER_EXTENSIONS }

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var genre: String? = null
        var year: String? = null
        var durationMs = 0L
        var coverBytes: ByteArray? = null

        // Tier 1: Parse with jaudiotagger-android using a temporary local copy for SAF URIs
        if (extension != null) {
            val tempFile = copyUriToTempFile(uri, extension)
            if (tempFile != null) {
                try {
                    val audioFile = AudioFileIO.read(tempFile)
                    val tag = audioFile.tag
                    val header = audioFile.audioHeader
                    if (header != null && header.trackLength > 0) {
                        durationMs = header.trackLength * 1000L
                    }
                    if (tag != null) {
                        title = tag.getFirst(FieldKey.TITLE).cleanTag()
                        artist = tag.getFirst(FieldKey.ARTIST).cleanTag()
                            ?: tag.getFirst(FieldKey.ALBUM_ARTIST).cleanTag()
                        album = tag.getFirst(FieldKey.ALBUM).cleanTag()
                        genre = tag.getFirst(FieldKey.GENRE).cleanTag()
                        year = tag.getFirst(FieldKey.YEAR).cleanTag()?.take(4)
                        coverBytes = tag.firstArtwork?.binaryData
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "jaudiotagger parse skipped for $displayName: ${e.message}")
                } finally {
                    tempFile.delete()
                }
            }
        }

        // Tier 2: Supplement any missing fields or cover art via MediaMetadataRetriever
        if (title == null || artist == null || durationMs <= 0L || coverBytes == null) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                if (title == null) {
                    title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).cleanTag()
                }
                if (artist == null) {
                    artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).cleanTag()
                        ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).cleanTag()
                }
                if (album == null) {
                    album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).cleanTag()
                }
                if (genre == null) {
                    genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE).cleanTag()
                }
                if (year == null) {
                    year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR).cleanTag()
                        ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE).cleanTag()?.take(4)
                }
                if (durationMs <= 0L) {
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                }
                if (coverBytes == null) {
                    coverBytes = retriever.embeddedPicture
                }
            } catch (e: Exception) {
                Log.w(TAG, "MediaMetadataRetriever fallback failed for $displayName: ${e.message}")
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
        }

        // Tier 3: Clean filename heuristics ("Artist - Song Title.mp3")
        val (fallbackArtist, fallbackTitle) = parseFromFilename(displayName)
        val finalTitle = title ?: fallbackTitle
        val finalArtist = artist ?: fallbackArtist
        val finalAlbum = album ?: "Local Audio"

        val coverPath = coverBytes?.let { bytes ->
            saveCoverBytes(bytes, key = "${uri}_${finalTitle}")
        }

        ParsedAudioMetadata(
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            genre = genre ?: "",
            releaseYear = year ?: "",
            durationMs = durationMs,
            coverArtPath = coverPath
        )
    }

    suspend fun parseFile(file: File): ParsedAudioMetadata = withContext(Dispatchers.IO) {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var genre: String? = null
        var year: String? = null
        var durationMs = 0L
        var coverBytes: ByteArray? = null

        try {
            val audioFile = AudioFileIO.read(file)
            val tag = audioFile.tag
            val header = audioFile.audioHeader
            if (header != null && header.trackLength > 0) {
                durationMs = header.trackLength * 1000L
            }
            if (tag != null) {
                title = tag.getFirst(FieldKey.TITLE).cleanTag()
                artist = tag.getFirst(FieldKey.ARTIST).cleanTag()
                album = tag.getFirst(FieldKey.ALBUM).cleanTag()
                genre = tag.getFirst(FieldKey.GENRE).cleanTag()
                year = tag.getFirst(FieldKey.YEAR).cleanTag()?.take(4)
                coverBytes = tag.firstArtwork?.binaryData
            }
        } catch (e: Exception) {
            Log.w(TAG, "jaudiotagger file parse failed for ${file.name}: ${e.message}")
        }

        if (durationMs <= 0L || title == null || coverBytes == null) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                if (durationMs <= 0L) {
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                }
                if (title == null) {
                    title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).cleanTag()
                }
                if (artist == null) {
                    artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).cleanTag()
                }
                if (album == null) {
                    album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).cleanTag()
                }
                if (coverBytes == null) {
                    coverBytes = retriever.embeddedPicture
                }
            } catch (_: Exception) {
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
        }

        val (fallbackArtist, fallbackTitle) = parseFromFilename(file.name)
        val coverPath = coverBytes?.let { saveCoverBytes(it, key = file.absolutePath) }

        ParsedAudioMetadata(
            title = title ?: fallbackTitle,
            artist = artist ?: fallbackArtist,
            album = album ?: "Downloads",
            genre = genre ?: "",
            releaseYear = year ?: "",
            durationMs = durationMs,
            coverArtPath = coverPath
        )
    }

    /**
     * Embeds official Spotify cover art & audio tags directly into a downloaded local audio file
     * (MP3, M4A, FLAC, OGG). Non-fatal if container format doesn't support tag commits (e.g. WebM).
     */
    suspend fun embedMetadataAndCover(
        audioFile: File,
        title: String,
        artist: String,
        album: String,
        releaseYear: String,
        coverImageFile: File?
    ): Boolean = withContext(Dispatchers.IO) {
        val ext = audioFile.extension.lowercase()
        if (ext !in WRITABLE_TAGGER_EXTENSIONS || !audioFile.exists()) {
            return@withContext false
        }
        try {
            val taggedFile = AudioFileIO.read(audioFile)
            val tag = taggedFile.tagOrCreateAndSetDefault
            tag.setField(FieldKey.TITLE, title)
            tag.setField(FieldKey.ARTIST, artist)
            if (album.isNotBlank()) tag.setField(FieldKey.ALBUM, album)
            if (releaseYear.isNotBlank()) tag.setField(FieldKey.YEAR, releaseYear.take(4))

            if (coverImageFile != null && coverImageFile.exists()) {
                val coverBytes = coverImageFile.readBytes()
                if (coverBytes.isNotEmpty()) {
                    val artwork = AndroidArtwork().apply {
                        binaryData = coverBytes
                        mimeType = "image/jpeg"
                        description = "Spotify Cover Art"
                        isLinked = false
                        pictureType = 3 // Front cover
                    }
                    tag.deleteArtworkField()
                    tag.setField(artwork)
                }
            }
            taggedFile.commit()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Embedding tags into ${audioFile.name} skipped: ${e.message}")
            false
        }
    }

    suspend fun saveCoverBytes(bytes: ByteArray, key: String): String? = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            val sampleSize = if (maxDim > 720) maxDim / 720 else 1

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize.coerceAtLeast(1) }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                ?: return@withContext null

            val hash = sha256Hex(key).take(24)
            val baseDirCanonical = coversDir.canonicalFile
            val outFile = File(baseDirCanonical, "cover_$hash.jpg").canonicalFile
            if (!outFile.path.startsWith(baseDirCanonical.path + File.separator)) {
                bitmap.recycle()
                return@withContext null
            }
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            }
            bitmap.recycle()
            outFile.absolutePath
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving cover image: ${e.message}")
            null
        }
    }

    private fun copyUriToTempFile(uri: Uri, extension: String): File? {
        return try {
            val tempFile = File.createTempFile("meta_parse_", ".$extension", context.cacheDir)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: run {
                tempFile.delete()
                return null
            }
            tempFile
        } catch (e: Exception) {
            Log.w(TAG, "Temp copy failed for $uri: ${e.message}")
            null
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseFromFilename(filename: String): Pair<String, String> {
        val base = filename
            .substringBeforeLast('.')
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        val separators = listOf(" - ", " – ", " — ")
        for (sep in separators) {
            if (base.contains(sep)) {
                val parts = base.split(sep, limit = 2)
                val artist = parts[0].trim()
                val title = parts[1].trim()
                if (artist.isNotBlank() && title.isNotBlank()) {
                    return artist to title
                }
            }
        }
        return "Unknown Artist" to base.ifBlank { "Untitled Track" }
    }

    private fun String?.cleanTag(): String? {
        val trimmed = this?.trim()?.replace("\u0000", "") ?: return null
        return trimmed.takeIf { it.isNotBlank() && !it.equals("<unknown>", ignoreCase = true) }
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "LocalAudioMetadataParser"
        private val SUPPORTED_TAGGER_EXTENSIONS = setOf("mp3", "m4a", "mp4", "flac", "ogg", "wav", "wma", "aac")
        private val WRITABLE_TAGGER_EXTENSIONS = setOf("mp3", "m4a", "mp4", "flac", "ogg")
    }
}
