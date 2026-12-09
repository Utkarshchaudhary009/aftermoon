package com.example.data.discovery

import com.example.data.api.OnlineTrack
import com.example.data.local.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

data class RecommendedPlaylistItem(
    val playlistId: String,
    val title: String,
    val author: String,
    val coverUrl: String?,
    val trackCount: Int,
    val matchReason: String,
    val matchedArtists: List<String> = emptyList()
)

data class RecommendedArtistItem(
    val artistId: String,
    val name: String,
    val imageUrl: String?,
    val reason: String
)

data class HomeDiscoveryBundle(
    val suggestedTracks: List<OnlineTrack> = emptyList(),
    val trendingTracks: List<OnlineTrack> = emptyList(),
    val recommendedPlaylists: List<RecommendedPlaylistItem> = emptyList(),
    val similarArtists: List<RecommendedArtistItem> = emptyList(),
    val fromBackend: Boolean = false
) {
    val isEmpty: Boolean
        get() = suggestedTracks.isEmpty() &&
            trendingTracks.isEmpty() &&
            recommendedPlaylists.isEmpty() &&
            similarArtists.isEmpty()
}

/**
 * Lightweight HTTP client for the Vercel-ready `ytmusic-api` recommendations service
 * (`/backend/recommendations-api`).
 */
class RecommendationsBackendClient(baseOkHttpClient: OkHttpClient) {

    private val client: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun fetchHomeDiscovery(
        baseUrl: String,
        tasteProfile: UserTasteProfile,
        ownedTracks: List<TrackEntity>,
        countryCode: String = Locale.getDefault().country.ifBlank { "US" },
        limit: Int = 12,
        excludeVideoIds: Set<String> = emptySet(),
        excludePlaylistIds: Set<String> = emptySet(),
        excludeArtistNames: Set<String> = emptySet()
    ): Result<HomeDiscoveryBundle> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanedBase = normalizeBaseUrl(baseUrl)
                ?: throw IllegalArgumentException("Invalid recommendations backend URL")

            val payload = JSONObject().apply {
                put("countryCode", countryCode.uppercase(Locale.US).take(2).ifBlank { "US" })
                put("limit", limit)
                put("timeSlot", tasteProfile.currentTimeSlot.label)
                put("refreshSeed", (System.currentTimeMillis() xor kotlin.random.Random.nextLong()).toInt())

                val preferredArray = JSONArray()
                tasteProfile.topArtists.take(15).forEach { affinity ->
                    preferredArray.put(
                        JSONObject().apply {
                            put("name", affinity.name)
                            put("score", affinity.score)
                        }
                    )
                }
                put("preferredArtists", preferredArray)

                val genresArray = JSONArray()
                tasteProfile.topGenres.take(5).forEach { genresArray.put(it) }
                put("topGenres", genresArray)

                val seedTracksArray = JSONArray()
                tasteProfile.topSeedTrackPairs.take(6).forEach { (title, artist) ->
                    seedTracksArray.put(
                        JSONObject().apply {
                            put("title", title)
                            put("artist", artist)
                        }
                    )
                }
                put("seedTracks", seedTracksArray)

                val skippedArtistsArray = JSONArray()
                tasteProfile.skippedArtists.take(15).forEach { skippedArtistsArray.put(it) }
                put("skippedArtists", skippedArtistsArray)

                val skippedTracksArray = JSONArray()
                tasteProfile.skippedTrackKeys.take(40).forEach { skippedTracksArray.put(it) }
                put("skippedTrackKeys", skippedTracksArray)

                val ownedKeysArray = JSONArray()
                ownedTracks.take(160).forEach { track ->
                    ownedKeysArray.put(
                        "${track.title.trim().lowercase(Locale.US)}|${track.artist.trim().lowercase(Locale.US)}"
                    )
                }
                put("ownedTrackKeys", ownedKeysArray)

                if (excludeVideoIds.isNotEmpty()) {
                    val arr = JSONArray()
                    excludeVideoIds.take(150).forEach { arr.put(it) }
                    put("excludeVideoIds", arr)
                }
                if (excludePlaylistIds.isNotEmpty()) {
                    val arr = JSONArray()
                    excludePlaylistIds.take(60).forEach { arr.put(it) }
                    put("excludePlaylistIds", arr)
                }
                if (excludeArtistNames.isNotEmpty()) {
                    val arr = JSONArray()
                    excludeArtistNames.take(60).forEach { arr.put(it) }
                    put("excludeArtistNames", arr)
                }
            }

