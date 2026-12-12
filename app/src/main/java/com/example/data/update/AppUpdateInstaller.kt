package com.example.data.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.example.AfterLifeApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed interface AppUpdateInstallState {
    data object Idle : AppUpdateInstallState

    data class Downloading(
        val release: AppReleaseInfo,
        val progressPercent: Int,
        val bytesDownloaded: Long,
        val totalBytes: Long
    ) : AppUpdateInstallState

    data class Verifying(
        val release: AppReleaseInfo
    ) : AppUpdateInstallState

    data class NeedsInstallPermission(
        val release: AppReleaseInfo,
        val apkFile: File
    ) : AppUpdateInstallState

    data class Installing(
        val release: AppReleaseInfo
    ) : AppUpdateInstallState

    data class WaitingUserConfirmation(
        val release: AppReleaseInfo
    ) : AppUpdateInstallState

    data class Completed(
        val release: AppReleaseInfo
    ) : AppUpdateInstallState

    data class Failed(
        val release: AppReleaseInfo,
        val message: String,
        val isSignatureConflict: Boolean = false
    ) : AppUpdateInstallState
}

/**
 * Play-Store-grade native in-app APK updater powered by Android's [PackageInstaller.Session]:
 * 1. Streams the signed GitHub Release APK in the background while music keeps playing.
 * 2. Verifies SHA-256 integrity (when published in `version.json`) before touching the installer.
 * 3. Guides the user cleanly through Android's one-time "Allow from this source" toggle on first use
 *    and automatically resumes installation the instant they return.
 * 4. Commits an in-place [PackageInstaller.Session] so all songs, playlists, login & settings stay intact.
 */
