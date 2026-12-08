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
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodySYLT
import org.jaudiotagger.tag.images.AndroidArtwork
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.max

data class ParsedAudioMetadata(
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val releaseYear: String,
    val durationMs: Long,
    val coverArtPath: String?,
    val lyrics: String? = null
)

/**
 * Two-tier native Android audio metadata parser & writer:
 * 1) Uses jaudiotagger-android to deeply parse ID3v1/v2 (including SYLT & USLT lyrics),
 *    M4A/MP4 atoms, FLAC Vorbis comments, OGG, WAV, and Opus tags along with embedded album art.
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

    fun hasCachedCover(key: String): String? {
        return runCatching {
            val hash = sha256Hex(key).take(24)
            val baseDirCanonical = coversDir.canonicalFile
            val outFile = File(baseDirCanonical, "cover_$hash.jpg").canonicalFile
            if (outFile.path.startsWith(baseDirCanonical.path + File.separator) &&
                outFile.exists() &&
                outFile.length() > 0L
            ) {
                outFile.absolutePath
            } else {
                null
            }
        }.getOrNull()
    }

    suspend fun parseUri(uri: Uri): ParsedAudioMetadata = withContext(Dispatchers.IO) {
        val (resolvedName, resolvedSizeBytes) = resolveDisplayNameAndSize(uri)
        val displayName = resolvedName ?: uri.lastPathSegment ?: "Unknown Track"
        val extension = displayName.substringAfterLast('.', "").lowercase()
            .takeIf { it in SUPPORTED_TAGGER_EXTENSIONS }

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var genre: String? = null
        var year: String? = null
        var durationMs = 0L
        var coverBytes: ByteArray? = null
        var lyrics: String? = null
        var jaudiotaggerSucceeded = false

        // Tier 1: Parse with jaudiotagger-android using a temporary local copy for SAF URIs,
        // skipping temp copies for very large lossless files (>15 MB) so bulk scans stay fast and low-memory.
        val allowTempCopy = resolvedSizeBytes == null || resolvedSizeBytes <= MAX_TEMP_COPY_BYTES
        if (extension != null && allowTempCopy) {
            val tempFile = copyUriToTempFile(uri, extension)
            if (tempFile != null) {
                try {
                    val audioFile = AudioFileIO.read(tempFile)
                    val tag = audioFile.tag
                    val header = audioFile.audioHeader
                    jaudiotaggerSucceeded = true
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
                        lyrics = extractLyricsFromTag(tag)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "jaudiotagger parse skipped for $displayName: ${e.message}")
                } finally {
                    tempFile.delete()
                }
            }
        }

        val shouldTryRetrieverCover = coverBytes == null &&
            !jaudiotaggerSucceeded &&
            extension in EMBEDDED_ART_RETRIEVER_EXTENSIONS

        // Tier 2: Supplement any missing fields via MediaMetadataRetriever
        if (title == null || artist == null || durationMs <= 0L || shouldTryRetrieverCover) {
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
                if (shouldTryRetrieverCover) {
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
            coverArtPath = coverPath,
            lyrics = lyrics
        )
    }

    suspend fun parseFile(
        file: File,
        skipCoverExtraction: Boolean = false
    ): ParsedAudioMetadata = withContext(Dispatchers.IO) {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var genre: String? = null
        var year: String? = null
        var durationMs = 0L
        var coverBytes: ByteArray? = null
        var lyrics: String? = null
        var jaudiotaggerSucceeded = false
        val ext = file.extension.lowercase()

        if (ext in SUPPORTED_TAGGER_EXTENSIONS) {
            try {
                val audioFile = AudioFileIO.read(file)
                val tag = audioFile.tag
                val header = audioFile.audioHeader
                jaudiotaggerSucceeded = true
                if (header != null && header.trackLength > 0) {
                    durationMs = header.trackLength * 1000L
                }
                if (tag != null) {
                    title = tag.getFirst(FieldKey.TITLE).cleanTag()
                    artist = tag.getFirst(FieldKey.ARTIST).cleanTag()
                    album = tag.getFirst(FieldKey.ALBUM).cleanTag()
                    genre = tag.getFirst(FieldKey.GENRE).cleanTag()
                    year = tag.getFirst(FieldKey.YEAR).cleanTag()?.take(4)
                    if (!skipCoverExtraction) {
                        coverBytes = tag.firstArtwork?.binaryData
                    }
                    lyrics = extractLyricsFromTag(tag)
                }
            } catch (e: Exception) {
                Log.w(TAG, "jaudiotagger file parse failed for ${file.name}: ${e.message}")
            }
        }

        if (lyrics == null) {
            lyrics = readSidecarLrc(file)
        }

        val shouldTryRetrieverCover = !skipCoverExtraction &&
            coverBytes == null &&
            !jaudiotaggerSucceeded &&
            ext in EMBEDDED_ART_RETRIEVER_EXTENSIONS

        if (durationMs <= 0L || title == null || shouldTryRetrieverCover) {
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
                if (shouldTryRetrieverCover) {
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
            coverArtPath = coverPath,
            lyrics = lyrics
        )
    }

    /**
     * Lazily extracts embedded ID3 (SYLT / USLT), MP4 (©lyr), Vorbis LYRICS, or companion .lrc
     * lyrics for tracks that were imported previously or modified externally.
     */
    suspend fun extractEmbeddedLyrics(audioUriString: String): String? = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(audioUriString)
            if (uri.scheme == "file") {
                val path = uri.path ?: return@withContext null
                val file = File(path)
                if (!file.exists()) return@withContext null
                val fromTag = runCatching {
                    val audioFile = AudioFileIO.read(file)
                    audioFile.tag?.let { extractLyricsFromTag(it) }
                }.getOrNull()
                return@withContext fromTag ?: readSidecarLrc(file)
            }

            val (resolvedName, resolvedSize) = resolveDisplayNameAndSize(uri)
            val displayName = resolvedName ?: uri.lastPathSegment ?: return@withContext null
            if (resolvedSize != null && resolvedSize > MAX_TEMP_COPY_BYTES) return@withContext null
            val ext = displayName.substringAfterLast('.', "").lowercase()
                .takeIf { it in SUPPORTED_TAGGER_EXTENSIONS } ?: "mp3"
            val tempFile = copyUriToTempFile(uri, ext) ?: return@withContext null
            try {
                val audioFile = AudioFileIO.read(tempFile)
                audioFile.tag?.let { extractLyricsFromTag(it) }
            } catch (e: Exception) {
                Log.w(TAG, "Lazy embedded lyrics parse skipped for $displayName: ${e.message}")
                null
            } finally {
                tempFile.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed extracting embedded lyrics: ${e.message}")
            null
        }
    }

    /**
     * Embeds official cover art, audio tags, and optional lyrics directly into a local audio file
     * (MP3, M4A, FLAC, OGG). Non-fatal if container format doesn't support tag commits (e.g. WebM).
     */
    suspend fun embedMetadataAndCover(
        audioFile: File,
        title: String,
        artist: String,
        album: String,
        releaseYear: String,
        coverImageFile: File?,
        lyrics: String? = null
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
            if (!lyrics.isNullOrBlank()) {
                runCatching { tag.setField(FieldKey.LYRICS, lyrics.trim()) }
            }

            if (coverImageFile != null && coverImageFile.exists()) {
                val coverBytes = coverImageFile.readBytes()
                if (coverBytes.isNotEmpty()) {
                    val artwork = AndroidArtwork().apply {
                        binaryData = coverBytes
                        mimeType = "image/jpeg"
                        description = "Album Cover Art"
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

    /**
     * Embeds or clears the LYRICS tag (ID3 USLT / MP4 ©lyr / Vorbis LYRICS) inside a writable local audio file.
     */
    suspend fun embedLyricsOnly(audioFile: File, lyrics: String?): Boolean = withContext(Dispatchers.IO) {
        val ext = audioFile.extension.lowercase()
        if (ext !in WRITABLE_TAGGER_EXTENSIONS || !audioFile.exists()) {
            return@withContext false
        }
        try {
            val taggedFile = AudioFileIO.read(audioFile)
            val tag = taggedFile.tagOrCreateAndSetDefault
            if (lyrics.isNullOrBlank()) {
                tag.deleteField(FieldKey.LYRICS)
            } else {
                tag.setField(FieldKey.LYRICS, lyrics.trim())
            }
            taggedFile.commit()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Embedding lyrics into ${audioFile.name} skipped: ${e.message}")
            false
        }
    }

    suspend fun saveCoverBytes(bytes: ByteArray, key: String): String? = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxDim / sampleSize > MAX_COVER_DIMENSION_PX * 2) {
                sampleSize *= 2
            }
            if (maxDim / sampleSize > MAX_COVER_DIMENSION_PX && sampleSize == 1) {
                sampleSize = (maxDim / MAX_COVER_DIMENSION_PX).coerceAtLeast(1)
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                ?: return@withContext null

            try {
                val hash = sha256Hex(key).take(24)
                val baseDirCanonical = coversDir.canonicalFile
                val outFile = File(baseDirCanonical, "cover_$hash.jpg").canonicalFile
                if (!outFile.path.startsWith(baseDirCanonical.path + File.separator)) {
                    return@withContext null
                }
                FileOutputStream(outFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                }
                outFile.absolutePath
            } finally {
                bitmap.recycle()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving cover image: ${e.message}")
            null
        }
    }

    /**
     * Extracts lyrics from an audio tag, preferring synchronized ID3v2 SYLT frames (converted to LRC)
     * before falling back to FieldKey.LYRICS (ID3 USLT, MP4 ©lyr, FLAC/Vorbis LYRICS).
     */
    private fun extractLyricsFromTag(tag: Tag): String? {
        // 1. Check for ID3v2 SYLT synchronized lyrics frames first
        if (tag is AbstractID3v2Tag) {
            val syltLrc = runCatching { extractSyltAsLrc(tag) }.getOrNull()
            if (!syltLrc.isNullOrBlank()) {
                return syltLrc.take(MAX_LYRICS_CHARS)
            }
        }

        // 2. Standard FieldKey.LYRICS (ID3v2 USLT, MP4 ©lyr, Vorbis/FLAC LYRICS)
        // Note: Many local files store synced LRC timestamps directly inside USLT/LYRICS!
        val raw = runCatching { tag.getFirst(FieldKey.LYRICS) }.getOrNull()
        return raw?.cleanLyrics()
    }

    private fun extractSyltAsLrc(tag: AbstractID3v2Tag): String? {
        val fields = tag.getFields("SYLT") ?: return null
        for (field in fields) {
            val frame = field as? AbstractID3v2Frame ?: continue
            val body = frame.body as? FrameBodySYLT ?: continue
            val data = body.lyrics ?: continue
            if (data.isEmpty()) continue
            // Timestamp format 2 = milliseconds per ID3v2 specification
            if (body.timeStampFormat != 2) continue

            val encoding = body.textEncoding.toInt()
            val decoded = decodeSyltBytesToLrc(data, encoding)
            if (!decoded.isNullOrBlank()) return decoded
        }
        return null
    }

    private fun decodeSyltBytesToLrc(bytes: ByteArray, textEncoding: Int): String? {
        val isTwoByteNull = textEncoding == 1 || textEncoding == 2
        val charset: Charset = when (textEncoding) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }

        val sb = StringBuilder()
        var i = 0
        while (i < bytes.size) {
            val textStart = i
            var nullPos = -1
            if (isTwoByteNull) {
                var j = i
                while (j + 1 < bytes.size) {
                    if (bytes[j].toInt() == 0 && bytes[j + 1].toInt() == 0) {
                        nullPos = j
                        break
                    }
                    j += 2
                }
                if (nullPos == -1) break
                i = nullPos + 2
            } else {
                var j = i
                while (j < bytes.size) {
                    if (bytes[j].toInt() == 0) {
                        nullPos = j
                        break
                    }
                    j++
                }
                if (nullPos == -1) break
                i = nullPos + 1
            }

            if (i + 4 > bytes.size) break
            val timestampMs = ((bytes[i].toLong() and 0xFF) shl 24) or
                ((bytes[i + 1].toLong() and 0xFF) shl 16) or
                ((bytes[i + 2].toLong() and 0xFF) shl 8) or
                (bytes[i + 3].toLong() and 0xFF)
            i += 4

            val segmentText = String(bytes, textStart, nullPos - textStart, charset)
                .replace("\r\n", " ")
                .replace('\n', ' ')
                .replace("\u0000", "")
                .trim()
            if (segmentText.isNotEmpty()) {
                val mins = (timestampMs / 60_000L).coerceAtLeast(0L)
                val secs = ((timestampMs % 60_000L) / 1000L).coerceAtLeast(0L)
                val centis = ((timestampMs % 1000L) / 10L).coerceAtLeast(0L)
                sb.append(String.format(Locale.US, "[%02d:%02d.%02d]%s\n", mins, secs, centis, segmentText))
            }
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun readSidecarLrc(audioFile: File): String? {
        return runCatching {
            val parent = audioFile.parentFile ?: return null
            val baseName = audioFile.nameWithoutExtension
            val lrcFile = File(parent, "$baseName.lrc")
            if (lrcFile.exists() && lrcFile.isFile && lrcFile.length() in 1L..256_000L) {
                lrcFile.readText(Charsets.UTF_8).cleanLyrics()
            } else null
        }.getOrNull()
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

    private fun resolveDisplayNameAndSize(uri: Uri): Pair<String?, Long?> {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        cursor.getLong(sizeIdx).takeIf { it > 0L }
                    } else null
                    name to size
                } else null to null
            } ?: (null to null)
        } catch (_: Exception) {
            null to null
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

    private fun String?.cleanLyrics(): String? {
        val normalized = this
            ?.replace("\u0000", "")
            ?.replace("\r\n", "\n")
            ?.replace('\r', '\n')
            ?.trim()
            ?: return null
        return normalized.takeIf { it.isNotBlank() }?.take(MAX_LYRICS_CHARS)
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "LocalAudioMetadataParser"
        private const val MAX_LYRICS_CHARS = 64_000
        private const val MAX_COVER_DIMENSION_PX = 512
        private const val MAX_TEMP_COPY_BYTES = 15L * 1024L * 1024L
        private val SUPPORTED_TAGGER_EXTENSIONS = setOf(
            "mp3", "m4a", "mp4", "flac", "ogg", "wav", "aif", "aiff", "wma", "aac"
        )
        private val WRITABLE_TAGGER_EXTENSIONS = setOf("mp3", "m4a", "mp4", "flac", "ogg")
        private val EMBEDDED_ART_RETRIEVER_EXTENSIONS = setOf(
            "mp3", "m4a", "mp4", "flac", "ogg", "opus", "wav", "aif", "aiff", "aac", "webm"
        )
    }
}
