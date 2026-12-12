package com.ccwatchdog.presentation

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.presentation.theme.WatchdogTheme

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as com.ccwatchdog.WatchdogApp
        // Только при первом запуске Activity, не при повороте экрана.
        if (savedInstanceState == null) app.autoConnect()
        setContent {
            val palette by app.theme.palette.collectAsStateWithLifecycle()
            val behavior by app.behavior.behavior.collectAsStateWithLifecycle()
            DisposableEffect(behavior.keepScreenOn) {
                if (behavior.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose { }
            }
            WatchdogTheme(palette) {
                val size = calculateWindowSizeClass(this)
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AppScaffold(size.widthSizeClass)
                }
            }
        }
    }
}
