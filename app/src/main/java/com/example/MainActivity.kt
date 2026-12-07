package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.playback.PlaybackService
import com.example.ui.PulseDeckApp
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.authStateFlow
import com.example.ui.theme.PulseDeckTheme
import com.example.ui.viewmodel.PulseDeckViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {

    private var openNowPlayingRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        openNowPlayingRequested = intent?.getBooleanExtra(PlaybackService.EXTRA_OPEN_NOW_PLAYING, false) == true

        val appContainer = (application as PulseDeckApplication).container

        setContent {
            PulseDeckTheme {
                val auth = Firebase.auth
                val currentUser by auth.authStateFlow()
                    .collectAsStateWithLifecycle(initialValue = auth.currentUser)

                val user = currentUser
                if (user == null) {
                    AuthScreen(onAuthSuccess = { /* AuthStateListener updates automatically */ })
                } else {
                    val uid = user.uid
                    key(uid) {
                        val vm: PulseDeckViewModel = viewModel(
                            key = uid,
                            factory = PulseDeckViewModel.factory(
                                container = appContainer,
                                currentUserId = uid,
                                currentUserDisplayName = user.displayName ?: "Listener"
                            )
                        )
                        PulseDeckApp(
                            viewModel = vm,
                            userDisplayName = user.displayName ?: "Listener",
                            userEmail = user.email,
                            openNowPlayingOnLaunch = openNowPlayingRequested
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(PlaybackService.EXTRA_OPEN_NOW_PLAYING, false)) {
            openNowPlayingRequested = true
        }
    }
}
