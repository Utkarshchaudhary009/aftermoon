package com.example.data.update

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AppReleaseInfo(
    val repo: String,
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val buildNumber: Int,
    val commitSha: String,
    val publishedAt: String,
    val apkDownloadUrl: String,
    val releasePageUrl: String,
    val apkSizeBytes: Long,
    val sha256: String = "",
    val changelog: List<String> = emptyList()
) {
    val shortCommit: String
        get() = commitSha.take(7)

    val displayVersion: String
        get() = when {
            buildNumber > 0 && shortCommit.isNotBlank() -> "Build #$buildNumber ($shortCommit)"
            buildNumber > 0 -> "Build #$buildNumber"
            shortCommit.isNotBlank() -> "Commit $shortCommit"
            else -> title.ifBlank { tagName }
        }
}

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data class UpToDate(val checkedRelease: AppReleaseInfo?) : AppUpdateState
    data class UpdateAvailable(val release: AppReleaseInfo) : AppUpdateState
    data class Error(val message: String) : AppUpdateState
}

/**
 * Policy-safe GitHub Releases update checker aligned with `.github/workflows/build.yml`.
 *
 * Queries the public GitHub Releases API (`releases/tags/latest`, falling back to `releases/latest`),
 * reads the optional `version.json` manifest published alongside `AfterLife.apk`, and compares
 * build number / commit SHA against the installed build. Never downloads or executes APKs inside
 * the app—Settings and Notifications open the official GitHub APK download URL in the system browser
 * via `Intent.ACTION_VIEW`.
 */
class GitHubAppUpdateChecker(baseOkHttpClient: OkHttpClient) {

