package com.trovatelefono

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import com.trovatelefono.service.TrackerService
import com.trovatelefono.service.Watchdog
import com.trovatelefono.ui.AppViewModel
import com.trovatelefono.ui.TrovaTelefonoApp

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        TrackerService.createChannels(this)
        if (Store(this).isRegistered) {
            TrackerService.start(this)
            Watchdog.schedule(this)
        }
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                TrovaTelefonoApp(vm)
            }
        }
    }
}
