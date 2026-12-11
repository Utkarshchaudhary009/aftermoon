package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.AppThemeMode
import com.example.data.local.PlaybackSettings
import com.example.playback.PlaybackService
import com.example.ui.AfterLifeApp
import com.example.ui.auth.attemptAutoSignIn
import com.example.ui.auth.authStateFlow
import com.example.ui.theme.AfterLifeTheme
import com.example.ui.viewmodel.AfterLifeViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.flow.flowOf

class MainActivity : ComponentActivity() {

    private var openNowPlayingRequested by mutableStateOf(false)
    private var pendingJamCode by mutableStateOf<String?>(null)

    private fun extractJamCodeFromIntent(intent: Intent?): String? {
        val uri = intent?.data ?: return null
        if (!uri.scheme.equals("afterlife", ignoreCase = true) ||
            !uri.host.equals("jam", ignoreCase = true)
        ) {
            return null
        }
        val segment = uri.pathSegments.firstOrNull()
            ?.filter { it.isLetterOrDigit() }
            ?.uppercase()
            ?.take(6)
        return segment?.takeIf { it.length == 6 }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        openNowPlayingRequested = intent?.getBooleanExtra(PlaybackService.EXTRA_OPEN_NOW_PLAYING, false) == true
        pendingJamCode = extractJamCodeFromIntent(intent)

        val appContainer = (application as AfterLifeApplication).container

        setContent {
            val appSettings by appContainer.playbackPreferences.settingsFlow
                .collectAsStateWithLifecycle(initialValue = PlaybackSettings())
            val systemDark = isSystemInDarkTheme()
            val activeCustomTheme = appSettings.activeCustomTheme
            val isDarkTheme = activeCustomTheme?.baseCanvas?.isDark ?: when (appSettings.themeMode) {
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK, AppThemeMode.AMOLED -> true
                AppThemeMode.SYSTEM -> systemDark
            }

            LaunchedEffect(isDarkTheme) {
                val barStyle = if (isDarkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }

            AfterLifeTheme(
                themeMode = appSettings.themeMode,
                activeCustomTheme = activeCustomTheme
            ) {
                val auth = remember { runCatching { Firebase.auth }.getOrNull() }
                val scope = rememberCoroutineScope()
                val credentialManager = remember { CredentialManager.create(this@MainActivity) }
                val currentUser by (auth?.authStateFlow() ?: flowOf(null))
                    .collectAsStateWithLifecycle(initialValue = auth?.currentUser)

                // Non-blocking silent check for returning Google users — never blocks local SQLite playback
                LaunchedEffect(Unit) {
                    if (auth != null && auth.currentUser == null) {
                        attemptAutoSignIn(
                            context = this@MainActivity,
                            credentialManager = credentialManager,
                            onAuthSuccess = { /* AuthStateListener updates automatically */ },
                            onUnauthenticated = { /* Stay in fast local Room SQLite mode */ },
                            scope = scope
                        )
                    }
                }

                // Key by signed-in UID (or "local_guest") so signing in/out cleanly scopes Firestore listeners
                val sessionKey = currentUser?.uid ?: "local_guest"
                key(sessionKey) {
                    val vm: AfterLifeViewModel = viewModel(
                        key = sessionKey,
                        factory = AfterLifeViewModel.factory(
                            container = appContainer,
                            currentUserId = currentUser?.uid,
                            currentUserDisplayName = currentUser?.displayName ?: "Listener"
                        )
                    )
                    AfterLifeApp(
                        viewModel = vm,
                        isSignedIn = currentUser != null,
                        currentUserId = currentUser?.uid,
                        userDisplayName = currentUser?.displayName ?: "Local Mode",
                        userEmail = currentUser?.email,
                        openNowPlayingOnLaunch = openNowPlayingRequested,
                        pendingJamCode = pendingJamCode,
                        onConsumePendingJamCode = { pendingJamCode = null }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val container = (application as? AfterLifeApplication)?.container
        container?.localMediaWatcher?.ensureWatching(runCatchUpScan = true)
        container?.audioOutputController?.refreshDevices()
    }

    override fun onStop() {
        super.onStop()
        (application as? AfterLifeApplication)
            ?.container
            ?.playbackController
            ?.persistSessionNow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(PlaybackService.EXTRA_OPEN_NOW_PLAYING, false)) {
            openNowPlayingRequested = true
        }
        extractJamCodeFromIntent(intent)?.let { code ->
            pendingJamCode = code
        }
    }
}