class AppUpdateInstaller(
    private val context: Context,
    baseOkHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow<AppUpdateInstallState>(AppUpdateInstallState.Idle)
    val state: StateFlow<AppUpdateInstallState> = _state.asStateFlow()

    private var activeJob: Job? = null
    @Volatile
    private var activeRelease: AppReleaseInfo? = null
    @Volatile
    private var pendingApkFile: File? = null

    private val updatesDir: File by lazy {
        File(context.cacheDir, "app_updates").apply { if (!exists()) mkdirs() }
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildManageUnknownSourcesIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun startUpdate(release: AppReleaseInfo) {
        val current = _state.value
        if (current is AppUpdateInstallState.Downloading ||
            current is AppUpdateInstallState.Verifying ||
            current is AppUpdateInstallState.Installing
        ) {
            return
        }

        if (current is AppUpdateInstallState.NeedsInstallPermission &&
            current.apkFile.exists() &&
            canRequestPackageInstalls()
        ) {
            activeJob?.cancel()
            activeJob = scope.launch {
                installVerifiedApk(current.release, current.apkFile)
            }
            return
        }

        val downloadUrl = release.apkDownloadUrl.trim()
        if (!downloadUrl.startsWith("https://", ignoreCase = true) ||
            !downloadUrl.contains(".apk", ignoreCase = true)
        ) {
            _state.value = AppUpdateInstallState.Failed(
                release = release,
                message = "Direct APK download link wasn't found in this release. You can open GitHub Releases instead."
            )
            return
        }

        activeRelease = release
        activeJob?.cancel()
        activeJob = scope.launch {
            downloadVerifyAndInstall(release, downloadUrl)
        }
    }

    /**
     * Automatically called when the user returns from Android's "Allow from this source" screen.
     */
    fun resumeIfPermissionGranted() {
        val current = _state.value
        if (current is AppUpdateInstallState.NeedsInstallPermission && canRequestPackageInstalls()) {
            if (current.apkFile.exists()) {
                activeJob?.cancel()
                activeJob = scope.launch {
                    installVerifiedApk(current.release, current.apkFile)
                }
            } else {
                startUpdate(current.release)
            }
        }
    }

    fun cancelUpdate() {
        activeJob?.cancel()
        activeJob = null
        _state.value = AppUpdateInstallState.Idle
    }

    fun resetState() {
        val current = _state.value
        if (current !is AppUpdateInstallState.Downloading &&
            current !is AppUpdateInstallState.Verifying &&
            current !is AppUpdateInstallState.Installing
        ) {
            _state.value = AppUpdateInstallState.Idle
        }
    }

    internal fun onPackageInstallerResult(status: Int, message: String?, confirmIntent: Intent?) {
        val release = activeRelease ?: return
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                _state.value = AppUpdateInstallState.WaitingUserConfirmation(release)
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching {
                        context.startActivity(confirmIntent)
                    }.onFailure { err ->
                        Log.w(TAG, "Failed launching system update confirmation: ${err.message}", err)
                        _state.value = AppUpdateInstallState.Failed(
                            release = release,
                            message = "Could not open Android's update prompt. Tap Retry or open in browser."
                        )
                    }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                cleanupCachedApks()
                _state.value = AppUpdateInstallState.Completed(release)
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                // User tapped Cancel on Android's native Update confirmation sheet
                _state.value = AppUpdateInstallState.Idle
            }

            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                _state.value = AppUpdateInstallState.Failed(
                    release = release,
                    message = "This phone has a build signed with a different key (for example, an AI Studio preview build). Your songs are saved safely in Music/AfterLife — install this GitHub release once and all future updates will install in-place without uninstalling.",
                    isSignatureConflict = true
                )
            }

            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                _state.value = AppUpdateInstallState.Failed(
                    release = release,
                    message = "Not enough free storage space to install this update."
                )
            }

            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                _state.value = AppUpdateInstallState.Failed(
                    release = release,
                    message = "This APK isn't compatible with your Android version or CPU."
                )
            }

            else -> {
                _state.value = AppUpdateInstallState.Failed(
                    release = release,
                    message = message?.takeIf { it.isNotBlank() }
                        ?: "Update installation didn't finish (code $status)."
                )
            }
        }
    }

    private suspend fun downloadVerifyAndInstall(release: AppReleaseInfo, downloadUrl: String) {
        val targetName = "AfterLife_b${release.buildNumber.coerceAtLeast(0)}_${release.shortCommit.ifBlank { "latest" }}.apk"
        val finalFile = File(updatesDir, targetName)
        val partFile = File(updatesDir, "$targetName.part")

        try {
            // Reuse already-downloaded & SHA-verified APK if user retries right away
            val canReuseCached = finalFile.exists() &&
                finalFile.length() > 1_000_000L &&
                (release.sha256.isBlank() || verifySha256(finalFile, release.sha256))

            if (!canReuseCached) {
                cleanupCachedApks(except = partFile)
                _state.value = AppUpdateInstallState.Downloading(
                    release = release,
                    progressPercent = 0,
                    bytesDownloaded = 0L,
                    totalBytes = release.apkSizeBytes
                )

                val request = Request.Builder()
                    .url(downloadUrl)
                    .header("User-Agent", "AfterLife-Android")
                    .get()
                    .build()

                downloadClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("GitHub returned HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty APK response")
                    val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes

                    var downloaded = 0L
                    var lastPercent = -1
                    var lastEmitTimeMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                val pct = if (totalBytes > 0L) {
                                    ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else {
                                    0
                                }
                                if (pct != lastPercent || now - lastEmitTimeMs >= 160L) {
                                    lastPercent = pct
                                    lastEmitTimeMs = now
                                    _state.value = AppUpdateInstallState.Downloading(
                                        release = release,
                                        progressPercent = pct,
                                        bytesDownloaded = downloaded,
                                        totalBytes = totalBytes.coerceAtLeast(downloaded)
                                    )
                                }
                            }
                        }
                    }

                    if (downloaded < 500_000L) {
                        throw IllegalStateException("Downloaded APK file appears incomplete")
                    }
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
            }

            _state.value = AppUpdateInstallState.Verifying(release)
            if (release.sha256.isNotBlank() && !verifySha256(finalFile, release.sha256)) {
                finalFile.delete()
                throw IllegalStateException("Downloaded APK failed SHA-256 integrity check. Please try again.")
            }

            pendingApkFile = finalFile

            if (!canRequestPackageInstalls()) {
                _state.value = AppUpdateInstallState.NeedsInstallPermission(
                    release = release,
                    apkFile = finalFile
                )
                return
            }

            installVerifiedApk(release, finalFile)
        } catch (ce: CancellationException) {
            runCatching { partFile.delete() }
            _state.value = AppUpdateInstallState.Idle
            throw ce
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            Log.w(TAG, "In-app update failed: ${e.message}", e)
            _state.value = AppUpdateInstallState.Failed(
                release = release,
                message = e.message?.takeIf { it.isNotBlank() } ?: "Could not download the update."
            )
        }
    }

    private fun installVerifiedApk(release: AppReleaseInfo, apkFile: File) {
        activeRelease = release
        _state.value = AppUpdateInstallState.Installing(release)

        val packageInstaller = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apkFile.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }

        var session: PackageInstaller.Session? = null
        try {
            val sessionId = packageInstaller.createSession(params)
            session = packageInstaller.openSession(sessionId)

            FileInputStream(apkFile).use { input ->
                session.openWrite("afterlife_update.apk", 0L, apkFile.length()).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                    session.fsync(output)
                }
            }

            val callbackIntent = Intent(context, AppUpdateInstallReceiver::class.java).apply {
                action = ACTION_INSTALL_RESULT
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val statusIntent = PendingIntent.getBroadcast(
                context,
                sessionId,
                callbackIntent,
                flags
            )
            session.commit(statusIntent.intentSender)
        } catch (e: Exception) {
            runCatching { session?.abandon() }
            Log.w(TAG, "PackageInstaller session failed: ${e.message}", e)
            _state.value = AppUpdateInstallState.Failed(
                release = release,
                message = e.message?.takeIf { it.isNotBlank() } ?: "Could not prepare update installer."
            )
        } finally {
            runCatching { session?.close() }
        }
    }

    private fun verifySha256(file: File, expectedHex: String): Boolean {
        val expected = expectedHex.trim().lowercase()
        if (expected.length != 64) return true
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expected, ignoreCase = true)
    }

    private fun cleanupCachedApks(except: File? = null) {
        runCatching {
            updatesDir.listFiles()?.forEach { f ->
                if (except == null || f.absolutePath != except.absolutePath) {
                    f.delete()
                }
            }
        }
    }

    companion object {
        private const val TAG = "AppUpdateInstaller"
        const val ACTION_INSTALL_RESULT = "com.afterlife.ACTION_APP_UPDATE_INSTALL_RESULT"
    }
}

class AppUpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AppUpdateInstaller.ACTION_INSTALL_RESULT) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        @Suppress("DEPRECATION")
        val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
        val app = context.applicationContext as? AfterLifeApplication ?: return
        app.container.appUpdateInstaller.onPackageInstallerResult(status, message, confirmIntent)
    }
}