            val request = Request.Builder()
                .url("$cleanedBase/v1/recommendations/home")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Recommendations API returned HTTP ${response.code}")
                }
                val raw = response.body?.string().orEmpty()
                if (raw.isBlank()) {
                    throw IllegalStateException("Empty response from recommendations API")
                }
                parseHomeBundle(JSONObject(raw))
            }
        }
    }

    suspend fun fetchPlaylistTracks(
        baseUrl: String,
        playlistId: String,
        countryCode: String = Locale.getDefault().country.ifBlank { "US" }
    ): Result<List<OnlineTrack>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanedBase = normalizeBaseUrl(baseUrl)
                ?: throw IllegalArgumentException("Invalid recommendations backend URL")
            val encodedId = URLEncoder.encode(playlistId, "UTF-8")
            val encodedGl = URLEncoder.encode(
                countryCode.uppercase(Locale.US).take(2).ifBlank { "US" },
                "UTF-8"
            )
            val request = Request.Builder()
                .url("$cleanedBase/v1/recommendations/playlist?id=$encodedId&gl=$encodedGl")
                .get()
                .header("Accept", "application/json")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Playlist lookup returned HTTP ${response.code}")
                }
                val raw = response.body?.string().orEmpty()
                val json = JSONObject(raw)
                parseTrackArray(json.optJSONArray("tracks"))
            }
        }
    }

    private fun parseHomeBundle(json: JSONObject): HomeDiscoveryBundle {
        val suggested = parseTrackArray(json.optJSONArray("suggestedTracks"))
        val trending = parseTrackArray(json.optJSONArray("trendingTracks"))

        val playlists = mutableListOf<RecommendedPlaylistItem>()
        val plArray = json.optJSONArray("recommendedPlaylists")
        if (plArray != null) {
            for (i in 0 until plArray.length()) {
                val obj = plArray.optJSONObject(i) ?: continue
                val id = obj.optString("playlistId").trim()
                val title = obj.optString("title").trim()
                if (id.isBlank() || title.isBlank()) continue
                val matched = mutableListOf<String>()
                val mArr = obj.optJSONArray("matchedArtists")
                if (mArr != null) {
                    for (j in 0 until mArr.length()) {
                        val artist = mArr.optString(j).trim()
                        if (artist.isNotBlank()) matched += artist
                    }
                }
                playlists += RecommendedPlaylistItem(
                    playlistId = id,
                    title = title,
                    author = obj.optString("author", "YouTube Music").trim(),
                    coverUrl = obj.optString("coverUrl").trim().takeIf { it.isNotBlank() && it != "null" },
                    trackCount = obj.optInt("trackCount", 0),
                    matchReason = obj.optString("matchReason", "Curated mix").trim(),
                    matchedArtists = matched
                )
            }
        }

        val artists = mutableListOf<RecommendedArtistItem>()
        val artArray = json.optJSONArray("similarArtists")
        if (artArray != null) {
            for (i in 0 until artArray.length()) {
                val obj = artArray.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                if (name.isBlank()) continue
                artists += RecommendedArtistItem(
                    artistId = obj.optString("artistId", name).trim(),
                    name = name,
                    imageUrl = obj.optString("imageUrl").trim().takeIf { it.isNotBlank() && it != "null" },
                    reason = obj.optString("reason", "Recommended for you").trim()
                )
            }
        }

        return HomeDiscoveryBundle(
            suggestedTracks = suggested,
            trendingTracks = trending,
            recommendedPlaylists = playlists,
            similarArtists = artists,
            fromBackend = true
        )
    }

    private fun parseTrackArray(arr: JSONArray?): List<OnlineTrack> {
        if (arr == null) return emptyList()
        val list = mutableListOf<OnlineTrack>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val title = obj.optString("title").trim()
            if (id.isBlank() || title.isBlank()) continue
            val videoId = obj.optString("videoId").trim()
            val trackUrl = obj.optString("trackUrl").trim()
                .ifBlank { if (videoId.isNotBlank()) "ytm:$videoId" else "" }
            list += OnlineTrack(
                id = id,
                title = title,
                artists = obj.optString("artists", "Unknown Artist").trim(),
                albumName = obj.optString("albumName", "").trim(),
                releaseYear = obj.optString("releaseYear", "").trim(),
                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                explicit = obj.optBoolean("explicit", false),
                coverUrl = obj.optString("coverUrl").trim().takeIf { it.isNotBlank() && it != "null" },
                trackUrl = trackUrl
            )
        }
        return list
    }

    private fun normalizeBaseUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        return if (trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
