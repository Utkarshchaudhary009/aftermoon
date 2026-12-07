package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.playback.PlaybackService
import com.example.ui.PulseDeckApp
import com.example.ui.theme.PulseDeckTheme
import com.example.ui.viewmodel.PulseDeckViewModel

class MainActivity : ComponentActivity() {

    private var openNowPlayingRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        openNowPlayingRequested = intent?.getBooleanExtra(PlaybackService.EXTRA_OPEN_NOW_PLAYING, false) == true

        val appContainer = (application as PulseDeckApplication).container

        setContent {
            PulseDeckTheme {
                val vm: PulseDeckViewModel = viewModel(
                    factory = PulseDeckViewModel.factory(appContainer)
                )
                PulseDeckApp(
                    viewModel = vm,
                    openNowPlayingOnLaunch = openNowPlayingRequested
                )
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
