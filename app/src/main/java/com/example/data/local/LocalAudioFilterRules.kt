package com.example.data.local

import android.net.Uri
import java.util.Locale

/**
 * Centralized rules for supported music audio formats (lossless + compressed)
 * and multi-signal detection of local voice memos, call recordings, messaging
 * voice notes, and system alert clips.
 */
object LocalAudioFilterRules {

    val SUPPORTED_MUSIC_EXTENSIONS: Set<String> = setOf(
        "mp3",
        "flac",
        "wav",
        "aiff",
        "aif",
        "m4a",
        "aac",
        "ogg",
        "opus",
        "alac",
        "mp4",
        "wma",
        "webm"
    )

    val EXCLUDED_RECORDER_EXTENSIONS: Set<String> = setOf(
        "amr",
        "3gp",
        "3ga",
        "awb",
        "qcp"
    )

    private val EXCLUDED_RECORDER_MIME_SUBSTRINGS: Set<String> = setOf(
        "amr",
        "3gpp",
        "3gp",
        "qcelp"
    )

    private val SUPPORTED_MUSIC_MIME_PREFIXES_OR_EXACT: Set<String> = setOf(
        "audio/mpeg",
        "audio/mp3",
        "audio/flac",
        "audio/x-flac",
        "application/x-flac",
        "audio/wav",
        "audio/x-wav",
        "audio/wave",
        "audio/vnd.wave",
        "audio/aiff",
        "audio/x-aiff",
        "audio/mp4",
        "audio/m4a",
        "audio/x-m4a",
        "audio/aac",
        "audio/aacp",
        "audio/ogg",
        "application/ogg",
        "audio/opus",
        "audio/webm",
        "audio/x-ms-wma"
    )

    private val RECORDER_FOLDER_TOKENS: Set<String> = setOf(
        "recordings",
        "recording",
        "callrecordings",
        "call_recordings",
        "call recordings",
        "callrecording",
        "call_recording",
        "call recording",
        "voicerecorder",
        "voice_recorder",
        "voice recorder",
        "soundrecorder",
        "sound_recorder",
        "sound recorder",
        "voicenotes",
        "voice_notes",
        "voice notes",
        "voicememos",
        "voice_memos",
        "voice memos",
        "whatsapp voice notes",
        "whatsapp audio",
        "telegram audio",
        "dictaphone",
        "audiorecordings",
        "audio_recordings",
        "audio recordings",
        "recorder",
        "call_rec",
        "callrec",
        "my recordings",
        "miui_sound_recorder",
        "notifications",
        "ringtones",
        "alarms"
    )

    private val RECORDER_TAG_NAMES: Set<String> = setOf(
        "recordings",
        "call recordings",
        "call recording",
        "voice recorder",
        "sound recorder",
        "voice memos",
        "voice notes",
        "whatsapp audio",
        "whatsapp voice notes",
        "recorder",
        "callrecorder",
        "call recorder"
    )

    private val RECORDER_FILENAME_PREFIXES: List<String> = listOf(
        "rec_",
        "rec-",
        "call_",
        "call-",
        "call ",
        "ptt-",
        "ptt_",
        "aud-",
        "aud_",
        "recording_",
        "recording-",
        "recording ",
        "voice_",
        "voice-",
        "voice ",
        "memo_",
        "memo-",
        "new recording",
        "sound recording",
        "audio recording",
        "my recording",
        "standard recording"
    )

    private val GENERIC_TAGS: Set<String> = setOf(
        "",
        "unknown",
        "<unknown>",
        "unknown artist",
        "local music",
        "music"
    )

    // Matches any number with more than two digits (3+ consecutive digits), e.g., timestamps,
    // date stamps, phone numbers, or auto-numbered voice/call recordings.
    private val MORE_THAN_TWO_DIGITS_REGEX = Regex("""\d{3,}""")

    fun extractExtension(displayNameOrPath: String?): String {
        val raw = displayNameOrPath?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val clean = raw.substringBefore('?').substringBefore('#')
        val lastDot = clean.lastIndexOf('.')
        val lastSlash = clean.lastIndexOf('/')
        if (lastDot <= lastSlash || lastDot >= clean.length - 1) return ""
        return clean.substring(lastDot + 1).lowercase(Locale.US)
    }

