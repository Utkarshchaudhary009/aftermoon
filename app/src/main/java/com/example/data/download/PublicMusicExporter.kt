package com.example.data.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.local.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.Locale

/**
 * Zero-permission Scoped Storage exporter that copies a local/downloaded track into the device's
 * shared `Music/AfterLife` folder via [MediaStore.Audio.Media] (API 29+) while keeping AfterLife's
 * app-managed file intact.
 */
object PublicMusicExporter {

    data class PublishedPublicAudio(
        val contentUri: String,
        val displayPath: String
    )

    /**
     * Publishes a finished, fully-tagged local audio file directly into the device's shared
     * `Music/AfterLife` folder via [MediaStore.Audio.Media] (API 29+, zero permissions required).
     * Files stored here survive app uninstalls so users never lose downloaded music.
     */
    suspend fun publishAudioFileToPublicMusic(
        context: Context,
        sourceFile: File,
        title: String,
        artist: String,
        album: String = "",
        extensionOverride: String? = null
    ): Result<PublishedPublicAudio> = withContext(Dispatchers.IO) {
        runCatching {
            if (!sourceFile.exists() || !sourceFile.isFile) {
                throw IllegalStateException("Source audio file is missing")
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                return@runCatching PublishedPublicAudio(
                    contentUri = Uri.fromFile(sourceFile).toString(),
                    displayPath = sourceFile.absolutePath
                )
            }

            val extension = (extensionOverride ?: sourceFile.extension)
                .lowercase(Locale.US)
                .ifBlank { "flac" }
            val mimeType = mimeTypeForExtension(extension)
            val safeBase = sanitizeFileName(
                if (artist.isNotBlank()) "$artist - $title" else title
            )
            val displayName = "$safeBase.$extension"

            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(MediaStore.Audio.Media.TITLE, title.ifBlank { safeBase })
                put(MediaStore.Audio.Media.ARTIST, artist.ifBlank { "Unknown Artist" })
                if (album.isNotBlank()) {
                    put(MediaStore.Audio.Media.ALBUM, album)
                }
                put(
                    MediaStore.Audio.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MUSIC}/AfterLife"
                )
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }

            val targetUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create entry in Music/AfterLife")

            try {
                FileInputStream(sourceFile).use { input ->
                    resolver.openOutputStream(targetUri)?.use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    } ?: throw IllegalStateException("Could not write audio to Music/AfterLife")
                }
                val readyValues = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                resolver.update(targetUri, readyValues, null, null)
                PublishedPublicAudio(
                    contentUri = targetUri.toString(),
                    displayPath = "Music/AfterLife/$displayName"
                )
            } catch (e: Exception) {
                runCatching { resolver.delete(targetUri, null, null) }
                throw e
            }
        }
    }

    suspend fun exportTrack(
        context: Context,
        track: TrackEntity
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val sourceInfo = openTrackSource(context, track)
                ?: throw IllegalStateException("Audio file is not available offline on this device")

            val extension = sourceInfo.extension.lowercase(Locale.US).ifBlank { "flac" }
            val mimeType = mimeTypeForExtension(extension)
            val safeBase = sanitizeFileName("${track.artist} - ${track.title}")
            val displayName = "$safeBase.$extension"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Audio.Media.TITLE, track.title.ifBlank { safeBase })
                    put(MediaStore.Audio.Media.ARTIST, track.artist.ifBlank { "Unknown Artist" })
                    if (track.album.isNotBlank()) {
                        put(MediaStore.Audio.Media.ALBUM, track.album)
                    }
                    put(
                        MediaStore.Audio.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_MUSIC}/AfterLife"
                    )
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }

                val targetUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Could not create entry in Public Music folder")

                try {
                    sourceInfo.stream.use { input ->
                        resolver.openOutputStream(targetUri)?.use { output ->
                            input.copyTo(output, bufferSize = 32 * 1024)
                        } ?: throw IllegalStateException("Could not write to Public Music folder")
                    }
                    val readyValues = ContentValues().apply {
                        put(MediaStore.Audio.Media.IS_PENDING, 0)
                    }
                    resolver.update(targetUri, readyValues, null, null)
                    "Music/AfterLife/$displayName"
                } catch (e: Exception) {
                    runCatching { resolver.delete(targetUri, null, null) }
                    throw e
                }
            } else {
                val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                    ?: File(context.filesDir, "music")
                val exportDir = File(baseDir, "AfterLife/Exported").apply { if (!exists()) mkdirs() }
                val destFile = uniqueFile(exportDir, safeBase, extension)
                sourceInfo.stream.use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
                destFile.absolutePath
            }
        }
    }

    private data class SourceStream(
        val stream: InputStream,
        val extension: String
    )

    private fun openTrackSource(context: Context, track: TrackEntity): SourceStream? {
        val rawUri = track.audioUri.trim()
        if (rawUri.isBlank() ||
            rawUri.startsWith("http://", ignoreCase = true) ||
            rawUri.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        if (rawUri.startsWith("content://", ignoreCase = true)) {
            val uri = Uri.parse(rawUri)
            val stream = context.contentResolver.openInputStream(uri) ?: return null
            val mime = context.contentResolver.getType(uri).orEmpty()
            return SourceStream(stream = stream, extension = extensionFromMime(mime))
        }

        val path = if (rawUri.startsWith("file://", ignoreCase = true)) {
            Uri.parse(rawUri).path.orEmpty()
        } else {
            rawUri
        }
        val file = File(path)
        if (!file.exists() || !file.isFile) return null
        val ext = file.extension.ifBlank { "flac" }
        return SourceStream(stream = FileInputStream(file), extension = ext)
    }

    private fun mimeTypeForExtension(ext: String): String = when (ext) {
        "flac" -> "audio/flac"
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        else -> "audio/*"
    }

    private fun extensionFromMime(mime: String): String = when {
        "flac" in mime -> "flac"
        "mpeg" in mime || "mp3" in mime -> "mp3"
        "mp4" in mime || "m4a" in mime || "aac" in mime -> "m4a"
        "ogg" in mime || "opus" in mime -> "ogg"
        "wav" in mime -> "wav"
        else -> "flac"
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("""[\\/:*?"<>|]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(90)
            .ifBlank { "AfterLife_Track" }

    private fun uniqueFile(dir: File, base: String, ext: String): File {
        var candidate = File(dir, "$base.$ext")
        var idx = 2
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$idx.$ext")
            idx++
        }
        return candidate
    }
}