    private val client: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun checkLatestRelease(rawRepo: String): AppUpdateState = withContext(Dispatchers.IO) {
        val repo = normalizeRepoSlug(rawRepo)
            ?: return@withContext AppUpdateState.Error(
                "Enter your GitHub repository (e.g. username/afterlife) to check for builds."
            )

        runCatching {
            val releaseJson = fetchJson("https://api.github.com/repos/$repo/releases/tags/latest")
                ?: fetchJson("https://api.github.com/repos/$repo/releases/latest")
                ?: throw IllegalStateException("No published GitHub release found for $repo")

            val tagName = releaseJson.optString("tag_name", "latest").trim()
            val title = releaseJson.optString("name", "Latest Build").trim()
            val body = releaseJson.optString("body", "").trim()
            val releasePageUrl = releaseJson.optString("html_url", "https://github.com/$repo/releases").trim()
            var publishedAt = releaseJson.optString("published_at", "").trim()
            var commitSha = releaseJson.optString("target_commitish", "").trim()
                .takeIf { it.matches(HEX_SHA_REGEX) }
                ?: extractShaFromNotes(body)
            var buildNumber = extractBuildNumberFromText("$title $body")

            var apkDownloadUrl = ""
            var apkSizeBytes = 0L
            var versionManifestUrl = ""
            var apkUpdatedAt = ""

            val assets = releaseJson.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "").trim()
                    val url = asset.optString("browser_download_url", "").trim()
                    if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                        if (apkDownloadUrl.isBlank() || name.equals("AfterLife.apk", ignoreCase = true)) {
                            apkDownloadUrl = url
                            apkSizeBytes = asset.optLong("size", 0L).coerceAtLeast(0L)
                            apkUpdatedAt = asset.optString("updated_at", "").trim()
                        }
                    } else if (name.equals("version.json", ignoreCase = true) && url.isNotBlank()) {
                        versionManifestUrl = url
                    }
                }
            }

            var apkSha256 = ""
            var changelogItems = emptyList<String>()

            if (versionManifestUrl.isNotBlank()) {
                val manifest = runCatching { fetchJson(versionManifestUrl) }.getOrNull()
                if (manifest != null) {
                    val mBuild = manifest.optInt("buildNumber", 0)
                    val mSha = manifest.optString("commitSha", "").trim()
                    val mBuiltAt = manifest.optString("builtAt", "").trim()
                    val mApkSha256 = manifest.optString("sha256", "").trim()
                    if (mBuild > 0) buildNumber = mBuild
                    if (mSha.isNotBlank()) commitSha = mSha
                    if (mBuiltAt.isNotBlank()) publishedAt = mBuiltAt
                    if (mApkSha256.isNotBlank()) apkSha256 = mApkSha256
                    val changelogArr = manifest.optJSONArray("changelog")
                    if (changelogArr != null) {
                        changelogItems = buildList {
                            for (idx in 0 until changelogArr.length()) {
                                val line = changelogArr.optString(idx, "").trim()
                                if (line.isNotBlank()) add(line)
                            }
                        }
                    }
                }
            }

            if (changelogItems.isEmpty() && body.isNotBlank()) {
                changelogItems = body.lines()
                    .map { it.trim() }
                    .filter { it.startsWith("- ") || it.startsWith("* ") }
                    .map { it.removePrefix("- ").removePrefix("* ").trim() }
                    .filter { it.isNotBlank() }
                    .take(6)
            }

            if (apkUpdatedAt.isNotBlank() && publishedAt.isBlank()) {
                publishedAt = apkUpdatedAt
            }

            val info = AppReleaseInfo(
                repo = repo,
                tagName = tagName,
                title = title,
                releaseNotes = body,
                buildNumber = buildNumber,
                commitSha = commitSha,
                publishedAt = publishedAt,
                apkDownloadUrl = apkDownloadUrl.ifBlank { releasePageUrl },
                releasePageUrl = releasePageUrl,
                apkSizeBytes = apkSizeBytes,
                sha256 = apkSha256,
                changelog = changelogItems
            )

            if (isNewerThanInstalled(info)) {
                AppUpdateState.UpdateAvailable(info)
            } else {
                AppUpdateState.UpToDate(info)
            }
        }.getOrElse { err ->
            AppUpdateState.Error(err.message ?: "Could not reach GitHub Releases")
        }
    }

    private fun isNewerThanInstalled(remote: AppReleaseInfo): Boolean {
        val localBuild = BuildConfig.BUILD_RUN_NUMBER
        val localSha = BuildConfig.BUILD_COMMIT_SHA.trim()

        // 1. Both CI build numbers known -> strict numeric comparison
        if (localBuild > 0 && remote.buildNumber > 0) {
            return remote.buildNumber > localBuild
        }
        // 2. Both commit SHAs known -> newer whenever remote commit differs
        if (localSha.isNotBlank() && remote.commitSha.isNotBlank()) {
            return !remote.commitSha.startsWith(localSha.take(7), ignoreCase = true)
        }
        // 3. Local dev/AI Studio build (no CI metadata) & remote GitHub release exists -> offer update
        return remote.apkDownloadUrl.isNotBlank()
    }

    private fun fetchJson(url: String): JSONObject? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "AfterLife-Android")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val raw = response.body?.string().orEmpty()
            if (raw.isBlank()) return null
            return JSONObject(raw)
        }
    }

    companion object {
        const val DEFAULT_GITHUB_REPO = "Utkarshchaudhary009/aftermoon"
        private val HEX_SHA_REGEX = Regex("^[0-9a-fA-F]{7,40}$")
        private val NOTE_SHA_REGEX = Regex("""commit\s+([0-9a-fA-F]{7,40})""", RegexOption.IGNORE_CASE)
        private val BUILD_NUM_REGEX = Regex("""build\s*#\s*(\d+)""", RegexOption.IGNORE_CASE)

        fun normalizeRepoSlug(raw: String): String? {
            val cleaned = raw.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .removePrefix("github.com/")
                .removeSuffix(".git")
                .trim('/')
            val parts = cleaned.split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            return "${parts[0]}/${parts[1]}"
        }

        private fun extractShaFromNotes(notes: String): String =
            NOTE_SHA_REGEX.find(notes)?.groupValues?.getOrNull(1).orEmpty()

        private fun extractBuildNumberFromText(text: String): Int =
            BUILD_NUM_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }
}