    fun isSupportedAudioFile(displayNameOrPath: String?, mimeType: String?): Boolean {
        val ext = extractExtension(displayNameOrPath)
        val mime = mimeType?.trim()?.lowercase(Locale.US).orEmpty()

        if (ext in EXCLUDED_RECORDER_EXTENSIONS) return false
        if (mime.isNotEmpty() && EXCLUDED_RECORDER_MIME_SUBSTRINGS.any { mime.contains(it) }) {
            return false
        }
        if (ext in SUPPORTED_MUSIC_EXTENSIONS) return true
        if (mime in SUPPORTED_MUSIC_MIME_PREFIXES_OR_EXACT) return true
        if (mime.startsWith("audio/") && ext.isEmpty()) return true
        return false
    }

    fun isRecorderDirectoryPath(pathOrUri: String?): Boolean {
        if (pathOrUri.isNullOrBlank()) return false
        val decoded = runCatching { Uri.decode(pathOrUri) }.getOrDefault(pathOrUri)
        val normalized = decoded
            .replace('\\', '/')
            .lowercase(Locale.US)

        if (normalized.contains("miui/sound_recorder") ||
            normalized.contains("samsung/voice recorder") ||
            normalized.contains("android/media/com.whatsapp") ||
            normalized.contains("whatsapp/media/whatsapp voice notes") ||
            normalized.contains("whatsapp/media/whatsapp audio") ||
            normalized.contains("telegram/telegram audio")
        ) {
            return true
        }

        val segments = normalized
            .split('/', ':')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        return segments.any { segment -> segment in RECORDER_FOLDER_TOKENS }
    }

    fun isLikelyLocalRecording(
        displayName: String? = null,
        relativePath: String? = null,
        title: String? = null,
        artist: String? = null,
        album: String? = null,
        mimeType: String? = null,
        isRecordingFlag: Boolean = false,
        isRingtoneFlag: Boolean = false,
        isAlarmFlag: Boolean = false,
        isNotificationFlag: Boolean = false,
        isMusicFlag: Boolean = false
    ): Boolean {
        if (isRecordingFlag) return true

        val ext = extractExtension(displayName)
        if (ext in EXCLUDED_RECORDER_EXTENSIONS) return true

        val mime = mimeType?.trim()?.lowercase(Locale.US).orEmpty()
        if (mime.isNotEmpty() && EXCLUDED_RECORDER_MIME_SUBSTRINGS.any { mime.contains(it) }) {
            return true
        }

        val inRecorderFolder = isRecorderDirectoryPath(relativePath)
        if (inRecorderFolder) return true

        if ((isRingtoneFlag || isAlarmFlag || isNotificationFlag) && !isMusicFlag) {
            return true
        }

        val normArtist = artist?.trim()?.lowercase(Locale.US).orEmpty()
        val normAlbum = album?.trim()?.lowercase(Locale.US).orEmpty()
        if (normArtist in RECORDER_TAG_NAMES || normAlbum in RECORDER_TAG_NAMES) {
            return true
        }

        val effectiveTitle = title?.trim()?.takeIf { it.isNotBlank() }
            ?: displayName?.substringBeforeLast('.')?.trim().orEmpty()
        if (effectiveTitle.isNotEmpty() && MORE_THAN_TWO_DIGITS_REGEX.containsMatchIn(effectiveTitle)) {
            return true
        }

        val hasGenericArtist = normArtist in GENERIC_TAGS
        val hasGenericAlbum = normAlbum in GENERIC_TAGS
        if (hasGenericArtist && hasGenericAlbum) {
            val baseName = (displayName?.substringBeforeLast('.') ?: title.orEmpty())
                .trim()
                .lowercase(Locale.US)
            val normTitle = title?.trim()?.lowercase(Locale.US).orEmpty()
            if (RECORDER_FILENAME_PREFIXES.any { prefix ->
                    baseName.startsWith(prefix) || normTitle.startsWith(prefix)
                }
            ) {
                return true
            }
        }

        return false
    }

    fun meetsMinimumDuration(durationMs: Long, minDurationSeconds: Int): Boolean {
        if (minDurationSeconds <= 0) return true
        if (durationMs <= 0L) return true
        return durationMs >= minDurationSeconds * 1000L
    }
}
